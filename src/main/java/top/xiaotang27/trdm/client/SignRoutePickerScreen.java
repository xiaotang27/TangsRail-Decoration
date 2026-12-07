package top.xiaotang27.trdm.client;

import mtr.client.ClientData;
import mtr.data.Route;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import top.xiaotang27.trdm.board.SignColor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 从游戏内已有的 MTR 线路里选一条，给线路徽章用。 */
public class SignRoutePickerScreen extends TrdmScreenBase {

    public record Option(int color, String name) {
        public String chinese() {
            final String[] parts = name.split("\\|", 2);
            return parts[0].trim();
        }

        public String english() {
            if (!name.contains("|")) {
                return "";
            }
            final String[] parts = name.split("\\|");
            final StringBuilder builder = new StringBuilder();
            for (int index = 1; index < parts.length; index++) {
                final String part = parts[index].trim();
                if (!part.isEmpty()) {
                    if (builder.length() > 0) {
                        builder.append(' ');
                    }
                    builder.append(part);
                }
            }
            return builder.toString();
        }
    }

    private static final int PANEL = 0xFFD9D9D9;
    private static final int PANEL_HEAD = 0xFF878787;
    private static final int ROW = 0xFFAFAFAF;
    private static final int ROW_HOVER = 0xFFC2C2C2;
    private static final int ROW_SEL = 0xFF7F7F7F;
    private static final int INK = 0xFF000000;
    private static final int PAPER = 0xFFFFFFFF;
    private static final int DISABLED = 0xFF8A8A8A;

    private static final float F_TITLE = 25F;
    private static final float F_BTN = 17F;
    private static final float F_LABEL = 9F;

    private static final float LIST_X = 180F;
    private static final float LIST_Y = 81F;
    private static final float LIST_W = 600F;
    private static final float LIST_H = 330F;
    private static final float HEAD_H = 15F;
    private static final float ROW_H = 26F;
    private static final float BTN_Y = 440F;
    private static final float BTN_W = 100F;
    private static final float BTN_H = 30F;

    private final Consumer<Option> onPick;
    private List<Option> options = List.of();
    private Option selected;
    private float scroll;
    private long lastClickAt;
    private Option lastClick;

    public SignRoutePickerScreen(final Screen parent, final Consumer<Option> onPick) {
        super(parent, Component.translatable("gui.trdm.routepicker.title"));
        this.onPick = onPick;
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
        final Map<String, Option> unique = new LinkedHashMap<>();
        try {
            final List<Route> routes = new ArrayList<>(ClientData.ROUTES);
            routes.sort(Comparator.comparing(route -> route.name == null ? "" : route.name));
            for (final Route route : routes) {
                if (route.name == null || route.name.isBlank()) {
                    continue;
                }
                final Option option = new Option(route.color | 0xFF000000, route.name);
                unique.putIfAbsent(option.color() + "|" + option.name(), option);
            }
        } catch (final Exception ignored) {
            // MTR 数据还没同步时保持空列表
        }
        options = new ArrayList<>(unique.values());
        if (selected != null && options.stream().noneMatch(option -> option.equals(selected))) {
            selected = null;
        }
        if (selected == null && !options.isEmpty()) {
            selected = options.get(0);
        }
    }

    @Override
    protected String[] pages() {
        return null;
    }

