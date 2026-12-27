package top.xiaotang27.trdm.render;

import mtr.client.ClientData;
import mtr.data.RailwayData;
import mtr.data.Route;
import mtr.data.ScheduleEntry;
import net.minecraft.core.BlockPos;
import top.xiaotang27.trdm.client.PisScheduleClient;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PIS 数据层：按站台缓存 100 ms 的到站快照，同站台多屏共用，避免每帧重复排序与分配。
 * 仅限渲染线程调用（与 BER 同线程），无需额外同步。
 */
public final class TrdmPisData {

    private static final String[] WEEKDAYS = {"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy / MM / dd", Locale.ROOT);

    private static final long SNAPSHOT_TTL_MS = 100L;
    /** 超过此时长未使用的条目会清除，避免已拆屏幕残留快照。 */
    private static final long SNAPSHOT_IDLE_MS = 10_000L;

    private static final Map<Long, Cached> SNAPSHOTS = new HashMap<>();

    private static long clockSecond = -1L;
    private static String clockText = "";
    private static String dateText = "";

    private TrdmPisData() {
    }

    /** 一帧快照：前两趟到站、时钟与日期文本。 */
    public record Snapshot(TrdmPisPanel.Arrival first, TrdmPisPanel.Arrival second,
                           String clock, String date) {
    }

    private record Cached(Snapshot snapshot, long stamp) {
    }

    /** 优先用已存的站台 id；未选（0）则取最近站台。 */
    public static long resolvePlatformId(BlockPos pos, long stored) {
        if (stored != 0) {
            return stored;
        }
        return RailwayData.getClosePlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE, pos);
    }

    public static Snapshot snapshot(long platformId) {
        final long now = System.currentTimeMillis();
        final Cached cached = SNAPSHOTS.get(platformId);
        if (cached != null && now - cached.stamp() < SNAPSHOT_TTL_MS) {
            return cached.snapshot();
        }
        final Snapshot snapshot = build(platformId, now);
        SNAPSHOTS.put(platformId, new Cached(snapshot, now));
        if (SNAPSHOTS.size() > 64) {
            prune(now);
        }
        return snapshot;
    }

    /** 完整一帧视图，跑马灯偏移由渲染端传入。 */
    public static TrdmPisPanel.View view(long platformId, String ticker, float tickerOffset) {
        final Snapshot snapshot = snapshot(platformId);
        return new TrdmPisPanel.View(snapshot.first(), snapshot.second(),
                snapshot.clock(), snapshot.date(), ticker, tickerOffset);
    }

    /** 换世界 / 资源重载后丢掉缓存。 */
    public static void clear() {
        SNAPSHOTS.clear();
        clockSecond = -1L;
        clockText = "";
        dateText = "";
    }

    private static Snapshot build(long platformId, long now) {
        final List<ScheduleEntry> arrivals = arrivals(platformId);
        final TrdmPisPanel.Arrival first = arrivals.size() > 0 ? toArrival(arrivals.get(0), now) : null;
        final TrdmPisPanel.Arrival second = arrivals.size() > 1 ? toArrival(arrivals.get(1), now) : null;
        refreshClock(now);
        return new Snapshot(first, second, clockText, dateText);
    }

    private static void refreshClock(long now) {
        final long second = now / 1000L;
        if (second == clockSecond) {
            return;
        }
        clockSecond = second;
        final LocalDateTime time = LocalDateTime.now();
        clockText = CLOCK.format(time);
        dateText = DATE.format(time) + " " + WEEKDAYS[time.getDayOfWeek().getValue() % 7];
    }

    private static void prune(long now) {
        SNAPSHOTS.entrySet().removeIf(entry -> now - entry.getValue().stamp() > SNAPSHOT_IDLE_MS);
        if (SNAPSHOTS.size() > 64) {
            SNAPSHOTS.clear();
        }
    }

    /**
     * 站台到站列表（按到达时间升序）。MTR 只同步玩家 16 格内或所在车站的站台时刻表；
     * 本地为空时向服务端单独请求（见 {@link PisScheduleClient}）。
     */
    public static List<ScheduleEntry> arrivals(long platformId) {
        if (platformId == 0) {
            return List.of();
        }
        final List<ScheduleEntry> synced = syncedArrivals(platformId);
        if (!synced.isEmpty()) {
            return synced;
        }
        if (!PisScheduleClient.hasFresh(platformId)) {
            PisScheduleClient.request(platformId);
        }
        final List<ScheduleEntry> remote = PisScheduleClient.arrivals(platformId);
        if (remote.isEmpty()) {
            return List.of();
        }
        final List<ScheduleEntry> entries = new ArrayList<>(remote);
        entries.sort(Comparator.naturalOrder());
        return entries;
    }

    /** MTR 同步的时刻表（客户端只保留玩家附近站台）。 */
    @SuppressWarnings("unchecked")
    private static List<ScheduleEntry> syncedArrivals(long platformId) {
        final Map<Long, ?> schedules = (Map<Long, ?>) (Map<?, ?>) ClientData.SCHEDULES_FOR_PLATFORM;
        if (schedules == null) {
            return List.of();
        }
        final Object value = schedules.get(platformId);
        if (!(value instanceof Collection<?> collection)) {
            return List.of();
        }
        final List<ScheduleEntry> entries = new ArrayList<>();
        for (final Object element : collection) {
            if (element instanceof ScheduleEntry entry) {
                entries.add(entry);
            }
        }
        entries.sort(Comparator.naturalOrder());
        return entries;
    }

    private static TrdmPisPanel.Arrival toArrival(ScheduleEntry entry, long now) {
        final long remainingMillis = entry.arrivalMillis - now;
        // 向上取整，避免不足 1 分钟时显示「0 分钟」闪一下。
        final int seconds = (int) Math.max(0, Math.ceil(remainingMillis / 1000D));
        return new TrdmPisPanel.Arrival(seconds, destination(entry), entry.trainCars);
    }

    /** 终点站名，沿用 MTR 的「中文|English」格式。 */
    public static String destination(ScheduleEntry entry) {
        final Route route = ClientData.DATA_CACHE.routeIdMap.get(entry.routeId);
        if (route == null) {
            return "";
        }
        try {
            final String destination = ClientData.DATA_CACHE.getFormattedRouteDestination(
                    route, entry.currentStationIndex, "");
            return destination == null ? "" : destination;
        } catch (Exception e) {
            // 站序越界等异常时退回线路名，避免整块屏崩溃。
            return route.name == null ? "" : route.name;
        }
    }
}
