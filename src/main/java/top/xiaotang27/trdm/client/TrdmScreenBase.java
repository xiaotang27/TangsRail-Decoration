package top.xiaotang27.trdm.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.function.Consumer;

/** TRDM 界面基类：960×540 设计坐标（最小缩放 0.5）、左侧栏目栏、页脚版本号及公共控件。 */
public abstract class TrdmScreenBase extends Screen {

    // 设计坐标
    protected static final float DESIGN_W = 960F;
    protected static final float DESIGN_H = 540F;
    private static final float MIN_SCALE = 0.5F;

    protected static final float SIDEBAR_W = 34F;
    protected static final float SIDEBAR_BTN_H = 26F;
    protected static final float CONTENT_X = 57F;
    protected static final float CONTENT_RIGHT = DESIGN_W - CONTENT_X;
    protected static final float CONTENT_W = CONTENT_RIGHT - CONTENT_X;
    protected static final float ROW_HEIGHT = 34F;

    protected static final float TITLE_Y = 22F;
    protected static final float SUB_Y = 56F;
    protected static final float SUB_LINE = 15F;
    protected static final float SECTION_Y = 100F;
    protected static final float FOOTER_Y = 512F;

    // 配色
    protected static final int COLOR_SIDEBAR = 0x99000000;
    protected static final int COLOR_ACTIVE = 0xFF0A7A1E;
    protected static final int COLOR_INACTIVE = 0x40000000;
    protected static final int COLOR_BORDER = 0xFF9A9A9A;
    protected static final int COLOR_TEXT = 0xFFFFFFFF;
    protected static final int COLOR_SUB = 0xFFD8D8D8;
    protected static final int COLOR_WARN = 0xFFFFB27A;
    protected static final int COLOR_TOGGLE_ON = 0xFF0A7A1E;
    protected static final int COLOR_TOGGLE_OFF = 0xFFB0B0B0;
    protected static final int COLOR_ROW = 0x33FFFFFF;
    protected static final int COLOR_ROW_HOVER = 0x66FFFFFF;
    protected static final int COLOR_ROW_SELECTED = 0xFF0A7A1E;
    protected static final int COLOR_FIELD_BG = 0xFF161616;
    protected static final int COLOR_FIELD_BORDER = 0xFF8A8A8A;
    protected static final int COLOR_FIELD_FOCUS = 0xFFFFFFFF;

    // 字号（设计 px）
    protected static final float FONT_TITLE = 24F;
    protected static final float FONT_SECTION = 17F;
    protected static final float FONT_BODY = 15F;
    protected static final float FONT_ROW = 13F;
    protected static final float FONT_SUB = 10F;
    protected static final float FONT_TINY = 9F;
    protected static final float FONT_FOOTER = 9F;

    private final Screen parentScreen;
    protected float scale = 1F;
    protected float originX;
    protected float originY;

    // 单行输入框
    private Object fieldId;
    private String fieldValue = "";
    private int fieldCursor;
    private int fieldMax = 256;
    private float fieldDesignFont = FONT_BODY;
    private float fieldX;
    private float fieldY;
    private float fieldW;
    private float fieldH;
    private float fieldScroll;
    private int scissorDepth;
    private Consumer<String> fieldCommit;

    protected int themeFieldBg = COLOR_FIELD_BG;
    protected int themeFieldBorder = COLOR_FIELD_BORDER;
    protected int themeFieldText = COLOR_TEXT;
    protected int themeFieldFocus = COLOR_FIELD_FOCUS;

    protected TrdmScreenBase(Screen parent, Component title) {
        super(title);
        this.parentScreen = parent;
    }

    protected String[] pages() {
        return null;
    }

    protected int currentPage() {
        return 0;
    }

    /** 绘制当前页（设计坐标）。 */
    protected abstract void renderPage(GuiGraphics guiGraphics, float mouseDesignX, float mouseDesignY);

    protected boolean clickPage(float mx, float my) {
        return false;
    }

    @Override
    protected void init() {
        final float fit = Math.min(width / DESIGN_W, height / DESIGN_H);
        scale = Math.max(MIN_SCALE, fit);
        originX = (width - DESIGN_W * scale) / 2F;
        originY = (height - DESIGN_H * scale) / 2F;
        fieldId = null;
        fieldCommit = null;
        onInit();
    }

