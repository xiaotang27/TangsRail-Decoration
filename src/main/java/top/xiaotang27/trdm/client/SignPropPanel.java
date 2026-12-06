package top.xiaotang27.trdm.client;

import net.minecraft.client.gui.Font;
import net.minecraft.resources.ResourceLocation;
import top.xiaotang27.trdm.board.SignCanvas;
import top.xiaotang27.trdm.board.SignElement;
import top.xiaotang27.trdm.board.SignFormat;
import top.xiaotang27.trdm.board.SignLayout;

/**
 * 类型驱动的属性面板：按选中元素的 {@code type} 生成一份行描述表，
 * 渲染与命中都只遍历这张表（UI 方案 §5.3）。
 *
 * <p>新增元素类型只需在 {@link #build} 加一个分支，不动渲染与命中代码。
 * 未知类型走兜底：只给类型行 + 位置 + 大小 + 不透明度。
 */
public final class SignPropPanel {

    // ===== 面板几何（UI 方案 §5.1，设计坐标）=====
    public static final float PANEL_X = 780F;
    public static final float PANEL_Y = 81F;
    public static final float PANEL_W = 143F;
    public static final float PANEL_H = 397F;
    public static final float HEAD_H = 13F;
    /** 内容区左界。 */
    public static final float PROP_X = 786F;
    /** 内容区右界（字段右对齐到这里）。 */
    public static final float PROP_RIGHT = 922F;
    /** 行距。 */
    public static final float PROP_ROW = 14F;
    /** 首行 y。 */
    public static final float PROP_TOP = 102F;
    /** 内容区可用高度（超出启用滚动）。 */
    public static final float PROP_BOTTOM = 438F;
    /** 底部图层操作按钮行 y。 */
    public static final float ACTION_Y = 440F;
    /** 单值 / 半宽字段尺寸。 */
    public static final float FIELD_W = 31F;
    public static final float FIELD_H = 13F;
    /** 颜色字段宽（含色块）。 */
    public static final float COLOR_FIELD_W = 42F;
    /** 小方按钮边长。 */
    public static final float MINI = 13F;
    /** PAIR 两列的 x。 */
    public static final float PAIR_X1 = 852F;
    public static final float PAIR_X2 = 890F;
    /** 单值字段右对齐的 x。 */
    public static final float NUM_X = 890F;
    /** 颜色字段的 x。 */
    public static final float COLOR_X = 880F;
    /** 文本内容框高度。 */
    public static final float TEXT_BOX_H = 56F;

    private SignPropPanel() {
    }

    /** 行控件种类（UI 方案 §5.1）。 */
    public enum Kind {
        /** 类型行：图标 + 名称。 */
        TYPE,
        /** 颜色字段：色块 + 6 位 hex。 */
        COLOR,
        /** 双字段：x/y、w/h、u/v、sw/sh。 */
        PAIR,
        /** 单值字段。 */
        NUMBER,
        /** −/+ 夹一个值字段。 */
        STEPPER,
        /** 三选一枚举按钮组。 */
        SEGMENT,
        /** 二选一按钮组。 */
        TWO,
        /** 勾选框。 */
        CHECK,
        /** 整宽按钮。 */
        BUTTON,
        /** 只读文字行。 */
        TEXT,
        /** 多行文本框。 */
        BOX,
        /** 灰显不可点（v1 未启用）。 */
        DIM
    }

    /**
     * 一行字段描述。
     *
     * @param kind   控件种类
     * @param y      行顶（设计坐标）
     * @param h      行高
     * @param label  标签 i18n 键；TYPE / BOX / BUTTON 可为 null
     * @param prop   绑定的属性键；只读行为 null
     * @param prop2  PAIR 的第二个属性键；其余为 null
     * @param extra  附加参数（SEGMENT 的选项数、DIM 的 tooltip 键等）
     */
    public record Row(Kind kind, float y, float h, String label, String prop, String prop2, String extra) {

        static Row of(final Kind kind, final float y, final float h, final String label, final String prop) {
            return new Row(kind, y, h, label, prop, null, null);
        }

