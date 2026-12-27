package top.xiaotang27.trdm.client;

import mtr.data.ScheduleEntry;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
import top.xiaotang27.trdm.net.PisScheduleNetwork;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 客户端 PIS 远端时刻表缓存：MTR 未同步的站台经 {@link PisScheduleNetwork} 单独请求；渲染线程只排队、客户端 tick 在主线程发送，回包写入后渲染线程只读。 */
public final class PisScheduleClient {

    /** 同站台请求最小间隔（毫秒）。 */
    private static final long REQUEST_INTERVAL_MS = 3_000L;
    /** 数据新鲜时效（毫秒）。 */
    private static final long FRESH_MS = 10_000L;
    /** 过期数据最多保留时长（毫秒），避免服务端未回包时闪回「虚位以待」。 */
    private static final long KEEP_MS = 30_000L;

    private record Cached(List<ScheduleEntry> entries, long stamp) {
    }

    private static final Map<Long, Cached> CACHE = new ConcurrentHashMap<>();
    private static final Map<Long, Long> REQUESTED_AT = new ConcurrentHashMap<>();
    private static final Set<Long> PENDING = ConcurrentHashMap.newKeySet();

    private PisScheduleClient() {
    }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(PisScheduleNetwork.RESPONSE,
                (client, handler, buffer, responseSender) -> {
                    final long platformId = buffer.readLong();
                    final int count = buffer.readVarInt();
                    final List<ScheduleEntry> entries = new ArrayList<>(Math.max(0, count));
                    for (int index = 0; index < count; index++) {
                        final long arrivalMillis = buffer.readLong();
                        final int trainCars = buffer.readVarInt();
                        final long routeId = buffer.readLong();
                        final int currentStationIndex = buffer.readVarInt();
                        entries.add(new ScheduleEntry(arrivalMillis, trainCars, routeId, currentStationIndex));
                    }
                    client.execute(() -> accept(platformId, entries));
                });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
    }

    public static void request(long platformId) {
        if (platformId == 0) {
            return;
        }
        final long now = System.currentTimeMillis();
        final Long last = REQUESTED_AT.get(platformId);
        if (last != null && now - last < REQUEST_INTERVAL_MS) {
            return;
        }
        PENDING.add(platformId);
    }

    public static void tick() {
        if (PENDING.isEmpty()) {
            return;
        }
        if (!ClientPlayNetworking.canSend(PisScheduleNetwork.REQUEST)) {
            PENDING.clear();
            return;
        }
        final long now = System.currentTimeMillis();
        for (final Long platformId : new ArrayList<>(PENDING)) {
            PENDING.remove(platformId);
            final Long last = REQUESTED_AT.get(platformId);
            if (last != null && now - last < REQUEST_INTERVAL_MS) {
                continue;
            }
            REQUESTED_AT.put(platformId, now);
            final FriendlyByteBuf buffer = PacketByteBufs.create();
            buffer.writeLong(platformId);
            try {
                ClientPlayNetworking.send(PisScheduleNetwork.REQUEST, buffer);
            } catch (RuntimeException ignored) {
                // 连接正在断开：丢掉这一批，下次进世界会重新请求
                PENDING.clear();
                return;
            }
        }
    }

    public static boolean hasFresh(long platformId) {
        final Cached cached = CACHE.get(platformId);
        return cached != null && System.currentTimeMillis() - cached.stamp() < FRESH_MS;
    }

    /** 缓存的到站列表；超期即丢弃。 */
    public static List<ScheduleEntry> arrivals(long platformId) {
        final Cached cached = CACHE.get(platformId);
        if (cached == null) {
            return List.of();
        }
        if (System.currentTimeMillis() - cached.stamp() > KEEP_MS) {
            CACHE.remove(platformId);
            return List.of();
        }
        return cached.entries();
    }

    private static void accept(long platformId, List<ScheduleEntry> entries) {
        if (platformId == 0) {
            return;
        }
        final long now = System.currentTimeMillis();
        CACHE.put(platformId, new Cached(List.copyOf(entries), now));
        if (CACHE.size() > 128) {
            CACHE.entrySet().removeIf(entry -> now - entry.getValue().stamp() > KEEP_MS);
        }
    }

    public static void clear() {
        CACHE.clear();
        REQUESTED_AT.clear();
        PENDING.clear();
    }
}