    @Override
    protected void renderPage(final GuiGraphics gg, final float mx, final float my) {
        rect(gg, 0, 0, DESIGN_W, DESIGN_H, 0xFF171717);
        text(gg, Component.translatable("gui.trdm.routepicker.title"), 45F, 22F, F_TITLE, PAPER);
        button(gg, 676F, 21F, 104F, 30F, "gui.trdm.routepicker.refresh", true, mx, my);

        rect(gg, LIST_X, LIST_Y, LIST_W, LIST_H, PANEL_HEAD);
        rect(gg, LIST_X + 1F, LIST_Y + 1F, LIST_W - 2F, LIST_H - 2F, PANEL);
        rect(gg, LIST_X + 3F, LIST_Y + 3F, LIST_W - 6F, HEAD_H - 2F, PANEL_HEAD);
        text(gg, Component.translatable("gui.trdm.routepicker.route"), LIST_X + 38F, LIST_Y + 4F, F_LABEL,
                PAPER);
        textRight(gg, Component.translatable("gui.trdm.routepicker.color"), LIST_X + LIST_W - 10F,
                LIST_Y + 4F, F_LABEL, PAPER);

        final float top = LIST_Y + HEAD_H + 2F;
        final float visible = LIST_H - HEAD_H - 4F;
        scissorOn(gg, LIST_X + 3F, top, LIST_W - 12F, visible);
        for (int index = 0; index < options.size(); index++) {
            final Option option = options.get(index);
            final float rowY = top + index * ROW_H - scroll;
            if (rowY + ROW_H < top || rowY > top + visible) {
                continue;
            }
            final boolean selectedRow = option.equals(selected);
            final boolean hovered = hit(mx, my, LIST_X + 4F, rowY, LIST_W - 16F, ROW_H - 2F);
            rect(gg, LIST_X + 4F, rowY, LIST_W - 16F, ROW_H - 2F,
                    selectedRow ? ROW_SEL : (hovered ? ROW_HOVER : ROW));
            final int ink = selectedRow ? PAPER : INK;
            rect(gg, LIST_X + 8F, rowY + 4F, 18F, 18F, option.color());
            text(gg, Component.literal(option.chinese()), LIST_X + 32F, rowY + 7F, F_LABEL, ink);
            text(gg, Component.literal(option.english()), LIST_X + 250F, rowY + 7F, F_LABEL,
                    selectedRow ? PAPER : DISABLED);
            textRight(gg, Component.literal(SignColor.formatRgb(option.color())), LIST_X + LIST_W - 12F,
                    rowY + 7F, F_LABEL, ink);
        }
        scissorOff(gg);
        scrollbar(gg, LIST_X + LIST_W - 5F, top, visible, options.size() * ROW_H, visible, scroll);
        if (options.isEmpty()) {
            textCentred(gg, Component.translatable("gui.trdm.routepicker.empty"), LIST_X, LIST_W,
                    LIST_Y + LIST_H / 2F, F_LABEL, INK);
        }

        button(gg, 380F, BTN_Y, BTN_W, BTN_H, "gui.trdm.routepicker.confirm", selected != null, mx, my);
        button(gg, 490F, BTN_Y, BTN_W, BTN_H, "gui.trdm.routepicker.clear", true, mx, my);
        button(gg, 600F, BTN_Y, BTN_W, BTN_H, "gui.trdm.routepicker.cancel", true, mx, my);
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
        if (hit(mx, my, 676F, 21F, 104F, 30F)) {
            refresh();
            return true;
        }
        if (hit(mx, my, 380F, BTN_Y, BTN_W, BTN_H)) {
            if (selected != null) {
                onPick.accept(selected);
                onClose();
            }
            return true;
        }
        if (hit(mx, my, 490F, BTN_Y, BTN_W, BTN_H)) {
            onPick.accept(null);
            onClose();
            return true;
        }
        if (hit(mx, my, 600F, BTN_Y, BTN_W, BTN_H)) {
            onClose();
            return true;
        }
        final float top = LIST_Y + HEAD_H + 2F;
        if (hit(mx, my, LIST_X + 4F, top, LIST_W - 16F, LIST_H - HEAD_H - 4F)) {
            final int index = (int) ((my - top + scroll) / ROW_H);
            if (index < 0 || index >= options.size()) {
                return true;
            }
            final Option option = options.get(index);
            final long now = System.currentTimeMillis();
            if (option.equals(lastClick) && now - lastClickAt < 400L) {
                onPick.accept(option);
                onClose();
            } else {
                selected = option;
            }
            lastClick = option;
            lastClickAt = now;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(final double mouseX, final double mouseY, final double delta) {
        final float mx = designX(mouseX);
        final float my = designY(mouseY);
        if (hit(mx, my, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            final float visible = LIST_H - HEAD_H - 4F;
            final float max = Math.max(0F, options.size() * ROW_H - visible);
            scroll = Math.max(0F, Math.min(max, scroll - (float) delta * ROW_H));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }
}
