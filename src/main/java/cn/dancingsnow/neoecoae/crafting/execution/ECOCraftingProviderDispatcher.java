package cn.dancingsnow.neoecoae.crafting.execution;

import cn.dancingsnow.neoecoae.api.me.diagnostics.ECOPatternPushDiagnostics;
import cn.dancingsnow.neoecoae.crafting.execution.batch.*;
import cn.dancingsnow.neoecoae.api.me.provider.ECOIndeterminateBatchException;

import cn.dancingsnow.neoecoae.crafting.amount.PlannerAmount;
import cn.dancingsnow.neoecoae.compat.ae2.ECOProcessingExecutionPattern;
import java.util.List;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.energy.IEnergyService;
import appeng.crafting.execution.CraftingCpuHelper;
import cn.dancingsnow.neoecoae.crafting.execution.fastpath.ECOBatchCraftingHelper;
import cn.dancingsnow.neoecoae.crafting.execution.fastpath.ECOFastPathStacks;
import cn.dancingsnow.neoecoae.api.me.provider.ECOParallelCraftingProviders;
import cn.dancingsnow.neoecoae.compat.ae2.ECOExternalProviderBlocking;
import appeng.hooks.ticking.TickHandler;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tries providers in the already-selected order. This is the boundary between task scheduling and provider-level
 * dispatch. Every selected lane plans and commits through execution.batch; this class only selects adapters
 * and applies the CPU ledger after acceptance. It does not own material or energy transactions.
 */
final class ECOCraftingProviderDispatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger("neoecoae.dispatch");
    private final ECOCraftingCPULogic owner;
    private final ECOCraftingFastPathDispatcher fastPath;
    private final ECOProcessingPatternDispatcher processing;
    private final ECOCraftingEnergyTransaction energyTransaction;
    private final ECOCraftingDispatchAccounting accounting;

    ECOCraftingProviderDispatcher(ECOCraftingCPULogic owner, ECOCraftingFastPathDispatcher fastPath,
            ECOCraftingEnergyTransaction energyTransaction, ECOCraftingDispatchAccounting accounting) {
        this.owner = owner;
        this.fastPath = fastPath;
        this.processing = new ECOProcessingPatternDispatcher(energyTransaction, accounting);
        this.energyTransaction = energyTransaction;
        this.accounting = accounting;
    }

    void beginTick(long gameTick) {
        processing.beginTick(gameTick);
    }

    void reset() {
        processing.reset();
    }

    private boolean smartDoublingEnabled() {
        if (owner == null) {
            return true;
        }
        var settings = cn.dancingsnow.neoecoae.api.me.network.ECOCraftingNetworkSettings.of(owner.cpu.getGrid());
        return settings == null || settings.neoecoae$isSmartDoublingEnabled();
    }

    void observeProcessingTarget(ExecutingCraftingJob job, IPatternDetails pattern, ICraftingProvider provider) {
        if (owner != null) {
            owner.getProcessingMonitor().considered(job.link.getCraftingID(), pattern, provider);
        }
    }

    PlannerAmount dispatchCandidate(
            ECOCraftingDispatchRequest request,
            List<ICraftingProvider> providers,
            IEnergyService energyService,
            ECODispatchStallDiagnostics diagnostics,
            Consumer<ICraftingProvider> markProviderAttempt,
            Runnable markNormalResume,
            ECOCraftingNormalPush normalPush,
            ECOCraftingDispatchBudget budget
    ) {
        boolean smartDoubling = smartDoublingEnabled();
        double singlePower = CraftingCpuHelper.calculatePatternPower(request.inputs());

        for (var provider : providers) {
            boolean blocking = ECOExternalProviderBlocking.isEnabled(provider);
            if (!blocking && request.job().exactOrder) {
                var exact = fastPath.tryExactDispatch(
                        request, provider,
                        singlePower, energyService,
                        markProviderAttempt
                );
                if (exact != null) {
                    return exact;
                }
                if (request.job().suspended) {
                    return PlannerAmount.ZERO;
                }
            }
            boolean scaledProvider = !blocking
                    && smartDoubling
                    && processing.supportsScaledDispatchCached(request, provider);
            if (scaledProvider) {
                if (processing.isScaledAttemptBudgetExhausted(request.pattern())) {
                    // Exhausted submissions pause this pattern until the next tick; the provider did not fail.
                    diagnostics.budget();
                    continue;
                }
                if (processing.isScaledDispatchDeferred(request, provider)) {
                    continue;
                }
                long accepted = processing.tryScaledDispatch(
                        request, provider, singlePower, energyService,
                        markProviderAttempt, normalPush, budget
                );
                if (accepted > 0) {
                    return PlannerAmount.of(accepted);
                }
                if (request.job().suspended) {
                    return PlannerAmount.ZERO;
                }
                // A full or busy target already refused its smallest offer. Keep the next probe for another tick.
                if (processing.isScaledDispatchDeferred(request, provider)) {
                    continue;
                }
            }

            var fastResult = blocking ? null : fastPath.tryDispatch(
                    request, provider, singlePower, energyService, diagnostics, markProviderAttempt);
            if (fastResult != null) {
                return PlannerAmount.of(fastResult.acceptedCrafts());
            }
            if (request.job().suspended) {
                return PlannerAmount.ZERO;
            }

            var parallelResult = blocking ? null : tryDispatchOrdinaryBatch(
                    request, provider,
                    singlePower, energyService,
                    diagnostics, markProviderAttempt, markNormalResume
            );
            if (parallelResult != null) {
                return parallelResult;
            }

            // A batch is an optional optimization. If it is unavailable, rejected, or dynamically ambiguous,
            // the same provider still receives the normal one-copy fallback.
            if (cn.dancingsnow.neoecoae.compat.gto.ECOGtoProcessingDispatch.isBuffer(provider)
                    && cn.dancingsnow.neoecoae.compat.gto.ECOGtoProcessingDispatch.maxOperations(
                        provider, request.pattern(), request.inputs(), 1) == 0) {
                continue;
            }

            var plan = ECOBatchDispatchPlanning.plan(request, provider, 1, 1, singlePower,
                    energyService, ECOBatchMode.SINGLE);
            if (plan == null) {
                continue;
            }
            if (scaledProvider && !processing.claimFallbackAttempt(request.pattern())) {
                diagnostics.budget();
                continue;
            }
            ECOBatchAdmission admission;
            try {
                admission = ECOBatchExecutor.execute(plan, request.inputs(), request.outputs(), request.remainders(),
                        request.inventory(), request.level(), request.job().link.getCraftingID(),
                        () -> energyTransaction.reserve(energyService, singlePower, plan.craftCount()), batch -> {
                            markProviderAttempt.accept(provider);
                            diagnostics.probe();
                            markNormalResume.run();
                            if (diagnostics.isActive()) {
                                clearProviderDiagnostics(provider);
                            }
                            var original = batch.identity().originalPattern();
                            boolean jointSimulation = scaledProvider
                                    && ECOProcessingExecutionPattern.hasMultipleItems(batch.inputCounters());
                            IPatternDetails pattern = jointSimulation
                                    ? new ECOProcessingExecutionPattern(original, 1)
                                    : original;
                            var single = new ECOCraftingDispatchRequest(request.job(), request.candidate(),
                                    pattern, batch.inputCounters(), batch.outputCounter(),
                                    batch.remainderCounter(), batch.craftCount(), request.inventory(), request.level());
                            return normalPush.push(single, provider)
                                    ? ECOBatchAdmission.accepted(1, false) : ECOBatchAdmission.rejected();
                        });
            } catch (ECOIndeterminateBatchException failure) {
                failAmbiguousDispatch(request, provider, "ordinary", failure);
                return PlannerAmount.ZERO;
            } catch (RuntimeException failure) {
                request.job().failPermanently("ORDINARY_BATCH_SETTLEMENT_FAILURE");
                throw failure;
            }
            if (admission.status() != ECOBatchAdmission.Status.ACCEPTED) {
                diagnostics.pushRejected(request.pattern(), provider);
                continue;
            }
            try {
                accounting.apply(
                        request, ECOCraftingDispatchResult.single(request.outputs(), request.remainders()),
                        () -> {},
                        provider
                );
            } catch (RuntimeException failure) {
                request.job().failPermanently("POST_ACCEPT_ORDINARY_ACCOUNTING_FAILURE");
                throw failure;
            }
            diagnostics.progress(TickHandler.instance().getCurrentTick());
            return PlannerAmount.ONE;
        }

        return PlannerAmount.ZERO;
    }

    /**
     * Ordinary-path batch dispatch for providers that explicitly own a parallel queue. This does not use the
     * FastPath cache or any FastPath recipe proof; the provider validates the complete scaled input contract.
     */
    @Nullable
    private PlannerAmount tryDispatchOrdinaryBatch(
            ECOCraftingDispatchRequest request,
            ICraftingProvider provider,
            double singlePower,
            IEnergyService energyService,
            ECODispatchStallDiagnostics diagnostics,
            Consumer<ICraftingProvider> markProviderAttempt,
            Runnable markNormalResume) {
        var parallelProvider = ECOParallelCraftingProviders.find(provider);
        if (parallelProvider == null) {
            return null;
        }

        int providerCapacity;
        try {
            providerCapacity = parallelProvider.eco$getAvailableParallelSlots();
        } catch (RuntimeException unavailable) {
            return null;
        }
        var plan = ECOBatchDispatchPlanning.plan(request, provider, providerCapacity, Long.MAX_VALUE,
                singlePower, energyService, ECOBatchMode.LINEAR);
        if (plan == null) {
            return null;
        }
        ECOBatchAdmission admission;
        try {
            admission = ECOBatchExecutor.execute(plan, request.inputs(), request.outputs(), request.remainders(),
                    request.inventory(), request.level(), request.job().link.getCraftingID(),
                    () -> energyTransaction.reserve(energyService, singlePower, plan.craftCount()), batch -> {
                        markProviderAttempt.accept(provider);
                        diagnostics.probe();
                        markNormalResume.run();
                        return parallelProvider.eco$pushPatternBatch(batch.identity().originalPattern(),
                                batch.inputCounters(), batch.craftCount(), batch.jobId())
                                ? ECOBatchAdmission.accepted(batch.craftCount(), false) : ECOBatchAdmission.rejected();
                    });
        } catch (ECOIndeterminateBatchException failure) {
            failAmbiguousDispatch(request, provider, "parallel", failure);
            return PlannerAmount.ZERO;
        } catch (RuntimeException failure) {
            request.job().failPermanently("PARALLEL_BATCH_SETTLEMENT_FAILURE");
            throw failure;
        }
        if (admission.status() != ECOBatchAdmission.Status.ACCEPTED) {
            diagnostics.pushRejected(request.pattern(), provider);
            return null;
        }
        long accepted = admission.acceptedCrafts();
        var result = ECOCraftingDispatchResult.batch(accepted,
                ECOBatchCraftingHelper.multiply(ECOFastPathStacks.copyCounter(request.outputs()), accepted),
                ECOBatchCraftingHelper.multiply(ECOFastPathStacks.copyCounter(request.remainders()), accepted));
        try {
            accounting.apply(request, result, () -> {}, provider);
        } catch (RuntimeException failure) {
            request.job().failPermanently("POST_ACCEPT_PARALLEL_ACCOUNTING_FAILURE");
            throw failure;
        }
        diagnostics.progress(TickHandler.instance().getCurrentTick());
        return PlannerAmount.of(accepted);
    }

    private static void failAmbiguousDispatch(ECOCraftingDispatchRequest request, ICraftingProvider provider,
            String path, RuntimeException failure) {
        String reason = "AMBIGUOUS_" + path.toUpperCase(java.util.Locale.ROOT) + "_PROVIDER_OWNERSHIP";
        request.job().failPermanently(reason);
        LOGGER.error("ECO {} provider {} threw after dispatch began; the job is suspended without replaying inputs",
                path, provider.getClass().getName(), failure);
    }

    private static void clearProviderDiagnostics(ICraftingProvider provider) {
        if (provider instanceof ECOPatternPushDiagnostics diagnostics) {
            try {
                diagnostics.neoecoae$clearPushDiagnostics();
            } catch (RuntimeException ignored) {
                // Observability must not prevent dispatch or interfere with ownership transfer.
            }
        }
    }

    @FunctionalInterface
    interface ECOCraftingNormalPush {
        boolean push(ECOCraftingDispatchRequest request, ICraftingProvider provider);
    }
}
