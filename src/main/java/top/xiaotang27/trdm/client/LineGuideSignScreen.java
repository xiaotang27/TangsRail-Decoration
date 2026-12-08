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
 * 站外线路导向牌的设置界面（刷子右键打开）：内容模式、箭头方向、逐条勾选线路。
 * <p>
 * 布局（设计分辨率 960×540）：
 * <ul>
 *   <li>顶部：标题 + 「清除」/「完成」两个 buttonText；</li>
 *   <li>{@code SECTION_Y} 显示内容（线路导向 / 地铁 Metro 二选一，点了立刻下发）；</li>
 *   <li>{@code SECTION_Y + 62} 箭头方向（向左 / 向右）；</li>
 *   <li>{@code SECTION_Y + 124} 起可滚动线路列表（行高 26：色块 + 线路名 + 右侧勾选框，整行可点）；</li>
 *   <li>标题下方 {@code gui.trdm.line_sign.preview_note} 一句提示。</li>
 * </ul>
 * 每次改动都走 {@code TrdmControlClient.sendLineGuideSign}（先改本地方块实体，界面当帧就变）。
 */
public class LineGuideSignScreen extends TrdmScreenBase {

    /** 右上角两个按钮（尺寸照大站名牌设置界面，两处界面按钮大小看起来才一致）。 */
    private static final float BUTTON_W = 84F;
    private static final float BUTTON_H = 24F;
    private static final float BUTTON_Y = TITLE_Y;
    private static final float BUTTON_CLEAR_X = CONTENT_RIGHT - BUTTON_W * 2F - 8F;
    private static final float BUTTON_DONE_X = CONTENT_RIGHT - BUTTON_W;

    /** 两个开关都贴右边界，数值和方块实体 / 网络载荷里的 mode 对齐，避免界面里出现魔法数字。 */
    private static final float SWITCH_X = CONTENT_RIGHT - TOGGLE_W;
    private static final int MODE_LINES = BlockTrdmLineGuideSign.MODE_LINES;
    private static final int MODE_METRO = BlockTrdmLineGuideSign.MODE_METRO;

    /** 三段内容的纵坐标。 */
    private static final float CONTENT_Y = SECTION_Y;
    private static final float ARROW_Y = SECTION_Y + 62F;
    private static final float LINES_SECTION_Y = SECTION_Y + 124F;

    /** 线路列表的可视区与行高。 */
    private static final float LIST_TOP = LINES_SECTION_Y + 26F;
    private static final float LIST_BOTTOM = FOOTER_Y - 8F;
    private static final float ROW_H = 26F;
    private static final float BADGE_W = 18F;
    private static final float BADGE_H = 22F;

    /** 要改的导向牌位置（单格方块，不用像大站名牌那样找整段）。 */
    private final BlockPos targetPos;
    /** 0 = 线路导向、1 = 地铁 Metro。 */
    private int mode;
    private boolean arrowRight;
    /** 已勾选的线路标签，顺序就是画在牌子上的顺序（先勾的在左）。 */
    private final List<TrdmHeaderTextures.Badge> selectedLines = new ArrayList<>();
    /** 界面里可勾选的全路网线路（按名字排好序，勾选顺序另存在 selectedLines 里）。 */
    private final List<Route> routes = new ArrayList<>();
    private float scroll;

