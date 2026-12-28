package cn.dancingsnow.neoecoae.crafting.execution;

import cn.dancingsnow.neoecoae.crafting.execution.batch.*;
import cn.dancingsnow.neoecoae.api.me.provider.ECOIndeterminateBatchException;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.KeyCounter;
import appeng.api.stacks.GenericStack;
import appeng.crafting.pattern.AEProcessingPattern;
import appeng.helpers.patternprovider.PatternProviderLogic;
import cn.dancingsnow.neoecoae.mixins.ae2.accessor.PatternProviderLogicAccessor;
import cn.dancingsnow.neoecoae.crafting.execution.fastpath.ECOBatchCraftingHelper;
import cn.dancingsnow.neoecoae.crafting.execution.fastpath.ECOFastPathStacks;
import cn.dancingsnow.neoecoae.compat.ae2.ECOProviderPatternIntrospection;
import cn.dancingsnow.neoecoae.crafting.execution.batch.ECOBatchAdmission.StopReason;
import cn.dancingsnow.neoecoae.compat.ae2.ECOProcessingExecutionPattern;
import cn.dancingsnow.neoecoae.compat.ae2.ECOExternalProviderBlocking;
import cn.dancingsnow.neoecoae.compat.gto.ECOGtoProcessingDispatch;
import cn.dancingsnow.neoecoae.api.me.provider.ECOParallelCraftingProvider;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.jetbrains.annotations.Nullable;

/**
 * ECO owns processing batch growth; GTO and native AE2 providers transport the selected batch.
 *
 * <p>The per-tick budget counts provider submissions, never crafts: one negotiated-capacity GT buffer push carrying
 * a billion copies costs one attempt. Batch size comes from the task, materials, energy, cycle seeds, the target's
 * capacity contract and numeric bounds.
 */
final class ECOProcessingPatternDispatcher {
    private static final long ELIGIBILITY_CACHE_TICKS = 10L;
    private static final int CACHE_CONCURRENCY = 1;
    static final int MAX_ATTEMPTS_PER_TICK = 64;
    /** One continuously accepting pattern may use half of a tick; other ready tasks keep the rest. */
    static final int MAX_ATTEMPTS_PER_PATTERN_PER_TICK = MAX_ATTEMPTS_PER_TICK / 2;
    static final int MAX_ATTEMPTS_PER_VISIT = 32;
    private final ECOCraftingEnergyTransaction energy;
    private final ECOCraftingDispatchAccounting accounting;
    private final Map<ICraftingProvider, Map<IPatternDetails, ProbeState>> states =
            new com.google.common.collect.MapMaker().concurrencyLevel(CACHE_CONCURRENCY).weakKeys().makeMap();
    private final Map<ICraftingProvider, Reference2ObjectOpenHashMap<IPatternDetails, Eligibility>> eligibility = new Reference2ObjectOpenHashMap<>();
    private final Reference2IntOpenHashMap<IPatternDetails> patternAttempts = new Reference2IntOpenHashMap<>();
    private long tick = Long.MIN_VALUE;
    private int attempts;

    ECOProcessingPatternDispatcher(ECOCraftingEnergyTransaction energy, ECOCraftingDispatchAccounting accounting) {
        this.energy = energy;
        this.accounting = accounting;
    }

    void beginTick(long gameTick) {
        if (tick != gameTick) {
            tick = gameTick;
            attempts = 0;
            patternAttempts.clear();
        }
    }

    void reset() {
        eligibility.clear();
        patternAttempts.clear();
        states.clear();
        tick = Long.MIN_VALUE;
        attempts = 0;
    }

    boolean isScaledAttemptBudgetExhausted() {
        return attempts >= MAX_ATTEMPTS_PER_TICK;
    }

    /** A pattern that used its share pauses until the next tick; this is not a provider failure. */
    boolean isScaledAttemptBudgetExhausted(IPatternDetails pattern) {
        return isScaledAttemptBudgetExhausted() || patternAttempts.getInt(pattern) >= MAX_ATTEMPTS_PER_PATTERN_PER_TICK;
    }

    boolean claimFallbackAttempt(IPatternDetails pattern) {
        if (isScaledAttemptBudgetExhausted(pattern)) {
            return false;
        }
        claimAttempt(pattern);
        return true;
    }

    private void claimAttempt(IPatternDetails pattern) {
        attempts++;
        patternAttempts.addTo(pattern, 1);
    }

    boolean isScaledDispatchDeferred(ECOCraftingDispatchRequest request, ICraftingProvider provider) {
        var byPattern = states.get(provider);
        var state = byPattern == null ? null : byPattern.get(request.pattern());
        return state != null && tick < state.nextDispatchTick;
    }

