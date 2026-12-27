package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.IBlock;
import mtr.data.IGui;
import mtr.render.RenderTrains;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmBigStationSign;
import top.xiaotang27.trdm.block.BlockTrdmHungBigSign;
import top.xiaotang27.trdm.block.SignRuns;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 悬挂式站外站名牌渲染器：深灰灯箱牌吊在天花板下。
 * <p>合并段每格各画一块 1 格宽模型，贴图取整段版面的对应横条（u 按格序切分）；吊杆只画在整段两端（最左 / 最右一格中心），单格时画中间一根。
 */
public class RenderTrdmHungBigSign<T extends BlockTrdmHungBigSign.TileEntityTrdmHungBigSign>
        implements BlockEntityRenderer<T>, IBlock, IGui {

    /** 满亮：灯箱效果的关键。 */
    private static final int FULL_BRIGHT = 0xF000F0;

    /** 牌子厚度（格）：2/16，比墙挂款稍厚。 */
    private static final float PLATE_THICKNESS = 2F / 16F;
    private static final float PLATE_HALF_DEPTH = PLATE_THICKNESS / 2F;
    /** 牌子中心距方块底面高度（格），占下方 3/4。 */
    private static final float PLATE_CENTRE_Y = BlockTrdmHungBigSign.PLATE_BOTTOM
            + BlockTrdmBigStationSign.PLATE_HEIGHT / 2F;
    /** 贴图相对正面外移，避免共面闪烁。 */
    private static final float PLATE_TEX_OFFSET = 0.01F;
    /** 吊杆半宽（格）：沿牌面、法线方向均为 0.5/16。 */
    private static final float ROD_HALF_RUN = 0.5F / 16F;
    private static final float ROD_HALF_DEPTH = 0.5F / 16F;
    /** 吊杆中心距方块底面高度（格）：12/16 到 1 的中点，即 14/16。 */
    private static final float ROD_CENTRE_Y = (BlockTrdmHungBigSign.PLATE_BOTTOM
            + BlockTrdmBigStationSign.PLATE_HEIGHT + 1F) / 2F;
    private static final float ROD_HALF_LENGTH = (1F - (BlockTrdmHungBigSign.PLATE_BOTTOM
            + BlockTrdmBigStationSign.PLATE_HEIGHT)) / 2F;

    /** 底板用黑色混凝土，与纯黑牌面一致。 */
    private static final ResourceLocation BOARD_TEXTURE = new ResourceLocation("minecraft", "textures/block/black_concrete.png");

    /** 每个牌子最近画出的贴图：新图烘焙期间先顶替，避免闪白。 */
    private static final Map<BlockPos, ResourceLocation> LAST_TEXTURES = new HashMap<>();

    public RenderTrdmHungBigSign() {
    }

    @Override
    public void render(T entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        final Level world = entity.getLevel();
        if (world == null) {
            return;
        }
        final BlockPos pos = entity.getBlockPos();
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmHungBigSign)) {
            return;
        }
        final Direction facing = IBlock.getStatePropertySafe(state, BlockTrdmHungBigSign.FACING);

        final List<BlockPos> run = SignRuns.collect(world, pos, state.getBlock(), BlockTrdmHungBigSign.FACING, facing);
        final int index = SignRuns.indexOf(run, pos);
        if (index < 0) {
            return;
        }
        final int blocks = run.size();

        final TrdmBigSignContent.Content content = TrdmBigSignContent.resolveCached(world, run);
        if (content == null) {
            return;
        }

        // 整段共用一个宽高比，每格只取贴图自己的 u 段
        final float aspect = blocks / BlockTrdmBigStationSign.PLATE_HEIGHT;
        final float u0 = index / (float) blocks;
        final float u1 = (index + 1) / (float) blocks;
        ResourceLocation texture = TrdmHeaderTextures.getBigStationSign(content.stationName(), content.badges(),
                content.exitName(), content.zhanStyle(), content.elevator(), aspect);
        if (texture == null) {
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
        final Vec3 base = Vec3.atCenterOf(pos).add(0, PLATE_CENTRE_Y - 0.5, 0);

        final float halfWidth = 0.5F;
        final float halfHeight = BlockTrdmBigStationSign.PLATE_HEIGHT / 2F;

        RenderTrains.scheduleRender(BOARD_TEXTURE, false, RenderType::entityCutout, (matricesNew, vertexConsumer) -> {
            final Matrix4f pose = matricesNew.last().pose();
            emitBox(pose, vertexConsumer, base, right, normal, up, halfWidth, PLATE_HALF_DEPTH, halfHeight,
                    IGui.ARGB_WHITE, FULL_BRIGHT);
            final boolean drawRod = blocks == 1 || index == 0 || index == blocks - 1;
            if (drawRod) {
                final Vec3 rodBase = base.add(0, ROD_CENTRE_Y - PLATE_CENTRE_Y, 0);
                emitBox(pose, vertexConsumer, rodBase, right, normal, up,
                        ROD_HALF_RUN, ROD_HALF_DEPTH, ROD_HALF_LENGTH, IGui.ARGB_WHITE, FULL_BRIGHT);
            }
        });

        // 贴图只画在 facing 正面，背面留深灰
        final Vec3 plateFront = base.add(normal.scale(PLATE_HALF_DEPTH + PLATE_TEX_OFFSET));
        RenderTrains.scheduleRender(texture, false, RenderType::entityCutout, (matricesNew, vertexConsumer) -> {
            final Matrix4f pose = matricesNew.last().pose();
            RenderTrdmBigStationSign.emitFace(pose, vertexConsumer, plateFront, right, up, halfWidth, halfHeight,
                    normal, IGui.ARGB_WHITE, FULL_BRIGHT, u0, u1);
        });
    }

    private static void emitBox(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 right, Vec3 normal,
                                Vec3 up, float halfWidth, float halfDepth, float halfHeight, int argb, int light) {
        RenderTrdmBigStationSign.emitBox(pose, vertexConsumer, centre, right, normal, up,
                halfWidth, halfDepth, halfHeight, argb, light);
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }
}
