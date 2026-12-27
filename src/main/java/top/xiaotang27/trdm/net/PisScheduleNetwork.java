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
 * PIS 时刻表补发：MTR 只同步玩家 16 格内的站台或所在车站的站台时刻表（RailwayData.lambda$simulateTrains$7）。远处屏幕手动选站台时客户端没有数据，故单独请求；
 * 每玩家 0.25 秒最多处理一次，客户端另有 3 秒节流。
 */
public final class PisScheduleNetwork {

    /** C2S：站台 id。 */
    public static final ResourceLocation REQUEST = Trdm.id("pis_schedule_request");

    /** S2C：站台 id + 到站条目（到达时刻、车厢数、线路、当前站序）。 */
    public static final ResourceLocation RESPONSE = Trdm.id("pis_schedule_response");

    /** 单次最多返回的条目数；PIS 只用前两班。 */
    private static final int MAX_ENTRIES = 8;

    /** 同玩家请求最小间隔；客户端另有 3 秒节流。 */
    private static final long MIN_REQUEST_INTERVAL_MS = 250L;

    /** 玩家 UUID → 上次请求时间；闲置超 1 分钟清理。 */
    private static final Map<UUID, Long> LAST_REQUEST = new ConcurrentHashMap<>();

    private PisScheduleNetwork() {
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(REQUEST, (server, player, handler, buffer, responseSender) -> {
            final long platformId = buffer.readLong();
            server.execute(() -> respond(player, platformId));
        });
    }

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
        }
    }
}
