package top.xiaotang27.trdm.client;

import mtr.data.Platform;
import mtr.data.SavedRailBase;
import mtr.screen.PlatformScreen;
import mtr.screen.WidgetBetterCheckbox;
import mtr.screen.WidgetBetterTextField;
import mtr.screen.WidgetShorterSlider;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import top.xiaotang27.trdm.control.PlatformStopOffsets;
import top.xiaotang27.trdm.mixin.SavedRailScreenBaseAccessor;
import top.xiaotang27.trdm.net.StopOffsetNetwork;

/**
 * 在 MTR 的站台设置界面追加停车位置偏移控件：复选框常驻，勾选后显示滑动条（0.1 格一步）与精确输入框（0.01 格）。
 * 通过 Fabric {@code ScreenEvents} 扩展 {@link PlatformScreen}，不替换原界面。
 */
public final class PlatformStopOffsetUi {

    private static final int ROW_X = 20;
    private static final int CHECKBOX_Y = 158;
    private static final int SLIDER_Y = 182;
    private static final int INPUT_Y = 198;
    private static final int INPUT_WIDTH = 72;
    /** 滑动条总步数：0.1 格一步，范围 ±5 格。 */
    private static final int SLIDER_STEPS = 100;
    private static final int SLIDER_HALF = SLIDER_STEPS / 2;
    private static final int TEXT_COLOR = 0xFFE0E0E0;
    private static final int ERROR_COLOR = 0xFFFF6060;

    private static final Component ENABLE_TEXT = Component.translatable("gui.trdm.platform.stop_offset.enabled");
    private static final Component DISTANCE_TEXT = Component.translatable("gui.trdm.platform.stop_offset.distance");
    private static final Component EXACT_TEXT = Component.translatable("gui.trdm.platform.stop_offset.exact");
    private static final Component UNIT_TEXT = Component.translatable("gui.trdm.platform.stop_offset.unit");

    private final Screen screen;
    private final Platform platform;
    private final int textWidth;
    private final boolean initialEnabled;
    private final int initialOffsetHundredths;
    private boolean enabled;
    private int offsetHundredths;
    private WidgetBetterCheckbox checkbox;
    private WidgetShorterSlider slider;
    private WidgetBetterTextField input;
    private int sliderX;
    /** 防止滑动条与输入框互相回写。 */
    private boolean syncing;

    private PlatformStopOffsetUi(Screen screen, Platform platform, int textWidth) {
        this.screen = screen;
        this.platform = platform;
        this.textWidth = textWidth;
        final PlatformStopOffsets.Entry entry = PlatformStopOffsets.entry(platform.id);
        this.initialEnabled = entry != null && entry.enabled();
        this.initialOffsetHundredths = entry == null ? 0 : entry.offsetHundredths();
        this.enabled = this.initialEnabled;
        this.offsetHundredths = this.initialOffsetHundredths;
    }

