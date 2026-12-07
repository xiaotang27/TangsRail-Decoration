package top.xiaotang27.trdm.board;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 画布绘制：把 {@link SignDocument} 的 90×64 单位按整数缩放画到 {@link GuiGraphics}。
 * **编辑器预览与 FBO 烘焙共用本类**，保证「所见即所烘」（主规划 §0）。
 *
 * <p>缩放 {@code scale} 是每单位占多少像素：编辑器取 5（界面显示）或 4/6/8，烘焙恒为 6。
 * 缩放只影响显示，文档坐标不变。
 *
 * <p>z 序：{@code fill} 是即时画、文字是攒批，所以每画完一段文字必须 {@code flush()}，
 * 顺序才和 {@code elements} 数组一致（主规划 §6.3）。
 */
public final class SignCanvas {

    /** 棋盘格两种颜色（透明底提示）。 */
    private static final int CHECKER_A = 0xFFB8B8B8;
    private static final int CHECKER_B = 0xFF8C8C8C;
    /** 棋盘格每格边长（单位）。 */
    private static final int CHECKER_UNITS = 4;
    private static final int GRID_COLOR = 0x33000000;
    private static final int GRID_MAJOR_COLOR = 0x55000000;
    /** 网格每多少单位画一条粗线。 */
    private static final int GRID_MAJOR_STEP = 10;

    private static final int SELECTION_COLOR = 0xFF0A7A1E;
    private static final int HANDLE_FILL = 0xFFFFFFFF;
    private static final int HANDLE_BORDER = 0xFF000000;
    private static final int OVERFLOW_COLOR = 0xFFFF3B30;
    /** 缺图占位：品红/黑格。 */
    private static final int MISSING_A = 0xFFF800F8;
    private static final int MISSING_B = 0xFF101010;

    /** 选择手柄尺寸（屏幕像素，不随画布缩放变，保证好点）。 */
    private static final int HANDLE_SIZE = 5;

    /** 手柄方位，顺序与 {@link #handleRect} 一致。 */
    public enum Handle {
        NW, N, NE, E, SE, S, SW, W
    }

    /** 本机缺少的贴图缓存；资源重载时清空（主规划 §6.4：不要每帧查）。 */
    private static final Set<ResourceLocation> MISSING = new HashSet<>();
    /** 已确认存在的贴图缓存；与 MISSING 配对，避免每帧查资源管理器。 */
    private static final Set<ResourceLocation> CHECKED = new HashSet<>();

    private SignCanvas() {
    }

    public static void invalidateMissingCache() {
        MISSING.clear();
        CHECKED.clear();
    }

    // ===== 主绘制 =====

    /**
     * 画整份文档。左上角由 {@code gg} 当前 pose 决定（调用方先 translate 到画布原点）。
     *
     * @param drawDecorations 是否画网格与棋盘格（编辑器 true，烘焙 false）
     */
    public static void draw(final GuiGraphics gg, final SignDocument doc, final int scale,
                            final boolean drawDecorations) {
        draw(gg, doc, scale, drawDecorations, true, null);
    }

    /**
     * @param drawText 关掉时只跳过文本元素：编辑器确认框打开期间用，
     *                 避免画布文字和弹层抢绘制顺序（弹层关掉马上恢复）
     */
    public static void draw(final GuiGraphics gg, final SignDocument doc, final int scale,
                            final boolean drawDecorations, final boolean drawText) {
        draw(gg, doc, scale, drawDecorations, drawText, null);
    }

    /**
     * @param textVisible 文本元素是否可见；null = 全画。编辑器用它跳过和下拉菜单/取色器
     *                    重叠的文字，避免文字批次压到弹层上
     */
    public static void draw(final GuiGraphics gg, final SignDocument doc, final int scale,
                            final boolean drawDecorations, final boolean drawText,
                            final Predicate<SignElement> textVisible) {
        final Font font = Minecraft.getInstance().font;
        final int width = SignDocument.CANVAS_W * scale;
        final int height = SignDocument.CANVAS_H * scale;

        if (doc.bg == null) {
            if (drawDecorations) {
                checkerboard(gg, width, height, scale);
            }
        } else {
            gg.fill(0, 0, width, height, doc.bg);
        }

        if (drawDecorations) {
            grid(gg, width, height, scale);
        }

        for (final SignElement element : doc.elements) {
            drawElement(gg, font, element, scale, drawText, textVisible);
        }
        gg.flush();
    }

    // ===== 矩形与线 =====

