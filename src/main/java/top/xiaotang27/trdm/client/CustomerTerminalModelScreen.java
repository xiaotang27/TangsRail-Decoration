package top.xiaotang27.trdm.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockCustomerServiceTerminal;
import top.xiaotang27.trdm.block.BlockCustomerServiceTerminal.Model;

/**
 * 刷子右键客服终端后的模型选择界面。
 *
 * <p><b>编号 → 模型的对应关系固定如下</b>，改界面时不要对调：
 * <ul>
 *     <li>左侧半环 <b>1</b> = {@link Model#ONE} = {@code customer_service_terminal_1}
 *         = 桌面显示器（矮，约 9 像素高）；</li>
 *     <li>右侧半环 <b>2</b> = {@link Model#TWO} = {@code customer_service_terminal_2}
 *         = 自助客服机器（两格高立牌）。</li>
 * </ul>
 * 方块状态的取值（{@code model=one} / {@code model=two}）已经存进存档，
 * 所以显示名以这套编号为准：翻译键 {@code ...terminal_model.one} 必须是「电脑显示屏」。
 */
public final class CustomerTerminalModelScreen extends Screen {

    private static final int GREEN = 0xFF0A7A0A;
    private static final int GREY = 0xFF9E9E9E;
    private static final int INK = 0xFFFFFFFF;

    /** 鼠标悬停时数字放大到的倍数（弹簧会先冲过这个值再回弹，才有「弹性」手感）。 */
    private static final float LABEL_HOVER_SCALE = 2.1F;
    /** 绿色弧段跟着一起弹的倍数：绕环心缩放内外半径，所以是整段变粗变长而不是位移。 */
    private static final float BAND_HOVER_SCALE = 1.16F;
    /** 弹簧刚度 / 阻尼：阻尼取临界阻尼(2√刚度≈30)的一半不到，留一次明显过冲。 */
    private static final float LABEL_STIFFNESS = 260F;
    private static final float LABEL_DAMPING = 15F;
    /** 单帧最大步长（秒）：切窗口回来时 dt 会很大，不夹住弹簧会直接炸开。 */
    private static final float MAX_STEP = 0.05F;

    /** 模型预览的包围半径（格）：1 号是矮的显示器、2 号是两格高自助机。 */
    private static final float PREVIEW_RADIUS_ONE = 0.30F;
    private static final float PREVIEW_RADIUS_TWO = 1.05F;
    /** 预览只占内圈的这个比例，给一起弹大的弧段 + 数字留出空当。 */
    private static final float PREVIEW_FIT = 0.76F;

    private final BlockPos pos;
    private Model current;
    private Model hovered;
    private float previewAngle;
    /** 两侧标签各自的弹簧位移 / 速度（下标 0 = 样式 1，1 = 样式 2）。 */
    private final float[] labelScale = {1F, 1F};
    private final float[] labelVelocity = {0F, 0F};
    private long lastFrameNanos;

    public CustomerTerminalModelScreen(BlockPos pos, Model current) {
        super(Component.translatable("gui.trdm.terminal_model.title"));
        this.pos = pos;
        this.current = current == null ? Model.ONE : current;
    }

    private int centreX() {
        return this.width / 2;
    }

    private int centreY() {
        return Math.round(this.height * 0.43F);
    }

    private int outerRadius() {
        return Math.round(Math.min(this.width, this.height) * 0.30F);
    }

    private int innerRadius() {
        return Math.round(outerRadius() * 0.62F);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0xE62A2A2A);
        final float dt = stepSeconds();
        previewAngle += 0.7F;
        final int cx = centreX();
        final int cy = centreY();
        final int outer = outerRadius();
        final int inner = innerRadius();
        hovered = sideAt(mouseX, mouseY, cx, cy, inner, outer);

        final boolean oneActive = hovered != null ? hovered == Model.ONE : current == Model.ONE;
        final boolean twoActive = hovered != null ? hovered == Model.TWO : current == Model.TWO;

