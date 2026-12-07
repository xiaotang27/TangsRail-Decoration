package top.xiaotang27.trdm.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import top.xiaotang27.trdm.board.SignArrange;
import top.xiaotang27.trdm.board.SignCanvas;
import top.xiaotang27.trdm.board.SignColor;
import top.xiaotang27.trdm.board.SignDocument;
import top.xiaotang27.trdm.board.SignElement;
import top.xiaotang27.trdm.board.SignFormat;
import top.xiaotang27.trdm.board.SignLayout;
import top.xiaotang27.trdm.board.SignTextCaret;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;

/**
 * 立式信息牌文本编辑器（刷子右键打开），960×540 设计坐标，浅色主题。
 * 布局与字段规格见 docs_fordev/standing-info-board-ui-plan.md（下称「UI 方案」）。
 *
 * <p>M2/M3：顶栏 / 三栏 / 画布 / 选择拖拽缩放 / 文本与矩形属性 / 撤销 / 保存取消。
 * <p>M4：贴图元素 + 贴图浏览器 {@link TexturePickerScreen}，三个入口分别是图层末行
 * 「插入贴图素材」、属性面板「换图…」和工具条贴图菜单（浏览 / 最近插入）。
 *
 * <p>保存通过构造器注入的 {@link SaveHandler} 下发：方块与网络包属 M1 范围，
 * 本界面不依赖任何尚不存在的方块类。
 *
 * <p>撤销分两类（UI 方案 §5.3 / 主规划 §7.4）：一次性改动（改属性、增删元素）在**改动前**
 * 立刻 {@link #snapshotUndo()}；连续改动（拖动、缩放、多行输入）用 {@link #pendingSnapshot}
 * 存开始前快照，松手或失焦才 {@link #commitPending()} 入栈，避免每帧一条。
 */
public class StandingInfoBoardScreen extends TrdmScreenBase {

    /** 保存回调（M1 接线到 C2S 包）。 */
    public interface SaveHandler {
        void save(BlockPos pos, int rev, String json);
    }

    // ===== 浅色主题（UI 方案 §3）=====
    /**
     * 编辑器背景：和 TRDM 其他界面同一档半透明度（0x99 alpha，约 60% 黑）。
     * 底下的世界会通过基类 renderBackground 的模糊/压暗透出来；面板和画布仍保持不透明，
     * 避免浅色文字压在世界画面上看不清。
     */
    private static final int ED_BG = 0xFF171717;
    private static final int ED_PANEL = 0xFFD9D9D9;
    private static final int ED_PANEL_HEAD = 0xFF878787;
    private static final int ED_ROW = 0xFFAFAFAF;
    private static final int ED_ROW_SEL = 0xFF7F7F7F;
    private static final int ED_ROW_HOVER = 0xFFC2C2C2;
    private static final int ED_FIELD = 0xFF9E9E9E;
    private static final int ED_FIELD_BORDER = 0xFF6E6E6E;
    private static final int ED_INK = 0xFF000000;
    private static final int ED_PAPER = 0xFFFFFFFF;
    private static final int ED_DISABLED = 0xFF8A8A8A;
    private static final int ED_WARN = 0xFFFF3B30;
    private static final int ED_SCRIM = 0xA0000000;
    private static final int ED_CHECKER = 0xFFB8B8B8;
    /** 勾选框选中：深黑灰纯色（不用浅灰，避免和未选中/悬停混在一起）。 */
    private static final int ED_CHECK_ON = 0xFF2B2B2B;
    private static final int ED_CHECK_BORDER = 0xFF0F0F0F;

    // ===== 字号（设计 px）=====
    private static final float F_TITLE = 25F;
    private static final float F_MENU = 17F;
    private static final float F_HEAD = 9F;
    private static final float F_LABEL = 9F;

    // ===== 顶栏（UI 方案 §2）=====
    private static final float TITLE_X = 45F;
    private static final float TITLE_Y2 = 22F;
    private static final float MENU_Y = 30F;
    private static final float MENU_H = 20F;
    private static final float MENU_W = 34F;
    private static final float[] MENU_X = {194F, 257F, 320F};
    private static final float BTN_Y = 21F;
    private static final float BTN_W = 108F;
    private static final float BTN_H = 30F;
    private static final float[] BTN_X = {573F, 697F, 821F};

    // ===== 左栏 =====
    private static final float COL_L_X = 39F;
    private static final float COL_L_W = 143F;
    private static final float COL_TOP = 81F;
    private static final float COL_BOTTOM = 478F;
    /** 画布设置面板（设计给 38 高放不下两行内容，按 UI 方案 §4 扩到 56）。 */
    private static final float CANVAS_SET_H = 56F;
    private static final float BG_ROW_Y = 99F;
    private static final float VIEW_OPT_ROW_Y = 115F;
    /** 图层面板：顶部下移到 143，底部仍与设计一致（478）。 */
    private static final float LAYER_Y = 143F;
    private static final float LAYER_H = COL_BOTTOM - LAYER_Y;
    private static final float LAYER_HEAD_H = 13F;
    private static final float LAYER_ROW_Y0 = LAYER_Y + LAYER_HEAD_H + 3F;
    private static final float LAYER_ROW_H = 17F;
    private static final float LAYER_ROW_FILL = 15F;
    private static final float LAYER_BOTTOM = COL_BOTTOM - 3F;
    /** 色块字段几何。 */
    private static final float SWATCH_W = 42F;
    private static final float SWATCH_H = 13F;
    private static final float SWATCH_X = 138F;
    private static final float CHECK_SIZE = 7F;
    private static final String BG_PROP = "bg";

    // ===== 底部工具条（须在画布常量之前：MAX_VIEW_H 依赖 TOOLBAR_Y）=====
    private static final float TOOLBAR_Y = 448F;
    private static final float TOOLBAR_X = 400F;
    private static final float TOOLBAR_W = 164F;
    private static final float TOOLBAR_H = 29F;
    private static final int TOOL_SLOTS = 4;
    private static final float TOOL_SLOT_W = TOOLBAR_W / TOOL_SLOTS;

    // ===== 画布（UI 方案 §2：按模型 90×64 比例，整数缩放居中）=====
    /** 画布板水平中心（左栏右缘 182 与右栏左缘 780 的中点）。 */
    private static final float BOARD_CX = 481F;
    private static final float BOARD_HEAD_H = 17F;
    private static final float CANVAS_Y = COL_TOP + BOARD_HEAD_H;
    /** 可用视口：宽受左右栏夹持，高受工具条上沿限制。 */
    private static final float MAX_VIEW_W = 598F;
    private static final float MAX_VIEW_H = TOOLBAR_Y - CANVAS_Y;
    private static final int[] ZOOMS = {3, 4, 5, 6, 8};
    private static final int DEFAULT_ZOOM_INDEX = 2;

    // ===== 下拉菜单 =====
    private static final float MENU_ITEM_H = 16F;
    private static final float MENU_MIN_W = 92F;

    // ===== 取色弹层（v1：16 色 + hex）=====
    private static final float PICK_W = 102F;
    private static final float PICK_H = 118F;
    private static final float PICK_PAD = 6F;
    private static final float PICK_CELL = 20F;
    private static final float PICK_STEP = 23F;
    private static final int PICK_COLS = 4;
    private static final String HEX_FIELD = "picker:hex";

    // ===== 多行文本框 =====
    private static final float BOX_FONT = 9F;
    private static final float BOX_LINE_H = 10F;
    private static final float BOX_PAD = 3F;
    private static final float BOX_W = 136F;
    private static final int DOUBLE_CLICK_MS = 550;

    // ===== 撤销（UI 方案 §5.3 / 主规划 §7.4）=====
    private static final int UNDO_DEPTH = 50;

    private enum Tool {
        SELECT, SHAPE, TEXT, IMAGE
    }

    private enum Menu {
        FILE, EDIT, HELP, SHAPE, TEXT, IMAGE
    }

    /** 拖拽状态。 */
    private enum Drag {
        NONE, MOVE, RESIZE, ROTATE, PAN, MARQUEE
    }

    /** 系统剪贴板里信息牌元素的标记前缀，避免把随便一段文本当元素解析。 */
    private static final String CLIP_PREFIX = "trdm-sign-clip:";
    /** 整份设计的剪贴板前缀（复制设计 / 粘贴设计，可跨牌）。 */
    private static final String DESIGN_PREFIX = "trdm-sign-doc:";

    // ===== 实例状态 =====
    private final BlockPos targetPos;
    private final int rev;
    private final SaveHandler saveHandler;
    /** 本地副本；改动只改它（主规划 §7.5）。 */
    private final SignDocument doc;

    /** 主选中元素（属性面板、多行框和手柄都以它为准）。 */
    private String selectedId;
    /** 多选集合，包含 {@link #selectedId}；顺序＝加选顺序。 */
    private final LinkedHashSet<String> selection = new LinkedHashSet<>();
    private Tool tool = Tool.SELECT;
    private Menu openMenu;
    private int zoomIndex = DEFAULT_ZOOM_INDEX;
    private float scrollX;
    private float scrollY;
    private float layerScroll;
    /** 图层拖拽排序的瞬时状态（长按拖动左侧图层行）。 */
    private String layerDragId;
    private float layerDragMouseY;
    private boolean layerDragActive;
    private boolean layerDragChanged;
    private float propScroll;
    private boolean gridOn = true;
    private boolean snapOn = true;
    /** 按住空格：画布拖动改成平移。 */
    private boolean spaceDown;
    private boolean dirty;
    private boolean confirmClose;

    private final Deque<String> undoStack = new ArrayDeque<>();
    private final Deque<String> redoStack = new ArrayDeque<>();
    /** 连续改动的开始前快照，松手或失焦才入栈。 */
    private String pendingSnapshot;

    private Drag drag = Drag.NONE;
    private SignCanvas.Handle dragHandle;
    private float dragStartUnitX;
    private float dragStartUnitY;
    /** 组拖拽的基准元素与它的起点；其余元素按同一增量平移。 */
    private String dragAnchorId;
    private float dragAnchorX;
    private float dragAnchorY;
    private final List<SignElement> dragElements = new ArrayList<>();
    private final List<float[]> dragElementOrigins = new ArrayList<>();
    /** 拖动时命中的参考线（单位坐标）；NaN = 没有。 */
    private float guideX = Float.NaN;
    private float guideY = Float.NaN;
    /** 参考线吸附阈值（单位）。 */
    private static final float GUIDE_SNAP = 0.75F;
    /** 框选：起点/终点存设计坐标，松手时再换算成单位。 */
    private float marqueeStartX;
    private float marqueeStartY;
    private float marqueeEndX;
    private float marqueeEndY;
    private boolean marqueeAdditive;
    /** 多选复制的内容（JSON 元素数组），同时写进系统剪贴板。 */
    private String clipboardJson;
    /** 整份设计的内部剪贴板（系统剪贴板不可用时兜底）。 */
    private String designClipboardJson;
    /** 顶栏短提示（套用模板 / 复制粘贴设计）。 */
    private String noticeKey;
    private boolean noticeWarn;
    private long noticeUntil;
    private float dragOriginX;
    private float dragOriginY;
    private float dragOriginW;
    private float dragOriginH;
    private int dragOriginRadius;
    /** 旋转手柄拖拽状态（设计坐标）。 */
    private float rotateCentreX;
    private float rotateCentreY;
    private double rotateStartAngle;
    private float rotateStartRotation;
    /** 长按缩放手柄转为旋转：按下时间与位移阈值。 */
    private static final long LONG_PRESS_MS = 450L;
    private long resizePressAt;
    private float resizePressX;
    private float resizePressY;
    private boolean resizeMoved;
    private long lastLayerClick;
    private long lastCanvasClick;

    /** 取色弹层目标：prop = "bg" 时改文档背景，否则改选中元素的颜色属性。 */
    private String colorTargetProp;
    private String colorTargetId;
    private float colorX;
    private float colorY;

    /** 多行文本框状态。 */
    private boolean boxActive;
    private String boxText = "";
    private int boxCaret;
    /** 选区锚点：和 boxCaret 一起构成 [start, end)；相等表示没有选区。 */
    private int boxAnchor;
    private float boxScroll;
    private String boxTargetId;
    /** 进入多行框时的原文与“改过没有”，用于实时预览 + 只入一次撤销。 */
    private String boxOriginal = "";
    private boolean boxChanged;
    /** true = 光标画在画布上（双击/新建文本），false = 只在右侧多行框里。 */
    private boolean boxCanvasCaret;
    private float boxY;

    /** 输入非法时闪红的字段。 */
    private String flashProp;
    private long flashUntil;

    public StandingInfoBoardScreen(final BlockPos targetPos, final SignDocument source, final int rev,
                                   final SaveHandler saveHandler) {
        super(null, Component.translatable("gui.trdm.signeditor.title"));
        this.targetPos = targetPos;
        this.rev = rev;
        this.saveHandler = saveHandler;
        this.doc = source == null ? new SignDocument() : source.copy();
        this.doc.sanitize();
    }

    @Override
    protected void onInit() {
        // 浅色主题覆写输入框配色（UI 方案 §3）
        themeFieldBg = ED_FIELD;
        themeFieldBorder = ED_FIELD_BORDER;
        themeFieldText = ED_INK;
        themeFieldFocus = ED_PAPER;
    }

    @Override
    protected String[] pages() {
        // 本界面不用基类的左侧栏目栏（UI 方案 §7）
        return null;
    }

    // ===== 派生几何 =====

    private int zoom() {
        return ZOOMS[Math.max(0, Math.min(ZOOMS.length - 1, zoomIndex))];
    }

    private float canvasW() {
        return SignDocument.CANVAS_W * zoom();
    }

    private float canvasH() {
        return SignDocument.CANVAS_H * zoom();
    }

    private float viewW() {
        return Math.min(canvasW(), MAX_VIEW_W);
    }

    private float viewH() {
        return Math.min(canvasH(), MAX_VIEW_H);
    }

    private float canvasX() {
        return BOARD_CX - viewW() / 2F;
    }

    private float headerX() {
        return BOARD_CX - headerW() / 2F;
    }

    private float headerW() {
        return Math.min(canvasW(), MAX_VIEW_W);
    }

    /** 单位坐标 → 设计坐标。 */
    private float unitToDesignX(final float unitX) {
        return canvasX() - scrollX + unitX * zoom();
    }

    private float unitToDesignY(final float unitY) {
        return CANVAS_Y - scrollY + unitY * zoom();
    }

    /** 设计坐标 → 单位坐标。 */
    private float designToUnitX(final float designX) {
        return (designX - canvasX() + scrollX) / zoom();
    }

    private float designToUnitY(final float designY) {
        return (designY - CANVAS_Y + scrollY) / zoom();
    }

    private SignElement selected() {
        return selectedId == null ? null : doc.byId(selectedId);
    }

    private boolean isSelected(final String id) {
        return id != null && selection.contains(id);
    }

    private boolean isMulti() {
        return selection.size() > 1;
    }

    /** 按文档顺序（底 → 顶）返回选中元素，对齐/分布与图层操作都按这个顺序处理。 */
    private List<SignElement> selectedElements() {
        final List<SignElement> elements = new ArrayList<>();
        for (final SignElement element : doc.elements) {
            if (selection.contains(element.id)) {
                elements.add(element);
            }
        }
        return elements;
    }

    private static String lastOf(final LinkedHashSet<String> ids) {
        String last = null;
        for (final String id : ids) {
            last = id;
        }
        return last;
    }

    /** 撤销/删除后清掉已不存在的选中 id。 */
    private void pruneSelection() {
        selection.removeIf(id -> doc.byId(id) == null);
        if (selectedId == null || !selection.contains(selectedId)) {
            selectedId = selection.isEmpty() ? null : lastOf(selection);
        }
    }

    private boolean boxVisible() {
        return boxActive && boxTargetId != null && boxTargetId.equals(selectedId);
    }

    // ===== 渲染 =====

    @Override
    protected void renderPage(final GuiGraphics gg, final float mx, final float my) {
        rect(gg, 0, 0, DESIGN_W, DESIGN_H, ED_BG);
        renderTopBar(gg, mx, my);
        renderLeftColumn(gg, mx, my);
        renderCanvas(gg, mx, my);
        renderPropPanel(gg, mx, my);
        renderToolbar(gg, mx, my);
        // 覆盖层不在这里画：统一放到 render() 的 super.render(...) 之后，
        // 保证菜单 / 取色器 / 确认框永远是最后一批，不会被画布文字或任何别的批次压住。
    }

    /**
     * 覆盖层（菜单 / 取色器 / 未保存确认框）在整页内容与基类页脚都画完之后再画。
     * 之前放在 renderPage 末尾仍会穿透，说明有别的绘制批次在其后落地；
     * 放到 render 的最后一步才是真正的置顶。
     */
    @Override
    public void render(final GuiGraphics gg, final int mouseX, final int mouseY, final float partialTick) {
        super.render(gg, mouseX, mouseY, partialTick);
        final float mx = designX(mouseX);
        final float my = designY(mouseY);
        gg.flush();
        // 覆盖层不参与深度测试：即使画布/世界在深度缓冲里留下更近的像素，弹层也照样压住
        RenderSystem.disableDepthTest();
        renderMenus(gg, mx, my);
        renderColorPicker(gg, mx, my);
        renderConfirm(gg, mx, my);
        gg.flush();
        RenderSystem.enableDepthTest();
    }

    private void renderTopBar(final GuiGraphics gg, final float mx, final float my) {
        text(gg, Component.translatable("gui.trdm.signeditor.title"), TITLE_X, TITLE_Y2, F_TITLE, ED_PAPER);
        final String[] labels = {"gui.trdm.signeditor.menu.file", "gui.trdm.signeditor.menu.edit",
                "gui.trdm.signeditor.menu.help"};
        final Menu[] menus = {Menu.FILE, Menu.EDIT, Menu.HELP};
        for (int index = 0; index < labels.length; index++) {
            final float x = MENU_X[index];
            // 英文标签（Templates）比中文长，命中区按实际文字宽度放宽
            final float width = Math.max(MENU_W,
                    textWidth(Component.translatable(labels[index]), F_MENU) + 10F);
            final boolean hovered = hit(mx, my, x - 3F, MENU_Y - 2F, width, MENU_H);
            final boolean open = openMenu == menus[index];
            if (hovered || open) {
                rect(gg, x - 3F, MENU_Y - 2F, width, MENU_H, ED_ROW_HOVER);
            }
            text(gg, Component.translatable(labels[index]), x, MENU_Y, F_MENU, open ? ED_INK : ED_PAPER);
        }
        final String[] buttons = {"gui.trdm.signeditor.save", "gui.trdm.signeditor.cancel",
                "gui.trdm.signeditor.back"};
        for (int index = 0; index < buttons.length; index++) {
            final float x = BTN_X[index];
            final boolean hovered = hit(mx, my, x, BTN_Y, BTN_W, BTN_H);
            rect(gg, x, BTN_Y, BTN_W, BTN_H, ED_PANEL);
            if (hovered) {
                rect(gg, x + 1F, BTN_Y + 1F, BTN_W - 2F, BTN_H - 2F, ED_ROW_HOVER);
            }
            textCentred(gg, Component.translatable(buttons[index]), x, BTN_W, BTN_Y + 7F, F_MENU, ED_INK);
        }
        if (noticeKey != null && System.currentTimeMillis() < noticeUntil) {
            textRight(gg, Component.translatable(noticeKey), BTN_X[0] - 12F, 52F, F_LABEL,
                    noticeWarn ? ED_WARN : 0xFFFFD700);
        } else if (dirty) {
            text(gg, Component.translatable("gui.trdm.signeditor.unsaved"), TITLE_X + 180F, 52F,
                    F_LABEL, ED_WARN);
        }
    }

