package cn.dancingsnow.neoecoae.crafting.planner.solve;

import cn.dancingsnow.neoecoae.crafting.amount.PlannerAmount;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

/** Immutable exact stock shared by calculation probes and candidate retries. */
public final class PlannerInventorySnapshot {
    private final AEKey[] keys;
    private final PlannerAmount[] amounts;
    private final java.util.Map<AEKey, PlannerAmount> exactAmounts;
    private final java.util.Set<AEKey> unboundedKeys;

    private PlannerInventorySnapshot(java.util.Map<AEKey, PlannerAmount> inventory,
            java.util.Set<AEKey> unboundedKeys) {
        this.keys = new AEKey[inventory.size()];
        this.amounts = new PlannerAmount[inventory.size()];
        this.unboundedKeys = java.util.Set.copyOf(unboundedKeys);
        int index = 0;
        for (var entry : inventory.entrySet()) {
            keys[index] = entry.getKey();
            amounts[index++] = entry.getValue();
        }
        this.exactAmounts = java.util.Map.copyOf(inventory);
    }

    /** Lazily computed content hash; 0 means not yet computed (a real 0 is merely recomputed). */
    private int contentHash;

    /** Content hash of amounts and unbounded keys, computed once per immutable snapshot. */
    int contentHash() {
        int hash = contentHash;
        if (hash == 0) {
            hash = 31 * exactAmounts.hashCode() + unboundedKeys.hashCode();
            contentHash = hash;
        }
        return hash;
    }

    /** Same exact stock; identity and the cached hashes short-cut the common cases without a full scan. */
    boolean sameContent(PlannerInventorySnapshot other) {
        if (other == this) return true;
        return other != null && contentHash() == other.contentHash()
            && unboundedKeys.equals(other.unboundedKeys) && exactAmounts.equals(other.exactAmounts);
    }

    /** Trusted derivation: arrays and map are freshly built by this class and never escape mutable. */
    private PlannerInventorySnapshot(AEKey[] keys, PlannerAmount[] amounts,
            java.util.Map<AEKey, PlannerAmount> exactAmounts, java.util.Set<AEKey> unboundedKeys) {
        this.keys = keys;
        this.amounts = amounts;
        this.exactAmounts = java.util.Collections.unmodifiableMap(exactAmounts);
        this.unboundedKeys = unboundedKeys;
    }

    public static PlannerInventorySnapshot of(KeyCounter inventory) {
        return of(inventory, java.util.Set.of());
    }

    public static PlannerInventorySnapshot of(KeyCounter inventory, java.util.Set<AEKey> unboundedKeys) {
        var amounts = new java.util.LinkedHashMap<AEKey, PlannerAmount>();
        for (var entry : inventory) {
            if (entry.getLongValue() <= 0) continue;
            amounts.put(entry.getKey(), PlannerAmount.of(entry.getLongValue()));
        }
        return new PlannerInventorySnapshot(amounts, unboundedKeys);
    }

    public static PlannerInventorySnapshot exact(java.util.Map<AEKey, PlannerAmount> inventory,
            java.util.Set<AEKey> unboundedKeys) {
        return new PlannerInventorySnapshot(inventory, unboundedKeys);
    }

    public java.util.Map<AEKey, PlannerAmount> amounts() { return exactAmounts; }
    public PlannerAmount amountOf(AEKey key) { return exactAmounts.getOrDefault(key, PlannerAmount.ZERO); }
    public java.util.Set<AEKey> unboundedKeys() { return unboundedKeys; }

    void initialize(PlannerCounter target) {
        for (int i = 0; i < keys.length; i++) target.set(keys[i], amounts[i]);
        unboundedKeys.forEach(target::setUnbounded);
    }

    public boolean isUnbounded(AEKey key) {
        return unboundedKeys.contains(key);
    }

    /** The same stock with {@code reserved} amounts set aside; unbounded keys stay unbounded. */
    PlannerInventorySnapshot withoutReserved(java.util.Map<AEKey, PlannerAmount> reserved) {
        if (reserved.isEmpty()) return this;
        var remaining = new java.util.LinkedHashMap<AEKey, PlannerAmount>();
        for (int i = 0; i < keys.length; i++) {
            PlannerAmount held = reserved.get(keys[i]);
            PlannerAmount amount = amounts[i];
            if (held != null && !unboundedKeys.contains(keys[i])) {
                amount = amount.subtract(held).max(PlannerAmount.ZERO);
            }
            remaining.put(keys[i], amount);
        }
        return new PlannerInventorySnapshot(remaining, unboundedKeys);
    }

    /**
     * Stock left after {@code consumed}, built in one pass instead of counter + map copy + {@code Map.copyOf}.
     * Equals {@code exact(counter.asMap(), unbounded)} for a counter filled from this stock, debited by
     * {@code consumed} (clamped at zero) and then marked {@code unbounded}: key order is preserved, exhausted
     * finite keys are dropped and unbounded keys carry {@link PlannerCounter#UNBOUNDED_MARKER}.
     */
    PlannerInventorySnapshot remainingAfter(java.util.Map<AEKey, PlannerAmount> consumed,
            java.util.Set<AEKey> unbounded) {
        int capacity = keys.length + unbounded.size();
        AEKey[] resultKeys = new AEKey[capacity];
        PlannerAmount[] resultAmounts = new PlannerAmount[capacity];
        var exact = new java.util.HashMap<AEKey, PlannerAmount>(Math.max(16, capacity * 4 / 3 + 1));
        int size = 0;
        for (int i = 0; i < keys.length; i++) {
            AEKey key = keys[i];
            PlannerAmount amount;
            if (unbounded.contains(key)) {
                amount = PlannerCounter.UNBOUNDED_MARKER;
            } else {
                amount = amounts[i];
                PlannerAmount used = consumed.get(key);
                if (used != null) amount = amount.subtract(used);
                if (amount.signum() <= 0) continue;
            }
            if (exact.putIfAbsent(key, amount) != null) continue;
            resultKeys[size] = key;
            resultAmounts[size++] = amount;
        }
        for (AEKey key : unbounded) {
            if (exact.putIfAbsent(key, PlannerCounter.UNBOUNDED_MARKER) != null) continue;
            resultKeys[size] = key;
            resultAmounts[size++] = PlannerCounter.UNBOUNDED_MARKER;
        }
        if (size < capacity) {
            resultKeys = java.util.Arrays.copyOf(resultKeys, size);
            resultAmounts = java.util.Arrays.copyOf(resultAmounts, size);
        }
        return new PlannerInventorySnapshot(resultKeys, resultAmounts, exact, java.util.Set.copyOf(unbounded));
    }

    /** Independent bounded projection for APIs that still require long-valued stock. */
    public KeyCounter toKeyCounter() {
        KeyCounter result = new KeyCounter();
        for (int i = 0; i < keys.length; i++) result.set(keys[i], amounts[i].longValueSaturated());
        unboundedKeys.forEach(key -> result.set(key, Long.MAX_VALUE));
        return result;
    }
}