    /** 矩形 / 圆角矩形 / 描边 / 退化线，全部用 fill 拼（主规划 §6.1，像素风格不做抗锯齿）。 */
    public static void drawRect(final GuiGraphics gg, final SignElement.Rect rect, final int scale) {
        final int x = Math.round(rect.x * scale);
        final int y = Math.round(rect.y * scale);
        final int w = Math.round(rect.w * scale);
        final int h = Math.round(rect.h * scale);
        if (w <= 0 || h <= 0) {
            return;
        }
        final int radius = Math.max(0, rect.radius) * scale;
        final int maxRadius = Math.min(w, h) / 2;
        final int r = Math.min(radius, maxRadius);
        if (r <= 0) {
            gg.fill(x, y, x + w, y + h, rect.fill);
        } else {
            // 中间十字 + 左右两块，四个角单独扫描
            gg.fill(x + r, y, x + w - r, y + h, rect.fill);
            gg.fill(x, y + r, x + r, y + h - r, rect.fill);
            gg.fill(x + w - r, y + r, x + w, y + h - r, rect.fill);
            for (int row = 0; row < r; row++) {
                // 像素圆角：每行按圆的方程算内缩量
                final int inset = r - (int) Math.floor(Math.sqrt((double) r * r - (double) (r - row) * (r - row)));
                final int top = y + row;
                final int bottom = y + h - 1 - row;
                gg.fill(x + inset, top, x + r, top + 1, rect.fill);
                gg.fill(x + w - r, top, x + w - inset, top + 1, rect.fill);
                gg.fill(x + inset, bottom, x + r, bottom + 1, rect.fill);
                gg.fill(x + w - r, bottom, x + w - inset, bottom + 1, rect.fill);
            }
        }
        if (rect.strokeWidth > 0) {
            final int s = rect.strokeWidth * scale;
            // 外框减内框 = 4 条 fill（主规划 §6.1）；圆角描边的内角 v1 接受直角观感
            gg.fill(x, y, x + w, y + s, rect.stroke);
            gg.fill(x, y + h - s, x + w, y + h, rect.stroke);
            gg.fill(x, y + s, x + s, y + h - s, rect.stroke);
            gg.fill(x + w - s, y + s, x + w, y + h - s, rect.stroke);
        }
        gg.flush();
    }

    /**
     * 画布内文本选区高亮：按实际排版行铺半透明蓝条，画在文字之后，文字仍然看得清。
     *
     * @param start 选区起点（UTF-16，含）
     * @param end   选区终点（UTF-16，不含）
     */
    public static void drawTextSelection(final GuiGraphics gg, final Font font, final SignElement.Text text,
                                         final int start, final int end, final int scale) {
        if (start >= end) {
            return;
        }
        final SignLayout.Result result = SignLayout.layout(font, text);
        final List<SignTextCaret.LineRange> ranges = SignTextCaret.lineRanges(font, text);
        final List<String> lines = SignTextCaret.visualLines(font, text);
        if (result.lines().isEmpty() || ranges.isEmpty()) {
            return;
        }
        final float glyph = SignElement.fontScale(result.size());
        for (int index = 0; index < result.lines().size() && index < ranges.size(); index++) {
            final SignTextCaret.LineRange range = ranges.get(index);
            final int from = Math.max(start, range.start());
            final int to = Math.min(end, range.end());
            if (from >= to) {
                continue;
            }
            final String plain = index < lines.size() ? lines.get(index) : "";
            final int columnStart = Math.max(0, Math.min(plain.length(), from - range.start()));
            final int columnEnd = Math.max(0, Math.min(plain.length(), to - range.start()));
            if (columnStart >= columnEnd) {
                continue;
            }
            final SignLayout.Line line = result.lines().get(index);
            final float x0 = line.x() + font.width(Component.literal(plain.substring(0, columnStart))) * glyph;
            final float x1 = line.x() + font.width(Component.literal(plain.substring(0, columnEnd))) * glyph;
            final int py = Math.round(line.y() * scale);
            final int ph = Math.max(2, Math.round(SignLayout.CHAR_HEIGHT * glyph * scale));
            gg.fill(Math.round(x0 * scale), py, Math.round(x1 * scale), py + ph, 0x5590C8FF);
        }
        gg.flush();
    }

    /** 画单个元素；有旋转时绕元素中心转 Pose，所有类型统一处理。 */
    private static void drawElement(final GuiGraphics gg, final Font font, final SignElement element,
                                    final int scale, final boolean drawText,
                                    final Predicate<SignElement> textVisible) {
        final boolean rotated = element.rotation != 0F;
        final PoseStack pose = gg.pose();
        if (rotated) {
            final float cx = (element.x + element.w / 2F) * scale;
            final float cy = (element.y + element.h / 2F) * scale;
            pose.pushPose();
            pose.translate(cx, cy, 0F);
            pose.mulPose(Axis.ZP.rotationDegrees(element.rotation));
            pose.translate(-cx, -cy, 0F);
        }
        switch (element) {
            case SignElement.Rect rect -> drawRect(gg, rect, scale);
            case SignElement.Text text -> {
                if (drawText && (textVisible == null || textVisible.test(text))) {
                    drawText(gg, font, text, scale);
                }
            }
            case SignElement.Image image -> drawImage(gg, image, scale);
            case SignElement.Shape shape -> drawShape(gg, shape, scale);
            case SignElement.Badge badge -> drawBadge(gg, badge, scale);
        }
        if (rotated) {
            pose.popPose();
        }
    }

    // ===== 形状（圆 / 圆环 / 三角形，v2）=====

