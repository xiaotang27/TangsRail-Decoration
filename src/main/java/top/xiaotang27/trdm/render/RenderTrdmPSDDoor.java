package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.MTRClient;
import mtr.block.BlockPSDAPGDoorBase;
import mtr.block.IBlock;
import mtr.data.IGui;
import mtr.mappings.BlockEntityRendererMapper;
import top.xiaotang27.trdm.block.BlockTrdmPSDGlassEnd;
import mtr.mappings.ModelDataWrapper;
import mtr.mappings.ModelMapper;
import mtr.mappings.UtilitiesClient;
import mtr.render.MoreRenderLayers;
import mtr.render.RenderTrains;
import mtr.render.StoredMatrixTransformations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockTrdmPSDDoor;

import java.util.Map;
import java.util.WeakHashMap;

/** 屏蔽门门扇渲染器：移植自 MTR RenderPSDAPGDoor，仅保留样式 1/2 的全高门分支；除上半门板外贴图仍用 mtr:block 原版资源，改外观需同步换路径并补齐同名 PNG。 */
public class RenderTrdmPSDDoor<T extends BlockTrdmPSDDoor.TileEntityTrdmPSDDoor> extends BlockEntityRendererMapper<T> implements IGui, IBlock {

    private static final ModelSingleCube MODEL_PSD = new ModelSingleCube(36, 18, 0, 0, 0, 16, 16, 2);
    private static final ModelSingleCube MODEL_PSD_END_LEFT_1 = new ModelSingleCube(20, 18, 0, 0, 0, 8, 16, 2);
    private static final ModelSingleCube MODEL_PSD_END_RIGHT_1 = new ModelSingleCube(20, 18, 8, 0, 0, 8, 16, 2);
    private static final ModelSingleCube MODEL_PSD_END_LEFT_2 = new ModelSingleCube(20, 18, 8, 0, 2, 8, 16, 2);
    private static final ModelSingleCube MODEL_PSD_END_RIGHT_2 = new ModelSingleCube(20, 18, 0, 0, 2, 8, 16, 2);
    /** 原版灯模型：1×1×1 方块，Box UV 每面占 1 像素。 */
    private static final ModelSingleCube MODEL_PSD_LIGHT_LEFT = new ModelSingleCube(16, 16, 0, -1, 5, 1, 1, 1);
    private static final ModelSingleCube MODEL_PSD_LIGHT_RIGHT = new ModelSingleCube(16, 16, 15, -1, 5, 1, 1, 1);
    /** 灯沿模型 z 轴的偏移（格），用于让开吊板；原版灯在 z 5~6、x 0~1，左右灯共用。 */
    private static final float LIGHT_Z_OFFSET = 0.5F / 16F;

    /** 灯在吊板色带内垂直居中所需的上移量（格）：色带厚 1.5/16、灯高 1/16，故为 (1.5 − 1) / 2 / 16。 */
    private static final float LIGHT_Y_OFFSET = ((16F - 14.5F) - 1F) / 2F / 16F;
    private static final ModelSingleCube MODEL_PSD_DOOR_LOCKED = new ModelSingleCube(6, 6, 5, 6, 1, 6, 6, 0);

    private final int style;

    private static boolean touchingGlassEnd(Level world, BlockPos pos) {
        for (final Direction direction : Direction.Plane.HORIZONTAL) {
            if (world.getBlockState(pos.relative(direction)).getBlock() instanceof BlockTrdmPSDGlassEnd) {
                return true;
            }
        }
        return false;
    }

    public RenderTrdmPSDDoor(BlockEntityRenderDispatcher dispatcher, int style) {
        super(dispatcher);
        this.style = style;
    }

