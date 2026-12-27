package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard;

import java.util.List;
import java.util.Set;

/**
 * 立式信息牌：外壳走模型，SignSurface 从同一个 dttt 元素反算面板，SignTextureBaker 在 END 阶段烘焙面板贴图，未就绪时只画外壳。
 * 外壳与面板共用 BER 入参 light 作为顶点 uv2，保持明暗一致；不要拿局部坐标 surface.centre() 另查世界光照。
 */
public class RenderTrdmStandingInfoBoard<T extends BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard>
        implements BlockEntityRenderer<T> {

    /** 面板相对外壳表面的偏移，避免 z-fighting。 */
    private static final float SURFACE_GAP = 0.02F / 16F;

    /** 超过 256 格不再提交绘制。 */
    private static final double RENDER_DISTANCE_SQ = 256D * 256D;

    /** 模型旋转中心 (8,8,8)，映射到方块中心。 */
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
        // 与外壳共用同一个世界光照值，避免牌面与边框明暗不一致。
        final VertexConsumer consumer = buffers.getBuffer(RenderType.entityTranslucent(texture));
        final Vec3 centre = surface.centre().add(surface.normal().scale(SURFACE_GAP));
        RenderTrdmPis.emitQuad(pose, consumer, centre, surface.uAxis(), surface.vAxis(),
                surface.halfU(), surface.halfV(), surface.normal(), 0xFFFFFFFF, light,
                0F, 0F, 1F, 1F);
    }

    @Override
    public boolean shouldRenderOffScreen(final T entity) {
        return true;
    }
}
