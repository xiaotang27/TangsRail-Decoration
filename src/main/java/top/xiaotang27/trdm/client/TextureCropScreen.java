package top.xiaotang27.trdm.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import top.xiaotang27.trdm.board.SignCanvas;

import java.util.function.Consumer;

/**
 * 贴图源区域框选（v1.5）：在贴图上拖一个矩形，确认后只改元素的 u/v/sw/sh。
 *
 * <p>坐标全部是**贴图像素**；动图只画第一帧、也只允许框第一帧（与 v1 的渲染一致）。
 * 取消 / Esc 不改文档；编辑器自己负责快照与撤销。
 */
public class TextureCropScreen extends TrdmScreenBase {

    /** 框选结果，单位是贴图像素。 */
    public record Region(int u, int v, int sw, int sh) {
    }

    // ===== 浅色主题（与贴图浏览器 / 编辑器一致）=====
    private static final int PANEL = 0xFFD9D9D9;
    private static final int PANEL_HEAD = 0xFF878787;
    private static final int ROW = 0xFFAFAFAF;
    private static final int ROW_HOVER = 0xFFC2C2C2;
    private static final int FIELD_BORDER = 0xFF6E6E6E;
    private static final int INK = 0xFF000000;
    private static final int PAPER = 0xFFFFFFFF;
    private static final int DISABLED = 0xFF8A8A8A;
    private static final int WARN = 0xFFFF3B30;
    private static final int SELECTION = 0xFF0A7A1E;
    private static final int CHECKER_A = 0xFFB8B8B8;
    private static final int CHECKER_B = 0xFF9E9E9E;

    private static final float TITLE_X = 45F;
    private static final float TITLE_Y = 22F;
    private static final float F_TITLE = 25F;
    private static final float F_LABEL = 9F;
    private static final float F_HEAD = 9F;

    private static final float BTN_Y = 21F;
    private static final float BTN_W = 104F;
    private static final float BTN_H = 30F;
    private static final float WHOLE_X = 560F;
    private static final float CANCEL_X = 668F;
    private static final float CONFIRM_X = 776F;

    private static final float STAGE_X = 45F;
    private static final float STAGE_Y = 81F;
    private static final float STAGE_W = 600F;
    private static final float STAGE_H = 360F;
    private static final float STAGE_PAD = 12F;

    private static final float INFO_X = 657F;
    private static final float INFO_Y = 81F;
    private static final float INFO_W = 256F;
    private static final float INFO_H = 360F;
    private static final float INFO_PAD = 10F;

    private final String src;
    private final Consumer<Region> onConfirm;
    private final ResourceLocation location;

    /** 可用源区域（动图＝第一帧）；缺图时为 0。 */
    private int sourceW;
    private int sourceH;
    /** 整张纹理尺寸（用于提示 / blit 的 textureWidth/Height）。 */
    private int fullW;
    private int fullH;
    private boolean available;

    private int u;
    private int v;
    private int sw;
    private int sh;

    private boolean dragging;
    private boolean dragMoved;
    private int dragStartU;
    private int dragStartV;

    public TextureCropScreen(final net.minecraft.client.gui.screens.Screen parent, final String src,
                             final int u, final int v, final int sw, final int sh,
                             final Consumer<Region> onConfirm) {
        super(parent, Component.translatable("gui.trdm.crop.title"));
        this.src = src;
        this.onConfirm = onConfirm;
        this.location = SignCanvas.resolveTexture(src);
        final int[] region = TextureCatalog.region(src);
        if (location != null && region != null) {
            this.available = true;
            this.fullW = region[0];
            this.fullH = region[1];
            this.sourceW = region[2];
            this.sourceH = region[3];
            this.u = clamp(u, 0, Math.max(0, sourceW - 1));
            this.v = clamp(v, 0, Math.max(0, sourceH - 1));
            this.sw = clamp(sw, 1, Math.max(1, sourceW - this.u));
            this.sh = clamp(sh, 1, Math.max(1, sourceH - this.v));
        }
    }

    @Override
    protected void onInit() {
        themeFieldBg = ROW;
        themeFieldBorder = FIELD_BORDER;
        themeFieldText = INK;
        themeFieldFocus = PAPER;
    }

    @Override
    protected String[] pages() {
        return null;
    }

    // ===== 布局 =====

    /** 当前整数/浮点显示倍率；贴图按这个倍率画进舞台。 */
    private float zoom() {
        if (!available) {
            return 1F;
        }
        final float maxW = STAGE_W - STAGE_PAD * 2F;
        final float maxH = STAGE_H - STAGE_PAD * 2F;
        return Math.min(16F, Math.min(maxW / sourceW, maxH / sourceH));
    }

    private float displayW() {
        return sourceW * zoom();
    }

    private float displayH() {
        return sourceH * zoom();
    }

    private float displayX() {
        return STAGE_X + (STAGE_W - displayW()) / 2F;
    }

    private float displayY() {
        return STAGE_Y + (STAGE_H - displayH()) / 2F;
    }

