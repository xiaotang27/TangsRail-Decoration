package top.xiaotang27.trdm.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
import top.xiaotang27.trdm.control.PlatformStopOffsets;
import top.xiaotang27.trdm.net.StopOffsetNetwork;

import java.util.HashMap;
import java.util.Map;

/** 站台停车位置偏移的客户端收发：接收服务端快照、把界面里改好的值发回去。 */
public final class StopOffsetClientNetwork {

    private StopOffsetClientNetwork() {
    }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(StopOffsetNetwork.SYNC,
                (client, handler, buffer, responseSender) -> {
                    final int count = buffer.readVarInt();
                    final Map<Long, PlatformStopOffsets.Entry> entries = new HashMap<>(Math.max(0, count));
                    for (int index = 0; index < count; index++) {
                        final long platformId = buffer.readLong();
                        final boolean enabled = buffer.readBoolean();
                        final int offsetHundredths = buffer.readVarInt();
                        entries.put(platformId, new PlatformStopOffsets.Entry(enabled, offsetHundredths));
                    }
                    client.execute(() -> PlatformStopOffsets.replaceAll(entries));
                });
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> PlatformStopOffsets.clear());
    }

    /** 仪表板里保存后发给服务端；服务端校验通过会广播回所有人。 */
    public static void sendUpdate(long platformId, boolean enabled, int offsetHundredths) {
        if (!ClientPlayNetworking.canSend(StopOffsetNetwork.UPDATE)) {
            return;
        }
        final FriendlyByteBuf buffer = PacketByteBufs.create();
        buffer.writeLong(platformId);
        buffer.writeBoolean(enabled);
        buffer.writeVarInt(offsetHundredths);
        try {
            ClientPlayNetworking.send(StopOffsetNetwork.UPDATE, buffer);
        } catch (RuntimeException ignored) {
            // 界面在退出世界时也会收到 remove 事件，这时连接已经关了，不必再发包。
        }
    }
}
