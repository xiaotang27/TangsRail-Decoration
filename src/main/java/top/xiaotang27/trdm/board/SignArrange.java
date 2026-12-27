package top.xiaotang27.trdm.board;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 多选排布：对齐到同一基准线或等距重排；坐标范围由调用方 clamp。 */
public final class SignArrange {

    public enum Align {
        LEFT, HCENTER, RIGHT, TOP, VCENTER, BOTTOM
    }

    public enum Distribute {
        HORIZONTAL, VERTICAL
    }

    private SignArrange() {
    }

    /** 并集包围盒 {minX, minY, maxX, maxY}；空输入全 0。 */
    public static float[] bounds(final List<SignElement> elements) {
        if (elements == null || elements.isEmpty()) {
            return new float[]{0F, 0F, 0F, 0F};
        }
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (final SignElement element : elements) {
            minX = Math.min(minX, element.x);
            minY = Math.min(minY, element.y);
            maxX = Math.max(maxX, element.x + element.w);
            maxY = Math.max(maxY, element.y + element.h);
        }
        return new float[]{minX, minY, maxX, maxY};
    }

    public static void align(final List<SignElement> elements, final Align mode) {
        if (elements == null || elements.size() < 2) {
            return;
        }
        final float[] box = bounds(elements);
        final float centreX = (box[0] + box[2]) / 2F;
        final float centreY = (box[1] + box[3]) / 2F;
        for (final SignElement element : elements) {
            switch (mode) {
                case LEFT -> element.x = box[0];
                case HCENTER -> element.x = centreX - element.w / 2F;
                case RIGHT -> element.x = box[2] - element.w;
                case TOP -> element.y = box[1];
                case VCENTER -> element.y = centreY - element.h / 2F;
                case BOTTOM -> element.y = box[3] - element.h;
            }
        }
    }

    /** 首尾不动，中间边缘间隙相等；间隙为负时改为中心等距，避免压叠。 */
    public static void distribute(final List<SignElement> elements, final Distribute mode) {
        if (elements == null || elements.size() < 3) {
            return;
        }
        final boolean horizontal = mode == Distribute.HORIZONTAL;
        final List<SignElement> sorted = new ArrayList<>(elements);
        sorted.sort(Comparator.comparingDouble(element -> horizontal ? element.x : element.y));

        float spanStart = horizontal ? sorted.get(0).x : sorted.get(0).y;
        float spanEnd = spanStart;
        float totalSize = 0F;
        for (final SignElement element : sorted) {
            final float start = horizontal ? element.x : element.y;
            final float size = horizontal ? element.w : element.h;
            spanStart = Math.min(spanStart, start);
            spanEnd = Math.max(spanEnd, start + size);
            totalSize += size;
        }
        final float gap = (spanEnd - spanStart - totalSize) / (sorted.size() - 1);
        if (gap >= 0F) {
            float cursor = spanStart;
            for (final SignElement element : sorted) {
                if (horizontal) {
                    element.x = cursor;
                    cursor += element.w + gap;
                } else {
                    element.y = cursor;
                    cursor += element.h + gap;
                }
            }
            return;
        }
        final SignElement first = sorted.get(0);
        final SignElement last = sorted.get(sorted.size() - 1);
        final float firstCentre = horizontal ? first.x + first.w / 2F : first.y + first.h / 2F;
        final float lastCentre = horizontal ? last.x + last.w / 2F : last.y + last.h / 2F;
        final float step = (lastCentre - firstCentre) / (sorted.size() - 1);
        for (int index = 0; index < sorted.size(); index++) {
            final SignElement element = sorted.get(index);
            final float centre = firstCentre + step * index;
            if (horizontal) {
                element.x = centre - element.w / 2F;
            } else {
                element.y = centre - element.h / 2F;
            }
        }
    }
}
