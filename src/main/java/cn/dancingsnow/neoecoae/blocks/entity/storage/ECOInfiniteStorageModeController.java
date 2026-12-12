package cn.dancingsnow.neoecoae.blocks.entity.storage;

import cn.dancingsnow.neoecoae.platform.JdkCompat;
import cn.dancingsnow.neoecoae.config.NEConfig;

import cn.dancingsnow.neoecoae.api.ECOTier;
import cn.dancingsnow.neoecoae.api.storage.IECOStorageMigrationCell;
import cn.dancingsnow.neoecoae.api.storage.IECOStorageCell;
import cn.dancingsnow.neoecoae.impl.storage.infinite.ECOInfiniteStorage;
import cn.dancingsnow.neoecoae.impl.storage.infinite.ECOInfiniteStorageDomains;
import cn.dancingsnow.neoecoae.impl.storage.infinite.ECOInfiniteStorageEngine;
import cn.dancingsnow.neoecoae.impl.storage.infinite.ECOInfiniteStorageMember;
import cn.dancingsnow.neoecoae.impl.storage.infinite.ECOInfiniteStorageTransfer;
import cn.dancingsnow.neoecoae.impl.storage.infinite.ECOStorageHostMode;
import appeng.api.stacks.AEKey;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.MEStorage;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Coordinates infinite-storage mode transitions and the mounted domain lifetime.
 */
final class ECOInfiniteStorageModeController {
    private static final int MINIMUM_MIGRATION_SOURCES = 12;

    private final ECOStorageSystemBlockEntity host;
    private final ECOInfiniteStorageTransfer transfer = new ECOInfiniteStorageTransfer();
    private final Set<UUID> preparedSourceSeals = new HashSet<>();

    private boolean targetInfiniteMode;
    private boolean updating;
    private long modeCheckTick = Long.MIN_VALUE;
    private long backendGeneration;
    private boolean hostAccess;
    // Injectable so tests can drive the per-tick migration budget deterministically.
    private java.util.function.LongSupplier migrationClock = System::nanoTime;
    @Nullable
    private UUID currentMigration;
    @Nullable
    private String migrationBlockedReason;
    private int migrationProgressFloor;

    @Nullable
    private MinecraftServer mountedServer;
    @Nullable
    private UUID mountedDomainId;
    @Nullable
    private ECOInfiniteStorageEngine mountedEngine;

    ECOInfiniteStorageModeController(ECOStorageSystemBlockEntity host) {
        this.host = host;
    }

    void update() {
        if (host.getLevel() == null || host.getLevel().isClientSide || host.isStorageServerStopping()
                || host.isChunkUnloaded() || host.isRemoved() || updating || modeCheckTick == host.getLevel().getGameTime()) {
            return;
        }
        modeCheckTick = host.getLevel().getGameTime();
        if (host.hasLegacyCompatibilityFailure()) return;
        updating = true;
        ECOStorageHostMode previous = host.storageHostMode();
        try {
            if (host.consumeInfiniteComponentsDirty()) {
                targetInfiniteMode = host.hasRequiredInfiniteComponents();
                // Keep a completed exit latched until the components have actually been removed.
                if (!targetInfiniteMode && !host.storageHostMode().isInfiniteState()) {
                    host.clearInfiniteExitRequest();
                }
            }
            processMode();
        } finally {
            updating = false;
            syncModeChanges(previous);
        }
    }

