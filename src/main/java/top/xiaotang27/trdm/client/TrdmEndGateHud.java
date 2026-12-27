package top.xiaotang27.trdm.client;

import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.gui.GuiGraphics;

/** 端门拖动时的开度指示条：右侧竖条，填充高度随开度变化；仅拖动期间显示，尺寸单位为像素。 */
public final class TrdmEndGateHud {

    private static final int BAR_WIDTH = 26;
    private static final int BAR_HEIGHT = 192;
    private static final int FILL_WIDTH = 14;
    private static final int RIGHT_MARGIN = 90;

    private static final int COLOR_OUTLINE = 0xB0202429;
    private static final int COLOR_TRACK = 0xE8F2F4F8;
    private static final int COLOR_FILL = 0xFF48B0F7;

    private TrdmEndGateHud() {
    }

    public static void register() {
        HudRenderCallback.EVENT.register((GuiGraphics graphics, float tickDelta) -> render(graphics));
    }

    private static void render(GuiGraphics graphics) {
        final float progress = TrdmEndGateDrag.progress();
        if (progress < 0F) {
            return;
        }
        final int x = graphics.guiWidth() - RIGHT_MARGIN;
        final int y = (graphics.guiHeight() - BAR_HEIGHT) / 2;

        graphics.fill(x - 2, y - 2, x + BAR_WIDTH + 2, y + BAR_HEIGHT + 2, COLOR_OUTLINE);
        graphics.fill(x, y, x + BAR_WIDTH, y + BAR_HEIGHT, COLOR_TRACK);

        // 填充自槽底向上：高度 = 开度 × 槽高（上下各留 2px）
        final int inner = BAR_HEIGHT - 4;
        final int fillHeight = Math.round(inner * Math.max(0F, Math.min(1F, progress)));
        if (fillHeight <= 0) {
            return;
        }
        final int fillX = x + (BAR_WIDTH - FILL_WIDTH) / 2;
        final int bottom = y + BAR_HEIGHT - 2;
        graphics.fill(fillX, bottom - fillHeight, fillX + FILL_WIDTH, bottom, COLOR_FILL);
    }
}
