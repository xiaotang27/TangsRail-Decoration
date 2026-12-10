package top.xiaotang27.trdm.control;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每个 MTR 站台的「停车位置偏移」设置。
 * <p>
 * 表很小：站台 id → 是否启用 + 偏移格数。服务端从存档的
 * {@code <world>/data/trdm_stop_offsets.json} 读并保留权威副本，客户端只保存服务端
 * 下发的快照；列车物理（{@code mtr.data.Train} 的 Mixin）在各自那边读同一张静态表，
 * 所以不需要区分当前跑在服务端还是客户端。
 * <p>
 * 这里只保存「用户填的值」，不保存「列车当前停在哪」——偏移的方向以列车行驶方向为准：
 * 正数让车停在原停车位置更前面，负数让车提前停下。
 */
public final class PlatformStopOffsets {

    /** 偏移范围：向后 5 格到向前 5 格。 */
    public static final double MAX_OFFSET_BLOCKS = 5.0;
    /** 偏移以 0.01 格为单位存整数（±500），避免 JSON / 网络里出现浮点误差。 */
    public static final int MAX_OFFSET_HUNDREDTHS = (int) Math.round(MAX_OFFSET_BLOCKS * 100.0);

    private static final Map<Long, Entry> ENTRIES = new ConcurrentHashMap<>();

    private PlatformStopOffsets() {
    }

    /**
     * 一个站台的设置；{@code offsetHundredths} 单位是 0.01 格（1 格 = 1 米），
     * 只在 {@code enabled} 时生效。用整数存是为了让「2.35 格」在存档和网络里都不丢精度。
     */
    public record Entry(boolean enabled, int offsetHundredths) {

        public Entry {
            offsetHundredths = Math.max(-MAX_OFFSET_HUNDREDTHS, Math.min(MAX_OFFSET_HUNDREDTHS, offsetHundredths));
        }

        /** 实际生效的格数（1 格 = 1 米）。 */
        public double blocks() {
            return offsetHundredths / 100.0;
        }
    }

    /** 写入 / 覆盖一个站台的设置（服务端保存、客户端收到同步时都会调用）。 */
    public static void put(long platformId, boolean enabled, int offsetHundredths) {
        if (platformId == 0) {
            return;
        }
        ENTRIES.put(platformId, new Entry(enabled, offsetHundredths));
    }

    /** 用服务端下发的整份快照替换本地表。 */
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

    /** 离开服务器 / 换存档时清空，避免旧存档的站台 id 影响到新存档。 */
    public static void clear() {
        ENTRIES.clear();
    }

    public static Entry entry(long platformId) {
        return ENTRIES.get(platformId);
    }

    /**
     * 这个站台实际生效的偏移（格）。未设置、未启用或站台 id 为 0 都返回 0。
     * <p>
     * 列车每个 tick 都会调用，走的是无锁读。
     */
    public static double effectiveOffset(long platformId) {
        if (platformId == 0) {
            return 0;
        }
        final Entry entry = ENTRIES.get(platformId);
        return entry != null && entry.enabled() ? entry.blocks() : 0;
    }

    /**
     * 把 MTR 原来的停车距离（{@code original}，路径上的累计距离）按偏移换算成新的制动目标。
     * <p>
     * 正偏移最多挪到路径终点前 0.5 格：再往前车头会越过路径末端，MTR 会直接判定
     * 列车出线（{@code isOnRoute = false}），反而到不了站；负偏移最多退到路径起点。
     * 纯函数，方便单元测试。
     */
    public static double offsetStopDistance(double original, double offset, double pathEnd) {
        if (offset > 0) {
            return Math.max(original, Math.min(original + offset, pathEnd - 0.5));
        }
        // 负偏移不越过路径起点：站台离起点很近时宁可停在起点，也不要算出负的 railProgress。
        return Math.max(0.0, original + offset);
    }
}
