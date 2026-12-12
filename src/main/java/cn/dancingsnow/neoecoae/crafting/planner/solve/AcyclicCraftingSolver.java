package cn.dancingsnow.neoecoae.crafting.planner.solve;

import cn.dancingsnow.neoecoae.crafting.amount.PlannerAmount;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.stacks.AEItemKey;
import appeng.api.crafting.IPatternDetails;
import cn.dancingsnow.neoecoae.crafting.planner.ECOCancellation;
import cn.dancingsnow.neoecoae.crafting.planner.compile.CompiledInput;
import cn.dancingsnow.neoecoae.crafting.planner.compile.CompiledNetwork;
import cn.dancingsnow.neoecoae.crafting.planner.compile.CompiledPattern;
import cn.dancingsnow.neoecoae.crafting.planner.result.PlanningStatus;
import cn.dancingsnow.neoecoae.crafting.planner.provenance.MaterialSource;
import cn.dancingsnow.neoecoae.crafting.planner.provenance.MaterialDemand;
import cn.dancingsnow.neoecoae.crafting.planner.route.AcyclicRoutePlan;
import cn.dancingsnow.neoecoae.crafting.planner.trace.ECOPlanTrace;
import cn.dancingsnow.neoecoae.crafting.planner.trace.PlanTraceEdge;
import cn.dancingsnow.neoecoae.crafting.planner.trace.PlanTraceNode;
import cn.dancingsnow.neoecoae.crafting.planner.trace.PlannerDiagnostic;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

public final class AcyclicCraftingSolver {
    public record Outcome(PlanningStatus status, SolveState state, ECOPlanTrace trace,
            Map<AEKey, Integer> cyclicRouteChoices, @Nullable SolveState missingRoutePreview) {
        public Outcome(PlanningStatus status, SolveState state, ECOPlanTrace trace) {
            this(status, state, trace, Map.of());
        }
        public Outcome(PlanningStatus status, SolveState state, ECOPlanTrace trace,
                Map<AEKey, Integer> cyclicRouteChoices) {
            this(status, state, trace, cyclicRouteChoices, null);
        }
    }
    private final CandidateResolver candidates = new CandidateResolver();
    private static final int MAX_LITE_EXPANSIONS_PER_KEY = 2;