    private void processMode() {
        host.rememberInfiniteMembers();
        if (!host.isFormed() || host.getCluster() == null) {
            if (!host.storageHostMode().isInfiniteState()) {
                host.setStorageHostMode(ECOStorageHostMode.UNFORMED);
            }
            return;
        }
        if (host.storageHostMode() == ECOStorageHostMode.UNFORMED) {
            host.setStorageHostMode(ECOStorageHostMode.FORMED_NORMAL);
        }
        if (host.storageHostMode() == ECOStorageHostMode.MIGRATING_TO_INFINITE) {
            // Finish the sealed migration before considering an exit, including after reload.
            runMigrationStep();
            return;
        }
        ECOInfiniteStorageEngine restoringEngine = getEngine();
        if (host.storageHostMode() == ECOStorageHostMode.RESTORING_TO_NORMAL
                || host.infiniteRestore().isRestoring()
                || restoringEngine != null && restoringEngine.hasPendingRestore()
                || host.isInfiniteExitRequested() && host.storageHostMode().isInfiniteState()) {
            host.setStorageHostMode(ECOStorageHostMode.RESTORING_TO_NORMAL);
            host.infiniteRestore().restoreInfiniteDomainToNormalStorageIfPossible();
            return;
        }
        if (host.storageHostMode().isInfiniteState() && !targetInfiniteMode) {
            host.setStorageHostMode(ECOStorageHostMode.RESTORING_TO_NORMAL);
            host.infiniteRestore().restoreInfiniteDomainToNormalStorageIfPossible();
            return;
        }
        if (host.storageHostMode() == ECOStorageHostMode.FORMED_NORMAL && canStartMigration()) {
            ensureDomainId();
            // Opening the destination must succeed before changing ownership of any source.
            ECOInfiniteStorageEngine engine = getEngine();
            if (engine == null || !engine.isHealthy()) {
                return;
            }
            host.setStorageHostMode(ECOStorageHostMode.MIGRATING_TO_INFINITE);
            migrationProgressFloor = 0;
            migrationBlockedReason = null;
        }
        if (host.storageHostMode() == ECOStorageHostMode.MIGRATING_TO_INFINITE) {
            runMigrationStep();
        }
    }

    private void syncModeChanges(ECOStorageHostMode previous) {
        if (previous != host.storageHostMode()) {
            if (!host.storageHostMode().isInfiniteState() && host.getCluster() != null) {
                for (ECODriveBlockEntity drive : host.getCluster().getDrives()) drive.clearDecorativeCell();
            }
            host.storageInterfaceTransfer().invalidateInfiniteStorageView();
            host.infiniteRestore().invalidateExtractionCheck();
            host.invalidateStorageStatistics();
            host.refreshDriveStorageProviders();
            host.setChanged();
            host.markForUpdate();
        }
    }

    private boolean canStartMigration() {
        return !host.isInfiniteExitRequested()
                && host.getTier() == ECOTier.L9
                && host.isFormed()
                && host.getCluster() != null
                && !host.isStorageInterfaceTransferMode()
                && targetInfiniteMode
                && countMigrationSources() >= MINIMUM_MIGRATION_SOURCES
                && !hasForeignMembers()
                && !hasDuplicateCandidateIdentities();
    }

