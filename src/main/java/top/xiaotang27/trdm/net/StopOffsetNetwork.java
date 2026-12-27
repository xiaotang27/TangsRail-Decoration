package top.xiaotang27.trdm.net;

import mtr.data.RailwayData;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.control.PlatformStopOffsets;
import top.xiaotang27.trdm.server.ServerStopOffsets;

import java.util.Map;

/**
 * 站台停车偏移同步：C2S 修改 + S2C 整表快照。服务端校验权限、站台和范围后落盘并广播，进服时也下发，保证客户端本地模拟一致。
 * 不经 MTR 平台更新包，避免改动其序列化；未装 TRDM 的客户端只缺设置界面，列车位置仍以服务端同步为准。
 */
public final class StopOffsetNetwork {

    /** C2S：站台 id + 启用 + 偏移（0.01 格）。 */
    public static final ResourceLocation UPDATE = Trdm.id("stop_offset_update");

    /** S2C：整表快照（数量 + 各站台 id / 启用 / 偏移）。 */
    public static final ResourceLocation SYNC = Trdm.id("stop_offset_sync");

    private StopOffsetNetwork() {
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(UPDATE, (server, player, handler, buffer, responseSender) -> {
            final long platformId = buffer.readLong();
            final boolean enabled = buffer.readBoolean();
            final int offsetHundredths = buffer.readVarInt();
            server.execute(() -> applyUpdate(server, player, platformId, enabled, offsetHundredths));
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> sendSnapshot(handler.player));
    }

    /** 校验后写入内存与存档并广播。 */
    private static void applyUpdate(MinecraftServer server, ServerPlayer player, long platformId, boolean enabled,
                                    int offsetHundredths) {
        if (RailwayData.hasNoPermission(player)) {
            return;
        }
        final RailwayData railwayData = RailwayData.getInstance(player.level());
        if (railwayData == null || railwayData.platforms.stream().noneMatch(platform -> platform.id == platformId)) {
            return;
        }
        ServerStopOffsets.set(platformId, enabled, offsetHundredths);
        ServerStopOffsets.save();
        for (final ServerPlayer target : server.getPlayerList().getPlayers()) {
            sendSnapshot(target);
        }
    }

    private static void sendSnapshot(ServerPlayer player) {
        final Map<Long, PlatformStopOffsets.Entry> snapshot = ServerStopOffsets.snapshot();
        final FriendlyByteBuf buffer = PacketByteBufs.create();
        buffer.writeVarInt(snapshot.size());
        snapshot.forEach((platformId, entry) -> {
            buffer.writeLong(platformId);
            buffer.writeBoolean(entry.enabled());
            buffer.writeVarInt(entry.offsetHundredths());
        });
        ServerPlayNetworking.send(player, SYNC, buffer);
    }
}
