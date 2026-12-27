package top.xiaotang27.trdm.client;

import mtr.client.ClientCache;
import mtr.client.ClientData;
import mtr.data.Platform;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 站台的统一摘要（站台名与停靠线路），供 {@link PsdControlScreen} 和 {@link PisSettingsScreen} 共用，保证两处描述一致。
 */
final class PlatformSummary {

    private static final Pattern DIGITS = Pattern.compile("\\d+");

    record Line(String badgeText, String routeName, String terminus, int color) {
    }

    private PlatformSummary() {
    }

    /** 站台显示名（即 MTR 站台编号，如「1」）；找不到返回 null。 */
    static String name(long platformId) {
        for (final Platform platform : ClientData.PLATFORMS) {
            if (platform.id == platformId) {
                return platform.name;
            }
        }
        return null;
    }

    /** 站台线路列表（MTR PlatformRouteDetails）；终点站取线路末站，本站即末站时显示「终点站」。 */
    static List<Line> lines(long platformId) {
        final List<ClientCache.PlatformRouteDetails> details = new ArrayList<>(
                ClientData.DATA_CACHE.requestPlatformIdToRoutes(platformId));
        details.sort(Comparator.comparing((ClientCache.PlatformRouteDetails route) -> route.routeName,
                String.CASE_INSENSITIVE_ORDER));

        final List<Line> lines = new ArrayList<>();
        for (final ClientCache.PlatformRouteDetails route : details) {
            final List<ClientCache.PlatformRouteDetails.StationDetails> stations = route.stationDetails;
            final String terminus;
            if (stations.isEmpty()) {
                terminus = "";
            } else if (route.currentStationIndex >= stations.size() - 1) {
                terminus = Component.translatable("gui.trdm.psd_control.terminal").getString();
            } else {
                terminus = Component.translatable("gui.trdm.psd_control.towards",
                        stations.get(stations.size() - 1).stationName).getString();
            }
            lines.add(new Line(badgeText(route.routeName), route.routeName, terminus, route.routeColor));
        }
        return lines;
    }

    /** 色块文字：取线路名第一段连续数字（如「1号线|Line 1」→「1」），没有则取中文段前两个字符。 */
    static String badgeText(String routeName) {
        final String chinesePart = routeName == null ? "" : routeName.split("\\|")[0].trim();
        final Matcher matcher = DIGITS.matcher(chinesePart);
        if (matcher.find()) {
            return matcher.group();
        }
        return chinesePart.isEmpty() ? "#" : chinesePart.substring(0, Math.min(2, chinesePart.length()));
    }

    /** 色块文字颜色：亮色用黑字，暗色用白字。 */
    static int textColor(int rgb) {
        final int red = (rgb >> 16) & 0xFF;
        final int green = (rgb >> 8) & 0xFF;
        final int blue = rgb & 0xFF;
        return 0.299 * red + 0.587 * green + 0.114 * blue > 155 ? 0xFF101010 : 0xFFFFFFFF;
    }
}