        static Row pair(final float y, final String label, final String prop, final String prop2) {
            return new Row(Kind.PAIR, y, FIELD_H, label, prop, prop2, null);
        }

        static Row seg(final float y, final String label, final String prop, final String extra) {
            return new Row(Kind.SEGMENT, y, MINI, label, prop, null, extra);
        }
    }

    /**
     * 按元素类型生成行表。
     *
     * @param overflowText 文本溢出提示（仅 text 且溢出时非 null）
     */
    public static java.util.List<Row> build(final SignElement element, final String overflowText) {
        final java.util.List<Row> rows = new java.util.ArrayList<>();
        float y = PROP_TOP;
        rows.add(Row.of(Kind.TYPE, y, PROP_ROW, null, null));
        y += PROP_ROW;
        switch (element) {
            case SignElement.Rect rect -> y = buildRect(rows, y, rect);
            case SignElement.Text text -> y = buildText(rows, y, text, overflowText);
            case SignElement.Image image -> y = buildImage(rows, y, image);
            default -> y = buildFallback(rows, y);
        }
        return rows;
    }

    /** 矩形：填充色 / 描边色 / 描边宽 / 圆角 / 位置 / 大小 / 不透明度（UI 方案 §5.2）。 */
    private static float buildRect(final java.util.List<Row> rows, float y, final SignElement.Rect rect) {
        // 线＝宽或高 ≤1 的退化矩形：隐藏描边与圆角（UI 方案 §5.2 line）
        final boolean line = rect.isLine();
        rows.add(Row.of(Kind.COLOR, y, FIELD_H, "gui.trdm.signeditor.prop.fill", "fill"));
        y += PROP_ROW;
        if (!line) {
            rows.add(Row.of(Kind.COLOR, y, FIELD_H, "gui.trdm.signeditor.prop.stroke", "stroke"));
            y += PROP_ROW;
            rows.add(Row.of(Kind.NUMBER, y, FIELD_H, "gui.trdm.signeditor.prop.stroke_width", "strokeWidth"));
            y += PROP_ROW;
            rows.add(Row.of(Kind.NUMBER, y, FIELD_H, "gui.trdm.signeditor.prop.radius", "radius"));
            y += PROP_ROW;
        }
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.position", "x", "y"));
        y += PROP_ROW;
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.size", "w", "h"));
        y += PROP_ROW;
        rows.add(Row.of(Kind.NUMBER, y, FIELD_H, "gui.trdm.signeditor.prop.opacity", "opacity"));
        y += PROP_ROW;
        return y;
    }

    /** 文本：内容框 / 字号 / 颜色 / 水平垂直对齐 / 阴影 / 描边 / 适配 / 行距 / 位置 / 大小 / 状态 / 不透明度。 */
    private static float buildText(final java.util.List<Row> rows, float y, final SignElement.Text text,
                                   final String overflowText) {
        rows.add(new Row(Kind.BOX, y, TEXT_BOX_H, null, "text", null, null));
        y += TEXT_BOX_H + 4F;
        rows.add(new Row(Kind.STEPPER, y, FIELD_H, "gui.trdm.signeditor.prop.size_step", "size", null, null));
        y += PROP_ROW;
        rows.add(Row.of(Kind.COLOR, y, FIELD_H, "gui.trdm.signeditor.prop.color", "color"));
        y += PROP_ROW;
        rows.add(Row.seg(y, "gui.trdm.signeditor.prop.align", "align", "3"));
        y += PROP_ROW;
        rows.add(Row.seg(y, "gui.trdm.signeditor.prop.valign", "valign", "3"));
        y += PROP_ROW;
        rows.add(Row.of(Kind.CHECK, y, FIELD_H, "gui.trdm.signeditor.prop.shadow", "shadow"));
        y += PROP_ROW;
        rows.add(Row.of(Kind.CHECK, y, FIELD_H, "gui.trdm.signeditor.prop.outline", "outline"));
        y += PROP_ROW;
        rows.add(new Row(Kind.TWO, y, FIELD_H, "gui.trdm.signeditor.prop.fit", "fit", null, null));
        y += PROP_ROW;
        rows.add(Row.of(Kind.NUMBER, y, FIELD_H, "gui.trdm.signeditor.prop.line_gap", "lineGap"));
        y += PROP_ROW;
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.position", "x", "y"));
        y += PROP_ROW;
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.size", "w", "h"));
        y += PROP_ROW;
        if (overflowText != null) {
            rows.add(new Row(Kind.TEXT, y, FIELD_H, overflowText, null, null, "warn"));
            y += PROP_ROW;
        }
        rows.add(Row.of(Kind.NUMBER, y, FIELD_H, "gui.trdm.signeditor.prop.opacity", "opacity"));
        y += PROP_ROW;
        return y;
    }

