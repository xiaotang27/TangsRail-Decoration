package top.xiaotang27.trdm.board;

/**
 * 内置模板（M5）：站名牌 / 出口导向 / 公告。
 *
 * <p>三个模板都按 90×64 画布手工排好，元素类型只用 v1 已有的文本 / 矩形 / 线；
 * 坐标全部落在画布内，直接可用于“一键套用”。纯数据、可离线单测。
 */
public final class SignTemplates {

    /** 模板种类；顺序＝菜单顺序。 */
    public enum Preset {
        STATION, EXIT, NOTICE
    }

    private SignTemplates() {
    }

    public static SignDocument build(final Preset preset) {
        final SignDocument doc = switch (preset) {
            case STATION -> station();
            case EXIT -> exit();
            case NOTICE -> notice();
        };
        // 先补唯一 id 再 sanitize：sanitize 会把空 id 当重复元素丢掉
        doc.assignIds();
        doc.sanitize();
        return doc;
    }

    /** 站名牌：顶部蓝带 + 站名 + 英文 + 线路 + 换乘提示。 */
    private static SignDocument station() {
        final SignDocument doc = new SignDocument(0xFF0B1E33);
        doc.elements.add(rect(0F, 0F, 90F, 17F, 0xFF1E5AA8));
        doc.elements.add(rect(0F, 17F, 90F, 1F, 0xFFFFC400));
        doc.elements.add(text(3F, 2F, 84F, 16F, "人民广场", 4, 0xFFFFFFFF,
                SignElement.Align.CENTER, SignElement.VerticalAlign.MIDDLE));
        doc.elements.add(text(3F, 20F, 84F, 8F, "PEOPLE'S SQUARE", 1, 0xFFD9D9D9,
                SignElement.Align.CENTER, SignElement.VerticalAlign.TOP));
        doc.elements.add(text(3F, 29F, 84F, 8F, "1 号线 · 2 号线 · 8 号线", 1, 0xFFFFD700,
                SignElement.Align.CENTER, SignElement.VerticalAlign.TOP));
        doc.elements.add(rect(6F, 39F, 78F, 1F, 0xFF2F4A6B));
        doc.elements.add(text(3F, 42F, 84F, 8F, "换乘 8 号线", 2, 0xFFFFFFFF,
                SignElement.Align.CENTER, SignElement.VerticalAlign.TOP));
        doc.elements.add(rect(0F, 54F, 90F, 10F, 0xFF12263D));
        doc.elements.add(text(6F, 55F, 78F, 8F, "TRDM · 人民广场站", 1, 0xFF9FB3C8,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        return doc;
    }

    /** 出口导向：左侧箭头带 + 出口 / EXIT / 号口。 */
    private static SignDocument exit() {
        final SignDocument doc = new SignDocument(0xFF0B3D2E);
        doc.elements.add(rect(0F, 0F, 14F, 64F, 0xFF1E8E5A));
        doc.elements.add(text(0F, 24F, 14F, 16F, "→", 3, 0xFFFFFFFF,
                SignElement.Align.CENTER, SignElement.VerticalAlign.MIDDLE));
        doc.elements.add(text(18F, 6F, 68F, 18F, "出口", 4, 0xFFFFFFFF,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        doc.elements.add(text(18F, 24F, 68F, 10F, "EXIT", 2, 0xFFD9F2E6,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        doc.elements.add(rect(18F, 37F, 64F, 1F, 0xFF2E6B52));
        doc.elements.add(text(18F, 41F, 68F, 8F, "1 号口 · Gate 1", 1, 0xFFFFD700,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        doc.elements.add(text(18F, 51F, 68F, 8F, "↑ 站厅层", 1, 0xFFFFFFFF,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        final SignElement.Rect frame = rect(2F, 2F, 86F, 60F, 0x00000000);
        frame.stroke = 0xFF7FD1AE;
        frame.strokeWidth = 1;
        doc.elements.add(frame);
        return doc;
    }

    /** 公告：纸底 + 红色标题条 + 两行正文 + 落款。 */
    private static SignDocument notice() {
        final SignDocument doc = new SignDocument(0xFFF4F0E4);
        doc.elements.add(rect(0F, 0F, 90F, 13F, 0xFFB03A2E));
        doc.elements.add(text(4F, 1F, 82F, 11F, "公告", 3, 0xFFFFFFFF,
                SignElement.Align.LEFT, SignElement.VerticalAlign.MIDDLE));
        doc.elements.add(text(5F, 18F, 80F, 10F, "临时运营调整", 3, 0xFF1B1B1B,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        doc.elements.add(rect(5F, 30F, 80F, 1F, 0xFFB03A2E));
        doc.elements.add(text(5F, 34F, 80F, 8F, "因设备检修，2 号出入口", 2, 0xFF333333,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        doc.elements.add(text(5F, 42F, 80F, 8F, "于 12 月 10 日临时关闭。", 2, 0xFF333333,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        doc.elements.add(text(5F, 51F, 80F, 8F, "请改走 1 号口，谢谢配合。", 2, 0xFF666666,
                SignElement.Align.LEFT, SignElement.VerticalAlign.TOP));
        doc.elements.add(text(5F, 58F, 80F, 6F, "TRDM 运营", 1, 0xFF888888,
                SignElement.Align.RIGHT, SignElement.VerticalAlign.TOP));
        return doc;
    }

    private static SignElement.Rect rect(final float x, final float y, final float w, final float h,
                                         final int fill) {
        final SignElement.Rect rect = new SignElement.Rect("", x, y, w, h);
        rect.fill = fill;
        return rect;
    }

    private static SignElement.Text text(final float x, final float y, final float w, final float h,
                                         final String content, final int size, final int color,
                                         final SignElement.Align align, final SignElement.VerticalAlign valign) {
        final SignElement.Text text = new SignElement.Text("", x, y, w, h);
        text.text = content;
        text.size = size;
        text.color = color;
        text.align = align;
        text.valign = valign;
        return text;
    }
}