    private void renderLeftColumn(final GuiGraphics gg, final float mx, final float my) {
        // 画布设置
        rect(gg, COL_L_X, COL_TOP, COL_L_W, CANVAS_SET_H, ED_PANEL);
        rect(gg, COL_L_X + 3F, COL_TOP + 3F, COL_L_W - 6F, LAYER_HEAD_H, ED_PANEL_HEAD);
        text(gg, Component.translatable("gui.trdm.signeditor.canvas_settings"), COL_L_X + 7F, COL_TOP + 5F,
                F_HEAD, ED_PAPER);
        text(gg, Component.translatable("gui.trdm.signeditor.bg_color"), COL_L_X + 5F, BG_ROW_Y, F_LABEL, ED_INK);
        renderSwatch(gg, SWATCH_X, BG_ROW_Y - 1F, doc.bg);

        // 网格 / 吸附（纯视图开关，不入撤销栈）
        checkboxLight(gg, COL_L_X + 5F, VIEW_OPT_ROW_Y + 3F, gridOn);
        text(gg, Component.translatable("gui.trdm.signeditor.grid"), COL_L_X + 16F, VIEW_OPT_ROW_Y, F_LABEL,
                ED_INK);
        checkboxLight(gg, COL_L_X + 62F, VIEW_OPT_ROW_Y + 3F, snapOn);
        text(gg, Component.translatable("gui.trdm.signeditor.snap"), COL_L_X + 73F, VIEW_OPT_ROW_Y, F_LABEL,
                ED_INK);

        // 图层
        rect(gg, COL_L_X, LAYER_Y, COL_L_W, LAYER_H, ED_PANEL);
        rect(gg, COL_L_X + 3F, LAYER_Y + 3F, COL_L_W - 6F, LAYER_HEAD_H, ED_PANEL_HEAD);
        text(gg, Component.translatable("gui.trdm.signeditor.layers"), COL_L_X + 7F, LAYER_Y + 5F, F_HEAD,
                ED_PAPER);

        final List<SignElement> reversed = new ArrayList<>(doc.elements);
        Collections.reverse(reversed);
        // 末行固定「插入贴图素材」动作行
        final int total = reversed.size() + 1;
        final float visible = LAYER_BOTTOM - LAYER_ROW_Y0;
        scissorOn(gg, COL_L_X + 3F, LAYER_ROW_Y0 - 1F, COL_L_W - 6F, visible + 1F);
        for (int index = 0; index < total; index++) {
            final float rowY = LAYER_ROW_Y0 + index * LAYER_ROW_H - layerScroll;
            if (rowY + LAYER_ROW_FILL < LAYER_ROW_Y0 - 1F || rowY > LAYER_BOTTOM) {
                continue;
            }
            final boolean isAction = index >= reversed.size();
            final boolean selectedRow = !isAction && isSelected(reversed.get(index).id);
            final boolean hovered = hit(mx, my, COL_L_X + 3F, rowY, COL_L_W - 6F, LAYER_ROW_FILL);
            rect(gg, COL_L_X + 3F, rowY, COL_L_W - 6F, LAYER_ROW_FILL,
                    selectedRow ? ED_ROW_SEL : (hovered ? ED_ROW_HOVER : ED_ROW));
            final int ink = selectedRow ? ED_PAPER : ED_INK;
            if (isAction) {
                drawImageIcon(gg, COL_L_X + 7F, rowY + 3F, ink);
                text(gg, Component.translatable("gui.trdm.signeditor.insert_image"), COL_L_X + 18F, rowY + 3F,
                        F_LABEL, ink);
            } else {
                final SignElement element = reversed.get(index);
                drawTypeIcon(gg, element, COL_L_X + 7F, rowY + 3F, ink);
                text(gg, Component.translatable(typeNameKey(element)), COL_L_X + 18F, rowY + 3F, F_LABEL, ink);
                final float markX = COL_L_X + COL_L_W - 36F;
                if (element.group != null && !element.group.isEmpty()) {
                    drawGroupIcon(gg, markX, rowY + 5F, ink);
                }
                if (element.locked) {
                    drawLockIcon(gg, markX + 10F, rowY + 4F, ink);
                }
                // 右侧拖拽把手：三横线，提示这一行可以长按拖动排序
                for (int grip = 0; grip < 3; grip++) {
                    rect(gg, COL_L_X + COL_L_W - 18F, rowY + 4F + grip * 2F, 5F, 1F, ink);
                }
                if (layerDragActive && element.id.equals(layerDragId)) {
                    // 拖动中的行描个白边，跟普通选中区分开
                    rect(gg, COL_L_X + 3F, rowY, COL_L_W - 6F, 1F, ED_PAPER);
                    rect(gg, COL_L_X + 3F, rowY + LAYER_ROW_FILL - 1F, COL_L_W - 6F, 1F, ED_PAPER);
                }
            }
        }
        scissorOff(gg);
        scrollbar(gg, COL_L_X + COL_L_W - 8F, LAYER_ROW_Y0, visible, total * LAYER_ROW_H, visible, layerScroll);
    }

    /** 画布基础色色块字段：透明时画两色小格。 */
    private void renderSwatch(final GuiGraphics gg, final float x, final float y, final Integer color) {
        rect(gg, x, y, SWATCH_W, SWATCH_H, ED_FIELD_BORDER);
        rect(gg, x + 1F, y + 1F, SWATCH_W - 2F, SWATCH_H - 2F, color == null ? ED_PAPER : color);
        if (color == null) {
            rect(gg, x + 1F, y + 1F, 5F, 5F, ED_CHECKER);
            rect(gg, x + 7F, y + 7F, 5F, 4F, ED_CHECKER);
        }
        textRight(gg, Component.literal(color == null ? "none" : SignColor.formatRgb(color)),
                x + SWATCH_W - 3F, y + 2F, F_HEAD, color == null ? ED_DISABLED : contrastInk(color));
    }

    private static int contrastInk(final int argb) {
        final int r = argb >> 16 & 0xFF;
        final int g = argb >> 8 & 0xFF;
        final int b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000 > 140 ? ED_INK : ED_PAPER;
    }

    private void renderCanvas(final GuiGraphics gg, final float mx, final float my) {
        // 表头条
        rect(gg, headerX(), COL_TOP, headerW(), BOARD_HEAD_H, ED_PANEL);
        text(gg, Component.translatable("gui.trdm.signeditor.canvas"), headerX() + 10F, COL_TOP + 4F, F_HEAD,
                ED_INK);
        final float zoomBtnY = COL_TOP + 2F;
        final float plusX = zoomPlusX();
        final float minusX = zoomMinusX();
        miniButton(gg, minusX, zoomBtnY, "−", mx, my);
        textCentred(gg, Component.literal("×" + zoom()), minusX + SignPropPanel.MINI, 21F, zoomBtnY + 3F,
                F_HEAD, ED_INK);
        miniButton(gg, plusX, zoomBtnY, "+", mx, my);

        // 画布本体：白底即画布，bg 透明时 SignCanvas 自己画棋盘格
        final float boardX = canvasX();
        rect(gg, boardX, CANVAS_Y, viewW(), viewH(), ED_PAPER);
        scissorOn(gg, boardX, CANVAS_Y, viewW(), viewH());
        final PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(Math.round(originX + (boardX - scrollX) * scale),
                Math.round(originY + (CANVAS_Y - scrollY) * scale), 0F);
        pose.scale(scale, scale, 1F);
        // 确认框打开期间跳过画布文字，确保任何绘制顺序下都不会压住弹层
        SignCanvas.draw(gg, doc, zoom(), gridOn, !confirmClose, overlayTextFilter());
        // 画布内编辑：选区 + 光标直接画在文字原处（右侧多行框仍同步显示内容）
        if (!confirmClose && boxVisible() && boxCanvasCaret
                && doc.byId(boxTargetId) instanceof SignElement.Text editing) {
            final boolean textRotated = editing.rotation != 0F;
            if (textRotated) {
                final float cx = (editing.x + editing.w / 2F) * zoom();
                final float cy = (editing.y + editing.h / 2F) * zoom();
                pose.pushPose();
                pose.translate(cx, cy, 0F);
                pose.mulPose(Axis.ZP.rotationDegrees(editing.rotation));
                pose.translate(-cx, -cy, 0F);
            }
            if (hasTextSelection()) {
                SignCanvas.drawTextSelection(gg, font, editing, selectionStart(), selectionEnd(), zoom());
            }
            SignCanvas.drawCaret(gg, font, editing, boxCaret, zoom());
            if (textRotated) {
                pose.popPose();
            }
        }
        // 智能参考线（拖动时与其它元素/画布中线对齐）
        final int guideColor = 0xFFFF2D9A;
        final int canvasPixelW = SignDocument.CANVAS_W * zoom();
        final int canvasPixelH = SignDocument.CANVAS_H * zoom();
        if (!Float.isNaN(guideX)) {
            final int gx = Math.round(guideX * zoom());
            gg.fill(gx, 0, gx + 1, canvasPixelH, guideColor);
        }
        if (!Float.isNaN(guideY)) {
            final int gy = Math.round(guideY * zoom());
            gg.fill(0, gy, canvasPixelW, gy + 1, guideColor);
        }
        pose.popPose();
        scissorOff(gg);

        // 选择框与手柄（手柄尺寸不随缩放变，保证好点）
        // 裁到画布附近，避免元素在画布外时选择框/框选线压到表头或左右面板
        scissorOn(gg, boardX - 4F, CANVAS_Y - 4F, viewW() + 8F, viewH() + 8F);
        if (!selection.isEmpty()) {
            pose.pushPose();
            pose.translate(originX, originY, 0F);
            pose.scale(scale, scale, 1F);
            if (isMulti()) {
                // 每个选中元素一个细框，再画一个并集外框；多选不支持缩放，所以不画手柄
                for (final SignElement element : selectedElements()) {
                    drawElementSelection(gg, element, false);
                }
                final float[] box = SignArrange.bounds(selectedElements());
                final int bx = Math.round(unitToDesignX(box[0]));
                final int by = Math.round(unitToDesignY(box[1]));
                final int bw = Math.round((box[2] - box[0]) * zoom());
                final int bh = Math.round((box[3] - box[1]) * zoom());
                outline(gg, bx - 2, by - 2, bw + 4, bh + 4, 0x900A7A1E);
            } else {
                final SignElement element = selected();
                if (element != null) {
                    drawElementSelection(gg, element, true);
                }
            }
            pose.popPose();
        }

        // 框选矩形（设计坐标，画在画布裁切区域外也可以，松手前一直可见）
        if (drag == Drag.MARQUEE) {
            final float x1 = Math.min(marqueeStartX, marqueeEndX);
            final float y1 = Math.min(marqueeStartY, marqueeEndY);
            final float w = Math.abs(marqueeEndX - marqueeStartX);
            final float h = Math.abs(marqueeEndY - marqueeStartY);
            rect(gg, x1, y1, w, h, 0x200A7A1E);
            outline(gg, x1, y1, w, h, 0xFF0A7A1E);
        }
        scissorOff(gg);

        if (canvasW() > viewW()) {
            scrollbar(gg, boardX + viewW() - 5F, CANVAS_Y + 2F, viewH() - 4F, canvasW(), viewW(), scrollX);
        }
        if (canvasH() > viewH()) {
            scrollbar(gg, boardX + 2F, CANVAS_Y + viewH() - 5F, viewH() - 10F, canvasH(), viewH(), scrollY);
        }
        textRight(gg, Component.translatable("gui.trdm.signeditor.unit_hint"), boardX + viewW() - 4F,
                CANVAS_Y + viewH() + 4F, F_HEAD, ED_PANEL);
    }

    /**
     * 下拉菜单 / 取色器打开时，跳过和弹层矩形重叠的文字元素。
     *
     * <p>GUI 文字是攒批的，批次顺序在部分环境下会让画布文字压到弹层上；
     * 之前确认框是整个跳过文字，这里只跳过真正重叠的文字，其余画布文字保持可见。
     */
    private Predicate<SignElement> overlayTextFilter() {
        if (openMenu != null) {
            final String[] items = menuItems(openMenu);
            final float[] geometry = menuGeometry(openMenu, items.length);
            final float height = items.length * MENU_ITEM_H + 4F;
            return element -> !overlaps(element, geometry[0], geometry[1], geometry[2], height);
        }
        if (colorTargetProp != null) {
            final float[] geometry = pickerGeometry();
            return element -> !overlaps(element, geometry[0], geometry[1], PICK_W, PICK_H);
        }
        return null;
    }

    private boolean overlaps(final SignElement element, final float x, final float y, final float w,
                             final float h) {
        final float ex = unitToDesignX(element.x);
        final float ey = unitToDesignY(element.y);
        final float ew = element.w * zoom();
        final float eh = element.h * zoom();
        final float pad = 2F;
        return ex < x + w + pad && ex + ew > x - pad && ey < y + h + pad && ey + eh > y - pad;
    }

    private float zoomPlusX() {
        return headerX() + headerW() - 17F;
    }

    private float zoomMinusX() {
        return zoomPlusX() - 34F;
    }

    private void miniButton(final GuiGraphics gg, final float x, final float y, final String label,
                            final float mx, final float my) {
        final boolean hovered = hit(mx, my, x, y, SignPropPanel.MINI, SignPropPanel.MINI);
        rect(gg, x, y, SignPropPanel.MINI, SignPropPanel.MINI, hovered ? ED_ROW_HOVER : ED_ROW);
        textCentred(gg, Component.literal(label), x, SignPropPanel.MINI, y + 2F, F_HEAD, ED_INK);
    }

    /** 画单个元素的选择框；有旋转时把框也转过去，旋转元素不给手柄。 */
    private void drawElementSelection(final GuiGraphics gg, final SignElement element,
                                      final boolean primary) {
        final int x = Math.round(unitToDesignX(element.x));
        final int y = Math.round(unitToDesignY(element.y));
        final int w = Math.round(element.w * zoom());
        final int h = Math.round(element.h * zoom());
        final boolean rotated = element.rotation != 0F;
        final PoseStack pose = gg.pose();
        if (rotated) {
            final float cx = x + w / 2F;
            final float cy = y + h / 2F;
            pose.pushPose();
            pose.translate(cx, cy, 0F);
            pose.mulPose(Axis.ZP.rotationDegrees(element.rotation));
            pose.translate(-cx, -cy, 0F);
        }
        if (SignPropPanel.isOverflow(font, element)) {
            SignCanvas.overflowBox(gg, x, y, w, h);
        } else {
            SignCanvas.selectionBox(gg, x, y, w, h);
        }
        if (primary && tool == Tool.SELECT && !element.locked) {
            final float handleX = x + w / 2F;
            final float handleY = y;
            rect(gg, handleX - 0.5F, handleY, 1F, y - handleY, 0xFF0A7A1E);
            rect(gg, handleX - 3F, handleY - 3F, 7F, 7F, 0xFF000000);
            rect(gg, handleX - 2F, handleY - 2F, 5F, 5F, 0xFFFFFFFF);
            SignCanvas.handles(gg, x, y, w, h);
        }
        if (rotated) {
            pose.popPose();
        }
    }

    /** 1 设计单位宽的矩形描边（多选并集 / 框选都用它）。 */
    private void outline(final GuiGraphics gg, final float x, final float y, final float w, final float h,
                         final int color) {
        if (w <= 0F || h <= 0F) {
            return;
        }
        rect(gg, x, y, w, 1F, color);
        rect(gg, x, y + h - 1F, w, 1F, color);
        rect(gg, x, y + 1F, 1F, h - 2F, color);
        rect(gg, x + w - 1F, y + 1F, 1F, h - 2F, color);
    }

    private void renderPropPanel(final GuiGraphics gg, final float mx, final float my) {
        final float x = SignPropPanel.PANEL_X;
        rect(gg, x, SignPropPanel.PANEL_Y, SignPropPanel.PANEL_W, SignPropPanel.PANEL_H, ED_PANEL);
        rect(gg, x + 3F, SignPropPanel.PANEL_Y + 3F, SignPropPanel.PANEL_W - 6F, SignPropPanel.HEAD_H,
                ED_PANEL_HEAD);
        text(gg, Component.translatable("gui.trdm.signeditor.elements"), x + 7F, SignPropPanel.PANEL_Y + 5F,
                F_HEAD, ED_PAPER);
        textRight(gg, Component.translatable("gui.trdm.signeditor.unit"), x + SignPropPanel.PANEL_W - 6F,
                SignPropPanel.PANEL_Y + 5F, F_HEAD, ED_PANEL);

        final SignElement element = selected();
        if (element == null) {
            // 空态引导字（设计稿 #354:4 原文）
            textCentred(gg, Component.translatable("gui.trdm.signeditor.empty1"), x, SignPropPanel.PANEL_W,
                    264F, F_LABEL, ED_INK);
            textCentred(gg, Component.translatable("gui.trdm.signeditor.empty2"), x, SignPropPanel.PANEL_W,
                    276F, F_LABEL, ED_INK);
            renderActionButtons(gg, mx, my, false);
            return;
        }
        if (isMulti()) {
            renderRows(gg, mx, my, element, SignPropPanel.buildMulti(multiOpacityMixed()));
        } else {
            renderRows(gg, mx, my, element, SignPropPanel.build(element, overflowKey(element)));
        }
        renderActionButtons(gg, mx, my, true);
    }

    /** 多选时各元素不透明度是否一致（不一致＝显示「混合」且不可编辑）。 */
    private boolean multiOpacityMixed() {
        int value = -1;
        for (final SignElement element : selectedElements()) {
            final int alpha = SignPropPanel.mainColor(element, SignPropPanel.primaryColorProp(element)) >>> 24;
            if (value < 0) {
                value = alpha;
            } else if (value != alpha) {
                return true;
            }
        }
        return false;
    }

    /** 底部图层操作按钮：上移 / 下移 / 复制 / 删除。 */
    private void renderActionButtons(final GuiGraphics gg, final float mx, final float my,
                                     final boolean enabled) {
        final String[] keys = {"gui.trdm.signeditor.up", "gui.trdm.signeditor.down",
                "gui.trdm.signeditor.duplicate", "gui.trdm.signeditor.delete"};
        for (int index = 0; index < keys.length; index++) {
            final float bx = SignPropPanel.PROP_X + index * (SignPropPanel.FIELD_W + 4F);
            final boolean hovered = enabled && hit(mx, my, bx, SignPropPanel.ACTION_Y,
                    SignPropPanel.FIELD_W, SignPropPanel.FIELD_H);
            rect(gg, bx, SignPropPanel.ACTION_Y, SignPropPanel.FIELD_W, SignPropPanel.FIELD_H,
                    enabled ? (hovered ? ED_ROW_HOVER : ED_ROW) : ED_FIELD_BORDER);
            textCentred(gg, Component.translatable(keys[index]), bx, SignPropPanel.FIELD_W,
                    SignPropPanel.ACTION_Y + 2F, F_HEAD, enabled ? ED_INK : ED_DISABLED);
        }
    }

    private void renderRows(final GuiGraphics gg, final float mx, final float my, final SignElement element,
                            final List<SignPropPanel.Row> rows) {
        final float visible = SignPropPanel.PROP_BOTTOM - SignPropPanel.PROP_TOP;
        final float contentH = Math.max(0F, contentBottom(rows) - SignPropPanel.PROP_TOP);
        propScroll = Math.max(0F, Math.min(Math.max(0F, contentH - visible), propScroll));

        scissorOn(gg, SignPropPanel.PROP_X - 2F, SignPropPanel.PROP_TOP - 2F,
                SignPropPanel.PROP_RIGHT - SignPropPanel.PROP_X + 4F, visible + 2F);
        final PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(0F, -propScroll * scale, 0F);
        for (final SignPropPanel.Row row : rows) {
            if (row.y() - propScroll + row.h() < SignPropPanel.PROP_TOP - 2F
                    || row.y() - propScroll > SignPropPanel.PROP_BOTTOM) {
                continue;
            }
            renderRow(gg, mx, my + propScroll, element, row);
        }
        pose.popPose();
        scissorOff(gg);
        if (contentH > visible) {
            scrollbar(gg, SignPropPanel.PROP_RIGHT + 2F, SignPropPanel.PROP_TOP, visible, contentH, visible,
                    propScroll);
        }
    }

    private String overflowKey(final SignElement element) {
        return SignPropPanel.isOverflow(font, element) ? "gui.trdm.signeditor.overflow" : null;
    }

    private static float contentBottom(final List<SignPropPanel.Row> rows) {
        float bottom = SignPropPanel.PROP_TOP;
        for (final SignPropPanel.Row row : rows) {
            bottom = Math.max(bottom, row.y() + row.h());
        }
        return bottom;
    }