    /** 贴图：换图 / 源路径 / 源区域（灰显）/ 染色 / 位置 / 大小 / 不透明度 / 状态。 */
    private static float buildImage(final java.util.List<Row> rows, float y, final SignElement.Image image) {
        rows.add(new Row(Kind.BUTTON, y, FIELD_H, "gui.trdm.signeditor.prop.replace_image", null, null, null));
        y += PROP_ROW;
        rows.add(new Row(Kind.TEXT, y, FIELD_H, "gui.trdm.signeditor.prop.src", "src", null, "src"));
        y += PROP_ROW;
        rows.add(new Row(Kind.DIM, y, FIELD_H, "gui.trdm.signeditor.prop.src_uv", "u", "v",
                "gui.trdm.signeditor.dim.v15"));
        y += PROP_ROW;
        rows.add(new Row(Kind.DIM, y, FIELD_H, "gui.trdm.signeditor.prop.src_size", "sw", "sh",
                "gui.trdm.signeditor.dim.v15"));
        y += PROP_ROW;
        rows.add(Row.of(Kind.COLOR, y, FIELD_H, "gui.trdm.signeditor.prop.tint", "tint"));
        y += PROP_ROW;
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.position", "x", "y"));
        y += PROP_ROW;
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.size", "w", "h"));
        y += PROP_ROW;
        rows.add(Row.of(Kind.NUMBER, y, FIELD_H, "gui.trdm.signeditor.prop.opacity", "opacity"));
        y += PROP_ROW;
        // 状态行：缺图红字 / 动图灰字（UI 方案 §5.2 image 表最后一行）
        final ResourceLocation location = SignCanvas.resolveTexture(image.src);
        if (location == null || SignCanvas.isMissing(location)) {
            rows.add(new Row(Kind.TEXT, y, FIELD_H, "gui.trdm.signeditor.prop.missing", "src", null, "missing"));
            y += PROP_ROW;
        } else if (TextureCatalog.isAnimated(image.src)) {
            rows.add(new Row(Kind.TEXT, y, FIELD_H, "gui.trdm.signeditor.prop.animated", "src", null,
                    "animated"));
            y += PROP_ROW;
        }
        return y;
    }

    /** 未知类型兜底（UI 方案 §5.2）：只给类型行 + 位置 + 大小 + 不透明度。 */
    private static float buildFallback(final java.util.List<Row> rows, float y) {
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.position", "x", "y"));
        y += PROP_ROW;
        rows.add(Row.pair(y, "gui.trdm.signeditor.prop.size", "w", "h"));
        y += PROP_ROW;
        rows.add(Row.of(Kind.NUMBER, y, FIELD_H, "gui.trdm.signeditor.prop.opacity", "opacity"));
        y += PROP_ROW;
        return y;
    }

    // ===== 属性读写（集中一处，避免每个 kind 重复解析）=====