    public LineGuideSignScreen(BlockPos targetPos, int mode, boolean arrowRight,
                               List<TrdmHeaderTextures.Badge> lines) {
        super(null, Component.translatable("block.trdm.line_guide_sign"));
        this.targetPos = targetPos;
        this.mode = mode;
        this.arrowRight = arrowRight;
        if (lines != null) {
            // 存一份自己的可变副本：界面里勾 / 取消都改这份，方块实体的那份不动。
            // 顺便把中英文名里的 null 收成空串 —— Badge 是 record，判等靠字段，
            // 名字一个是 null 一个是 "" 就会「明明已经勾了，一点又多一条」。
            for (final TrdmHeaderTextures.Badge badge : lines) {
                if (badge == null) {
                    continue;
                }
                // 旧存档可能带着「||」注释：重新拆一遍名字去掉注释，勾选判等才和列表一致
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
        // 中文名 + 英文名 + 颜色完全相同的线路（忽略「||」注释）合并成一条勾选：
        // 「6号线|Line 6||1」和「6号线|Line 6||2」在列表里只出现一次，牌面上也只写一个徽章
        final Set<String> seen = new HashSet<>();
        for (final Route route : ClientData.ROUTES) {
            final TrdmHeaderTextures.Badge badge = badgeOf(route);
            if (seen.add(badge.color() + "|" + badge.chineseName() + "|" + badge.englishName())) {
                routes.add(route);
            }
        }
        // 按线路名排序：界面每次打开顺序都一样，找线路不用重新扫一遍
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

        // 1) 内容模式：开关打开 = 地铁 Metro（BE 里 mode 1），关掉 = 线路导向
        toggleRow(guiGraphics, "gui.trdm.line_sign.content", CONTENT_Y,
                Component.translatable(mode == MODE_LINES
                        ? "gui.trdm.line_sign.mode_lines" : "gui.trdm.line_sign.mode_metro"),
                mode == MODE_METRO);
        // 2) 箭头方向：这里显示的是「正面观众看到的箭头侧」。
        //    BE 里的 arrowRight 存的是背面版的箭头侧（正面自动镜像），所以显示时要取反。
        toggleRow(guiGraphics, "gui.trdm.line_sign.arrow", ARROW_Y,
                Component.translatable(arrowRight
                        ? "gui.trdm.line_sign.arrow_left" : "gui.trdm.line_sign.arrow_right"),
                !arrowRight);

        // 3) 线路标签（多选，勾选顺序就是牌面上的顺序）
        final Component linesTitle = Component.translatable("gui.trdm.line_sign.lines");
        section(guiGraphics, linesTitle, LINES_SECTION_Y);
        // 段标题和第一行之间只留了 26px，塞不下一整行灰字，说明就并排放在段标题右边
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
            // 屏幕外的行直接跳过：路网线路多的时候不必为看不见的行排版
            if (top + ROW_H <= LIST_TOP || top >= LIST_BOTTOM) {
                continue;
            }
            renderRouteRow(guiGraphics, routes.get(index), top, mx, my);
        }
        scissorOff(guiGraphics);
        scrollbar(guiGraphics, CONTENT_RIGHT - 4F, LIST_TOP, LIST_BOTTOM - LIST_TOP,
                routes.size() * ROW_H, LIST_BOTTOM - LIST_TOP, scroll);
    }

    /**
     * 一行「段标题 + 状态文案 + 开关」。
     * <p>
     * 语言文件里没有给这两行单独的标签键，段标题本身就是这一行的名字，
     * 再在下面画一遍同样的字只会显得重复，所以把状态文案和开关排在同一行右侧。
     */
    private void toggleRow(GuiGraphics guiGraphics, String labelKey, float y, Component state, boolean on) {
        section(guiGraphics, labelKey, y);
        textRight(guiGraphics, state, SWITCH_X - 10F, y + 2F, FONT_ROW, COLOR_TEXT);
        // 段标题是 17 号字、开关高 24：往上提 4px，两者视觉中心才对得齐
        toggle(guiGraphics, SWITCH_X, y - 4F, on);
    }

    /** 一行线路：色块（线路号）+ 中文名 + 英文名 + 右侧勾选框。 */
    private void renderRouteRow(GuiGraphics guiGraphics, Route route, float top, float mx, float my) {
        final TrdmHeaderTextures.Badge badge = badgeOf(route);
        final boolean selected = selectedLines.contains(badge);
        final boolean hovered = my >= LIST_TOP && my < LIST_BOTTOM
                && hit(mx, my, CONTENT_X, top, CONTENT_W, ROW_H);
        row(guiGraphics, CONTENT_X, top, CONTENT_W, ROW_H - 2F, selected, hovered);

        // 左边 18×22 的编号块：配色规则和吊板 / 站台摘要里的编号块完全一样
        final float badgeX = CONTENT_X + 2F;
        final float badgeY = top + 1F;
        rect(guiGraphics, badgeX, badgeY, BADGE_W, BADGE_H, 0xFF000000 | route.color);
        textCentred(guiGraphics, Component.literal(PlatformSummary.badgeText(route.name)), badgeX, BADGE_W,
                badgeY + 6F, FONT_SUB, PlatformSummary.textColor(route.color));

        // 右边两行：「3号线|Line 3」拆成中文名 / 英文名
        final float textX = badgeX + BADGE_W + 8F;
        final int textColor = selected ? COLOR_TEXT : COLOR_SUB;
        // 线路名可能是空的（还没命名的线路），用编号块里那个字符兜底，行里不至于一片空白
        final String chinese = badge.chineseName().isEmpty()
                ? PlatformSummary.badgeText(route.name) : badge.chineseName();
        if (badge.englishName().isEmpty()) {
            // 只有中文名时一行居中，贴着行顶会显得下半行空
            text(guiGraphics, Component.literal(chinese), textX, top + 5F, FONT_ROW, textColor);
        } else {
            text(guiGraphics, Component.literal(chinese), textX, top + 2F, FONT_ROW, textColor);
            text(guiGraphics, Component.literal(badge.englishName()), textX, top + 13F, FONT_SUB, textColor);
        }

        checkbox(guiGraphics, CONTENT_RIGHT - 26F, top + 4F, selected);
    }

    /** 一条线路 → 牌面上的编号块（中文 / 英文两段由 splitRouteName 拆）。 */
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
            // 只清线路，内容和箭头方向保持不动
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
                // 牌面上的顺序 = 勾选顺序：新勾的接到末尾，取消勾选直接删掉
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

    /** 把当前整份内容发出去：本地先改（牌面当帧就变），再走网络让服务端持久化。 */
    private void push() {
        // copyOf 顺手拍一张快照：BE / 网络拿到的是发出去那一刻的内容，不会被界面后续增删带跑
        TrdmControlClient.sendLineGuideSign(targetPos, mode, arrowRight, List.copyOf(selectedLines));
    }
}
