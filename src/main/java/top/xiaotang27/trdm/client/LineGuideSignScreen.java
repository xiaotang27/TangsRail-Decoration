package top.xiaotang27.trdm.client;

import mtr.client.ClientData;
import mtr.data.Route;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import top.xiaotang27.trdm.block.BlockTrdmLineGuideSign;
import top.xiaotang27.trdm.render.TrdmBigSignContent;
import top.xiaotang27.trdm.render.TrdmHeaderTextures;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 站外线路导向牌设置界面（刷子右键打开）：内容模式、箭头方向、逐条勾选线路；每次改动经 {@code TrdmControlClient.sendLineGuideSign} 先改本地实体，牌面当帧更新。
 */
public class LineGuideSignScreen extends TrdmScreenBase {

    /** 右上角按钮尺寸，与大站名牌设置界面一致。 */
    private static final float BUTTON_W = 84F;
    private static final float BUTTON_H = 24F;
    private static final float BUTTON_Y = TITLE_Y;
    private static final float BUTTON_CLEAR_X = CONTENT_RIGHT - BUTTON_W * 2F - 8F;
    private static final float BUTTON_DONE_X = CONTENT_RIGHT - BUTTON_W;

    /** 开关贴右边界；MODE_* 与方块实体及网络载荷的 mode 一致。 */
    private static final float SWITCH_X = CONTENT_RIGHT - TOGGLE_W;
    private static final int MODE_LINES = BlockTrdmLineGuideSign.MODE_LINES;
    private static final int MODE_METRO = BlockTrdmLineGuideSign.MODE_METRO;

    private static final float CONTENT_Y = SECTION_Y;
    private static final float ARROW_Y = SECTION_Y + 62F;
    private static final float LINES_SECTION_Y = SECTION_Y + 124F;

    private static final float LIST_TOP = LINES_SECTION_Y + 26F;
    private static final float LIST_BOTTOM = FOOTER_Y - 8F;
    private static final float ROW_H = 26F;
    private static final float BADGE_W = 18F;
    private static final float BADGE_H = 22F;

    /** 要改的导向牌位置（单格方块）。 */
    private final BlockPos targetPos;
    /** 内容模式：0 = 线路导向、1 = 地铁 Metro。 */
    private int mode;
    private boolean arrowRight;
    /** 已勾选线路标签，顺序即牌面顺序（先勾在左）。 */
    private final List<TrdmHeaderTextures.Badge> selectedLines = new ArrayList<>();
    /** 可勾选的全路网线路（按名称排序）。 */
    private final List<Route> routes = new ArrayList<>();
    private float scroll;

    public LineGuideSignScreen(BlockPos targetPos, int mode, boolean arrowRight,
                               List<TrdmHeaderTextures.Badge> lines) {
        super(null, Component.translatable("block.trdm.line_guide_sign"));
        this.targetPos = targetPos;
        this.mode = mode;
        this.arrowRight = arrowRight;
        if (lines != null) {
            // 复制为自有的可变列表；null 名称规范为空串，否则 record 按字段判等时 null 与 "" 不等而重复添加
            for (final TrdmHeaderTextures.Badge badge : lines) {
                if (badge == null) {
                    continue;
                }
                // 旧存档名称可能带「||」注释，重新拆分以保证与列表判等一致
                final String[] parts = TrdmBigSignContent.splitRouteName(
                        (badge.chineseName() == null ? "" : badge.chineseName()) + "|"
                                + (badge.englishName() == null ? "" : badge.englishName()));
                this.selectedLines.add(new TrdmHeaderTextures.Badge(badge.color(), parts[0], parts[1]));
            }
        }
    }

    @Override
    protected void onInit() {
        routes.clear();
        // 中英文名与颜色相同的线路（忽略「||」注释）只列一次，牌面也只写一个徽章
        final Set<String> seen = new HashSet<>();
        for (final Route route : ClientData.ROUTES) {
            final TrdmHeaderTextures.Badge badge = badgeOf(route);
            if (seen.add(badge.color() + "|" + badge.chineseName() + "|" + badge.englishName())) {
                routes.add(route);
            }
        }
        routes.sort(Comparator.comparing((Route route) -> route.name == null ? "" : route.name,
                String.CASE_INSENSITIVE_ORDER));
        scroll = 0F;
    }

