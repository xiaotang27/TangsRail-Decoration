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
 * 站台停车位置偏移的网络同步。
 * <p>
 * 一条 C2S（仪表板里改完设置）+ 一条 S2C（整份快照）。偏移是服务端权威的：
 * 服务端校验权限 / 站台是否存在 / 数值范围后落盘，再把整份表广播给所有人；
 * 玩家进服时也会收到一次，保证客户端本地模拟列车时用的偏移和服务端一致。
 * <p>
 * 不走 MTR 的平台更新包，是为了不改 MTR 自己的平台序列化格式：没装 TRDM 的
 * 原版 MTR 客户端只是看不到这个设置界面，列车位置仍以服务端同步为准。
 */
public final class StopOffsetNetwork {

    /** C2S：站台 id + 是否启用 + 偏移格数（0.01 格为单位）。 */
    public static final ResourceLocation UPDATE = Trdm.id("stop_offset_update");

    /** S2C：整份快照（站台数量 + 每个站台的 id / 启用 / 偏移）。 */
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

    /** 服务端校验后写入内存与存档，并广播给所有在线玩家。 */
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