    private float textureToDesignX(final float texX) {
        return displayX() + texX * zoom();
    }

    private float textureToDesignY(final float texY) {
        return displayY() + texY * zoom();
    }

    // ===== 渲染 =====

    @Override
    protected void renderPage(final GuiGraphics gg, final float mx, final float my) {
        rect(gg, 0, 0, DESIGN_W, DESIGN_H, 0xFF171717);
        text(gg, Component.translatable("gui.trdm.crop.title"), TITLE_X, TITLE_Y, F_TITLE, PAPER);
        renderButton(gg, WHOLE_X, BTN_Y, BTN_W, BTN_H, "gui.trdm.crop.whole", available, mx, my);
        renderButton(gg, CANCEL_X, BTN_Y, BTN_W, BTN_H, "gui.trdm.crop.cancel", true, mx, my);
        renderButton(gg, CONFIRM_X, BTN_Y, BTN_W, BTN_H, "gui.trdm.crop.confirm", available, mx, my);

        // 舞台
        rect(gg, STAGE_X, STAGE_Y, STAGE_W, STAGE_H, PANEL_HEAD);
        rect(gg, STAGE_X + 1F, STAGE_Y + 1F, STAGE_W - 2F, STAGE_H - 2F, PANEL);

        if (!available) {
            textCentred(gg, Component.translatable("gui.trdm.crop.missing"), STAGE_X, STAGE_W,
                    STAGE_Y + STAGE_H / 2F - 5F, F_LABEL, WARN);
            renderInfo(gg);
            return;
        }

        renderTexture(gg);
        renderSelection(gg);
        renderInfo(gg);
    }

    private void renderButton(final GuiGraphics gg, final float x, final float y, final float w, final float h,
                              final String key, final boolean enabled, final float mx, final float my) {
        final boolean hovered = enabled && hit(mx, my, x, y, w, h);
        rect(gg, x, y, w, h, enabled ? (hovered ? ROW_HOVER : ROW) : ROW);
        textCentred(gg, Component.translatable(key), x, w, y + (h - 17F) / 2F - 1F, 17F,
                enabled ? INK : DISABLED);
    }

    /** 棋盘格 + 贴图（只画可用区域；动图不会把帧条画出来）。 */
    private void renderTexture(final GuiGraphics gg) {
        final float x = displayX();
        final float y = displayY();
        final float w = displayW();
        final float h = displayH();
        // 棋盘格（8 设计 px 一格，随显示尺寸变化会自动缩放密度）
        final float cell = 8F;
        for (float cy = 0F; cy < h; cy += cell) {
            for (float cx = 0F; cx < w; cx += cell) {
                final boolean dark = ((int) (cx / cell) + (int) (cy / cell)) % 2 == 1;
                rect(gg, x + cx, y + cy, Math.min(cell, w - cx), Math.min(cell, h - cy),
                        dark ? CHECKER_B : CHECKER_A);
            }
        }
        scissorOn(gg, x, y, w, h);
        final PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(originX + x * scale, originY + y * scale, 0F);
        pose.scale(zoom() * scale, zoom() * scale, 1F);
        // 只取可用源区域（动图第一帧），uv 起点为 0
        gg.setColor(1F, 1F, 1F, 1F);
        gg.blit(location, 0, 0, sourceW, sourceH, 0, 0, sourceW, sourceH, fullW, fullH);
        gg.setColor(1F, 1F, 1F, 1F);
        pose.popPose();
        gg.flush();
        scissorOff(gg);
    }

    private void renderSelection(final GuiGraphics gg) {
        final float x = textureToDesignX(u);
        final float y = textureToDesignY(v);
        final float w = sw * zoom();
        final float h = sh * zoom();
        final float dx = displayX();
        final float dy = displayY();
        final float dw = displayW();
        final float dh = displayH();
        // 选区外压暗
        rect(gg, dx, dy, dw, y - dy, 0x80000000);
        rect(gg, dx, y + h, dw, dy + dh - (y + h), 0x80000000);
        rect(gg, dx, y, x - dx, h, 0x80000000);
        rect(gg, x + w, y, dx + dw - (x + w), h, 0x80000000);
        // 选区边框 + 四角
        rect(gg, x, y, w, 1F, SELECTION);
        rect(gg, x, y + h - 1F, w, 1F, SELECTION);
        rect(gg, x, y, 1F, h, SELECTION);
        rect(gg, x + w - 1F, y, 1F, h, SELECTION);
        for (final float[] corner : new float[][]{{x, y}, {x + w, y}, {x, y + h}, {x + w, y + h}}) {
            rect(gg, corner[0] - 2F, corner[1] - 2F, 5F, 5F, 0xFF000000);
            rect(gg, corner[0] - 1F, corner[1] - 1F, 3F, 3F, PAPER);
        }
        // 放大时画像素网格，方便对到 GUI 精灵的格子上
        if (zoom() >= 4F) {
            for (int px = 0; px <= sourceW; px++) {
                rect(gg, textureToDesignX(px), dy, 1F, dh, 0x22000000);
            }
            for (int py = 0; py <= sourceH; py++) {
                rect(gg, dx, textureToDesignY(py), dw, 1F, 0x22000000);
            }
        }
    }

