package top.xiaotang27.trdm.board;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** 文本排版纯函数：量宽、换行、对齐与 shrink，预览和烘焙共用；坐标为画布单位（size=1 字形像素），位置不随 size 变化。 */
public final class SignLayout {

    public static final int LINE_HEIGHT = 9;
    public static final int CHAR_HEIGHT = 8;

    private SignLayout() {
    }

    /** 一行结果：文本及左上角坐标（画布单位，已取整）。 */
    public record Line(FormattedCharSequence text, float x, float y, float width) {
    }

    public record Result(int size, List<Line> lines, boolean overflow) {

        public boolean isEmpty() {
            return lines.isEmpty();
        }
    }

    /** shrink 从声明字号向下找可装入的最大档；fit=none 直接用声明字号，装不下标 overflow。 */
    public static int effectiveSize(final Font font, final SignElement.Text element) {
        final int declared = Math.max(SignElement.MIN_SIZE,
                Math.min(SignElement.MAX_SIZE, element.size));
        if (element.fit != SignElement.Fit.SHRINK) {
            return declared;
        }
        for (int size = declared; size >= SignElement.MIN_SIZE; size--) {
            if (fits(font, element, size)) {
                return size;
            }
        }
        return SignElement.MIN_SIZE;
    }

    private static boolean fits(final Font font, final SignElement.Text element, final int size) {
        final int maxWidth = maxFontWidth(element, size);
        if (maxWidth <= 0) {
            return false;
        }
        final List<FormattedCharSequence> lines = splitLines(font, element.text, maxWidth);
        if (lines.size() > SignElement.MAX_TEXT_LINES) {
            return false;
        }
        final float height = contentHeight(lines.size(), size, element.lineGap);
        if (height > element.h + 0.001F) {
            return false;
        }
        for (final FormattedCharSequence line : lines) {
            if (font.width(line) * SignElement.fontScale(size) > element.w + 0.001F) {
                return false;
            }
        }
        return true;
    }

    public static Result layout(final Font font, final SignElement.Text element) {
        final int size = effectiveSize(font, element);
        final int maxWidth = maxFontWidth(element, size);
        final List<FormattedCharSequence> sequences = maxWidth <= 0
                ? List.of()
                : splitLines(font, element.text, maxWidth);

        final List<Line> lines = new ArrayList<>(sequences.size());
        final float blockHeight = contentHeight(sequences.size(), size, element.lineGap);
        final float startY = switch (element.valign) {
            case TOP -> element.y;
            case BOTTOM -> element.y + element.h - blockHeight;
            case MIDDLE -> element.y + (element.h - blockHeight) / 2F;
        };

        boolean overflow = false;
        for (int index = 0; index < sequences.size(); index++) {
            final FormattedCharSequence sequence = sequences.get(index);
            final float lineWidth = font.width(sequence) * SignElement.fontScale(size);
            if (lineWidth > element.w + 0.001F) {
                overflow = true;
            }
            final float startXOffset = switch (element.align) {
                case LEFT -> element.x;
                case RIGHT -> element.x + element.w - lineWidth;
                case CENTER -> element.x + (element.w - lineWidth) / 2F;
            };
            // 像素字体避免亚像素：坐标取整到画布单位。
            final float lineY = startY + index * (LINE_HEIGHT * SignElement.fontScale(size) + element.lineGap);
            lines.add(new Line(sequence, Math.round(startXOffset), Math.round(lineY), lineWidth));
        }
        if (blockHeight > element.h + 0.001F) {
            overflow = true;
        }
        return new Result(size, lines, overflow);
    }

    public static float contentHeight(final int lineCount, final int size, final int lineGap) {
        if (lineCount <= 0) {
            return 0F;
        }
        return lineCount * LINE_HEIGHT * SignElement.fontScale(size) + (lineCount - 1) * (float) lineGap;
    }

    /** 框宽折算为当前字号的像素宽；size=2 时只容下一半像素。 */
    public static int maxFontWidth(final SignElement.Text element, final int size) {
        return (int) Math.floor(element.w / Math.max(0.01F, SignElement.fontScale(size)));
    }

    /** 先按显式换行分段（保留空行），再按宽度折行；CJK 按字、英文按词交给 Font.split。 */
    public static List<FormattedCharSequence> splitLines(final Font font, final String text, final int maxWidth) {
        final List<FormattedCharSequence> lines = new ArrayList<>();
        if (text == null || text.isEmpty() || maxWidth <= 0) {
            if (maxWidth > 0) {
                lines.add(FormattedCharSequence.EMPTY);
            }
            return lines;
        }
        for (final String segment : text.split("\n", -1)) {
            if (segment.isEmpty()) {
                lines.add(FormattedCharSequence.EMPTY);
                continue;
            }
            final List<FormattedCharSequence> wrapped = font.split(Component.literal(segment), maxWidth);
            if (wrapped.isEmpty()) {
                lines.add(FormattedCharSequence.EMPTY);
            } else {
                lines.addAll(wrapped);
            }
        }
        return lines;
    }
}
