package top.xiaotang27.trdm.board;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * 画布内光标的位置换算（v2）：文本偏移量 ↔ 实际排版出来的视觉行/列 ↔ 画布单位坐标。
 *
 * <p>{@link SignLayout} 负责“怎么排”，这里只回答“光标该画在哪、点这里该落在第几个字符”。
 * 换行规则复用 {@link Font#split}，和渲染保持同一套结果；行尾被 split 丢掉的空格
 * 会补回行文本，保证字符偏移量基本连续。
 */
public final class SignTextCaret {

    /** 视觉行号 + 行内列号（UTF-16 下标）。 */
    public record Pos(int line, int column) {
    }

    /** 一行视觉行：显示文本、在原文中的起始下标、来自第几个显式行（\n 分隔）。 */
    private record Info(String text, int start, int rawLine) {
    }

    private SignTextCaret() {
    }

    /** 一行视觉行在原文中的区间 {start, end}（UTF-16，end 不含）。 */
    public record LineRange(int start, int end) {
    }

    /** 每行视觉行对应的原文区间，和 {@link SignLayout.Result#lines()} 一一对应。 */
    public static List<LineRange> lineRanges(final Font font, final SignElement.Text element) {
        final List<LineRange> ranges = new ArrayList<>();
        for (final Info info : infos(font, element)) {
            ranges.add(new LineRange(info.start(), info.start() + info.text().length()));
        }
        return ranges;
    }

    /** 实际排版出的每行文本（与 {@link SignLayout.Result#lines()} 一一对应）。 */
    public static List<String> visualLines(final Font font, final SignElement.Text element) {
        final List<String> lines = new ArrayList<>();
        for (final Info info : infos(font, element)) {
            lines.add(info.text());
        }
        return lines;
    }

    /** 文本下标 → 视觉行/列；越界会收到 [0, length]。 */
    public static Pos atOffset(final Font font, final SignElement.Text element, final int offset) {
        final String text = element.text == null ? "" : element.text;
        final int caret = Math.max(0, Math.min(offset, text.length()));
        int rawLine = 0;
        int rawStart = 0;
        for (int index = 0; index < caret; index++) {
            if (text.charAt(index) == '\n') {
                rawLine++;
                rawStart = index + 1;
            }
        }
        final int local = caret - rawStart;

        final List<Info> infos = infos(font, element);
        int lineIndex = 0;
        int column = 0;
        int acc = 0;
        boolean found = false;
        for (int index = 0; index < infos.size(); index++) {
            final Info info = infos.get(index);
            if (info.rawLine() < rawLine) {
                continue;
            }
            if (info.rawLine() > rawLine) {
                break;
            }
            if (!found) {
                lineIndex = index;
                column = 0;
                found = true;
            }
            final int length = info.text().length();
            if (local <= acc + length) {
                lineIndex = index;
                column = local - acc;
                break;
            }
            acc += length;
            lineIndex = index;
            column = length;
        }
        return new Pos(Math.max(0, lineIndex), Math.max(0, column));
    }

    /**
     * 画布单位坐标 → 文本下标；用于单击/拖动时把光标放到最近的字缝里。
     * 纵向找最近的一行，横向按字形宽度累加。
     */
    public static int offsetAt(final Font font, final SignElement.Text element, final float unitX,
                               final float unitY) {
        final SignLayout.Result result = SignLayout.layout(font, element);
        final List<Info> infos = infos(font, element);
        if (result.lines().isEmpty() || infos.isEmpty()) {
            return 0;
        }
        final float glyph = SignElement.fontScale(result.size());
        final float lineHeight = SignLayout.CHAR_HEIGHT * glyph;
        int best = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int index = 0; index < result.lines().size(); index++) {
            final SignLayout.Line line = result.lines().get(index);
            final float top = line.y();
            final float bottom = top + lineHeight;
            if (unitY >= top && unitY <= bottom) {
                best = index;
                bestDistance = 0F;
                break;
            }
            final float distance = Math.min(Math.abs(unitY - top), Math.abs(unitY - bottom));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = index;
            }
        }
        best = Math.min(best, Math.min(infos.size() - 1, result.lines().size() - 1));
        final SignLayout.Line line = result.lines().get(best);
        final String plain = infos.get(best).text();
        final float localX = unitX - line.x();
        int column = 0;
        for (int index = 0; index < plain.length(); index++) {
            final float width = font.width(Component.literal(plain.substring(0, index + 1))) * glyph;
            if (localX >= width) {
                column = index + 1;
            } else {
                break;
            }
        }
        final String text = element.text == null ? "" : element.text;
        return Math.max(0, Math.min(text.length(), infos.get(best).start() + column));
    }

    private static List<Info> infos(final Font font, final SignElement.Text element) {
        final String text = element.text == null ? "" : element.text;
        final int size = SignLayout.effectiveSize(font, element);
        final int maxWidth = SignLayout.maxFontWidth(element, size);
        final List<Info> infos = new ArrayList<>();
        int rawStart = 0;
        int rawLine = 0;
        for (final String segment : text.split("\n", -1)) {
            if (segment.isEmpty()) {
                infos.add(new Info("", rawStart, rawLine));
            } else {
                final List<FormattedCharSequence> wrapped = maxWidth <= 0
                        ? List.of()
                        : font.split(Component.literal(segment), maxWidth);
                int consumed = 0;
                for (final FormattedCharSequence sequence : wrapped) {
                    final String plain = plain(sequence);
                    infos.add(new Info(plain, rawStart + consumed, rawLine));
                    consumed += plain.length();
                }
                if (wrapped.isEmpty()) {
                    infos.add(new Info("", rawStart, rawLine));
                } else if (consumed < segment.length()) {
                    // split 偶尔会丢掉断行处的空格，把余下字符补到最后一行，保证偏移连续
                    final Info last = infos.get(infos.size() - 1);
                    infos.set(infos.size() - 1, new Info(last.text() + segment.substring(consumed),
                            last.start(), last.rawLine()));
                }
            }
            rawStart += segment.length() + 1;
            rawLine++;
        }
        if (infos.isEmpty()) {
            infos.add(new Info("", 0, 0));
        }
        return infos;
    }

    private static String plain(final FormattedCharSequence sequence) {
        final StringBuilder builder = new StringBuilder();
        sequence.accept((index, style, codePoint) -> {
            builder.appendCodePoint(codePoint);
            return true;
        });
        return builder.toString();
    }
}
