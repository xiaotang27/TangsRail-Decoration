package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import mtr.block.BlockPSDAPGDoorBase;
import mtr.block.BlockPlatform;
import mtr.render.RenderTrains;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 为门下的任意方块补画 MTR 站台自带的上下车引导箭头：按 MTR 规则算出 side / facing，借 mtr:platform 的烘焙四边形重定位到地面。
 * 贴图、UV、镜像与旋转沿用 MTR 模型；门脚画半箭头，相邻两格画门边箭头，MTR 站台方块上不重画。
 */
public final class TrdmPlatformArrows {

    /** 方块图集：烘焙四边形的 UV 是图集坐标，不能只绑 platform_arrow.png。 */
    private static final ResourceLocation ATLAS_TEXTURE = TextureAtlas.LOCATION_BLOCKS;
    /** 箭头 sprite 的资源名，用于从站台模型中筛选箭头。 */
    private static final ResourceLocation ARROW_SPRITE = new ResourceLocation("mtr", "block/platform_arrow");
    /** 模型中箭头的平面高度，比方块顶面高 0.1/16 格。 */
    private static final float ARROW_PLANE = 16.1F / 16F;
    private static final float ARROW_LIFT = ARROW_PLANE - 1F;

    /** side(1..4) × 水平朝向 → 箭头四边形；资源重载时清空。 */
    private static final Map<Integer, List<BakedQuad>> CACHE = new HashMap<>();
    private TrdmPlatformArrows() {
    }

    /** 为门扇补画地面箭头；doorPos 是门的下半格。 */
    public static void render(Level world, BlockPos doorPos, Direction facing, int overlay) {
        final BlockPos floor = doorPos.below();
        drawAt(world, floor, facing, true, overlay);
        drawAt(world, floor.relative(facing.getClockWise()), facing, false, overlay);
        drawAt(world, floor.relative(facing.getCounterClockWise()), facing, false, overlay);
    }

    /** 资源重载后清空缓存，丢弃随旧模型烘焙的四边形。 */
    public static void clearCache() {
        CACHE.clear();
    }

    private static void drawAt(Level world, BlockPos floorPos, Direction facing, boolean underDoor, int overlay) {
        // MTR 站台方块自带箭头，避免重画闪烁。
        if (world.getBlockState(floorPos).getBlock() instanceof BlockPlatform) {
            return;
        }
        final BlockState above = world.getBlockState(floorPos.above());
        // 相邻格上方也是门扇时，由那扇门负责绘制。
        if (!underDoor && above.getBlock() instanceof BlockPSDAPGDoorBase) {
            return;
        }
        final Direction arrowFacing = above.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? above.getValue(BlockStateProperties.HORIZONTAL_FACING) : facing;
        final int side = arrowSide(world, floorPos, above, arrowFacing);
        if (side == 0) {
            return;
        }
        final List<BakedQuad> quads = arrowQuads(side, arrowFacing);
        if (quads.isEmpty()) {
            return;
        }
        // 以实际地面顶面为基准平移，台阶、装饰板等半格高地面也能贴合。
        final double x = floorPos.getX();
        final double y = floorPos.getY() + surfaceTop(world, floorPos) + ARROW_LIFT - ARROW_PLANE;
        final double z = floorPos.getZ();
        final int light = LevelRenderer.getLightColor(world, floorPos.above());
        // 与 MTR 的 EXTERIOR 层一致，用带 alpha 裁剪的 entityCutout。
        RenderTrains.scheduleRender(ATLAS_TEXTURE, false, RenderType::entityCutout, (matrices, vertexConsumer) -> {
            matrices.pushPose();
            matrices.translate(x, y, z);
            final PoseStack.Pose pose = matrices.last();
            for (final BakedQuad quad : quads) {
                vertexConsumer.putBulkData(pose, quad, 1F, 1F, 1F, light, overlay);
            }
            matrices.popPose();
        });
    }

    /** 行走面在方块内的相对高度；台阶、装饰板、地毯取实际形状顶面。 */
    private static double surfaceTop(Level world, BlockPos pos) {
        final VoxelShape shape = world.getBlockState(pos).getShape(world, pos);
        if (shape.isEmpty()) {
            return 1D;
        }
        return Math.min(1D, Math.max(0D, shape.max(Direction.Axis.Y)));
    }

    /** 复刻 MTR BlockPlatform 的 side 计算（对应 platform.json）；0 表示不画。 */
    private static int arrowSide(Level world, BlockPos floorPos, BlockState above, Direction facing) {
        final boolean leafAbove = above.getBlock() instanceof BlockPSDAPGDoorBase;
        final boolean clockwise = isLeaf(world, floorPos.above().relative(facing.getClockWise()));
        final boolean counterClockwise = isLeaf(world, floorPos.above().relative(facing.getCounterClockWise()));
        if (leafAbove && clockwise) {
            // 门扇 + 顺时针邻扇：成对门的右半。
            return 2;
        }
        if (leafAbove && counterClockwise) {
            // 门扇 + 逆时针邻扇：成对门的左半（镜像）。
            return 3;
        }
        if (clockwise) {
            // 顺时针侧门边格：贴图左半。
            return 1;
        }
        if (counterClockwise) {
            // 逆时针侧门边格：贴图左半镜像。
            return 4;
        }
        return 0;
    }

    private static boolean isLeaf(Level world, BlockPos pos) {
        return world.getBlockState(pos).getBlock() instanceof BlockPSDAPGDoorBase;
    }

    /** 用 side / facing 设置 mtr:platform 状态，从烘焙模型中筛出箭头四边形。 */
    private static List<BakedQuad> arrowQuads(int side, Direction facing) {
        final int key = side * 4 + facing.get2DDataValue();
        final List<BakedQuad> cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        List<BakedQuad> quads = List.of();
        final Block platform = BuiltInRegistries.BLOCK.get(new ResourceLocation("mtr", "platform"));
        if (platform != Blocks.AIR) {
            try {
                final BlockState state = platform.defaultBlockState()
                        .setValue(BlockPlatform.SIDE, side)
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
                final BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
                final List<BakedQuad> found = new ArrayList<>(1);
                for (final BakedQuad quad : dispatcher.getBlockModel(state)
                        .getQuads(state, Direction.UP, RandomSource.create(42L))) {
                    // 按贴图筛出箭头，排除使用其它贴图的站台本体。
                    if (quad.getSprite() != null && ARROW_SPRITE.equals(quad.getSprite().contents().name())) {
                        found.add(quad);
                    }
                }
                quads = List.copyOf(found);
            } catch (Exception ignored) {
            }
        }
        CACHE.put(key, quads);
        return quads;
    }
}
