package top.xiaotang27.trdm.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import top.xiaotang27.trdm.board.SignDocument;

import java.util.List;
import java.util.function.Consumer;

/** 从 {@code trdm_signs/*.json} 导入设计；列表按最近修改时间排序。 */
public class SignImportScreen extends TrdmScreenBase {

    private static final int PANEL = 0xFFD9D9D9;
    private static final int PANEL_HEAD = 0xFF878787;
    private static final int ROW = 0xFFAFAFAF;
    private static final int ROW_HOVER = 0xFFC2C2C2;
    private static final int ROW_SEL = 0xFF7F7F7F;
    private static final int INK = 0xFF000000;
    private static final int PAPER = 0xFFFFFFFF;
    private static final int DISABLED = 0xFF8A8A8A;
    private static final int WARN = 0xFFFF3B30;

    private static final float TITLE_X = 45F;
    private static final float TITLE_Y = 22F;
    private static final float F_TITLE = 25F;
    private static final float F_BTN = 17F;
    private static final float F_LABEL = 9F;

    private static final float BTN_Y = 21F;
    private static final float BTN_W = 104F;
    private static final float BTN_H = 30F;
    private static final float REFRESH_X = 560F;
    private static final float FOLDER_X = 668F;

    private static final float LIST_X = 45F;
    private static final float LIST_Y = 81F;
    private static final float LIST_W = 868F;
    private static final float LIST_H = 330F;
    private static final float HEAD_H = 15F;
    private static final float ROW_H = 24F;
    private static final float FOOTER_Y = 430F;
    private static final float IMPORT_X = 697F;
    private static final float CANCEL_X = 821F;

    private final Consumer<SignDocument> onImport;
    private List<SignDesignFiles.Entry> entries = List.of();
    private String selectedName;
    private float scroll;
    private String error;
    private long lastClickAt;
    private String lastClickName;

    public SignImportScreen(final Screen parent, final Consumer<SignDocument> onImport) {
        super(parent, Component.translatable("gui.trdm.signfile.import.title"));
        this.onImport = onImport;
    }

    @Override
    protected void onInit() {
        themeFieldBg = ROW;
        themeFieldBorder = 0xFF6E6E6E;
        themeFieldText = INK;
        themeFieldFocus = PAPER;
        refresh();
    }

    private void refresh() {
        entries = SignDesignFiles.recent();
        if (selectedName != null && entries.stream().noneMatch(entry -> entry.name().equals(selectedName))) {
            selectedName = null;
        }
        if (selectedName == null && !entries.isEmpty()) {
            selectedName = entries.get(0).name();
        }
        final float visible = LIST_H - HEAD_H - 4F;
        scroll = Math.max(0F, Math.min(Math.max(0F, entries.size() * ROW_H - visible), scroll));
    }

    @Override
    protected String[] pages() {
        return null;
    }