    /** 圆 / 圆环 / 三角形，全部用 fill 按扫描线拼，像素风格不做抗锯齿。 */
    public static void drawShape(final GuiGraphics gg, final SignElement.Shape shape, final int scale) {
        final int x = Math.round(shape.x * scale);
        final int y = Math.round(shape.y * scale);
        final int w = Math.round(shape.w * scale);
        final int h = Math.round(shape.h * scale);
        if (w <= 0 || h <= 0) {
            return;
        }
        final float cx = x + w / 2F;
        final float cy = y + h / 2F;
        final float rx = w / 2F;
        final float ry = h / 2F;
        final int stroke = shape.strokeWidth * scale;
        switch (shape.kind) {
            case CIRCLE -> {
                ellipseBand(gg, cx, cy, rx, ry, 0F, shape.fill);
                if (stroke > 0) {
                    ellipseBand(gg, cx, cy, rx, ry, stroke, shape.stroke);
                }
            }
            case RING -> {
                final int ring = Math.max(1, shape.ringWidth * scale);
                ellipseBand(gg, cx, cy, rx, ry, ring, shape.fill);
                if (stroke > 0) {
                    ellipseBand(gg, cx, cy, rx, ry, stroke, shape.stroke);
                    final float inner = Math.max(0F, Math.min(rx, ry) - ring);
                    if (inner > 0F) {
                        final float ix = Math.max(0F, rx - ring + stroke);
                        final float iy = Math.max(0F, ry - ring + stroke);
                        ellipseBand(gg, cx, cy, ix, iy, stroke, shape.stroke);
                    }
                }
            }
            case TRIANGLE -> {
                triangleFill(gg, x, y, w, h, shape.direction, shape.fill);
                if (stroke > 0) {
                    triangleOutline(gg, x, y, w, h, shape.direction, stroke, shape.stroke);
                }
            }
            case ARROW -> arrowFill(gg, x, y, w, h, shape.direction, shape.fill);
        }
        gg.flush();
    }

    /**
     * 椭圆环带：外半径 (rx,ry)，向内厚 thickness；thickness ≤ 0 表示实心椭圆。
     * 每行画左右两段，圆环/描边都靠它拼。
     */
    private static void ellipseBand(final GuiGraphics gg, final float cx, final float cy, final float rx,
                                    final float ry, final float thickness, final int color) {
        if (rx <= 0F || ry <= 0F) {
            return;
        }
        final float innerRx = Math.max(0F, rx - thickness);
        final float innerRy = Math.max(0F, ry - thickness);
        final int top = Math.round(cy - ry);
        final int bottom = Math.round(cy + ry);
        for (int py = top; py < bottom; py++) {
            final float dy = py + 0.5F - cy;
            final float outerT = 1F - (dy * dy) / (ry * ry);
            if (outerT <= 0F) {
                continue;
            }
            final float halfOuter = rx * (float) Math.sqrt(outerT);
            final int left = Math.round(cx - halfOuter);
            final int right = Math.round(cx + halfOuter);
            if (right <= left) {
                continue;
            }
            if (thickness <= 0F || innerRx <= 0F || innerRy <= 0F) {
                gg.fill(left, py, right, py + 1, color);
                continue;
            }
            final float innerT = 1F - (dy * dy) / (innerRy * innerRy);
            if (innerT <= 0F) {
                gg.fill(left, py, right, py + 1, color);
                continue;
            }
            final float halfInner = innerRx * (float) Math.sqrt(innerT);
            final int innerLeft = Math.round(cx - halfInner);
            final int innerRight = Math.round(cx + halfInner);
            if (innerLeft > left) {
                gg.fill(left, py, innerLeft, py + 1, color);
            }
            if (right > innerRight) {
                gg.fill(innerRight, py, right, py + 1, color);
            }
        }
    }

    /** 三角形填充：按行（上下朝向）或按列（左右朝向）扫。 */
    private static void triangleFill(final GuiGraphics gg, final int x, final int y, final int w, final int h,
                                     final int direction, final int color) {
        if (direction <= 1) {
            for (int row = 0; row < h; row++) {
                final float ratio = h <= 1 ? 1F : (direction == 0 ? (float) row / (h - 1)
                        : (float) (h - 1 - row) / (h - 1));
                final float half = w / 2F * ratio;
                final int left = Math.round(x + w / 2F - half);
                final int right = Math.round(x + w / 2F + half);
                if (right > left) {
                    gg.fill(left, y + row, right, y + row + 1, color);
                }
            }
        } else {
            for (int col = 0; col < w; col++) {
                final float ratio = w <= 1 ? 1F : (direction == 2 ? (float) col / (w - 1)
                        : (float) (w - 1 - col) / (w - 1));
                final float half = h / 2F * ratio;
                final int top = Math.round(y + h / 2F - half);
                final int bottom = Math.round(y + h / 2F + half);
                if (bottom > top) {
                    gg.fill(x + col, top, x + col + 1, bottom, color);
                }
            }
        }
    }

