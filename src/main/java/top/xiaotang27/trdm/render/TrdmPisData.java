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
 * PIS 屏幕的数据层：把 MTR3 的到站信息换成 {@link TrdmPisPanel} 要的一帧数据。
 * <p>
 * 数据按<b>站台</b>缓存 100 ms：原本每块屏每帧都要复制 + 排序一遍到站列表、再建两个
 * {@link java.text.SimpleDateFormat}，同屏十几块屏就是每秒上千次分配。PIS 显示的最小
 * 变化单位是「分钟」，100 ms 的新鲜度完全够，所以所有屏共用同一份快照。
 * <p>
 * 只在渲染线程调用（和 BER 同一线程），不做额外同步。
 */
public final class TrdmPisData {

    private static final String[] WEEKDAYS = {"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy / MM / dd", Locale.ROOT);

    /** 快照有效期：100 ms。 */
    private static final long SNAPSHOT_TTL_MS = 100L;
    /** 快照条目过了这么久还没人用就清掉（一块屏切走 / 拆掉之后不留垃圾）。 */
    private static final long SNAPSHOT_IDLE_MS = 10_000L;

    private static final Map<Long, Cached> SNAPSHOTS = new HashMap<>();

    private static long clockSecond = -1L;
    private static String clockText = "";
    private static String dateText = "";

    private TrdmPisData() {
    }

    /** 一帧里和「时间」无关的部分：到站信息 + 时钟 / 日期。 */
    public record Snapshot(TrdmPisPanel.Arrival first, TrdmPisPanel.Arrival second,
                           String clock, String date) {
    }

    private record Cached(Snapshot snapshot, long stamp) {
    }

    /** 方块所在站台的 id（没手动选就用最近站台）。 */
    public static long resolvePlatformId(BlockPos pos, long stored) {
        if (stored != 0) {
            return stored;
        }
        return RailwayData.getClosePlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE, pos);
    }

    /**
     * 站台当前的版面数据（缓存 100 ms）。
     * 同一个站台的多块屏调用返回同一个 {@link Snapshot}，不会每块屏各算一遍。
     */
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

    /** 一帧的完整数据（跑马灯偏移由渲染端给）。保留给预览工具 / 旧调用方。 */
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
        // 日期按参考图的写法留空格：2026 / 03 / 25 星期三
        dateText = DATE.format(time) + " " + WEEKDAYS[time.getDayOfWeek().getValue() % 7];
    }

    private static void prune(long now) {
        SNAPSHOTS.entrySet().removeIf(entry -> now - entry.getValue().stamp() > SNAPSHOT_IDLE_MS);
        if (SNAPSHOTS.size() > 64) {
            SNAPSHOTS.clear();
        }
    }

    /**
     * 这个站台的到站列表（按到达时间升序）。
     * <p>
     * MTR 只把「玩家 16 格内的站台 / 玩家所在车站的站台」的时刻表同步给客户端：
     * 屏幕放得离站台轨道较远、但手动选了站台时，本地根本没有这个站台的数据，
     * 所以本地列表为空时向服务端单独要一份（见 {@link PisScheduleClient}）。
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

    /** MTR 自己同步下来的那份时刻表（客户端只保留玩家附近站台的）。 */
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

    /** 一趟车 → 版面要的数据。 */
    private static TrdmPisPanel.Arrival toArrival(ScheduleEntry entry, long now) {
        final long remainingMillis = entry.arrivalMillis - now;
        // 向上取整：还剩 30 秒也显示 1 分钟，避免「0 分钟」闪一下
        final int seconds = (int) Math.max(0, Math.ceil(remainingMillis / 1000D));
        return new TrdmPisPanel.Arrival(seconds, destination(entry), entry.trainCars);
    }

    /** 终点站（MTR 的「中文|English」字符串）。 */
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
            // 站序越界之类的情况不让整块屏崩掉，退回线路名
            return route.name == null ? "" : route.name;
        }
    }
}