    boolean supportsScaledDispatchCached(ECOCraftingDispatchRequest request, ICraftingProvider provider) {
        Reference2ObjectOpenHashMap<IPatternDetails, Eligibility> byPattern = eligibility.computeIfAbsent(provider,
                ignored -> new Reference2ObjectOpenHashMap<>());
        Eligibility cached = byPattern.get(request.pattern());
        if (cached != null && tick - cached.tick() < ELIGIBILITY_CACHE_TICKS) {
            return cached.supported();
        }
        boolean supported = supportsScaledDispatch(request, provider);
        byPattern.put(request.pattern(), new Eligibility(tick, supported));
        return supported;
    }
    /** Learns from fully inserted chunks; target saturation ends a visit without erasing its successes. */
    long tryScaledDispatch(
            ECOCraftingDispatchRequest request,
            ICraftingProvider provider,
            double onePower,
            IEnergyService service,
            Consumer<ICraftingProvider> mark,
            ECOCraftingProviderDispatcher.ECOCraftingNormalPush normalPush,
            ECOCraftingDispatchBudget budget
    ) {
        if (ECOExternalProviderBlocking.isEnabled(provider)
                || isScaledAttemptBudgetExhausted(request.pattern()) || isScaledDispatchDeferred(request, provider)
                || !supportsScaledDispatchCached(request, provider)) {
            return 0;
        }
        boolean gtBuffer = ECOGtoProcessingDispatch.isBuffer(provider);
        var logic = providerLogic(provider);
        var inputScaling = gtBuffer ? ECOGtoProcessingDispatch.inputScaling(provider) : ECOBatchInputScaling.LINEAR;
        ProbeState state = states.computeIfAbsent(provider, unused -> new com.google.common.collect.MapMaker()
                .concurrencyLevel(CACHE_CONCURRENCY).weakKeys().<IPatternDetails, ProbeState>makeMap())
                .computeIfAbsent(request.pattern(), x -> new ProbeState());
        // Negotiated-capacity targets take the whole remainder; their capacity contract below bounds the chunk.
        long limit = request.allowedCrafts();
        long offerLimit = Math.min(limit, state.nextOffer);
        var planning = ECOBatchDispatchPlanning.prepare(request, provider, inputScaling);
        var outputsPerCraft = ECOFastPathStacks.copyCounter(request.outputs());
        var remaindersPerCraft = ECOFastPathStacks.copyCounter(request.remainders());
        int visitAttempts = 0;
        while (!isScaledAttemptBudgetExhausted(request.pattern())
                && visitAttempts < MAX_ATTEMPTS_PER_VISIT && !provider.isBusy()) {
            claimAttempt(request.pattern());
            visitAttempts++;
            long offer = gtBuffer ? limit : offerLimit;
            var plan = planning.plan(offer, limit, onePower, service, ECOBatchMode.LINEAR);
            if (plan == null) {
                state.pause(tick);
                break;
            }
            if (gtBuffer) {
                long capacity = ECOGtoProcessingDispatch.maxOperations(provider, request.pattern(),
                        request.inputs(), plan.craftCount());
                if (capacity == 0) {
                    state.pause(tick);
                    break;
                }
                if (capacity < plan.craftCount()) {
                    plan = planning.plan(capacity, limit, onePower, service, ECOBatchMode.LINEAR);
                    if (plan == null) {
                        state.pause(tick);
                        break;
                    }
                }
            }
            offer = plan.craftCount();
            boolean jointSimulation = !gtBuffer && ECOProcessingExecutionPattern.hasMultipleItems(request.inputs());
            IPatternDetails executionPattern = offer > 1 || jointSimulation
                    ? new ECOProcessingExecutionPattern(request.pattern(), offer, inputScaling)
                    : request.pattern();
            var dispatchPlan = plan;
            ECOBatchAdmission admission;
            try {
                admission = ECOBatchExecutor.execute(plan, request.inputs(), request.outputs(), request.remainders(),
                        request.inventory(), request.level(), request.job().link.getCraftingID(),
                        () -> energy.reserve(service, onePower, dispatchPlan.craftCount()), batch -> {
                            mark.accept(provider);
                            if (gtBuffer) {
                                return ECOGtoProcessingDispatch.pushBuffer(provider, request.pattern(),
                                        executionPattern, batch.inputCounters())
                                        ? ECOBatchAdmission.accepted(batch.craftCount(), batch.craftCount(), StopReason.NONE)
                                        : ECOBatchAdmission.rejected(provider.isBusy()
                                                ? StopReason.TARGET_UNAVAILABLE : StopReason.CAPACITY);
                            }
                            var scaledRequest = new ECOCraftingDispatchRequest(request.job(), request.candidate(), executionPattern,
                                    batch.inputCounters(), batch.outputCounter(), batch.remainderCounter(),
                                    batch.craftCount(), request.inventory(), request.level());
                            if (!normalPush.push(scaledRequest, provider)) {
                                return ECOBatchAdmission.rejected(provider.isBusy()
                                        ? StopReason.TARGET_UNAVAILABLE : StopReason.CAPACITY);
                            }
                            boolean inserted = fullyInserted(logic);
                            return ECOBatchAdmission.accepted(batch.craftCount(), inserted ? batch.craftCount() : 0L,
                                    inserted ? StopReason.NONE : StopReason.BUFFERED);
                        }, inputScaling);
            } catch (ECOIndeterminateBatchException failure) {
                request.job().failPermanently("AMBIGUOUS_SCALED_PROVIDER_OWNERSHIP");
                return 0;
            } catch (RuntimeException failure) {
                request.job().failPermanently("SCALED_BATCH_SETTLEMENT_FAILURE");
                throw failure;
            }
            if (admission.status() != ECOBatchAdmission.Status.ACCEPTED) {
                if (gtBuffer || admission.stopReason() != StopReason.CAPACITY || offer <= 1
                        || !(executionPattern instanceof ECOProcessingExecutionPattern scaled)) {
                    state.pause(tick);
                    break;
                }
                offerLimit = state.shrink(offer, scaled.retryLimit());
                if (!budget.hasTime()) {
                    state.pause(tick);
                    break;
                }
                continue;
            }
            try {
                accounting.apply(request, scaledResult(outputsPerCraft, remaindersPerCraft,
                        admission.acceptedCrafts()), () -> {}, provider);
            } catch (RuntimeException failure) {
                request.job().failPermanently("POST_ACCEPT_PROCESSING_ACCOUNTING_FAILURE");
                throw failure;
            }
            state.accept(offer, limit, admission, tick);
            return admission.acceptedCrafts();
        }
        return 0;
    }