    @Override
    public void render(T entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        final Level world = entity.getLevel();
        if (world == null) {
            return;
        }

        final BlockPos pos = entity.getBlockPos();
        final Direction facing = IBlock.getStatePropertySafe(world, pos, BlockPSDAPGDoorBase.FACING);
        final boolean side = IBlock.getStatePropertySafe(world, pos, BlockPSDAPGDoorBase.SIDE) == EnumSide.RIGHT;
        final boolean half = IBlock.getStatePropertySafe(world, pos, BlockPSDAPGDoorBase.HALF) == DoubleBlockHalf.UPPER;
        // 紧贴直角玻璃尾端时按普通门渲染。
        final boolean end = IBlock.getStatePropertySafe(world, pos, BlockPSDAPGDoorBase.END)
                && !touchingGlassEnd(world, pos);
        final boolean unlocked = IBlock.getStatePropertySafe(world, pos, BlockPSDAPGDoorBase.UNLOCKED);
        final float open = Math.min(entity.getOpen(MTRClient.getLastFrameDuration()), 1);

        final StoredMatrixTransformations storedMatrixTransformations = new StoredMatrixTransformations();
        storedMatrixTransformations.add(matricesNew -> {
            matricesNew.translate(0.5 + pos.getX(), pos.getY(), 0.5 + pos.getZ());
            UtilitiesClient.rotateYDegrees(matricesNew, -facing.toYRot());
            UtilitiesClient.rotateXDegrees(matricesNew, 180);
        });
        final StoredMatrixTransformations storedMatrixTransformationsLight = storedMatrixTransformations.copy();
        // 指示灯用方块局部坐标：BE 的 matrices 已把方块移到原点，不能再加 pos。
        final StoredMatrixTransformations localMatrixTransformations = new StoredMatrixTransformations();
        localMatrixTransformations.add(matricesNew -> {
            matricesNew.translate(0.5, 0, 0.5);
            UtilitiesClient.rotateYDegrees(matricesNew, -facing.toYRot());
            UtilitiesClient.rotateXDegrees(matricesNew, 180);
        });

        if (half) {
            final int openValue = entity.getOpenValue();
            final float target = openValue / (float) BlockPSDAPGDoorBase.MAX_OPEN_VALUE;
            // 开度在中间，或插值尚未追上目标（如手动开门被撤销、一帧跳回 0），都视为运动。
            final boolean inTransit = openValue > 0 && openValue < BlockPSDAPGDoorBase.MAX_OPEN_VALUE;
            final boolean moving = inTransit || Math.abs(open - target) > 0.05F;
            final boolean doorLightOn = TrdmDoorLight.isOn(entity, openValue, moving, world.getGameTime());
            final ResourceLocation lightTexture = new ResourceLocation(String.format("mtr:textures/block/light_%s.png", doorLightOn ? "on" : "off"));
            final RenderType lightRenderType = doorLightOn
                    ? MoreRenderLayers.getLight(lightTexture, false)
                    : MoreRenderLayers.getExterior(lightTexture);
            localMatrixTransformations.transform(matrices);
            // 沿模型 +z 让开吊板；该坐标系 y 反向，上移要用 -y。
            matrices.translate(0, -LIGHT_Y_OFFSET, LIGHT_Z_OFFSET);
            (side ? MODEL_PSD_LIGHT_RIGHT : MODEL_PSD_LIGHT_LEFT)
                    .renderToBuffer(matrices, vertexConsumers.getBuffer(lightRenderType), light, overlay, 1, 1, 1, 1);
            matrices.popPose();
        }

        if (end) {
            RenderTrains.scheduleRender(new ResourceLocation(String.format("mtr:textures/block/psd_door_end_%s_%s_2_%s.png", half ? "top" : "bottom", side ? "right" : "left", style == 0 ? "1" : "2")), false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matricesNew, vertexConsumer) -> {
                storedMatrixTransformationsLight.transform(matricesNew);
                matricesNew.translate(open / 2 * (side ? -1 : 1), 0, 0);
                (side ? MODEL_PSD_END_RIGHT_2 : MODEL_PSD_END_LEFT_2).renderToBuffer(matricesNew, vertexConsumer, light, overlay, 1, 1, 1, 1);
                matricesNew.popPose();
            });
        }

        storedMatrixTransformations.add(matricesNew -> matricesNew.translate(open * (side ? -1 : 1), 0, 0));

        if (end) {
            RenderTrains.scheduleRender(new ResourceLocation(String.format("mtr:textures/block/psd_door_end_%s_%s_1_%s.png", half ? "top" : "bottom", side ? "right" : "left", style == 0 ? "1" : "2")), false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matricesNew, vertexConsumer) -> {
                storedMatrixTransformations.transform(matricesNew);
                (side ? MODEL_PSD_END_RIGHT_1 : MODEL_PSD_END_LEFT_1).renderToBuffer(matricesNew, vertexConsumer, light, overlay, 1, 1, 1, 1);
                matricesNew.popPose();
            });
        } else {
            RenderTrains.scheduleRender(new ResourceLocation(half
                ? String.format("trdm:textures/block/psd_door_top_%s_1.png", side ? "right" : "left")
                : String.format("mtr:textures/block/psd_door_bottom_%s_1.png", side ? "right" : "left")), false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matricesNew, vertexConsumer) -> {
                storedMatrixTransformations.transform(matricesNew);
                MODEL_PSD.renderToBuffer(matricesNew, vertexConsumer, light, overlay, 1, 1, 1, 1);
                matricesNew.popPose();
            });
        }

        if (half && !unlocked) {
            RenderTrains.scheduleRender(new ResourceLocation("mtr:textures/block/sign/door_not_in_use.png"), false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matricesNew, vertexConsumer) -> {
                storedMatrixTransformations.transform(matricesNew);
                if (end) {
                    matricesNew.translate(side ? 0.25 : -0.25, 0, 0);
                }
                MODEL_PSD_DOOR_LOCKED.renderToBuffer(matricesNew, vertexConsumer, light, overlay, 1, 1, 1, 1);
                matricesNew.popPose();
            });
        }

        if (!half) {
            // MTR 只在自己的站台方块画箭头，这里为任意地面补画。
            TrdmPlatformArrows.render(world, pos, facing, overlay);
        }
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }

    private static class ModelSingleCube extends EntityModel<Entity> {

        private final ModelMapper cube;

        private ModelSingleCube(int textureWidth, int textureHeight, int x, int y, int z, int length, int height, int depth) {
            final ModelDataWrapper modelDataWrapper = new ModelDataWrapper(this, textureWidth, textureHeight);
            cube = new ModelMapper(modelDataWrapper);
            cube.texOffs(0, 0).addBox(x - 8, y - 16, z - 8, length, height, depth, 0, false);
            modelDataWrapper.setModelPart(textureWidth, textureHeight);
            cube.setModelPart();
        }

        @Override
        public void renderToBuffer(PoseStack matrices, VertexConsumer vertices, int packedLight, int packedOverlay, float red, float green, float blue, float alpha) {
            cube.render(matrices, vertices, 0, 0, 0, packedLight, packedOverlay);
        }

        @Override
        public void setupAnim(Entity entity, float limbAngle, float limbDistance, float animationProgress, float headYaw, float headPitch) {
        }
    }
}
