package top.xiaotang27.trdm.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import top.xiaotang27.trdm.board.SignCanvas;

import java.util.List;
import java.util.function.Consumer;

/**
 * 贴图浏览器：从 {@link TextureCatalog} 的目录里搜索、筛选、分页挑一张 assets 贴图。
 *
 * <p>只返回 {@code id + 源区域}，不读图进文档（主规划 §6.4）。动图默认取第一帧：
 * 返回的 {@code sw/sh} 是帧尺寸，不是整条竖排帧带。
 *
 * <p>配色沿用编辑器的浅色主题（UI 方案 §3）；本界面是编辑器打开的子界面，
 * 取消 / 关闭时 {@code setScreen(parent)} 回到编辑器，编辑器的文档与撤销栈不受影响。
 */
public class TexturePickerScreen extends TrdmScreenBase {

    /** 选中的贴图：id + 取用源区域（动图已换成首帧尺寸）。 */
    public record Pick(String id, int sw, int sh) {
    }

    // ===== 浅色主题（与 StandingInfoBoardScreen 保持一致）=====
    private static final int ED_BG = 0xFF575757;
    private static final int ED_PANEL = 0xFFD9D9D9;
    private static final int ED_PANEL_HEAD = 0xFF878787;
    private static final int ED_ROW_HOVER = 0xFFC2C2C2;
    private static final int ED_ROW_SEL = 0xFF7F7F7F;
    private static final int ED_FIELD = 0xFF9E9E9E;
    private static final int ED_FIELD_BORDER = 0xFF6E6E6E;
    private static final int ED_INK = 0xFF000000;
    private static final int ED_PAPER = 0xFFFFFFFF;
    private static final int ED_DISABLED = 0xFF8A8A8A;

    private static final float F_TITLE = 25F;
    private static final float F_BTN = 17F;
    private static final float F_LABEL = 9F;

    // ===== 顶栏 =====
    private static final float TITLE_X = 45F;
    private static final float TITLE_Y = 22F;
    private static final float BTN_Y = 21F;
    private static final float BTN_W = 108F;
    private static final float BTN_H = 30F;
    private static final float INSERT_X = 697F;
    private static final float BACK_X = 821F;

    // ===== 搜索与筛选 =====
    private static final float SEARCH_X = 45F;
    private static final float SEARCH_Y = 66F;
    private static final float SEARCH_W = 330F;
    private static final float SEARCH_H = 22F;
    private static final float CHIP_Y = 66F;
    private static final float CHIP_H = 22F;
    private static final float NS_X = 385F;
    private static final float NS_W = 150F;
    private static final float CAT_X = 543F;
    private static final float CAT_W = 150F;
    private static final float RECENT_X = 701F;
    private static final float RECENT_W = 86F;
    private static final float COUNT_RIGHT = 913F;

    // ===== 网格 =====
    private static final float GRID_X = 45F;
    private static final float GRID_Y = 102F;
    private static final int COLS = 8;
    private static final int ROWS = 4;
    private static final int PAGE_SIZE = COLS * ROWS;
    private static final float CELL_W = 105F;
    private static final float CELL_H = 74F;
    private static final float GAP = 4F;
    private static final float PREVIEW = 56F;
    private static final float GRID_W = COLS * CELL_W + (COLS - 1) * GAP;
    private static final float GRID_H = ROWS * CELL_H + (ROWS - 1) * GAP;

    // ===== 底部 / 弹层 =====
    private static final float FOOTER_Y = 438F;
    private static final float PAGE_BTN_W = 60F;
    private static final float PAGE_BTN_H = 22F;
    private static final float POPUP_ROW = 16F;
    private static final int POPUP_ROWS = 10;
    private static final long DOUBLE_CLICK_MS = 400L;

    private static final Object SEARCH_FIELD = new Object();

    private enum Popup {
        NONE, NAMESPACE, CATEGORY
    }