    private boolean hasDuplicateCandidateIdentities() {
        if (host.getCluster() == null) return false;
        Set<UUID> identities = new HashSet<>();
        for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
            ItemStack stack = drive.getCellStack();
            IECOStorageCell cell = drive.getCellInventory();
            if (stack == null || stack.isEmpty()
                    || (!ECOInfiniteStorageMember.isMember(stack) && !ECOInfiniteStorageTransfer.isEligible(cell))) {
                continue;
            }
            var identity = ECOInfiniteStorageMember.getIdentity(stack);
            if (identity.isPresent() && !identities.add(identity.get())) return true;
        }
        return false;
    }

    /**
     * Completed sources plus the handled share of the current one. Never decreases while one migration runs and stays
     * below 100 until the host has actually switched to infinite mode.
     */
    int migrationProgressPercent() {
        if (host.storageHostMode() == ECOStorageHostMode.FORMED_INFINITE) {
            return 100;
        }
        if (host.storageHostMode() != ECOStorageHostMode.MIGRATING_TO_INFINITE) {
            return 0;
        }
        int migrated = countInfiniteMembers();
        int totalTargets = migrated + countPendingMigrationTargets();
        double current = currentMigration == null ? 0.0D : transfer.progress(currentMigration);
        migrationProgressFloor = Math.max(migrationProgressFloor, progressPercent(migrated, totalTargets, current));
        return migrationProgressFloor;
    }

    /** {@code (completed + current) / total}, floored and capped at 99 while the migration still runs. */
    static int progressPercent(int completed, int total, double current) {
        if (total <= 0) return 99;
        double share = completed + Math.max(0.0D, Math.min(1.0D, current));
        return JdkCompat.clamp((int) Math.floor(share * 100.0D / total), 0, 99);
    }

    /** Why the running migration cannot advance right now, or {@code null}. */
    @Nullable
    String migrationBlockedReason() {
        return host.storageHostMode() == ECOStorageHostMode.MIGRATING_TO_INFINITE ? migrationBlockedReason : null;
    }

    void migrationClock(java.util.function.LongSupplier clock) {
        migrationClock = clock == null ? System::nanoTime : clock;
    }

    private int countMigrationSources() {
        return countInfiniteMembers() + countPendingMigrationTargets();
    }

    private boolean hasForeignMembers() {
        if (host.getCluster() == null) {
            return false;
        }
        for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
            ItemStack stack = drive.getCellStack();
            if (ECOInfiniteStorageMember.isMember(stack)
                    && (host.infiniteDomainId() == null
                    || !ECOInfiniteStorageMember.isMemberOf(stack, host.infiniteDomainId()))) {
                return true;
            }
        }
        return false;
    }

    private int countPendingMigrationTargets() {
        if (host.getCluster() == null) {
            return 0;
        }
        int count = 0;
        for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
            ItemStack stack = drive.getCellStack();
            IECOStorageCell cell = drive.getCellInventory();
            if (stack != null && !stack.isEmpty()
                    && ECOInfiniteStorageTransfer.isEligible(cell)
                    && !ECOInfiniteStorageMember.isMember(stack)) {
                count++;
            }
        }
        return count;
    }

    private int countInfiniteMembers() {
        if (host.getCluster() == null || host.infiniteDomainId() == null) {
            return 0;
        }
        int count = 0;
        for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
            if (ECOInfiniteStorageMember.isMemberOf(drive.getCellStack(), host.infiniteDomainId())) {
                count++;
            }
        }
        return count;
    }

    private void runMigrationStep() {
        if (!(host.getLevel() instanceof ServerLevel serverLevel) || host.getCluster() == null) {
            return;
        }
        UUID domainId = ensureDomainId();
        ECOInfiniteStorageEngine engine = getEngine();
        long tick = host.getLevel().getGameTime();
        String domainStage = "migration domain";
        if (engine == null || !engine.isHealthy()) {
            String reason = engine == null ? "Infinite storage domain is unavailable" : engine.migrationBlockReason();
            migrationBlockedReason = reason == null ? "Infinite storage domain is not writable" : reason;
            host.storageFaults().report(domainStage, migrationBlockedReason, tick);
            return;
        }
        host.storageFaults().recovered(domainStage);
        sealTransferSources(serverLevel, domainId);
        boolean hasPending = false;
        boolean stopped = false;
        String blocked = null;
        // One allowance for the whole tick: sources are migrated in drive order, one finished before the next starts.
        var budget = new ECOInfiniteStorageTransfer.Budget(migrationClock,
                Math.max(1L, NEConfig.infiniteMigrationTickBudgetMicros) * 1_000L, NEConfig.infiniteMigrationKeysPerTick);
        for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
            String stage = "migration drive " + drive.getBlockPos();
            if (tick < host.storageStageRetryTicks().getOrDefault(stage, Long.MIN_VALUE)) {
                hasPending = true;
                // Keep showing why this source waits for its retry instead of an apparently idle migration.
                if (blocked == null) blocked = faultReason(stage);
                continue;
            }
            try {
                ItemStack stack = drive.getCellStack();
                if (ECOInfiniteStorageMember.isMember(stack)) {
                    if (ECOInfiniteStorageMember.isMemberOf(stack, domainId)) {
                        continue;
                    }
                    hasPending = true;
                    host.storageFaults().report(stage, "Foreign infinite storage member", tick);
                    continue;
                }
                IECOStorageCell cell = drive.getCellInventory();
                if (stack == null || stack.isEmpty() || !ECOInfiniteStorageTransfer.isEligible(cell)) {
                    continue;
                }
                hasPending = true;
                UUID migration = ECOInfiniteStorageMember.getMigrationId(stack);
                if (stopped || migration == null || !preparedSourceSeals.contains(migration)) {
                    continue;
                }
                if (budget.exhausted()) {
                    stopped = true;
                    continue;
                }
                currentMigration = migration;
                ECOInfiniteStorageTransfer.Result result = migrateDrive(drive, cell, engine, domainId, budget);
                if (result.blocked()) {
                    // Not an exception: report it and retry next tick without the failure cooldown.
                    blocked = result.reason();
                    host.storageFaults().report(stage, result.reason(), tick);
                    if (result.domainWide()) stopped = true;
                    continue;
                }
                host.storageFaults().recovered(stage);
                if (!result.complete()) stopped = true;
            } catch (RuntimeException exception) {
                hasPending = true;
                blocked = exception.toString();
                host.storageStageRetryTicks().put(stage, tick + 200L);
                host.storageFaults().report(stage, exception.toString(), tick, exception);
            }
        }
        migrationBlockedReason = blocked;
        if (!hasPending && host.infiniteMigrationSourceIds().isEmpty()) {
            currentMigration = null;
            host.setStorageHostMode(ECOStorageHostMode.FORMED_INFINITE);
        }
    }

    @Nullable
    private String faultReason(String stage) {
        for (var fault : host.storageFaults().snapshot()) {
            if (fault.component().equals(stage)) return fault.reason();
        }
        return null;
    }

    private ECOInfiniteStorageTransfer.Result migrateDrive(
            ECODriveBlockEntity drive,
            IECOStorageCell cell,
            ECOInfiniteStorageEngine engine,
            UUID domainId,
            ECOInfiniteStorageTransfer.Budget budget
    ) {
        if (!(cell instanceof IECOStorageMigrationCell migrationCell)) {
            throw new IllegalStateException("Cell handler does not support resumable migration");
        }
        UUID migration = ECOInfiniteStorageMember.beginMigration(drive.getCellStack(), domainId);
        var releaseCompatibility = cell instanceof cn.dancingsnow.neoecoae.impl.storage.ECOStorageCell ordinary
                && engine instanceof cn.dancingsnow.neoecoae.impl.storage.infinite.SavedDataInfiniteStorageEngine saved
            ? cn.dancingsnow.neoecoae.impl.storage.persistence.Legacy2042Transfers.aliases(ordinary.storageData(), saved,
                domainId, host.getLevel().dimension().location().toString(), drive.getBlockPos().asLong(), drive.getCellStack())
            : java.util.Map.<AEKey, java.util.Set<UUID>>of();
        ECOInfiniteStorageTransfer.Result result = transfer.step(drive.getCellStack(), migrationCell, domainId, engine,
                () -> {
                    if (!preparedSourceSeals.contains(migration)) {
                        throw new IllegalStateException("Source seal has not been prepared");
                    }
                },
                () -> drive.convertCellToInfiniteMember(domainId),
                (key, keyTag, amount) -> toDomainTransactionId(domainId, drive, keyTag, amount),
                releaseCompatibility, budget);
        if (!result.complete()) {
            return result;
        }
        host.rememberInfiniteMembers();
        preparedSourceSeals.remove(migration);
        host.infiniteMigrationSourceIds().remove(migration);
        if (migration.equals(currentMigration)) currentMigration = null;
        IStorageProvider.requestUpdate(drive.getMainNode());
        host.invalidateStorageStatistics();
        drive.setChanged();
        host.setChanged();
        host.markForUpdate();
        return result;
    }

    private void sealTransferSources(ServerLevel serverLevel, UUID domainId) {
        Set<UUID> prepared = new HashSet<>();
        for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
            if (prepared.size() >= ECOInfiniteStorageTransfer.SEALS_PER_TICK) break;
            String stage = "migration drive " + drive.getBlockPos();
            if (host.getLevel().getGameTime() < host.storageStageRetryTicks().getOrDefault(stage, Long.MIN_VALUE)) {
                continue;
            }
            ItemStack stack = drive.getCellStack();
            IECOStorageCell cell = drive.getCellInventory();
            if (stack == null || stack.isEmpty() || ECOInfiniteStorageMember.isMember(stack)
                    || !ECOInfiniteStorageTransfer.isEligible(cell)) {
                continue;
            }
            try {
                UUID migration = ECOInfiniteStorageMember.beginMigration(stack, domainId);
                if (host.infiniteMigrationSourceIds().add(migration)) {
                    host.setChanged();
                }
                if (preparedSourceSeals.contains(migration)) {
                    continue;
                }
                ((IECOStorageMigrationCell) cell).persistMigrationContents(serverLevel);
                drive.setChanged();
                IStorageProvider.requestUpdate(drive.getMainNode());
                prepared.add(migration);
            } catch (RuntimeException exception) {
                host.storageStageRetryTicks().put(stage, host.getLevel().getGameTime() + 200L);
                host.storageFaults().report(stage, exception.toString(), host.getLevel().getGameTime(), exception);
            }
        }
        if (!prepared.isEmpty()) {
            // Chunks and the domain are saved together by the next vanilla world save; receipts make a replay safe.
            host.setChanged();
            preparedSourceSeals.addAll(prepared);
        }
    }

    /**
     * The original per-slot receipt of a to-domain transfer, given {@code keyTag = key.toTagGeneric().toString()};
     * the same bytes as {@link #migrationTransactionId} for direction {@code "to-domain"}.
     */
    static UUID toDomainTransactionId(UUID domainId, ECODriveBlockEntity drive, String keyTag, long amount) {
        return legacyTransactionId(domainId, "to-domain", drive.getBlockPos().asLong(), keyTag, amount);
    }

    /** {@code nameUUID(domain + ":" + direction + ":" + drivePosition + ":" + keyTag + ":" + amount)}. */
    static UUID legacyTransactionId(UUID domainId, String direction, long drivePosition, String keyTag, long amount) {
        String value = domainId + ":" + direction + ":" + drivePosition + ":" + keyTag + ":" + amount;
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    UUID migrationTransactionId(UUID domainId, ECODriveBlockEntity drive, AEKey key, long amount, String direction) {
        ECOInfiniteStorageEngine engine = getEngine();
        UUID restore = engine == null ? null : engine.restoreTransaction(key);
        if ("from-domain".equals(direction) && restore != null) {
            UUID identity = ECOInfiniteStorageMember.identity(drive.getCellStack());
            drive.setChanged();
            return UUID.nameUUIDFromBytes((restore + ":" + identity).getBytes(StandardCharsets.UTF_8));
        }
        return legacyTransactionId(domainId, direction, drive.getBlockPos().asLong(),
                String.valueOf(key.toTagGeneric()), amount);
    }

    void exitIfSafe() {
        if (host.getMissingInfiniteMembers() > 0) {
            return;
        }
        ECOInfiniteStorageEngine engine = getEngine();
        if (engine == null || !engine.canExitOrRestore() || !engine.isEmpty() || !engine.commit().successful()) {
            return;
        }
        UUID domainId = host.infiniteDomainId();
        if (host.getCluster() != null && domainId != null) {
            for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
                if (ECOInfiniteStorageMember.isMemberOf(drive.getCellStack(), domainId)) {
                    drive.convertInfiniteMemberToNormalStorage(domainId);
                    IStorageProvider.requestUpdate(drive.getMainNode());
                }
            }
        }
        host.setStorageHostMode(host.isFormed()
                ? ECOStorageHostMode.FORMED_NORMAL : ECOStorageHostMode.UNFORMED);
        if (host.getLevel() instanceof ServerLevel && domainId != null) {
            // Retain transfer receipts: an old source chunk must not import the same inventory again.
            release();
        }
        host.setInfiniteDomainId(null);
        host.infiniteMemberIds().clear();
        host.infiniteMigrationSourceIds().clear();
        host.refreshDriveStorageProviders();
        host.setChanged();
        host.markForUpdate();
    }

    @Nullable
    ECOInfiniteStorageEngine getEngine() {
        if (!(host.getLevel() instanceof ServerLevel serverLevel) || host.infiniteDomainId() == null
                || host.isChunkUnloaded() || host.isRemoved() || host.isStorageServerStopping()) {
            release();
            return null;
        }
        MinecraftServer server = serverLevel.getServer();
        if (mountedEngine == null || mountedServer != server
                || !host.infiniteDomainId().equals(mountedDomainId)) {
            release();
            mountedServer = server;
            mountedDomainId = host.infiniteDomainId();
            mountedEngine = host.storageHostMode().isInfiniteState()
                ? ECOInfiniteStorageDomains.acquireExisting(serverLevel, host.infiniteDomainId())
                : ECOInfiniteStorageDomains.acquire(serverLevel, host.infiniteDomainId());
            refreshHostAccess();
        }
        if (host.getCluster() != null && mountedEngine instanceof cn.dancingsnow.neoecoae.impl.storage.infinite.SavedDataInfiniteStorageEngine saved)
            for (ECODriveBlockEntity drive : host.getCluster().getDrives())
                if (drive.hasLegacyRestoreReceipts()) { saved.blockLegacyRestore(); break; }
        return mountedEngine;
    }

    @Nullable
    Component recoverDomain(UUID domainId) {
        String prefix = "command.neoecoae.storage_recover.";
        if (!(host.getLevel() instanceof ServerLevel level) || host.isStorageServerStopping()
                || !host.isFormed() || host.getCluster() == null
                || host.storageHostMode() != ECOStorageHostMode.FORMED_INFINITE
                || !host.hasRequiredInfiniteComponents() || host.isInfiniteExitRequested()
                || host.infiniteRestore().isRestoring()) {
            return Component.translatable(prefix + "invalid_host");
        }
        MinecraftServer server = level.getServer();
        if (!ECOInfiniteStorageDomains.exists(server, domainId)) {
            return Component.translatable(prefix + "not_found", domainId.toString());
        }
        UUID previousDomain = host.infiniteDomainId();
        ECOInfiniteStorageEngine previous = getEngine();
        boolean sameDomain = domainId.equals(previousDomain);
        if (previous == null || !previous.canExitOrRestore() || !previous.canUseMountedStorage()
                || (!sameDomain && !previous.isEmpty())) {
            return Component.translatable(prefix + "occupied");
        }
        if (ECOInfiniteStorageDomains.mountedHosts(server, domainId) > (sameDomain ? 1 : 0)) {
            return Component.translatable(prefix + "mounted");
        }
        Set<UUID> identities = new HashSet<>();
        List<ECODriveBlockEntity> toRetag = new ArrayList<>();
        for (ECODriveBlockEntity drive : host.getCluster().getDrives()) {
            ItemStack stack = drive.getCellStack();
            if (ECOInfiniteStorageMember.isMigrating(stack)) {
                return Component.translatable(prefix + "invalid_members");
            }
            if (!ECOInfiniteStorageMember.isMember(stack)) continue;
            boolean alreadyBound = ECOInfiniteStorageMember.isMemberOf(stack, domainId);
            var identity = ECOInfiniteStorageMember.getIdentity(stack);
            if ((!alreadyBound && !ECOInfiniteStorageMember.isMemberOf(stack, previousDomain))
                    || identity.isEmpty() || !identities.add(identity.get())) {
                return Component.translatable(prefix + "invalid_members");
            }
            if (!alreadyBound) toRetag.add(drive);
        }

        ECOInfiniteStorageEngine recovered = ECOInfiniteStorageDomains.acquireExisting(level, domainId);
        try {
            if (!recovered.canExitOrRestore() || !recovered.canUseMountedStorage()) {
                return Component.translatable(prefix + "unhealthy");
            }
            int attempted = 0;
            try {
                for (ECODriveBlockEntity drive : toRetag) {
                    attempted++;
                    ECOInfiniteStorageMember.markMember(drive.getCellStack(), domainId);
                }
            } catch (IllegalStateException failure) {
                for (ECODriveBlockEntity drive : toRetag.subList(0, attempted)) {
                    try {
                        ECOInfiniteStorageMember.markMember(drive.getCellStack(), previousDomain);
                    } catch (IllegalStateException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                }
                host.invalidateInfiniteMembers();
                host.storageFaults().report("domain_recovery", failure.getMessage(), level.getGameTime(), failure);
                return Component.translatable(prefix + "write_failed");
            }
            release();
            host.setInfiniteDomainId(domainId);
            host.infiniteMemberIds().clear();
            host.infiniteMemberIds().addAll(identities);
            host.infiniteMigrationSourceIds().clear();
            for (ECODriveBlockEntity drive : toRetag) {
                drive.setChanged();
                drive.markForUpdate();
            }
            host.invalidateInfiniteMembers();
            getEngine();
            host.infiniteRestore().invalidateExtractionCheck();
            host.invalidateStorageStatistics();
            host.refreshDriveStorageProviders();
            host.storageFaults().recovered("domain_recovery");
            host.setChanged();
            host.markForUpdate();
            return null;
        } finally {
            ECOInfiniteStorageDomains.release(server, domainId);
        }
    }

    void release() {
        backendGeneration++;
        hostAccess = false;
        transfer.reset();
        currentMigration = null;
        preparedSourceSeals.clear();
        if (mountedServer != null && mountedDomainId != null) {
            ECOInfiniteStorageDomains.release(mountedServer, mountedDomainId);
        }
        mountedServer = null;
        mountedDomainId = null;
        mountedEngine = null;
        host.storageInterfaceTransfer().invalidateInfiniteStorageView();
    }

    UUID ensureDomainId() {
        UUID domainId = host.infiniteDomainId();
        if (domainId == null) {
            domainId = UUID.randomUUID();
            host.setInfiniteDomainId(domainId);
            host.setChanged();
        }
        return domainId;
    }

    MEStorage createStorageView(ECOInfiniteStorageEngine engine) {
        refreshHostAccess();
        long generation = backendGeneration;
        return new ECOInfiniteStorage(engine, host.getBlockState().getBlock().getName(),
                () -> generation == backendGeneration && engine == mountedEngine
                        && hostAccess && !host.isStorageServerStopping() && engine.canUseMountedStorage());
    }

    void hostModeChanged() {
        backendGeneration++;
        refreshHostAccess();
    }

    void membersChanged() {
        boolean previouslyAccessible = hostAccess;
        refreshHostAccess();
        if (previouslyAccessible != hostAccess && host.getLevel() != null
                && !host.getLevel().isClientSide && !host.isStorageServerStopping()) {
            host.refreshDriveStorageProviders();
        }
    }

    /** Called synchronously by host transitions; domain health and restore locks are engine-owned. */
    void refreshHostAccess() {
        hostAccess = host.isFormed() && !host.isChunkUnloaded()
                && !host.isRemoved()
                && host.storageHostMode() == ECOStorageHostMode.FORMED_INFINITE
                && host.infiniteDomainId() != null
                && !host.isInfiniteExitRequested()
                && !host.infiniteRestore().isRestoring()
                && mountedEngine != null
                && host.getMissingInfiniteMembers() == 0;
    }

    boolean canInsertIntoDomain() {
        return hostAccess && !host.isStorageServerStopping() && mountedEngine.canUseMountedStorage();
    }
}