    @Override
    protected void renderPage(GuiGraphics guiGraphics, float mx, float my) {
        title(guiGraphics, title);
        hint(guiGraphics, "gui.trdm.line_sign.preview_note", CONTENT_X, SUB_Y);

        buttonText(guiGraphics, BUTTON_CLEAR_X, BUTTON_Y, BUTTON_W, BUTTON_H,
                Component.translatable("gui.trdm.psd_control.clear"), false,
                hit(mx, my, BUTTON_CLEAR_X, BUTTON_Y, BUTTON_W, BUTTON_H), FONT_ROW);
        buttonText(guiGraphics, BUTTON_DONE_X, BUTTON_Y, BUTTON_W, BUTTON_H,
                Component.translatable("gui.trdm.psd_control.done"), false,
                hit(mx, my, BUTTON_DONE_X, BUTTON_Y, BUTTON_W, BUTTON_H), FONT_ROW);

        // 内容模式：开 = 地铁 Metro，关 = 线路导向
        toggleRow(guiGraphics, "gui.trdm.line_sign.content", CONTENT_Y,
                Component.translatable(mode == MODE_LINES
                        ? "gui.trdm.line_sign.mode_lines" : "gui.trdm.line_sign.mode_metro"),
                mode == MODE_METRO);
        // 界面显示正面所见；方块实体的 arrowRight 存背面版（正面自动镜像），故显示取反
        toggleRow(guiGraphics, "gui.trdm.line_sign.arrow", ARROW_Y,
                Component.translatable(arrowRight
                        ? "gui.trdm.line_sign.arrow_left" : "gui.trdm.line_sign.arrow_right"),
                !arrowRight);

        final Component linesTitle = Component.translatable("gui.trdm.line_sign.lines");
        section(guiGraphics, linesTitle, LINES_SECTION_Y);
        // 段标题下空间不足，说明与标题并排放在右侧
        hint(guiGraphics, "gui.trdm.line_sign.lines_hint",
                CONTENT_X + textWidth(linesTitle, FONT_SECTION) + 14F, LINES_SECTION_Y + 3F);

        if (routes.isEmpty()) {
            hint(guiGraphics, "gui.trdm.line_sign.empty", CONTENT_X, LIST_TOP + 6F);
            return;
        }
        clampScroll();
        scissorOn(guiGraphics, CONTENT_X, LIST_TOP, CONTENT_W, LIST_BOTTOM - LIST_TOP);
        for (int index = 0; index < routes.size(); index++) {
            final float top = LIST_TOP - scroll + index * ROW_H;
            if (top + ROW_H <= LIST_TOP || top >= LIST_BOTTOM) {
                continue;
            }
            renderRouteRow(guiGraphics, routes.get(index), top, mx, my);
        }
        scissorOff(guiGraphics);
        scrollbar(guiGraphics, CONTENT_RIGHT - 4F, LIST_TOP, LIST_BOTTOM - LIST_TOP,
                routes.size() * ROW_H, LIST_BOTTOM - LIST_TOP, scroll);
    }

    /** 段标题、状态文案与开关同行：这两行没有单独的标签键，段标题即名称。 */
    private void toggleRow(GuiGraphics guiGraphics, String labelKey, float y, Component state, boolean on) {
        section(guiGraphics, labelKey, y);
        textRight(guiGraphics, state, SWITCH_X - 10F, y + 2F, FONT_ROW, COLOR_TEXT);
        toggle(guiGraphics, SWITCH_X, y - 4F, on);
    }