    private final Screen parent;
    private final Consumer<Pick> onPick;
    private boolean recentOnly;
    private List<TextureCatalog.Entry> all = List.of();
    private List<TextureCatalog.Entry> view = List.of();
    private String query = "";
    private String namespace = TextureCatalog.ALL;
    private String category = TextureCatalog.ALL;
    private int page;
    private String selectedId;
    private String lastClickId;
    private long lastClickAt;
    private Popup popup = Popup.NONE;
    private float popupScroll;

    public TexturePickerScreen(final Screen parent, final boolean recentOnly, final Consumer<Pick> onPick) {
        super(parent, Component.translatable("gui.trdm.texturepicker.title"));
        this.parent = parent;
        this.recentOnly = recentOnly;
        this.onPick = onPick;
    }

    @Override
    protected void onInit() {
        // 浅色主题覆写输入框配色（UI 方案 §3）
        themeFieldBg = ED_FIELD;
        themeFieldBorder = ED_FIELD_BORDER;
        themeFieldText = ED_INK;
        themeFieldFocus = ED_PAPER;
        all = TextureCatalog.entries();
        if (!TextureCatalog.ALL.equals(namespace) && !TextureCatalog.namespaces(all).contains(namespace)) {
            namespace = TextureCatalog.ALL;
        }
        if (!TextureCatalog.ALL.equals(category) && !TextureCatalog.categories(all).contains(category)) {
            category = TextureCatalog.ALL;
        }
        refresh();
    }

    private void refresh() {
        view = TextureCatalog.filter(all, query, namespace, category, recentOnly);
        page = Math.max(0, Math.min(page, pageCount() - 1));
        if (selectedId != null && view.stream().noneMatch(entry -> entry.id().equals(selectedId))) {
            selectedId = null;
        }
    }

