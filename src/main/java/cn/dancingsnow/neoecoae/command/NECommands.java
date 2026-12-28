package cn.dancingsnow.neoecoae.command;

import static net.minecraft.commands.Commands.literal;

import appeng.api.networking.IGrid;
import cn.dancingsnow.neoecoae.blocks.entity.LargeWorkstationThermalDifficulty;
import cn.dancingsnow.neoecoae.config.NEConfig;
import cn.dancingsnow.neoecoae.network.ECONetwork;
import cn.dancingsnow.neoecoae.network.ECOWorkstationSettingsS2CPacket;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import org.slf4j.LoggerFactory;
import cn.dancingsnow.neoecoae.crafting.execution.ECOCraftingCPU;
import cn.dancingsnow.neoecoae.blocks.entity.computation.ECOComputationSystemBlockEntity;
import cn.dancingsnow.neoecoae.blocks.entity.crafting.ECOCraftingWorkerBlockEntity;
import cn.dancingsnow.neoecoae.blocks.entity.storage.ECOStorageSystemBlockEntity;
import cn.dancingsnow.neoecoae.blocks.storage.ECOStorageSystemBlock;
import cn.dancingsnow.neoecoae.impl.storage.infinite.ECOInfiniteStorageDomains;
import cn.dancingsnow.neoecoae.multiblock.cluster.NEComputationCluster;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import cn.dancingsnow.neoecoae.grid.NEMachineLookup;

public final class NECommands {
    private static final Map<UUID, UUID> STORAGE_RECOVERY = new HashMap<>();

