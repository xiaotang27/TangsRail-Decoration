package top.xiaotang27.trdm.board;

/**
 * 信息牌颜色工具：文档里存 {@code #AARRGGBB}，界面字段里只暴露 6 位 {@code #RRGGBB} +
 * 单独的不透明度百分比（UI 方案 §5.4：alpha 归属唯一，不新增 opacity 字段）。
 */
public final class SignColor {

    /** 界面常用色（16 色，对应 v1 取色弹层）。 */
    public static final int[] PALETTE = {
            0xFFFFFFFF, 0xFFD9D9D9, 0xFF9E9E9E, 0xFF575757,
            0xFF000000, 0xFF8B4513, 0xFFB22222, 0xFFFF6B35,
            0xFFFFD700, 0xFF7CB342, 0xFF0A7A1E, 0xFF2E8B57,
            0xFF1E90FF, 0xFF1E5AA8, 0xFF6A5ACD, 0xFFC2185B
    };

    private SignColor() {
    }

    /** 解析 {@code #RGB} / {@code #RRGGBB} / {@code #AARRGGBB}；解析失败返回 {@code def}。 */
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

    /** 格式化成文档用的 {@code #AARRGGBB}。 */
    public static String format(final int argb) {
        return String.format("#%08X", argb);
    }

    /** 格式化成界面字段用的 6 位 {@code #RRGGBB}。 */
    public static String formatRgb(final int argb) {
        return String.format("#%06X", argb & 0xFFFFFF);
    }

    /** 6 位 hex 字符串 → ARGB，alpha 保留 {@code argb} 原值；解析失败时按黑色处理。 */
    public static int applyRgb(final int argb, final String rgb) {
        // parse 对 3/6 位输入会补 FF alpha，这里只取低 24 位，alpha 一律沿用原值（UI 方案 §5.4）
        return argb & 0xFF000000 | parse(rgb, 0) & 0xFFFFFF;
    }

    public static int alpha(final int argb) {
        return argb >>> 24;
    }

    /** 不透明度 0–100（含小数）→ alpha 字节。 */
    public static int opacityToAlpha(final float percent) {
        return Math.round(Math.max(0F, Math.min(100F, percent)) * 255F / 100F);
    }

    /** alpha 字节 → 不透明度百分比字符串（整数不带小数点）。 */
    public static String alphaToOpacity(final int argb) {
        final float percent = alpha(argb) * 100F / 255F;
        return percent == Math.round(percent) ? String.valueOf(Math.round(percent))
                : String.format("%.1f", percent);
    }

    /** 替换 alpha，保留 RGB。 */
    public static int withAlpha(final int argb, final int alpha) {
        return (alpha & 0xFF) << 24 | argb & 0xFFFFFF;
    }

    /** 半透明叠加预览用：把 argb 按 alpha 混到白底上，返回不透明色。 */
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
