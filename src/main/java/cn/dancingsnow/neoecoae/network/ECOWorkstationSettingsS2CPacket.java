package cn.dancingsnow.neoecoae.network;

import cn.dancingsnow.neoecoae.blocks.entity.LargeWorkstationThermalDifficulty;
import cn.dancingsnow.neoecoae.config.NEConfig;
import cn.dancingsnow.neoecoae.platform.network.NEPacketContext;
import cn.dancingsnow.neoecoae.platform.network.NEStreamCodec;
import net.minecraft.network.FriendlyByteBuf;

public record ECOWorkstationSettingsS2CPacket(LargeWorkstationThermalDifficulty difficulty) {
    public static final NEStreamCodec<FriendlyByteBuf, ECOWorkstationSettingsS2CPacket> STREAM_CODEC =
            NEStreamCodec.of(
                    (buffer, packet) -> buffer.writeEnum(packet.difficulty()),
                    buffer -> new ECOWorkstationSettingsS2CPacket(buffer.readEnum(LargeWorkstationThermalDifficulty.class))
            );

    public static void handle(ECOWorkstationSettingsS2CPacket packet, NEPacketContext context) {
        // The local player and integrated server already share the active difficulty.
        if (!context.context().getNetworkManager().isMemoryConnection()) {
            context.enqueueWork(() -> NEConfig.largeWorkstationThermalDifficulty = packet.difficulty());
        }
    }
}