    protected void onInit() {
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(guiGraphics);
        scissorDepth = 0;
        final float mx = designX(mouseX);
        final float my = designY(mouseY);

        final String[] pages = pages();
        if (pages != null) {
            rect(guiGraphics, 0, 0, SIDEBAR_W, DESIGN_H, COLOR_SIDEBAR);
            for (int index = 0; index < pages.length; index++) {
                final float top = 8F + index * (SIDEBAR_BTN_H + 2F);
                final boolean active = index == currentPage();
                final boolean hovered = mx >= 0 && mx < SIDEBAR_W && my >= top && my < top + SIDEBAR_BTN_H;
                button(guiGraphics, 0, top, SIDEBAR_W, SIDEBAR_BTN_H, active, hovered);
            }
        }

        renderPage(guiGraphics, mx, my);
        text(guiGraphics, Component.translatable("gui.trdm.config.footer", versionString()),
                CONTENT_X, FOOTER_Y, FONT_FOOTER, COLOR_SUB);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            final float mx = designX(mouseX);
            final float my = designY(mouseY);
            if (fieldId != null) {
                if (hit(mx, my, fieldX, fieldY, fieldW, fieldH)) {
                    return true;
                }
                endField(true);
            }
            if (clickPage(mx, my)) {
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (fieldId != null) {
            if (codePoint >= ' ' && codePoint != 0xA7 && fieldValue.length() < fieldMax) {
                fieldValue = fieldValue.substring(0, fieldCursor) + codePoint + fieldValue.substring(fieldCursor);
                fieldCursor++;
            }
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (fieldId == null) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        switch (keyCode) {
            case 259 -> {
                if (fieldCursor > 0) {
                    fieldValue = fieldValue.substring(0, fieldCursor - 1) + fieldValue.substring(fieldCursor);
                    fieldCursor--;
                }
            }
            case 261 -> {
                if (fieldCursor < fieldValue.length()) {
                    fieldValue = fieldValue.substring(0, fieldCursor) + fieldValue.substring(fieldCursor + 1);
                }
            }
            case 263 -> fieldCursor = Math.max(0, fieldCursor - 1);
            case 262 -> fieldCursor = Math.min(fieldValue.length(), fieldCursor + 1);
            case 268 -> fieldCursor = 0;
            case 269 -> fieldCursor = fieldValue.length();
            case 257, 335 -> endField(true);
            case 256 -> endField(false);
            default -> {
                // 输入中吞掉其它键，避免触发游戏动作
            }
        }
        return true;
    }

    @Override
    public void onClose() {
        net.minecraft.client.Minecraft.getInstance().setScreen(parentScreen);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // 设计坐标换算

    protected float designX(double mouseX) {
        return (float) ((mouseX - originX) / scale);
    }

    protected float designY(double mouseY) {
        return (float) ((mouseY - originY) / scale);
    }

    protected static boolean hit(float mx, float my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    protected void rect(GuiGraphics guiGraphics, float x, float y, float w, float h, int color) {
        guiGraphics.fill(Math.round(originX + x * scale), Math.round(originY + y * scale),
                Math.round(originX + (x + w) * scale), Math.round(originY + (y + h) * scale), color);
    }

    protected void scissorOn(GuiGraphics guiGraphics, float x, float y, float w, float h) {
        if (scissorDepth++ == 0) {
            guiGraphics.enableScissor(Math.round(originX + x * scale), Math.round(originY + y * scale),
                    Math.round(originX + (x + w) * scale), Math.round(originY + (y + h) * scale));
        }
    }

    protected void scissorOff(GuiGraphics guiGraphics) {
        if (scissorDepth > 0 && --scissorDepth == 0) {
            guiGraphics.disableScissor();
        }
    }

    // 公共控件

    protected void button(GuiGraphics guiGraphics, float x, float y, float w, float h, boolean active, boolean hovered) {
        rect(guiGraphics, x, y, w, h, COLOR_BORDER);
        rect(guiGraphics, x + 1F, y + 1F, w - 2F, h - 2F,
                active ? COLOR_ACTIVE : (hovered ? COLOR_ROW_HOVER : COLOR_INACTIVE));
    }

    protected void buttonText(GuiGraphics guiGraphics, float x, float y, float w, float h, Component label,
                              boolean active, boolean hovered, float designFont) {
        button(guiGraphics, x, y, w, h, active, hovered);
        textCentred(guiGraphics, label, x, w, y + (h - designFont) / 2F - 1F, designFont, COLOR_TEXT);
    }

    protected static final float TOGGLE_W = 44F;
    protected static final float TOGGLE_H = 24F;

    protected void toggle(GuiGraphics guiGraphics, float x, float y, boolean on) {
        rect(guiGraphics, x, y, TOGGLE_W, TOGGLE_H, on ? COLOR_TOGGLE_ON : COLOR_TOGGLE_OFF);
        rect(guiGraphics, x + (on ? TOGGLE_W - 22F : 2F), y + 2F, 20F, TOGGLE_H - 4F, 0xFFF2F2F2);
    }

    protected void checkbox(GuiGraphics guiGraphics, float x, float y, boolean on) {
        rect(guiGraphics, x, y, 14F, 14F, on ? COLOR_TOGGLE_ON : COLOR_FIELD_BORDER);
        if (on) {
            rect(guiGraphics, x + 3F, y + 6F, 3F, 3F, 0xFFFFFFFF);
            rect(guiGraphics, x + 5F, y + 8F, 7F, 3F, 0xFFFFFFFF);
        }
    }

    /** 绘制列表行，返回行顶部 y。 */
    protected float listRow(GuiGraphics guiGraphics, int index, float listTop, boolean selected, boolean hovered) {
        final float top = listTop + index * ROW_HEIGHT;
        rect(guiGraphics, CONTENT_X, top, CONTENT_W, ROW_HEIGHT - 1F,
                selected ? COLOR_ROW_SELECTED : (hovered ? COLOR_ROW_HOVER : COLOR_ROW));
        return top;
    }

    protected void row(GuiGraphics guiGraphics, float x, float y, float w, float h, boolean selected, boolean hovered) {
        rect(guiGraphics, x, y, w, h, selected ? COLOR_ROW_SELECTED : (hovered ? COLOR_ROW_HOVER : COLOR_ROW));
    }

    protected void scrollbar(GuiGraphics guiGraphics, float x, float y, float h, float total, float view,
                             float scroll) {
        if (total <= view) {
            return;
        }
        rect(guiGraphics, x, y, 4F, h, 0x40FFFFFF);
        final float thumb = Math.max(24F, h * view / total);
        final float max = total - view;
        final float thumbY = y + (h - thumb) * (max <= 0F ? 0F : Math.min(1F, scroll / max));
        rect(guiGraphics, x, thumbY, 4F, thumb, 0xC8FFFFFF);
    }

    protected void section(GuiGraphics guiGraphics, String key, float y) {
        text(guiGraphics, Component.translatable(key), CONTENT_X, y, FONT_SECTION, COLOR_TEXT);
    }

    /** 页面标题过长时等比缩小，避免压到右上角按钮。 */
    protected void title(GuiGraphics guiGraphics, Component label) {
        final float limit = CONTENT_W * 0.55F;
        float designPx = FONT_TITLE;
        final float measured = textWidth(label, designPx);
        if (measured > limit) {
            designPx = designPx * limit / measured;
        }
        text(guiGraphics, label, CONTENT_X, TITLE_Y, designPx, COLOR_TEXT);
    }

    protected void section(GuiGraphics guiGraphics, Component label, float y) {
        text(guiGraphics, label, CONTENT_X, y, FONT_SECTION, COLOR_TEXT);
    }

    protected void hint(GuiGraphics guiGraphics, Component component, float x, float y) {
        text(guiGraphics, component, x, y, FONT_SUB, COLOR_SUB);
    }

    protected void hint(GuiGraphics guiGraphics, String key, float x, float y) {
        hint(guiGraphics, Component.translatable(key), x, y);
    }

    protected void text(GuiGraphics guiGraphics, Component component, float x, float y, float designPx, int color) {
        final float textScale = designPx * scale / 8F;
        final PoseStack pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(originX + x * scale, originY + y * scale, 0F);
        pose.scale(textScale, textScale, 1F);
        guiGraphics.drawString(font, component, 0, 0, color, false);
        pose.popPose();
    }

    protected float textWidth(Component component, float designPx) {
        return font.width(component) * designPx / 8F;
    }

    protected void textRight(GuiGraphics guiGraphics, Component component, float right, float y, float designPx,
                             int color) {
        text(guiGraphics, component, right - textWidth(component, designPx), y, designPx, color);
    }

    protected void textCentred(GuiGraphics guiGraphics, Component component, float left, float w, float y,
                               float designPx, int color) {
        text(guiGraphics, component, left + (w - textWidth(component, designPx)) / 2F, y, designPx, color);
    }

    protected void centred(GuiGraphics guiGraphics, Component component, float centreX, float y, float designPx,
                           int color) {
        text(guiGraphics, component, centreX - textWidth(component, designPx) / 2F, y, designPx, color);
    }

    /** 自动换行并居中，返回实际行数。 */
    protected int centredWrapped(GuiGraphics guiGraphics, Component component, float centreX, float y,
                                 float maxWidth, float designPx, int color, float lineHeight) {
        final int maxGuiWidth = Math.max(1, Math.round(maxWidth * 8F / designPx));
        final List<FormattedCharSequence> lines = font.split(component, maxGuiWidth);
        final float textScale = designPx * scale / 8F;
        for (int index = 0; index < lines.size(); index++) {
            final FormattedCharSequence line = lines.get(index);
            final float lineX = centreX - font.width(line) * designPx / 16F;
            final PoseStack pose = guiGraphics.pose();
            pose.pushPose();
            pose.translate(originX + lineX * scale, originY + (y + index * lineHeight) * scale, 0F);
            pose.scale(textScale, textScale, 1F);
            guiGraphics.drawString(font, line, 0, 0, color, false);
            pose.popPose();
        }
        return lines.size();
    }

    protected void image(GuiGraphics guiGraphics, ResourceLocation texture, float x, float y, float w, float h) {
        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(originX + x * scale, originY + y * scale, 0F);
        guiGraphics.pose().scale(scale, scale, 1F);
        guiGraphics.blit(texture, 0, 0, 0F, 0F, Math.round(w), Math.round(h), Math.round(w), Math.round(h));
        guiGraphics.pose().popPose();
    }

    protected String versionString() {
        return FabricLoader.getInstance().getModContainer("trdm")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("?");
    }

    // 单行输入框

    protected boolean isEditing() {
        return fieldId != null;
    }

    protected boolean fieldActive(Object id) {
        return fieldId != null && fieldId.equals(id);
    }

    /** 编辑中的实时文本；未编辑时为 null。 */
    protected String editingValue() {
        return fieldId == null ? null : fieldValue;
    }

    /** 激活输入框；{@code onCommit} 仅在提交时回调，Esc 取消不回调。 */
    protected void beginField(Object id, float x, float y, float w, float h, String initial, int maxLength,
                              float designFont, Consumer<String> onCommit) {
        fieldId = id;
        fieldValue = initial == null ? "" : initial;
        fieldCursor = fieldValue.length();
        fieldMax = Math.max(1, maxLength);
        fieldDesignFont = designFont;
        fieldX = x;
        fieldY = y;
        fieldW = w;
        fieldH = h;
        fieldScroll = 0F;
        fieldCommit = onCommit;
    }

    /** 结束输入：{@code commit} 为 true 时提交，否则丢弃。 */
    protected void endField(boolean commit) {
        if (fieldId == null) {
            return;
        }
        final Consumer<String> callback = fieldCommit;
        final String value = fieldValue;
        fieldId = null;
        fieldCommit = null;
        fieldScroll = 0F;
        if (commit && callback != null) {
            callback.accept(value);
        }
    }

    /** 画输入框；{@code value} 为未编辑时的显示值。 */
    protected void field(GuiGraphics guiGraphics, Object id, float x, float y, float w, float h, float designFont,
                         String value) {
        final boolean active = fieldActive(id);
        rect(guiGraphics, x, y, w, h, active ? themeFieldFocus : themeFieldBorder);
        rect(guiGraphics, x + 1F, y + 1F, w - 2F, h - 2F, themeFieldBg);
        final float pad = 9F;
        final float textY = y + (h - designFont) / 2F - 1F;
        final String shown = active ? fieldValue : (value == null ? "" : value);
        if (!active) {
            scissorOn(guiGraphics, x + 2F, y + 2F, w - 4F, h - 4F);
            text(guiGraphics, Component.literal(shown), x + pad, textY, designFont, themeFieldText);
            scissorOff(guiGraphics);
            return;
        }
        final float cursorX = textWidth(Component.literal(fieldValue.substring(0, Math.min(fieldCursor,
                fieldValue.length()))), designFont);
        final float inner = w - pad * 2F;
        fieldScroll = Math.max(0F, Math.min(fieldScroll, Math.max(0F, cursorX - inner + 6F)));
        if (cursorX - fieldScroll > inner) {
            fieldScroll = cursorX - inner;
        }
        if (cursorX < fieldScroll) {
            fieldScroll = cursorX;
        }
        scissorOn(guiGraphics, x + 2F, y + 2F, w - 4F, h - 4F);
        text(guiGraphics, Component.literal(shown), x + pad - fieldScroll, textY, designFont, themeFieldText);
        rect(guiGraphics, x + pad - fieldScroll + cursorX, y + h / 2F - designFont * 0.55F, 2F, designFont * 1.1F,
                0xFFFFFFFF);
        scissorOff(guiGraphics);
    }
}
