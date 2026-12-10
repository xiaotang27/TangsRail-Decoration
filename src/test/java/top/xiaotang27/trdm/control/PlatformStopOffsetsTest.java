package top.xiaotang27.trdm.control;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 站台停车位置偏移的纯数据部分：范围、启用开关、制动目标换算。 */
class PlatformStopOffsetsTest {

    @AfterEach
    void clear() {
        PlatformStopOffsets.clear();
    }

    @Test
    void entryClampsOffsetToPlusMinusFiveBlocks() {
        assertEquals(PlatformStopOffsets.MAX_OFFSET_HUNDREDTHS,
                new PlatformStopOffsets.Entry(true, 9999).offsetHundredths());
        assertEquals(-PlatformStopOffsets.MAX_OFFSET_HUNDREDTHS,
                new PlatformStopOffsets.Entry(true, -9999).offsetHundredths());
        assertEquals(235, new PlatformStopOffsets.Entry(true, 235).offsetHundredths());
    }

    @Test
    void offsetOnlyAppliesWhenEnabled() {
        PlatformStopOffsets.put(42L, true, 250);
        assertEquals(2.5, PlatformStopOffsets.effectiveOffset(42L));

        PlatformStopOffsets.put(42L, false, 250);
        assertEquals(0.0, PlatformStopOffsets.effectiveOffset(42L));
        assertEquals(250, PlatformStopOffsets.entry(42L).offsetHundredths());
    }

    @Test
    void hundredthsKeepTwoDecimalPrecision() {
        PlatformStopOffsets.put(42L, true, 235);
        assertEquals(2.35, PlatformStopOffsets.effectiveOffset(42L));
        assertEquals(2.35, PlatformStopOffsets.entry(42L).blocks());
    }

    @Test
    void unknownPlatformHasNoOffset() {
        assertEquals(0.0, PlatformStopOffsets.effectiveOffset(12345L));
        assertNull(PlatformStopOffsets.entry(12345L));
    }

    @Test
    void replaceAllDropsOldEntries() {
        PlatformStopOffsets.put(1L, true, 200);
        PlatformStopOffsets.replaceAll(Map.of(2L, new PlatformStopOffsets.Entry(true, -400)));
        assertNull(PlatformStopOffsets.entry(1L));
        assertEquals(-4.0, PlatformStopOffsets.effectiveOffset(2L));
    }

    @Test
    void positiveOffsetStopsFurtherAhead() {
        assertEquals(105.0, PlatformStopOffsets.offsetStopDistance(100.0, 5, 200.0));
    }

    @Test
    void negativeOffsetStopsEarlier() {
        assertEquals(95.0, PlatformStopOffsets.offsetStopDistance(100.0, -5, 200.0));
    }

    @Test
    void negativeOffsetNeverGoesBeforePathStart() {
        assertEquals(0.0, PlatformStopOffsets.offsetStopDistance(3.0, -16, 100.0));
        assertEquals(2.0, PlatformStopOffsets.offsetStopDistance(5.0, -3, 100.0));
    }

    @Test
    void zeroOffsetKeepsOriginalStop() {
        assertEquals(100.0, PlatformStopOffsets.offsetStopDistance(100.0, 0, 200.0));
    }

    @Test
    void forwardOffsetNeverGoesPastPathEnd() {
        // 路径 100 是站台停车点，101 是线路终点：正偏移最多到 100.5，不能把车顶出路径。
        assertEquals(100.5, PlatformStopOffsets.offsetStopDistance(100.0, 10, 101.0));
        // 站台本身就在终点前 0.5 格以内时，宁可保持原停车点也不往前挪。
        assertEquals(100.0, PlatformStopOffsets.offsetStopDistance(100.0, 10, 100.2));
    }

    @Test
    void entryEncodesEnableFlag() {
        PlatformStopOffsets.put(7L, true, -200);
        assertTrue(PlatformStopOffsets.entry(7L).enabled());
        PlatformStopOffsets.put(7L, false, -200);
        assertFalse(PlatformStopOffsets.entry(7L).enabled());
    }
}