    private void renderInfo(final GuiGraphics gg) {
        rect(gg, INFO_X, INFO_Y, INFO_W, INFO_H, PANEL_HEAD);
        rect(gg, INFO_X + 1F, INFO_Y + 1F, INFO_W - 2F, INFO_H - 2F, PANEL);
        rect(gg, INFO_X + 3F, INFO_Y + 3F, INFO_W - 6F, 13F, PANEL_HEAD);
        text(gg, Component.translatable("gui.trdm.crop.source"), INFO_X + 7F, INFO_Y + 5F, F_HEAD, PAPER);

        float y = INFO_Y + 24F;
        text(gg, ellipsis(src, INFO_W - INFO_PAD * 2F), INFO_X + INFO_PAD, y, F_LABEL, INK);
        y += 18F;
        if (available) {
            text(gg, Component.translatable("gui.trdm.crop.full_size", fullW, fullH),
                    INFO_X + INFO_PAD, y, F_LABEL, INK);
            y += 14F;
            text(gg, Component.translatable("gui.trdm.crop.usable_size", sourceW, sourceH),
                    INFO_X + INFO_PAD, y, F_LABEL, INK);
            y += 22F;
            text(gg, Component.translatable("gui.trdm.crop.region", u, v, sw, sh),
                    INFO_X + INFO_PAD, y, F_LABEL, INK);
            y += 24F;
            text(gg, Component.translatable("gui.trdm.crop.hint"), INFO_X + INFO_PAD, y, F_LABEL, DISABLED);
            y += 14F;
            if (TextureCatalog.isAnimated(src)) {
                text(gg, Component.translatable("gui.trdm.crop.animated"), INFO_X + INFO_PAD, y, F_LABEL,
                        DISABLED);
            }
        } else {
            text(gg, Component.translatable("gui.trdm.crop.missing_hint"), INFO_X + INFO_PAD, y, F_LABEL,
                    DISABLED);
        }
    }

    private Component ellipsis(final String value, final float maxWidth) {
        if (textWidth(Component.literal(value), F_LABEL) <= maxWidth) {
            return Component.literal(value);
        }
        String text = value;
        while (!text.isEmpty() && textWidth(Component.literal(text + "…"), F_LABEL) > maxWidth) {
            text = text.substring(0, text.length() - 1);
        }
        return Component.literal(text + "…");
    }

    // ===== 点击 / 拖拽 =====

    @Override
    protected boolean clickPage(final float mx, final float my) {
        if (hit(mx, my, WHOLE_X, BTN_Y, BTN_W, BTN_H)) {
            if (available) {
                u = 0;
                v = 0;
                sw = sourceW;
                sh = sourceH;
            }
            return true;
        }
        if (hit(mx, my, CANCEL_X, BTN_Y, BTN_W, BTN_H)) {
            onClose();
            return true;
        }
        if (hit(mx, my, CONFIRM_X, BTN_Y, BTN_W, BTN_H)) {
            if (available) {
                onConfirm.accept(new Region(u, v, sw, sh));
                onClose();
            }
            return true;
        }
        if (available && hit(mx, my, displayX(), displayY(), displayW(), displayH())) {
            // 先不重置选区：单击只看不动，拖起来才重新框
            dragging = true;
            dragMoved = false;
            dragStartU = pixelX(mx);
            dragStartV = pixelY(my);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(final double mouseX, final double mouseY, final int button, final double dragX,
                                final double dragY) {
        if (!dragging) {
            return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        dragMoved = true;
        final int curX = pixelX(designX(mouseX));
        final int curY = pixelY(designY(mouseY));
        u = Math.min(dragStartU, curX);
        v = Math.min(dragStartV, curY);
        sw = Math.abs(curX - dragStartU) + 1;
        sh = Math.abs(curY - dragStartV) + 1;
        clampRegion();
        return true;
    }

    @Override
    public boolean mouseReleased(final double mouseX, final double mouseY, final int button) {
        if (dragging) {
            dragging = false;
            if (dragMoved) {
                clampRegion();
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    /** 设计坐标 → 贴图像素（0..source-1）。 */
    private int pixelX(final float designX) {
        return clamp((int) Math.floor((designX - displayX()) / zoom()), 0, Math.max(0, sourceW - 1));
    }

    private int pixelY(final float designY) {
        return clamp((int) Math.floor((designY - displayY()) / zoom()), 0, Math.max(0, sourceH - 1));
    }

    private void clampRegion() {
        u = clamp(u, 0, Math.max(0, sourceW - 1));
        v = clamp(v, 0, Math.max(0, sourceH - 1));
        sw = clamp(sw, 1, Math.max(1, sourceW - u));
        sh = clamp(sh, 1, Math.max(1, sourceH - v));
    }

    private static int clamp(final int value, final int min, final int max) {
        return value < min ? min : Math.min(value, max);
    }
}
