package top.xiaotang27.trdm.control;

/** 屏蔽门外观：吊版与玻璃装饰线各自可选，样式 id 存于门楣方块实体。 */
public final class PsdStyles {

    public static final int HEADER_TIANJIN = 0;
    /** 津滨轻轨风格（素材前缀 bmt）。 */
    public static final int HEADER_JINBIN = 1;
    /** 改造版津滨风格（素材前缀 trt_bmt）。 */
    public static final int HEADER_JINBIN_RETROFIT = 2;
    public static final int BAND_TIANJIN_1 = 0;
    /** 仅人字纹：无底色带与中央 slogan，人字用线路色，形状、节距和位置同样式 1。 */
    public static final int BAND_CHEVRON_ONLY = 1;

    public static final int DEFAULT_HEADER = HEADER_TIANJIN;
    public static final int DEFAULT_BAND = BAND_TIANJIN_1;

    /** 界面可选吊版样式，数组顺序即列表顺序。 */
    public static final int[] HEADER_STYLES = {HEADER_TIANJIN, HEADER_JINBIN, HEADER_JINBIN_RETROFIT};
    public static final int[] BAND_STYLES = {BAND_TIANJIN_1, BAND_CHEVRON_ONLY};

    private PsdStyles() {
    }

    public static String headerNameKey(int style) {
        return "gui.trdm.psd_style.header." + style;
    }

    public static String bandNameKey(int style) {
        return "gui.trdm.psd_style.band." + style;
    }
}
