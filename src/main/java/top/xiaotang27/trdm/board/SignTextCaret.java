package top.xiaotang27.trdm.board;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** 文本偏移、视觉行列与画布坐标之间的光标换算；换行沿用渲染的 Font.split。 */
public final class SignTextCaret {

    /** 视觉行号与行内列号（UTF-16 下标）。 */
    public record Pos(int line, int column) {
    }

    private record Info(String text, int start, int rawLine) {
    }

    private SignTextCaret() {
    }

    /** 原文 UTF-16 半开区间 [start, end)。 */
    public record LineRange(int start, int end) {
    }

    /** 与排版结果逐行对应的原文区间。 */
    public static List<LineRange> lineRanges(final Font font, final SignElement.Text element) {
        final List<LineRange> ranges = new ArrayList<>();
        for (final Info info : infos(font, element)) {
            ranges.add(new LineRange(info.start(), info.start() + info.text().length()));
        }
        return ranges;
    }

    /** 与排版结果逐行对应的实际文本。 */
    public static List<String> visualLines(final Font font, final SignElement.Text element) {
        final List<String> lines = new ArrayList<>();
        for (final Info info : infos(font, element)) {
            lines.add(info.text());
        }
        return lines;
    }

    /** 文本下标转视觉行列；越界收束到 [0, 长度]。 */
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

    /** 画布坐标转最近文本插入位置。 */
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
            // Font.split 可能丢掉断行处的空格，补回末行以保持偏移连续。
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
