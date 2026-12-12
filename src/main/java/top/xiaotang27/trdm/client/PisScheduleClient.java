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

/**
 * PIS 远端时刻表缓存（客户端）：MTR 没同步过来的站台，由 {@link PisScheduleNetwork}
 * 单独向服务端要一份。
 * <p>
 * 请求从渲染线程排队、由客户端 tick 统一发出（网络发送放在主线程）；
 * 服务端回包在客户端线程写入缓存，渲染线程只读。
 */
public final class PisScheduleClient {

    /** 同一站台两次请求之间至少隔这么久（毫秒）。 */
    private static final long REQUEST_INTERVAL_MS = 3_000L;
    /** 收到的那份数据在这么久之内算「新鲜」，不再重复请求。 */
    private static final long FRESH_MS = 10_000L;
    /** 过期数据最多再顶这么久，避免服务端没回包时屏幕闪回「虚位以待」。 */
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

    /** 渲染线程调用：这个站台的时刻表 MTR 没同步过，排队向服务端要一份（内部节流）。 */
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

    /** 客户端 tick：把排队的请求发出去。 */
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

    /** 这个站台的数据是否还「新鲜」（不需要再发请求）。 */
    public static boolean hasFresh(long platformId) {
        final Cached cached = CACHE.get(platformId);
        return cached != null && System.currentTimeMillis() - cached.stamp() < FRESH_MS;
    }

    /** 缓存里的到站列表（可能略微过期；超过 {@link #KEEP_MS} 才丢掉）。 */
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

    /** 退出世界 / 换维度时清空。 */
    public static void clear() {
        CACHE.clear();
        REQUESTED_AT.clear();
        PENDING.clear();
    }
}
