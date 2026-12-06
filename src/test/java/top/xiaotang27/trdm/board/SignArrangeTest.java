package top.xiaotang27.trdm.board;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 多选排布（对齐 / 等距分布）的纯几何校验。 */
class SignArrangeTest {

    private static SignElement.Rect rect(final float x, final float y, final float w, final float h) {
        return new SignElement.Rect("", x, y, w, h);
    }

    @Test
    void boundsIsUnionOfElements() {
        final float[] box = SignArrange.bounds(List.of(rect(10, 5, 20, 10), rect(40, 2, 8, 30)));
        assertEquals(10F, box[0]);
        assertEquals(2F, box[1]);
        assertEquals(48F, box[2]);
        assertEquals(32F, box[3]);
    }

    @Test
    void emptyBoundsIsZero() {
        final float[] box = SignArrange.bounds(List.of());
        assertEquals(0F, box[0]);
        assertEquals(0F, box[3]);
    }

    @Test
    void alignLeftUsesUnionLeft() {
        final List<SignElement> elements = List.of(rect(10, 0, 20, 10), rect(40, 20, 5, 5));
        SignArrange.align(elements, SignArrange.Align.LEFT);
        assertEquals(10F, elements.get(0).x);
        assertEquals(10F, elements.get(1).x);
    }

    @Test
    void alignRightKeepsRightEdgesTogether() {
        final List<SignElement> elements = List.of(rect(10, 0, 20, 10), rect(40, 20, 5, 5));
        SignArrange.align(elements, SignArrange.Align.RIGHT);
        assertEquals(45F, elements.get(0).x + elements.get(0).w);
        assertEquals(45F, elements.get(1).x + elements.get(1).w);
    }

    @Test
    void alignHorizontalCentreUsesUnionCentre() {
        final List<SignElement> elements = List.of(rect(10, 0, 20, 10), rect(40, 20, 10, 5));
        SignArrange.align(elements, SignArrange.Align.HCENTER);
        final float centre = (10F + 50F) / 2F;
        assertEquals(centre, elements.get(0).x + elements.get(0).w / 2F);
        assertEquals(centre, elements.get(1).x + elements.get(1).w / 2F);
    }

    @Test
    void alignTopAndBottom() {
        final List<SignElement> top = List.of(rect(0, 10, 10, 10), rect(20, 30, 10, 4));
        SignArrange.align(top, SignArrange.Align.TOP);
        assertEquals(10F, top.get(0).y);
        assertEquals(10F, top.get(1).y);

        final List<SignElement> bottom = List.of(rect(0, 10, 10, 10), rect(20, 30, 10, 4));
        SignArrange.align(bottom, SignArrange.Align.BOTTOM);
        assertEquals(34F, bottom.get(0).y + bottom.get(0).h);
        assertEquals(34F, bottom.get(1).y + bottom.get(1).h);
    }

    @Test
    void alignNeedsAtLeastTwoElements() {
        final SignElement only = rect(10, 10, 10, 10);
        SignArrange.align(List.of(only), SignArrange.Align.RIGHT);
        assertEquals(10F, only.x);
    }

    @Test
    void distributeHorizontalEqualGaps() {
        final List<SignElement> elements = List.of(rect(0, 0, 10, 10), rect(20, 0, 4, 10), rect(50, 0, 6, 10));
        SignArrange.distribute(elements, SignArrange.Distribute.HORIZONTAL);
        final float gap1 = elements.get(1).x - (elements.get(0).x + elements.get(0).w);
        final float gap2 = elements.get(2).x - (elements.get(1).x + elements.get(1).w);
        assertEquals(gap1, gap2, 0.0001F);
        assertEquals(0F, elements.get(0).x);
        assertEquals(56F, elements.get(2).x + elements.get(2).w);
    }

    @Test
    void distributeVerticalKeepsFirstAndLast() {
        final List<SignElement> elements = List.of(rect(0, 0, 10, 10), rect(0, 20, 10, 5), rect(0, 40, 10, 8));
        SignArrange.distribute(elements, SignArrange.Distribute.VERTICAL);
        assertEquals(0F, elements.get(0).y);
        assertEquals(40F, elements.get(2).y);
        final float gap1 = elements.get(1).y - (elements.get(0).y + elements.get(0).h);
        final float gap2 = elements.get(2).y - (elements.get(1).y + elements.get(1).h);
        assertEquals(gap1, gap2, 0.0001F);
    }

    @Test
    void distributeWithNegativeGapFallsBackToEqualCentres() {
        final List<SignElement> elements = List.of(rect(0, 0, 30, 10), rect(12, 0, 30, 10),
                rect(24, 0, 30, 10));
        SignArrange.distribute(elements, SignArrange.Distribute.HORIZONTAL);
        final float first = elements.get(0).x + elements.get(0).w / 2F;
        final float second = elements.get(1).x + elements.get(1).w / 2F;
        final float third = elements.get(2).x + elements.get(2).w / 2F;
        assertEquals(second - first, third - second, 0.0001F);
        assertTrue(second > first);
    }

    @Test
    void distributeNeedsAtLeastThreeElements() {
        final SignElement a = rect(0, 0, 10, 10);
        final SignElement b = rect(40, 0, 10, 10);
        SignArrange.distribute(List.of(a, b), SignArrange.Distribute.HORIZONTAL);
        assertEquals(0F, a.x);
        assertEquals(40F, b.x);
    }
}
