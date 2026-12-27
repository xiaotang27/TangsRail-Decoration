package top.xiaotang27.trdm.control;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MTR 站台停车偏移：站台 id → 启用状态 + 偏移格数。服务端以存档 {@code <world>/data/trdm_stop_offsets.json} 为权威，客户端只存下发快照；
 * 列车 Mixin 两端读取同一静态表。只存用户设定值，不记录当前停车位置；偏移沿行驶方向，正数更靠前，负数提前停。
 */
public final class PlatformStopOffsets {

    /** 偏移范围 ±5 格。 */
    public static final double MAX_OFFSET_BLOCKS = 5.0;
    /** 偏移以 0.01 格为单位存整数（±500），避免浮点误差。 */
    public static final int MAX_OFFSET_HUNDREDTHS = (int) Math.round(MAX_OFFSET_BLOCKS * 100.0);

    private static final Map<Long, Entry> ENTRIES = new ConcurrentHashMap<>();

    private PlatformStopOffsets() {
    }

    /** 站台设置；offsetHundredths 单位为 0.01 格，仅启用时生效。 */
    public record Entry(boolean enabled, int offsetHundredths) {

        public Entry {
            offsetHundredths = Math.max(-MAX_OFFSET_HUNDREDTHS, Math.min(MAX_OFFSET_HUNDREDTHS, offsetHundredths));
        }

    /** 换算为格数（1 格 = 1 米）。 */
        public double blocks() {
            return offsetHundredths / 100.0;
        }
    }

    public static void put(long platformId, boolean enabled, int offsetHundredths) {
        if (platformId == 0) {
            return;
        }
        ENTRIES.put(platformId, new Entry(enabled, offsetHundredths));
    }

    public static void replaceAll(Map<Long, Entry> entries) {
        ENTRIES.clear();
        if (entries != null) {
            entries.forEach((platformId, entry) -> {
                if (platformId != null && platformId != 0 && entry != null) {
                    ENTRIES.put(platformId, entry);
                }
            });
        }
    }

    /** 离开服务器或换存档时清空，避免旧站台 id 影响新存档。 */
    public static void clear() {
        ENTRIES.clear();
    }

    public static Entry entry(long platformId) {
        return ENTRIES.get(platformId);
    }

    /** 生效偏移（格）；未设置、未启用或 id=0 返回 0。每 tick 无锁读取。 */
    public static double effectiveOffset(long platformId) {
        if (platformId == 0) {
            return 0;
        }
        final Entry entry = ENTRIES.get(platformId);
        return entry != null && entry.enabled() ? entry.blocks() : 0;
    }

    /** 将 MTR 原始停车距离（路径累计）按偏移换算为制动目标。正偏移最多到终点前 0.5 格，再前会被判出轨（isOnRoute=false）；负偏移最多退到起点。 */
    public static double offsetStopDistance(double original, double offset, double pathEnd) {
        if (offset > 0) {
            return Math.max(original, Math.min(original + offset, pathEnd - 0.5));
        }
        return Math.max(0.0, original + offset);
    }
}