    /** 注册后每次打开 MTR 站台设置界面都会自动追加控件。 */
    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!(screen instanceof PlatformScreen) || !(screen instanceof SavedRailScreenBaseAccessor accessor)) {
                return;
            }
            final SavedRailBase savedRail = accessor.trdm$savedRailBase();
            if (!(savedRail instanceof Platform platform)) {
                return;
            }
            // 连续运行模式（船 / 飞机）没有停站，不显示。
            if (platform.transportMode.continuousMovement) {
                return;
            }
            // 服务端未装 TRDM 时无法保存，不显示无效控件。
            if (!ClientPlayNetworking.canSend(StopOffsetNetwork.UPDATE)) {
                return;
            }
            new PlatformStopOffsetUi(screen, platform, accessor.trdm$textWidth()).install(client);
        });
    }

    private void install(Minecraft client) {
        final Font font = client.font;
        // 标签列沿用 MTR 的 textWidth，并须容下「偏移距离」以免压住滑动手柄。
        final int labelWidth = Math.max(this.textWidth, font.width(DISTANCE_TEXT) + 6);
        final int valueWidth = Math.max(
                font.width(Component.translatable("gui.trdm.platform.stop_offset.forward", "5.00")),
                font.width(Component.translatable("gui.trdm.platform.stop_offset.backward", "5.00"))) + 8;
        this.sliderX = ROW_X + labelWidth;
        final int sliderWidth = Math.max(40, this.screen.width - labelWidth - ROW_X * 2 - valueWidth);

        this.checkbox = new WidgetBetterCheckbox(ROW_X, CHECKBOX_Y, this.screen.width - ROW_X * 2, 20,
                ENABLE_TEXT, checked -> {
                    this.setControlsVisible(checked);
                    if (checked) {
                        this.resetInputText();
                    }
                });
        this.checkbox.setChecked(this.enabled);

        this.slider = new OffsetSlider(this.sliderX, sliderWidth);
        this.slider.setHeight(10);
        this.slider.setWidth(sliderWidth);
        this.slider.setY(SLIDER_Y);

        this.input = new WidgetBetterTextField("[^-\\d.]", "0.00", 8);
        this.input.setWidth(INPUT_WIDTH);
        this.input.setX(this.sliderX);
        this.input.setY(INPUT_Y);
        this.input.setResponder(this::onInputChanged);

        this.syncing = true;
        this.slider.setValue(sliderStep(this.offsetHundredths));
        this.input.setValue(formatHundredths(this.offsetHundredths));
        this.syncing = false;
        this.input.setTextColor(TEXT_COLOR);
        this.setControlsVisible(this.enabled);

        Screens.getButtons(this.screen).add(this.checkbox);
        Screens.getButtons(this.screen).add(this.slider);
        Screens.getButtons(this.screen).add(this.input);

        ScreenEvents.afterRender(this.screen).register(
                (renderedScreen, guiGraphics, mouseX, mouseY, tickDelta) -> this.render(guiGraphics, font));
        ScreenEvents.afterTick(this.screen).register(renderedScreen -> this.input.tick());
        ScreenEvents.remove(this.screen).register(removedScreen -> this.saveIfChanged());
    }

    private void setControlsVisible(boolean visible) {
        this.enabled = visible;
        if (this.slider != null) {
            this.slider.visible = visible;
            this.slider.active = visible;
        }
        if (this.input != null) {
            this.input.visible = visible;
            this.input.active = visible;
            if (!visible && this.input.isFocused()) {
                this.input.setFocused(false);
                this.screen.setFocused(null);
            }
        }
    }

    private void resetInputText() {
        this.syncing = true;
        this.input.setValue(formatHundredths(this.offsetHundredths));
        this.syncing = false;
        this.input.setTextColor(TEXT_COLOR);
    }

    private void render(GuiGraphics guiGraphics, Font font) {
        if (!this.enabled) {
            return;
        }
        guiGraphics.drawString(font, DISTANCE_TEXT, ROW_X, SLIDER_Y + 6, 0xFFFFFFFF);
        guiGraphics.drawString(font, valueText(this.offsetHundredths),
                this.sliderX + this.slider.getWidth() + 6, SLIDER_Y + 6, 0xFFFFFFFF);
        guiGraphics.drawString(font, EXACT_TEXT, ROW_X, INPUT_Y + 6, 0xFFFFFFFF);
        guiGraphics.drawString(font, UNIT_TEXT, this.input.getX() + this.input.getWidth() + 6,
                INPUT_Y + 6, 0xFF9E9E9E);
    }

    private void onInputChanged(String text) {
        if (this.syncing) {
            return;
        }
        final String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            this.input.setTextColor(TEXT_COLOR);
            return;
        }
        final double value;
        try {
            value = Double.parseDouble(trimmed);
        } catch (NumberFormatException exception) {
            this.input.setTextColor(ERROR_COLOR);
            return;
        }
        if (!Double.isFinite(value)
                || value < -PlatformStopOffsets.MAX_OFFSET_BLOCKS
                || value > PlatformStopOffsets.MAX_OFFSET_BLOCKS) {
            this.input.setTextColor(ERROR_COLOR);
            return;
        }
        this.offsetHundredths = (int) Math.round(value * 100.0);
        this.input.setTextColor(TEXT_COLOR);
        this.syncing = true;
        this.slider.setValue(sliderStep(this.offsetHundredths));
        this.syncing = false;
    }

    private void saveIfChanged() {
        final boolean enabled = this.checkbox == null ? this.enabled : this.checkbox.selected();
        if (enabled == this.initialEnabled && this.offsetHundredths == this.initialOffsetHundredths) {
            return;
        }
        StopOffsetClientNetwork.sendUpdate(this.platform.id, enabled, this.offsetHundredths);
    }

    private static int sliderStep(int offsetHundredths) {
        final int step = (int) Math.round(offsetHundredths / 10.0) + SLIDER_HALF;
        return Math.max(0, Math.min(SLIDER_STEPS, step));
    }

    private static Component valueText(int offsetHundredths) {
        if (offsetHundredths > 0) {
            return Component.translatable("gui.trdm.platform.stop_offset.forward",
                    formatHundredths(offsetHundredths));
        }
        if (offsetHundredths < 0) {
            return Component.translatable("gui.trdm.platform.stop_offset.backward",
                    formatHundredths(-offsetHundredths));
        }
        return Component.translatable("gui.trdm.platform.stop_offset.none");
    }

    /** 235 → "2.35"，230 → "2.3"，200 → "2"，5 → "0.05"。 */
    private static String formatHundredths(int offsetHundredths) {
        final int absolute = Math.abs(offsetHundredths);
        final int fraction = absolute % 100;
        final String sign = offsetHundredths < 0 ? "-" : "";
        if (fraction == 0) {
            return sign + (absolute / 100);
        }
        if (fraction % 10 == 0) {
            return sign + (absolute / 100) + "." + (fraction / 10);
        }
        return sign + (absolute / 100) + "." + (fraction < 10 ? "0" + fraction : Integer.toString(fraction));
    }

    /** 拖动时同步输入框；applyValue 由 MTR 滑动条内部调用。 */
    private final class OffsetSlider extends WidgetShorterSlider {

        private OffsetSlider(int x, int width) {
            super(x, width, SLIDER_STEPS, value -> "", null);
        }

        @Override
        protected void applyValue() {
            if (syncing) {
                return;
            }
            offsetHundredths = (getIntValue() - SLIDER_HALF) * 10;
            syncing = true;
            input.setValue(formatHundredths(offsetHundredths));
            syncing = false;
            input.setTextColor(TEXT_COLOR);
        }
    }
}
