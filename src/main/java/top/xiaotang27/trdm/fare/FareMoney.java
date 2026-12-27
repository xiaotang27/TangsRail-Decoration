package top.xiaotang27.trdm.fare;

import java.util.Locale;

/** 金额显示与绿宝石换算：内部以分计；整数元不显示小数，否则保留两位（如 2.50）。购票、补票向上取整为绿宝石，不找零。 */
public final class FareMoney {

    private FareMoney() {
    }

    /** 不带货币符号的金额文本，用于 ¥%s 等翻译键。 */
    public static String text(long cents) {
        final long value = Math.max(0L, cents);
        final long yuan = value / 100L;
        final long rest = value % 100L;
        if (rest == 0L) {
            return Long.toString(yuan);
        }
        return String.format(Locale.ROOT, "%d.%02d", yuan, rest);
    }

    public static String yuan(long cents) {
        return "¥" + text(cents);
    }

    /** 所需绿宝石数：1 绿宝石 = 1 元，向上取整。 */
    public static long emeralds(long cents) {
        return Math.max(0L, (Math.max(0L, cents) + 99L) / 100L);
    }

    /** 售票机键盘回填值：仅整数元填写；键盘没有小数点，非整数留空以免被截断。 */
    public static String input(long cents) {
        final long value = Math.max(0L, cents);
        return value % 100L == 0L ? Long.toString(value / 100L) : "";
    }
}
