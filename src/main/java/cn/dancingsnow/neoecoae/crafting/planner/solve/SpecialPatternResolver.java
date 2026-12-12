package cn.dancingsnow.neoecoae.crafting.planner.solve;

import cn.dancingsnow.neoecoae.crafting.amount.PlannerAmount;

import cn.dancingsnow.neoecoae.crafting.planner.result.ToolUsage;
import appeng.api.crafting.IPatternDetails;
import cn.dancingsnow.neoecoae.crafting.pattern.CraftingToolUse;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import cn.dancingsnow.neoecoae.crafting.planner.ECOCancellation;
import cn.dancingsnow.neoecoae.crafting.planner.compile.CompiledInput;
import cn.dancingsnow.neoecoae.crafting.planner.compile.CompiledNetwork;
import cn.dancingsnow.neoecoae.crafting.planner.compile.CompiledPattern;
import cn.dancingsnow.neoecoae.crafting.planner.semantic.SpecialPatternAnalysis;
import cn.dancingsnow.neoecoae.crafting.planner.provenance.MaterialSource;
import cn.dancingsnow.neoecoae.crafting.planner.provenance.MaterialDemand;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves working stock and the producer chain needed only to obtain that stock. */
public final class SpecialPatternResolver {
    private final CompiledNetwork network;
    private final SolveState state;
    private final Map<AEKey, Integer> choices;
    private final ECOCancellation cancellation;
    private final Map<AEKey, PlannerAmount> resolving = new java.util.LinkedHashMap<>();
    private final Map<AEKey, PlannerAmount> reusableStock = new java.util.LinkedHashMap<>();
    private CompiledPattern specialOwner;
    private int specialSlot = -1;

    SpecialPatternResolver(
            CompiledNetwork network,
            SolveState state,
            Map<AEKey, Integer> choices,
            ECOCancellation cancellation) {
        this.network = network;
        this.state = state;
        this.choices = choices;
        this.cancellation = cancellation;
    }

    public static PlannerAmount requiredTools(PlannerAmount uses, int capacityPerTool) {
        if (capacityPerTool <= 0) throw new IllegalArgumentException("capacityPerTool must be positive");
        return uses.ceilDiv(PlannerAmount.of(capacityPerTool));
    }

    void resolve(CompiledPattern pattern, PlannerAmount times) throws InterruptedException {
        Map<AEKey, PlannerAmount> simultaneous = new java.util.LinkedHashMap<>();
        var returned = new PlannerCounter();
        var missingReturns = new PlannerCounter();
        for (var requirement : pattern.specialAnalysis().requirements()) {
            cancellation.checkpoint();
            CompiledPattern previousOwner = specialOwner;
            int previousSlot = specialSlot;
            specialOwner = pattern;
            specialSlot = pattern.inputs().indexOf(requirement.input());
            try {
                if (consumeStoredExactReusableAlternative(
                        pattern, requirement, simultaneous, times)) {
                    continue;
                }
                if (requirement.type() == SpecialPatternAnalysis.Type.DURABILITY) {
                    resolveDurability(
                            pattern,
                            new DurabilityChoice(
                                    requirement.input().key(),
                                    requirement.input().amountPerPattern()),
                            times,
                            returned,
                            missingReturns);
                } else if (requirement.type() == SpecialPatternAnalysis.Type.REUSABLE) {
                    DurabilityChoice fallback = findDurabilityAlternative(requirement.input());
                    if (fallback != null) {
                        resolveDurability(pattern, fallback, times, returned, missingReturns);
                    } else {
                        AEKey key = requirement.input().key();
                        PlannerAmount needed = simultaneous.merge(key, requirement.input().amountPerPattern(), PlannerAmount::add);
                        PlannerAmount reserved = reusableStock.getOrDefault(key, PlannerAmount.ZERO);
                        var extra = needed.subtract(reserved).max(PlannerAmount.ZERO);
                        var missingBefore = state.missing.get(key);
                        if (extra.signum() > 0) {
                            resolveSpecialKey(
                                    pattern, key, extra, requirement.input().ignoresComponents());
                            reusableStock.put(key, needed);
                        }
                        var missing =
                                state.missing
                                        .get(key)
                                        .subtract(missingBefore)
                                        .max(PlannerAmount.ZERO)
                                        .min(extra);
                        state.missingWorkingTools.add(key, missing);
                        recordReusableUsage(
                                key,
                                extra.subtract(missing),
                                needed,
                                requirement.input().amountPerPattern(),
                                times);
                    }
                } else {
                    PlannerAmount count = requirement.type() == SpecialPatternAnalysis.Type.CONTAINER
                        ? requirement.input().amountPerPattern().multiply(times)
                        : requirement.input().amountPerPattern();
                    resolveSpecialKey(pattern, requirement.input().key(), count,
                        requirement.input().ignoresComponents());
                }
            } finally {
                specialOwner = previousOwner;
                specialSlot = previousSlot;
            }
        }
        for (var e : returned) state.returnedTools.add(e.getKey(), e.getValue());
        for (var e : missingReturns) state.missingToolReturns.add(e.getKey(), e.getValue());
    }