    private void renderRow(final GuiGraphics gg, final float mx, final float my, final SignElement element,
                           final SignPropPanel.Row row) {
        switch (row.kind()) {
            case TYPE -> {
                if (isMulti()) {
                    drawMultiIcon(gg, SignPropPanel.PROP_X, row.y() + 2F, ED_INK);
                    text(gg, Component.translatable("gui.trdm.signeditor.multi_count", selection.size()),
                            SignPropPanel.PROP_X + 13F, row.y(), F_LABEL, ED_INK);
                } else {
                    drawTypeIcon(gg, element, SignPropPanel.PROP_X, row.y() + 3F, ED_INK);
                    text(gg, Component.translatable(typeNameKey(element)), SignPropPanel.PROP_X + 13F, row.y(),
                            F_LABEL, ED_INK);
                }
            }
            case COLOR -> {
                propLabel(gg, row.label(), row.y());
                final int argb = SignPropPanel.mainColor(element, row.prop());
                fieldFrame(gg, SignPropPanel.COLOR_X, row.y(), SignPropPanel.COLOR_FIELD_W,
                        SignPropPanel.FIELD_H, row.prop(), false);
                rect(gg, SignPropPanel.COLOR_X + 2F, row.y() + 3F, 7F, 7F, argb);
                text(gg, Component.literal(SignColor.formatRgb(argb)), SignPropPanel.COLOR_X + 12F,
                        row.y() + 2F, F_HEAD, ED_INK);
            }
            case PAIR -> {
                propLabel(gg, row.label(), row.y());
                renderValueField(gg, element, row.prop(), SignPropPanel.PAIR_X1, row.y(),
                        fieldPrefix(row.prop()));
                renderValueField(gg, element, row.prop2(), SignPropPanel.PAIR_X2, row.y(),
                        fieldPrefix(row.prop2()));
            }
            case NUMBER -> {
                propLabel(gg, row.label(), row.y());
                if ("mixed".equals(row.extra())) {
                    // 各元素不透明度不一致：显示「混合」，不可编辑（UI 方案 §5.2）
                    fieldFrame(gg, SignPropPanel.NUM_X, row.y(), SignPropPanel.FIELD_W,
                            SignPropPanel.FIELD_H, null, false);
                    textCentred(gg, Component.translatable("gui.trdm.signeditor.mixed"),
                            SignPropPanel.NUM_X, SignPropPanel.FIELD_W, row.y() + 2F, F_HEAD, 0xCC000000);
                    textRight(gg, Component.literal("%"), SignPropPanel.PROP_RIGHT, row.y() + 2F, F_HEAD,
                            ED_DISABLED);
                } else {
                    // 单值字段不画前缀（前缀只用于 x/y/w/h）
                    renderValueField(gg, element, row.prop(), SignPropPanel.NUM_X, row.y(), null);
                    if ("opacity".equals(row.prop())) {
                        textRight(gg, Component.literal("%"), SignPropPanel.PROP_RIGHT, row.y() + 2F, F_HEAD,
                                ED_DISABLED);
                    }
                }
            }
            case STEPPER -> {
                propLabel(gg, row.label(), row.y());
                final float plusX = SignPropPanel.PROP_RIGHT - SignPropPanel.MINI;
                final float valueX = plusX - SignPropPanel.FIELD_W - 2F;
                miniButton(gg, valueX - SignPropPanel.MINI - 2F, row.y(), "−", mx, my);
                fieldFrame(gg, valueX, row.y(), SignPropPanel.FIELD_W, SignPropPanel.FIELD_H, row.prop(),
                        false);
                textCentred(gg, Component.literal(SignPropPanel.read(element, row.prop())), valueX,
                        SignPropPanel.FIELD_W, row.y() + 2F, F_HEAD, ED_INK);
                miniButton(gg, plusX, row.y(), "+", mx, my);
            }
            case SEGMENT -> {
                propLabel(gg, row.label(), row.y());
                final int count = Integer.parseInt(row.extra());
                final int current = SignPropPanel.segmentIndex(element, row.prop());
                for (int index = 0; index < count; index++) {
                    final float bx = SignPropPanel.PROP_RIGHT - (count - index) * (SignPropPanel.MINI + 3F);
                    final boolean on = index == current;
                    final boolean hovered = hit(mx, my, bx, row.y(), SignPropPanel.MINI,
                            SignPropPanel.MINI);
                    rect(gg, bx, row.y(), SignPropPanel.MINI, SignPropPanel.MINI,
                            on ? ED_ROW_SEL : (hovered ? ED_ROW_HOVER : ED_ROW));
                    if ("direction".equals(row.prop())) {
                        drawDirectionIcon(gg, index, bx + 3F, row.y() + 3F, on ? ED_PAPER : ED_INK);
                    } else {
                        drawAlignIcon(gg, row.prop(), index, bx + 3F, row.y() + 3F, on ? ED_PAPER : ED_INK);
                    }
                }
            }
            case TWO -> {
                propLabel(gg, row.label(), row.y());
                final int current = SignPropPanel.segmentIndex(element, row.prop());
                for (int index = 0; index < 2; index++) {
                    final float bx = SignPropPanel.PROP_RIGHT - (2 - index) * (SignPropPanel.FIELD_W + 4F);
                    final boolean on = index == current;
                    final boolean hovered = hit(mx, my, bx, row.y(), SignPropPanel.FIELD_W,
                            SignPropPanel.FIELD_H);
                    rect(gg, bx, row.y(), SignPropPanel.FIELD_W, SignPropPanel.FIELD_H,
                            on ? ED_ROW_SEL : (hovered ? ED_ROW_HOVER : ED_ROW));
                    textCentred(gg, Component.translatable(fitNameKey(index)), bx, SignPropPanel.FIELD_W,
                            row.y() + 2F, F_HEAD, on ? ED_PAPER : ED_INK);
                }
            }
            case CHECK -> {
                final boolean on = "1".equals(SignPropPanel.read(element, row.prop()));
                final boolean hovered = hit(mx, my, SignPropPanel.PROP_X, row.y(),
                        SignPropPanel.PROP_RIGHT - SignPropPanel.PROP_X, SignPropPanel.FIELD_H);
                if (hovered) {
                    rect(gg, SignPropPanel.PROP_X, row.y(),
                            SignPropPanel.PROP_RIGHT - SignPropPanel.PROP_X, SignPropPanel.FIELD_H,
                            ED_ROW_HOVER);
                }
                checkboxLight(gg, SignPropPanel.PROP_X, row.y() + 3F, on);
                text(gg, Component.translatable(row.label()), SignPropPanel.PROP_X + 11F, row.y(), F_LABEL,
                        ED_INK);
            }
            case BUTTON -> {
                final boolean hovered = hit(mx, my, SignPropPanel.PROP_X, row.y(), BOX_W,
                        SignPropPanel.FIELD_H);
                rect(gg, SignPropPanel.PROP_X, row.y(), BOX_W, SignPropPanel.FIELD_H,
                        hovered ? ED_ROW_HOVER : ED_ROW);
                textCentred(gg, Component.translatable(row.label()), SignPropPanel.PROP_X, BOX_W,
                        row.y() + 2F, F_HEAD, ED_INK);
            }
            case TEXT -> {
                if ("hint".equals(row.extra())) {
                    text(gg, Component.translatable(row.label()), SignPropPanel.PROP_X, row.y(), F_LABEL,
                            ED_DISABLED);
                } else if ("warn".equals(row.extra())) {
                    text(gg, Component.translatable("gui.trdm.signeditor.overflow"), SignPropPanel.PROP_X,
                            row.y(), F_LABEL, ED_WARN);
                } else if ("missing".equals(row.extra()) || "animated".equals(row.extra())) {
                    text(gg, Component.translatable(row.label()), SignPropPanel.PROP_X, row.y(), F_LABEL,
                            "missing".equals(row.extra()) ? ED_WARN : ED_DISABLED);
                } else {
                    propLabel(gg, row.label(), row.y());
                    textRight(gg, ellipsis(SignPropPanel.read(element, row.prop()), 62F),
                            SignPropPanel.PROP_RIGHT, row.y() + 2F, F_HEAD, ED_DISABLED);
                }
            }
            case BOX -> renderTextBox(gg, row);
            case INPUT -> {
                propLabel(gg, row.label(), row.y());
                final String id = fieldId(element, row.prop());
                if (fieldActive(id)) {
                    field(gg, id, SignPropPanel.PROP_X, row.y(), BOX_W, SignPropPanel.FIELD_H, F_HEAD, null);
                } else {
                    fieldFrame(gg, SignPropPanel.PROP_X, row.y(), BOX_W, SignPropPanel.FIELD_H, row.prop(), false);
                    scissorOn(gg, SignPropPanel.PROP_X + 1F, row.y() + 1F, BOX_W - 2F,
                            SignPropPanel.FIELD_H - 2F);
                    text(gg, Component.literal(SignPropPanel.read(element, row.prop())),
                            SignPropPanel.PROP_X + 3F, row.y() + 2F, F_HEAD, ED_INK);
                    scissorOff(gg);
                }
            }
            case DIM_PAIR -> {
                propLabel(gg, row.label(), row.y());
                dimPairField(gg, SignPropPanel.PAIR_X1, row.y(), row.prop(), element);
                dimPairField(gg, SignPropPanel.PAIR_X2, row.y(), row.prop2(), element);
            }
            case MULTI_ALIGN -> {
                propLabel(gg, row.label(), row.y());
                drawArrangeButtons(gg, mx, my, row);
            }
            case DIM -> {
                propLabel(gg, row.label(), row.y());
                dimField(gg, SignPropPanel.PAIR_X1, row.y());
                dimField(gg, SignPropPanel.PAIR_X2, row.y());
                textCentred(gg, Component.translatable("gui.trdm.signeditor.dim.v15"), SignPropPanel.PROP_X,
                        SignPropPanel.PROP_RIGHT - SignPropPanel.PROP_X, row.y() + 2F, F_HEAD, ED_DISABLED);
            }
        }
    }

    /** 单字符字段画前缀；sw/sh 这种两字符前缀会挤掉数值，交给行标签说明。 */
    private static String fieldPrefix(final String prop) {
        return prop != null && prop.length() == 1 ? prop : null;
    }

    private void propLabel(final GuiGraphics gg, final String key, final float y) {
        if (key != null) {
            text(gg, Component.translatable(key), SignPropPanel.PROP_X, y, F_LABEL, ED_INK);
        }
    }

    /** 值字段：正在编辑时交给基类单行输入框（含光标），否则画当前值。 */
    private void renderValueField(final GuiGraphics gg, final SignElement element, final String prop,
                                  final float x, final float y, final String prefixProp) {
        final String id = fieldId(element, prop);
        if (fieldActive(id)) {
            field(gg, id, x, y, SignPropPanel.FIELD_W, SignPropPanel.FIELD_H, F_HEAD, null);
        } else {
            final boolean flash = prop.equals(flashProp) && System.currentTimeMillis() < flashUntil;
            fieldFrame(gg, x, y, SignPropPanel.FIELD_W, SignPropPanel.FIELD_H, prop, flash);
            scissorOn(gg, x + 1F, y + 1F, SignPropPanel.FIELD_W - 2F, SignPropPanel.FIELD_H - 2F);
            final float valueX = prefixProp == null ? x + 3F
                    : x + 5F + textWidth(Component.literal(prefixProp), F_HEAD);
            text(gg, Component.literal(SignPropPanel.read(element, prop)),
                    valueX, y + 2F, F_HEAD, ED_INK);
            scissorOff(gg);
        }
        if (prefixProp != null) {
            text(gg, Component.literal(prefixProp), x + 2F, y + 2F, F_HEAD, ED_DISABLED);
        }
    }

    private void fieldFrame(final GuiGraphics gg, final float x, final float y, final float w, final float h,
                            final String prop, final boolean flash) {
        rect(gg, x, y, w, h, flash ? ED_WARN : (prop != null && fieldActive(fieldId(selected(), prop))
                ? ED_PAPER : ED_FIELD_BORDER));
        rect(gg, x + 1F, y + 1F, w - 2F, h - 2F, prop == null ? ED_DISABLED : ED_FIELD);
    }

    private void dimField(final GuiGraphics gg, final float x, final float y) {
        fieldFrame(gg, x, y, SignPropPanel.FIELD_W, SignPropPanel.FIELD_H, null, false);
    }

    /** 只读双字段：灰底 + 当前值（多选的大小行）。 */
    private void dimPairField(final GuiGraphics gg, final float x, final float y, final String prop,
                              final SignElement element) {
        dimField(gg, x, y);
        if (prop != null && element != null) {
            text(gg, Component.literal(SignPropPanel.read(element, prop)), x + 3F, y + 2F, F_HEAD,
                    0xCC000000);
        }
    }

    /** 字段 id＝元素 id + 属性名，避免切类型/切元素时串值（UI 方案 §5.3）。 */
    private static String fieldId(final SignElement element, final String prop) {
        return element == null || prop == null ? null : element.id + ":" + prop;
    }

    // ===== 多行文本框 =====

    private void renderTextBox(final GuiGraphics gg, final SignPropPanel.Row row) {
        final float x = SignPropPanel.PROP_X;
        final float h = row.h();
        boxY = row.y() - propScroll;
        rect(gg, x, row.y(), BOX_W, h, boxVisible() ? ED_PAPER : ED_FIELD_BORDER);
        rect(gg, x + 1F, row.y() + 1F, BOX_W - 2F, h - 2F, ED_FIELD);

        final String content = boxVisible() ? boxText : SignPropPanel.read(selected(), "text");
        final String[] lines = content.split("\n", -1);
        final int visibleLines = (int) ((h - BOX_PAD * 2F) / BOX_LINE_H);
        boxScroll = Math.max(0F, Math.min(Math.max(0F, lines.length - visibleLines), boxScroll));

        scissorOn(gg, x + 2F, row.y() + 2F, BOX_W - 4F, h - 4F);
        final int caretLine = boxVisible() && !boxCanvasCaret ? caretLine(content, boxCaret) : -1;
        final int caretCol = boxVisible() && !boxCanvasCaret
                ? boxCaret - lineStart(content, caretLine) : -1;
        for (int index = 0; index < lines.length; index++) {
            final float lineY = row.y() + BOX_PAD + (index - boxScroll) * BOX_LINE_H;
            if (lineY + BOX_LINE_H < row.y() || lineY > row.y() + h) {
                continue;
            }
            final String lineText = lines[index];
            if (boxVisible() && hasTextSelection()) {
                final int lineStart = lineStart(content, index);
                final int from = Math.max(selectionStart(), lineStart);
                final int to = Math.min(selectionEnd(), lineStart + lineText.length());
                if (from < to) {
                    final float sx = x + BOX_PAD + textWidth(Component.literal(
                            lineText.substring(0, from - lineStart)), BOX_FONT);
                    final float ex = sx + textWidth(Component.literal(
                            lineText.substring(from - lineStart, to - lineStart)), BOX_FONT);
                    rect(gg, sx, lineY - 1F, ex - sx, BOX_LINE_H, 0x8090C8FF);
                }
            }
            text(gg, Component.literal(lineText), x + BOX_PAD, lineY, BOX_FONT, ED_INK);
            if (index == caretLine) {
                final float caretX = x + BOX_PAD + textWidth(
                        Component.literal(lineText.substring(0, Math.min(caretCol, lineText.length()))),
                        BOX_FONT);
                rect(gg, caretX, lineY - 1F, 1F, BOX_LINE_H, ED_INK);
            }
        }
        scissorOff(gg);
        if (lines.length > visibleLines) {
            scrollbar(gg, x + BOX_W - 5F, row.y() + 2F, h - 4F, lines.length * BOX_LINE_H,
                    visibleLines * BOX_LINE_H, boxScroll * BOX_LINE_H);
        }
    }