    /** 箭头：矩形箭杆 + 三角箭头；direction 0 上 / 1 下 / 2 左 / 3 右。 */
    private static void arrowFill(final GuiGraphics gg, final int x, final int y, final int w, final int h,
                                  final int direction, final int color) {
        if (direction <= 1) {
            final int head = Math.max(2, Math.min(h / 2, Math.max(1, Math.round(w * 0.9F))));
            final int shaft = Math.max(2, Math.round(w * 0.42F));
            final int shaftX = x + (w - shaft) / 2;
            if (direction == 0) {
                triangleFill(gg, x, y, w, head, 0, color);
                gg.fill(shaftX, y + Math.max(0, head - 1), shaftX + shaft, y + h, color);
            } else {
                triangleFill(gg, x, y + h - head, w, head, 1, color);
                gg.fill(shaftX, y, shaftX + shaft, y + h - Math.max(0, head - 1), color);
            }
        } else {
            final int head = Math.max(2, Math.min(w / 2, Math.max(1, Math.round(h * 0.9F))));
            final int shaft = Math.max(2, Math.round(h * 0.42F));
            final int shaftY = y + (h - shaft) / 2;
            if (direction == 2) {
                triangleFill(gg, x, y, head, h, 2, color);
                gg.fill(x + Math.max(0, head - 1), shaftY, x + w, shaftY + shaft, color);
            } else {
                triangleFill(gg, x + w - head, y, head, h, 3, color);
                gg.fill(x, shaftY, x + w - Math.max(0, head - 1), shaftY + shaft, color);
            }
        }
    }

    private static void triangleOutline(final GuiGraphics gg, final int x, final int y, final int w, final int h,
                                        final int direction, final int thickness, final int color) {
        final int cx = Math.round(x + w / 2F);
        final int cy = Math.round(y + h / 2F);
        final int[][] points = switch (direction) {
            case 0 -> new int[][]{{cx, y}, {x, y + h}, {x + w, y + h}};
            case 1 -> new int[][]{{cx, y + h}, {x, y}, {x + w, y}};
            case 2 -> new int[][]{{x, cy}, {x + w, y}, {x + w, y + h}};
            default -> new int[][]{{x + w, cy}, {x, y}, {x, y + h}};
        };
        for (int index = 0; index < 3; index++) {
            final int[] from = points[index];
            final int[] to = points[(index + 1) % 3];
            drawLine(gg, from[0], from[1], to[0], to[1], Math.max(1, thickness), color);
        }
    }

