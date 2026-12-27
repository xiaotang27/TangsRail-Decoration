package top.xiaotang27.trdm.render;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PIS 分层渲染的纯计算：版面内容指纹（决定何时重烘）与跑马灯 UV 分段（保证滚动连续）。 */
class PisLayoutTest {

    private static TrdmPisPanel.View view(final String clock, final String ticker, final float offset,
                                          final TrdmPisPanel.Arrival first, final TrdmPisPanel.Arrival second) {
        return new TrdmPisPanel.View(first, second, clock, "2026/12/10 星期四", ticker, offset);
    }

    @Test
    void contentKeyIgnoresSecondsInsideTheSameDisplayedMinute() {
        final TrdmPisPanel.Arrival first = new TrdmPisPanel.Arrival(3 * 60 + 59, "南何庄|NANHEZHUANG", 6);
        final TrdmPisPanel.Arrival second = new TrdmPisPanel.Arrival(9 * 60 + 10, "梅江会展中心|MEIJIANG", 6);

        final String a = TrdmPisPanel.contentKey(view("20:31", "ticker", 0F, first, second));
        final String b = TrdmPisPanel.contentKey(view("20:31", "ticker", 500F, first, second));

        // 3:59 与 3:00 都显示「3 分钟」，不应重烘版面。
        assertEquals(a, b);
    }

    @Test
    void contentKeyChangesWhenDisplayedMinuteChanges() {
        final TrdmPisPanel.Arrival first = new TrdmPisPanel.Arrival(3 * 60, "南何庄", 6);
        final TrdmPisPanel.Arrival next = new TrdmPisPanel.Arrival(2 * 60 + 59, "南何庄", 6);

        assertNotEquals(
                TrdmPisPanel.contentKey(view("20:31", "t", 0F, first, null)),
                TrdmPisPanel.contentKey(view("20:31", "t", 0F, next, null)));
    }

    @Test
    void contentKeyDistinguishesArrivalStates() {
        final TrdmPisPanel.Arrival arrived = new TrdmPisPanel.Arrival(0, "西站", 8);
        final TrdmPisPanel.Arrival soon = new TrdmPisPanel.Arrival(30, "西站", 8);
        final TrdmPisPanel.Arrival minutes = new TrdmPisPanel.Arrival(90, "西站", 8);

        final String arrivedKey = TrdmPisPanel.contentKey(view("20:31", "t", 0F, arrived, null));
        final String soonKey = TrdmPisPanel.contentKey(view("20:31", "t", 0F, soon, null));
        final String minutesKey = TrdmPisPanel.contentKey(view("20:31", "t", 0F, minutes, null));

        assertNotEquals(arrivedKey, soonKey);
        assertNotEquals(soonKey, minutesKey);
        assertNotEquals(arrivedKey, minutesKey);
    }

    @Test
    void contentKeyChangesWithDestinationCarCountClockAndDate() {
        final TrdmPisPanel.Arrival base = new TrdmPisPanel.Arrival(180, "西站", 6);
        final String key = TrdmPisPanel.contentKey(view("20:31", "t", 0F, base, null));

        assertNotEquals(key, TrdmPisPanel.contentKey(
                view("20:31", "t", 0F, new TrdmPisPanel.Arrival(180, "南何庄", 6), null)));
        assertNotEquals(key, TrdmPisPanel.contentKey(
                view("20:31", "t", 0F, new TrdmPisPanel.Arrival(180, "西站", 8), null)));
        assertNotEquals(key, TrdmPisPanel.contentKey(
                view("20:32", "t", 0F, base, null)));
        assertNotEquals(key, TrdmPisPanel.contentKey(
                new TrdmPisPanel.View(base, null, "20:31", "2026/12/11 星期五", "t", 0F)));
    }

    @Test
    void contentKeyIgnoresTickerText() {
        final TrdmPisPanel.Arrival first = new TrdmPisPanel.Arrival(180, "西站", 6);
        assertEquals(
                TrdmPisPanel.contentKey(view("20:31", "A", 0F, first, null)),
                TrdmPisPanel.contentKey(view("20:31", "B", 300F, first, null)));
    }

    @Test
    void tickerSegmentsCoverTheWindowExactlyWithInfiniteScroll() {
        final float loop = 600F;
        for (final float offset : new float[]{0F, 1F, 44.5F, 89F, 123.4F, 600F, 960F}) {
            final List<TrdmPisPanel.TickerSegment> segments = TrdmPisPanel.tickerSegments(offset, loop);
            assertFalse(segments.isEmpty(), "offset=" + offset);

            float covered = 0F;
            for (final TrdmPisPanel.TickerSegment segment : segments) {
                assertTrue(segment.u1() > segment.u0(), "offset=" + offset);
                assertTrue(segment.tu1() > segment.tu0(), "offset=" + offset);
                assertTrue(segment.tu0() >= 0F && segment.tu1() <= 1.0001F, "offset=" + offset);
                covered += (segment.u1() - segment.u0()) * TrdmPisPanel.CANVAS_WIDTH;
            }
            assertEquals(126F - 37F, covered, 0.001F, "offset=" + offset);
        }
    }

    @Test
    void tickerWindowIsAlwaysFullForAContinuousLoop() {
        // offset=0：左侧取上一轮末尾，右端是文字开头。
        final List<TrdmPisPanel.TickerSegment> start = TrdmPisPanel.tickerSegments(0F, 600F);
        assertEquals(1, start.size());
        assertEquals((600F - 89F) / 600F, start.get(0).tu0(), 0.0001F);
        assertEquals(1F, start.get(0).tu1(), 0.0001F);
        assertEquals(37F / TrdmPisPanel.CANVAS_WIDTH, start.get(0).u0(), 0.0001F);
        assertEquals(126F / TrdmPisPanel.CANVAS_WIDTH, start.get(0).u1(), 0.0001F);

        // offset=44.5：上一轮 555.5 起画 44.5 到轮末，再回绕 44.5。
        final List<TrdmPisPanel.TickerSegment> mid = TrdmPisPanel.tickerSegments(44.5F, 600F);
        assertEquals(2, mid.size());
        assertEquals(555.5F / 600F, mid.get(0).tu0(), 0.0001F);
        assertEquals(1F, mid.get(0).tu1(), 0.0001F);
        assertEquals(0F, mid.get(1).tu0(), 0.0001F);
        assertEquals(44.5F / 600F, mid.get(1).tu1(), 0.0001F);

        // offset=100：窗口左端对应贴图 100-89=11。
        final List<TrdmPisPanel.TickerSegment> full = TrdmPisPanel.tickerSegments(100F, 600F);
        assertEquals(1, full.size());
        assertEquals(11F / 600F, full.get(0).tu0(), 0.0001F);
        assertEquals(100F / 600F, full.get(0).tu1(), 0.0001F);
    }

    @Test
    void shortTickerRepeatsToFillTheWindow() {
        // 窗口 89 单位、一轮 30 单位：30+30+29。
        final List<TrdmPisPanel.TickerSegment> segments = TrdmPisPanel.tickerSegments(89F, 30F);
        assertEquals(3, segments.size());
        assertEquals(1F, segments.get(0).tu1(), 0.0001F);
        assertEquals(1F, segments.get(1).tu1(), 0.0001F);
        assertEquals(29F / 30F, segments.get(2).tu1(), 0.0001F);
    }

    @Test
    void emptyTickerHasNoSegments() {
        assertTrue(TrdmPisPanel.tickerSegments(10F, 0F).isEmpty());
        assertTrue(TrdmPisPanel.tickerSegments(10F, -1F).isEmpty());
    }
}