    private int pageCount() {
        return Math.max(1, (view.size() + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private void setPage(final int target) {
        page = Math.max(0, Math.min(pageCount() - 1, target));
    }

    // ===== 渲染 =====

    @Override
    protected void renderPage(final GuiGraphics gg, final float mx, final float my) {
        rect(gg, 0F, 0F, DESIGN_W, DESIGN_H, ED_BG);
        text(gg, Component.translatable("gui.trdm.texturepicker.title"), TITLE_X, TITLE_Y, F_TITLE, ED_PAPER);

        renderTopButtons(gg, mx, my);
        renderSearch(gg, mx, my);
        renderChips(gg, mx, my);
        textRight(gg, Component.translatable("gui.trdm.texturepicker.count", view.size()),
                COUNT_RIGHT, CHIP_Y + 6F, F_LABEL, ED_INK);
        renderGrid(gg, mx, my);
        renderFooter(gg, mx, my);
        renderPopup(gg, mx, my);
    }

    private void renderTopButtons(final GuiGraphics gg, final float mx, final float my) {
        final boolean insertOn = selectedId != null;
        final boolean insertHover = insertOn && hit(mx, my, INSERT_X, BTN_Y, BTN_W, BTN_H);
        rect(gg, INSERT_X, BTN_Y, BTN_W, BTN_H, insertOn ? ED_PANEL : ED_PANEL_HEAD);
        if (insertHover) {
            rect(gg, INSERT_X + 1F, BTN_Y + 1F, BTN_W - 2F, BTN_H - 2F, ED_ROW_HOVER);
        }
        textCentred(gg, Component.translatable("gui.trdm.texturepicker.insert"), INSERT_X, BTN_W, BTN_Y + 7F,
                F_BTN, insertOn ? ED_INK : ED_DISABLED);

        final boolean backHover = hit(mx, my, BACK_X, BTN_Y, BTN_W, BTN_H);
        rect(gg, BACK_X, BTN_Y, BTN_W, BTN_H, ED_PANEL);
        if (backHover) {
            rect(gg, BACK_X + 1F, BTN_Y + 1F, BTN_W - 2F, BTN_H - 2F, ED_ROW_HOVER);
        }
        textCentred(gg, Component.translatable("gui.trdm.texturepicker.back"), BACK_X, BTN_W, BTN_Y + 7F,
                F_BTN, ED_INK);
    }

    private void renderSearch(final GuiGraphics gg, final float mx, final float my) {
        if (fieldActive(SEARCH_FIELD)) {
            final String live = editingValue();
            if (live != null && !live.equals(query)) {
                query = live;
                page = 0;
                refresh();
            }
        }
        field(gg, SEARCH_FIELD, SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H, 10F, query);
        if (query.isEmpty() && !fieldActive(SEARCH_FIELD)) {
            text(gg, Component.translatable("gui.trdm.texturepicker.search"), SEARCH_X + 9F, SEARCH_Y + 6F,
                    F_LABEL, ED_DISABLED);
        }
    }

    private void renderChips(final GuiGraphics gg, final float mx, final float my) {
        chip(gg, NS_X, NS_W, Component.translatable("gui.trdm.texturepicker.namespace", display(namespace)),
                !TextureCatalog.ALL.equals(namespace) || popup == Popup.NAMESPACE, mx, my);
        chip(gg, CAT_X, CAT_W, Component.translatable("gui.trdm.texturepicker.category", display(category)),
                !TextureCatalog.ALL.equals(category) || popup == Popup.CATEGORY, mx, my);
        chip(gg, RECENT_X, RECENT_W, Component.translatable("gui.trdm.texturepicker.recent"),
                recentOnly, mx, my);
    }

    private void chip(final GuiGraphics gg, final float x, final float w, final Component label,
                      final boolean active, final float mx, final float my) {
        final boolean hovered = hit(mx, my, x, CHIP_Y, w, CHIP_H);
        rect(gg, x, CHIP_Y, w, CHIP_H, active ? ED_ROW_SEL : (hovered ? ED_ROW_HOVER : ED_PANEL));
        text(gg, Component.literal(fit(label.getString(), w - 12F, F_LABEL)), x + 6F, CHIP_Y + 6F, F_LABEL,
                active ? ED_PAPER : ED_INK);
    }

    private void renderGrid(final GuiGraphics gg, final float mx, final float my) {
        final int start = page * PAGE_SIZE;
        for (int cell = 0; cell < PAGE_SIZE; cell++) {
            final int index = start + cell;
            if (index >= view.size()) {
                break;
            }
            final TextureCatalog.Entry entry = view.get(index);
            final int col = cell % COLS;
            final int row = cell / COLS;
            final float x = GRID_X + col * (CELL_W + GAP);
            final float y = GRID_Y + row * (CELL_H + GAP);
            final boolean selected = entry.id().equals(selectedId);
            final boolean hovered = hit(mx, my, x, y, CELL_W, CELL_H);
            rect(gg, x, y, CELL_W, CELL_H,
                    selected ? ED_ROW_SEL : (hovered ? ED_ROW_HOVER : ED_PANEL));
            drawPreview(gg, entry, x, y);
            final String name = fit(entry.name(), CELL_W - 8F, F_LABEL);
            textCentred(gg, Component.literal(name), x, CELL_W, y + PREVIEW + 5F, F_LABEL,
                    selected ? ED_PAPER : ED_INK);
            if (TextureCatalog.isAnimated(entry.id())) {
                rect(gg, x + CELL_W - 18F, y + 2F, 16F, 10F, 0xB0000000);
                textCentred(gg, Component.translatable("gui.trdm.texturepicker.animated"),
                        x + CELL_W - 18F, 16F, y + 3F, 8F, ED_PAPER);
            }
        }
        if (view.isEmpty()) {
            centred(gg, Component.translatable("gui.trdm.texturepicker.empty"), DESIGN_W / 2F, 240F, 11F,
                    ED_INK);
        }
    }

    private void drawPreview(final GuiGraphics gg, final TextureCatalog.Entry entry, final float x,
                             final float y) {
        final ResourceLocation location = ResourceLocation.tryParse(entry.id());
        final int[] region = location == null ? null : TextureCatalog.region(entry.id());
        if (location == null || region == null) {
            // 贴图坏了/读不到：用设计坐标的 rect 画品红黑格（不能直接喂屏幕坐标给 fill）
            missingThumb(gg, x + (CELL_W - PREVIEW) / 2F, y + 2F, PREVIEW, PREVIEW);
            return;
        }
        final float fit = Math.min(PREVIEW / region[2], PREVIEW / region[3]);
        final int drawW = Math.max(1, Math.round(region[2] * fit));
        final int drawH = Math.max(1, Math.round(region[3] * fit));
        final int drawX = Math.round(x + (CELL_W - drawW) / 2F);
        final int drawY = Math.round(y + 2F + (PREVIEW - drawH) / 2F);
        // gg.blit 认屏幕坐标，必须自己套一层设计坐标 → 屏幕的变换；
        // u/v 取 0，源区域取首帧；最后两个参数是整张纹理尺寸，不能传源区域尺寸
        final PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(originX + drawX * scale, originY + drawY * scale, 0F);
        pose.scale(scale, scale, 1F);
        gg.blit(location, 0, 0, drawW, drawH, 0, 0, region[2], region[3], region[0], region[1]);
        pose.popPose();
    }

    /** 品红/黑格占位（设计坐标版；{@link SignCanvas} 的那个吃屏幕坐标）。 */
    private void missingThumb(final GuiGraphics gg, final float x, final float y, final float w,
                              final float h) {
        final float cell = Math.max(2F, Math.min(w, h) / 4F);
        for (float row = 0F; row < h; row += cell) {
            for (float col = 0F; col < w; col += cell) {
                final boolean dark = ((int) (row / cell) + (int) (col / cell)) % 2 == 1;
                rect(gg, x + col, y + row, Math.min(cell, w - col), Math.min(cell, h - row),
                        dark ? 0xFFFF00FF : 0xFF000000);
            }
        }
    }

    private void renderFooter(final GuiGraphics gg, final float mx, final float my) {
        final boolean prevOn = page > 0;
        final boolean nextOn = page < pageCount() - 1;
        pageButton(gg, GRID_X, "gui.trdm.texturepicker.prev", prevOn, mx, my);
        pageButton(gg, GRID_X + PAGE_BTN_W + 4F, "gui.trdm.texturepicker.next", nextOn, mx, my);
        text(gg, Component.translatable("gui.trdm.texturepicker.page", page + 1, pageCount()),
                GRID_X + PAGE_BTN_W * 2F + 16F, FOOTER_Y + 7F, F_LABEL, ED_INK);
        centred(gg, Component.translatable("gui.trdm.texturepicker.hint"), DESIGN_W / 2F, FOOTER_Y + 7F,
                F_LABEL, ED_INK);
    }

    private void pageButton(final GuiGraphics gg, final float x, final String key, final boolean enabled,
                            final float mx, final float my) {
        final boolean hovered = enabled && hit(mx, my, x, FOOTER_Y, PAGE_BTN_W, PAGE_BTN_H);
        rect(gg, x, FOOTER_Y, PAGE_BTN_W, PAGE_BTN_H, enabled ? ED_PANEL : ED_PANEL_HEAD);
        if (hovered) {
            rect(gg, x + 1F, FOOTER_Y + 1F, PAGE_BTN_W - 2F, PAGE_BTN_H - 2F, ED_ROW_HOVER);
        }
        textCentred(gg, Component.translatable(key), x, PAGE_BTN_W, FOOTER_Y + 7F, F_LABEL,
                enabled ? ED_INK : ED_DISABLED);
    }

    // ===== 筛选弹层 =====

    private List<String> popupOptions() {
        return popup == Popup.NAMESPACE ? TextureCatalog.namespaces(all) : TextureCatalog.categories(all);
    }

    private float[] popupGeometry() {
        final float x = popup == Popup.NAMESPACE ? NS_X : CAT_X;
        final float w = Math.max(popup == Popup.NAMESPACE ? NS_W : CAT_W, 150F);
        final int rows = Math.min(popupOptions().size(), POPUP_ROWS);
        final float h = rows * POPUP_ROW + 4F;
        return new float[]{x, CHIP_Y + CHIP_H + 2F, w, h};
    }

    private void renderPopup(final GuiGraphics gg, final float mx, final float my) {
        if (popup == Popup.NONE) {
            return;
        }
        final List<String> options = popupOptions();
        final float[] geometry = popupGeometry();
        final float x = geometry[0];
        final float y = geometry[1];
        final float w = geometry[2];
        final float h = geometry[3];
        final float inner = h - 4F;
        final float total = options.size() * POPUP_ROW;
        popupScroll = Math.max(0F, Math.min(Math.max(0F, total - inner), popupScroll));
        rect(gg, x, y, w, h, ED_PANEL_HEAD);
        rect(gg, x + 1F, y + 1F, w - 2F, h - 2F, ED_PANEL);
        scissorOn(gg, x + 1F, y + 2F, w - 2F, inner);
        for (int index = 0; index < options.size(); index++) {
            final float rowY = y + 2F + index * POPUP_ROW - popupScroll;
            if (rowY + POPUP_ROW < y || rowY > y + h) {
                continue;
            }
            final String value = options.get(index);
            final boolean selected = value.equals(popup == Popup.NAMESPACE ? namespace : category);
            final boolean hovered = hit(mx, my, x + 1F, rowY, w - 2F, POPUP_ROW);
            if (selected || hovered) {
                rect(gg, x + 1F, rowY, w - 2F, POPUP_ROW, selected ? ED_ROW_SEL : ED_ROW_HOVER);
            }
            text(gg, Component.literal(display(value)), x + 6F, rowY + 4F, F_LABEL,
                    selected ? ED_PAPER : ED_INK);
        }
        scissorOff(gg);
        if (total > inner) {
            scrollbar(gg, x + w - 7F, y + 2F, inner, total, inner, popupScroll);
        }
    }

    private boolean clickPopup(final float mx, final float my) {
        final float[] geometry = popupGeometry();
        final float x = geometry[0];
        final float y = geometry[1];
        final float w = geometry[2];
        final float h = geometry[3];
        if (!hit(mx, my, x, y, w, h)) {
            popup = Popup.NONE;
            return false;
        }
        final List<String> options = popupOptions();
        final int index = (int) ((my - y - 2F + popupScroll) / POPUP_ROW);
        if (index >= 0 && index < options.size()) {
            if (popup == Popup.NAMESPACE) {
                namespace = options.get(index);
            } else {
                category = options.get(index);
            }
            page = 0;
            refresh();
        }
        popup = Popup.NONE;
        return true;
    }

    // ===== 输入 =====

    @Override
    protected boolean clickPage(final float mx, final float my) {
        if (popup != Popup.NONE) {
            // 点弹层内=选中，点弹层外=收起；两种情况都吃掉这次点击，别穿透到下面的格子
            clickPopup(mx, my);
            return true;
        }
        if (hit(mx, my, BACK_X, BTN_Y, BTN_W, BTN_H)) {
            onClose();
            return true;
        }
        if (hit(mx, my, INSERT_X, BTN_Y, BTN_W, BTN_H)) {
            if (selectedId != null) {
                confirm();
            }
            return true;
        }
        if (hit(mx, my, SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H)) {
            beginField(SEARCH_FIELD, SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H, query, 64, 10F, value -> {
                query = value;
                page = 0;
                refresh();
            });
            return true;
        }
        if (hit(mx, my, NS_X, CHIP_Y, NS_W, CHIP_H)) {
            popup = popup == Popup.NAMESPACE ? Popup.NONE : Popup.NAMESPACE;
            popupScroll = 0F;
            return true;
        }
        if (hit(mx, my, CAT_X, CHIP_Y, CAT_W, CHIP_H)) {
            popup = popup == Popup.CATEGORY ? Popup.NONE : Popup.CATEGORY;
            popupScroll = 0F;
            return true;
        }
        if (hit(mx, my, RECENT_X, CHIP_Y, RECENT_W, CHIP_H)) {
            recentOnly = !recentOnly;
            page = 0;
            refresh();
            return true;
        }
        if (hit(mx, my, GRID_X, FOOTER_Y, PAGE_BTN_W, PAGE_BTN_H)) {
            setPage(page - 1);
            return true;
        }
        if (hit(mx, my, GRID_X + PAGE_BTN_W + 4F, FOOTER_Y, PAGE_BTN_W, PAGE_BTN_H)) {
            setPage(page + 1);
            return true;
        }
        if (hit(mx, my, GRID_X, GRID_Y, GRID_W, GRID_H)) {
            clickCell(mx, my);
            return true;
        }
        return false;
    }

    private void clickCell(final float mx, final float my) {
        final int col = (int) ((mx - GRID_X) / (CELL_W + GAP));
        final int row = (int) ((my - GRID_Y) / (CELL_H + GAP));
        if (col < 0 || col >= COLS || row < 0 || row >= ROWS) {
            return;
        }
        final int index = page * PAGE_SIZE + row * COLS + col;
        if (index >= view.size()) {
            selectedId = null;
            return;
        }
        final TextureCatalog.Entry entry = view.get(index);
        final long now = System.currentTimeMillis();
        if (entry.id().equals(lastClickId) && now - lastClickAt <= DOUBLE_CLICK_MS) {
            selectedId = entry.id();
            confirm();
            return;
        }
        lastClickId = entry.id();
        lastClickAt = now;
        selectedId = entry.id();
    }

    private void confirm() {
        if (selectedId == null) {
            return;
        }
        final int[] region = TextureCatalog.region(selectedId);
        final Pick pick = region == null
                ? new Pick(selectedId, 16, 16)
                : new Pick(selectedId, region[2], region[3]);
        TextureCatalog.pushRecent(selectedId);
        if (onPick != null) {
            onPick.accept(pick);
        }
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean keyPressed(final int keyCode, final int scanCode, final int modifiers) {
        if (!isEditing()) {
            if (popup != Popup.NONE && keyCode == GLFW.GLFW_KEY_ESCAPE) {
                popup = Popup.NONE;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                onClose();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                confirm();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_PAGE_UP) {
                setPage(page - 1);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
                setPage(page + 1);
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(final double mouseX, final double mouseY, final double delta) {
        final float mx = designX(mouseX);
        final float my = designY(mouseY);
        if (popup != Popup.NONE) {
            final float[] geometry = popupGeometry();
            if (hit(mx, my, geometry[0], geometry[1], geometry[2], geometry[3])) {
                final float inner = geometry[3] - 4F;
                final float total = popupOptions().size() * POPUP_ROW;
                popupScroll = Math.max(0F, Math.min(Math.max(0F, total - inner),
                        popupScroll - (float) Math.signum(delta) * POPUP_ROW * 2F));
                return true;
            }
        }
        if (hit(mx, my, GRID_X, GRID_Y, GRID_W, GRID_H)) {
            setPage(page - (int) Math.signum(delta));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    // ===== 小工具 =====

    private String display(final String value) {
        return TextureCatalog.ALL.equals(value)
                ? Component.translatable("gui.trdm.texturepicker.all").getString()
                : value;
    }

    /** 按宽度截断，超出加省略号。 */
    private String fit(final String text, final float maxWidth, final float font) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String out = text;
        while (out.length() > 1 && textWidth(Component.literal(out), font) > maxWidth) {
            out = out.substring(0, out.length() - 1);
        }
        if (!out.equals(text)) {
            out = out.substring(0, Math.max(1, out.length() - 1)) + "…";
        }
        return out;
    }
}