    /**
     * Fixed-route traversal using the shared joint-output queue and exact material ledger. A material may be
     * expanded once more for late demand; cyclic materials are expanded only once and need captured stock
     * to close their feedback. There is no route retry, returned-container/tool analysis, or cycle-growth solving.
     */
    public Outcome solveLite(CompiledNetwork network,
            cn.dancingsnow.neoecoae.crafting.planner.graph.CondensationGraph condensation,
            PlannerInventorySnapshot inventory, long amount, ECOCancellation cancellation) throws InterruptedException {
        SolveState state = new SolveState(inventory);
        ECOPlanTrace trace = new ECOPlanTrace();
        if (amount <= 0L) return new Outcome(PlanningStatus.AMOUNT_OVERFLOW, state, trace);
        PlannerAmount goalAmount = PlannerAmount.of(amount);
        state.demand.put(network.goal(), goalAmount);
        state.provenance.register(MaterialDemand.goal(network.goal(), goalAmount));
        state.bytes = PlannerAmount.of(network.keys().size()).multiply(8L);

        Map<IPatternDetails, List<CompiledInput>> inputsByPattern = new java.util.IdentityHashMap<>();
        Map<AEKey, CompiledPattern> selected = new LinkedHashMap<>();
        for (var entry : network.producers().entrySet()) {
            cancellation.checkpoint();
            var patterns = entry.getValue();
            if (!patterns.isEmpty()) {
                selected.put(entry.getKey(), patterns.get(0));
                inputsByPattern.put(patterns.get(0).details(), patterns.get(0).inputs());
            }
        }
        Set<AEKey> looping = new LinkedHashSet<>();
        for (var cycle : condensation.cycles()) {
            looping.addAll(cycle.members());
        }
        List<AEKey> order = selectedRoute(network, Map.of(), Set.of(), Set.of(), Set.of(network.goal()), cancellation);
        if (order == null) order = List.copyOf(network.keys());
        JointOutputDemandQueue pending = new JointOutputDemandQueue(order, selected, Set.of(), Set.of());
        Map<AEKey, Integer> expansions = new HashMap<>();
        pending.add(network.goal());
        var tools = new SpecialPatternResolver(network, state, Map.of(), cancellation);
        while (!pending.isEmpty()) {
            cancellation.checkpoint();
            AEKey key = pending.poll(cancellation);
            CompiledPattern pattern = selected.get(key);
            PlannerAmount requested = state.provenance.pendingAmount(key);
            if (requested.isZero()) continue;
            state.bytes = state.bytes.add(PlannerAmount.stackBytes(requested, key.getAmountPerByte()));
            consumeLiteStock(state, key, inputsByPattern);
            consumeLiteCredit(state, key);
            requested = state.provenance.pendingAmount(key);
            if (requested.isZero()) continue;
            if (pattern == null) continue;
            if (!pattern.fastSupported()) {
                state.unsupported.add(key);
                continue;
            }
            int limit = looping.contains(key) ? 1 : MAX_LITE_EXPANSIONS_PER_KEY;
            int expanded = expansions.getOrDefault(key, 0);
            if (expanded >= limit) continue;
            expansions.put(key, expanded + 1);
            state.selected.put(key, pattern);
            PlannerAmount times = requested.ceilDiv(pattern.outputPerPattern());
            state.patternTimes.merge(pattern.details(), times, PlannerAmount::add);
            state.bytes = state.bytes.add(times);
            state.provenance.allocatePending(key, key, new MaterialSource.PatternOutput(pattern.details(), true), requested);
            creditPatternOutputs(state, pattern, key, requested, SolveWorkspace.outputAmounts(pattern, times));
            if (pattern.specialAnalysis().special()) tools.resolve(pattern, times);
            for (int slot = 0; slot < pattern.inputs().size(); slot++) {
                cancellation.checkpoint();
                CompiledInput input = pattern.inputs().get(slot);
                if (pattern.specialAnalysis().excludesFromCycleGraph(input)) continue;
                PlannerAmount required = input.amountPerPattern().multiply(times);
                state.provenance.register(MaterialDemand.input(pattern.details(), slot, input.key(), required));
                state.demand.merge(input.key(), required, PlannerAmount::add);
                pending.add(input.key());
            }
        }
        // Late credits can close a previously missing leaf without another expansion. Demand still left after
        // the bounded supplement remains missing; no alternative producer or unbounded fixed-point pass is tried.
        for (AEKey key : state.demand.keySet()) {
            cancellation.checkpoint();
            consumeLiteStock(state, key, inputsByPattern);
            consumeLiteCredit(state, key);
            PlannerAmount remaining = state.provenance.pendingAmount(key);
            // Special tool acquisition also registers its leaf demand. This is the final unpaid
            // balance, not a new deficit.
            state.missing.set(key, remaining);
        }
        addTrace(network, state, goalAmount, trace);
        if (!state.unsupported.isEmpty()) return new Outcome(PlanningStatus.PARTIAL_UNSUPPORTED, state, trace);
        if (addExecutionRepresentabilityDiagnostics(state, trace)) {
            return new Outcome(PlanningStatus.PLANNED_BUT_AMOUNT_UNREPRESENTABLE, state, trace);
        }
        if (state.executionProvenance().hasPatternCycle(state.patternTimes.keySet(), cancellation)) {
            trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.CYCLE_DISABLED,
                "Lite byproduct allocations require a startup cycle; enable cycle planning"));
            return new Outcome(PlanningStatus.CYCLE_UNRESOLVED, state, trace);
        }
        trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.FAST_DAG,
            "Lite crafting: one fixed producer per material, joint-output credit, at most one supplemental expansion"));
        return new Outcome(state.missing.isEmpty() ? PlanningStatus.SUCCESS : PlanningStatus.MISSING_ITEMS, state, trace);
    }

    private static void consumeLiteCredit(SolveState state, AEKey key) {
        PlannerAmount credited = state.provenance.pendingAmount(key).min(state.craftedAmount(key));
        if (credited.signum() > 0) state.consumeCrafted(key, credited);
    }


    /** Reserve exact demands first; an ID override belongs to its processing input, never to the final goal. */
    private static void consumeLiteStock(SolveState state, AEKey key,
            Map<IPatternDetails, List<CompiledInput>> inputsByPattern) {
        List<MaterialDemand> pending = state.provenance.pendingDemands(key);
        for (boolean fuzzy : new boolean[] {false, true}) {
            for (MaterialDemand demand : pending) {
                if (demand.kind() != MaterialDemand.Kind.INPUT) continue;
                CompiledInput input = inputsByPattern.get(demand.consumer()).get(demand.inputSlot());
                if (input.ignoresComponents() != fuzzy) continue;
                consumeStoredForInput(state, key, state.provenance.remaining(demand), fuzzy,
                    demand, demand.consumer(), input.source());
            }
        }
    }

    public Outcome solve(CompiledNetwork network, AcyclicRoutePlan route, KeyCounter inventory, long amount,
            ECOCancellation cancellation) throws InterruptedException {
        return solve(network, route, inventory, amount, Map.of(), cancellation);
    }

    public Outcome solve(CompiledNetwork network, AcyclicRoutePlan route, KeyCounter inventory, long amount,
            Map<AEKey, Integer> initialChoices, ECOCancellation cancellation) throws InterruptedException {
        return solve(network, route, inventory, amount, initialChoices, Set.of(), cancellation);
    }

    /**
     * Patterns owned by a cyclic component are selected to preserve route identity, but their arithmetic is
     * deferred wholesale to that component. This prevents one self-growing transition from being planned once
     * for an acyclic byproduct and a second time for its feedback member.
     */
    public Outcome solve(CompiledNetwork network, AcyclicRoutePlan route, KeyCounter inventory, long amount,
            Map<AEKey, Integer> initialChoices, Set<IPatternDetails> deferredPatterns,
            ECOCancellation cancellation) throws InterruptedException {
        return solve(network, route, inventory, amount, initialChoices, deferredPatterns,
            false, cancellation);
    }

    public Outcome solve(CompiledNetwork network, AcyclicRoutePlan route, KeyCounter inventory, long amount,
            Map<AEKey, Integer> initialChoices, Set<IPatternDetails> deferredPatterns,
            boolean ignorePatternSubstitutions, ECOCancellation cancellation) throws InterruptedException {
        return solve(network, route, PlannerInventorySnapshot.of(inventory), amount, initialChoices,
            deferredPatterns, ignorePatternSubstitutions, cancellation);
    }

    public Outcome solve(CompiledNetwork network, AcyclicRoutePlan route, PlannerInventorySnapshot inventory,
            long amount, Map<AEKey, Integer> initialChoices, Set<IPatternDetails> deferredPatterns,
            boolean ignorePatternSubstitutions, ECOCancellation cancellation) throws InterruptedException {
        return solveGoals(network, inventory, Map.of(network.goal(), PlannerAmount.of(amount)), true,
            initialChoices, deferredPatterns, ignorePatternSubstitutions, cancellation);
    }

    /** Boundary goals share one inventory and output-credit ledger; none is a player's newly crafted goal. */
    Outcome solveDemands(CompiledNetwork network, PlannerInventorySnapshot inventory, Map<AEKey, Long> demands,
            Map<AEKey, Integer> initialChoices, Set<IPatternDetails> deferredPatterns,
            boolean ignorePatternSubstitutions, ECOCancellation cancellation) throws InterruptedException {
        Map<AEKey, PlannerAmount> goals = new LinkedHashMap<>();
        demands.forEach((key, amount) -> { if (amount > 0) goals.put(key, PlannerAmount.of(amount)); });
        return solveExactDemands(network, inventory, goals, initialChoices, deferredPatterns,
            ignorePatternSubstitutions, cancellation);
    }

    Outcome solveExactDemands(CompiledNetwork network, PlannerInventorySnapshot inventory,
            Map<AEKey, PlannerAmount> demands, Map<AEKey, Integer> initialChoices,
            Set<IPatternDetails> deferredPatterns, boolean ignorePatternSubstitutions,
            ECOCancellation cancellation) throws InterruptedException {
        return solveGoals(network, inventory, demands, false, initialChoices, deferredPatterns,
            ignorePatternSubstitutions, cancellation);
    }

    private Outcome solveGoals(CompiledNetwork network, PlannerInventorySnapshot inventory,
            Map<AEKey, PlannerAmount> goals, boolean additionalGoal, Map<AEKey, Integer> initialChoices,
            Set<IPatternDetails> deferredPatterns, boolean ignorePatternSubstitutions,
            ECOCancellation cancellation) throws InterruptedException {
        PlannerAmount amount = goals.getOrDefault(network.goal(), PlannerAmount.ZERO);
        ECOPlanTrace trace = new ECOPlanTrace();
        if (goals.values().stream().anyMatch(value -> value.signum() <= 0)) {
            trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.AMOUNT_OVERFLOW, "Goal amount must be positive"));
            return new Outcome(PlanningStatus.AMOUNT_OVERFLOW, new SolveState(inventory), trace);
        }
        Map<AEKey, Integer> choices = new HashMap<>(initialChoices);
        int retryBudget = Math.max(1, network.reachablePatternCount() + 1);
        SolveState state = null;
        SolveState missingRoute = null;
        cn.dancingsnow.neoecoae.crafting.planner.graph.CraftingDependencyGraph universe = null;
        for (int attempt = 0; attempt < retryBudget; attempt++) {
            cancellation.checkpoint();
            if (attempt > 0) {
                // The caller classified the initial route. A numeric retry can add feedback through
                // secondary outputs even when its ordinary input edges still look like a DAG.
                if (universe == null) {
                    universe = new cn.dancingsnow.neoecoae.crafting.planner.graph.CraftingGraphBuilder()
                        .build(network, cancellation);
                }
                var selected = new ActiveRouteSelector().selectWithChoices(universe, choices, cancellation);
                if (selected.cyclicComponents().stream()
                        .filter(cycle -> cycle.patterns().stream().anyMatch(pattern -> pattern.outputs().stream()
                            .anyMatch(output -> !output.what().equals(pattern.producedKey()))))
                        .flatMap(cycle -> cycle.patterns().stream())
                        .anyMatch(pattern -> !deferredPatterns.contains(pattern.details()))) {
                    return cyclicRouteOutcome(network, inventory, choices, trace, missingRoute);
                }
            }
            List<AEKey> currentRoute = selectedRoute(
                network, choices, deferredPatterns, Set.of(), goals.keySet(), cancellation);
            state = currentRoute == null
                ? solveStockBackedRoute(network, inventory, choices, goals, additionalGoal, deferredPatterns,
                    ignorePatternSubstitutions, cancellation)
                : runOnce(network, new AcyclicRoutePlan(currentRoute),
                    new SolveWorkspace(inventory, choices), goals, additionalGoal,
                    deferredPatterns, Set.of(), ignorePatternSubstitutions, cancellation);
            if (state == null) {
                return cyclicRouteOutcome(network, inventory, choices, trace, missingRoute);
            }
            if (state.missing.isEmpty() && state.unsupported.isEmpty()) {
                // Joint credit proves quantities, not startup. An actual supplier-to-consumer
                // cycle must be reclassified for seed solving before publishing DAG success.
                if (state.executionProvenance().hasPatternCycle(state.patternTimes.keySet(), cancellation)) {
                    return cyclicRouteOutcome(network, inventory, choices, trace, missingRoute);
                }
                addTrace(network, state, amount, trace);
                if (addExecutionRepresentabilityDiagnostics(state, trace)) {
                    return new Outcome(PlanningStatus.PLANNED_BUT_AMOUNT_UNREPRESENTABLE, state, trace);
                }
                trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.FAST_DAG, "Acyclic aggregated solve"));
                return new Outcome(PlanningStatus.SUCCESS, state, trace);
            }
            if (!candidates.advanceAfterFailure(network, state, choices)) {
                // A later unsupported alternative must not erase a completely calculated material list.
                if (!state.unsupported.isEmpty() && missingRoute != null) state = missingRoute;
                addTrace(network, state, amount, trace);
                if (!state.unsupported.isEmpty()) {
                    trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.NATIVE_FALLBACK,
                        "No batch-safe candidate remains for " + state.unsupported));
                    return new Outcome(PlanningStatus.PARTIAL_UNSUPPORTED, state, trace);
                }
                if (addExecutionRepresentabilityDiagnostics(state, trace)) {
                    return new Outcome(PlanningStatus.PLANNED_BUT_AMOUNT_UNREPRESENTABLE, state, trace);
                }
                trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.MISSING, "Required inputs are unavailable"));
                return new Outcome(PlanningStatus.MISSING_ITEMS, state, trace);
            }
            if (state.unsupported.isEmpty()) missingRoute = state;
            for (var rejected : state.selected.entrySet()) {
                trace.addNode(new PlanTraceNode(PlanTraceNode.Kind.PATTERN, rejected.getKey(),
                    rejected.getValue().details(), 0, 0, 0, 0,
                    traceLong(state.patternTimes.getOrDefault(rejected.getValue().details(), PlannerAmount.ZERO)),
                    PlanTraceNode.Selection.REJECTED, state.unsupported.isEmpty()
                        ? "DOWNSTREAM_MISSING_ROLLBACK" : "DOWNSTREAM_UNSUPPORTED_ROLLBACK"));
            }
            trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.CANDIDATE_REJECTED,
                "Candidate failed downstream; rolled back attempt " + (attempt + 1)));
        }
        trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.NATIVE_FALLBACK, "Candidate retry budget exhausted"));
        return new Outcome(PlanningStatus.PARTIAL_UNSUPPORTED, state, trace, Map.of(), missingRoute);
    }

    private static Outcome cyclicRouteOutcome(CompiledNetwork network, PlannerInventorySnapshot inventory,
            Map<AEKey, Integer> choices, ECOPlanTrace trace, @Nullable SolveState missingRoutePreview) {
        SolveState state = new SolveState(inventory);
        state.unsupported.add(network.goal());
        trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.CANDIDATE_DEFERRED_CYCLE,
            "Selected alternate producer route requires cycle component planning"));
        return new Outcome(PlanningStatus.PARTIAL_UNSUPPORTED, state, trace, choices, missingRoutePreview);
    }

    /**
     * A reversible recipe need not execute its reverse when stock already covers that input.
     * Try stocked keys as leaves, then reopen any leaf whose aggregated demand exceeds supply.
     * Each retry uses fresh inventory and removes at least one leaf; a remaining cycle still falls back.
     */
    private static SolveState solveStockBackedRoute(CompiledNetwork network, PlannerInventorySnapshot inventory,
            Map<AEKey, Integer> choices, Map<AEKey, PlannerAmount> goals, boolean additionalGoal,
            Set<IPatternDetails> deferredPatterns,
            boolean ignorePatternSubstitutions, ECOCancellation cancellation) throws InterruptedException {
        PlannerCounter stock = new PlannerCounter();
        inventory.initialize(stock);
        Set<AEKey> stockLeaves = new LinkedHashSet<>(stock.asMap().keySet());
        if (additionalGoal) stockLeaves.remove(network.goal());
        while (!stockLeaves.isEmpty()) {
            cancellation.checkpoint();
            List<AEKey> route = selectedRoute(network, choices, deferredPatterns, stockLeaves, goals.keySet(), cancellation);
            if (route == null) return null;
            SolveState state = runOnce(network, new AcyclicRoutePlan(route),
                new SolveWorkspace(inventory, choices), goals, additionalGoal, deferredPatterns, stockLeaves,
                ignorePatternSubstitutions, cancellation);
            if (!stockLeaves.removeAll(state.unsupported)) return state;
        }
        return null;
    }

    /**
     * Candidate fallback can change a pattern's inputs after the caller built its structural route. Recompute
     * the goal-first topological order for the current choices so a newly introduced dependency is never
     * visited before the consumer that creates its demand. Keys owned by cycle components remain outside this
     * pass and are left untouched for the cycle transaction.
     *
     * @return the selected route, or {@code null} when the selected acyclic subset now contains a cycle
     */
    private static List<AEKey> selectedRoute(CompiledNetwork network,
            Map<AEKey, Integer> choices, Set<IPatternDetails> deferredPatterns,
            Set<AEKey> stockLeaves, Set<AEKey> goals, ECOCancellation cancellation) throws InterruptedException {
        Set<AEKey> allowed = network.keys();
        if (!allowed.contains(network.goal())) return List.of();

        Map<AEKey, Set<AEKey>> outgoing = new LinkedHashMap<>();
        Map<AEKey, Integer> indegree = new LinkedHashMap<>();
        ArrayDeque<AEKey> discover = new ArrayDeque<>();
        Set<AEKey> reachable = new LinkedHashSet<>();
        for (AEKey goal : goals) {
            discover.add(goal);
            reachable.add(goal);
            indegree.put(goal, 0);
        }

        while (!discover.isEmpty()) {
            cancellation.checkpoint();
            AEKey key = discover.removeFirst();
            if (stockLeaves.contains(key)) continue;
            CompiledPattern selected = selectedPattern(network, key, choices);
            if (selected == null || deferredPatterns.contains(selected.details())) continue;
            Set<AEKey> dependencies = outgoing.computeIfAbsent(key, ignored -> new LinkedHashSet<>());
            for (CompiledInput input : selected.inputs()) {
                if (selected.specialAnalysis().excludesFromCycleGraph(input)) continue;
                AEKey dependency = input.key();
                if (!allowed.contains(dependency) || !dependencies.add(dependency)) continue;
                indegree.merge(dependency, 1, Integer::sum);
                if (reachable.add(dependency)) {
                    indegree.putIfAbsent(dependency, 0);
                    discover.addLast(dependency);
                }
            }
        }

        ArrayDeque<AEKey> ready = new ArrayDeque<>();
        for (AEKey key : reachable) if (indegree.getOrDefault(key, 0) == 0) ready.addLast(key);
        List<AEKey> ordered = new ArrayList<>(reachable.size());
        while (!ready.isEmpty()) {
            cancellation.checkpoint();
            AEKey key = ready.removeFirst();
            ordered.add(key);
            for (AEKey dependency : outgoing.getOrDefault(key, Set.of())) {
                int remaining = indegree.merge(dependency, -1, Integer::sum);
                if (remaining == 0) ready.addLast(dependency);
            }
        }
        return ordered.size() == reachable.size() ? ordered : null;
    }

    private static CompiledPattern selectedPattern(CompiledNetwork network, AEKey key,
            Map<AEKey, Integer> choices) {
        List<CompiledPattern> candidates = network.fastProducersOf(key);
        if (candidates.isEmpty()) return null;
        int choice = choices.getOrDefault(key, 0);
        if (choice < 0) choice = 0;
        if (choice >= candidates.size()) choice = candidates.size() - 1;
        return candidates.get(choice);
    }

    private static SolveState runOnce(CompiledNetwork network, AcyclicRoutePlan route, SolveWorkspace workspace,
            Map<AEKey, PlannerAmount> goals, boolean additionalGoal,
            Set<IPatternDetails> deferredPatterns, Set<AEKey> stockLeaves,
            boolean ignorePatternSubstitutions,
            ECOCancellation cancellation)
            throws InterruptedException {
        SolveState state = new SolveState(workspace.inventory());
        if (additionalGoal) state.stored.set(network.goal(), PlannerAmount.ZERO);
        goals.forEach((key, amount) -> {
            state.demand.put(key, amount);
            state.provenance.register(MaterialDemand.goal(key, amount));
        });
        state.bytes = PlannerAmount.of(route.keys().size()).multiply(8L);
        SpecialPatternResolver specialResolver = new SpecialPatternResolver(
            network, state, workspace.candidateChoice(), cancellation);
        Map<AEKey, Integer> liteExpansions = ignorePatternSubstitutions ? new HashMap<>() : null;
        Set<AEKey> limited = new LinkedHashSet<>();
        Map<AEKey, CompiledPattern> selected = new LinkedHashMap<>();
        for (AEKey key : route.keys()) {
            CompiledPattern pattern = selectedPattern(network, key, workspace.candidateChoice());
            if (pattern != null) selected.put(key, pattern);
        }
        // Preserve AE2's primary-output activation and full-output credit contracts. Unlike the
        // original input-order traversal, postpone a joint-output demand while another requested
        // primary branch can supply it. No additional producer views or speculative firings exist.
        JointOutputDemandQueue pending = new JointOutputDemandQueue(route.keys(), selected,
            deferredPatterns, stockLeaves);
        Set<AEKey> unsettled = new LinkedHashSet<>();
        goals.keySet().forEach(pending::add);
        while (!pending.isEmpty()) {
            cancellation.checkpoint();
            AEKey key = pending.poll(cancellation);
            PlannerAmount requested = state.provenance.pendingAmount(key);
            if (requested.signum() <= 0) continue;
            state.bytes = state.bytes.add(PlannerAmount.stackBytes(requested, key.getAmountPerByte()));
            boolean ignoreComponents = false;
            IPatternDetails.IInput matchingInput = null;
            IPatternDetails demandProducer = state.demandProducers.get(key);
            if (demandProducer != null) {
                for (CompiledPattern candidate : network.producersOf(demandProducer.getOutputs().length == 0
                        ? key : cn.dancingsnow.neoecoae.platform.JdkCompat.first(demandProducer.getOutputs()).what())) {
                    if (candidate.details() != demandProducer) continue;
                    for (CompiledInput input : candidate.inputs()) {
                        if (input.key().equals(key) && input.ignoresComponents()) {
                            ignoreComponents = true;
                            matchingInput = input.source();
                            break;
                        }
                    }
                    break;
                }
            }
            PlannerAmount stored = consumeStoredForInput(state, key, requested, ignoreComponents,
                null, demandProducer, matchingInput);
            if (stored.signum() > 0) {
                requested = requested.subtract(stored);
            }
            PlannerAmount crafted = requested.min(state.craftedAmount(key));
            if (crafted.signum() > 0) {
                state.consumeCrafted(key, crafted);
                requested = requested.subtract(crafted);
            }
            if (requested.isZero()) continue;
            if (network.emittable().contains(key)) {
                addCounter(state.emitted, key, requested);
                state.provenance.allocatePending(key, key, MaterialSource.Emitted.INSTANCE, requested);
                continue;
            }
            List<CompiledPattern> fast = network.fastProducersOf(key);
            if (stockLeaves.contains(key)) {
                // Reopen this dependency in a fresh pass instead of producing along an omitted edge.
                unsettled.add(key);
                continue;
            }
            if (fast.isEmpty()) {
                unsettled.add(key);
                continue;
            }
            int choice = workspace.candidateChoice().getOrDefault(key, 0);
            if (choice >= fast.size()) choice = fast.size() - 1;
            CompiledPattern pattern = fast.get(choice);
            state.selected.put(key, pattern);
            if (deferredPatterns.contains(pattern.details())) {
                state.deferredSuppliers.put(key, pattern.details());
                // The untouched demand becomes a required output of the owning cycle component.
                state.provenance.allocatePending(key, key,
                    new MaterialSource.PatternOutput(pattern.details(), true), requested);
                continue;
            }
            if (liteExpansions != null) {
                int count = liteExpansions.getOrDefault(key, 0);
                if (count >= MAX_LITE_EXPANSIONS_PER_KEY) {
                    limited.add(key);
                    unsettled.add(key);
                    continue;
                }
                liteExpansions.put(key, count + 1);
            }
            state.provenance.allocatePending(key, key, new MaterialSource.PatternOutput(pattern.details(), true), requested);
            PlannerAmount times = requested.ceilDiv(pattern.outputPerPattern());
            PlannerAmount oldTimes = state.patternTimes.getOrDefault(pattern.details(), PlannerAmount.ZERO);
            state.patternTimes.put(pattern.details(), oldTimes.add(times));
            state.bytes = state.bytes.add(times);
            Map<AEKey, PlannerAmount> produced = SolveWorkspace.outputAmounts(pattern, times);
            creditPatternOutputs(state, pattern, key, requested, produced);
            specialResolver.resolve(pattern, times);
            for (int slot = 0; slot < pattern.inputs().size(); slot++) {
                CompiledInput input = pattern.inputs().get(slot);
                if (pattern.specialAnalysis().excludesFromCycleGraph(input)) continue;
                // Legacy semantic adapters may still express reusable stock without the special analyzer.
                PlannerAmount required = input.reusable()
                    ? input.amountPerPattern()
                    : input.amountPerPattern().multiply(times);
                MaterialDemand inputDemand = MaterialDemand.input(pattern.details(), slot, input.key(), required);
                state.provenance.register(inputDemand);
                if (input.ignoresComponents() && input.key() instanceof AEItemKey) {
                    PlannerAmount available = consumeStoredForInput(state, input.key(), required, true,
                        inputDemand, pattern.details(), input.source());
                    required = required.subtract(available);
                }
                PlannerAmount old = state.demand.getOrDefault(input.key(), PlannerAmount.ZERO);
                state.demand.put(input.key(), old.add(required));
                state.demandProducers.put(input.key(), pattern.details());
                state.parents.computeIfAbsent(input.key(), ignored -> new java.util.LinkedHashSet<>()).add(key);
                pending.add(input.key());
            }
        }
        // A leaf encountered before its source is not a material deficit yet. Allocate its credit
        // through the existing demand ledger so scheduling sees the exact physical supplier.
        for (AEKey key : unsettled) {
            cancellation.checkpoint();
            PlannerAmount requested = state.provenance.pendingAmount(key);
            PlannerAmount credited = requested.min(state.craftedAmount(key));
            if (credited.signum() > 0) state.consumeCrafted(key, credited);
            requested = requested.subtract(credited);
            if (requested.isZero()) continue;
            if (!limited.contains(key) && (stockLeaves.contains(key) || !network.producersOf(key).isEmpty())) state.unsupported.add(key);
            else addCounter(state.missing, key, requested);
        }
        return state;
    }

    private static void creditPatternOutputs(SolveState state, CompiledPattern pattern, AEKey key,
            PlannerAmount requested, Map<AEKey, PlannerAmount> produced) {
        for (var output : produced.entrySet()) {
            PlannerAmount available = output.getValue();
            if (output.getKey().equals(key)) available = available.subtract(requested);
            if (available.signum() > 0) state.creditCrafted(output.getKey(), pattern.details(), available);
        }
    }

    private static PlannerAmount consumeStoredForInput(SolveState state, AEKey key, PlannerAmount requested,
            boolean ignoreComponents, MaterialDemand demand, IPatternDetails consumer,
            IPatternDetails.IInput matchingInput) {
        if (requested.signum() <= 0) return PlannerAmount.ZERO;
        if (!ignoreComponents || !(key instanceof AEItemKey wanted)) {
            PlannerAmount exact = state.stored.available(key, requested);
            if (exact.signum() > 0) {
                state.stored.remove(key, exact);
                addCounter(state.used, key, exact);
                if (demand == null) state.provenance.allocatePending(key, key, MaterialSource.Stock.INSTANCE, exact);
                else state.provenance.allocate(demand, key, MaterialSource.Stock.INSTANCE, exact);
            }
            return exact;
        }
        PlannerAmount remaining = requested;
        PlannerAmount consumed = PlannerAmount.ZERO;
        for (AEKey storedKey : state.stored.keysSnapshot()) {
            if (remaining.isZero() || !(storedKey instanceof AEItemKey candidate)
                    || candidate.getItem() != wanted.getItem()) continue;
            if (!cn.dancingsnow.neoecoae.crafting.ECOProcessingComponentMatching
                    .isValid(consumer, matchingInput, key, storedKey, null)) continue;
            PlannerAmount take = state.stored.available(storedKey, remaining);
            if (take.signum() <= 0) continue;
            state.stored.remove(storedKey, take);
            addCounter(state.used, storedKey, take);
            if (demand == null) state.provenance.allocatePending(key, storedKey, MaterialSource.Stock.INSTANCE, take);
            else state.provenance.allocate(demand, storedKey, MaterialSource.Stock.INSTANCE, take);
            consumed = consumed.add(take);
            remaining = remaining.subtract(take);
        }
        return consumed;
    }

    private static void addCounter(PlannerCounter counter, AEKey key, PlannerAmount amount) {
        counter.add(key, amount);
    }

    private static void addTrace(CompiledNetwork network, SolveState state, PlannerAmount goal, ECOPlanTrace trace) {
        trace.addNode(new PlanTraceNode(PlanTraceNode.Kind.GOAL, network.goal(), null, traceLong(goal), 0, traceLong(goal),
            traceLong(state.missing.get(network.goal())), 0, PlanTraceNode.Selection.NOT_APPLICABLE, null)
            .withExact(goal.toBigInteger(), PlannerAmount.ZERO.toBigInteger(), goal.toBigInteger(),
                state.missing.get(network.goal()).toBigInteger(), PlannerAmount.ZERO.toBigInteger()));
        addMaterialTrace(state.demand, state.usedAmounts(), state.missingAmounts(), trace);
        for (var selected : state.selected.entrySet()) {
            CompiledPattern pattern = selected.getValue();
            long times = traceLong(state.patternTimes.getOrDefault(pattern.details(), PlannerAmount.ZERO));
            trace.addNode(new PlanTraceNode(PlanTraceNode.Kind.PATTERN, selected.getKey(), pattern.details(), 0, 0, 0,
                0, times, PlanTraceNode.Selection.SELECTED, null));
            for (CompiledInput input : pattern.inputs()) {
                PlannerAmount exact = input.amountPerPattern().multiply(state.patternTimes
                    .getOrDefault(pattern.details(), PlannerAmount.ZERO));
                trace.addEdge(new PlanTraceEdge(selected.getKey(), input.key(), traceLong(exact), exact.toBigInteger()));
            }
        }
        for (var entry : network.producers().entrySet()) {
            for (CompiledPattern pattern : entry.getValue()) if (!pattern.fastSupported()) {
                trace.addNode(new PlanTraceNode(PlanTraceNode.Kind.PATTERN, entry.getKey(), pattern.details(), 0, 0, 0,
                    0, 0, PlanTraceNode.Selection.UNSUPPORTED, pattern.unsupportedReason()));
                trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.UNSUPPORTED_INPUT,
                    pattern.unsupportedReason()));
            }
        }
    }

    /** The same material arithmetic also describes external DAGs that cannot be committed for execution. */
    static void addMaterialTrace(Map<AEKey, PlannerAmount> demands, Map<AEKey, PlannerAmount> inventory,
            Map<AEKey, PlannerAmount> deficits, ECOPlanTrace trace) {
        for (var demand : demands.entrySet()) {
            PlannerAmount used = inventory.getOrDefault(demand.getKey(), PlannerAmount.ZERO);
            PlannerAmount missing = deficits.getOrDefault(demand.getKey(), PlannerAmount.ZERO);
            PlannerAmount requested = demand.getValue();
            PlannerAmount toCraft = requested.subtract(used).subtract(missing).max(PlannerAmount.ZERO);
            trace.addNode(new PlanTraceNode(PlanTraceNode.Kind.MATERIAL, demand.getKey(), null, traceLong(requested),
                traceLong(used), traceLong(toCraft), traceLong(missing), 0,
                PlanTraceNode.Selection.NOT_APPLICABLE, null)
                .withExact(requested.toBigInteger(), used.toBigInteger(), toCraft.toBigInteger(),
                    missing.toBigInteger(), java.math.BigInteger.ZERO));
        }
    }

    private static boolean addExecutionRepresentabilityDiagnostics(SolveState state, ECOPlanTrace trace) {
        List<SolveState.ExecutionAmountIssue> issues = state.executionAmountIssues();
        for (var issue : issues) {
            String key = issue.key() == null ? "<pattern/plan>" : issue.key().toString();
            String producer = issue.producer() == null ? "<counter>" : issue.producer().toString();
            trace.addDiagnostic(new PlannerDiagnostic(PlannerDiagnostic.Code.EXECUTION_AMOUNT_UNREPRESENTABLE,
                "Execution amount exceeds AE2 long range: key=" + key + " producer=" + producer
                    + " pattern=" + producer + " amount=" + issue.amount() + " max=" + Long.MAX_VALUE
                    + " stage=" + issue.stage()));
        }
        return !issues.isEmpty();
    }

    private static long traceLong(PlannerAmount amount) {
        return amount.fitsLong() ? amount.longValueExact() : 0L;
    }
}