    /** 像素直线：按较长轴采样，每步画一个小方块，粗线也不虚。 */
    private static void drawLine(final GuiGraphics gg, final int x0, final int y0, final int x1, final int y1,
                                 final int thickness, final int color) {
        final int steps = Math.max(1, Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        final int half = thickness / 2;
        for (int step = 0; step <= steps; step++) {
            final float t = (float) step / steps;
            final int px = Math.round(x0 + (x1 - x0) * t);
            final int py = Math.round(y0 + (y1 - y0) * t);
            gg.fill(px - half, py - half, px - half + thickness, py - half + thickness, color);
        }
    }

    // ===== 文本 =====

    /**
     * 画文本：先按单位定位、再按 size 放大字形（主规划 §5.2 第 6 条）。
     * overflow 由编辑器另外画红框，这里不裁切。
     */
    public static void drawText(final GuiGraphics gg, final Font font, final SignElement.Text text,
                                final int scale) {
        final SignLayout.Result result = SignLayout.layout(font, text);
        final PoseStack pose = gg.pose();
        for (final SignLayout.Line line : result.lines()) {
            if (line.text() == FormattedCharSequence.EMPTY && line.width() <= 0F) {
                continue;
            }
            pose.pushPose();
            pose.translate(line.x() * scale, line.y() * scale, 0F);
            final float glyph = SignElement.fontScale(result.size()) * (float) scale;
            pose.scale(glyph, glyph, 1F);
            gg.drawString(font, line.text(), 0, 0, text.color, text.shadow);
            pose.popPose();
            // 文字攒批，必须 flush 才不压住后面的 fill
            gg.flush();
        }
    }

    /**
     * 画布内文本光标（v2）：位置按实际排版结果算，白边黑芯，浅色/深色背景都能看清。
     *
     * @param caret 文本下标（UTF-16），调用方保证在 [0, text.length()]
     */
    public static void drawCaret(final GuiGraphics gg, final Font font, final SignElement.Text text,
                                 final int caret, final int scale) {
        final SignLayout.Result result = SignLayout.layout(font, text);
        if (result.lines().isEmpty()) {
            return;
        }
        final SignTextCaret.Pos pos = SignTextCaret.atOffset(font, text, caret);
        final int lineIndex = Math.max(0, Math.min(result.lines().size() - 1, pos.line()));
        final SignLayout.Line line = result.lines().get(lineIndex);
        final List<String> visual = SignTextCaret.visualLines(font, text);
        final String plain = lineIndex < visual.size() ? visual.get(lineIndex) : "";
        final int column = Math.max(0, Math.min(plain.length(), pos.column()));
        final float glyph = SignElement.fontScale(result.size());
        final float x = line.x() + font.width(Component.literal(plain.substring(0, column))) * glyph;
        final int px = Math.round(x * scale);
        final int py = Math.round(line.y() * scale);
        final int height = Math.max(2, Math.round(SignLayout.CHAR_HEIGHT * glyph * scale));
        final int width = Math.max(1, Math.round(scale / 6F));
        // 白边黑芯：黑字白底、白字深底都看得见
        gg.fill(px - 1, py - 1, px + width + 1, py + height + 1, 0xFFFFFFFF);
        gg.fill(px, py, px + width, py + height, 0xFF000000);
        gg.flush();
    }

    /** TRDM 线路徽章样式：线路色圆角方块 + 大数字 / 号线 / Line N，使用 MC 字体。 */
    private static void drawRouteBadge(final GuiGraphics gg, final SignElement.Badge badge, final int scale) {
        final float sideUnits = Math.min(badge.w, badge.h);
        final float x = (badge.x + (badge.w - sideUnits) / 2F) * scale;
        final float y = (badge.y + (badge.h - sideUnits) / 2F) * scale;
        final int size = Math.max(1, Math.round(sideUnits * scale));

        final SignElement.Rect base = new SignElement.Rect("", x / scale, y / scale, sideUnits, sideUnits);
        base.fill = badge.routeColor | 0xFF000000;
        base.stroke = badge.stroke;
        base.strokeWidth = badge.strokeWidth;
        base.radius = Math.max(2, Math.round(sideUnits * 0.18F));
        drawRect(gg, base, scale);

        final String[] route = splitRouteName(badge.routeName);
        final String chinese = route[0];
        final String english = route[1];
        final int textColor = isLightColor(badge.routeColor) ? 0xFF000000 : 0xFFFFFFFF;
        final Font font = Minecraft.getInstance().font;

        int digitEnd = 0;
        while (digitEnd < chinese.length() && Character.isDigit(chinese.charAt(digitEnd))) {
            digitEnd++;
        }
        final String number = digitEnd > 0 ? chinese.substring(0, digitEnd) : "";
        final String suffix = digitEnd > 0 ? chinese.substring(digitEnd).trim() : chinese;

        final float pad = size * 0.06F;
        final float gap = size * 0.04F;
        if (!number.isEmpty()) {
            float numberGlyph = size * 0.72F / 8F;
            float suffixGlyph = size * 0.25F / 8F;
            float englishGlyph = size * 0.21F / 8F;
            float numberWidth = font.width(Component.literal(number)) * numberGlyph;
            float suffixWidth = suffix.isEmpty() ? 0F : font.width(Component.literal(suffix)) * suffixGlyph;
            float englishWidth = english.isEmpty() ? 0F : font.width(Component.literal(english)) * englishGlyph;
            // 「号线」字号按「Line N」的宽度反推，让两行右端一样宽
            if (!suffix.isEmpty() && !english.isEmpty() && suffixWidth > 0F && englishWidth > 0F) {
                suffixGlyph *= englishWidth / suffixWidth;
                suffixWidth = font.width(Component.literal(suffix)) * suffixGlyph;
            }
            final float available = size - pad * 2F - gap;
            float natural = numberWidth + Math.max(suffixWidth, englishWidth);
            if (natural > available && natural > 0F) {
                final float shrink = available / natural;
                numberGlyph *= shrink;
                suffixGlyph *= shrink;
                englishGlyph *= shrink;
                numberWidth = font.width(Component.literal(number)) * numberGlyph;
                suffixWidth = suffix.isEmpty() ? 0F : font.width(Component.literal(suffix)) * suffixGlyph;
                englishWidth = english.isEmpty() ? 0F : font.width(Component.literal(english)) * englishGlyph;
            }
            // 等宽后若两行纵向太高，再一起缩，宽度仍然保持相等
            final float columnHeight = 8F * suffixGlyph + (english.isEmpty() ? 0F : gap + 8F * englishGlyph);
            if (columnHeight > size * 0.9F && columnHeight > 0F) {
                final float shrink = size * 0.9F / columnHeight;
                suffixGlyph *= shrink;
                englishGlyph *= shrink;
                suffixWidth = suffix.isEmpty() ? 0F : font.width(Component.literal(suffix)) * suffixGlyph;
                englishWidth = english.isEmpty() ? 0F : font.width(Component.literal(english)) * englishGlyph;
            }
            final float numberHeight = 8F * numberGlyph;
            drawScaledText(gg, font, number, x + pad, y + (size - numberHeight) / 2F, numberGlyph, textColor);
            final float columnX = x + pad + numberWidth + gap;
            final float suffixHeight = 8F * suffixGlyph;
            final float englishHeight = 8F * englishGlyph;
            float block = 0F;
            if (!suffix.isEmpty()) {
                block += suffixHeight;
            }
            if (!english.isEmpty()) {
                block += englishHeight;
            }
            if (!suffix.isEmpty() && !english.isEmpty()) {
                block += gap;
            }
            float cursorY = y + (size - block) / 2F;
            if (!suffix.isEmpty()) {
                drawScaledText(gg, font, suffix, columnX, cursorY, suffixGlyph, textColor);
                cursorY += suffixHeight + gap;
            }
            if (!english.isEmpty()) {
                drawScaledText(gg, font, english, columnX, cursorY, englishGlyph, textColor);
            }
        } else {
            // 纯文字线路：中文在上、英文在下，水平居中
            float nameGlyph = size * 0.38F / 8F;
            float subGlyph = size * 0.24F / 8F;
            final float maxWidth = size - pad * 2F;
            float nameWidth = font.width(Component.literal(chinese)) * nameGlyph;
            float subWidth = english.isEmpty() ? 0F : font.width(Component.literal(english)) * subGlyph;
            final float natural = Math.max(nameWidth, subWidth);
            if (natural > maxWidth && natural > 0F) {
                final float shrink = maxWidth / natural;
                nameGlyph *= shrink;
                subGlyph *= shrink;
                nameWidth = font.width(Component.literal(chinese)) * nameGlyph;
                subWidth = english.isEmpty() ? 0F : font.width(Component.literal(english)) * subGlyph;
            }
            final float nameHeight = 8F * nameGlyph;
            final float subHeight = english.isEmpty() ? 0F : 8F * subGlyph;
            final float block = nameHeight + (english.isEmpty() ? 0F : gap + subHeight);
            float cursorY = y + (size - block) / 2F;
            drawScaledText(gg, font, chinese, x + (size - nameWidth) / 2F, cursorY, nameGlyph, textColor);
            if (!english.isEmpty()) {
                cursorY += nameHeight + gap;
                drawScaledText(gg, font, english, x + (size - subWidth) / 2F, cursorY, subGlyph, textColor);
            }
        }
    }

    private static void drawScaledText(final GuiGraphics gg, final Font font, final String text, final float x,
                                       final float y, final float glyph, final int color) {
        final PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(x, y, 0F);
        pose.scale(glyph, glyph, 1F);
        gg.drawString(font, Component.literal(text), 0, 0, color, false);
        pose.popPose();
    }

    private static String[] splitRouteName(final String raw) {
        final String name = raw == null ? "" : raw.trim();
        final String[] parts = name.split("\\|");
        final StringBuilder english = new StringBuilder();
        for (int index = 1; index < parts.length; index++) {
            final String part = parts[index].trim();
            if (!part.isEmpty()) {
                if (english.length() > 0) {
                    english.append(' ');
                }
                english.append(part);
            }
        }
        return new String[]{parts.length == 0 ? "" : parts[0].trim(), english.toString()};
    }

    private static boolean isLightColor(final int color) {
        final int red = color >> 16 & 0xFF;
        final int green = color >> 8 & 0xFF;
        final int blue = color & 0xFF;
        return 0.299F * red + 0.587F * green + 0.114F * blue > 140F;
    }

    /** 线路徽章：圆角底 + 居中线路文字；文字按框自动缩到放得下。 */
    public static void drawBadge(final GuiGraphics gg, final SignElement.Badge badge, final int scale) {
        if (badge.routeName != null && !badge.routeName.isEmpty()) {
            drawRouteBadge(gg, badge, scale);
            return;
        }
        final SignElement.Rect base = new SignElement.Rect("", badge.x, badge.y, badge.w, badge.h);
        base.fill = badge.fill;
        base.stroke = badge.stroke;
        base.strokeWidth = badge.strokeWidth;
        base.radius = badge.radius;
        drawRect(gg, base, scale);

        final String content = badge.text == null ? "" : badge.text;
        if (content.isEmpty()) {
            return;
        }
        final Font font = Minecraft.getInstance().font;
        // 文字随徽章高度一起缩放：默认 12 单位高时 size3 为基准，拉大/缩小整枚徽章时字同步变
        float glyph = SignElement.fontScale(badge.textSize) * (badge.h / 12F);
        final float maxW = badge.w * scale - 4F * scale;
        final float maxH = badge.h * scale - 2F * scale;
        float textW = font.width(Component.literal(content)) * glyph * scale;
        float textH = SignLayout.CHAR_HEIGHT * glyph * scale;
        while ((textW > maxW || textH > maxH) && glyph > 0.2F) {
            glyph *= 0.9F;
            textW = font.width(Component.literal(content)) * glyph * scale;
            textH = SignLayout.CHAR_HEIGHT * glyph * scale;
        }
        final float cx = (badge.x + badge.w / 2F) * scale;
        final float cy = (badge.y + badge.h / 2F) * scale;
        final PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(cx - textW / 2F, cy - textH / 2F, 0F);
        pose.scale(glyph * scale, glyph * scale, 1F);
        gg.drawString(font, Component.literal(content), 0, 0, badge.textColor, false);
        pose.popPose();
        gg.flush();
    }

    // ===== 贴图 =====

    /**
     * 画贴图元素：拉伸到元素框（主规划 §6.4）。
     * 缺图画品红/黑格占位，不崩、不刷日志。
     */
    public static void drawImage(final GuiGraphics gg, final SignElement.Image image, final int scale) {
        final int x = Math.round(image.x * scale);
        final int y = Math.round(image.y * scale);
        final int w = Math.round(image.w * scale);
        final int h = Math.round(image.h * scale);
        if (w <= 0 || h <= 0) {
            return;
        }
        final ResourceLocation location = resolveTexture(image.src);
        if (location == null || isMissing(location)) {
            missingPlaceholder(gg, x, y, w, h);
            return;
        }
        final int[] size = textureSize(location);
        if (size == null) {
            missingPlaceholder(gg, x, y, w, h);
            return;
        }
        final float r = (image.tint >> 16 & 0xFF) / 255F;
        final float g = (image.tint >> 8 & 0xFF) / 255F;
        final float b = (image.tint & 0xFF) / 255F;
        final float a = SignColor.alpha(image.tint) / 255F;
        gg.setColor(r, g, b, a);
        // 11 参重载最后两个是**整张纹理尺寸**，不是源区域尺寸；传错会让 UV 采样错位
        gg.blit(location, x, y, w, h, image.u, image.v, image.sw, image.sh, size[0], size[1]);
        gg.setColor(1F, 1F, 1F, 1F);
        gg.flush();
    }

    /** 贴图路径字符串缓存，避免每次绘制重复解析。 */
    private static final Map<String, ResourceLocation> RESOLVED = new HashMap<>();

    /**
     * 文档里的 src 字符串 → {@link ResourceLocation}（渲染层职责）。
     * 格式校验在 {@link SignElement#isTexturePathValid}，数据层不碰 MC 类。
     * 非法返回 null，调用方画缺图占位。
     */
    public static ResourceLocation resolveTexture(final String src) {
        if (src == null || src.isEmpty()) {
            return null;
        }
        final ResourceLocation cached = RESOLVED.get(src);
        if (cached != null) {
            return cached;
        }
        if (!SignElement.isTexturePathValid(src)) {
            return null;
        }
        final ResourceLocation location = ResourceLocation.tryParse(src);
        if (location != null) {
            RESOLVED.put(src, location);
        }
        return location;
    }

    /** 纹理源尺寸缓存（{宽, 高}）；量一次就存，资源重载时清空。 */
    private static final Map<ResourceLocation, int[]> TEXTURE_SIZES = new HashMap<>();

    public static void invalidateTextureCache() {
        RESOLVED.clear();
        TEXTURE_SIZES.clear();
        invalidateMissingCache();
    }

    /**
     * 量贴图源尺寸。{@link NativeImage#read} 会读整张 PNG；动图是竖排帧条，
     * v1 只取首帧（主规划 §6.4），逐帧播放留 v1.5。量不到返回 null。
     */
    public static int[] textureSize(final ResourceLocation location) {
        final int[] cached = TEXTURE_SIZES.get(location);
        if (cached != null) {
            return cached;
        }
        final Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) {
            return null;
        }
        final Optional<Resource> resource = mc.getResourceManager().getResource(location);
        if (resource.isEmpty()) {
            return null;
        }
        try (final InputStream stream = resource.get().open()) {
            final NativeImage image = NativeImage.read(stream);
            try {
                final int[] size = new int[]{image.getWidth(), image.getHeight()};
                TEXTURE_SIZES.put(location, size);
                return size;
            } finally {
                image.close();
            }
        } catch (final IOException | RuntimeException e) {
            return null;
        }
    }

