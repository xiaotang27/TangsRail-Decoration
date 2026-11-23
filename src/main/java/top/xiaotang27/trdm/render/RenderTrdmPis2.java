package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.IBlock;
import mtr.data.IGui;
import mtr.render.MoreRenderLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmPis2;

/**
 * 乘客咨询显示屏（样式 2）渲染器。
 * <p>
 * <b>外壳由原版模型渲染器画</b>（{@link BlockTrdmPis2#getRenderShape()} 返回 {@code MODEL}，
 * 模型 {@code rv_pids_sil_1.json} 原样使用，不镜像、不翻转）；这个渲染器<b>只负责铺动态画面</b>。
 * <p>
 * 画面贴在模型里那些「黑色屏幕面板」上 —— 也就是 {@code rv_pids_sil_1.json} 里 z 两端相等、
 * 横跨整个开口的那些零厚度大板（模型里有<b>两块</b>，两块都要铺）。
 * 靠几何特征自动找出来，模型里加一块就自动多一块，不用改代码。
 * <p>
 * 模型坐标 → 世界：{@code model +X → 观众右手}、{@code +Y → 上}、{@code +Z → 方块朝向}，
 * 并且模型 0~16 就对应方块本体，所以映射中心是 (8, 8, 8)。
 */
public class RenderTrdmPis2<T extends BlockTrdmPis2.TileEntityTrdmPis2> extends RenderTrdmPis<T> {

    /** 模型映射中心：x / y 取方块中心，z 从方块 z=0 起算所以也是 8。 */
    private static final float MODEL_CENTRE_X = 8F;
    private static final float MODEL_CENTRE_Y = 8F;
    private static final float MODEL_CENTRE_Z = 8F;

    /** 面板判定：零厚度（z 两端相等）且横向跨度超过这个像素数。 */
    private static final float PANEL_MIN_WIDTH = 15F;
    /** 画面离面板平面往外的距离（格），避免和面板共面打架。 */
    private static final float PANEL_GAP = 0.01F;

    public RenderTrdmPis2() {
    }

