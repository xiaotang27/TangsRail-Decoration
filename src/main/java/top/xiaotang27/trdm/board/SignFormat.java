package top.xiaotang27.trdm.board;

/** 纯 Java 数值与颜色解析，供界面与属性面板共用；颜色字段为 #RRGGBB，alpha 单独编辑，文档存 #AARRGGBB。 */
public final class SignFormat {

    /** 位置与大小的取值步进为 0.5。 */
    private static final float HALF_STEP = 2F;

    private SignFormat() {
    }

    /** 解析并取整到 0.5；空白、NaN、无穷或非法输入返回 null。 */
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

    /** 单位解析后四舍五入；越界返回 null。 */
    public static Integer parseInt(final String raw, final int min, final int max) {
        final Float value = parseUnit(raw);
        if (value == null) {
            return null;
        }
        final int number = Math.round(value);
        return number < min || number > max ? null : number;
    }

    /** 接受 50 或 50%；越界返回 null。 */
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

    /** 取整到 0.5 后格式化，整数不带 .0。 */
    public static String trim(final float value) {
        final float rounded = Math.round(value * HALF_STEP) / HALF_STEP;
        return rounded == Math.round(rounded) ? String.valueOf((int) rounded) : String.valueOf(rounded);
    }

    /** 3 或 6 位 hex（可带 #）转 RGB；非法返回 null。 */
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

    public static int replaceRgb(final int argb, final int rgb) {
        return argb & 0xFF000000 | rgb & 0xFFFFFF;
    }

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