    /** 读属性为字符串（显示用）。 */
    public static String read(final SignElement element, final String prop) {
        return switch (prop) {
            case "x" -> SignFormat.trim(element.x);
            case "y" -> SignFormat.trim(element.y);
            case "w" -> SignFormat.trim(element.w);
            case "h" -> SignFormat.trim(element.h);
            case "text" -> element instanceof SignElement.Text text ? text.text : "";
            case "size" -> element instanceof SignElement.Text text ? String.valueOf(text.size) : "1";
            case "align" -> element instanceof SignElement.Text text ? text.align.id : "center";
            case "valign" -> element instanceof SignElement.Text text ? text.valign.id : "middle";
            case "shadow" -> element instanceof SignElement.Text text && text.shadow ? "1" : "0";
            case "outline" -> element instanceof SignElement.Text text && text.outline ? "1" : "0";
            case "fit" -> element instanceof SignElement.Text text ? text.fit.id : "shrink";
            case "lineGap" -> element instanceof SignElement.Text text ? String.valueOf(text.lineGap) : "0";
            case "strokeWidth" -> element instanceof SignElement.Rect rect ? String.valueOf(rect.strokeWidth) : "0";
            case "radius" -> element instanceof SignElement.Rect rect ? String.valueOf(rect.radius) : "0";
            case "u" -> element instanceof SignElement.Image image ? String.valueOf(image.u) : "0";
            case "v" -> element instanceof SignElement.Image image ? String.valueOf(image.v) : "0";
            case "sw" -> element instanceof SignElement.Image image ? String.valueOf(image.sw) : "16";
            case "sh" -> element instanceof SignElement.Image image ? String.valueOf(image.sh) : "16";
            case "src" -> element instanceof SignElement.Image image ? image.src : "";
            // 颜色类：返回 6 位 hex（UI 方案 §5.4，alpha 只由 opacity 管）
            case "fill", "color", "tint", "stroke" -> SignFormat.rgbHex(mainColor(element, prop));
            case "opacity" -> SignFormat.opacityText(mainColor(element, primaryColorProp(element)));
            default -> "";
        };
    }

    /** 该元素的主色属性名（用于 opacity 归属，UI 方案 §5.4：alpha 归主色）。 */
    public static String primaryColorProp(final SignElement element) {
        if (element instanceof SignElement.Text) {
            return "color";
        }
        if (element instanceof SignElement.Image) {
            return "tint";
        }
        return "fill";
    }

    /** 读某个颜色属性的 ARGB 值。 */
    public static int mainColor(final SignElement element, final String prop) {
        if (element instanceof SignElement.Text text) {
            return "color".equals(prop) ? text.color : 0;
        }
        if (element instanceof SignElement.Rect rect) {
            return switch (prop) {
                case "fill" -> rect.fill;
                case "stroke" -> rect.stroke;
                default -> 0;
            };
        }
        if (element instanceof SignElement.Image image) {
            return "tint".equals(prop) ? image.tint : 0;
        }
        return 0;
    }