        // 高亮那侧「绿色弧段 + 数字」用同一个弹簧一起弹大；移开鼠标再一起弹回
        springLabel(0, oneActive, dt);
        springLabel(1, twoActive, dt);
        final float bandOne = bandScale(labelScale[0]);
        final float bandTwo = bandScale(labelScale[1]);
        drawHalf(graphics, cx, cy, inner * bandOne, outer * bandOne, 90, 270, oneActive ? GREEN : GREY);
        drawHalf(graphics, cx, cy, inner * bandTwo, outer * bandTwo, -90, 90, twoActive ? GREEN : GREY);

        // 数字跟着自己那段弧的中线走，弧弹大时数字一起外移 + 放大，始终贴在弧中央
        final float midRadius = (inner + outer) / 2F;
        drawLabel(graphics, "1", cx - midRadius * bandOne, cy, labelScale[0]);
        drawLabel(graphics, "2", cx + midRadius * bandTwo, cy, labelScale[1]);

        drawPreview(graphics, hovered == null ? current : hovered, cx, cy, inner);

        final PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.scale(3.0F, 3.0F, 1F);
        graphics.drawString(this.font, this.title, 28, 20, INK);
        pose.popPose();

        // 「已选择模型」跟着当前高亮那侧走（鼠标悬停时显示悬停的，移开则显示已应用的）
        final Model active = hovered != null ? hovered : current;
        final String selected = Component.translatable("gui.trdm.terminal_model.selected",
                Component.translatable(active == Model.ONE
                        ? "gui.trdm.terminal_model.one" : "gui.trdm.terminal_model.two").getString())
                .getString();
        // 弧段弹大时外沿会到 outer × BAND_HOVER_SCALE，文本从那儿再往下起，才不会被高亮标签压住
        final float textTop = cy + outer * BAND_HOVER_SCALE + 20F;
        graphics.drawString(this.font, selected,
                Math.round((this.width - this.font.width(selected)) / 2F),
                Math.round(textTop), INK);
        final String apply = Component.translatable("gui.trdm.terminal_model.apply").getString();
        graphics.drawString(this.font, apply,
                Math.round((this.width - this.font.width(apply)) / 2F),
                Math.round(textTop + 18F), 0xFFD0D0D0);

