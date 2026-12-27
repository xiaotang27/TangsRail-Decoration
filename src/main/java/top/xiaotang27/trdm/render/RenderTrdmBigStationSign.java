package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.IBlock;
import mtr.data.IGui;
import mtr.render.RenderRouteBase;
import mtr.render.RenderTrains;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmBigStationSign;
import top.xiaotang27.trdm.block.SignRuns;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 墙挂大站名牌：底板加正面贴图，牌高 3/4 格。合并段每格各画一块模型，贴图按格子序号切出整段版面的横条，
 * 因而长度不受 8 格限制；贴图尺寸由整段宽高比换算，太宽时降低分辨率而非缩窄牌面。
 */
public class RenderTrdmBigStationSign<T extends BlockTrdmBigStationSign.TileEntityTrdmBigStationSign>
        implements BlockEntityRenderer<T>, IBlock, IGui {

    private static final float BOARD_HALF_DEPTH = BlockTrdmBigStationSign.BOARD_THICKNESS / 2F;
    /** 底板中心相对方块中心的法向偏移（朝外为正）：底板占 [−0.5, −7/16]。 */
    private static final float BOARD_OFFSET = -(0.5F - BOARD_HALF_DEPTH);
    /** 牌面外移量（格），避免与底板共面导致 z-fighting。 */
    private static final float PLATE_OFFSET = -(0.5F - BlockTrdmBigStationSign.BOARD_THICKNESS - 0.01F);

    private static final ResourceLocation BOARD_TEXTURE = new ResourceLocation("minecraft", "textures/block/black_concrete.png");

    /** 每块牌子上次绘制的贴图，新贴图烘焙期间用于占位。 */
    private static final Map<BlockPos, ResourceLocation> LAST_TEXTURES = new HashMap<>();

    public RenderTrdmBigStationSign() {
    }

    @Override
    public void render(T entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        final Level world = entity.getLevel();
        if (world == null) {
            return;
        }
        final BlockPos pos = entity.getBlockPos();
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmBigStationSign)) {
            return;
        }
        final Direction facing = IBlock.getStatePropertySafe(state, BlockTrdmBigStationSign.FACING);

        // 合并段每格各画一块，贴图按格切出对应横条。
        final List<BlockPos> run = SignRuns.collect(world, pos, state.getBlock(), BlockTrdmBigStationSign.FACING, facing);
        final int index = SignRuns.indexOf(run, pos);
        if (index < 0) {
            return;
        }
        final int blocks = run.size();

        final TrdmBigSignContent.Content content = TrdmBigSignContent.resolveCached(world, run);
        if (content == null) {
            return;
        }

        final float aspect = blocks / BlockTrdmBigStationSign.PLATE_HEIGHT;
        final float u0 = index / (float) blocks;
        final float u1 = (index + 1) / (float) blocks;
        ResourceLocation texture = TrdmHeaderTextures.getBigStationSign(content.stationName(), content.badges(),
                content.exitName(), content.zhanStyle(), content.elevator(), aspect);
        if (texture == null) {
            // 新贴图未就绪时沿用上一张，避免闪白。
            texture = LAST_TEXTURES.get(pos);
        }
        if (texture == null) {
            return;
        }
        if (LAST_TEXTURES.size() > 512) {
            LAST_TEXTURES.clear();
        }
        LAST_TEXTURES.put(pos, texture);

        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 right = new Vec3(0, 1, 0).cross(normal);
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 base = Vec3.atCenterOf(pos);
        final Vec3 plateCentre = base.add(normal.scale(PLATE_OFFSET));
        final Vec3 boardCentre = base.add(normal.scale(BOARD_OFFSET));
        final int shading = RenderRouteBase.getShadingColor(facing, IGui.ARGB_WHITE);

        final float halfWidth = 0.5F;
        final float halfHeight = BlockTrdmBigStationSign.PLATE_HEIGHT / 2F;

        RenderTrains.scheduleRender(BOARD_TEXTURE, false, RenderType::entityCutout, (matricesNew, vertexConsumer) -> {
            final Matrix4f pose = matricesNew.last().pose();
            emitBox(pose, vertexConsumer, boardCentre, right, normal, up, halfWidth, BOARD_HALF_DEPTH, halfHeight,
                    shading, light);
        });

        RenderTrains.scheduleRender(texture, false, RenderType::entityCutout, (matricesNew, vertexConsumer) -> {
            final Matrix4f pose = matricesNew.last().pose();
            emitFace(pose, vertexConsumer, plateCentre, right, up, halfWidth, halfHeight, normal, shading, light,
                    u0, u1);
        });
    }

    static void emitFace(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 uAxis, Vec3 vAxis,
                         float halfU, float halfV, Vec3 outward, int argb, int light) {
        emitFace(pose, vertexConsumer, centre, uAxis, vAxis, halfU, halfV, outward, argb, light, 0F, 1F);
    }

    /** 画一个朝外的矩形面，只取贴图的 [u0, u1] 横条（长牌按格切片用）。 */
    static void emitFace(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 uAxis, Vec3 vAxis,
                         float halfU, float halfV, Vec3 outward, int argb, int light, float u0, float u1) {
        final Vec3 topLeft = centre.add(uAxis.scale(-halfU)).add(vAxis.scale(halfV));
        final Vec3 topRight = centre.add(uAxis.scale(halfU)).add(vAxis.scale(halfV));
        final Vec3 bottomRight = centre.add(uAxis.scale(halfU)).add(vAxis.scale(-halfV));
        final Vec3 bottomLeft = centre.add(uAxis.scale(-halfU)).add(vAxis.scale(-halfV));
        final Vec3[] corners = {topLeft, topRight, bottomRight, bottomLeft};
        final float[] u = {u0, u1, u1, u0};
        final float[] v = {0F, 0F, 1F, 1F};

        final Vec3 ab = topRight.subtract(topLeft);
        final Vec3 ac = bottomRight.subtract(topLeft);
        final Vec3 cross = new Vec3(
                ab.y * ac.z - ab.z * ac.y,
                ab.z * ac.x - ab.x * ac.z,
                ab.x * ac.y - ab.y * ac.x);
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

    static void emitBox(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 right, Vec3 normal, Vec3 up,
                        float halfWidth, float halfDepth, float halfHeight, int argb, int light) {
        emitFace(pose, vertexConsumer, centre.add(normal.scale(halfDepth)), right, up, halfWidth, halfHeight, normal, argb, light);
        emitFace(pose, vertexConsumer, centre.add(normal.scale(-halfDepth)), right, up, halfWidth, halfHeight, normal.scale(-1), argb, light);
        emitFace(pose, vertexConsumer, centre.add(up.scale(halfHeight)), right, normal, halfWidth, halfDepth, up, argb, light);
        emitFace(pose, vertexConsumer, centre.add(up.scale(-halfHeight)), right, normal, halfWidth, halfDepth, up.scale(-1), argb, light);
        emitFace(pose, vertexConsumer, centre.add(right.scale(halfWidth)), normal, up, halfDepth, halfHeight, right, argb, light);
        emitFace(pose, vertexConsumer, centre.add(right.scale(-halfWidth)), normal, up, halfDepth, halfHeight, right.scale(-1), argb, light);
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }
}
