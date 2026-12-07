package top.xiaotang27.trdm.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/** 把当前设计写到 {@code trdm_signs/<名字>.json}。 */
public class SignExportScreen extends TrdmScreenBase {

    private static final int PANEL = 0xFFD9D9D9;
    private static final int PANEL_HEAD = 0xFF878787;
    private static final int ROW = 0xFFAFAFAF;
    private static final int ROW_HOVER = 0xFFC2C2C2;
    private static final int FIELD = 0xFF9E9E9E;
    private static final int INK = 0xFF000000;
    private static final int PAPER = 0xFFFFFFFF;
    private static final int DISABLED = 0xFF8A8A8A;
    private static final int WARN = 0xFFFF3B30;

    private static final float F_TITLE = 25F;
    private static final float F_BTN = 17F;
    private static final float F_LABEL = 9F;
    private static final float TITLE_X = 45F;
    private static final float TITLE_Y = 22F;
    private static final float PANEL_X = 220F;
    private static final float PANEL_Y = 140F;
    private static final float PANEL_W = 520F;
    private static final float PANEL_H = 200F;
    private static final float FIELD_X = 250F;
    private static final float FIELD_Y = 205F;
    private static final float FIELD_W = 460F;
    private static final float FIELD_H = 22F;
    private static final float SAVE_X = 380F;
    private static final float CANCEL_X = 500F;
    private static final float BTN_Y = 300F;
    private static final float BTN_W = 104F;
    private static final float BTN_H = 30F;

    private static final Object NAME_FIELD = new Object();

    private final String json;
    private final Consumer<String> onExported;
    private String name;
    private String error;

    public SignExportScreen(final Screen parent, final String json, final Consumer<String> onExported) {
        super(parent, Component.translatable("gui.trdm.signfile.export.title"));
        this.json = json;
        this.onExported = onExported;
        this.name = SignDesignFiles.defaultName();
    }

    @Override
    protected void onInit() {
        themeFieldBg = FIELD;
        themeFieldBorder = 0xFF6E6E6E;
        themeFieldText = INK;
        themeFieldFocus = PAPER;
        beginField(NAME_FIELD, FIELD_X, FIELD_Y, FIELD_W, FIELD_H, name, 48, F_BTN,
                value -> name = value);
    }

    @Override
    protected String[] pages() {
        return null;
    }

    @Override
    protected void renderPage(final GuiGraphics gg, final float mx, final float my) {
        rect(gg, 0, 0, DESIGN_W, DESIGN_H, 0xFF171717);
        text(gg, Component.translatable("gui.trdm.signfile.export.title"), TITLE_X, TITLE_Y, F_TITLE, PAPER);
        rect(gg, PANEL_X, PANEL_Y, PANEL_W, PANEL_H, PANEL_HEAD);
        rect(gg, PANEL_X + 1F, PANEL_Y + 1F, PANEL_W - 2F, PANEL_H - 2F, PANEL);
        text(gg, Component.translatable("gui.trdm.signfile.file_name"), PANEL_X + 30F, PANEL_Y + 42F,
                F_LABEL, INK);
        field(gg, NAME_FIELD, FIELD_X, FIELD_Y, FIELD_W, FIELD_H, F_BTN, name);
        text(gg, Component.translatable("gui.trdm.signfile.save_to",
                "trdm_signs/" + SignDesignFiles.sanitize(editingValue() == null ? name : editingValue())),
                PANEL_X + 30F, PANEL_Y + 100F, F_LABEL, DISABLED);
        if (error != null) {
            text(gg, Component.literal(error), PANEL_X + 30F, PANEL_Y + 120F, F_LABEL, WARN);
        }
        button(gg, SAVE_X, BTN_Y, BTN_W, BTN_H, "gui.trdm.signfile.export", true, mx, my);
        button(gg, CANCEL_X, BTN_Y, BTN_W, BTN_H, "gui.trdm.signfile.cancel", true, mx, my);
    }

    private void button(final GuiGraphics gg, final float x, final float y, final float w, final float h,
                        final String key, final boolean enabled, final float mx, final float my) {
        final boolean hovered = enabled && hit(mx, my, x, y, w, h);
        rect(gg, x, y, w, h, enabled ? (hovered ? ROW_HOVER : ROW) : ROW);
        textCentred(gg, Component.translatable(key), x, w, y + (h - F_BTN) / 2F - 1F, F_BTN,
                enabled ? INK : DISABLED);
    }

    @Override
    protected boolean clickPage(final float mx, final float my) {
        if (hit(mx, my, FIELD_X, FIELD_Y, FIELD_W, FIELD_H)) {
            beginField(NAME_FIELD, FIELD_X, FIELD_Y, FIELD_W, FIELD_H,
                    editingValue() == null ? name : editingValue(), 48, F_BTN, value -> name = value);
            return true;
        }
        if (hit(mx, my, SAVE_X, BTN_Y, BTN_W, BTN_H)) {
            export();
            return true;
        }
        if (hit(mx, my, CANCEL_X, BTN_Y, BTN_W, BTN_H)) {
            onClose();
            return true;
        }
        return false;
    }

    private void export() {
        endField(true);
        final String raw = editingValue() == null ? name : editingValue();
        if (raw == null || raw.trim().isEmpty()) {
            error = Component.translatable("gui.trdm.signfile.empty_name").getString();
            return;
        }
        try {
            final java.nio.file.Path path = SignDesignFiles.write(raw, json);
            onExported.accept(path.getFileName().toString());
            onClose();
        } catch (final Exception e) {
            error = Component.translatable("gui.trdm.signfile.error").getString() + ": " + e.getMessage();
        }
    }
}