        final String version = "TangsRail Decoration Version " + FabricLoader.getInstance()
                .getModContainer("trdm").map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("?");
        graphics.drawString(this.font, version, 55, this.height - 28, 0xFFB8B8B8);
    }

    /** 真实帧间隔（秒），夹在 [0, MAX_STEP]：掉帧 / 切窗口回来时不让弹簧一步跳飞。 */
    private float stepSeconds() {
        final long now = System.nanoTime();
        final float dt = lastFrameNanos == 0L ? 1F / 60F : (now - lastFrameNanos) / 1_000_000_000F;
        lastFrameNanos = now;
        return Math.max(0F, Math.min(dt, MAX_STEP));
    }

    /**
     * 一个标签的阻尼弹簧：{@code a = k(target - x) - c·v}。
     * 阻尼小于临界阻尼，所以会先冲过目标再回弹 —— 这就是「弹性变大」。
     * 步长再切成 ≤1/120 秒的子步积分，低帧率下也不会数值发散。
     */
    private void springLabel(int index, boolean active, float dt) {
        final float target = active ? LABEL_HOVER_SCALE : 1F;
        float x = labelScale[index];
        float v = labelVelocity[index];
        int steps = Math.max(1, (int) Math.ceil(dt / (1F / 120F)));
        final float h = dt / steps;
        for (int step = 0; step < steps; step++) {
            v += (LABEL_STIFFNESS * (target - x) - LABEL_DAMPING * v) * h;
            x += v * h;
        }
        labelScale[index] = x;
        labelVelocity[index] = v;
    }

    /**
     * 把数字的弹簧值换算成弧段缩放：0→1 的进度乘到弧段幅度上，
     * 所以弧和数字<b>同一条弹簧曲线</b>（含过冲回弹），只是幅度不同。
     */
    private static float bandScale(float labelSpring) {
        final float progress = (labelSpring - 1F) / (LABEL_HOVER_SCALE - 1F);
        return 1F + (BAND_HOVER_SCALE - 1F) * progress;
    }

    /** 以 (x, y) 为中心按 scale 倍画标签：放大时向四周均匀长，不会偏移出半环。 */
    private void drawLabel(GuiGraphics graphics, String text, float x, float y, float scale) {
        final float safe = Math.max(0.1F, scale);
        final float halfWidth = this.font.width(text) / 2F;
        final float halfHeight = this.font.lineHeight / 2F;
        final PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0F);
        pose.scale(safe, safe, 1F);
        graphics.drawString(this.font, text, Math.round(-halfWidth), Math.round(-halfHeight), INK);
        pose.popPose();
    }

    private Model sideAt(double mouseX, double mouseY, int cx, int cy, int inner, int outer) {
        final double dx = mouseX - cx;
        final double dy = mouseY - cy;
        final double distance = Math.sqrt(dx * dx + dy * dy);
        if (distance < inner || distance > outer) {
            return null;
        }
        return dx < 0 ? Model.ONE : Model.TWO;
    }

    private void drawHalf(GuiGraphics graphics, int cx, int cy, float inner, float outer,
                          double startDeg, double endDeg, int color) {
        final Matrix4f matrix = graphics.pose().last().pose();
        final Tesselator tesselator = Tesselator.getInstance();
        final BufferBuilder buffer = tesselator.getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        final int segments = 96;
        final float r = ((color >> 16) & 0xFF) / 255F;
        final float g = ((color >> 8) & 0xFF) / 255F;
        final float b = (color & 0xFF) / 255F;
        final float a = ((color >> 24) & 0xFF) / 255F;
        for (int index = 0; index < segments; index++) {
            final double t0 = Math.toRadians(startDeg + (endDeg - startDeg) * index / segments);
            final double t1 = Math.toRadians(startDeg + (endDeg - startDeg) * (index + 1) / segments);
            final float ox0 = cx + (float) Math.cos(t0) * outer;
            final float oy0 = cy + (float) Math.sin(t0) * outer;
            final float ox1 = cx + (float) Math.cos(t1) * outer;
            final float oy1 = cy + (float) Math.sin(t1) * outer;
            final float ix0 = cx + (float) Math.cos(t0) * inner;
            final float iy0 = cy + (float) Math.sin(t0) * inner;
            final float ix1 = cx + (float) Math.cos(t1) * inner;
            final float iy1 = cy + (float) Math.sin(t1) * inner;
            buffer.vertex(matrix, ox0, oy0, 0).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, ix0, iy0, 0).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, ox1, oy1, 0).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, ox1, oy1, 0).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, ix0, iy0, 0).color(r, g, b, a).endVertex();
            buffer.vertex(matrix, ix1, iy1, 0).color(r, g, b, a).endVertex();
        }
        tesselator.end();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private void drawPreview(GuiGraphics graphics, Model model, int cx, int cy, int inner) {
        final BlockState state = Trdm.CUSTOMER_SERVICE_TERMINAL.defaultBlockState()
                .setValue(BlockCustomerServiceTerminal.MODEL, model)
                .setValue(BlockCustomerServiceTerminal.FACING, Direction.NORTH);
        // 按模型包围半径把旋转动画收进内圈：标签弹大时也不会盖住模型
        final float radius = model == Model.ONE ? PREVIEW_RADIUS_ONE : PREVIEW_RADIUS_TWO;
        final float scale = inner * PREVIEW_FIT / radius;
        final float height = model == Model.ONE ? 8.8347F / 16F : 2F;
        final PoseStack pose = graphics.pose();
        RenderSystem.enableDepthTest();
        pose.pushPose();
        pose.translate(cx, cy, 260F);
        pose.scale(scale, -scale, scale);
        pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(18F));
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(previewAngle));
        pose.translate(-0.5F, -height / 2F, -0.5F);
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(state, pose,
                graphics.bufferSource(), LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        pose.popPose();
        graphics.flush();
        RenderSystem.disableDepthTest();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= 0 && mouseX < this.width
                && mouseY >= 0 && mouseY < this.height) {
            final Model chosen = sideAt(mouseX, mouseY, centreX(), centreY(), innerRadius(), outerRadius());
            if (chosen != null) {
                current = chosen;
                TicketClientNetwork.setTerminalModel(pos, chosen);
                this.onClose();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
