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

public final class TrdmBigSignContent {

    /** 版面内容；站名为 MTR「中文|English」，{@code badges} 按线路名排序。 */
    public record Content(String stationName, List<TrdmHeaderTextures.Badge> badges, String exitName,
                          boolean zhanStyle, boolean elevator) {
    }

    private TrdmBigSignContent() {
    }

    /** 整段牌的内容缓存，避免各格重复解析车站与线路。 */
    private static final long CACHE_TTL_MS = 250L;
    private static final Map<RunKey, Cached> CACHE = new java.util.HashMap<>();

    private record RunKey(ResourceKey<Level> dimension, BlockPos start, int length) {
    }

    private record Cached(Content content, long stamp) {
    }

    /** {@link #resolve} 的缓存版：同段共享结果，250 ms 过期，出口/后缀改动当帧生效；各格须用相同的段首与段长键。 */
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

    /** 切换世界或资源重载时清空缓存。 */
    public static void invalidate() {
        CACHE.clear();
    }

    /** 解析整段牌内容；不在车站范围内返回 {@code null}。 */
    public static Content resolve(Level world, List<BlockPos> run) {
        if (run.isEmpty()) {
            return null;
        }
        final Station station = resolveStation(run.get(0));
        if (station == null) {
            return null;
        }

        // 出口、后缀、电梯设置取段内任一已配置格。
        BlockTrdmBigStationSign.TileEntityTrdmBigStationSign source = null;
        for (final BlockPos member : run) {
            if (!(world.getBlockEntity(member) instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign sign)) {
                continue;
            }
            if (source == null) {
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
        // 存的出口名已失效时退回本站排序后的第一个出口，跟随 MTR 数据。
        if (!exitName.isEmpty() && !ExitNames.isKnown(station, exitName)) {
            final List<String> exitNames = new ArrayList<>(station.exits.keySet());
            exitNames.sort(ExitNames::compare);
            if (!exitNames.isEmpty()) {
                exitName = exitNames.get(0);
            }
        }

        // 全部线路按线路名排序后绘成编号块。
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

    /** 定位车站：优先站区范围内，否则取最近站台所属车站。 */
    public static Station resolveStation(BlockPos pos) {
        final Station inArea = StationScope.stationAt(ClientData.STATIONS, pos);
        if (inArea != null) {
            return inArea;
        }
        final long closestPlatformId = RailwayData.getClosePlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE, pos);
        return closestPlatformId == 0 ? null : ClientData.DATA_CACHE.platformIdToStation.get(closestPlatformId);
    }

    /** 将「3号线|Line 3」拆成中英文；第一个「||」起为注释并忽略（如「6号线|Line 6||1」）。 */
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