    private static ECOCraftingDispatchResult scaledResult(List<GenericStack> outputsPerCraft,
            List<GenericStack> remaindersPerCraft, long copies) {
        return ECOCraftingDispatchResult.batch(copies,
                ECOBatchCraftingHelper.multiply(outputsPerCraft, copies),
                ECOBatchCraftingHelper.multiply(remaindersPerCraft, copies));
    }

    private static boolean fullyInserted(@Nullable Object logic) {
        return logic instanceof PatternProviderLogicAccessor accessor && accessor.neoecoae$getSendList().isEmpty();
    }

    private static boolean isProcessingPattern(Object pattern) {
        return pattern instanceof AEProcessingPattern;
    }

    private static @Nullable Object providerLogic(ICraftingProvider provider) {
        if (provider instanceof PatternProviderLogic) return provider;
        try {
            return provider.getClass().getMethod("getLogic").invoke(provider);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    /**
     * Selects GTO buffers and AE2 providers for ECO-owned aggregate submission.
     * Public buffer routing retains its catalog identity; only physical emission is scaled.
     * Acceptance transfers the entire chunk; the send buffer separately determines capacity proof.
     */
    static boolean supportsScaledDispatch(ECOCraftingDispatchRequest request, ICraftingProvider provider) {
        if (ECOExternalProviderBlocking.isEnabled(provider)) return false;
        if (provider instanceof ECOParallelCraftingProvider) return false;
        if (ECOGtoProcessingDispatch.isBuffer(provider)) {
            return request.pattern() instanceof AEProcessingPattern
                    && request.pattern().supportsPushInputsToExternalInventory()
                    && request.pattern().getInputs().length > 0 && request.pattern().getOutputs().length > 0
                    && ECOGtoProcessingDispatch.supportsInputs(request.inputs());
        }
        // A successful push can still own overflow. Require a live observation of AE2's send buffer.
        Object providerLogic = providerLogic(provider);
        boolean ae2Logic = providerLogic instanceof PatternProviderLogic
                && providerLogic instanceof PatternProviderLogicAccessor;
        if (!ae2Logic) return false;
        IPatternDetails base = ECOProviderPatternIntrospection.unwrap(request.pattern());
        if (!isProcessingPattern(base)
                || base != request.pattern()
                || request.pattern().getInputs().length == 0
                || request.pattern().getOutputs().length == 0
                || !request.pattern().supportsPushInputsToExternalInventory()) return false;
        // GTO's provider hands one push to a single target that accepts all inputs, so it stays atomic here.
        return true;
    }

    private record Eligibility(long tick, boolean supported) { }

    private static final class ProbeState {
        long nextOffer = Long.MAX_VALUE;
        long lastAccepted;
        long rejected;
        long nextDispatchTick = Long.MIN_VALUE;

        void pause(long tick) {
            nextDispatchTick = tick + 1;
        }

        long shrink(long offer, long capacity) {
            rejected = offer;
            if (lastAccepted >= offer) {
                lastAccepted = 0;
            }
            // Use a measured per-side limit when available. A total refusal provides only an upper bound.
            nextOffer = capacity > 0 && capacity < offer
                    ? capacity
                    : Math.max(1, lastAccepted + (offer - lastAccepted) / 2);
            return nextOffer;
        }

        void accept(long offer, long limit, ECOBatchAdmission admission, long tick) {
            if (!admission.canContinue() || admission.fullyInsertedCrafts() < offer) {
                pause(tick);
            }
            if (offer == limit || offer >= rejected) {
                nextOffer = Long.MAX_VALUE;
                lastAccepted = 0;
                rejected = 0;
                return;
            }
            lastAccepted = offer;
            nextOffer = offer + Math.max(1, (rejected - offer) / 2);
        }
    }
}