    @Override
    public void render(T entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers,
                       int light, int overlay) {
        final Level world = entity.getLevel();
        if (world == null) {
            return;
        }
        final BlockPos pos = entity.getBlockPos();
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmPis2)) {
            return;
        }

        // ===== 版面：和父类逐行一致（站台 → 跑马灯偏移 → 版面视图 → 广告 → 合成上传）=====
        final long now = System.currentTimeMillis();
        final long platformId = TrdmPisData.resolvePlatformId(pos, entity.getPlatformId());
        final float tickerOffset = (now % 60_000L) / 1000F * TrdmPisPanel.TICKER_SPEED;
        final TrdmPisPanel.View view = TrdmPisData.view(platformId,
                TrdmPisGlobal.combined(entity.getTicker()), tickerOffset);

        final Holder holder = HOLDERS.computeIfAbsent(pos, ignored -> new Holder());
        final boolean adsEnabled = entity.isAdsEnabled();
        final TrdmPisAds.Ad ad = adsEnabled
                ? TrdmPisAds.current(resolveAdOrder(entity), entity.getAdEnabled(), entity.getAdTimes())
                : null;
        updatePlate(holder, view, ad, adsEnabled);
        if (holder.plateId == null) {
            return;
        }

        final Direction facing = IBlock.getStatePropertySafe(state, BlockTrdmPis2.FACING);
        // 模型跨两格：只让<b>排头</b>那格（背后还有一格 pis_2）把整份模型和两块画面画一遍，
        // 否则两格各画一遍 = 所有面共面 = 爆闪。
        final BlockPos behind = pos.relative(BlockTrdmPis2.backOf(facing));
        if (!(world.getBlockState(behind).getBlock() instanceof BlockTrdmPis2)) {
            return;
        }
        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 right = up.cross(normal);
        // BER 的 pose 已经平移到这一格的原点，中心就是格子中心
        final Vec3 origin = new Vec3(0.5, 0.5, 0.5);
        final Matrix4f pose = matrices.last().pose();

        final VertexConsumer plate = vertexConsumers.getBuffer(MoreRenderLayers.getLight(holder.plateId, false));
        final boolean videoReady = holder.videoFrame != null && uploadVideoFrame(holder);
        final VertexConsumer video = videoReady
                ? vertexConsumers.getBuffer(MoreRenderLayers.getLight(holder.videoId, false))
                : null;

        // 每一块黑色屏幕面板都要铺一张动态画面
        for (final TrdmModel.RotElement element : TrdmModel.loadRotated(TrdmModel.PIDS2)) {
            if (!isPanel(element)) {
                continue;
            }
            final float panelCentreX = (element.x1() + element.x2()) / 2F;
            final float panelCentreY = (element.y1() + element.y2()) / 2F;
            // 面板宽就是可用宽度，按 16:9 算高；比面板矮，上下留的正好是黑边
            final float halfWidth = Math.min((element.x2() - element.x1()) / 2F,
                    (element.y2() - element.y1()) / 2F * 16F / 9F);
            final float halfHeight = halfWidth * 9F / 16F;
            final Vec3 panelCentre = origin
                    .add(right.scale((panelCentreX - MODEL_CENTRE_X) / 16F))
                    .add(up.scale((panelCentreY - MODEL_CENTRE_Y) / 16F))
                    .add(normal.scale((element.z1() - MODEL_CENTRE_Z) / 16F));
            final Vec3 screenCentre = panelCentre.add(normal.scale(PANEL_GAP));
            emitScreen(pose, plate, screenCentre, right, up, normal,
                    halfWidth / 16F, halfHeight / 16F, 0F, 1F, 0F, 1F);

            if (video != null) {
                final int[] rect = TrdmPisPanel.adRect(TrdmPisPanel.CANVAS_WIDTH);
                final float u0 = rect[0] / (float) TrdmPisPanel.CANVAS_WIDTH;
                final float u1 = (rect[0] + rect[2]) / (float) TrdmPisPanel.CANVAS_WIDTH;
                final float v0 = rect[1] / (float) TrdmPisPanel.CANVAS_HEIGHT;
                final float v1 = (rect[1] + rect[3]) / (float) TrdmPisPanel.CANVAS_HEIGHT;
                // 广告位取版面的 uv 子矩形，但视频是自己一张贴图，所以它的 uv 仍然铺满 0..1
                emitSubScreen(pose, video, screenCentre, right, up, normal,
                        halfWidth / 16F, halfHeight / 16F, u0, u1, v0, v1);
            }
        }
    }

    /** 零厚度、横跨整个开口的大板 = 模型里的黑色屏幕面板。 */
    private static boolean isPanel(TrdmModel.RotElement element) {
        return Math.abs(element.z1() - element.z2()) < 1e-4F && (element.x2() - element.x1()) > PANEL_MIN_WIDTH;
    }

    /** 一整块画面。 */
    private static void emitScreen(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 right, Vec3 up,
                                   Vec3 normal, float halfWidth, float halfHeight,
                                   float u0, float u1, float v0, float v1) {
        final Vec3 topLeft = centre.subtract(right.scale(halfWidth)).add(up.scale(halfHeight));
        final Vec3 topRight = centre.add(right.scale(halfWidth)).add(up.scale(halfHeight));
        final Vec3 bottomRight = centre.add(right.scale(halfWidth)).subtract(up.scale(halfHeight));
        final Vec3 bottomLeft = centre.subtract(right.scale(halfWidth)).subtract(up.scale(halfHeight));
        emit(pose, vertexConsumer, topLeft, topRight, bottomRight, bottomLeft, normal,
                u0, u1, v0, v1, IGui.ARGB_WHITE, MAX_LIGHT_GLOWING);
    }

    /** 版面里的一个 uv 子矩形（视频广告用），位置按同一块面板的归一化坐标算。 */
    private static void emitSubScreen(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 right, Vec3 up,
                                      Vec3 normal, float halfWidth, float halfHeight,
                                      float u0, float u1, float v0, float v1) {
        final float left = (2F * u0 - 1F) * halfWidth;
        final float rightEdge = (2F * u1 - 1F) * halfWidth;
        final float top = (1F - 2F * v0) * halfHeight;
        final float bottom = (1F - 2F * v1) * halfHeight;
        final Vec3 lifted = centre.add(normal.scale(VIDEO_LAYER_GAP));
        final Vec3 topLeft = lifted.add(right.scale(left)).add(up.scale(top));
        final Vec3 topRight = lifted.add(right.scale(rightEdge)).add(up.scale(top));
        final Vec3 bottomRight = lifted.add(right.scale(rightEdge)).add(up.scale(bottom));
        final Vec3 bottomLeft = lifted.add(right.scale(left)).add(up.scale(bottom));
        emit(pose, vertexConsumer, topLeft, topRight, bottomRight, bottomLeft, normal,
                0F, 1F, 0F, 1F, IGui.ARGB_WHITE, MAX_LIGHT_GLOWING);
    }

    /** 顶点顺序按叉积和朝外法线现场判一次，写死会被背面剔除吃掉。 */
    private static void emit(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 topLeft, Vec3 topRight,
                             Vec3 bottomRight, Vec3 bottomLeft, Vec3 outward,
                             float u0, float u1, float v0, float v1, int argb, int light) {
        final Vec3[] corners = {topLeft, topRight, bottomRight, bottomLeft};
        final float[] u = {u0, u1, u1, u0};
        final float[] v = {v0, v0, v1, v1};
        final Vec3 ab = topRight.subtract(topLeft);
        final Vec3 ac = bottomRight.subtract(topLeft);
        final Vec3 cross = new Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x);
        final boolean reversed = cross.dot(outward) < 0;
        for (int index = 0; index < 4; index++) {
            final int actual = reversed ? 3 - index : index;
            final Vec3 corner = corners[actual];
            vertexConsumer.vertex(pose, (float) corner.x, (float) corner.y, (float) corner.z)
                    .color(argb)
                    .uv(u[actual], v[actual])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal((float) outward.x, (float) outward.y, (float) outward.z)
                    .endVertex();
        }
    }

    /**
     * 关掉视锥剔除：面板在模型里伸出去超过一格，按方块包围盒剔除的话站在边上会整块消失。
     */
    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }
}