    /** 按源贴图宽高比给默认元素框（插入时用，主规划 §6.4）。 */
    public static float[] defaultBox(final ResourceLocation location) {
        final int[] size = textureSize(location);
        if (size == null || size[0] <= 0 || size[1] <= 0) {
            return new float[]{24F, 24F};
        }
        // 16px 贴图 → 24 单位；其余按比例，宽高吸到源 texel 的整数倍减少插值糊边
        final float units = 24F;
        final float w = Math.max(2F, Math.round(units * size[0] / Math.min(size[0], size[1])));
        final float h = Math.max(2F, Math.round(units * size[1] / Math.min(size[0], size[1])));
        return new float[]{w, h};
    }

    /** 本机是否缺少该贴图；结果缓存到资源重载（主规划 §6.4：不要每帧查资源管理器）。 */
    public static boolean isMissing(final ResourceLocation location) {
        if (MISSING.contains(location)) {
            return true;
        }
        if (CHECKED.contains(location)) {
            return false;
        }
        final Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) {
            return false;
        }
        if (mc.getResourceManager().getResource(location).isEmpty()) {
            MISSING.add(location);
            return true;
        }
        CHECKED.add(location);
        return false;
    }

    /** 品红/黑格占位（同 MC 缺贴图观感）。 */
    public static void missingPlaceholder(final GuiGraphics gg, final int x, final int y, final int w, final int h) {
        final int cell = Math.max(2, Math.min(w, h) / 4);
        for (int row = 0; row < h; row += cell) {
            for (int col = 0; col < w; col += cell) {
                final boolean dark = ((row / cell) + (col / cell)) % 2 == 1;
                gg.fill(x + col, y + row, x + Math.min(w, col + cell), y + Math.min(h, row + cell),
                        dark ? MISSING_B : MISSING_A);
            }
        }
        gg.flush();
    }

    // ===== 装饰（仅编辑器）=====

    /** 棋盘格表示透明底。 */
    public static void checkerboard(final GuiGraphics gg, final int width, final int height, final int scale) {
        final int cell = Math.max(1, CHECKER_UNITS * scale);
        for (int y = 0; y < height; y += cell) {
            for (int x = 0; x < width; x += cell) {
                final boolean dark = ((x / cell) + (y / cell)) % 2 == 1;
                gg.fill(x, y, Math.min(width, x + cell), Math.min(height, y + cell),
                        dark ? CHECKER_B : CHECKER_A);
            }
        }
        gg.flush();
    }

    /** 1 单位网格；每 GRID_MAJOR_STEP 单位画粗一点。scale 太小时自动只画粗线，免得糊成一团。 */
    public static void grid(final GuiGraphics gg, final int width, final int height, final int scale) {
        final boolean fine = scale >= 4;
        if (fine) {
            for (int x = scale; x < width; x += scale) {
                gg.fill(x, 0, x + 1, height, x / scale % GRID_MAJOR_STEP == 0 ? GRID_MAJOR_COLOR : GRID_COLOR);
            }
            for (int y = scale; y < height; y += scale) {
                gg.fill(0, y, width, y + 1, y / scale % GRID_MAJOR_STEP == 0 ? GRID_MAJOR_COLOR : GRID_COLOR);
            }
        } else {
            final int step = GRID_MAJOR_STEP * scale;
            for (int x = step; x < width; x += step) {
                gg.fill(x, 0, x + 1, height, GRID_MAJOR_COLOR);
            }
            for (int y = step; y < height; y += step) {
                gg.fill(0, y, width, y + 1, GRID_MAJOR_COLOR);
            }
        }
        gg.flush();
    }

    /** 选中元素的框（1px 描边），坐标已是屏幕像素。 */
    public static void selectionBox(final GuiGraphics gg, final int x, final int y, final int w, final int h) {
        gg.fill(x - 1, y - 1, x + w + 1, y, SELECTION_COLOR);
        gg.fill(x - 1, y + h, x + w + 1, y + h + 1, SELECTION_COLOR);
        gg.fill(x - 1, y, x, y + h, SELECTION_COLOR);
        gg.fill(x + w, y, x + w + 1, y + h, SELECTION_COLOR);
        gg.flush();
    }

    /** 溢出红框（主规划 §5.3：不裁切，只提示）。 */
    public static void overflowBox(final GuiGraphics gg, final int x, final int y, final int w, final int h) {
        gg.fill(x - 1, y - 1, x + w + 1, y, OVERFLOW_COLOR);
        gg.fill(x - 1, y + h, x + w + 1, y + h + 1, OVERFLOW_COLOR);
        gg.fill(x - 1, y, x, y + h, OVERFLOW_COLOR);
        gg.fill(x + w, y, x + w + 1, y + h, OVERFLOW_COLOR);
        gg.flush();
    }

    /** 8 个缩放手柄的矩形（屏幕像素），供绘制与命中判定共用。 */
    public static int[] handleRect(final Handle handle, final int x, final int y, final int w, final int h) {
        final int half = HANDLE_SIZE / 2;
        final int left = x - half;
        final int right = x + w - half;
        final int midX = x + w / 2 - half;
        final int top = y - half;
        final int bottom = y + h - half;
        final int midY = y + h / 2 - half;
        final int hx = switch (handle) {
            case NW, W, SW -> left;
            case N, S -> midX;
            case NE, E, SE -> right;
        };
        final int hy = switch (handle) {
            case NW, N, NE -> top;
            case W, E -> midY;
            case SW, S, SE -> bottom;
        };
        return new int[]{hx, hy, HANDLE_SIZE, HANDLE_SIZE};
    }

    /** 画 8 个手柄：白底黑边。 */
    public static void handles(final GuiGraphics gg, final int x, final int y, final int w, final int h) {
        for (final Handle handle : Handle.values()) {
            final int[] rect = handleRect(handle, x, y, w, h);
            gg.fill(rect[0], rect[1], rect[0] + rect[2], rect[1] + rect[3], HANDLE_BORDER);
            gg.fill(rect[0] + 1, rect[1] + 1, rect[0] + rect[2] - 1, rect[1] + rect[3] - 1, HANDLE_FILL);
        }
        gg.flush();
    }

    /** 命中某个手柄；没命中返回 null。 */
    public static Handle hitHandle(final float mx, final float my, final int x, final int y, final int w,
                                   final int h) {
        for (final Handle handle : Handle.values()) {
            final int[] rect = handleRect(handle, x, y, w, h);
            if (mx >= rect[0] && mx < rect[0] + rect[2] && my >= rect[1] && my < rect[1] + rect[3]) {
                return handle;
            }
        }
        return null;
    }

    public static int handleSize() {
        return HANDLE_SIZE;
    }
}