    private void resolveDurability(
            CompiledPattern owner,
            DurabilityChoice choice,
            PlannerAmount times,
            PlannerCounter returned,
            PlannerCounter missingReturns)
            throws InterruptedException {
        var slot = owner.inputs().get(specialSlot).source();
        var template = CraftingToolUse.acquisitionKey(slot, (AEItemKey) choice.key());
        var uses = choice.amountPerPattern().multiply(times);
        var toolItem = template.getItem();
        for (var pool : List.of(state.returnedTools, state.stored, state.missingToolReturns)) {
            var keys = pool.keysSnapshot();
            // Match the executor: finish more worn tools before starting new ones.
            keys.removeIf(k -> !(k instanceof AEItemKey i) || i.getItem() != toolItem);
            keys.sort(
                    java.util.Comparator.comparingInt(
                                    (AEKey k) -> ((AEItemKey) k).toStack(1).getDamageValue())
                            .reversed());
            for (var k : keys) {
                if (uses.isZero()) break;
                if (!(k instanceof AEItemKey key) || !CraftingToolUse.matchesMember(template, key)) continue;
                var span =
                        CraftingToolUse.trace(
                                slot,
                                template,
                                key,
                                times.min(uses).longValueSaturated(),
                                cancellation);
                long limit = span.uses();
                if (limit <= 0) continue;
                var count = pool.available(k, uses.ceilDiv(PlannerAmount.of(limit)));
                var assigned = uses.min(count.multiply(limit));
                if (assigned.isZero()) continue;
                pool.remove(k, count);
                if (pool == state.stored) {
                    state.used.add(k, count);
                    state.provenance.allocate(
                            inputDemand(owner, template, count),
                            k,
                            MaterialSource.Stock.INSTANCE,
                            count);
                }
                var family = CraftingToolUse.family(key);
                state.toolUsage.merge(
                        family,
                        new ToolUsage(
                                pool == state.stored ? count : PlannerAmount.ZERO,
                                assigned,
                                pool == state.missingToolReturns ? assigned : PlannerAmount.ZERO),
                        ToolUsage::plus);
                retainAfterUse(
                        pool == state.missingToolReturns ? missingReturns : returned,
                        slot,
                        template,
                        key,
                        span,
                        assigned);
                uses = uses.subtract(assigned);
            }
        }
        if (uses.isZero()) return;
        var span =
                CraftingToolUse.trace(
                        slot,
                        template,
                        template,
                        times.min(uses).longValueSaturated(),
                        cancellation);
        long limit = span.uses();
        if (limit <= 0) {
            state.unsupported.add(template);
            return;
        }
        var needed = uses.ceilDiv(PlannerAmount.of(limit));
        var before = state.missing.get(template);
        resolveSpecialKey(owner, template, needed, false);
        var missing =
                state.missing.get(template).subtract(before).max(PlannerAmount.ZERO).min(needed);
        var uncovered =
                uses.subtract(needed.subtract(missing).multiply(limit)).max(PlannerAmount.ZERO);
        state.toolUsage.merge(
                CraftingToolUse.family(template),
                new ToolUsage(needed.subtract(missing), uses, uncovered),
                ToolUsage::plus);
        // A missing physical tool may be reported once, but never count its future uses as
        // supplied.
        var backed = uses.subtract(uncovered);
        retainAfterUse(returned, slot, template, template, span, backed);
        retainAfterUse(missingReturns, slot, template, template, span, uncovered);
    }

