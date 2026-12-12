package top.xiaotang27.trdm.net;

import mtr.data.RailwayData;
import mtr.data.ScheduleEntry;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import top.xiaotang27.trdm.Trdm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PIS 时刻表补发：MTR 只把「玩家 16 格内的站台、或玩家所在车站的站台」的时刻表同步给客户端
 * （服务端 {@code RailwayData.lambda$simulateTrains$7} 的过滤规则）。
 * 屏幕放得离站台轨道比较远、但手动选了站台时，客户端手里没有这个站台的数据，
 * 屏上就会一直「虚位以待」——于是这里单独向服务端要一份。
 * <p>
 * 请求 / 响应都只是「站台 id + 接下来几班车」，数据量很小；同一玩家 0.25 秒内最多处理一次请求，
 * 客户端那边还有自己的 3 秒节流，正常十几块屏也只会是每秒几个小包。
 */
public final class PisScheduleNetwork {

    /** C2S：站台 id。 */
    public static final ResourceLocation REQUEST = Trdm.id("pis_schedule_request");

    /** S2C：站台 id + 到站条目（到达时刻 / 车厢数 / 线路 / 当前站序）。 */
    public static final ResourceLocation RESPONSE = Trdm.id("pis_schedule_response");

    /** 一次最多回几班车（PIS 只用前两班，多给几班做缓冲）。 */
    private static final int MAX_ENTRIES = 8;

    /** 同一玩家两次请求之间的最小间隔（网络层），客户端自己的节流在 3 秒。 */
    private static final long MIN_REQUEST_INTERVAL_MS = 250L;

    /** 玩家 UUID → 上次处理请求的时间；超过 1 分钟没人再问就清掉。 */
    private static final Map<UUID, Long> LAST_REQUEST = new ConcurrentHashMap<>();

    private PisScheduleNetwork() {
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(REQUEST, (server, player, handler, buffer, responseSender) -> {
            final long platformId = buffer.readLong();
            server.execute(() -> respond(player, platformId));
        });
    }

    /** 把一个站台接下来最多 {@link #MAX_ENTRIES} 班车回给客户端。 */
    private static void respond(ServerPlayer player, long platformId) {
        if (platformId == 0) {
            return;
        }
        final long now = System.currentTimeMillis();
        final Long last = LAST_REQUEST.get(player.getUUID());
        if (last != null && now - last < MIN_REQUEST_INTERVAL_MS) {
            return;
        }
        LAST_REQUEST.put(player.getUUID(), now);
        if (LAST_REQUEST.size() > 256) {
            LAST_REQUEST.entrySet().removeIf(entry -> now - entry.getValue() > 60_000L);
        }

        final ServerLevel level = player.serverLevel();
        final RailwayData railwayData = RailwayData.getInstance(level);
        if (railwayData == null) {
            return;
        }
        final List<ScheduleEntry> schedules = railwayData.getSchedulesAtPlatform(platformId);
        final List<ScheduleEntry> entries = new ArrayList<>();
        if (schedules != null) {
            for (final ScheduleEntry entry : schedules) {
                if (entry != null) {
                    entries.add(entry);
                }
            }
        }
        entries.sort(Comparator.naturalOrder());

        final FriendlyByteBuf buffer = PacketByteBufs.create();
        buffer.writeLong(platformId);
        final int count = Math.min(MAX_ENTRIES, entries.size());
        buffer.writeVarInt(count);
        for (int index = 0; index < count; index++) {
            final ScheduleEntry entry = entries.get(index);
            buffer.writeLong(entry.arrivalMillis);
            buffer.writeVarInt(entry.trainCars);
            buffer.writeLong(entry.routeId);
            buffer.writeVarInt(entry.currentStationIndex);
        }
        try {
            ServerPlayNetworking.send(player, RESPONSE, buffer);
        } catch (RuntimeException ignored) {
            // 玩家正在断开：这个回包丢掉即可，客户端下次进世界会重新请求
        }
    }
}
