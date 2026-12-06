package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard;

import java.util.List;
import java.util.Set;

/**
 * 立式信息牌渲染器：外壳走模型，面板走动态贴图（两张都在这里画，方块本身 INVISIBLE）。
 *
 * <p>外壳用 {@link TrdmModel#emitModel} 画，跳过 {@code dttt}；面板四边形由
 * {@link SignSurface} 从同一个 {@code dttt} 元素反算，和外壳共用一套模型坐标。
 * 贴图由 {@link SignTextureBaker} 在 {@code WorldRenderEvents.END} 烘好；没烘好时
 * 先不画面板（外壳的金属背板还在，不会闪黑）。
 */
public class RenderTrdmStandingInfoBoard<T extends BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard>
        implements BlockEntityRenderer<T> {

    /** 面板离背板表面 0.02 像素，避免 z-fighting（沿用 RenderTrdmPis 的做法）。 */
    private static final float SURFACE_GAP = 0.02F / 16F;

    /** 超过这个距离不再提交外壳/面板绘制（方块本身 INVISIBLE，远处看不见就跳过）。 */
    private static final double RENDER_DISTANCE_SQ = 256D * 256D;

    /** 模型坐标 → 世界的映射中心：模型 (8,8,8) 落在方块中心。 */
    private static final float CENTRE_X = 8F;
    private static final float CENTRE_Y = 8F;
    private static final float CENTRE_Z = 8F;

    @Override
    public void render(final T entity, final float tickDelta, final PoseStack matrices,
                       final MultiBufferSource buffers, final int light, final int overlay) {
        final Level level = entity.getLevel();
        if (level == null) {
            return;
        }
        final Minecraft mc = Minecraft.getInstance();
        if (mc.player != null
                && mc.player.distanceToSqr(Vec3.atCenterOf(entity.getBlockPos())) > RENDER_DISTANCE_SQ) {
            return;
        }
        final BlockState state = level.getBlockState(entity.getBlockPos());
        if (!(state.getBlock() instanceof BlockTrdmStandingInfoBoard)) {
            return;
        }
        final Direction facing = state.getValue(BlockTrdmStandingInfoBoard.FACING);
        final List<TrdmModel.RotElement> elements = TrdmModel.loadRotated(SignSurface.MODEL);
        if (elements.isEmpty()) {
            return;
        }

        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0D, 1D, 0D);
        final Vec3 right = up.cross(normal);
        final Matrix4f pose = matrices.last().pose();
        TrdmModel.emitModel(pose, buffers, elements, new Vec3(0.5D, 0.5D, 0.5D),
                normal.scale(-1D), up, right, CENTRE_X, CENTRE_Y, CENTRE_Z, 1F / 16F, light,
                Set.of(SignSurface.ELEMENT), light);

        final SignSurface surface = SignSurface.of(facing);
        if (surface == null) {
            return;
        }
        final ResourceLocation texture = SignTextureBaker.textureFor(entity.getBlockPos(), entity);
        if (texture == null) {
            return;
        }
        // 和环境光一致：面板用自身位置（方块上方）的方块光 + 天空光，不再当自发光的灯箱
        final net.minecraft.core.BlockPos panelPos = net.minecraft.core.BlockPos.containing(surface.centre());
        final int panelLight = LightTexture.pack(
                level.getBrightness(LightLayer.BLOCK, panelPos),
                level.getBrightness(LightLayer.SKY, panelPos));
        final VertexConsumer consumer = buffers.getBuffer(RenderType.entityTranslucent(texture));
        final Vec3 centre = surface.centre().add(surface.normal().scale(SURFACE_GAP));
        RenderTrdmPis.emitQuad(pose, consumer, centre, surface.uAxis(), surface.vAxis(),
                surface.halfU(), surface.halfV(), surface.normal(), 0xFFFFFFFF, panelLight,
                0F, 0F, 1F, 1F);
    }

    @Override
    public boolean shouldRenderOffScreen(final T entity) {
        return true;
    }
}