    private void retainAfterUse(
            PlannerCounter pool,
            IPatternDetails.IInput slot,
            AEItemKey sample,
            AEItemKey key,
            CraftingToolUse.Span span,
            PlannerAmount assigned)
            throws InterruptedException {
        var split = assigned.divideAndRemainder(PlannerAmount.of(span.uses()));
        if (split[0].signum() > 0 && span.remainder() != null) pool.add(span.remainder(), split[0]);
        if (split[1].signum() > 0) {
            var partial =
                    CraftingToolUse.trace(
                            slot, sample, key, split[1].longValueExact(), cancellation);
            if (partial.remainder() != null) pool.add(partial.remainder(), 1L);
        }
    }

    /** Prefer any accepted ingredient that the recipe returns byte-for-byte unchanged. */
    private boolean consumeStoredExactReusableAlternative(
            CompiledPattern owner,
            SpecialPatternAnalysis.Requirement requirement,
            Map<AEKey, PlannerAmount> simultaneous,
            PlannerAmount times) {
        CompiledInput input = requirement.input();
        IPatternDetails.IInput source = input.source();
        if (source == null) return false;
        try {
            GenericStack[] possibleInputs = source.getPossibleInputs();
            int limit = possibleInputs.length;
            for (int i = 0; i < limit; i++) {
                var possible = possibleInputs[i];
                if (possible == null || possible.what() == null || possible.amount() <= 0L) continue;
                AEKey returned = source.getRemainingKey(possible.what());
                if (returned == null || !returned.equals(possible.what())) continue;
                if (!possible.what().equals(input.key()) && !source.isValid(possible.what(), null)) continue;
                PlannerAmount needed = PlannerAmount.of(possible.amount()).multiply(source.getMultiplier());
                if (needed.signum() <= 0) continue;
                needed = needed.add(simultaneous.getOrDefault(possible.what(), PlannerAmount.ZERO));
                PlannerAmount reserved = reusableStock.getOrDefault(possible.what(), PlannerAmount.ZERO);
                PlannerAmount additional = needed.subtract(reserved).max(PlannerAmount.ZERO);
                if (availableStored(possible.what(), input.ignoresComponents(), additional,
                        owner.details(), source).compareTo(additional) < 0) continue;
                if (additional.signum() > 0) {
                    MaterialDemand demand = inputDemand(owner, input.key(), additional);
                    consumeStored(possible.what(), additional, input.ignoresComponents(), demand, source);
                }
                reusableStock.put(possible.what(), reserved.max(needed));
                recordReusableUsage(
                        possible.what(),
                        additional,
                        needed,
                        PlannerAmount.of(possible.amount()).multiply(source.getMultiplier()),
                        times);
                simultaneous.put(possible.what(), needed);
                return true;
            }
        } catch (RuntimeException ignored) {
            // Keep the compiled requirement as the conservative fallback.
        }
        return false;
    }

    private void recordReusableUsage(
            AEKey key,
            PlannerAmount extra,
            PlannerAmount simultaneous,
            PlannerAmount slot,
            PlannerAmount times) {
        var held =
                reusableStock
                        .getOrDefault(key, PlannerAmount.ZERO)
                        .subtract(state.missingWorkingTools.get(key));
        var uncovered = simultaneous.subtract(held).max(PlannerAmount.ZERO).min(slot);
        state.toolUsage.merge(
                CraftingToolUse.family(key),
                new ToolUsage(extra, slot.multiply(times), uncovered.multiply(times)),
                ToolUsage::plus);
    }