    /**
     * 写属性。返回 true 表示值发生变化（调用方据此决定是否入撤销栈）。
     * 解析失败或超范围返回 false，调用方回退旧值并闪红（UI 方案 §5.3）。
     */
    public static boolean write(final SignElement element, final String prop, final String raw) {
        final String value = raw == null ? "" : raw.trim();
        switch (prop) {
            case "x", "y", "w", "h" -> {
                final Float number = SignFormat.parseUnit(value);
                if (number == null) {
                    return false;
                }
                switch (prop) {
                    case "x" -> element.x = number;
                    case "y" -> element.y = number;
                    case "w" -> element.w = number;
                    default -> element.h = number;
                }
            }
            case "text" -> {
                if (!(element instanceof SignElement.Text text) || text.text.equals(value)) {
                    return false;
                }
                text.text = value;
            }
            case "size" -> {
                final Integer number = SignFormat.parseInt(value, SignElement.MIN_SIZE, SignElement.MAX_SIZE);
                if (number == null || !(element instanceof SignElement.Text text) || text.size == number) {
                    return false;
                }
                text.size = number;
            }
            case "lineGap" -> {
                final Integer number = SignFormat.parseInt(value, 0, SignElement.MAX_LINE_GAP);
                if (number == null || !(element instanceof SignElement.Text text) || text.lineGap == number) {
                    return false;
                }
                text.lineGap = number;
            }
            case "strokeWidth" -> {
                final Integer number = SignFormat.parseInt(value, 0, SignElement.MAX_STROKE_WIDTH);
                if (number == null || !(element instanceof SignElement.Rect rect) || rect.strokeWidth == number) {
                    return false;
                }
                rect.strokeWidth = number;
            }
            case "radius" -> {
                final Integer number = SignFormat.parseInt(value, 0, SignElement.MAX_RADIUS);
                if (number == null || !(element instanceof SignElement.Rect rect) || rect.radius == number) {
                    return false;
                }
                rect.radius = number;
            }
            case "u", "v", "sw", "sh" -> {
                if (!(element instanceof SignElement.Image image)) {
                    return false;
                }
                final Integer number = SignFormat.parseInt(value, 0, SignElement.MAX_SRC_EXTENT);
                if (number == null) {
                    return false;
                }
                switch (prop) {
                    case "u" -> image.u = number;
                    case "v" -> image.v = number;
                    case "sw" -> image.sw = number;
                    default -> image.sh = number;
                }
            }
            case "fill", "color", "tint", "stroke" -> {
                final Integer rgb = SignFormat.parseRgb(value);
                if (rgb == null) {
                    return false;
                }
                final int old = mainColor(element, prop);
                final int next = SignFormat.replaceRgb(old, rgb);
                if (old == next) {
                    return false;
                }
                applyColor(element, prop, next);
            }
            case "opacity" -> {
                final Float percent = SignFormat.parsePercent(value);
                if (percent == null) {
                    return false;
                }
                final String colorProp = primaryColorProp(element);
                final int old = mainColor(element, colorProp);
                final int next = SignFormat.applyOpacity(old, percent);
                if (old == next) {
                    return false;
                }
                applyColor(element, colorProp, next);
            }
            case "shadow" -> {
                if (!(element instanceof SignElement.Text text)) {
                    return false;
                }
                text.shadow = !text.shadow;
            }
            case "outline" -> {
                if (!(element instanceof SignElement.Text text)) {
                    return false;
                }
                text.outline = !text.outline;
            }
            default -> {
                return false;
            }
        }
        element.clamp();
        return true;
    }

    private static void applyColor(final SignElement element, final String prop, final int argb) {
        if (element instanceof SignElement.Text text) {
            text.color = argb;
        } else if (element instanceof SignElement.Rect rect) {
            if ("stroke".equals(prop)) {
                rect.stroke = argb;
            } else {
                rect.fill = argb;
            }
        } else if (element instanceof SignElement.Image image) {
            image.tint = argb;
        }
    }

    /** 枚举类属性的下一档（SEGMENT / TWO / STEPPER 按钮用）。 */
    public static boolean cycle(final SignElement element, final String prop, final boolean forward) {
        if (element instanceof SignElement.Text text) {
            switch (prop) {
                case "align" -> {
                    final SignElement.Align[] values = SignElement.Align.values();
                    text.align = values[(text.align.ordinal() + (forward ? 1 : values.length - 1)) % values.length];
                    return true;
                }
                case "valign" -> {
                    final SignElement.VerticalAlign[] values = SignElement.VerticalAlign.values();
                    text.valign = values[(text.valign.ordinal() + (forward ? 1 : values.length - 1)) % values.length];
                    return true;
                }
                case "fit" -> {
                    final SignElement.Fit[] values = SignElement.Fit.values();
                    text.fit = values[(text.fit.ordinal() + (forward ? 1 : values.length - 1)) % values.length];
                    return true;
                }
                case "size" -> {
                    final int next = text.size + (forward ? 1 : -1);
                    if (next < SignElement.MIN_SIZE || next > SignElement.MAX_SIZE) {
                        return false;
                    }
                    text.size = next;
                    return true;
                }
                default -> {
                    return false;
                }
            }
        }
        return false;
    }

    /** SEGMENT 的当前档位序号（用于高亮选中钮）。 */
    public static int segmentIndex(final SignElement element, final String prop) {
        if (element instanceof SignElement.Text text) {
            return switch (prop) {
                case "align" -> text.align.ordinal();
                case "valign" -> text.valign.ordinal();
                case "fit" -> text.fit.ordinal();
                default -> -1;
            };
        }
        return -1;
    }

    /** 文本是否溢出（驱动红框与状态行，主规划 §5.3）。 */
    public static boolean isOverflow(final Font font, final SignElement element) {
        return element instanceof SignElement.Text text && SignLayout.layout(font, text).overflow();
    }
}