    private static int caretLine(final String content, final int caret) {
        int line = 0;
        for (int index = 0; index < Math.min(caret, content.length()); index++) {
            if (content.charAt(index) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static int lineStart(final String content, final int line) {
        int current = 0;
        int start = 0;
        for (int index = 0; index < content.length(); index++) {
            if (current == line) {
                return start;
            }
            if (content.charAt(index) == '\n') {
                current++;
                start = index + 1;
            }
        }
        return start;
    }

    // ===== 底部工具条 =====

    private void renderToolbar(final GuiGraphics gg, final float mx, final float my) {
        rect(gg, TOOLBAR_X, TOOLBAR_Y, TOOLBAR_W, TOOLBAR_H, ED_PANEL);
        final Tool[] tools = Tool.values();
        for (int index = 0; index < TOOL_SLOTS; index++) {
            final float x = TOOLBAR_X + index * TOOL_SLOT_W;
            final boolean active = tool == tools[index];
            final boolean hovered = hit(mx, my, x, TOOLBAR_Y, TOOL_SLOT_W, TOOLBAR_H);
            if (active || hovered) {
                rect(gg, x + 1F, TOOLBAR_Y + 1F, TOOL_SLOT_W - 2F, TOOLBAR_H - 2F,
                        active ? ED_ROW_SEL : ED_ROW_HOVER);
            }
            final int ink = active ? ED_PAPER : ED_INK;
            final float iconX = x + TOOL_SLOT_W / 2F - 6F;
            final float iconY = TOOLBAR_Y + 8F;
            switch (tools[index]) {
                case SELECT -> drawCursorIcon(gg, iconX, iconY, ink);
                case SHAPE -> drawRectIcon(gg, iconX, iconY, ink);
                case TEXT -> textCentred(gg, Component.literal("T"), x, TOOL_SLOT_W, TOOLBAR_Y + 6F, 14F,
                        ink);
                case IMAGE -> drawImageIcon(gg, iconX, iconY, ink);
            }
        }
    }

    // ===== 下拉菜单 =====

    /** 菜单左上角与宽度（渲染与命中共用，保证一致）。 */
    private float[] menuGeometry(final Menu menu, final int itemCount) {
        float width = MENU_MIN_W;
        for (final String item : menuItems(menu)) {
            width = Math.max(width, textWidth(Component.translatable(item), F_LABEL) + 20F);
        }
        final float x;
        final float y;
        if (menu == Menu.FILE || menu == Menu.EDIT || menu == Menu.HELP) {
            x = MENU_X[menu.ordinal()] - 3F;
            y = MENU_Y + MENU_H;
        } else {
            // 工具条下拉向上展开；槽位 = 菜单序号 - SHAPE 序号 + 1
            final int slot = menu.ordinal() - Menu.SHAPE.ordinal() + 1;
            x = TOOLBAR_X + slot * TOOL_SLOT_W;
            y = TOOLBAR_Y - itemCount * MENU_ITEM_H - 4F;
        }
        return new float[]{x, y, width};
    }

    private void renderMenus(final GuiGraphics gg, final float mx, final float my) {
        if (openMenu == null) {
            return;
        }
        final String[] items = menuItems(openMenu);
        final boolean[] enabled = menuEnabled(openMenu);
        final float[] geometry = menuGeometry(openMenu, items.length);
        final float x = geometry[0];
        final float y = geometry[1];
        final float width = geometry[2];
        rect(gg, x, y, width, items.length * MENU_ITEM_H + 4F, ED_PANEL_HEAD);
        rect(gg, x + 1F, y + 1F, width - 2F, items.length * MENU_ITEM_H + 2F, ED_PANEL);
        for (int index = 0; index < items.length; index++) {
            final float itemY = y + 2F + index * MENU_ITEM_H;
            final boolean on = enabled[index];
            final boolean hovered = on && hit(mx, my, x + 1F, itemY, width - 2F, MENU_ITEM_H);
            if (hovered) {
                rect(gg, x + 1F, itemY, width - 2F, MENU_ITEM_H, ED_ROW_SEL);
            }
            text(gg, Component.translatable(items[index]), x + 8F, itemY + 4F, F_LABEL,
                    on ? (hovered ? ED_PAPER : ED_INK) : ED_DISABLED);
        }
    }

    private String[] menuItems(final Menu menu) {
        return switch (menu) {
            case FILE -> new String[]{"gui.trdm.signeditor.save", "gui.trdm.signeditor.design_import",
                    "gui.trdm.signeditor.design_export", "gui.trdm.signeditor.design_copy",
                    "gui.trdm.signeditor.design_paste", "gui.trdm.signeditor.cancel",
                    "gui.trdm.signeditor.back"};
            case EDIT -> new String[]{"gui.trdm.signeditor.undo", "gui.trdm.signeditor.redo",
                    "gui.trdm.signeditor.duplicate", "gui.trdm.signeditor.delete",
                    "gui.trdm.signeditor.group", "gui.trdm.signeditor.ungroup",
                    "gui.trdm.signeditor.grid", "gui.trdm.signeditor.snap"};
            case HELP -> new String[]{"gui.trdm.signeditor.shortcuts", "gui.trdm.signeditor.readability"};
            case SHAPE -> new String[]{"gui.trdm.signeditor.shape.rect", "gui.trdm.signeditor.shape.line",
                    "gui.trdm.signeditor.shape.triangle", "gui.trdm.signeditor.shape.circle",
                    "gui.trdm.signeditor.shape.ring", "gui.trdm.signeditor.shape.arrow",
                    "gui.trdm.signeditor.shape.badge"};
            case TEXT -> new String[]{"gui.trdm.signeditor.type.text"};
            case IMAGE -> new String[]{"gui.trdm.signeditor.browse", "gui.trdm.signeditor.recent"};
        };
    }

    /** 灰显项：三角 / 圆 / 圆环 v2 才开放。 */
    private boolean[] menuEnabled(final Menu menu) {
        final String[] items = menuItems(menu);
        final boolean[] enabled = new boolean[items.length];
        for (int index = 0; index < items.length; index++) {
            final String item = items[index];
            enabled[index] = true;
            // 还没插过图时，「最近插入」没有可选项
            if (item.equals("gui.trdm.signeditor.recent") && !TextureCatalog.hasRecent()) {
                enabled[index] = false;
            }
            // 剪贴板里没有整份设计时，「粘贴设计」灰显
            if (item.equals("gui.trdm.signeditor.design_paste") && !clipboardHasDesign()) {
                enabled[index] = false;
            }
            // 组合至少两个元素；取消组合要求当前选择里至少有一个组
            if (item.equals("gui.trdm.signeditor.group")) {
                enabled[index] = selection.size() >= 2;
            }
            if (item.equals("gui.trdm.signeditor.ungroup")) {
                enabled[index] = selectedElements().stream()
                        .anyMatch(element -> element.group != null && !element.group.isEmpty());
            }
        }
        return enabled;
    }

    // ===== 取色弹层（v1：16 色 + hex，UI 方案 §3 / 主规划 §6.3）=====

    private float[] pickerGeometry() {
        return new float[]{Math.max(4F, Math.min(DESIGN_W - PICK_W - 4F, colorX)),
                Math.max(4F, Math.min(DESIGN_H - PICK_H - 4F, colorY))};
    }

    private void renderColorPicker(final GuiGraphics gg, final float mx, final float my) {
        if (colorTargetProp == null) {
            return;
        }
        rect(gg, 0, 0, DESIGN_W, DESIGN_H, ED_SCRIM);
        final float[] geometry = pickerGeometry();
        final float x = geometry[0];
        final float y = geometry[1];
        rect(gg, x, y, PICK_W, PICK_H, ED_PANEL_HEAD);
        rect(gg, x + 1F, y + 1F, PICK_W - 2F, PICK_H - 2F, ED_PANEL);
        for (int index = 0; index < SignColor.PALETTE.length; index++) {
            final float cx = x + PICK_PAD + index % PICK_COLS * PICK_STEP;
            final float cy = y + PICK_PAD + index / PICK_COLS * PICK_STEP;
            final boolean hovered = hit(mx, my, cx, cy, PICK_CELL, PICK_CELL);
            rect(gg, cx - 1F, cy - 1F, PICK_CELL + 2F, PICK_CELL + 2F, hovered ? ED_INK : ED_FIELD_BORDER);
            rect(gg, cx, cy, PICK_CELL, PICK_CELL, SignColor.PALETTE[index]);
        }
        final float fieldY = pickerFieldY();
        if (fieldActive(HEX_FIELD)) {
            field(gg, HEX_FIELD, x + PICK_PAD, fieldY, PICK_W - PICK_PAD * 2F, SignPropPanel.FIELD_H,
                    F_HEAD, null);
        } else {
            fieldFrame(gg, x + PICK_PAD, fieldY, PICK_W - PICK_PAD * 2F, SignPropPanel.FIELD_H, "hex", false);
            text(gg, Component.literal(SignColor.formatRgb(currentPickerColor())), x + PICK_PAD + 3F,
                    fieldY + 2F, F_HEAD, ED_INK);
        }
    }

    private float pickerFieldY() {
        return pickerGeometry()[1] + PICK_PAD + 4 * PICK_STEP - 4F;
    }

    private int currentPickerColor() {
        if (BG_PROP.equals(colorTargetProp)) {
            return doc.bg == null ? 0xFFFFFFFF : doc.bg;
        }
        final SignElement element = doc.byId(colorTargetId);
        return element == null ? 0xFFFFFFFF : SignPropPanel.mainColor(element, colorTargetProp);
    }

    // ===== 关闭确认 =====

    private void renderConfirm(final GuiGraphics gg, final float mx, final float my) {
        if (!confirmClose) {
            return;
        }
        rect(gg, 0, 0, DESIGN_W, DESIGN_H, ED_SCRIM);
        final float w = 300F;
        final float h = 96F;
        final float x = (DESIGN_W - w) / 2F;
        final float y = (DESIGN_H - h) / 2F;
        rect(gg, x, y, w, h, ED_PANEL_HEAD);
        rect(gg, x + 1F, y + 1F, w - 2F, h - 2F, ED_PANEL);
        textCentred(gg, Component.translatable("gui.trdm.signeditor.unsaved_title"), x, w, y + 12F, F_MENU,
                ED_INK);
        textCentred(gg, Component.translatable("gui.trdm.signeditor.unsaved_hint"), x, w, y + 36F, F_LABEL,
                ED_INK);
        final String[] keys = {"gui.trdm.signeditor.save_exit", "gui.trdm.signeditor.discard",
                "gui.trdm.signeditor.keep_editing"};
        for (int index = 0; index < keys.length; index++) {
            final float bx = x + 10F + index * 94F;
            final boolean hovered = hit(mx, my, bx, y + 60F, 88F, 24F);
            rect(gg, bx, y + 60F, 88F, 24F, hovered ? ED_ROW_HOVER : ED_ROW);
            textCentred(gg, Component.translatable(keys[index]), bx, 88F, y + 66F, F_HEAD, ED_INK);
        }
    }

    // ===== 图标（即时绘制，不引贴图）=====

    private void drawTypeIcon(final GuiGraphics gg, final SignElement element, final float x, final float y,
                              final int ink) {
        if (element instanceof SignElement.Text) {
            text(gg, Component.literal("T"), x, y - 2F, 11F, ink);
        } else if (element instanceof SignElement.Rect rect) {
            if (rect.isLine()) {
                rect(gg, x, y + 3F, 9F, 1F, ink);
            } else {
                drawRectIcon(gg, x, y, ink);
            }
        } else if (element instanceof SignElement.Image image) {
            drawImageThumb(gg, image, x, y, 9F);
        } else if (element instanceof SignElement.Shape shape) {
            drawShapeIcon(gg, shape.kind, x, y, ink);
        } else if (element instanceof SignElement.Badge) {
            rect(gg, x, y + 1.5F, 9F, 6F, ink);
            text(gg, Component.literal("1"), x + 3F, y + 1F, 7F, ED_PANEL);
        } else {
            drawImageIcon(gg, x, y, ink);
        }
    }

    /** 贴图元素的小缩略图（按源区域等比塞进 size×size，动图取首帧）。 */
    private void drawImageThumb(final GuiGraphics gg, final SignElement.Image image, final float x, final float y,
                                final float size) {
        final ResourceLocation location = SignCanvas.resolveTexture(image.src);
        final int[] region = location == null ? null : TextureCatalog.region(image.src);
        if (location == null || region == null) {
            drawImageIcon(gg, x, y, ED_INK);
            return;
        }
        final float fit = Math.min(size / region[2], size / region[3]);
        final int w = Math.max(1, Math.round(region[2] * fit));
        final int h = Math.max(1, Math.round(region[3] * fit));
        final PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(originX + (x + (size - w) / 2F) * scale,
                originY + (y + (size - h) / 2F) * scale, 0F);
        pose.scale(scale, scale, 1F);
        gg.blit(location, 0, 0, w, h, 0, 0, region[2], region[3], region[0], region[1]);
        pose.popPose();
    }

    /** 图层 / 工具条用的形状小图标：圆、圆环、三角。 */
    private void drawShapeIcon(final GuiGraphics gg, final SignElement.Shape.Kind kind, final float x,
                               final float y, final int ink) {
        switch (kind) {
            case CIRCLE -> drawEllipseIcon(gg, x, y, 9F, 9F, ink, false);
            case RING -> drawEllipseIcon(gg, x, y, 9F, 9F, ink, true);
            case TRIANGLE -> {
                iconLine(gg, x + 4F, y, x, y + 8F, ink);
                iconLine(gg, x + 4F, y, x + 9F, y + 8F, ink);
                iconLine(gg, x, y + 8F, x + 9F, y + 8F, ink);
            }
            case ARROW -> {
                rect(gg, x, y + 3F, 7F, 2F, ink);
                rect(gg, x + 6F, y, 3F, 1F, ink);
                rect(gg, x + 6F, y + 7F, 3F, 1F, ink);
                rect(gg, x + 8F, y + 1F, 1F, 6F, ink);
            }
        }
    }

    /** 9×9 像素椭圆轮廓；ring 时再画一圈内圈。 */
    private void drawEllipseIcon(final GuiGraphics gg, final float x, final float y, final float w,
                                 final float h, final int ink, final boolean ring) {
        final float cx = x + w / 2F;
        final float cy = y + h / 2F;
        final float rx = w / 2F - 0.5F;
        final float ry = h / 2F - 0.5F;
        for (int row = 0; row <= Math.round(h); row++) {
            final float dy = row - h / 2F;
            final float t = 1F - (dy * dy) / (ry * ry);
            if (t < 0F) {
                continue;
            }
            final float half = rx * (float) Math.sqrt(t);
            rect(gg, Math.round(cx - half), y + row, 1F, 1F, ink);
            rect(gg, Math.round(cx + half), y + row, 1F, 1F, ink);
        }
        if (ring) {
            final float irx = rx - 2.5F;
            final float iry = ry - 2.5F;
            if (irx > 0F && iry > 0F) {
                for (int row = 0; row <= Math.round(h); row++) {
                    final float dy = row - h / 2F;
                    final float t = 1F - (dy * dy) / (iry * iry);
                    if (t < 0F) {
                        continue;
                    }
                    final float half = irx * (float) Math.sqrt(t);
                    rect(gg, Math.round(cx - half), y + row, 1F, 1F, ink);
                    rect(gg, Math.round(cx + half), y + row, 1F, 1F, ink);
                }
            }
        }
    }

    /** 7×7 方向箭头：0 上 / 1 下 / 2 左 / 3 右。 */
    private void drawDirectionIcon(final GuiGraphics gg, final int direction, final float x, final float y,
                                   final int ink) {
        switch (direction) {
            case 0 -> {
                rect(gg, x + 3F, y, 1F, 7F, ink);
                rect(gg, x + 2F, y + 1F, 1F, 2F, ink);
                rect(gg, x + 4F, y + 1F, 1F, 2F, ink);
                rect(gg, x + 1F, y + 2F, 1F, 2F, ink);
                rect(gg, x + 5F, y + 2F, 1F, 2F, ink);
            }
            case 1 -> {
                rect(gg, x + 3F, y, 1F, 7F, ink);
                rect(gg, x + 2F, y + 5F, 1F, 2F, ink);
                rect(gg, x + 4F, y + 5F, 1F, 2F, ink);
                rect(gg, x + 1F, y + 4F, 1F, 2F, ink);
                rect(gg, x + 5F, y + 4F, 1F, 2F, ink);
            }
            case 2 -> {
                rect(gg, x, y + 3F, 7F, 1F, ink);
                rect(gg, x + 1F, y + 2F, 2F, 1F, ink);
                rect(gg, x + 1F, y + 4F, 2F, 1F, ink);
                rect(gg, x + 2F, y + 1F, 2F, 1F, ink);
                rect(gg, x + 2F, y + 5F, 2F, 1F, ink);
            }
            default -> {
                rect(gg, x, y + 3F, 7F, 1F, ink);
                rect(gg, x + 5F, y + 2F, 2F, 1F, ink);
                rect(gg, x + 5F, y + 4F, 2F, 1F, ink);
                rect(gg, x + 4F, y + 1F, 2F, 1F, ink);
                rect(gg, x + 4F, y + 5F, 2F, 1F, ink);
            }
        }
    }

    /** 图标用小线段：按较长轴采样。 */
    private void iconLine(final GuiGraphics gg, final float x0, final float y0, final float x1, final float y1,
                          final int ink) {
        final int steps = Math.max(1, Math.round(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0))));
        for (int step = 0; step <= steps; step++) {
            final float t = (float) step / steps;
            rect(gg, Math.round(x0 + (x1 - x0) * t), Math.round(y0 + (y1 - y0) * t), 1F, 1F, ink);
        }
    }

    private void drawRectIcon(final GuiGraphics gg, final float x, final float y, final int ink) {
        rect(gg, x, y, 10F, 1F, ink);
        rect(gg, x, y + 7F, 10F, 1F, ink);
        rect(gg, x, y, 1F, 8F, ink);
        rect(gg, x + 9F, y, 1F, 8F, ink);
    }

    private void drawCursorIcon(final GuiGraphics gg, final float x, final float y, final int ink) {
        for (int row = 0; row < 7; row++) {
            rect(gg, x + row * 0.7F, y + row, Math.max(1F, 7F - row), 1F, ink);
        }
    }

    private void drawImageIcon(final GuiGraphics gg, final float x, final float y, final int ink) {
        rect(gg, x, y, 9F, 1F, ink);
        rect(gg, x, y + 8F, 9F, 1F, ink);
        rect(gg, x, y, 1F, 9F, ink);
        rect(gg, x + 8F, y, 1F, 9F, ink);
        rect(gg, x + 2F, y + 2F, 2F, 2F, ink);
        rect(gg, x + 2F, y + 6F, 5F, 1F, ink);
    }

    private void drawAlignIcon(final GuiGraphics gg, final String prop, final int index, final float x,
                               final float y, final int ink) {
        // 水平对齐：三条横线按档位左/中/右缩进；垂直对齐改用竖排
        final boolean vertical = "valign".equals(prop);
        for (int line = 0; line < 3; line++) {
            final float len = line == 1 ? 4F : 7F;
            final float offset = switch (index) {
                case 0 -> 0F;
                case 1 -> (7F - len) / 2F;
                default -> 7F - len;
            };
            if (vertical) {
                rect(gg, x + line * 3F, y + offset, 1F, len, ink);
            } else {
                rect(gg, x + offset, y + line * 3F, len, 1F, ink);
            }
        }
    }

    /** 图层行上的组标记：两个相连的小方块。 */
    private void drawGroupIcon(final GuiGraphics gg, final float x, final float y, final int ink) {
        rect(gg, x, y, 3F, 3F, ink);
        rect(gg, x + 4F, y, 3F, 3F, ink);
        rect(gg, x + 3F, y + 1F, 1F, 1F, ink);
    }

    /** 图层行上的锁标记。 */
    private void drawLockIcon(final GuiGraphics gg, final float x, final float y, final int ink) {
        rect(gg, x + 1F, y, 3F, 1F, ink);
        rect(gg, x, y + 1F, 1F, 2F, ink);
        rect(gg, x + 4F, y + 1F, 1F, 2F, ink);
        rect(gg, x, y + 3F, 5F, 4F, ink);
    }

    /** 多选图标：两个叠放的方框。 */
    private void drawMultiIcon(final GuiGraphics gg, final float x, final float y, final int ink) {
        drawRectIcon(gg, x, y, ink);
        rect(gg, x + 2F, y + 2F, 7F, 1F, ink);
        rect(gg, x + 2F, y + 7F, 7F, 1F, ink);
        rect(gg, x + 2F, y + 2F, 1F, 6F, ink);
        rect(gg, x + 8F, y + 2F, 1F, 6F, ink);
    }

    /** 对齐 / 分布按钮组：右对齐到属性面板右界，按钮 13×13、间隔 3。 */
    private static final float ARRANGE_GAP = 3F;

    private static int arrangeCount(final String group) {
        return "align".equals(group) ? 6 : 2;
    }

    private static float arrangeStart(final String group) {
        final int count = arrangeCount(group);
        return SignPropPanel.PROP_RIGHT - (count * SignPropPanel.MINI + (count - 1) * ARRANGE_GAP);
    }

    private boolean arrangeEnabled(final String group) {
        return selection.size() >= ("distribute".equals(group) ? 3 : 2);
    }

    private void drawArrangeButtons(final GuiGraphics gg, final float mx, final float my,
                                    final SignPropPanel.Row row) {
        final String group = row.extra();
        final int count = arrangeCount(group);
        final float start = arrangeStart(group);
        final boolean enabled = arrangeEnabled(group);
        for (int index = 0; index < count; index++) {
            final float bx = start + index * (SignPropPanel.MINI + ARRANGE_GAP);
            final boolean hovered = enabled && hit(mx, my, bx, row.y(), SignPropPanel.MINI,
                    SignPropPanel.MINI);
            rect(gg, bx, row.y(), SignPropPanel.MINI, SignPropPanel.MINI,
                    enabled ? (hovered ? ED_ROW_HOVER : ED_ROW) : ED_FIELD_BORDER);
            drawArrangeIcon(gg, group, index, bx + 3F, row.y() + 3F, enabled ? ED_INK : ED_DISABLED);
        }
    }

    /** 对齐 / 分布的小图标：7×7 像素画。 */
    private void drawArrangeIcon(final GuiGraphics gg, final String group, final int index, final float x,
                                 final float y, final int ink) {
        if ("distribute".equals(group)) {
            if (index == 0) {
                rect(gg, x, y + 1F, 1F, 7F, ink);
                rect(gg, x + 3F, y + 1F, 1F, 7F, ink);
                rect(gg, x + 6F, y + 1F, 1F, 7F, ink);
            } else {
                rect(gg, x, y, 7F, 1F, ink);
                rect(gg, x, y + 3F, 7F, 1F, ink);
                rect(gg, x, y + 6F, 7F, 1F, ink);
            }
            return;
        }
        switch (index) {
            case 0 -> {     // 左对齐
                rect(gg, x, y, 1F, 7F, ink);
                rect(gg, x + 1F, y + 1F, 6F, 1F, ink);
                rect(gg, x + 1F, y + 4F, 4F, 1F, ink);
            }
            case 1 -> {     // 水平居中
                rect(gg, x + 3F, y, 1F, 7F, ink);
                rect(gg, x + 1F, y + 1F, 5F, 1F, ink);
                rect(gg, x + 2F, y + 4F, 3F, 1F, ink);
            }
            case 2 -> {     // 右对齐
                rect(gg, x + 6F, y, 1F, 7F, ink);
                rect(gg, x + 1F, y + 1F, 6F, 1F, ink);
                rect(gg, x + 3F, y + 4F, 4F, 1F, ink);
            }
            case 3 -> {     // 顶对齐
                rect(gg, x, y, 7F, 1F, ink);
                rect(gg, x + 1F, y + 1F, 1F, 6F, ink);
                rect(gg, x + 4F, y + 1F, 1F, 4F, ink);
            }
            case 4 -> {     // 垂直居中
                rect(gg, x, y + 3F, 7F, 1F, ink);
                rect(gg, x + 1F, y + 1F, 1F, 5F, ink);
                rect(gg, x + 4F, y + 2F, 1F, 3F, ink);
            }
            default -> {    // 底对齐
                rect(gg, x, y + 6F, 7F, 1F, ink);
                rect(gg, x + 1F, y + 1F, 1F, 6F, ink);
                rect(gg, x + 4F, y + 3F, 1F, 4F, ink);
            }
        }
    }

    private void checkboxLight(final GuiGraphics gg, final float x, final float y, final boolean on) {
        if (!on) {
            rect(gg, x, y, CHECK_SIZE, CHECK_SIZE, ED_FIELD_BORDER);
            return;
        }
        rect(gg, x, y, CHECK_SIZE, CHECK_SIZE, ED_CHECK_BORDER);
        rect(gg, x + 1F, y + 1F, CHECK_SIZE - 2F, CHECK_SIZE - 2F, ED_CHECK_ON);
        // 2px 粗的白勾，深色底上足够明显
        rect(gg, x + 1F, y + 3F, 1F, 2F, ED_PAPER);
        rect(gg, x + 2F, y + 4F, 1F, 2F, ED_PAPER);
        rect(gg, x + 3F, y + 3F, 1F, 2F, ED_PAPER);
        rect(gg, x + 4F, y + 2F, 1F, 2F, ED_PAPER);
        rect(gg, x + 5F, y + 1F, 1F, 2F, ED_PAPER);
    }

    private Component ellipsis(final String value, final float maxWidth) {
        if (textWidth(Component.literal(value), F_HEAD) <= maxWidth) {
            return Component.literal(value);
        }
        String text = value;
        while (!text.isEmpty() && textWidth(Component.literal(text + "…"), F_HEAD) > maxWidth) {
            text = text.substring(0, text.length() - 1);
        }
        return Component.literal(text + "…");
    }

    private static String typeNameKey(final SignElement element) {
        if (element instanceof SignElement.Text) {
            return "gui.trdm.signeditor.type.text";
        }
        if (element instanceof SignElement.Rect rect) {
            return rect.isLine() ? "gui.trdm.signeditor.type.line" : "gui.trdm.signeditor.type.rect";
        }
        if (element instanceof SignElement.Image) {
            return "gui.trdm.signeditor.type.image";
        }
        if (element instanceof SignElement.Shape shape) {
            return "gui.trdm.signeditor.type." + shape.kind.id;
        }
        if (element instanceof SignElement.Badge) {
            return "gui.trdm.signeditor.type.badge";
        }
        return "gui.trdm.signeditor.type.unknown";
    }

    private static String fitNameKey(final int index) {
        return index == 0 ? "gui.trdm.signeditor.fit.none" : "gui.trdm.signeditor.fit.shrink";
    }

    // ===== 点击 =====

    @Override
    protected boolean clickPage(final float mx, final float my) {
        if (confirmClose) {
            return clickConfirm(mx, my);
        }
        if (colorTargetProp != null) {
            return clickColorPicker(mx, my);
        }
        if (openMenu != null) {
            final boolean handled = clickMenu(mx, my);
            openMenu = null;
            if (handled) {
                return true;
            }
        }
        // 侧栏多行框编辑：点到属性面板以外的地方先提交，避免继续吞拖动
        if (boxActive && !boxCanvasCaret
                && !hit(mx, my, SignPropPanel.PANEL_X, SignPropPanel.PANEL_Y, SignPropPanel.PANEL_W,
                SignPropPanel.PANEL_H)) {
            commitBox();
        }
        // 画布内编辑：点文字框里的任意位置只挪光标；点别处先提交再走原逻辑
        if (boxActive && boxCanvasCaret) {
            final SignElement editing = doc.byId(boxTargetId);
            if (editing instanceof SignElement.Text text && hit(mx, my, canvasX(), CANVAS_Y, viewW(), viewH())
                    && insideTextBox(text, mx, my)) {
                placeCanvasCaret(text, mx, my, hasShiftDown());
                return true;
            }
            commitBox();
        }
        if (clickTopBar(mx, my) || clickLeftColumn(mx, my) || clickToolbar(mx, my)
                || clickCanvas(mx, my) || clickPropPanel(mx, my)) {
            return true;
        }
        // 画布外点击取消选择（UI 方案 §4）
        if (!selection.isEmpty()) {
            select(null);
            return true;
        }
        return false;
    }

    private boolean clickConfirm(final float mx, final float my) {
        final float x = (DESIGN_W - 300F) / 2F;
        final float y = (DESIGN_H - 96F) / 2F;
        for (int index = 0; index < 3; index++) {
            final float bx = x + 10F + index * 94F;
            if (hit(mx, my, bx, y + 60F, 88F, 24F)) {
                confirmClose = false;
                switch (index) {
                    case 0 -> save();
                    case 1 -> onClose();
                    default -> {
                        // 继续编辑
                    }
                }
                return true;
            }
        }
        // 点弹窗外＝继续编辑
        confirmClose = false;
        return true;
    }

    private boolean clickTopBar(final float mx, final float my) {
        final Menu[] menus = {Menu.FILE, Menu.EDIT, Menu.HELP};
        final String[] labels = {"gui.trdm.signeditor.menu.file", "gui.trdm.signeditor.menu.edit",
                "gui.trdm.signeditor.menu.help"};
        for (int index = 0; index < menus.length; index++) {
            final float width = Math.max(MENU_W,
                    textWidth(Component.translatable(labels[index]), F_MENU) + 10F);
            if (hit(mx, my, MENU_X[index] - 3F, MENU_Y - 2F, width, MENU_H)) {
                openMenu = openMenu == menus[index] ? null : menus[index];
                return true;
            }
        }
        for (int index = 0; index < BTN_X.length; index++) {
            if (hit(mx, my, BTN_X[index], BTN_Y, BTN_W, BTN_H)) {
                if (index == 0) {
                    save();
                } else {
                    requestClose();
                }
                return true;
            }
        }
        return false;
    }

    private boolean clickLeftColumn(final float mx, final float my) {
        if (hit(mx, my, COL_L_X, COL_TOP, COL_L_W, CANVAS_SET_H)) {
            if (hit(mx, my, SWATCH_X, BG_ROW_Y - 1F, SWATCH_W, SWATCH_H)) {
                openColorPicker(BG_PROP, SWATCH_X, BG_ROW_Y + SWATCH_H);
                return true;
            }
            if (hit(mx, my, COL_L_X + 5F, VIEW_OPT_ROW_Y, 50F, 13F)) {
                gridOn = !gridOn;
                return true;
            }
            if (hit(mx, my, COL_L_X + 62F, VIEW_OPT_ROW_Y, 50F, 13F)) {
                snapOn = !snapOn;
                return true;
            }
            return true;
        }
        if (!hit(mx, my, COL_L_X, LAYER_Y, COL_L_W, LAYER_H) || my < LAYER_ROW_Y0 - 1F) {
            return hit(mx, my, COL_L_X, LAYER_Y, COL_L_W, LAYER_H);
        }
        final List<SignElement> reversed = new ArrayList<>(doc.elements);
        Collections.reverse(reversed);
        final int index = (int) ((my - LAYER_ROW_Y0 + layerScroll) / LAYER_ROW_H);
        final float rowY = LAYER_ROW_Y0 + index * LAYER_ROW_H - layerScroll;
        if (index < 0 || rowY + LAYER_ROW_FILL < LAYER_ROW_Y0 - 1F || rowY > LAYER_BOTTOM) {
            return true;
        }
        if (index >= reversed.size()) {
            // 末行「插入贴图素材」
            if (index == reversed.size()) {
                openTexturePicker(null, false);
            }
            return true;
        }
        final SignElement element = reversed.get(index);
        final long now = System.currentTimeMillis();
        // Shift 点图层行＝加选 / 减选（多选，UI 方案 §5.2）
        if (hasShiftDown()) {
            toggleSelection(element.id);
            lastLayerClick = now;
            return true;
        }
        if (!isSelected(element.id) || isMulti()) {
            select(element.id);
        } else if (element instanceof SignElement.Text text && now - lastLayerClick < DOUBLE_CLICK_MS) {
            // 双击文本行＝聚焦内容框（主规划 §7.2）
            beginBox(text);
        }
        lastLayerClick = now;
        if (!boxVisible() && !isMulti()) {
            layerDragId = element.id;
            layerDragMouseY = my;
            layerDragActive = false;
            layerDragChanged = false;
        }
        return true;
    }

    private boolean clickToolbar(final float mx, final float my) {
        if (!hit(mx, my, TOOLBAR_X, TOOLBAR_Y, TOOLBAR_W, TOOLBAR_H)) {
            return false;
        }
        final int slot = (int) ((mx - TOOLBAR_X) / TOOL_SLOT_W);
        final Tool[] tools = Tool.values();
        if (slot < 0 || slot >= tools.length) {
            return true;
        }
        tool = tools[slot];
        openMenu = switch (tool) {
            case SHAPE -> Menu.SHAPE;
            case TEXT -> Menu.TEXT;
            case IMAGE -> Menu.IMAGE;
            case SELECT -> null;
        };
        return true;
    }

    private boolean clickCanvas(final float mx, final float my) {
        // 表头条：缩放 −/+
        if (hit(mx, my, headerX(), COL_TOP, headerW(), BOARD_HEAD_H)) {
            final float zoomBtnY = COL_TOP + 2F;
            if (hit(mx, my, zoomMinusX(), zoomBtnY, SignPropPanel.MINI, SignPropPanel.MINI)) {
                setZoom(zoomIndex - 1);
            } else if (hit(mx, my, zoomPlusX(), zoomBtnY, SignPropPanel.MINI, SignPropPanel.MINI)) {
                setZoom(zoomIndex + 1);
            }
            return true;
        }
        if (!hit(mx, my, canvasX(), CANVAS_Y, viewW(), viewH())) {
            return false;
        }
        if (spaceDown) {
            drag = Drag.PAN;
            return true;
        }
        final float unitX = designToUnitX(mx);
        final float unitY = designToUnitY(my);

        // 先判旋转手柄 / 缩放手柄；都按元素本地（未旋转）坐标命中
        final SignElement current = selected();
        if (tool == Tool.SELECT && current != null && !isMulti() && !current.locked) {
            final float[] local = toLocalDesign(current, mx, my);
            final int x = Math.round(unitToDesignX(current.x));
            final int y = Math.round(unitToDesignY(current.y));
            final int w = Math.round(current.w * zoom());
            final int h = Math.round(current.h * zoom());
            final SignCanvas.Handle handle = SignCanvas.hitHandle(local[0], local[1], x, y, w, h);
            if (handle != null) {
                beginResize(current, handle, unitX, unitY);
                return true;
            }
        }
        final boolean shift = hasShiftDown();
        // 命中元素：从上往下（数组倒序＝图层顺序）
        for (int index = doc.elements.size() - 1; index >= 0; index--) {
            final SignElement element = doc.elements.get(index);
            if (element.contains(unitX, unitY)) {
                final long now = System.currentTimeMillis();
                // Shift 点元素＝加选 / 减选，不进入拖动
                if (shift) {
                    toggleSelection(element.id);
                    lastCanvasClick = now;
                    return true;
                }
                final boolean already = isSelected(element.id);
                if (!already) {
                    select(element.id);
                }
                if (element.locked) {
                    lastCanvasClick = now;
                    return true;
                }
                if (element instanceof SignElement.Text text && already
                        && now - lastCanvasClick < DOUBLE_CLICK_MS) {
                    // 多选里双击文本＝收拢到这一层并进入画布内原地编辑
                    if (isMulti()) {
                        select(text.id);
                    }
                    if (boxActive && text.id.equals(boxTargetId)) {
                        // 已经在侧栏框里编辑：只把光标切到画布，不要重置撤销快照
                        boxCanvasCaret = true;
                    } else {
                        beginBox(text, true);
                    }
                    placeCanvasCaret(text, mx, my);
                } else {
                    // 点已选中的元素（含多选）＝整组拖动，不清掉其它选中项
                    beginMove(element, unitX, unitY);
                }
                lastCanvasClick = now;
                return true;
            }
        }
        lastCanvasClick = System.currentTimeMillis();
        if (tool == Tool.SELECT) {
            // 空白处按下＝框选起点；Shift 框选为追加
            if (boxActive) {
                commitBox();
            }
            marqueeAdditive = shift;
            if (!shift) {
                select(null);
            }
            drag = Drag.MARQUEE;
            marqueeStartX = mx;
            marqueeStartY = my;
            marqueeEndX = mx;
            marqueeEndY = my;
            return true;
        }
        select(null);
        return true;
    }

    private boolean clickPropPanel(final float mx, final float my) {
        if (!hit(mx, my, SignPropPanel.PANEL_X, SignPropPanel.PANEL_Y, SignPropPanel.PANEL_W,
                SignPropPanel.PANEL_H)) {
            return false;
        }
        final SignElement element = selected();
        if (element == null) {
            return true;
        }
        // 底部操作按钮
        if (hit(mx, my, SignPropPanel.PROP_X, SignPropPanel.ACTION_Y,
                SignPropPanel.PROP_RIGHT - SignPropPanel.PROP_X, SignPropPanel.FIELD_H)) {
            switch ((int) ((mx - SignPropPanel.PROP_X) / (SignPropPanel.FIELD_W + 4F))) {
                case 0 -> moveLayer(true);
                case 1 -> moveLayer(false);
                case 2 -> duplicateSelected();
                case 3 -> deleteSelected();
                default -> {
                }
            }
            return true;
        }
        // 行命中要减去滚动偏移
        final float localY = my + propScroll;
        final List<SignPropPanel.Row> rows = isMulti()
                ? SignPropPanel.buildMulti(multiOpacityMixed())
                : SignPropPanel.build(element, overflowKey(element));
        for (final SignPropPanel.Row row : rows) {
            if (!hit(mx, localY, SignPropPanel.PROP_X - 2F, row.y(),
                    SignPropPanel.PROP_RIGHT - SignPropPanel.PROP_X + 4F,
                    Math.max(row.h(), SignPropPanel.PROP_ROW))) {
                continue;
            }
            if (isMulti()) {
                clickMultiRow(row, mx, localY);
            } else {
                clickRow(element, row, mx, localY);
            }
            return true;
        }
        return true;
    }

    /** 批量上移 / 下移一层（多选整组一起动）。 */
    private void moveLayer(final boolean up) {
        snapshotUndo();
        final boolean changed = isMulti()
                ? (up ? doc.raiseAll(selection) : doc.lowerAll(selection))
                : (up ? doc.moveUp(selectedId) : doc.moveDown(selectedId));
        if (changed) {
            dirty = true;
        } else {
            undoStack.pollLast();
        }
    }

    /** 多选属性表的点击：位置整体平移 / 共同不透明度 / 对齐分布。 */
    private void clickMultiRow(final SignPropPanel.Row row, final float mx, final float localY) {
        switch (row.kind()) {
            case PAIR -> {
                final boolean second = mx >= SignPropPanel.PAIR_X2;
                beginMultiValueField(second ? row.prop2() : row.prop(),
                        second ? SignPropPanel.PAIR_X2 : SignPropPanel.PAIR_X1, row.y() - propScroll);
            }
            case NUMBER -> {
                if (!"mixed".equals(row.extra())) {
                    beginMultiOpacityField(row.y() - propScroll);
                }
            }
            case MULTI_ALIGN -> {
                final String group = row.extra();
                if (!arrangeEnabled(group)) {
                    return;
                }
                final float start = arrangeStart(group);
                final int count = arrangeCount(group);
                for (int index = 0; index < count; index++) {
                    final float bx = start + index * (SignPropPanel.MINI + ARRANGE_GAP);
                    if (hit(mx, localY, bx, row.y(), SignPropPanel.MINI, SignPropPanel.MINI)) {
                        applyArrange(group, index);
                        return;
                    }
                }
            }
            default -> {
                // 类型 / 只读大小 / 提示行：不响应
            }
        }
    }

    /** 对齐（0–5）或等距分布（0 水平 / 1 垂直），整组只入一次撤销。 */
    private void applyArrange(final String group, final int index) {
        final List<SignElement> elements = selectedElements();
        final String before = doc.toJsonString();
        if ("align".equals(group)) {
            final SignArrange.Align[] values = SignArrange.Align.values();
            SignArrange.align(elements, values[Math.max(0, Math.min(values.length - 1, index))]);
        } else {
            SignArrange.distribute(elements, index == 0 ? SignArrange.Distribute.HORIZONTAL
                    : SignArrange.Distribute.VERTICAL);
        }
        for (final SignElement element : elements) {
            element.clamp();
        }
        if (doc.toJsonString().equals(before)) {
            return;
        }
        undoStack.addLast(before);
        trimUndo();
        redoStack.clear();
        dirty = true;
    }

    private void clickRow(final SignElement element, final SignPropPanel.Row row, final float mx,
                          final float localY) {
        // 点到别的字段＝多行框失焦，先把内容提交掉（避免边打字边改属性时数据打架）
        if (boxActive && row.kind() != SignPropPanel.Kind.BOX) {
            commitBox();
        }
        switch (row.kind()) {
            case COLOR -> openColorPicker(row.prop(), SignPropPanel.COLOR_X,
                    row.y() - propScroll + SignPropPanel.FIELD_H);
            case PAIR -> {
                final boolean second = mx >= SignPropPanel.PAIR_X2;
                beginValueField(element, second ? row.prop2() : row.prop(),
                        second ? SignPropPanel.PAIR_X2 : SignPropPanel.PAIR_X1, row.y() - propScroll);
            }
            case NUMBER -> beginValueField(element, row.prop(), SignPropPanel.NUM_X, row.y() - propScroll);
            case STEPPER -> {
                final float plusX = SignPropPanel.PROP_RIGHT - SignPropPanel.MINI;
                final float valueX = plusX - SignPropPanel.FIELD_W - 2F;
                final float minusX = valueX - SignPropPanel.MINI - 2F;
                final float screenY = row.y() - propScroll;
                if (hit(mx, localY, minusX, row.y(), SignPropPanel.MINI, SignPropPanel.MINI)) {
                    stepEnum(element, row.prop(), false);
                } else if (hit(mx, localY, plusX, row.y(), SignPropPanel.MINI, SignPropPanel.MINI)) {
                    stepEnum(element, row.prop(), true);
                } else {
                    beginValueField(element, row.prop(), valueX, screenY);
                }
            }
            case SEGMENT -> {
                final int count = Integer.parseInt(row.extra());
                for (int index = 0; index < count; index++) {
                    final float bx = SignPropPanel.PROP_RIGHT - (count - index) * (SignPropPanel.MINI + 3F);
                    if (hit(mx, localY, bx, row.y(), SignPropPanel.MINI, SignPropPanel.MINI)) {
                        setEnum(element, row.prop(), index);
                        return;
                    }
                }
            }
            case TWO -> {
                for (int index = 0; index < 2; index++) {
                    final float bx = SignPropPanel.PROP_RIGHT - (2 - index) * (SignPropPanel.FIELD_W + 4F);
                    if (hit(mx, localY, bx, row.y(), SignPropPanel.FIELD_W, SignPropPanel.FIELD_H)) {
                        setEnum(element, row.prop(), index);
                        return;
                    }
                }
            }
            case CHECK -> toggleProp(element, row.prop());
            case BUTTON -> {
                // 换图 / 框选源区域：都只对图片元素生效；线路徽章的选择线路按钮
                if (element instanceof SignElement.Image image) {
                    if ("crop".equals(row.prop())) {
                        openCrop(image);
                    } else {
                        openTexturePicker(image, false);
                    }
                } else if (element instanceof SignElement.Badge badge && "route".equals(row.prop())) {
                    openRoutePicker(badge);
                }
            }
            case INPUT -> beginField(fieldId(element, row.prop()), SignPropPanel.PROP_X + 2F,
                    row.y() - propScroll, BOX_W - 4F, SignPropPanel.FIELD_H,
                    SignPropPanel.read(element, row.prop()), SignElement.Badge.MAX_TEXT, F_HEAD,
                    value -> commitValue(element, row.prop(), value));
            case BOX -> {
                if (element instanceof SignElement.Text text) {
                    if (!(boxActive && text.id.equals(boxTargetId))) {
                        // 已经在这个框里编辑时不要重置撤销快照，只挪光标/扩选
                        beginBox(text);
                    }
                    placeCaret(mx, localY, row.y(), hasShiftDown());
                }
            }
            case TEXT -> {
                // 图片源路径：点一下复制到剪贴板（UI 方案 §5.2）；状态行只读
                if (element instanceof SignElement.Image image && "src".equals(row.extra())) {
                    Minecraft.getInstance().keyboardHandler.setClipboard(image.src);
                }
            }
            case TYPE, DIM -> {
                // 类型行 / v1.5 未开放字段，不响应
            }
        }
    }

    /** 勾选框类属性：翻转一次并入撤销栈。 */
    private void toggleProp(final SignElement element, final String prop) {
        final String before = doc.toJsonString();
        if (SignPropPanel.write(element, prop, "")) {
            undoStack.addLast(before);
            trimUndo();
            redoStack.clear();
            dirty = true;
        }
    }

    private void stepEnum(final SignElement element, final String prop, final boolean forward) {
        final String before = doc.toJsonString();
        if (SignPropPanel.cycle(element, prop, forward)) {
            undoStack.addLast(before);
            trimUndo();
            redoStack.clear();
            dirty = true;
            if ("size".equals(prop)) {
                fitTextHeight(element);
            }
        }
    }

    private void setEnum(final SignElement element, final String prop, final int index) {
        if (SignPropPanel.segmentIndex(element, prop) == index) {
            return;
        }
        final String before = doc.toJsonString();
        for (int step = 0; step < 3 && SignPropPanel.segmentIndex(element, prop) != index; step++) {
            SignPropPanel.cycle(element, prop, true);
        }
        undoStack.addLast(before);
        trimUndo();
        redoStack.clear();
        dirty = true;
    }

    private void beginValueField(final SignElement element, final String prop, final float x, final float y) {
        final boolean percent = "opacity".equals(prop);
        beginField(fieldId(element, prop), x + 2F, y, SignPropPanel.FIELD_W - (percent ? 10F : 4F),
                SignPropPanel.FIELD_H, SignPropPanel.read(element, prop), percent ? 6 : 8, F_HEAD,
                value -> commitValue(element, prop, value));
    }

    /**
     * 多选位置字段：输入的是主选中元素的新坐标，提交时换算成增量，
     * 整组一起平移（保持相对位置），只入一次撤销。
     */
    private void beginMultiValueField(final String prop, final float x, final float y) {
        final SignElement primary = selected();
        if (primary == null) {
            return;
        }
        beginField(fieldId(primary, prop), x + 2F, y, SignPropPanel.FIELD_W - 4F,
                SignPropPanel.FIELD_H, SignPropPanel.read(primary, prop), 8, F_HEAD,
                value -> commitMultiPosition(primary, prop, value));
    }

    private void commitMultiPosition(final SignElement primary, final String prop, final String raw) {
        final Float number = SignFormat.parseUnit(raw);
        if (number == null) {
            flashProp = prop;
            flashUntil = System.currentTimeMillis() + 600L;
            return;
        }
        final float anchor = "x".equals(prop) ? primary.x : primary.y;
        final float delta = number - anchor;
        if (Math.abs(delta) < 0.0001F) {
            return;
        }
        final String before = doc.toJsonString();
        for (final SignElement element : selectedElements()) {
            if ("x".equals(prop)) {
                element.x += delta;
            } else {
                element.y += delta;
            }
            element.clamp();
        }
        undoStack.addLast(before);
        trimUndo();
        redoStack.clear();
        dirty = true;
    }

    /** 多选不透明度：所有选中元素统一设成同一档（只有一致时才可编辑）。 */
    private void beginMultiOpacityField(final float y) {
        final SignElement primary = selected();
        if (primary == null) {
            return;
        }
        beginField(fieldId(primary, "opacity"), SignPropPanel.NUM_X + 2F, y,
                SignPropPanel.FIELD_W - 10F, SignPropPanel.FIELD_H,
                SignPropPanel.read(primary, "opacity"), 6, F_HEAD, this::commitMultiOpacity);
    }

    private void commitMultiOpacity(final String raw) {
        final Float percent = SignFormat.parsePercent(raw);
        if (percent == null) {
            flashProp = "opacity";
            flashUntil = System.currentTimeMillis() + 600L;
            return;
        }
        final String before = doc.toJsonString();
        for (final SignElement element : selectedElements()) {
            SignPropPanel.write(element, "opacity", raw);
        }
        if (doc.toJsonString().equals(before)) {
            return;
        }
        undoStack.addLast(before);
        trimUndo();
        redoStack.clear();
        dirty = true;
    }

    /**
     * 改字号后把文本框高度撑到“按新字号排版出来的实际高度”。
     * 否则默认 40×10 的框在 shrink 下会把 2/3/4 档又缩回去，看起来像字号按钮没反应。
     */
    private void fitTextHeight(final SignElement element) {
        if (!(element instanceof SignElement.Text text)) {
            return;
        }
        final int maxWidth = SignLayout.maxFontWidth(text, text.size);
        final int lines = Math.max(1, SignLayout.splitLines(font, text.text, maxWidth).size());
        final float needed = SignLayout.contentHeight(lines, text.size, text.lineGap);
        if (needed > text.h) {
            text.h = Math.min(SignElement.MAX_BOX_Y, needed);
            text.clamp();
        }
        dirty = true;
    }

    /** 提交字段：成功则在改动前快照入栈；失败回退（未改动）并闪红（UI 方案 §5.3）。 */
    private void commitValue(final SignElement element, final String prop, final String raw) {
        final String before = doc.toJsonString();
        if (SignPropPanel.write(element, prop, raw)) {
            // 源区域字段再按本机贴图的实际尺寸收一次，避免输入越界后采样到别的区域
            if (element instanceof SignElement.Image image
                    && ("u".equals(prop) || "v".equals(prop) || "sw".equals(prop) || "sh".equals(prop))) {
                clampImageRegion(image);
            }
            undoStack.addLast(before);
            trimUndo();
            redoStack.clear();
            dirty = true;
            if ("size".equals(prop)) {
                fitTextHeight(element);
            }
        } else {
            flashProp = prop;
            flashUntil = System.currentTimeMillis() + 600L;
        }
    }

    private boolean clickMenu(final float mx, final float my) {
        final String[] items = menuItems(openMenu);
        final boolean[] enabled = menuEnabled(openMenu);
        final float[] geometry = menuGeometry(openMenu, items.length);
        final float x = geometry[0];
        final float y = geometry[1];
        final float width = geometry[2];
        if (!hit(mx, my, x, y, width, items.length * MENU_ITEM_H + 4F)) {
            return false;
        }
        final int index = (int) ((my - y - 2F) / MENU_ITEM_H);
        if (index < 0 || index >= items.length || !enabled[index]) {
            return true;
        }
        runMenuItem(openMenu, index);
        return true;
    }

    private void runMenuItem(final Menu menu, final int index) {
        switch (menu) {
            case FILE -> {
                switch (index) {
                    case 0 -> save();
                    case 1 -> openImport();
                    case 2 -> openExport();
                    case 3 -> copyDesign();
                    case 4 -> pasteDesign();
                    default -> requestClose();
                }
            }
            case EDIT -> {
                switch (index) {
                    case 0 -> undo();
                    case 1 -> redo();
                    case 2 -> duplicateSelected();
                    case 3 -> deleteSelected();
                    case 4 -> groupSelected();
                    case 5 -> ungroupSelected();
                    case 6 -> gridOn = !gridOn;
                    case 7 -> snapOn = !snapOn;
                    default -> {
                    }
                }
            }
            case SHAPE -> {
                switch (index) {
                    case 0 -> addRect(false);
                    case 1 -> addRect(true);
                    case 2 -> addShape(SignElement.Shape.Kind.TRIANGLE);
                    case 3 -> addShape(SignElement.Shape.Kind.CIRCLE);
                    case 4 -> addShape(SignElement.Shape.Kind.RING);
                    case 5 -> addShape(SignElement.Shape.Kind.ARROW);
                    case 6 -> addBadge();
                    default -> {
                    }
                }
            }
            case TEXT -> addText();
            case IMAGE -> {
                if (index == 0) {
                    openTexturePicker(null, false);
                } else {
                    openTexturePicker(null, true);
                }
            }
            case HELP -> {
                // 快捷键与可读性提示见 UI 方案 §6 / 主规划 §5.6，v1 不另开界面
            }
        }
    }

    private boolean clickColorPicker(final float mx, final float my) {
        final float[] geometry = pickerGeometry();
        final float x = geometry[0];
        final float y = geometry[1];
        if (!hit(mx, my, x, y, PICK_W, PICK_H)) {
            closeColorPicker();
            return true;
        }
        for (int index = 0; index < SignColor.PALETTE.length; index++) {
            final float cx = x + PICK_PAD + index % PICK_COLS * PICK_STEP;
            final float cy = y + PICK_PAD + index / PICK_COLS * PICK_STEP;
            if (hit(mx, my, cx, cy, PICK_CELL, PICK_CELL)) {
                applyPickedColor(SignColor.PALETTE[index]);
                closeColorPicker();
                return true;
            }
        }
        if (hit(mx, my, x + PICK_PAD, pickerFieldY(), PICK_W - PICK_PAD * 2F, SignPropPanel.FIELD_H)) {
            beginField(HEX_FIELD, x + PICK_PAD + 2F, pickerFieldY(), PICK_W - PICK_PAD * 2F - 4F,
                    SignPropPanel.FIELD_H, SignColor.formatRgb(currentPickerColor()), 7, F_HEAD,
                    this::applyHexColor);
        }
        return true;
    }

    private void openColorPicker(final String prop, final float x, final float y) {
        colorTargetProp = prop;
        colorTargetId = BG_PROP.equals(prop) ? null : selectedId;
        colorX = x - PICK_W + SWATCH_W;
        colorY = y + 2F;
    }

    private void closeColorPicker() {
        colorTargetProp = null;
        colorTargetId = null;
    }

    private void applyPickedColor(final int rgb) {
        snapshotUndo();
        if (BG_PROP.equals(colorTargetProp)) {
            doc.bg = rgb | 0xFF000000;
        } else {
            final SignElement element = doc.byId(colorTargetId);
            if (element != null) {
                SignPropPanel.write(element, colorTargetProp, SignColor.formatRgb(rgb));
            }
        }
        dirty = true;
    }

    private void applyHexColor(final String raw) {
        final Integer rgb = SignFormat.parseRgb(raw);
        if (rgb == null) {
            flashProp = "hex";
            flashUntil = System.currentTimeMillis() + 600L;
            return;
        }
        applyPickedColor(rgb);
    }

    // ===== 选择 / 拖拽 =====

    private void select(final String id) {
        if (id == null) {
            if (selection.isEmpty()) {
                return;
            }
            // 切换前先提交在编辑的内容（UI 方案 §5.3）
            commitBox();
            endField(true);
            selection.clear();
            selectedId = null;
            propScroll = 0F;
            return;
        }
        if (selection.size() == 1 && selection.contains(id)) {
            return;
        }
        commitBox();
        endField(true);
        selection.clear();
        addGroupMembers(id, selection);
        selectedId = id;
        propScroll = 0F;
    }

    /** 把 id 所在组的全部成员加进 target；没有组就只加自己。 */
    private void addGroupMembers(final String id, final java.util.LinkedHashSet<String> target) {
        final SignElement element = doc.byId(id);
        if (element == null) {
            return;
        }
        if (element.group == null || element.group.isEmpty()) {
            target.add(id);
            return;
        }
        for (final SignElement item : doc.elements) {
            if (element.group.equals(item.group)) {
                target.add(item.id);
            }
        }
    }

    private List<SignElement> groupMembers(final String group) {
        final List<SignElement> members = new ArrayList<>();
        if (group == null || group.isEmpty()) {
            return members;
        }
        for (final SignElement item : doc.elements) {
            if (group.equals(item.group)) {
                members.add(item);
            }
        }
        return members;
    }

    /** Shift 加选 / 减选（画布与图层列表共用）。 */
    private void toggleSelection(final String id) {
        if (id == null) {
            return;
        }
        commitBox();
        endField(true);
        final SignElement element = doc.byId(id);
        final List<String> members = new ArrayList<>();
        if (element != null && element.group != null && !element.group.isEmpty()) {
            for (final SignElement item : groupMembers(element.group)) {
                members.add(item.id);
            }
        } else {
            members.add(id);
        }
        final boolean allSelected = selection.containsAll(members);
        if (allSelected) {
            selection.removeAll(members);
            if (!selection.contains(selectedId)) {
                selectedId = selection.isEmpty() ? null : lastOf(selection);
            }
        } else {
            selection.addAll(members);
            selectedId = id;
        }
        propScroll = 0F;
    }

    private void beginMove(final SignElement element, final float unitX, final float unitY) {
        drag = Drag.MOVE;
        guideX = Float.NaN;
        guideY = Float.NaN;
        pendingSnapshot = doc.toJsonString();
        dragStartUnitX = unitX;
        dragStartUnitY = unitY;
        dragAnchorId = element.id;
        dragAnchorX = element.x;
        dragAnchorY = element.y;
        dragElements.clear();
        dragElementOrigins.clear();
        final List<SignElement> moving = new ArrayList<>();
        for (final SignElement item : selectedElements()) {
            if (!item.locked) {
                moving.add(item);
            }
        }
        if (moving.isEmpty()) {
            drag = Drag.NONE;
            pendingSnapshot = null;
            return;
        }
        for (final SignElement item : moving) {
            dragElements.add(item);
            dragElementOrigins.add(new float[]{item.x, item.y});
        }
    }

    private void beginResize(final SignElement element, final SignCanvas.Handle handle, final float unitX,
                             final float unitY) {
        drag = Drag.RESIZE;
        guideX = Float.NaN;
        guideY = Float.NaN;
        dragHandle = handle;
        pendingSnapshot = doc.toJsonString();
        dragStartUnitX = unitX;
        dragStartUnitY = unitY;
        dragOriginX = element.x;
        dragOriginY = element.y;
        dragOriginW = element.w;
        dragOriginH = element.h;
        dragOriginRadius = element instanceof SignElement.Badge badge ? badge.radius : 0;
        resizePressAt = System.currentTimeMillis();
        resizePressX = unitX;
        resizePressY = unitY;
        resizeMoved = false;
    }

    private void beginRotate(final SignElement element, final float mx, final float my) {
        drag = Drag.ROTATE;
        guideX = Float.NaN;
        guideY = Float.NaN;
        pendingSnapshot = doc.toJsonString();
        rotateCentreX = unitToDesignX(element.x + element.w / 2F);
        rotateCentreY = unitToDesignY(element.y + element.h / 2F);
        rotateStartAngle = Math.atan2(my - rotateCentreY, mx - rotateCentreX);
        rotateStartRotation = element.rotation;
    }

    /** 设计坐标鼠标 → 元素未旋转时（绕中心反旋）的设计坐标。 */
    private float[] toLocalDesign(final SignElement element, final float mx, final float my) {
        final float cx = unitToDesignX(element.x + element.w / 2F);
        final float cy = unitToDesignY(element.y + element.h / 2F);
        if (element.rotation == 0F) {
            return new float[]{mx, my};
        }
        final double rad = Math.toRadians(-element.rotation);
        final float dx = mx - cx;
        final float dy = my - cy;
        return new float[]{(float) (cx + dx * Math.cos(rad) - dy * Math.sin(rad)),
                (float) (cy + dx * Math.sin(rad) + dy * Math.cos(rad))};
    }

    @Override
    public boolean mouseClicked(final double mouseX, final double mouseY, final int button) {
        if (button == 0) {
            // 新一次按下先清掉上一次可能没收到 release 的拖拽状态
            layerDragId = null;
            layerDragActive = false;
            layerDragChanged = false;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(final double mouseX, final double mouseY, final int button, final double dragX,
                                final double dragY) {
        final float mx = designX(mouseX);
        final float my = designY(mouseY);
        if (layerDragId != null && button == 0) {
            if (!layerDragActive && Math.abs(my - layerDragMouseY) > 4F) {
                layerDragActive = true;
            }
            if (layerDragActive) {
                dragLayer(my);
                return true;
            }
        }
        if (drag == Drag.PAN) {
            scrollX = clampScrollX(scrollX - (float) dragX);
            scrollY = clampScrollY(scrollY - (float) dragY);
            return true;
        }
        if (drag == Drag.MARQUEE) {
            marqueeEndX = mx;
            marqueeEndY = my;
            return true;
        }
        if (boxVisible() && boxCanvasCaret) {
            if (doc.byId(boxTargetId) instanceof SignElement.Text editing
                    && hit(mx, my, canvasX(), CANVAS_Y, viewW(), viewH())) {
                placeCanvasCaret(editing, mx, my, true);
            }
            return true;
        }
        if (boxVisible()) {
            placeCaret(mx, my + propScroll, boxY + propScroll, true);
            return true;
        }
        if (drag == Drag.ROTATE) {
            final SignElement element = selected();
            if (element != null) {
                final float angle = (float) Math.atan2(my - rotateCentreY, mx - rotateCentreX);
                float next = rotateStartRotation + (float) Math.toDegrees(angle - rotateStartAngle);
                if (hasShiftDown()) {
                    next = Math.round(next / 15F) * 15F;
                }
                element.rotation = next;
                element.clamp();
                dirty = true;
            }
            return true;
        }
        if (drag == Drag.MOVE && !dragElements.isEmpty()) {
            final float dx = designToUnitX(mx) - dragStartUnitX;
            final float dy = designToUnitY(my) - dragStartUnitY;
            float nx = dragAnchorX + dx;
            float ny = dragAnchorY + dy;
            final boolean lockY = hasShiftDown() && Math.abs(dx) > Math.abs(dy);
            final boolean lockX = hasShiftDown() && !lockY;
            if (lockY) {
                ny = dragAnchorY;
            } else if (lockX) {
                nx = dragAnchorX;
            }
            // 吸附只作用在基准元素上，再整组平移同样的增量，保持相对位置
            float moveX = snap(nx) - dragAnchorX;
            float moveY = snap(ny) - dragAnchorY;
            guideX = Float.NaN;
            guideY = Float.NaN;
            if (snapOn) {
                // 先按网格落位，再尝试对齐其它元素/画布中线的参考线
                final float[] bounds = dragBounds();
                final float[] hitX = lockX ? null : bestGuideX(bounds, moveX);
                if (hitX != null) {
                    moveX += hitX[0];
                    guideX = hitX[1];
                }
                final float[] hitY = lockY ? null : bestGuideY(bounds, moveY);
                if (hitY != null) {
                    moveY += hitY[0];
                    guideY = hitY[1];
                }
            }
            final float clampedX = clampGroupMove(moveX, true);
            final float clampedY = clampGroupMove(moveY, false);
            if (clampedX != moveX) {
                guideX = Float.NaN;
            }
            if (clampedY != moveY) {
                guideY = Float.NaN;
            }
            moveX = clampedX;
            moveY = clampedY;
            for (int index = 0; index < dragElements.size(); index++) {
                final SignElement element = dragElements.get(index);
                final float[] origin = dragElementOrigins.get(index);
                element.x = origin[0] + moveX;
                element.y = origin[1] + moveY;
                element.clamp();
            }
            dirty = true;
            return true;
        }
        final SignElement element = selected();
        if (element == null || drag == Drag.NONE) {
            return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        final float dx = designToUnitX(mx) - dragStartUnitX;
        final float dy = designToUnitY(my) - dragStartUnitY;
        if (drag == Drag.RESIZE && dragHandle != null) {
            if (!resizeMoved) {
                final float pressDistance = Math.abs(designToUnitX(mx) - resizePressX)
                        + Math.abs(designToUnitY(my) - resizePressY);
                if (System.currentTimeMillis() - resizePressAt >= LONG_PRESS_MS) {
                    // 先长按、再拖＝旋转；直接拖动仍按原逻辑缩放
                    beginRotate(element, mx, my);
                    return true;
                }
                if (pressDistance >= 3F) {
                    resizeMoved = true;
                }
            }
            float localDx = dx;
            float localDy = dy;
            if (element.rotation != 0F) {
                final double rad = Math.toRadians(-element.rotation);
                localDx = (float) (dx * Math.cos(rad) - dy * Math.sin(rad));
                localDy = (float) (dx * Math.sin(rad) + dy * Math.cos(rad));
            }
            applyResize(element, localDx, localDy);
        }
        element.clamp();
        dirty = true;
        return true;
    }

    /**
     * 图层拖拽排序：鼠标 y → 显示行号（最上层是 0）→ 数组下标（最底层是 0）。
     * 显示列表是 elements 的倒序，所以数组目标 = size - 1 - 显示行号。
     * 拖动过程中实时重排；整次拖动只在第一次真正移动时入一次撤销栈。
     */
    private void dragLayer(final float my) {
        final int size = doc.elements.size();
        if (size < 2) {
            return;
        }
        final float visible = LAYER_BOTTOM - LAYER_ROW_Y0;
        final float total = (size + 1) * LAYER_ROW_H;
        final float maxScroll = Math.max(0F, total - visible);
        if (my < LAYER_ROW_Y0 + 8F) {
            layerScroll = Math.max(0F, layerScroll - 8F);
        } else if (my > LAYER_BOTTOM - 8F) {
            layerScroll = Math.min(maxScroll, layerScroll + 8F);
        }
        int display = (int) ((my - LAYER_ROW_Y0 + layerScroll) / LAYER_ROW_H);
        display = Math.max(0, Math.min(size - 1, display));
        final int from = doc.indexOf(layerDragId);
        if (from < 0) {
            return;
        }
        final int target = size - 1 - display;
        if (from == target) {
            return;
        }
        if (!layerDragChanged) {
            snapshotUndo();
            layerDragChanged = true;
        }
        if (doc.moveTo(layerDragId, target)) {
            dirty = true;
        }
    }

    /** 拖动组的原始包围盒（单位，不含本次位移）：{left, top, right, bottom}。 */
    private float[] dragBounds() {
        float left = Float.MAX_VALUE;
        float top = Float.MAX_VALUE;
        float right = -Float.MAX_VALUE;
        float bottom = -Float.MAX_VALUE;
        for (int index = 0; index < dragElements.size(); index++) {
            final SignElement element = dragElements.get(index);
            final float[] origin = dragElementOrigins.get(index);
            left = Math.min(left, origin[0]);
            top = Math.min(top, origin[1]);
            right = Math.max(right, origin[0] + element.w);
            bottom = Math.max(bottom, origin[1] + element.h);
        }
        return new float[]{left, top, right, bottom};
    }

    /**
     * 找水平参考线：返回 {需要补的增量, 目标线坐标}；没有命中返回 null。
     * 组的左/中/右三条线都会参与比较，取绝对值最小的候选。
     */
    private float[] bestGuideX(final float[] bounds, final float moveX) {
        final float left = bounds[0] + moveX;
        final float centre = (bounds[0] + bounds[2]) / 2F + moveX;
        final float right = bounds[2] + moveX;
        float bestAbs = GUIDE_SNAP + 0.0001F;
        float bestDelta = 0F;
        float bestTarget = Float.NaN;
        for (final SignElement element : doc.elements) {
            if (selection.contains(element.id)) {
                continue;
            }
            for (final float target : new float[]{element.x, element.x + element.w / 2F,
                    element.x + element.w}) {
                final float[] hit = closest(target, left, centre, right, bestAbs);
                if (hit != null) {
                    bestAbs = hit[0];
                    bestDelta = hit[1];
                    bestTarget = target;
                }
            }
        }
        for (final float target : new float[]{0F, SignDocument.CANVAS_W / 2F, SignDocument.CANVAS_W}) {
            final float[] hit = closest(target, left, centre, right, bestAbs);
            if (hit != null) {
                bestAbs = hit[0];
                bestDelta = hit[1];
                bestTarget = target;
            }
        }
        return Float.isNaN(bestTarget) ? null : new float[]{bestDelta, bestTarget};
    }

    /** 竖直参考线，规则同 {@link #bestGuideX}。 */
    private float[] bestGuideY(final float[] bounds, final float moveY) {
        final float top = bounds[1] + moveY;
        final float centre = (bounds[1] + bounds[3]) / 2F + moveY;
        final float bottom = bounds[3] + moveY;
        float bestAbs = GUIDE_SNAP + 0.0001F;
        float bestDelta = 0F;
        float bestTarget = Float.NaN;
        for (final SignElement element : doc.elements) {
            if (selection.contains(element.id)) {
                continue;
            }
            for (final float target : new float[]{element.y, element.y + element.h / 2F,
                    element.y + element.h}) {
                final float[] hit = closest(target, top, centre, bottom, bestAbs);
                if (hit != null) {
                    bestAbs = hit[0];
                    bestDelta = hit[1];
                    bestTarget = target;
                }
            }
        }
        for (final float target : new float[]{0F, SignDocument.CANVAS_H / 2F, SignDocument.CANVAS_H}) {
            final float[] hit = closest(target, top, centre, bottom, bestAbs);
            if (hit != null) {
                bestAbs = hit[0];
                bestDelta = hit[1];
                bestTarget = target;
            }
        }
        return Float.isNaN(bestTarget) ? null : new float[]{bestDelta, bestTarget};
    }

    /** 目标线到组三条线的最近候选：返回 {距离绝对值, 增量}；超过阈值返回 null。 */
    private static float[] closest(final float target, final float a, final float b, final float c,
                                   final float limit) {
        float bestAbs = limit;
        float bestDelta = 0F;
        boolean found = false;
        for (final float line : new float[]{a, b, c}) {
            final float delta = target - line;
            final float abs = Math.abs(delta);
            if (abs < bestAbs) {
                bestAbs = abs;
                bestDelta = delta;
                found = true;
            }
        }
        return found ? new float[]{bestAbs, bestDelta} : null;
    }

    /**
     * 整组拖动时按组包围盒限制增量，别让单个元素先撞到画布边界、
     * 把整组的相对位置压扁。多选拖动保留相对位置比逐元素 clamp 更重要。
     */
    private float clampGroupMove(final float move, final boolean horizontal) {
        float min = Float.MAX_VALUE;
        float max = -Float.MAX_VALUE;
        for (final float[] origin : dragElementOrigins) {
            final float value = horizontal ? origin[0] : origin[1];
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        if (min == Float.MAX_VALUE) {
            return move;
        }
        final float lower = (horizontal ? SignElement.MIN_X : SignElement.MIN_Y) - min;
        final float upper = (horizontal ? SignElement.MAX_X : SignElement.MAX_Y) - max;
        return Math.max(lower, Math.min(upper, move));
    }

    private static float[] rotatePoint(final float px, final float py, final float cx, final float cy,
                                       final float degrees) {
        final double rad = Math.toRadians(degrees);
        final float dx = px - cx;
        final float dy = py - cy;
        return new float[]{(float) (cx + dx * Math.cos(rad) - dy * Math.sin(rad)),
                (float) (cy + dx * Math.sin(rad) + dy * Math.cos(rad))};
    }

    private void applyResize(final SignElement element, final float dx, final float dy) {
        final SignCanvas.Handle handle = dragHandle;
        float nx = dragOriginX;
        float ny = dragOriginY;
        float nw = dragOriginW;
        float nh = dragOriginH;
        final boolean left = handle == SignCanvas.Handle.W || handle == SignCanvas.Handle.NW
                || handle == SignCanvas.Handle.SW;
        final boolean right = handle == SignCanvas.Handle.E || handle == SignCanvas.Handle.NE
                || handle == SignCanvas.Handle.SE;
        final boolean up = handle == SignCanvas.Handle.N || handle == SignCanvas.Handle.NW
                || handle == SignCanvas.Handle.NE;
        final boolean down = handle == SignCanvas.Handle.S || handle == SignCanvas.Handle.SW
                || handle == SignCanvas.Handle.SE;
        if (right) {
            nw = dragOriginW + dx;
        }
        if (left) {
            nw = dragOriginW - dx;
            nx = dragOriginX + dx;
        }
        if (down) {
            nh = dragOriginH + dy;
        }
        if (up) {
            nh = dragOriginH - dy;
            ny = dragOriginY + dy;
        }
        final boolean corner = left || right ? (up || down) : false;
        if (hasShiftDown() && corner && dragOriginW > 0F && dragOriginH > 0F) {
            final float ratio = dragOriginW / dragOriginH;
            if (nw > nh * ratio) {
                nw = nh * ratio;
            } else {
                nh = nw / ratio;
            }
            if (up) {
                ny = dragOriginY + dragOriginH - nh;
            }
            if (left) {
                nx = dragOriginX + dragOriginW - nw;
            }
        }
        final float min = element.isLine() ? 0F : SignElement.MIN_BOX;
        nw = Math.max(min, nw);
        nh = Math.max(min, nh);
        if (element instanceof SignElement.Badge && dragOriginW > 0F && dragOriginH > 0F) {
            // 徽章只能等比缩放；边手柄也按比例带上另一轴
            final float ratio = dragOriginW / dragOriginH;
            if (nw / nh > ratio) {
                nh = nw / ratio;
            } else {
                nw = nh * ratio;
            }
            if ((left || right) && !up && !down) {
                ny = dragOriginY + (dragOriginH - nh) / 2F;
            }
            if ((up || down) && !left && !right) {
                nx = dragOriginX + (dragOriginW - nw) / 2F;
            }
        }
        if (element.rotation != 0F) {
            // 旋转元素：缩放后把"对角锚点"转回原来的世界位置，避免元素整体漂移
            final float oldCx = dragOriginX + dragOriginW / 2F;
            final float oldCy = dragOriginY + dragOriginH / 2F;
            final float newCx = nx + nw / 2F;
            final float newCy = ny + nh / 2F;
            final float anchorX = left ? dragOriginX + dragOriginW : right ? dragOriginX
                    : dragOriginX + dragOriginW / 2F;
            final float anchorY = up ? dragOriginY + dragOriginH : down ? dragOriginY
                    : dragOriginY + dragOriginH / 2F;
            final float[] oldPoint = rotatePoint(anchorX, anchorY, oldCx, oldCy, element.rotation);
            final float[] newPoint = rotatePoint(anchorX, anchorY, newCx, newCy, element.rotation);
            nx += oldPoint[0] - newPoint[0];
            ny += oldPoint[1] - newPoint[1];
        }
        element.x = snap(nx);
        element.y = snap(ny);
        element.w = snap(nw);
        element.h = snap(nh);
        if (element instanceof SignElement.Badge badge && dragOriginH > 0F) {
            badge.radius = Math.max(0, Math.min(SignElement.MAX_RADIUS,
                    Math.round(dragOriginRadius * (nh / dragOriginH))));
        }
    }

    @Override
    public boolean mouseReleased(final double mouseX, final double mouseY, final int button) {
        if (layerDragId != null) {
            layerDragId = null;
            layerDragActive = false;
            layerDragChanged = false;
            return true;
        }
        if (drag == Drag.MARQUEE) {
            finishMarquee();
            drag = Drag.NONE;
            return true;
        }
        if (drag == Drag.MOVE) {
            // 多选里点一下（没有拖动）＝收拢到这一层，方便继续改单个元素属性；
            // 真的拖动过就保留整组选择。
            final boolean moved = pendingSnapshot != null && !pendingSnapshot.equals(doc.toJsonString());
            if (!moved && dragAnchorId != null && selection.size() > 1) {
                select(dragAnchorId);
            }
            commitPending();
        } else if (drag == Drag.RESIZE || drag == Drag.ROTATE) {
            commitPending();
        }
        drag = Drag.NONE;
        dragHandle = null;
        dragAnchorId = null;
        guideX = Float.NaN;
        guideY = Float.NaN;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    /**
     * 框选结束：把矩形内的元素加入选择。点击（几乎没有拖动）视为一次空白点击，
     * 非追加模式下选择保持清空。Shift 框选在已有选择上追加。
     */
    private void finishMarquee() {
        final float dragDistance = Math.abs(marqueeEndX - marqueeStartX)
                + Math.abs(marqueeEndY - marqueeStartY);
        if (dragDistance < 3F) {
            return;
        }
        final float x0 = designToUnitX(Math.min(marqueeStartX, marqueeEndX));
        final float x1 = designToUnitX(Math.max(marqueeStartX, marqueeEndX));
        final float y0 = designToUnitY(Math.min(marqueeStartY, marqueeEndY));
        final float y1 = designToUnitY(Math.max(marqueeStartY, marqueeEndY));
        final List<String> hits = new ArrayList<>();
        for (final SignElement element : doc.elements) {
            final boolean intersects = element.x <= x1 && element.x + element.w >= x0
                    && element.y <= y1 && element.y + element.h >= y0;
            if (intersects) {
                hits.add(element.id);
            }
        }
        if (!marqueeAdditive) {
            selection.clear();
        }
        for (final String hit : hits) {
            addGroupMembers(hit, selection);
        }
        selectedId = hits.isEmpty()
                ? (selection.isEmpty() ? null : lastOf(selection))
                : hits.get(hits.size() - 1);
        propScroll = 0F;
    }

    @Override
    public boolean mouseScrolled(final double mouseX, final double mouseY, final double delta) {
        final float mx = designX(mouseX);
        final float my = designY(mouseY);
        if (hit(mx, my, canvasX(), CANVAS_Y, viewW(), viewH())) {
            if (hasShiftDown() || hasControlDown()) {
                setZoom(zoomIndex + (delta > 0 ? 1 : -1));
            } else {
                scrollY = clampScrollY(scrollY - (float) delta * 16F);
                scrollX = clampScrollX(scrollX - (float) delta * 16F);
            }
            return true;
        }
        if (hit(mx, my, COL_L_X, LAYER_ROW_Y0, COL_L_W, LAYER_BOTTOM - LAYER_ROW_Y0)) {
            final float total = (doc.elements.size() + 1) * LAYER_ROW_H;
            final float visible = LAYER_BOTTOM - LAYER_ROW_Y0;
            layerScroll = Math.max(0F, Math.min(Math.max(0F, total - visible),
                    layerScroll - (float) delta * LAYER_ROW_H));
            return true;
        }
        if (hit(mx, my, SignPropPanel.PROP_X, SignPropPanel.PROP_TOP,
                SignPropPanel.PROP_RIGHT - SignPropPanel.PROP_X, SignPropPanel.PROP_BOTTOM
                        - SignPropPanel.PROP_TOP)) {
            propScroll = Math.max(0F, propScroll - (float) delta * SignPropPanel.PROP_ROW);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private float snap(final float value) {
        // 吸附开＝1 单位整数；关＝0.5 单位（UI 方案 §5.4 步进）
        return snapOn ? Math.round(value) : Math.round(value * 2F) / 2F;
    }

    private float clampScrollX(final float value) {
        return Math.max(0F, Math.min(Math.max(0F, canvasW() - viewW()), value));
    }

    private float clampScrollY(final float value) {
        return Math.max(0F, Math.min(Math.max(0F, canvasH() - viewH()), value));
    }

    private void setZoom(final int index) {
        final int next = Math.max(0, Math.min(ZOOMS.length - 1, index));
        if (next == zoomIndex) {
            return;
        }
        // 保持视口中心的文档位置不变
        final float centerX = (scrollX + viewW() / 2F) / zoom();
        final float centerY = (scrollY + viewH() / 2F) / zoom();
        zoomIndex = next;
        scrollX = clampScrollX(centerX * zoom() - viewW() / 2F);
        scrollY = clampScrollY(centerY * zoom() - viewH() / 2F);
    }

    // hasShiftDown() / hasControlDown() 直接继承自 Screen，无需重复定义

    // ===== 键盘 =====

    @Override
    public boolean keyReleased(final int keyCode, final int scanCode, final int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_SPACE) {
            spaceDown = false;
            return true;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyPressed(final int keyCode, final int scanCode, final int modifiers) {
        if (boxActive) {
            return boxKeyPressed(keyCode, modifiers);
        }
        if (isEditing()) {
            // 单行字段交给基类（含回车提交 / Esc 取消）
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        final boolean control = (modifiers & 2) != 0 || (modifiers & 8) != 0;
        final boolean shift = (modifiers & 1) != 0;
        if (control) {
            switch (keyCode) {
                case GLFW.GLFW_KEY_Z -> {
                    undo();
                    return true;
                }
                case GLFW.GLFW_KEY_Y -> {
                    redo();
                    return true;
                }
                case GLFW.GLFW_KEY_D -> {
                    duplicateSelected();
                    return true;
                }
                case GLFW.GLFW_KEY_C -> {
                    copySelected();
                    return true;
                }
                case GLFW.GLFW_KEY_V -> {
                    pasteSelected();
                    return true;
                }
                case GLFW.GLFW_KEY_G -> {
                    if (shift) {
                        ungroupSelected();
                    } else {
                        groupSelected();
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_S -> {
                    save();
                    return true;
                }
                default -> {
                }
            }
        }
        switch (keyCode) {
            // Esc 四级：关取色 → 关菜单 → 取消选择 → 关界面（UI 方案 §6）
            case GLFW.GLFW_KEY_ESCAPE -> {
                if (colorTargetProp != null) {
                    closeColorPicker();
                } else if (openMenu != null) {
                    openMenu = null;
                } else if (!selection.isEmpty()) {
                    select(null);
                } else {
                    requestClose();
                }
                return true;
            }
            case GLFW.GLFW_KEY_TAB -> {
                if (!doc.elements.isEmpty()) {
                    stepSelection(shift ? -1 : 1);
                }
                return true;
            }
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN -> {
                if (!selection.isEmpty()) {
                    nudge(keyCode, shift);
                    return true;
                }
            }
            case GLFW.GLFW_KEY_BACKSPACE, GLFW.GLFW_KEY_DELETE -> {
                if (!selection.isEmpty()) {
                    deleteSelected();
                    return true;
                }
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                save();
                return true;
            }
            case GLFW.GLFW_KEY_SPACE -> {
                spaceDown = true;
                return true;
            }
            // 工具快捷键 V / R / T / I（UI 方案 §6）
            case GLFW.GLFW_KEY_V -> {
                tool = Tool.SELECT;
                openMenu = null;
                return true;
            }
            case GLFW.GLFW_KEY_R -> {
                tool = Tool.SHAPE;
                openMenu = Menu.SHAPE;
                return true;
            }
            case GLFW.GLFW_KEY_T -> {
                addText();
                return true;
            }
            case GLFW.GLFW_KEY_I -> {
                tool = Tool.IMAGE;
                openMenu = Menu.IMAGE;
                return true;
            }
            default -> {
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /** 方向键微调 1 单位，Shift 5（UI 方案 §6）；多选时整组同向移动。 */
    private void nudge(final int keyCode, final boolean big) {
        final List<SignElement> elements = new ArrayList<>();
        for (final SignElement element : selectedElements()) {
            if (!element.locked) {
                elements.add(element);
            }
        }
        if (elements.isEmpty()) {
            return;
        }
        final float step = big ? 5F : 1F;
        final String before = doc.toJsonString();
        switch (keyCode) {
            case GLFW.GLFW_KEY_LEFT -> elements.forEach(element -> element.x -= step);
            case GLFW.GLFW_KEY_RIGHT -> elements.forEach(element -> element.x += step);
            case GLFW.GLFW_KEY_UP -> elements.forEach(element -> element.y -= step);
            case GLFW.GLFW_KEY_DOWN -> elements.forEach(element -> element.y += step);
            default -> {
                return;
            }
        }
        for (final SignElement element : elements) {
            element.clamp();
        }
        undoStack.addLast(before);
        trimUndo();
        redoStack.clear();
        dirty = true;
    }

    private void stepSelection(final int direction) {
        final int size = doc.elements.size();
        if (size == 0) {
            return;
        }
        int index = doc.indexOf(selectedId);
        if (index < 0) {
            index = direction > 0 ? 0 : size - 1;
        } else {
            index = ((index + direction) % size + size) % size;
        }
        select(doc.elements.get(index).id);
    }

    private void addRect(final boolean line) {
        snapshotUndo();
        final SignElement.Rect rect = new SignElement.Rect(doc.nextId(), 25F, 26F, line ? 40F : 30F,
                line ? 1F : 12F);
        rect.fill = 0xFF1E5AA8;
        if (doc.add(rect)) {
            select(rect.id);
            dirty = true;
            tool = Tool.SELECT;
            openMenu = null;
        } else {
            undoStack.pollLast();
        }
    }

    /** 新建圆 / 圆环 / 三角形：默认 20×20（三角 20×18），居中放在画布上。 */
    private void addShape(final SignElement.Shape.Kind kind) {
        snapshotUndo();
        float w = kind == SignElement.Shape.Kind.ARROW ? 24F : 20F;
        float h = kind == SignElement.Shape.Kind.TRIANGLE || kind == SignElement.Shape.Kind.ARROW ? 10F : 20F;
        if (kind == SignElement.Shape.Kind.TRIANGLE) {
            h = 18F;
        }
        final float x = (SignDocument.CANVAS_W - w) / 2F;
        final float y = (SignDocument.CANVAS_H - h) / 2F;
        final SignElement.Shape shape = new SignElement.Shape(doc.nextId(), x, y, w, h, kind);
        shape.fill = 0xFF1E5AA8;
        shape.stroke = 0xFFFFFFFF;
        shape.strokeWidth = 0;
        shape.lockRatio = true;
        if (kind == SignElement.Shape.Kind.RING) {
            shape.ringWidth = 3;
        }
        if (kind == SignElement.Shape.Kind.ARROW) {
            shape.direction = 3;
            shape.lockRatio = false;
        }
        if (doc.add(shape)) {
            select(shape.id);
            dirty = true;
            tool = Tool.SELECT;
            openMenu = null;
        } else {
            undoStack.pollLast();
        }
    }

    /** 线路徽章：单个元素，圆角底 + 居中线路文字；旋转/缩放/复制都按整体处理。 */
    private void addBadge() {
        snapshotUndo();
        final float w = 22F;
        final float h = 12F;
        final SignElement.Badge badge = new SignElement.Badge(doc.nextId(),
                (SignDocument.CANVAS_W - w) / 2F, (SignDocument.CANVAS_H - h) / 2F, w, h);
        badge.text = "1";
        badge.fill = 0xFF1E5AA8;
        badge.stroke = 0xFFFFFFFF;
        badge.strokeWidth = 0;
        badge.radius = 6;
        badge.textColor = 0xFFFFFFFF;
        badge.textSize = 3;
        if (doc.add(badge)) {
            select(badge.id);
            dirty = true;
            tool = Tool.SELECT;
            openMenu = null;
        } else {
            undoStack.pollLast();
        }
    }

    private void addText() {
        snapshotUndo();
        final SignElement.Text text = new SignElement.Text(doc.nextId(), 25F, 27F, 40F, 10F);
        text.text = "";
        text.size = 1;
        if (doc.add(text)) {
            select(text.id);
            dirty = true;
            tool = Tool.SELECT;
            openMenu = null;
            // 新文本直接在画布上出光标，敲字就能看到
            beginBox(text, true);
        } else {
            undoStack.pollLast();
        }
    }

    /**
     * 打开贴图浏览器。{@code target == null} 时新建一个图片元素；
     * 否则替换该元素引用的贴图（框位不动，见 UI 方案 §5.2 image 分支）。
     */
    private void openTexturePicker(final SignElement.Image target, final boolean recentOnly) {
        final Minecraft mc = Minecraft.getInstance();
        mc.setScreen(new TexturePickerScreen(this, recentOnly, pick -> {
            if (target == null) {
                addImage(pick);
            } else {
                applyImage(target, pick);
            }
        }));
    }

    /** 从游戏内 MTR 线路里选一条给线路徽章；选「清除线路」回到自定义文字。 */
    private void openRoutePicker(final SignElement.Badge badge) {
        Minecraft.getInstance().setScreen(new SignRoutePickerScreen(this, option -> {
            snapshotUndo();
            if (option == null) {
                badge.routeName = "";
            } else {
                badge.routeName = option.name();
                badge.routeColor = option.color();
                final float side = Math.min(badge.w, badge.h);
                badge.w = side;
                badge.h = side;
            }
            badge.clamp();
            dirty = true;
        }));
    }

    /** 框选源区域（v1.5）：在贴图上拖一个矩形，确认后只更新 u/v/sw/sh，元素框不动。 */
    private void openCrop(final SignElement.Image image) {
        final Minecraft mc = Minecraft.getInstance();
        mc.setScreen(new TextureCropScreen(this, image.src, image.u, image.v, image.sw, image.sh, region -> {
            if (doc.byId(image.id) != image) {
                return;
            }
            if (region.u() == image.u && region.v() == image.v
                    && region.sw() == image.sw && region.sh() == image.sh) {
                return;
            }
            snapshotUndo();
            image.u = region.u();
            image.v = region.v();
            image.sw = region.sw();
            image.sh = region.sh();
            image.clamp();
            dirty = true;
        }));
    }

    /**
     * 把源区域收进本机贴图的实际可用范围：静态图是整张，动图是第一帧。
     * 输入框和框选界面都走这里，避免 u+sw 超出贴图后 blit 采到下一帧/越界。
     */
    private void clampImageRegion(final SignElement.Image image) {
        final int[] size = TextureCatalog.region(image.src);
        if (size == null) {
            return;
        }
        final int maxW = Math.max(1, size[2]);
        final int maxH = Math.max(1, size[3]);
        image.u = Math.max(0, Math.min(image.u, maxW - 1));
        image.v = Math.max(0, Math.min(image.v, maxH - 1));
        image.sw = Math.max(1, Math.min(image.sw, maxW - image.u));
        image.sh = Math.max(1, Math.min(image.sh, maxH - image.v));
        image.clamp();
    }

    /** 新建图片元素：按源区域（动图是首帧）等比给一个 24 单位的默认框，居中放置。 */
    private void addImage(final TexturePickerScreen.Pick pick) {
        snapshotUndo();
        final float fit = Math.min(24F / Math.max(1, pick.sw()), 24F / Math.max(1, pick.sh()));
        final float w = Math.max(4F, pick.sw() * fit);
        final float h = Math.max(4F, pick.sh() * fit);
        final SignElement.Image image = new SignElement.Image(doc.nextId(),
                (SignDocument.CANVAS_W - w) / 2F, (SignDocument.CANVAS_H - h) / 2F, w, h);
        image.src = pick.id();
        image.u = 0;
        image.v = 0;
        image.sw = pick.sw();
        image.sh = pick.sh();
        if (doc.add(image)) {
            select(image.id);
            dirty = true;
            tool = Tool.SELECT;
            openMenu = null;
        } else {
            undoStack.pollLast();
        }
    }

    /** 换图：保留元素框，只换 src 与源区域；旧图同路径同区域时不动撤销栈。 */
    private void applyImage(final SignElement.Image image, final TexturePickerScreen.Pick pick) {
        if (pick.id().equals(image.src) && pick.sw() == image.sw && pick.sh() == image.sh) {
            return;
        }
        snapshotUndo();
        image.src = pick.id();
        image.u = 0;
        image.v = 0;
        image.sw = pick.sw();
        image.sh = pick.sh();
        image.clamp();
        dirty = true;
    }

    /** 把当前多选打成一个组；组只是标记，不改变图层顺序。 */
    private void groupSelected() {
        if (selection.size() < 2) {
            return;
        }
        final String groupId = nextGroupId();
        snapshotUndo();
        for (final SignElement element : selectedElements()) {
            element.group = groupId;
        }
        dirty = true;
    }

    /** 拆掉当前选择里所有组标记。 */
    private void ungroupSelected() {
        final List<SignElement> elements = selectedElements();
        boolean any = false;
        for (final SignElement element : elements) {
            if (element.group != null && !element.group.isEmpty()) {
                any = true;
                break;
            }
        }
        if (!any) {
            return;
        }
        snapshotUndo();
        for (final SignElement element : elements) {
            element.group = "";
        }
        dirty = true;
    }

    private String nextGroupId() {
        final java.util.Set<String> used = new java.util.HashSet<>();
        for (final SignElement element : doc.elements) {
            if (element.group != null && !element.group.isEmpty()) {
                used.add(element.group);
            }
        }
        int index = 1;
        while (used.contains("g" + index)) {
            index++;
        }
        return "g" + index;
    }

    /** 复制/粘贴后给副本换新的组 id，避免和原组粘在一起。 */
    private void assignFreshGroups(final List<SignElement> elements) {
        final java.util.Set<String> used = new java.util.HashSet<>();
        for (final SignElement element : doc.elements) {
            if (element.group != null && !element.group.isEmpty()) {
                used.add(element.group);
            }
        }
        final java.util.Map<String, String> mapping = new java.util.HashMap<>();
        int index = 1;
        for (final SignElement element : elements) {
            if (element.group == null || element.group.isEmpty()) {
                continue;
            }
            String next = mapping.get(element.group);
            if (next == null) {
                while (used.contains("g" + index)) {
                    index++;
                }
                next = "g" + index;
                used.add(next);
                mapping.put(element.group, next);
            }
            element.group = next;
        }
    }

    private void duplicateSelected() {
        final List<String> ids = selectedIds();
        if (ids.isEmpty()) {
            return;
        }
        snapshotUndo();
        final List<SignElement> copies = doc.duplicateAll(ids);
        if (copies.isEmpty()) {
            undoStack.pollLast();
            return;
        }
        assignFreshGroups(copies);
        selection.clear();
        for (final SignElement copy : copies) {
            selection.add(copy.id);
        }
        selectedId = copies.get(copies.size() - 1).id;
        propScroll = 0F;
        dirty = true;
    }

    /** 选中元素 id，按文档顺序。 */
    private List<String> selectedIds() {
        final List<String> ids = new ArrayList<>();
        for (final SignElement element : doc.elements) {
            if (selection.contains(element.id)) {
                ids.add(element.id);
            }
        }
        return ids;
    }

    private void deleteSelected() {
        if (selection.isEmpty()) {
            return;
        }
        snapshotUndo();
        doc.removeAll(selection);
        boxActive = false;
        boxTargetId = null;
        boxCanvasCaret = false;
        pendingSnapshot = null;
        selection.clear();
        selectedId = null;
        propScroll = 0F;
        dirty = true;
    }

    // ===== 复制 / 粘贴 =====

    /** Ctrl+C：选中元素的 JSON 写进内部剪贴板与系统剪贴板，可跨牌子粘贴。 */
    private void copySelected() {
        final List<SignElement> elements = selectedElements();
        if (elements.isEmpty()) {
            return;
        }
        final JsonArray array = new JsonArray();
        for (final SignElement element : elements) {
            array.add(element.write());
        }
        final JsonObject root = new JsonObject();
        root.addProperty("v", 1);
        root.add("elements", array);
        clipboardJson = root.toString();
        Minecraft.getInstance().keyboardHandler.setClipboard(CLIP_PREFIX + clipboardJson);
    }

    /**
     * Ctrl+V：优先读系统剪贴板里的信息牌片段（支持另一个界面里复制的内容），
     * 否则用本界面内部的剪贴板。粘贴出的元素保持相对位置，整体偏移 2 单位并全选。
     */
    private void pasteSelected() {
        String payload = clipboardJson;
        final String system = Minecraft.getInstance().keyboardHandler.getClipboard();
        if (system != null && system.startsWith(CLIP_PREFIX)) {
            payload = system.substring(CLIP_PREFIX.length());
        }
        if (payload == null || payload.isBlank()) {
            return;
        }
        final List<SignElement> pasted = new ArrayList<>();
        try {
            final JsonObject root = JsonParser.parseString(payload).getAsJsonObject();
            final JsonArray array = root.getAsJsonArray("elements");
            for (final com.google.gson.JsonElement item : array) {
                if (item.isJsonObject()) {
                    final SignElement element = SignElement.read(item.getAsJsonObject());
                    if (element != null) {
                        pasted.add(element);
                    }
                }
            }
        } catch (final Exception ignored) {
            return;
        }
        if (pasted.isEmpty()) {
            return;
        }
        snapshotUndo();
        final List<SignElement> added = new ArrayList<>();
        for (final SignElement element : pasted) {
            if (doc.elements.size() >= SignElement.MAX_ELEMENTS) {
                break;
            }
            element.id = "";
            element.x += 2F;
            element.y += 2F;
            element.clamp();
            if (doc.add(element)) {
                added.add(element);
            }
        }
        if (added.isEmpty()) {
            undoStack.pollLast();
            return;
        }
        assignFreshGroups(added);
        selection.clear();
        for (final SignElement element : added) {
            selection.add(element.id);
        }
        selectedId = added.get(added.size() - 1).id;
        propScroll = 0F;
        dirty = true;
    }

    // ===== 多行文本框输入 =====

    private void beginBox(final SignElement.Text text) {
        beginBox(text, false);
    }

    /**
     * @param canvasCaret true = 光标画在画布上（双击文本 / 新建文本），侧栏多行框只做同步显示；
     *                    false = 只在右侧多行框里编辑
     */
    private void beginBox(final SignElement.Text text, final boolean canvasCaret) {
        boxActive = true;
        boxTargetId = text.id;
        boxText = text.text;
        boxOriginal = boxText;
        boxChanged = false;
        boxCaret = boxText.length();
        boxAnchor = boxCaret;
        boxScroll = 0F;
        boxCanvasCaret = canvasCaret;
        pendingSnapshot = doc.toJsonString();
        // 双击进入编辑时把右侧属性面板滚回顶部，保证多行框可见
        propScroll = 0F;
    }

    /** 画布坐标 → 文本里最近的字缝，用于原地编辑。 */
    private void placeCanvasCaret(final SignElement.Text text, final float mx, final float my) {
        placeCanvasCaret(text, mx, my, false);
    }

    /** @param extend true = Shift 扩选，保留锚点；false = 落点即新锚点 */
    private void placeCanvasCaret(final SignElement.Text text, final float mx, final float my,
                                  final boolean extend) {
        final float unitX = designToUnitX(mx);
        final float unitY = designToUnitY(my);
        boxCaret = SignTextCaret.offsetAt(font, text, text.localX(unitX, unitY), text.localY(unitX, unitY));
        if (!extend) {
            boxAnchor = boxCaret;
        }
    }

    private int selectionStart() {
        return Math.min(boxCaret, boxAnchor);
    }

    private int selectionEnd() {
        return Math.max(boxCaret, boxAnchor);
    }

    private boolean hasTextSelection() {
        return boxCaret != boxAnchor;
    }

    /** 删除选区；没有选区返回 false。 */
    private boolean deleteSelection() {
        if (!hasTextSelection()) {
            return false;
        }
        final int start = selectionStart();
        final int end = selectionEnd();
        boxText = boxText.substring(0, start) + boxText.substring(end);
        boxCaret = start;
        boxAnchor = start;
        syncBox();
        return true;
    }

    /** 点在文本元素框内（带 1 单位容差）；画布内编辑时用来判断是挪光标还是退出。 */
    private boolean insideTextBox(final SignElement.Text text, final float mx, final float my) {
        final float unitX = designToUnitX(mx);
        final float unitY = designToUnitY(my);
        final float localX = text.localX(unitX, unitY);
        final float localY = text.localY(unitX, unitY);
        return localX >= text.x - 1F && localX <= text.x + text.w + 1F
                && localY >= text.y - 1F && localY <= text.y + text.h + 1F;
    }

    /** 提交多行框：实时预览已经把文字写进文档了，这里只负责入撤销栈。 */
    private void commitBox() {
        if (!boxActive) {
            return;
        }
        syncBox();
        final SignElement element = doc.byId(boxTargetId);
        final String before = pendingSnapshot;
        final boolean changed = boxChanged;
        boxActive = false;
        boxTargetId = null;
        boxCanvasCaret = false;
        pendingSnapshot = null;
        boxChanged = false;
        boxOriginal = "";
        if (changed && before != null && element instanceof SignElement.Text text) {
            undoStack.addLast(before);
            trimUndo();
            redoStack.clear();
            text.clamp();
            dirty = true;
        }
    }

    /**
     * 实时预览：把多行框里的内容同步进文档。每敲一个字都改，画布当帧就能看到。
     * 用 boxOriginal 判断是否真改过，用户敲了又删回原文时不会多一条撤销。
     */
    private void syncBox() {
        if (!boxActive || boxTargetId == null) {
            return;
        }
        if (doc.byId(boxTargetId) instanceof SignElement.Text text && !text.text.equals(boxText)) {
            text.text = boxText;
            text.clamp();
            boxChanged = !boxText.equals(boxOriginal);
            dirty = true;
        }
    }

    private boolean boxKeyPressed(final int keyCode, final int modifiers) {
        final boolean control = (modifiers & 2) != 0 || (modifiers & 8) != 0;
        final boolean shift = (modifiers & 1) != 0;
        switch (keyCode) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                // Esc 只收焦点，不换选择（UI 方案 §5.3）
                commitBox();
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (control) {
                    commitBox();
                } else {
                    insertText("\n");
                }
                return true;
            }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (!deleteSelection() && boxCaret > 0) {
                    boxText = boxText.substring(0, boxCaret - 1) + boxText.substring(boxCaret);
                    boxCaret--;
                    boxAnchor = boxCaret;
                    syncBox();
                }
                return true;
            }
            case GLFW.GLFW_KEY_DELETE -> {
                if (!deleteSelection() && boxCaret < boxText.length()) {
                    boxText = boxText.substring(0, boxCaret) + boxText.substring(boxCaret + 1);
                    boxAnchor = boxCaret;
                    syncBox();
                }
                return true;
            }
            case GLFW.GLFW_KEY_LEFT -> {
                if (!shift && hasTextSelection()) {
                    boxCaret = selectionStart();
                    boxAnchor = boxCaret;
                } else {
                    boxCaret = Math.max(0, boxCaret - 1);
                    if (!shift) {
                        boxAnchor = boxCaret;
                    }
                }
                return true;
            }
            case GLFW.GLFW_KEY_RIGHT -> {
                if (!shift && hasTextSelection()) {
                    boxCaret = selectionEnd();
                    boxAnchor = boxCaret;
                } else {
                    boxCaret = Math.min(boxText.length(), boxCaret + 1);
                    if (!shift) {
                        boxAnchor = boxCaret;
                    }
                }
                return true;
            }
            case GLFW.GLFW_KEY_UP -> {
                moveCaretVertical(-1, shift);
                return true;
            }
            case GLFW.GLFW_KEY_DOWN -> {
                moveCaretVertical(1, shift);
                return true;
            }
            case GLFW.GLFW_KEY_HOME -> {
                boxCaret = lineStart(boxText, caretLine(boxText, boxCaret));
                if (!shift) {
                    boxAnchor = boxCaret;
                }
                return true;
            }
            case GLFW.GLFW_KEY_END -> {
                final int line = caretLine(boxText, boxCaret);
                final String[] lines = boxText.split("\n", -1);
                boxCaret = lineStart(boxText, line) + (line < lines.length ? lines[line].length() : 0);
                if (!shift) {
                    boxAnchor = boxCaret;
                }
                return true;
            }
            case GLFW.GLFW_KEY_A -> {
                if (control) {
                    boxAnchor = 0;
                    boxCaret = boxText.length();
                }
                return true;
            }
            case GLFW.GLFW_KEY_C -> {
                if (control) {
                    copySelection();
                }
                return true;
            }
            case GLFW.GLFW_KEY_X -> {
                if (control) {
                    copySelection();
                    deleteSelection();
                }
                return true;
            }
            case GLFW.GLFW_KEY_V -> {
                if (control) {
                    final String clipboard = Minecraft.getInstance().keyboardHandler.getClipboard();
                    if (clipboard != null && !clipboard.isEmpty()) {
                        insertText(clipboard.replace("\r", ""));
                    }
                }
                return true;
            }
            default -> {
                // 输入中吞掉别的键，免得 WASD / E 触发别的动作
                return true;
            }
        }
    }

    /** 复制当前文本选区到系统剪贴板；没有选区时不动。 */
    private void copySelection() {
        if (!hasTextSelection()) {
            return;
        }
        Minecraft.getInstance().keyboardHandler.setClipboard(
                boxText.substring(selectionStart(), selectionEnd()));
    }

    private void moveCaretVertical(final int direction, final boolean extend) {
        final int line = caretLine(boxText, boxCaret);
        final int col = boxCaret - lineStart(boxText, line);
        final String[] lines = boxText.split("\n", -1);
        final int target = line + direction;
        if (target < 0 || target >= lines.length) {
            return;
        }
        boxCaret = lineStart(boxText, target) + Math.min(col, lines[target].length());
        if (!extend) {
            boxAnchor = boxCaret;
        }
    }

    @Override
    public boolean charTyped(final char codePoint, final int modifiers) {
        if (boxActive) {
            // v1 不允许输入 §（主规划 §5.4：避免和颜色模型打架）
            if (codePoint >= ' ' && codePoint != 0xA7) {
                insertText(String.valueOf(codePoint));
            }
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    private void insertText(final String insert) {
        if (insert == null || insert.isEmpty()) {
            return;
        }
        final int start = selectionStart();
        final int end = selectionEnd();
        final String merged = boxText.substring(0, start) + insert + boxText.substring(end);
        if (merged.length() > SignElement.MAX_TEXT_CHARS) {
            return;
        }
        boxText = merged;
        boxCaret = start + insert.length();
        boxAnchor = boxCaret;
        syncBox();
    }

    /** 点击文本框定位光标（rowTop 是行在滚动后坐标系里的 y）。 */
    private void placeCaret(final float mx, final float my, final float rowTop) {
        placeCaret(mx, my, rowTop, false);
    }

    private void placeCaret(final float mx, final float my, final float rowTop, final boolean extend) {
        final String[] lines = boxText.split("\n", -1);
        final int line = Math.max(0, Math.min(lines.length - 1,
                (int) ((my - rowTop - BOX_PAD) / BOX_LINE_H + boxScroll)));
        final String lineText = lines[line];
        final float relative = mx - SignPropPanel.PROP_X - BOX_PAD;
        int col = lineText.length();
        for (int index = 0; index <= lineText.length(); index++) {
            if (textWidth(Component.literal(lineText.substring(0, index)), BOX_FONT) >= relative) {
                col = index;
                break;
            }
        }
        boxCaret = lineStart(boxText, line) + col;
        if (!extend) {
            boxAnchor = boxCaret;
        }
    }

    // ===== 撤销 =====

    /** 一次性改动：改动前立刻把当前文档压入撤销栈。 */
    private void snapshotUndo() {
        undoStack.addLast(doc.toJsonString());
        trimUndo();
        redoStack.clear();
    }

    private void trimUndo() {
        while (undoStack.size() > UNDO_DEPTH) {
            undoStack.pollFirst();
        }
    }

    /** 连续改动结束（松手 / 失焦）：把开始前快照入栈；没真的改动就不入栈。 */
    private void commitPending() {
        if (pendingSnapshot == null) {
            return;
        }
        final String before = pendingSnapshot;
        pendingSnapshot = null;
        if (before.equals(doc.toJsonString())) {
            // 只是点了一下没拖动：不要产生一条空撤销
            return;
        }
        undoStack.addLast(before);
        trimUndo();
        redoStack.clear();
    }

    private void undo() {
        commitBox();
        endField(true);
        final String snapshot = undoStack.pollLast();
        if (snapshot == null) {
            return;
        }
        redoStack.addLast(doc.toJsonString());
        restoreFrom(snapshot);
    }

    private void redo() {
        commitBox();
        endField(true);
        final String snapshot = redoStack.pollLast();
        if (snapshot == null) {
            return;
        }
        undoStack.addLast(doc.toJsonString());
        trimUndo();
        restoreFrom(snapshot);
    }

    private void restoreFrom(final String json) {
        final SignDocument restored = SignDocument.parse(json);
        if (restored == null) {
            return;
        }
        doc.elements.clear();
        doc.elements.addAll(restored.elements);
        doc.bg = restored.bg;
        doc.assignIds();
        pruneSelection();
        dirty = true;
    }

    // ===== 模板 / 整份设计复制 =====

    /** 文件菜单：导入 JSON；列表按最近修改时间排。 */
    private void openImport() {
        commitBox();
        endField(true);
        Minecraft.getInstance().setScreen(new SignImportScreen(this, this::applyImportedDocument));
    }

    /** 文件菜单：导出当前设计到 trdm_signs/*.json。 */
    private void openExport() {
        commitBox();
        endField(true);
        Minecraft.getInstance().setScreen(new SignExportScreen(this, doc.toJsonString(),
                fileName -> showNotice("gui.trdm.signeditor.design_exported", false)));
    }

    private void applyImportedDocument(final SignDocument imported) {
        commitBox();
        endField(true);
        imported.sanitize();
        if (!imported.isWithinSizeLimit()) {
            showNotice("gui.trdm.signeditor.design_too_large", true);
            return;
        }
        snapshotUndo();
        replaceDocument(imported);
        showNotice("gui.trdm.signeditor.design_imported", false);
    }

    /** 复制整份设计到系统剪贴板（带前缀，可在另一块牌的编辑器里粘贴）。 */
    private void copyDesign() {
        final String json = doc.toJsonString();
        designClipboardJson = json;
        Minecraft.getInstance().keyboardHandler.setClipboard(DESIGN_PREFIX + json);
        showNotice("gui.trdm.signeditor.design_copied", false);
    }

    /** 粘贴整份设计：优先系统剪贴板，其次本界面内部剪贴板；替换文档可撤销。 */
    private void pasteDesign() {
        String payload = designClipboardJson;
        final String system = Minecraft.getInstance().keyboardHandler.getClipboard();
        if (system != null && system.startsWith(DESIGN_PREFIX)) {
            payload = system.substring(DESIGN_PREFIX.length());
        }
        if (payload == null || payload.isBlank()) {
            showNotice("gui.trdm.signeditor.design_paste_empty", true);
            return;
        }
        final SignDocument parsed = SignDocument.parse(payload);
        if (parsed == null) {
            showNotice("gui.trdm.signeditor.design_paste_invalid", true);
            return;
        }
        if (!parsed.isWithinSizeLimit()) {
            showNotice("gui.trdm.signeditor.design_too_large", true);
            return;
        }
        commitBox();
        endField(true);
        snapshotUndo();
        replaceDocument(parsed);
        showNotice("gui.trdm.signeditor.design_pasted", false);
    }

    /** 用另一份文档替换当前文档；调用方负责先提交编辑并压撤销快照。 */
    private void replaceDocument(final SignDocument source) {
        doc.elements.clear();
        doc.elements.addAll(source.elements);
        doc.bg = source.bg;
        doc.assignIds();
        boxActive = false;
        boxTargetId = null;
        boxCanvasCaret = false;
        pendingSnapshot = null;
        selection.clear();
        selectedId = null;
        propScroll = 0F;
        dirty = true;
    }

    private void showNotice(final String key, final boolean warn) {
        noticeKey = key;
        noticeWarn = warn;
        noticeUntil = System.currentTimeMillis() + 2600L;
    }

    private boolean clipboardHasDesign() {
        final String text = Minecraft.getInstance().keyboardHandler.getClipboard();
        return text != null && text.startsWith(DESIGN_PREFIX) && text.length() > DESIGN_PREFIX.length();
    }

    // ===== 保存与关闭 =====

    private void save() {
        commitBox();
        endField(true);
        doc.sanitize();
        if (!doc.isWithinSizeLimit()) {
            // 超过 8 KiB：服务端一定会拒，这里直接拦下来并闪红（UI 方案 §5.3）
            flashProp = "size";
            flashUntil = System.currentTimeMillis() + 1200L;
            return;
        }
        final String json = doc.toJsonString();
        if (saveHandler != null) {
            saveHandler.save(targetPos, rev, json);
        }
        dirty = false;
        onClose();
    }

    private void requestClose() {
        commitBox();
        endField(true);
        if (dirty) {
            confirmClose = true;
            return;
        }
        onClose();
    }

    // 数值与颜色解析统一在 board/SignFormat（纯 Java、可离线单测），界面层不再重复实现
}
