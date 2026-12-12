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
 * 悬挂式站外站名牌渲染器：一块深灰灯箱牌吊在天花板下面。
 * <p>
 * 合并段里的<b>每一格各画一块 1 格宽的模型</b>，贴图只取整段版面的对应横条（u 按格子序号切分）：
 * 一段牌放多长就铺多长，不再有「超过 8 格只剩中间 8 格」的封顶。吊杆只画在整段的两端
 * （也就是最左 / 最右一格的中心），单格时两根重合，画中间一根。
 */
public class RenderTrdmHungBigSign<T extends BlockTrdmHungBigSign.TileEntityTrdmHungBigSign>
        implements BlockEntityRenderer<T>, IBlock, IGui {

    /** 满亮（LightTexture.FULL_BRIGHT）：灯箱效果的关键。 */
    private static final int FULL_BRIGHT = 0xF000F0;

    /** 牌子厚度（格）：灯箱款比墙挂款厚一点，2/16。 */
    private static final float PLATE_THICKNESS = 2F / 16F;
    /** 牌子厚度的一半（格）。 */
    private static final float PLATE_HALF_DEPTH = PLATE_THICKNESS / 2F;
    /** 牌子中心离方块底面多高（格）：牌子贴着方块底，占下方 3/4。 */
    private static final float PLATE_CENTRE_Y = BlockTrdmHungBigSign.PLATE_BOTTOM
            + BlockTrdmBigStationSign.PLATE_HEIGHT / 2F;
    /** 贴图离牌子正面再让一丝，避免共面打架。 */
    private static final float PLATE_TEX_OFFSET = 0.01F;
    /** 吊杆截面的一半（格）：沿牌面方向 1/16、沿法线方向 1/16。 */
    private static final float ROD_HALF_RUN = 0.5F / 16F;
    private static final float ROD_HALF_DEPTH = 0.5F / 16F;
    /** 吊杆中心离方块底面多高（格）：牌子顶面 12/16 到顶面 1，中心在 14/16。 */
    private static final float ROD_CENTRE_Y = (BlockTrdmHungBigSign.PLATE_BOTTOM
            + BlockTrdmBigStationSign.PLATE_HEIGHT + 1F) / 2F;
    /** 吊杆半长（格）。 */
    private static final float ROD_HALF_LENGTH = (1F - (BlockTrdmHungBigSign.PLATE_BOTTOM
            + BlockTrdmBigStationSign.PLATE_HEIGHT)) / 2F;

    /** 底板贴图（黑色混凝土）：牌面底色已经改成纯黑，背面/侧面跟着一致。 */
    private static final ResourceLocation BOARD_TEXTURE = new ResourceLocation("minecraft", "textures/block/black_concrete.png");

    /** 每个牌子上一次画出来的贴图：新贴图烘焙期间先用它顶着，不然会闪空白。 */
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

        // 合并段：每格各画它自己那一格宽的模型，贴图只取整段版面的对应横条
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

        // 整段共用一个宽高比：贴图横跨全部格子，每格只取自己的 u 区段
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
        // 每格自己的中心：牌子不再按整段居中，而是在每一格里各占一格
        final Vec3 base = Vec3.atCenterOf(pos).add(0, PLATE_CENTRE_Y - 0.5, 0);

        final float halfWidth = 0.5F;
        final float halfHeight = BlockTrdmBigStationSign.PLATE_HEIGHT / 2F;

        // 牌子本体 + 吊杆：都是深灰板，整块满亮
        RenderTrains.scheduleRender(BOARD_TEXTURE, false, RenderType::entityCutout, (matricesNew, vertexConsumer) -> {
            final Matrix4f pose = matricesNew.last().pose();
            emitBox(pose, vertexConsumer, base, right, normal, up, halfWidth, PLATE_HALF_DEPTH, halfHeight,
                    IGui.ARGB_WHITE, FULL_BRIGHT);
            // 吊杆只在整段两端各一根：位置就是最左 / 最右一格的中心，单格时画中间一根。
            final boolean drawRod = blocks == 1 || index == 0 || index == blocks - 1;
            if (drawRod) {
                final Vec3 rodBase = base.add(0, ROD_CENTRE_Y - PLATE_CENTRE_Y, 0);
                emitBox(pose, vertexConsumer, rodBase, right, normal, up,
                        ROD_HALF_RUN, ROD_HALF_DEPTH, ROD_HALF_LENGTH, IGui.ARGB_WHITE, FULL_BRIGHT);
            }
        });

        // 正面贴图：只在朝 facing 那一面画一次（背面留深灰）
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
