package top.xiaotang27.trdm.board;

/** 文档存 #AARRGGBB；界面仅编辑 6 位 RGB 和独立的不透明度百分比，不另设 opacity 字段。 */
public final class SignColor {

    public static final int[] PALETTE = {
            0xFFFFFFFF, 0xFFD9D9D9, 0xFF9E9E9E, 0xFF575757,
            0xFF000000, 0xFF8B4513, 0xFFB22222, 0xFFFF6B35,
            0xFFFFD700, 0xFF7CB342, 0xFF0A7A1E, 0xFF2E8B57,
            0xFF1E90FF, 0xFF1E5AA8, 0xFF6A5ACD, 0xFFC2185B
    };

    private SignColor() {
    }

    /** 解析 #RGB、#RRGGBB 或 #AARRGGBB；失败返回 def。 */
    public static int parse(final String raw, final int def) {
        if (raw == null) {
            return def;
        }
        String text = raw.trim();
        if (text.startsWith("#")) {
            text = text.substring(1);
        }
        final int length = text.length();
        if (length != 3 && length != 6 && length != 8) {
            return def;
        }
        try {
            final long value = Long.parseLong(text, 16);
            return switch (length) {
                case 3 -> {
                    final int r = (int) ((value >> 8) & 0xF) * 17;
                    final int g = (int) ((value >> 4) & 0xF) * 17;
                    final int b = (int) (value & 0xF) * 17;
                    yield 0xFF000000 | r << 16 | g << 8 | b;
                }
                case 6 -> 0xFF000000 | (int) value;
                default -> (int) value;
            };
        } catch (final NumberFormatException e) {
            return def;
        }
    }

    public static String format(final int argb) {
        return String.format("#%08X", argb);
    }

    public static String formatRgb(final int argb) {
        return String.format("#%06X", argb & 0xFFFFFF);
    }

    /** 替换 RGB、保留原 alpha；无效输入按黑色。 */
    public static int applyRgb(final int argb, final String rgb) {
        return argb & 0xFF000000 | parse(rgb, 0) & 0xFFFFFF;
    }

    public static int alpha(final int argb) {
        return argb >>> 24;
    }

    /** 不透明度 0–100 转 alpha 字节。 */
    public static int opacityToAlpha(final float percent) {
        return Math.round(Math.max(0F, Math.min(100F, percent)) * 255F / 100F);
    }

    /** alpha 转不透明度百分比；整数不带小数点。 */
    public static String alphaToOpacity(final int argb) {
        final float percent = alpha(argb) * 100F / 255F;
        return percent == Math.round(percent) ? String.valueOf(Math.round(percent))
                : String.format("%.1f", percent);
    }

    public static int withAlpha(final int argb, final int alpha) {
        return (alpha & 0xFF) << 24 | argb & 0xFFFFFF;
    }

    public static int overWhite(final int argb) {
        final int a = alpha(argb);
        if (a >= 255) {
            return argb | 0xFF000000;
        }
        final int r = ((argb >> 16 & 0xFF) * a + 255 * (255 - a)) / 255;
        final int g = ((argb >> 8 & 0xFF) * a + 255 * (255 - a)) / 255;
        final int b = ((argb & 0xFF) * a + 255 * (255 - a)) / 255;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }
}
