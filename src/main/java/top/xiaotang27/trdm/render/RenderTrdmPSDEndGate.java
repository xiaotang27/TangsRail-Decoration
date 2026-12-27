package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import mtr.block.BlockPSDAPGBase;
import mtr.block.IBlock;
import mtr.client.ClientCache;
import mtr.client.ClientData;
import mtr.mappings.BlockEntityRendererMapper;
import mtr.mappings.ModelDataWrapper;
import mtr.mappings.ModelMapper;
import mtr.render.MoreRenderLayers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockTrdmEndGateModels;
import top.xiaotang27.trdm.block.BlockTrdmPSDEndGate;
import top.xiaotang27.trdm.block.BlockTrdmPSDTop;
import top.xiaotang27.trdm.client.TrdmEndGateAnim;
import top.xiaotang27.trdm.client.TrdmEndGateDrag;

/**
 * 端门渲染器：从铰链格下半格绘完整段。整段玻璃绕最外侧竖轴转 90° 摆向站台侧，转开跨出单格，故需 BER；
 * 装饰条随门扇转动；门楣灯不随门转，开门亮、关门灭、按整段居中，且不画吊板、线路图和色带。
 * 下方为端门时 RenderTrdmPSDTop 直接返回，避免重复绘制。
 */
public class RenderTrdmPSDEndGate<T extends BlockTrdmPSDEndGate.TileEntityTrdmPSDEndGate>
        extends BlockEntityRendererMapper<T> implements IBlock {

    /** 端门玻璃与门楣模型比普通 PSD 沿 -x 多移 2 像素（玻璃 x 2~4→0~2，门楣同理）；渲染端相对方块中心的距离须计入该偏移，否则错位。 */
    private static final float MODEL_X_OFFSET = 2F / 16F;

    /** 玻璃板中面沿 facing 离方块中心的距离：门扇转 180° 后由 MODEL_LEAF_X_SHIFT 拉回 x=0 边界，中面距边界 1/16。 */
    private static final double PANE_MID_OFFSET = 0.5D - 1D / 16D;
    /** 门扇模型沿 +facing 回拉的像素数：转 180° 后玻璃落在 x 14~16，回拉 14 像素可重贴方块边界（x 0~2）。 */
    private static final float MODEL_LEAF_X_SHIFT = 14F / 16F;

    private static final float[] UP_AXIS = {0F, 1F, 0F};

    /** 门排最大扫描格数，防死循环。 */
    private static final int MAX_RUN = 64;

    // 装饰条：版面同 RenderTrdmPSDTop 的玻璃装饰带，随门扇转动。
    private static final float BAND_HEIGHT = TrdmDecalBand.HEIGHT_BLOCKS;
    /** 装饰带竖直中心：端门贴图透明窗跨 y=5~30.5 像素（上下两格合计），取中点 17.75/16 格。 */
    private static final float BAND_CENTRE_Y = 17.75F / 16F;
    /** 玻璃两面到方块中心的距离（法线朝 -facing / +facing），含端门 2 像素偏移。 */
    private static final float GLASS_SURFACE_4 = 4F / 16F + MODEL_X_OFFSET;
    private static final float GLASS_SURFACE_6 = 6F / 16F + MODEL_X_OFFSET;
    private static final float BAND_NUDGE = 0.004F;
    /** 装饰带两端各内收 3/16，贴图每格透明窗为 z 3/16~13/16，避免压到两侧各 3 像素的边框。 */
    private static final float BAND_END_INSET = 3F / 16F;

    /** 灯底边距门楣下沿的高度；门楣位于下半格上方第 2 格。 */
    private static final float LAMP_FROM_BOTTOM = 3F / 16F;
    /** MTR 原版门灯贴图 light_on / light_off。 */
    private static final ResourceLocation LAMP_ON = new ResourceLocation("mtr", "textures/block/light_on.png");
    private static final ResourceLocation LAMP_OFF = new ResourceLocation("mtr", "textures/block/light_off.png");

    /** 门灯固定模型：3×1×1 像素（同滑动门左右两灯拼合），以自身中心为原点、底面 y=0，便于直接摆位。 */
    private static final ModelSingleCube MODEL_LAMP =
            new ModelSingleCube(16, 16, 6.5F, 16F, 7.5F, 3, 1, 1);

    public RenderTrdmPSDEndGate(BlockEntityRenderDispatcher dispatcher) {
        super(dispatcher);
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
        if (!(state.getBlock() instanceof BlockTrdmPSDEndGate)) {
            return;
        }
        // 两格高的门只在下半格绘制一次。
        if (IBlock.getStatePropertySafe(state, HALF) != DoubleBlockHalf.LOWER) {
            return;
        }

        final Direction facing = IBlock.getStatePropertySafe(state, HorizontalDirectionalBlock.FACING);
        final int back = runLength(world, pos, facing, facing.getCounterClockWise());
        final int forth = runLength(world, pos, facing, facing.getClockWise());

        // 铰链取在门排最外侧：再往外已不是屏蔽门门排。
        final boolean ccwOuter = !psdRunContinues(world, pos.relative(facing.getCounterClockWise(), back + 1));
        final BlockPos hingeCell;
        final Direction intoRun;
        if (ccwOuter) {
            hingeCell = pos.relative(facing.getCounterClockWise(), back);
            intoRun = facing.getClockWise();
        } else {
            hingeCell = pos.relative(facing.getClockWise(), forth);
            intoRun = facing.getCounterClockWise();
        }
        if (!hingeCell.equals(pos)) {
            return;
        }

        final int step = BlockTrdmPSDEndGate.openStep(state);
        // 铰链竖轴：沿 facing 到玻璃中面，沿门排位于铰链格外边界。
        double pivotX = hingeCell.getX() + 0.5D + facing.getStepX() * PANE_MID_OFFSET;
        double pivotZ = hingeCell.getZ() + 0.5D + facing.getStepZ() * PANE_MID_OFFSET;
        if (facing.getAxis() == Direction.Axis.Z) {
            // facing 沿 z 时门排沿 x，边界也取 x 方向。
            pivotX = hingeCell.getX() + (intoRun.getStepX() > 0 ? 0D : 1D);
        } else {
            pivotZ = hingeCell.getZ() + (intoRun.getStepZ() > 0 ? 0D : 1D);
        }
        // 拖动时跟手；单击开关按固定角速度缓动，正反方向都有动画。
        final float angleDegrees = TrdmEndGateAnim.angleDegrees(state, pos);
        final float signedAngle = Math.copySign(angleDegrees, swingAngle(intoRun, facing));
        final float pivotDx = (float) (pivotX - pos.getX());
        final float pivotDz = (float) (pivotZ - pos.getZ());

        // 门扇模型本身 2 格高，每格只画一次；玻璃已在 x 0~2（含端门偏移），无需再平移 2 像素。
        matrices.pushPose();
        matrices.translate(pivotDx, 0F, pivotDz);
        matrices.mulPose(Axis.YP.rotationDegrees(signedAngle));
        matrices.translate(-pivotDx, 0F, -pivotDz);
        renderLeaf(world, pos, facing, back, forth, matrices, vertexConsumers, light, overlay);
        matrices.popPose();

        // 装饰条按端门玻璃面定位（GLASS_SURFACE_*），只随门扇转动。
        matrices.pushPose();
        matrices.translate(pivotDx, 0F, pivotDz);
        matrices.mulPose(Axis.YP.rotationDegrees(signedAngle));
        matrices.translate(-pivotDx, 0F, -pivotDz);
        renderDecalBand(world, pos, facing, back, forth, matrices, vertexConsumers, light);
        matrices.popPose();

        // 灯固定在门楣上，不随门转动。
        renderLamp(world, pos, facing, back, forth, angleDegrees > 1F, matrices, vertexConsumers, light, overlay);
    }

    /** 端门模型状态：SIDE 取该格自己的拼接状态（MTR connectGlass 维护），FACING 复用 MTR 玻璃的 y 旋转表，避免手算朝向。 */
    private static BlockState leafModelState(Direction facing, mtr.block.IBlock.EnumSide side) {
        return Trdm.PSD_END_GATE_MODELS.defaultBlockState()
                .setValue(BlockTrdmEndGateModels.SIDE, side)
                .setValue(HorizontalDirectionalBlock.FACING, facing);
    }

    /** 逐格绘制 2 格高的门扇模型（每格一块，已覆盖上下两格）；朝向与左右段选型由模型状态决定，这里只平移。 */
    private void renderLeaf(Level world, BlockPos pos, Direction facing, int back, int forth,
                            PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        for (int i = -back; i <= forth; i++) {
            final BlockPos cell = pos.relative(facing.getClockWise(), i);
            final BlockState cellState = world.getBlockState(cell);
            if (!(cellState.getBlock() instanceof BlockTrdmPSDEndGate)) {
                continue;
            }
            final BlockState modelState = leafModelState(facing,
                    IBlock.getStatePropertySafe(cellState, IBlock.SIDE_EXTENDED));
            matrices.pushPose();
            matrices.translate(cell.getX() - pos.getX(), cell.getY() - pos.getY(), cell.getZ() - pos.getZ());
            matrices.translate(facing.getStepX() * MODEL_LEAF_X_SHIFT, 0F, facing.getStepZ() * MODEL_LEAF_X_SHIFT);
            Minecraft.getInstance().getBlockRenderer().renderSingleBlock(
                    modelState, matrices, vertexConsumers, light, overlay);
            matrices.popPose();
        }
    }

    /** 玻璃装饰条：线路色底加中央 slogan，不画人字纹；与门扇共用 pose，开门时随门转动。 */
    private void renderDecalBand(Level world, BlockPos pos, Direction facing, int back, int forth,
                                 PoseStack matrices, MultiBufferSource vertexConsumers, int light) {
        final BlockPos headerPos = pos.above(2);
        if (!(world.getBlockEntity(headerPos) instanceof BlockTrdmPSDTop.TileEntityTrdmPSDTop header)) {
            return;
        }
        final long platformId = header.getPlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE);
        if (platformId == 0) {
            return;
        }
        final List<ClientCache.PlatformRouteDetails> routes = ClientData.DATA_CACHE.requestPlatformIdToRoutes(platformId);
        if (routes == null || routes.isEmpty()) {
            return;
        }
        final BlockState headerState = world.getBlockState(headerPos);
        final int bandStyle = BlockTrdmPSDTop.bandStyle(headerState);
        final boolean arrowLeft = (IBlock.getStatePropertySafe(headerState, BlockTrdmPSDTop.ARROW_DIRECTION)
                & 0b01) == 0;
        final int runBlocks = back + forth + 1;
        final float span = Math.max(BAND_HEIGHT, runBlocks - BAND_END_INSET * 2);
        final ResourceLocation texture = TrdmHeaderTextures.getDecalBand(
                bandStyle, routes.get(0).routeColor, span / BAND_HEIGHT, arrowLeft, false, true);
        if (texture == null) {
            return;
        }

        final VertexConsumer consumer = vertexConsumers.getBuffer(RenderType.entityCutout(texture));
        final Direction runDir = facing.getClockWise();
        // 沿门排的中心；以 pos 为原点、沿 runDir 为正。
        final float midAlong = (forth - back) / 2F;
        final float[] uAxis = {runDir.getStepX(), 0F, runDir.getStepZ()};
        // 玻璃两面：站台面法线 -facing，轨道面法线 +facing。
        for (final boolean platformFace : new boolean[]{true, false}) {
            final float distance = platformFace ? GLASS_SURFACE_4 - BAND_NUDGE : GLASS_SURFACE_6 + BAND_NUDGE;
            final float[] normal = platformFace
                    ? new float[]{-facing.getStepX(), 0F, -facing.getStepZ()}
                    : new float[]{facing.getStepX(), 0F, facing.getStepZ()};
            final float[] centre = {
                    0.5F + uAxis[0] * midAlong + facing.getStepX() * distance,
                    BAND_CENTRE_Y,
                    0.5F + uAxis[2] * midAlong + facing.getStepZ() * distance};
            emitQuad(matrices.last().pose(), consumer, centre, uAxis, span / 2F, UP_AXIS, BAND_HEIGHT / 2F, normal,
                    light, 0xFFFFFFFF);
        }
    }

    /**
     * 门楣灯：模型经 ModelSingleCube / ModelPart 渲染，顶点属性由原版按渲染层格式写入，避免手写四边形错位。
     * 位于门楣朝站台面、距下沿 LAMP_FROM_BOTTOM，沿整段居中；亮灯时把亮度拉满至 0xF000F0。
     */
    private void renderLamp(Level world, BlockPos pos, Direction facing, int back, int forth, boolean open,
                            PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        if (!(world.getBlockState(pos.above(2)).getBlock() instanceof BlockTrdmPSDTop)) {
            return;
        }
        final ResourceLocation texture = open ? LAMP_ON : LAMP_OFF;
        final VertexConsumer consumer = vertexConsumers.getBuffer(MoreRenderLayers.getExterior(texture));
        final Direction runDir = facing.getClockWise();
        final float midAlong = (forth - back) / 2F;
        // 门楣站台面距中心 4/16，灯厚 1 像素，再外凸半像素。
        final float distance = 2F / 16F + MODEL_X_OFFSET - 0.5F / 16F;
        matrices.pushPose();
        matrices.translate(
                0.5F + runDir.getStepX() * midAlong + facing.getStepX() * distance,
                2F + LAMP_FROM_BOTTOM,
                0.5F + runDir.getStepZ() * midAlong + facing.getStepZ() * distance);
        // 模型 +x（灯的长边）对准门排方向。
        matrices.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        MODEL_LAMP.renderToBuffer(matrices, consumer, open ? 0xF000F0 : light, OverlayTexture.NO_OVERLAY,
                1F, 1F, 1F, 1F);
        matrices.popPose();
    }

    private static class ModelSingleCube extends EntityModel<Entity> {

        private final ModelMapper cube;

        private ModelSingleCube(int textureWidth, int textureHeight, float x, float y, float z,
                                int length, int height, int depth) {
            final ModelDataWrapper modelDataWrapper = new ModelDataWrapper(this, textureWidth, textureHeight);
            cube = new ModelMapper(modelDataWrapper);
            cube.texOffs(0, 0).addBox(x - 8F, y - 16F, z - 8F, length, height, depth, 0, false);
            modelDataWrapper.setModelPart(textureWidth, textureHeight);
            cube.setModelPart();
        }

        @Override
        public void renderToBuffer(PoseStack matrices, VertexConsumer vertices, int packedLight, int packedOverlay,
                                   float red, float green, float blue, float alpha) {
            cube.render(matrices, vertices, 0, 0, 0, packedLight, packedOverlay);
        }

        @Override
        public void setupAnim(Entity entity, float limbAngle, float limbDistance, float animationProgress,
                              float headYaw, float headPitch) {
        }
    }

    /** 绘制矩形面；绕序按法线现场判定，保证正面朝 normal。 */
    private static void emitQuad(Matrix4f pose, VertexConsumer consumer, float[] centre,
                                 float[] uAxis, float halfU, float[] vAxis, float halfV,
                                 float[] normal, int light, int argb) {
        final float[][] corners = {
                {centre[0] + uAxis[0] * halfU + vAxis[0] * halfV,
                        centre[1] + uAxis[1] * halfU + vAxis[1] * halfV,
                        centre[2] + uAxis[2] * halfU + vAxis[2] * halfV, 1F, 0F},
                {centre[0] - uAxis[0] * halfU + vAxis[0] * halfV,
                        centre[1] - uAxis[1] * halfU + vAxis[1] * halfV,
                        centre[2] - uAxis[2] * halfU + vAxis[2] * halfV, 0F, 0F},
                {centre[0] - uAxis[0] * halfU - vAxis[0] * halfV,
                        centre[1] - uAxis[1] * halfU - vAxis[1] * halfV,
                        centre[2] - uAxis[2] * halfU - vAxis[2] * halfV, 0F, 1F},
                {centre[0] + uAxis[0] * halfU, centre[1] - halfV, centre[2] + uAxis[2] * halfU, 1F, 1F}};

        final float[] ab = {corners[1][0] - corners[0][0], corners[1][1] - corners[0][1], corners[1][2] - corners[0][2]};
        final float[] ac = {corners[2][0] - corners[0][0], corners[2][1] - corners[0][1], corners[2][2] - corners[0][2]};
        final float nx = ab[1] * ac[2] - ab[2] * ac[1];
        final float ny = ab[2] * ac[0] - ab[0] * ac[2];
        final float nz = ab[0] * ac[1] - ab[1] * ac[0];
        final boolean reversed = nx * normal[0] + ny * normal[1] + nz * normal[2] < 0;

        final int order = reversed ? -1 : 1;
        final int first = reversed ? 3 : 0;
        for (int i = 0; i < 4; i++) {
            final float[] corner = corners[Math.floorMod(first + order * i, 4)];
            consumer.vertex(pose, corner[0], corner[1], corner[2])
                    .color(argb)
                    .uv(corner[3], corner[4])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal(normal[0], normal[1], normal[2])
                    .endVertex();
        }
    }

    /** 求将「由铰链沿门排进入」转向站台侧的 ±90°：ItemTrdmPSD 以玩家朝向为 FACING，玩家站在站台上朝轨道放置，故站台在 facing 反向；正负号由 Axis.YP 实际旋转验证。 */
    private static float swingAngle(Direction intoRun, Direction facing) {
        final Direction platform = facing.getOpposite();
        final Vector3f direction = new Vector3f(intoRun.getStepX(), 0F, intoRun.getStepZ());
        direction.rotate(Axis.YP.rotationDegrees(90F));
        final boolean toPlatform = Math.round(direction.x()) == platform.getStepX()
                && Math.round(direction.z()) == platform.getStepZ();
        return toPlatform ? 90F : -90F;
    }

    /** 从 pos 沿 direction 数相邻同朝向端门格数（不含 pos，最多 MAX_RUN）。 */
    private static int runLength(Level world, BlockPos pos, Direction facing, Direction direction) {
        int length = 0;
        while (length < MAX_RUN) {
            final BlockState state = world.getBlockState(pos.relative(direction, length + 1));
            if (!(state.getBlock() instanceof BlockTrdmPSDEndGate)
                    || IBlock.getStatePropertySafe(state, HorizontalDirectionalBlock.FACING) != facing) {
                break;
            }
            length++;
        }
        return length;
    }

    /** 相邻格是否仍属于门排（PSD 门、玻璃或端头玻璃）。 */
    private static boolean psdRunContinues(Level world, BlockPos pos) {
        return world.getBlockState(pos).getBlock() instanceof BlockPSDAPGBase;
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        // 整扇门只在铰链格绘制，避免该格被视锥剔除时门整体消失。
        return true;
    }
}