    private NECommands() {}

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(literal("neoecoae")
            .requires(source -> source.hasPermission(2))
            .then(workstation())
            .then(literal("network_report").executes(context -> {
                context.getSource().sendSuccess(() -> Component.literal(
                    cn.dancingsnow.neoecoae.network.MenuDataTransport.report()), false);
                return 1;
            }))
            .then(literal("export_plan").executes(context -> {
                CraftingPlanExport.arm(context.getSource().getPlayerOrException());
                context.getSource().sendSuccess(() -> Component.literal(
                    "The next crafting calculation you open will be exported with all network patterns."), false);
                return 1;
            }))
            .then(literal("clear_fx_workers").executes(context -> clearFxWorkers(context.getSource())))
            .then(literal("storage_recover")
                .then(Commands.argument("uuid", UuidArgument.uuid()).executes(context -> {
                    var source = context.getSource();
                    ServerPlayer player = source.getPlayerOrException();
                    UUID domain = UuidArgument.getUuid(context, "uuid");
                    STORAGE_RECOVERY.remove(player.getUUID());
                    if (!ECOInfiniteStorageDomains.exists(source.getServer(), domain)) {
                        source.sendFailure(Component.translatable(
                            "command.neoecoae.storage_recover.not_found", domain.toString()));
                        return 0;
                    }
                    STORAGE_RECOVERY.put(player.getUUID(), domain);
                    source.sendSuccess(() -> Component.translatable(
                        "command.neoecoae.storage_recover.select_host"), false);
                    return 1;
                })))
            .then(literal("storage_report").executes(context -> storageReport(context.getSource(), null))
                .then(net.minecraft.commands.Commands.argument("pos", net.minecraft.commands.arguments.coordinates.BlockPosArgument.blockPos())
                    .executes(context -> storageReport(context.getSource(),
                        net.minecraft.commands.arguments.coordinates.BlockPosArgument.getLoadedBlockPos(context, "pos"))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> workstation() {
        var temperature = literal("temperature");
        for (var difficulty : LargeWorkstationThermalDifficulty.values()) {
            var mode = literal(difficulty.name().toLowerCase(Locale.ROOT));
            temperature.then(mode.executes(context -> setDifficulty(context.getSource(), difficulty)));
        }
        return literal("workstation")
                .executes(context -> showDifficulty(context.getSource(), false))
                .then(temperature);
    }

    private static int setDifficulty(CommandSourceStack source, LargeWorkstationThermalDifficulty difficulty) {
        var before = NEConfig.largeWorkstationThermalDifficulty;
        try {
            NEConfig.setLargeWorkstationThermalDifficulty(difficulty);
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(NECommands.class).error("Failed to save workstation difficulty", failure);
            source.sendFailure(Component.translatable("command.neoecoae.workstation.save_failed"));
            return 0;
        }

        if (before != difficulty) {
            var packet = new ECOWorkstationSettingsS2CPacket(difficulty);
            for (var player : source.getServer().getPlayerList().getPlayers()) {
                ECONetwork.sendToPlayer(player, packet);
            }
        }
        return showDifficulty(source, before != difficulty);
    }

    private static int showDifficulty(CommandSourceStack source, boolean broadcast) {
        var difficulty = NEConfig.largeWorkstationThermalDifficulty;
        var settings = Component.translatable("command.neoecoae.workstation.settings", difficulty.name());
        source.sendSuccess(() -> settings, broadcast);
        return 1;
    }

    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            var packet = new ECOWorkstationSettingsS2CPacket(NEConfig.largeWorkstationThermalDifficulty);
            ECONetwork.sendToPlayer(player, packet);
        }
    }

    public static void onStorageRecoverClick(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND) return;
        UUID domain = STORAGE_RECOVERY.get(player.getUUID());
        if (domain == null) return;
        if (!player.hasPermissions(2)) {
            STORAGE_RECOVERY.remove(player.getUUID());
            return;
        }
        if (!(event.getLevel().getBlockEntity(event.getPos()) instanceof ECOStorageSystemBlockEntity host)
                || !ECOStorageSystemBlock.isPlayerCloseEnough(event.getLevel(), event.getPos(), player)) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        Component refusal = host.recoverInfiniteDomain(domain);
        if (refusal != null) {
            player.sendSystemMessage(refusal);
            return;
        }
        STORAGE_RECOVERY.remove(player.getUUID());
        player.sendSystemMessage(Component.translatable("command.neoecoae.storage_recover.success", domain.toString()));
    }

    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) STORAGE_RECOVERY.remove(player.getUUID());
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        STORAGE_RECOVERY.clear();
    }

    private static int storageReport(net.minecraft.commands.CommandSourceStack source, net.minecraft.core.BlockPos pos) {
        try {
            var report = ECOInfiniteStorageDomains.diagnosticReport(source.getServer());
            if (pos != null && source.getLevel().getBlockEntity(pos)
                instanceof ECOStorageSystemBlockEntity controller) {
                report.addProperty("controller", pos.toShortString());
                report.addProperty("averageNanos", controller.getPerformanceAverageNanos());
                report.addProperty("p95Nanos", controller.getPerformanceP95Nanos());
                report.addProperty("maxNanos", controller.getPerformanceMaxNanos());
                report.addProperty("details", controller.storageDiagnosticText());
                report.add("controllerFailures", new com.google.gson.Gson().toJsonTree(controller.storageFailures()));
            }
            var directory = source.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("eco-storage-reports");
            java.nio.file.Files.createDirectories(directory);
            var file = directory.resolve("storage-" + UUID.randomUUID() + ".json");
            java.nio.file.Files.writeString(file, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report),
                java.nio.file.StandardOpenOption.CREATE_NEW);
            source.sendSuccess(() -> Component.literal("ECO storage report: " + file.toAbsolutePath()), false);
            return 1;
        } catch (java.io.IOException | RuntimeException e) {
            source.sendFailure(Component.literal("Could not write storage report: " + e));
            return 0;
        }
    }

    private static int clearFxWorkers(net.minecraft.commands.CommandSourceStack source) {
        Set<IGrid> affectedGrids = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        Set<UUID> affectedJobs = new HashSet<>();
        int clearedWorkers = 0;
        int clearedThreads = 0;

        for (ECOCraftingWorkerBlockEntity worker : ECOCraftingWorkerBlockEntity.getLoadedServerWorkers()) {
            var result = worker.discardAllCraftingContents();
            if (result.threadCount() <= 0) {
                continue;
            }
            clearedWorkers++;
            clearedThreads += result.threadCount();
            affectedJobs.addAll(result.jobIds());
            IGrid grid = worker.getMainNode().getGrid();
            if (grid != null) {
                affectedGrids.add(grid);
            }
        }

        int cancelledJobs = cancelAffectedJobs(affectedGrids, affectedJobs);
        int finalClearedWorkers = clearedWorkers;
        int finalClearedThreads = clearedThreads;
        int finalCancelledJobs = cancelledJobs;
        source.sendSuccess(() -> Component.literal(
            "Cleared " + finalClearedThreads + " FX worker thread(s) in " + finalClearedWorkers
                + " loaded core(s); cancelled " + finalCancelledJobs + " crafting job(s). No items were dropped."
        ), true);
        return clearedThreads;
    }

    private static int cancelAffectedJobs(Set<IGrid> grids, Set<UUID> affectedJobs) {
        if (affectedJobs.isEmpty()) {
            return 0;
        }
        Set<NEComputationCluster> clusters = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (IGrid grid : grids) {
            for (ECOComputationSystemBlockEntity host : NEMachineLookup.getMachines(grid, ECOComputationSystemBlockEntity.class)) {
                if (host.getCluster() != null) {
                    clusters.add(host.getCluster());
                }
            }
        }

        int cancelled = 0;
        for (NEComputationCluster cluster : clusters) {
            for (ECOCraftingCPU cpu : cluster.getActiveCPUs()) {
                for (UUID jobId : affectedJobs) {
                    if (cpu.getLogic().hasCraftingJob(jobId)) {
                        cpu.getLogic().cancel();
                        cancelled++;
                        break;
                    }
                }
            }
        }
        return cancelled;
    }
}
