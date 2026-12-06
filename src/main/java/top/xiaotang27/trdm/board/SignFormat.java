package top.xiaotang27.trdm.board;

/**
 * 信息牌的数值 / 颜色解析与格式化，纯 Java 无 MC 依赖（同 fare 包约定，可离线单测）。
 * 界面与属性面板都委托到这里，避免把解析逻辑散在 UI 层。
 *
 * <p>约定（UI 方案 §5.4）：颜色字段一律 6 位 {@code #RRGGBB}，alpha 只由「不透明度」行读写，
 * 文档存储仍是 {@code #AARRGGBB}。
 */
public final class SignFormat {

    /** 位置与大小的步进：吸附关时为 0.5 单位。 */
    private static final float HALF_STEP = 2F;

    private SignFormat() {
    }

    // ===== 数值 =====

    /** 单位数值：吸附到 0.5 步进；空白 / 非数 / NaN / 无穷 返回 null。 */
    public static Float parseUnit(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            final float value = Float.parseFloat(raw.trim());
            if (Float.isNaN(value) || Float.isInfinite(value)) {
                return null;
            }
            return Math.round(value * HALF_STEP) / HALF_STEP;
        } catch (final NumberFormatException e) {
            return null;
        }
    }

    /** 整数：先按单位解析再四舍五入，越界返回 null（调用方回退旧值）。 */
    public static Integer parseInt(final String raw, final int min, final int max) {
        final Float value = parseUnit(raw);
        if (value == null) {
            return null;
        }
        final int number = Math.round(value);
        return number < min || number > max ? null : number;
    }

    /** 百分比：接受 {@code 50} 与 {@code 50%}，越界返回 null。 */
    public static Float parsePercent(final String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.endsWith("%")) {
            text = text.substring(0, text.length() - 1).trim();
        }
        try {
            final float value = Float.parseFloat(text);
            return Float.isNaN(value) || value < 0F || value > 100F ? null : value;
        } catch (final NumberFormatException e) {
            return null;
        }
    }

    /** 去掉多余的 .0，让坐标显示成 3 而不是 3.0。 */
    public static String trim(final float value) {
        final float rounded = Math.round(value * HALF_STEP) / HALF_STEP;
        return rounded == Math.round(rounded) ? String.valueOf((int) rounded) : String.valueOf(rounded);
    }

    // ===== 颜色 =====

    /** 3 位或 6 位 hex（可带 #）→ RGB；非法返回 null。 */
    public static Integer parseRgb(final String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.startsWith("#")) {
            text = text.substring(1);
        }
        if (text.length() != 3 && text.length() != 6) {
            return null;
        }
        try {
            final int value = Integer.parseInt(text, 16);
            if (text.length() == 3) {
                return ((value >> 8 & 0xF) * 17) << 16 | ((value >> 4 & 0xF) * 17) << 8
                        | (value & 0xF) * 17;
            }
            return value;
        } catch (final NumberFormatException e) {
            return null;
        }
    }

    /** 保留 alpha，替换 RGB。 */
    public static int replaceRgb(final int argb, final int rgb) {
        return argb & 0xFF000000 | rgb & 0xFFFFFF;
    }

    /** 保留 RGB，按百分比替换 alpha。 */
    public static int applyOpacity(final int argb, final float percent) {
        return SignColor.withAlpha(argb, SignColor.opacityToAlpha(percent));
    }

    public static String rgbHex(final int argb) {
        return SignColor.formatRgb(argb);
    }

    public static String opacityText(final int argb) {
        return SignColor.alphaToOpacity(argb);
    }
}
