package cn.dancingsnow.neoecoae.compat.ae2;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.*;
import cn.dancingsnow.neoecoae.api.me.pattern.ECOPatternWrappers;
import cn.dancingsnow.neoecoae.crafting.execution.fastpath.ECOBatchCraftingHelper;
import cn.dancingsnow.neoecoae.crafting.execution.batch.ECOBatchInputScaling;
import appeng.api.config.Actionable;
import appeng.helpers.patternprovider.PatternProviderTarget;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.Level;

/** An execution-only view. The multiplier is chosen by ECO, never by provider settings. */
public final class ECOProcessingExecutionPattern implements IPatternDetails, ECOPatternWrappers.Wrapper {
    private final IPatternDetails original;
    private final long copies;
    private final ECOBatchInputScaling inputScaling;
    private long retryLimit;

    public ECOProcessingExecutionPattern(IPatternDetails original, long copies) {
        this(original, copies, ECOBatchInputScaling.LINEAR);
    }

    public ECOProcessingExecutionPattern(IPatternDetails original, long copies, ECOBatchInputScaling inputScaling) {
        if (copies < 1) {
            throw new IllegalArgumentException("Non-positive batch");
        }
        this.original = original;
        this.copies = copies;
        this.inputScaling = inputScaling;
    }

    public static boolean hasMultipleItems(KeyCounter[] inputs) {
        boolean found = false;
        for (var input : inputs) {
            for (var entry : input) {
                if (entry.getKey() instanceof AEItemKey && entry.getLongValue() > 0) {
                    if (found) {
                        return true;
                    }
                    found = true;
                }
            }
        }
        return false;
    }

    /** Keep the original pattern visible to machines even when a one-copy retry needs joint slot checks. */
    public IPatternDetails patternForPush() {
        return copies == 1 ? original : this;
    }

    /** A simulated side must have room for the complete batch in the same order as real emission. */
    public boolean simulateTarget(PatternProviderTarget target, KeyCounter[] totals) {
        var inputs = emissions(totals);
        if (inputs.size() > totals.length) {
            // Sparse patterns can repeat a key. Check the combined amount for stores without a slot API.
            for (var counter : totals) {
                for (var entry : counter) {
                    if (!fits(target, entry.getKey(), entry.getLongValue())) {
                        return false;
                    }
                }
            }
        }

        try (var slots = new ECOItemSlotSimulation()) {
            for (var input : inputs) {
                if (!fits(target, input.what(), input.amount())) {
                    return false;
                }
            }
            return true;
        }
    }

    private boolean fits(PatternProviderTarget target, AEKey key, long amount) {
        long inserted = target.insert(key, amount, Actionable.SIMULATE);
        if (inserted == amount) {
            return true;
        }
        if (inserted > 0 && inserted < amount && amount % copies == 0) {
            // Each side is tried independently. Never add the free space of two different targets.
            long capacity = inserted / (amount / copies);
            retryLimit = Math.max(retryLimit, capacity);
        }
        return false;
    }

    public long retryLimit() {
        return retryLimit;
    }

    public IPatternDetails providerLookupPattern() { return original; }
    @Override public IPatternDetails ecoProviderPattern() { return original; }
    @Override public AEItemKey getDefinition() { return original.getDefinition(); }
    @Override public IInput[] getInputs() {
        var source = original.getInputs();
        var result = new IInput[source.length];
        for (int i = 0; i < source.length; i++) result[i] = new Input(source[i], copies, inputScaling);
        return result;
    }
    @Override public GenericStack[] getOutputs() {
        return ECOBatchCraftingHelper.multiply(original.getOutputs(), copies);
    }
    @Override public boolean supportsPushInputsToExternalInventory() { return true; }
    @Override
    public void pushInputsToExternalInventory(KeyCounter[] totals, PatternInputSink sink) {
        for (var input : emissions(totals)) {
            sink.pushInput(input.what(), input.amount());
        }
    }

    private List<GenericStack> emissions(KeyCounter[] totals) {
        // Reconstruct a disposable one-copy input table and let the original pattern emit
        // its sparse order. Scaling the emitted amounts also preserves duplicate slots.
        var single = new KeyCounter[totals.length];
        for (int i = 0; i < totals.length; i++) {
            single[i] = new KeyCounter();
            for (var entry : totals[i]) {
                long multiplier = inputScaling.multiplier(entry.getKey(), copies);
                if (entry.getLongValue() % multiplier != 0) {
                    throw new IllegalArgumentException("Invalid scaled inputs");
                }
                single[i].add(entry.getKey(), entry.getLongValue() / multiplier);
            }
        }
        // Validate the entire emission before the first physical insertion.
        var emissions = new ArrayList<GenericStack>();
        original.pushInputsToExternalInventory(single,
                (key, amount) -> emissions.add(new GenericStack(key,
                        Math.multiplyExact(amount, inputScaling.multiplier(key, copies)))));
        var expected = new KeyCounter();
        for (var counter : totals) {
            expected.addAll(counter);
        }
        for (var entry : emissions) {
            expected.remove(entry.what(), entry.amount());
        }
        expected.removeZeros();
        if (!expected.isEmpty()) {
            throw new IllegalArgumentException("Pattern did not emit the complete batch");
        }
        return emissions;
    }
    @Override public boolean equals(Object other) {
        if (other instanceof ECOProcessingExecutionPattern p) {
            return original.equals(p.original) && copies == p.copies && inputScaling.equals(p.inputScaling);
        }
        // Provider catalogs may decode an equal physical pattern into a different object.
        return original.equals(other);
    }
    @Override public int hashCode() { return original.hashCode(); }
    private record Input(IInput original, long copies, ECOBatchInputScaling scaling) implements IInput {
        public GenericStack[] getPossibleInputs() { return original.getPossibleInputs(); }
        public long getMultiplier() {
            if (scaling == ECOBatchInputScaling.LINEAR) return Math.multiplyExact(original.getMultiplier(), copies);
            var possible = original.getPossibleInputs();
            long multiplier = possible.length == 0 ? copies : scaling.multiplier(possible[0].what(), copies);
            return Math.multiplyExact(original.getMultiplier(), multiplier);
        }
        public boolean isValid(AEKey key, Level level) { return original.isValid(key, level); }
        public AEKey getRemainingKey(AEKey key) { return original.getRemainingKey(key); }
    }
}
