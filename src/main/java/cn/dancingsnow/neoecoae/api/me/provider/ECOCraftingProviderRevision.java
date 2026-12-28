package cn.dancingsnow.neoecoae.api.me.provider;

import appeng.api.crafting.IPatternDetails;

/** Changes whenever the crafting service mounts, removes or refreshes providers. */
public interface ECOCraftingProviderRevision {
    long neoecoae$getProviderRevision();

    default int neoecoae$patternPriority(IPatternDetails pattern) {
        return 0;
    }

    /** False while a provider refresh has yet to rebuild the advertised pattern list. */
    default boolean neoecoae$isProviderSnapshotStable() { return false; }
}