    @Override
    protected void renderPage(final GuiGraphics gg, final float mx, final float my) {
        rect(gg, 0, 0, DESIGN_W, DESIGN_H, 0xFF171717);
        text(gg, Component.translatable("gui.trdm.signfile.import.title"), TITLE_X, TITLE_Y, F_TITLE, PAPER);
        button(gg, REFRESH_X, BTN_Y, BTN_W, BTN_H, "gui.trdm.signfile.refresh", true, mx, my);
        button(gg, FOLDER_X, BTN_Y, BTN_W, BTN_H, "gui.trdm.signfile.open_folder", true, mx, my);

        rect(gg, LIST_X, LIST_Y, LIST_W, LIST_H, PANEL_HEAD);
        rect(gg, LIST_X + 1F, LIST_Y + 1F, LIST_W - 2F, LIST_H - 2F, PANEL);
        rect(gg, LIST_X + 3F, LIST_Y + 3F, LIST_W - 6F, HEAD_H - 2F, PANEL_HEAD);
        text(gg, Component.translatable("gui.trdm.signfile.name"), LIST_X + 8F, LIST_Y + 4F, F_LABEL, PAPER);
        text(gg, Component.translatable("gui.trdm.signfile.modified"), LIST_X + 520F, LIST_Y + 4F, F_LABEL,
                PAPER);
        textRight(gg, Component.translatable("gui.trdm.signfile.size"), LIST_X + LIST_W - 10F,
                LIST_Y + 4F, F_LABEL, PAPER);

        final float top = LIST_Y + HEAD_H + 2F;
        final float visible = LIST_H - HEAD_H - 4F;
        scissorOn(gg, LIST_X + 3F, top, LIST_W - 12F, visible);
        for (int index = 0; index < entries.size(); index++) {
            final SignDesignFiles.Entry entry = entries.get(index);
            final float rowY = top + index * ROW_H - scroll;
            if (rowY + ROW_H < top || rowY > top + visible) {
                continue;
            }
            final boolean selected = entry.name().equals(selectedName);
            final boolean hovered = hit(mx, my, LIST_X + 4F, rowY, LIST_W - 16F, ROW_H - 2F);
            rect(gg, LIST_X + 4F, rowY, LIST_W - 16F, ROW_H - 2F,
                    selected ? ROW_SEL : (hovered ? ROW_HOVER : ROW));
            final int ink = selected ? PAPER : INK;
            text(gg, ellipsis(entry.name(), 480F), LIST_X + 9F, rowY + 7F, F_LABEL, ink);
            text(gg, Component.literal(entry.time()), LIST_X + 520F, rowY + 7F, F_LABEL, ink);
            textRight(gg, Component.literal(formatSize(entry.size())), LIST_X + LIST_W - 12F, rowY + 7F,
                    F_LABEL, ink);
        }
        scissorOff(gg);
        scrollbar(gg, LIST_X + LIST_W - 5F, top, visible, entries.size() * ROW_H, visible, scroll);
        if (entries.isEmpty()) {
            textCentred(gg, Component.translatable("gui.trdm.signfile.empty"), LIST_X, LIST_W,
                    LIST_Y + LIST_H / 2F, F_LABEL, INK);
        }

        if (error != null) {
            text(gg, Component.literal(error), LIST_X, FOOTER_Y - 10F, F_LABEL, WARN);
        }
        button(gg, IMPORT_X, FOOTER_Y, BTN_W, BTN_H, "gui.trdm.signfile.import", selectedName != null,
                mx, my);
        button(gg, CANCEL_X, FOOTER_Y, BTN_W, BTN_H, "gui.trdm.signfile.cancel", true, mx, my);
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
        if (hit(mx, my, REFRESH_X, BTN_Y, BTN_W, BTN_H)) {
            refresh();
            return true;
        }
        if (hit(mx, my, FOLDER_X, BTN_Y, BTN_W, BTN_H)) {
            try {
                net.minecraft.Util.getPlatform().openFile(SignDesignFiles.directory().toFile());
            } catch (final Exception ignored) {
            }
            return true;
        }
        if (hit(mx, my, IMPORT_X, FOOTER_Y, BTN_W, BTN_H)) {
            importSelected();
            return true;
        }
        if (hit(mx, my, CANCEL_X, FOOTER_Y, BTN_W, BTN_H)) {
            onClose();
            return true;
        }
        final float top = LIST_Y + HEAD_H + 2F;
        if (hit(mx, my, LIST_X + 4F, top, LIST_W - 16F, LIST_H - HEAD_H - 4F)) {
            final int index = (int) ((my - top + scroll) / ROW_H);
            if (index < 0 || index >= entries.size()) {
                return true;
            }
            final String name = entries.get(index).name();
            final long now = System.currentTimeMillis();
            if (name.equals(lastClickName) && now - lastClickAt < 400L) {
                selectedName = name;
                importSelected();
            } else {
                selectedName = name;
                error = null;
            }
            lastClickName = name;
            lastClickAt = now;
            return true;
        }
        return false;
    }

    private void importSelected() {
        final SignDesignFiles.Entry entry = entries.stream()
                .filter(item -> item.name().equals(selectedName)).findFirst().orElse(null);
        if (entry == null) {
            error = Component.translatable("gui.trdm.signfile.no_selection").getString();
            return;
        }
        try {
            if (entry.size() > 64 * 1024L) {
                error = Component.translatable("gui.trdm.signfile.too_large").getString();
                return;
            }
            final SignDocument doc = SignDocument.parse(SignDesignFiles.read(entry.path()));
            if (doc == null) {
                error = Component.translatable("gui.trdm.signfile.invalid").getString();
                return;
            }
            if (!doc.isWithinSizeLimit()) {
                error = Component.translatable("gui.trdm.signfile.too_large").getString();
                return;
            }
            doc.sanitize();
            onImport.accept(doc);
            onClose();
        } catch (final Exception e) {
            error = Component.translatable("gui.trdm.signfile.error").getString() + ": " + e.getMessage();
        }
    }

    @Override
    public boolean mouseScrolled(final double mouseX, final double mouseY, final double delta) {
        final float mx = designX(mouseX);
        final float my = designY(mouseY);
        if (hit(mx, my, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            final float visible = LIST_H - HEAD_H - 4F;
            final float max = Math.max(0F, entries.size() * ROW_H - visible);
            scroll = Math.max(0F, Math.min(max, scroll - (float) delta * ROW_H));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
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

    private static String formatSize(final long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0D);
    }
}
