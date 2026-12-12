package top.xiaotang27.trdm.render;

import mtr.client.ClientCache;
import mtr.client.ClientData;
import mtr.data.RailwayData;
import mtr.data.Station;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import top.xiaotang27.trdm.block.BlockTrdmBigStationSign;
import top.xiaotang27.trdm.control.ExitNames;
import top.xiaotang27.trdm.control.StationScope;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 大站名牌（墙挂 / 悬挂两款共用）的「内容」：站名、本站所有线路的编号块、出口字母、
 * 站名后缀（STATION / ZHAN）、无障碍电梯牌开关。
 */
public final class TrdmBigSignContent {

    /**
     * @param stationName 本站（MTR 的「中文|English」）
     * @param badges      本站所有线路的编号标识，按线路名排序
     */
    public record Content(String stationName, List<TrdmHeaderTextures.Badge> badges, String exitName,
                          boolean zhanStyle, boolean elevator) {
    }

    private TrdmBigSignContent() {
    }

    /** 整段牌的版面内容缓存：合并牌里的每一格每帧都会来查一次，没必要每格重查车站、重排线路。 */
    private static final long CACHE_TTL_MS = 250L;
    private static final Map<RunKey, Cached> CACHE = new java.util.HashMap<>();

    private record RunKey(ResourceKey<Level> dimension, BlockPos start, int length) {
    }

    private record Cached(Content content, long stamp) {
    }

    /**
     * {@link #resolve} 的缓存版：同一段牌的所有格子共用一份内容（250 ms 过期，改出口 / 后缀当帧生效）。
     * <p>
     * 每格都要按「段首 + 段长」共用同一个 key，否则每格各查一遍车站和线路列表。
     */
    public static Content resolveCached(Level world, List<BlockPos> run) {
        if (run.isEmpty()) {
            return null;
        }
        final long now = System.currentTimeMillis();
        final RunKey key = new RunKey(world.dimension(), run.get(0).immutable(), run.size());
        final Cached cached = CACHE.get(key);
        if (cached != null && now - cached.stamp() < CACHE_TTL_MS) {
            return cached.content();
        }
        final Content content = resolve(world, run);
        if (CACHE.size() > 512) {
            CACHE.clear();
        }
        CACHE.put(key, new Cached(content, now));
        return content;
    }

    /** 换世界 / 资源重载后丢掉缓存（车站、出口、线路都可能已经变了）。 */
    public static void invalidate() {
        CACHE.clear();
    }

    /** 解出一整段牌要画的内容；牌不在任何车站范围内时返回 null。 */
    public static Content resolve(Level world, List<BlockPos> run) {
        if (run.isEmpty()) {
            return null;
        }
        final Station station = resolveStation(run.get(0));
        if (station == null) {
            return null;
        }

        // 出口 / 后缀 / 无障碍电梯牌：段里任何一格被设置过就认它
        BlockTrdmBigStationSign.TileEntityTrdmBigStationSign source = null;
        for (final BlockPos member : run) {
            if (!(world.getBlockEntity(member) instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign sign)) {
                continue;
            }
            if (source == null) {
                // 兜底：整段都没设置过就用段首那格
                source = sign;
            }
            if (sign.isConfigured()) {
                source = sign;
                break;
            }
        }
        if (source == null) {
            return null;
        }

        final String stationName = station.name;
        String exitName = source.getExitName();
        // 出口被改名 / 删掉之后，存的旧名字在车站里就不存在了 —— 这时退到本站排序后的第一个出口，
        // 保证牌子上那个字母始终跟着 MTR 里的出口信息走。
        if (!exitName.isEmpty() && !ExitNames.isKnown(station, exitName)) {
            final List<String> exitNames = new ArrayList<>(station.exits.keySet());
            exitNames.sort(ExitNames::compare);
            if (!exitNames.isEmpty()) {
                exitName = exitNames.get(0);
            }
        }

        // 本站所有线路：按线路名排序，全部画进编号块（每块粗白描边）
        final Map<Integer, ClientCache.ColorNameTuple> stationRoutes = ClientData.DATA_CACHE.stationIdToRoutes.get(station.id);
        final List<TrdmHeaderTextures.Badge> badges = new ArrayList<>();
        if (stationRoutes != null && !stationRoutes.isEmpty()) {
            final List<ClientCache.ColorNameTuple> sorted = new ArrayList<>(stationRoutes.values());
            sorted.sort(Comparator.comparing((ClientCache.ColorNameTuple tuple) -> tuple.name, String.CASE_INSENSITIVE_ORDER));
            for (final ClientCache.ColorNameTuple tuple : sorted) {
                final String[] parts = splitRouteName(tuple.name);
                badges.add(new TrdmHeaderTextures.Badge(tuple.color, parts[0], parts[1]));
            }
        }

        return new Content(stationName, badges, exitName, source.isZhanStyle(), source.isElevator());
    }

    /** 找标牌所在车站：站区范围内的车站，没有就用最近站台所属车站。 */
    public static Station resolveStation(BlockPos pos) {
        final Station inArea = StationScope.stationAt(ClientData.STATIONS, pos);
        if (inArea != null) {
            return inArea;
        }
        final long closestPlatformId = RailwayData.getClosePlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE, pos);
        return closestPlatformId == 0 ? null : ClientData.DATA_CACHE.platformIdToStation.get(closestPlatformId);
    }

    /**
     * 「3号线|Line 3」→「3号线」「Line 3」。
     * 「||」后面是注释（如「6号线|Line 6||1」），中英文与牌面都忽略：在第一个「||」处截断。
     */
    public static String[] splitRouteName(String routeName) {
        String name = routeName == null ? "" : routeName.trim();
        final int comment = name.indexOf("||");
        if (comment >= 0) {
            name = name.substring(0, comment).trim();
        }
        final String[] parts = name.split("\\|");
        if (parts.length == 1) {
            return new String[]{name, ""};
        }
        final StringBuilder english = new StringBuilder();
        for (int i = 1; i < parts.length; i++) {
            final String part = parts[i].trim();
            if (!part.isEmpty()) {
                if (english.length() > 0) {
                    english.append(' ');
                }
                english.append(part);
            }
        }
        return new String[]{parts[0].trim(), english.toString()};
    }
}
