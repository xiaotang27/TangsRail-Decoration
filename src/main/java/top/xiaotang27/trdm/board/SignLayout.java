package top.xiaotang27.trdm.board;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本排版纯函数（主规划 §5.2 / §5.3）：量宽、换行、三档对齐、shrink 自适应。
 * 只依赖传入的 {@link Font}，不持有状态，编辑器预览与烘焙共用同一套结果。
 *
 * <p>坐标系：输入输出都是**画布单位**（1 单位 = 1 个 size=1 的字体像素）。
 * 先按单位定位、再由调用方按 size 放大字形，位置才不受 size 影响。
 */
public final class SignLayout {

    /** MC 字体默认行高。 */
    public static final int LINE_HEIGHT = 9;
    /** 字身高（行高减去 1 像素行间距）。 */
    public static final int CHAR_HEIGHT = 8;

    private SignLayout() {
    }

    /** 一行的排版结果：文本 + 左上角（画布单位，已对齐取整）。 */
    public record Line(FormattedCharSequence text, float x, float y, float width) {
    }

    /** 整个文本元素的排版结果。 */
    public record Result(int size, List<Line> lines, boolean overflow) {

        public boolean isEmpty() {
            return lines.isEmpty();
        }
    }

    /**
     * shrink 自适应：从元素声明的字号往下试，找到能装进框的最大档（主规划 §5.3）。
     * {@code fit=none} 时直接返回声明字号，装不下就标 overflow。
     */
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

    /** 指定字号下内容是否装得进框。 */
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

    /** 排版：返回实际字号、每行位置与是否溢出。 */
    public static Result layout(final Font font, final SignElement.Text element) {
        final int size = effectiveSize(font, element);
        final int maxWidth = maxFontWidth(element, size);
        final List<FormattedCharSequence> sequences = maxWidth <= 0
                ? List.of()
                : splitLines(font, element.text, maxWidth);

        final List<Line> lines = new ArrayList<>(sequences.size());
        final float blockHeight = contentHeight(sequences.size(), size, element.lineGap);
        // 垂直起点：整块内容按 valign 放在框内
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
            // 像素字体不要亚像素：位置取整到单位（主规划 §5.2 第 4 条）
            final float lineY = startY + index * (LINE_HEIGHT * SignElement.fontScale(size) + element.lineGap);
            lines.add(new Line(sequence, Math.round(startXOffset), Math.round(lineY), lineWidth));
        }
        if (blockHeight > element.h + 0.001F) {
            overflow = true;
        }
        return new Result(size, lines, overflow);
    }

    /** 整块内容高度（画布单位）。 */
    public static float contentHeight(final int lineCount, final int size, final int lineGap) {
        if (lineCount <= 0) {
            return 0F;
        }
        return lineCount * LINE_HEIGHT * SignElement.fontScale(size) + (lineCount - 1) * (float) lineGap;
    }

    /**
     * 可用字体像素宽：框宽换算到当前字号（主规划 §5.2 第 1 条）。
     * size=2 时框宽只能装一半的字体像素。
     */
    public static int maxFontWidth(final SignElement.Text element, final int size) {
        return (int) Math.floor(element.w / Math.max(0.01F, SignElement.fontScale(size)));
    }

    /**
     * 换行：先按显式 {@code \n} 分段（空行保留），再对每段按宽度断行。
     * CJK 按字断、英文按词断由 {@link Font#split} 负责。
     */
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
