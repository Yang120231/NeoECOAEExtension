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
    private static final ClassValue<Boolean> HAS_LOGIC = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try {
                type.getMethod("getLogic");
                return true;
            } catch (NoSuchMethodException | LinkageError absent) {
                return false;
            }
        }
    };
    private final ECOCraftingCPULogic owner;
    private final ECOCraftingEnergyTransaction energy;
    private final ECOCraftingDispatchAccounting accounting;
    private final Map<ICraftingProvider, Map<IPatternDetails, ProbeState>> states =
            new com.google.common.collect.MapMaker().concurrencyLevel(CACHE_CONCURRENCY).weakKeys().makeMap();
    private final Map<ICraftingProvider, Reference2ObjectOpenHashMap<IPatternDetails, Eligibility>> eligibility = new Reference2ObjectOpenHashMap<>();
    private final Reference2IntOpenHashMap<IPatternDetails> patternAttempts = new Reference2IntOpenHashMap<>();
    private long tick = Long.MIN_VALUE;
    private int attempts;

    ECOProcessingPatternDispatcher(ECOCraftingCPULogic owner, ECOCraftingEnergyTransaction energy,
            ECOCraftingDispatchAccounting accounting) { this.owner = owner; this.energy = energy; this.accounting = accounting; }
    void beginTick(long gameTick) { if (tick != gameTick) { tick = gameTick; attempts = 0; patternAttempts.clear(); } }
    void reset() { eligibility.clear(); patternAttempts.clear(); tick = Long.MIN_VALUE; attempts = 0; }

    boolean isScaledAttemptBudgetExhausted() {
        return attempts >= MAX_ATTEMPTS_PER_TICK;
    }

    /** A pattern that used its share pauses until the next tick; this is not a provider failure. */
    boolean isScaledAttemptBudgetExhausted(IPatternDetails pattern) {
        return isScaledAttemptBudgetExhausted() || patternAttempts.getInt(pattern) >= MAX_ATTEMPTS_PER_PATTERN_PER_TICK;
    }

    /** Whether a batch-capable provider may still receive a submission for this pattern this tick. */
    boolean mayAttemptBatch(ICraftingProvider provider, IPatternDetails pattern) {
        if (isScaledAttemptBudgetExhausted(pattern) || provider instanceof ECOParallelCraftingProvider
                || ECOExternalProviderBlocking.isEnabled(provider)) return false;
        var byPattern = eligibility.get(provider);
        var cached = byPattern == null ? null : byPattern.get(pattern);
        if (cached != null && tick - cached.tick() < ELIGIBILITY_CACHE_TICKS) return cached.supported();
        return ECOGtoProcessingDispatch.isBuffer(provider)
                || provider instanceof PatternProviderLogic
                || HAS_LOGIC.get(provider.getClass());
    }

    boolean claimFallbackAttempt(IPatternDetails pattern) {
        if (isScaledAttemptBudgetExhausted(pattern)) return false;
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

    boolean isScaledFallbackDeferred(ECOCraftingDispatchRequest request, ICraftingProvider provider) {
        var byPattern = states.get(provider);
        var state = byPattern == null ? null : byPattern.get(request.pattern());
        return state != null && tick < state.nextFallbackTick;
    }
    boolean supportsScaledDispatchCached(ECOCraftingDispatchRequest request, ICraftingProvider provider) {
        Reference2ObjectOpenHashMap<IPatternDetails, Eligibility> byPattern = eligibility.computeIfAbsent(provider,
                ignored -> new Reference2ObjectOpenHashMap<>());
        Eligibility cached = byPattern.get(request.pattern());
        if (cached != null && tick - cached.tick() < ELIGIBILITY_CACHE_TICKS) return cached.supported();
        boolean supported = supportsScaledDispatch(request, provider);
        byPattern.put(request.pattern(), new Eligibility(tick, supported));
        return supported;
    }
    /** Learns from fully inserted chunks; target saturation ends a visit without erasing its successes. */
    @Nullable ECOCraftingDispatchResult tryScaledDispatch(ECOCraftingDispatchRequest request,
            ICraftingProvider provider, double onePower, IEnergyService service,
            Consumer<ICraftingProvider> mark, ECOCraftingProviderDispatcher.ECOCraftingNormalPush normalPush) {
        if (ECOExternalProviderBlocking.isEnabled(provider)
                || isScaledAttemptBudgetExhausted(request.pattern()) || isScaledDispatchDeferred(request, provider)
                || !supportsScaledDispatchCached(request, provider)) return null;
        boolean gtBuffer = ECOGtoProcessingDispatch.isBuffer(provider);
        Object logic = providerLogic(provider);
        Object gtTarget = logic == null ? provider : logic;
        var inputScaling = ECOGtoProcessingDispatch.inputScaling(gtTarget);
        boolean negotiatedCapacity = gtBuffer;
        ProbeState state = states.computeIfAbsent(provider, unused -> new com.google.common.collect.MapMaker()
                .concurrencyLevel(CACHE_CONCURRENCY).weakKeys().<IPatternDetails, ProbeState>makeMap())
                .computeIfAbsent(request.pattern(), x -> new ProbeState());
        // Negotiated-capacity targets take the whole remainder; their capacity contract below bounds the chunk.
        long limit = request.allowedCrafts();
        var ramp = state.new Run();
        var planning = ECOBatchDispatchPlanning.prepare(request, provider, inputScaling);
        var outputsPerCraft = ECOFastPathStacks.copyCounter(request.outputs());
        var remaindersPerCraft = ECOFastPathStacks.copyCounter(request.remainders());
        IPatternDetails cachedExecutionPattern = null;
        long cachedCopies = 0;
        int visitAttempts = 0;
        while (ramp.owned < limit && !isScaledAttemptBudgetExhausted(request.pattern())
                && visitAttempts < MAX_ATTEMPTS_PER_VISIT && !provider.isBusy()) {
            claimAttempt(request.pattern());
            visitAttempts++;
            long offer = negotiatedCapacity ? limit - ramp.owned
                    : ramp.offer(limit - ramp.owned, !state.adaptive && isDirectOnly(logic), tick);
            var plan = planning.plan(offer, limit - ramp.owned, onePower, service, ECOBatchMode.LINEAR);
            if (plan == null) {
                ramp.pause(tick);
                break;
            }
            if (negotiatedCapacity) {
                long capacity = ECOGtoProcessingDispatch.maxOperations(gtTarget, request.pattern(),
                        request.inputs(), plan.craftCount());
                if (capacity == 0) {
                    ramp.pause(tick);
                    break;
                }
                if (capacity < plan.craftCount()) {
                    plan = planning.plan(capacity, limit - ramp.owned, onePower, service, ECOBatchMode.LINEAR);
                    if (plan == null) {
                        ramp.pause(tick);
                        break;
                    }
                }
            }
            offer = plan.craftCount();
            if (cachedCopies != offer) {
                cachedExecutionPattern = offer == 1 ? request.pattern()
                        : new ECOProcessingExecutionPattern(request.pattern(), offer, inputScaling);
                cachedCopies = offer;
            }
            IPatternDetails executionPattern = cachedExecutionPattern;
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
                            if (executionPattern == null) return ECOBatchAdmission.rejected(StopReason.TARGET_UNAVAILABLE);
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
                return null;
            } catch (RuntimeException failure) {
                request.job().failPermanently("SCALED_BATCH_SETTLEMENT_FAILURE");
                throw failure;
            }
            if (admission.status() != ECOBatchAdmission.Status.ACCEPTED) {
                if (negotiatedCapacity) {
                    ramp.pause(tick);
                } else if (ramp.record(offer, admission, tick)) continue;
                break;
            }
            try {
                accounting.apply(request, scaledResult(outputsPerCraft, remaindersPerCraft,
                        admission.acceptedCrafts()), () -> {}, provider);
            } catch (RuntimeException failure) {
                request.job().failPermanently("POST_ACCEPT_PROCESSING_ACCOUNTING_FAILURE");
                throw failure;
            }
            if (!ramp.record(offer, admission, tick)) break;
        }
        // Every accepted chunk is already settled. The caller only consumes the accepted count;
        // rebuilding aggregate long stacks here would overflow perfectly valid exact orders.
        return ramp.owned > 0 ? ECOCraftingDispatchResult.batch(ramp.owned, List.of(), List.of()) : null;
    }

    private static ECOCraftingDispatchResult scaledResult(List<GenericStack> outputsPerCraft,
            List<GenericStack> remaindersPerCraft, long copies) {
        return ECOCraftingDispatchResult.batch(copies,
                ECOBatchCraftingHelper.multiply(outputsPerCraft, copies),
                ECOBatchCraftingHelper.multiply(remaindersPerCraft, copies));
    }

    private static boolean isDirectOnly(Object logic) {
        if (!(logic instanceof PatternProviderLogicAccessor accessor)) return false;
        var host = accessor.neoecoae$getHost().getBlockEntity();
        if (!(host.getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return false;
        boolean direct = false;
        for (var direction : accessor.neoecoae$getActiveSides()) {
            var pos = host.getBlockPos().relative(direction);
            if (!level.isLoaded(pos)) continue;
            var side = direction.getOpposite();
            var target = level.getBlockEntity(pos);
            var machine = appeng.api.implementations.blockentities.ICraftingMachine.of(level, pos, side, target);
            if (machine != null && machine.acceptsPlans()) {
                direct = true;
            } else if (appeng.helpers.patternprovider.PatternProviderTarget.get(level, pos, target, side,
                    appeng.api.networking.security.IActionSource.empty()) != null) {
                return false;
            }
        }
        return direct;
    }

    private static boolean fullyInserted(Object logic) {
        return logic instanceof PatternProviderLogicAccessor accessor && accessor.neoecoae$getSendList().isEmpty();
    }

    private static boolean isProcessingPattern(Object pattern) {
        return pattern instanceof AEProcessingPattern;
    }

    private static Object providerLogic(ICraftingProvider provider) {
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
    static final class ProbeState {
        private static final int MIN_INTERVAL = 20;
        private static final int MAX_INTERVAL = 320;
        long remembered;
        long upper;
        long nextProbeTick;
        private int steadySuccesses;
        long nextDispatchTick = Long.MIN_VALUE;
        long nextFallbackTick = Long.MIN_VALUE;
        private long lastSuccess = Long.MIN_VALUE;
        private int interval = MIN_INTERVAL;
        private int misses;
        private boolean adaptive;

        private long candidate(long tick) {
            if (remembered == 0) return 1;
            long growth = remembered >= Integer.MAX_VALUE / 4L ? Integer.MAX_VALUE : remembered * 4;
            if (upper == 0 || upper > growth) return growth;
            if (upper - remembered > 1) return remembered + (upper - remembered) / 2;
            return steadySuccesses >= 4 && tick >= nextProbeTick && lastSuccess != tick ? upper : remembered;
        }

        private void narrow(long rejected, long tick) {
            if (upper == 0 || rejected < upper) upper = rejected;
            if (upper - remembered == 1) {
                steadySuccesses = 0;
                nextProbeTick = tick + interval;
                interval = Math.min(MAX_INTERVAL, interval * 2);
            }
        }

        final class Run {
            long owned;
            private boolean recovery;
            private boolean single;
            private boolean full;

            long offer(long remaining, boolean direct, long tick) {
                full = direct && !adaptive && !single;
                if (full) return remaining;
                long target = single ? 1 : recovery ? Math.max(1, remembered) : candidate(tick);
                return Math.min(remaining, target);
            }

            void pause(long tick) {
                nextDispatchTick = nextFallbackTick = tick + 1;
            }

            boolean record(long offered, ECOBatchAdmission admission, long tick) {
                boolean filled = owned > 0 || lastSuccess == tick;
                owned += admission.acceptedCrafts();
                if (admission.canRepeatSingle()) {
                    single = true;
                    return true;
                }
                long inserted = admission.fullyInsertedCrafts();
                if (inserted > 0 && !full && !single && inserted >= remembered) {
                    adaptive = true;
                    misses = 0;
                    if (inserted > remembered) {
                        remembered = inserted;
                        interval = MIN_INTERVAL;
                        if (remembered >= upper) upper = 0;
                        else if (upper - remembered == 1) narrow(upper, tick);
                    } else if (inserted == offered && steadySuccesses < 4) {
                        steadySuccesses++;
                    }
                }
                if (inserted == offered) {
                    lastSuccess = tick;
                    if (!admission.canContinue() || recovery) {
                        pause(tick);
                        return false;
                    }
                    return true;
                }
                boolean rejected = admission.status() == ECOBatchAdmission.Status.REJECTED
                        && admission.stopReason() == StopReason.CAPACITY;
                boolean limited = admission.acceptedCrafts() > 0 && (admission.stopReason() == StopReason.BUFFERED
                        || admission.stopReason() == StopReason.CAPACITY);
                if (filled || single || recovery || (!rejected && !limited)) {
                    pause(tick);
                    return false;
                }
                if (offered > remembered && offered > 1) {
                    adaptive = true;
                    narrow(offered, tick);
                } else if (offered == remembered && offered > 1 && ++misses >= 3) {
                    upper = offered;
                    remembered = 0;
                    misses = 0;
                    interval = MIN_INTERVAL;
                }
                if (!rejected || offered <= 1) {
                    pause(tick);
                    return false;
                }
                recovery = remembered > 0;
                single = offered <= remembered;
                return true;
            }
        }
    }
}