    private DurabilityChoice findDurabilityAlternative(CompiledInput input) {
        IPatternDetails.IInput source = input.source();
        if (source == null) return null;
        try {
            GenericStack[] possibleInputs = source.getPossibleInputs();
            int limit = possibleInputs.length;
            for (int i = 0; i < limit; i++) {
                var possible = possibleInputs[i];
                if (!(possible.what() instanceof AEItemKey candidateKey) || possible.amount() <= 0L) continue;
                AEKey returnedKey = source.getRemainingKey(candidateKey);
                if (!(returnedKey instanceof AEItemKey returned)) continue;
                if (CraftingToolUse.wear(candidateKey, returned) <= 0) continue;
                for (var pool : List.of(state.returnedTools, state.stored, state.missingToolReturns)) {
                    for (var key : pool.keysSnapshot()) {
                        if (key instanceof AEItemKey actual && CraftingToolUse.matchesMember(candidateKey, actual)
                                && CraftingToolUse.acceptsWear(source, candidateKey, actual)) {
                            return new DurabilityChoice(candidateKey, PlannerAmount.of(possible.amount()).multiply(source.getMultiplier()));
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    private record DurabilityChoice(AEKey key, PlannerAmount amountPerPattern) {}

    private void resolveSpecialKey(CompiledPattern owner, AEKey key, PlannerAmount requested,
            boolean ignoreComponents)
            throws InterruptedException {
        if (requested.signum() <= 0) return;
        state.demand.merge(key, requested, PlannerAmount::add);
        state.demandProducers.put(key, owner.details());
        state.parents.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(owner.producedKey());

        MaterialDemand demand = inputDemand(owner, key, requested);
        IPatternDetails.IInput matchingInput = owner.inputs().get(demand.inputSlot()).source();
        PlannerAmount stored = consumeStored(key, requested, ignoreComponents, demand, matchingInput);
        requested = requested.subtract(stored);
        PlannerAmount crafted = requested.min(state.craftedAmount(key));
        if (crafted.signum() > 0) {
            state.consumeCrafted(demand, key, crafted);
            requested = requested.subtract(crafted);
        }
        if (requested.isZero()) return;
        if (network.emittable().contains(key)) {
            state.emitted.add(key, requested);
            state.provenance.allocate(demand, key, MaterialSource.Emitted.INSTANCE, requested);
            return;
        }
        PlannerAmount pending = resolving.get(key);
        if (pending != null) {
            // A non-growing conversion loop (for example block <-> dust while making a tool)
            // cannot supply its own outstanding ingredient. The fully expanded batch needs this
            // concrete quantity from outside. Keep it as a simulated material deficit, rather than
            // misclassifying supported recipes as an unsupported pattern contract.
            if (requested.compareTo(pending) >= 0 && resolving.keySet().stream().allMatch(member -> {
                CompiledPattern pattern = selectedPattern(member);
                return pattern != null && pattern.semantics().cycleSafeForStaticPlanning();
            })) state.missing.add(key, requested);
            else state.unsupported.add(key);
            return;
        }
        resolving.put(key, requested);
        try {
            CompiledPattern producer = selectedPattern(key);
            if (producer == null) {
                if (network.producersOf(key).isEmpty()) state.missing.add(key, requested);
                else state.unsupported.add(key);
                return;
            }
            state.selected.put(key, producer);
            state.provenance.allocate(demand, key, new MaterialSource.PatternOutput(producer.details(), true), requested);
            PlannerAmount times = requested.ceilDiv(producer.outputPerPattern());
            state.patternTimes.merge(producer.details(), times, PlannerAmount::add);
            state.bytes = state.bytes.add(times);
            for (var output : producer.outputs()) {
                PlannerAmount produced = PlannerAmount.of(output.amount()).multiply(times);
                if (output.what().equals(key)) produced = produced.subtract(requested);
                if (produced.signum() > 0) state.creditCrafted(output.what(), producer.details(), produced);
            }
            resolve(producer, times);
            for (CompiledInput input : producer.inputs()) {
                if (producer.specialAnalysis().excludesFromCycleGraph(input)) continue;
                resolveSpecialKey(producer, input.key(), input.amountPerPattern().multiply(times),
                    input.ignoresComponents());
            }
        } finally {
            resolving.remove(key);
        }
    }

    private MaterialDemand inputDemand(CompiledPattern owner, AEKey key, PlannerAmount amount) {
        int slot = -1;
        for (int i = 0; i < owner.inputs().size(); i++) {
            CompiledInput input = owner.inputs().get(i);
            if (input.key().equals(key)) { slot = i; break; }
        }
        // A transformed durability alternative still belongs to its original requirement's slot.
        if (slot < 0 && owner == specialOwner) slot = specialSlot;
        if (slot < 0) throw new IllegalStateException("Special input has no consumer slot: " + key);
        MaterialDemand demand = MaterialDemand.input(owner.details(), slot, key, amount);
        state.provenance.register(demand);
        return demand;
    }

    private CompiledPattern selectedPattern(AEKey key) {
        List<CompiledPattern> candidates = network.fastProducersOf(key);
        if (candidates.isEmpty()) return null;
        int choice = Math.max(0, choices.getOrDefault(key, 0));
        return candidates.get(Math.min(choice, candidates.size() - 1));
    }

    private PlannerAmount availableStored(AEKey key, boolean ignoreComponents, PlannerAmount requested,
            IPatternDetails consumer, IPatternDetails.IInput input) {
        if (!ignoreComponents || !(key instanceof AEItemKey wanted)) return state.stored.available(key, requested);
        PlannerAmount available = PlannerAmount.ZERO;
        for (var entry : state.stored.asMap().entrySet()) {
            if (entry.getKey() instanceof AEItemKey candidate && candidate.getItem() == wanted.getItem()) {
                if (!cn.dancingsnow.neoecoae.crafting.ECOProcessingComponentMatching
                        .isValid(consumer, input, key, entry.getKey(), null)) continue;
                if (state.stored.isUnbounded(entry.getKey())) return requested;
                available = available.add(entry.getValue());
            }
        }
        return available;
    }

    private PlannerAmount consumeStored(AEKey key, PlannerAmount requested, boolean ignoreComponents,
            MaterialDemand demand, IPatternDetails.IInput input) {
        if (requested.signum() <= 0) return PlannerAmount.ZERO;
        if (!ignoreComponents || !(key instanceof AEItemKey wanted)) {
            PlannerAmount exact = state.stored.available(key, requested);
            if (exact.signum() > 0) consumeExact(demand, key, exact);
            return exact;
        }
        PlannerAmount remaining = requested;
        PlannerAmount consumed = PlannerAmount.ZERO;
        for (AEKey storedKey : state.stored.keysSnapshot()) {
            if (remaining.isZero() || !(storedKey instanceof AEItemKey candidate)
                    || candidate.getItem() != wanted.getItem()) continue;
            if (!cn.dancingsnow.neoecoae.crafting.ECOProcessingComponentMatching
                    .isValid(demand.consumer(), input, key, storedKey, null)) continue;
            PlannerAmount take = state.stored.available(storedKey, remaining);
            if (take.signum() <= 0) continue;
            consumeExact(demand, storedKey, take);
            consumed = consumed.add(take);
            remaining = remaining.subtract(take);
        }
        return consumed;
    }

    private void consumeExact(MaterialDemand demand, AEKey key, PlannerAmount amount) {
        state.stored.remove(key, amount);
        state.used.add(key, amount);
        state.provenance.allocate(demand, key, MaterialSource.Stock.INSTANCE, amount);
    }
}
