package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.IBlock;
import mtr.data.IGui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmPis;
import top.xiaotang27.trdm.block.BlockTrdmPis2;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 乘客咨询显示屏（样式 2）渲染器：外壳与正、背面动态画面。
 * 模型 {@code rv_pids_sil_1.json} 是两格宽的双面灯箱，透明像素裁出斜翼窗口，后面的 {@code model_black} 内衬板充当黑底。
 * 画面矩形由朝观众的内衬板反推：四角投到屏幕平面求包围盒，高等于内衬板高，宽按 16:9 计算并居中（不拉伸），
 * 再沿法线外移 0.02 像素。画面内容与样式 1 共用 {@link RenderTrdmPis#drawContent} 的三层。
 * 模型映射：{@code -X → facing}、{@code +Y → 上}、{@code +Z → 观众右手}，中心 {@code (8, 8, 15)}。
 * 双格沿观众右手配对，只由左格以两格交界为原点绘制整份模型。
 */
public class RenderTrdmPis2<T extends BlockTrdmPis2.TileEntityTrdmPis2> extends RenderTrdmPis<T> {

    /** 模型 x 对称中心：旋转后 {@code -2.8..18.8} 的中点为 8。 */
    private static final float CENTRE_X = 8F;
    /** 竖向中心 8：模型 0~16 即方块本体（机身偏下、吊杆伸到顶）。 */
    private static final float CENTRE_Y = 8F;
    /** 深度中心：旋转后 {@code z -2..32} 的中点为 15，落在两格交界。 */
    private static final float CENTRE_Z = 15F;

    /** 屏幕平面上沿朝观众前倾 22.5°：法线 {@code (-cos22.5, -sin22.5, 0)}，纵轴 {@code (-sin22.5, cos22.5, 0)}，横轴为模型 {@code +Z}。 */
    private static final double COS22 = 0.9238795D;
    private static final double SIN22 = 0.3826834D;

    /** 内衬板贴图名，用于识别 {@code model_black} 元素。 */
    private static final String BLACK_TEXTURE = "model_black";

    /** 正面内衬板判定阈值：面法线须接近屏幕法线（背面那块相差 45°）。 */
    private static final double FRONT_FACE_DOT = 0.9D;

    /** 仅作位置参考的 {@code screen} 元素，外壳渲染时跳过。 */
    private static final String SCREEN_ELEMENT = "screen";
    private static final Set<String> SHELL_SKIP = Set.of(SCREEN_ELEMENT);

    /** 画面沿内衬板法线外移 0.02 像素，避免共面闪烁。 */
    private static final float PLATE_GAP = 0.02F / 16F;

    /** 动态贴图宽高比 16:9；由屏幕高算宽，避免拉伸。 */
    private static final float ASPECT = 16F / 9F;

    /** 超出此距离不提交绘制（与样式 1 一致）。 */
    private static final double RENDER_DISTANCE_SQ = 256D * 256D;
    /** 超出此距离视频、gif 只显示末帧。 */
    private static final double ANIMATE_DISTANCE_SQ = 64D * 64D;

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
        final Minecraft minecraft = Minecraft.getInstance();
        final Vec3 camera = minecraft.gameRenderer.getMainCamera().getPosition();
        final double distanceSq = camera.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        if (distanceSq > RENDER_DISTANCE_SQ) {
            return;
        }
        final boolean animate = distanceSq <= ANIMATE_DISTANCE_SQ;

        // 双格屏只由左格绘制一次（同样式 1）。
        final Direction facing = IBlock.getStatePropertySafe(state, BlockTrdmPis2.FACING);
        final Direction rightDirection = BlockTrdmPis.rightOf(facing);
        final boolean hasRight = world.getBlockState(pos.relative(rightDirection)).getBlock() instanceof BlockTrdmPis2;
        final boolean hasLeft = world.getBlockState(pos.relative(rightDirection.getOpposite())).getBlock() instanceof BlockTrdmPis2;
        if (hasLeft && !hasRight) {
            return;
        }
        final double pairShift = hasRight ? 0.5D : 0D;

        final long now = System.currentTimeMillis();
        final ScreenState screen = STATES.computeIfAbsent(pos.immutable(), ignored -> new ScreenState());
        screen.refresh(entity, pos, now);

        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 right = up.cross(normal);
        final Vec3 origin = new Vec3(0.5, 0.5, 0.5).add(right.scale(pairShift));
        final Matrix4f pose = matrices.last().pose();

        final List<TrdmModel.RotElement> elements = TrdmModel.loadRotated(TrdmModel.PIDS2);
        TrdmModel.emitModel(pose, vertexConsumers, elements, origin,
                normal.scale(-1), up, right,
                CENTRE_X, CENTRE_Y, CENTRE_Z, 1F / 16F, light, SHELL_SKIP);

        final Plate front = screenPlate(elements, origin, normal, up, right);
        if (front == null) {
            return;
        }
        final Plate back = mirrored(front, origin, normal, up);

        final List<Surface> surfaces = new ArrayList<>(2);
        surfaces.add(new TiltedSurface(front));
        surfaces.add(new TiltedSurface(back));
        drawContent(pose, vertexConsumers, surfaces, screen, now, animate);
    }

    /** 屏幕画面平面：世界中心、横纵轴、半宽高（格）与朝外法线。 */
    private record Plate(Vec3 centre, Vec3 uAxis, Vec3 vAxis, float halfU, float halfV, Vec3 outward) {

        /** 取子矩形 {@code (u0,v0)-(u1,v1)}（0~1，v 向下），沿法线外推 {@code push} 格。 */
        Plate sub(float u0, float v0, float u1, float v1, float push) {
            final float centreU = (u0 + u1) / 2F - 0.5F;
            final float centreV = 0.5F - (v0 + v1) / 2F;
            final Vec3 moved = centre
                    .add(uAxis.scale(centreU * 2F * halfU))
                    .add(vAxis.scale(centreV * 2F * halfV))
                    .add(outward.scale(push));
            return new Plate(moved, uAxis, vAxis,
                    (u1 - u0) * halfU, (v1 - v0) * halfV, outward);
        }
    }

    /** 斜置屏幕表面，将画布坐标映射到模型反推的倾斜平面。 */
    private static final class TiltedSurface implements Surface {
        private final Plate plate;

        private TiltedSurface(Plate plate) {
            this.plate = plate;
        }

        @Override
        public void emit(Matrix4f pose, VertexConsumer consumer,
                         float u0, float v0, float u1, float v1,
                         float tu0, float tv0, float tu1, float tv1, float push) {
            final Plate sub = plate.sub(u0, v0, u1, v1, push);
            emitQuad(pose, consumer, sub.centre(), sub.uAxis(), sub.vAxis(), sub.halfU(), sub.halfV(),
                    sub.outward(), IGui.ARGB_WHITE, MAX_LIGHT_GLOWING, tu0, tv0, tu1, tv1);
        }
    }

    /**
     * 从朝观众的 {@code model_black} 内衬板反推正面画面矩形：四角投影到屏幕平面求包围盒，
     * 半高取内衬板高的一半，半宽按 16:9 计算；无内衬板时返回 {@code null}。
     */
    private static Plate screenPlate(List<TrdmModel.RotElement> elements, Vec3 origin, Vec3 normal,
                                     Vec3 up, Vec3 right) {
        // 屏幕平面基（模型空间）：法线朝观众下倾 22.5°，纵轴前倾，横轴为模型 +Z。
        final Vec3 planeNormal = new Vec3(-COS22, -SIN22, 0D);
        final Vec3 planeUp = new Vec3(-SIN22, COS22, 0D);
        final Vec3 planeRight = new Vec3(0D, 0D, 1D);
        double minU = Double.MAX_VALUE;
        double maxU = -Double.MAX_VALUE;
        double minV = Double.MAX_VALUE;
        double maxV = -Double.MAX_VALUE;
        double surface = -Double.MAX_VALUE;
        boolean found = false;
        for (final TrdmModel.RotElement element : elements) {
            if (!isBlackPanel(element)) {
                continue;
            }
            Direction frontFace = null;
            double bestDot = 0D;
            for (final Direction direction : Direction.values()) {
                if (!element.faces().containsKey(direction)) {
                    continue;
                }
                final double dot = element.rotateVector(TrdmModel.faceNormal(direction)).dot(planeNormal);
                if (dot > bestDot) {
                    bestDot = dot;
                    frontFace = direction;
                }
            }
            if (frontFace == null || bestDot < FRONT_FACE_DOT) {
                continue;   // 背面内衬板
            }
            for (final Vec3 corner : TrdmModel.faceCorners(element, frontFace)) {
                final Vec3 rotated = element.rotate(corner);
                minU = Math.min(minU, rotated.dot(planeRight));
                maxU = Math.max(maxU, rotated.dot(planeRight));
                minV = Math.min(minV, rotated.dot(planeUp));
                maxV = Math.max(maxV, rotated.dot(planeUp));
                surface = Math.max(surface, rotated.dot(planeNormal));
            }
            found = true;
        }
        if (!found) {
            return null;
        }
        final Vec3 centreModel = planeRight.scale((minU + maxU) / 2D)
                .add(planeUp.scale((minV + maxV) / 2D))
                .add(planeNormal.scale(surface));
        final float halfV = (float) ((maxV - minV) / 2D / 16D);
        final float halfU = halfV * ASPECT;
        final Vec3 outward = mapDirection(planeNormal, normal, up, right);
        final Vec3 centre = mapPoint(centreModel, origin, normal, up, right).add(outward.scale(PLATE_GAP));
        return new Plate(centre, mapDirection(planeRight, normal, up, right),
                mapDirection(planeUp, normal, up, right), halfU, halfV, outward);
    }

    private static boolean isBlackPanel(TrdmModel.RotElement element) {
        for (final TrdmModel.Face face : element.faces().values()) {
            if (face.texture() != null && face.texture().getPath().contains(BLACK_TEXTURE)) {
                return true;
            }
        }
        return false;
    }

    /** 背面取正面关于模型对称面的镜像：中心沿朝向反射、法线反向、横向翻转，纵向保持世界上方，背面看字仍正。 */
    private static Plate mirrored(Plate front, Vec3 origin, Vec3 normal, Vec3 up) {
        final double distance = front.centre().subtract(origin).dot(normal);
        final Vec3 centre = front.centre().subtract(normal.scale(2D * distance));
        final Vec3 outward = front.outward().subtract(normal.scale(2D * front.outward().dot(normal))).normalize();
        final Vec3 upOnPlane = up.subtract(outward.scale(outward.dot(up)));
        final Vec3 vAxis = upOnPlane.lengthSqr() < 1E-8D ? front.vAxis() : upOnPlane.normalize();
        final Vec3 uAxis = vAxis.cross(outward).normalize();
        return new Plate(centre, uAxis, vAxis, front.halfU(), front.halfV(), outward);
    }

    private static Vec3 mapPoint(Vec3 point, Vec3 origin, Vec3 normal, Vec3 up, Vec3 right) {
        return origin
                .add(normal.scale(-(point.x - CENTRE_X) / 16D))
                .add(up.scale((point.y - CENTRE_Y) / 16D))
                .add(right.scale((point.z - CENTRE_Z) / 16D));
    }

    private static Vec3 mapDirection(Vec3 direction, Vec3 normal, Vec3 up, Vec3 right) {
        return normal.scale(-direction.x)
                .add(up.scale(direction.y))
                .add(right.scale(direction.z))
                .normalize();
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }
}