    private void renderRouteRow(GuiGraphics guiGraphics, Route route, float top, float mx, float my) {
        final TrdmHeaderTextures.Badge badge = badgeOf(route);
        final boolean selected = selectedLines.contains(badge);
        final boolean hovered = my >= LIST_TOP && my < LIST_BOTTOM
                && hit(mx, my, CONTENT_X, top, CONTENT_W, ROW_H);
        row(guiGraphics, CONTENT_X, top, CONTENT_W, ROW_H - 2F, selected, hovered);

        final float badgeX = CONTENT_X + 2F;
        final float badgeY = top + 1F;
        rect(guiGraphics, badgeX, badgeY, BADGE_W, BADGE_H, 0xFF000000 | route.color);
        textCentred(guiGraphics, Component.literal(PlatformSummary.badgeText(route.name)), badgeX, BADGE_W,
                badgeY + 6F, FONT_SUB, PlatformSummary.textColor(route.color));

        final float textX = badgeX + BADGE_W + 8F;
        final int textColor = selected ? COLOR_TEXT : COLOR_SUB;
        // 线路名为空时用编号块字符兜底，避免整行空白
        final String chinese = badge.chineseName().isEmpty()
                ? PlatformSummary.badgeText(route.name) : badge.chineseName();
        if (badge.englishName().isEmpty()) {
            text(guiGraphics, Component.literal(chinese), textX, top + 5F, FONT_ROW, textColor);
        } else {
            text(guiGraphics, Component.literal(chinese), textX, top + 2F, FONT_ROW, textColor);
            text(guiGraphics, Component.literal(badge.englishName()), textX, top + 13F, FONT_SUB, textColor);
        }

        checkbox(guiGraphics, CONTENT_RIGHT - 26F, top + 4F, selected);
    }

    private static TrdmHeaderTextures.Badge badgeOf(Route route) {
        final String[] parts = TrdmBigSignContent.splitRouteName(route.name);
        return new TrdmHeaderTextures.Badge(route.color, parts[0], parts[1]);
    }

    private void clampScroll() {
        final float view = LIST_BOTTOM - LIST_TOP;
        scroll = Math.max(0F, Math.min(scroll, routes.size() * ROW_H - view));
    }

    @Override
    protected boolean clickPage(float mx, float my) {
        if (hit(mx, my, SWITCH_X, CONTENT_Y - 4F, TOGGLE_W, TOGGLE_H)) {
            mode = mode == MODE_LINES ? MODE_METRO : MODE_LINES;
            push();
            return true;
        }
        if (hit(mx, my, SWITCH_X, ARROW_Y - 4F, TOGGLE_W, TOGGLE_H)) {
            arrowRight = !arrowRight;
            push();
            return true;
        }
        if (hit(mx, my, BUTTON_CLEAR_X, BUTTON_Y, BUTTON_W, BUTTON_H)) {
            // 清除仅清空线路，保留内容模式与箭头方向
            selectedLines.clear();
            push();
            return true;
        }
        if (hit(mx, my, BUTTON_DONE_X, BUTTON_Y, BUTTON_W, BUTTON_H)) {
            onClose();
            return true;
        }
        if (my >= LIST_TOP && my < LIST_BOTTOM && mx >= CONTENT_X && mx < CONTENT_RIGHT) {
            final int index = (int) ((my - LIST_TOP + scroll) / ROW_H);
            if (index >= 0 && index < routes.size()) {
                final TrdmHeaderTextures.Badge badge = badgeOf(routes.get(index));
                // 勾选顺序即牌面顺序：新勾的追加到末尾，取消则移除
                if (!selectedLines.remove(badge)) {
                    selectedLines.add(badge);
                }
                push();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        final float my = designY(mouseY);
        if (my >= LIST_TOP && my < LIST_BOTTOM) {
            scroll -= (float) delta * ROW_H;
            clampScroll();
            return true;
        }
        return false;
    }

    /** 提交整份内容：先改本地（同帧更新），再交服务端持久化。 */
    private void push() {
        // copyOf 生成快照，避免后续界面增删影响已提交内容
        TrdmControlClient.sendLineGuideSign(targetPos, mode, arrowRight, List.copyOf(selectedLines));
    }
}
