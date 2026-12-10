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
 * 乘客咨询显示屏（样式 2）渲染器：<b>外壳 + 屏幕上那两块动态画面</b>，全部在这里画。
 *
 * <p>模型 {@code rv_pids_sil_1.json} 是一块<b>两格宽的双面灯箱</b>：中间是机身和两根吊杆，
 * 左右两端是斜切端板，正面 / 背面两块斜翼中间留出<b>装屏幕的窗口</b>
 * （贴图 {@code rv_pids_sil_1.png} 用完全透明的像素「裁」出板形，所以窗口是能看穿的），
 * 窗口后面各垫着一块 {@code model_black} 内衬板 —— 它就是屏幕的黑底。
 *
 * <p>动态画面<b>不写死位置</b>：从模型里那几块 {@code model_black} 内衬板反推屏幕矩形 ——
 * 取朝观众那一面（法线贴着屏幕法线 22.5° 内倾的那几块），把它们的 4 个角投到屏幕平面的
 * 横向 / 纵向坐标上求包围盒，于是<b>画面高 = black 内衬板的高</b>，
 * 横向按 <b>16:9</b> 由高算出来并居中（不拉伸）；画面贴在 black 外表面再往外 0.02 像素。
 *
 * <p>画面内容和样式 1 共用同一套三层（版面 / 媒体 / 跑马灯），见 {@link RenderTrdmPis#drawContent}：
 * 版面按内容共享、视频所有屏共用一张贴图、跑马灯只滚 UV。
 *
 * <p>模型坐标 → 世界：{@code -X → 方块朝向}（屏幕正对观众）、{@code +Y → 上}、
 * {@code +Z → 观众右手}，映射中心是模型的对称中心 {@code (8, 8, 15)}。
 * 两格沿「观众右手」方向配对（和样式 1 一样），只由左边那格把整份模型画一遍，
 * 画的时候把原点挪到两格交界上，屏幕才落在整块牌子的正中间。
 */
public class RenderTrdmPis2<T extends BlockTrdmPis2.TileEntityTrdmPis2> extends RenderTrdmPis<T> {

    // ===== 模型坐标 → 世界坐标的映射中心（像素，1 格 = 16）=====

    /** 模型左右对称面：模型 x 中心（旋转后 {@code -2.8..18.8} 的中点是 8）。 */
    private static final float CENTRE_X = 8F;
    /** 竖向：按原版约定模型 0~16 就是方块本体，所以中心还是 8（机身偏下、吊杆伸到方块顶）。 */
    private static final float CENTRE_Y = 8F;
    /** 深度方向：模型的对称中心（旋转后 {@code z -2..32} 的中点是 15），落在两格交界上。 */
    private static final float CENTRE_Z = 15F;

    // ===== 屏幕平面（模型空间，已按元素旋转算好）=====

    /**
     * 屏幕平面：上沿朝观众前倾 22.5°。
     * 法线 {@code (-cos22.5, -sin22.5, 0)}、纵轴 {@code (-sin22.5, cos22.5, 0)}、横轴 = 模型 {@code +Z}。
     */
    private static final double COS22 = 0.9238795D;
    private static final double SIN22 = 0.3826834D;

    /** 内衬板的贴图名：模型里哪几块元素算「black」，就靠它认。 */
    private static final String BLACK_TEXTURE = "model_black";

    /** 判定「正面那块内衬板」的阈值：它朝观众的那个面，法线要贴着屏幕法线（背面那块会差 45°）。 */
    private static final double FRONT_FACE_DOT = 0.9D;

    /** 模型里如果还留着参考用的 {@code screen} 元素，外壳渲染时跳过它（它只是位置参考，不是外壳）。 */
    private static final String SCREEN_ELEMENT = "screen";
    private static final Set<String> SHELL_SKIP = Set.of(SCREEN_ELEMENT);

    /** 画面离内衬板表面往外挪多少格，避免和模型面共面闪烁（0.02 像素）。 */
    private static final float PLATE_GAP = 0.02F / 16F;

    /** 16:9：动态贴图的长宽比，宽由「屏幕高」按这个比例算出来，保证画面不拉伸。 */
    private static final float ASPECT = 16F / 9F;

    /** 超过这个距离不提交绘制（和样式 1 一致）。 */
    private static final double RENDER_DISTANCE_SQ = 256D * 256D;
    /** 超过这个距离视频 / gif 只显示最后一帧。 */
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

        // ===== 两格拼成一整块屏：只让左边那格画一遍（和样式 1 同一套判定）=====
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

        // ===== 外壳：模型 -X 朝观众、+Y 上、+Z 观众右手；参考用的 screen 元素不画 =====
        final List<TrdmModel.RotElement> elements = TrdmModel.loadRotated(TrdmModel.PIDS2);
        TrdmModel.emitModel(pose, vertexConsumers, elements, origin,
                normal.scale(-1), up, right,
                CENTRE_X, CENTRE_Y, CENTRE_Z, 1F / 16F, light, SHELL_SKIP);

        // ===== 屏幕：矩形从 black 内衬板反推（高 = black 的高），背面是同尺寸的镜像 =====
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

    /**
     * 屏幕上的一块画面：世界坐标下的中心、横轴（观众右手）、纵轴（屏幕面自己的「上」）、
     * 半宽 / 半高（格）和朝外法线。
     */
    private record Plate(Vec3 centre, Vec3 uAxis, Vec3 vAxis, float halfU, float halfV, Vec3 outward) {

        /** 画面里的一个子矩形 {@code (u0,v0)-(u1,v1)}（0~1，v 从上往下），沿法线再挪 {@code push} 格。 */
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

    /** 斜置的屏幕表面：把版面画布坐标映射到模型反推出来的那块倾斜平面。 */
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
     * 从模型里的 {@code model_black} 内衬板反推正面的画面矩形。
     * <p>
     * 只看<b>朝观众</b>的那几块（它们朝观众的面法线与屏幕法线重合；背面那几块会差 45°，跳过），
     * 把它们的四个角投到屏幕平面的横轴 / 纵轴 / 法线上求包围盒：
     * 中心取包围盒中心、<b>半高取 black 的高的一半</b>，半宽按 16:9 由半高算出来。
     *
     * @return 模型里没有 black 内衬板时返回 {@code null}
     */
    private static Plate screenPlate(List<TrdmModel.RotElement> elements, Vec3 origin, Vec3 normal,
                                     Vec3 up, Vec3 right) {
        // 屏幕平面基（模型空间，已旋转）：法线朝观众下倾 22.5°、纵轴朝观众前倾、横轴 = 模型 +Z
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
            // 这块内衬板朝观众的那一面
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
                continue;   // 背面那块内衬板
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
        // 板心 → 世界；半高 = black 的高的一半，半宽按 16:9 算（画面不拉伸）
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

    /** 这块元素是不是黑底内衬板（看它用的贴图名）。 */
    private static boolean isBlackPanel(TrdmModel.RotElement element) {
        for (final TrdmModel.Face face : element.faces().values()) {
            if (face.texture() != null && face.texture().getPath().contains(BLACK_TEXTURE)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 背面那块画面 = 正面关于「模型 {@code x = 8} 平面」的镜像。
     * <p>
     * 模型是双面灯箱，背面屏幕和正面严格对称：中心沿方块朝向反射、朝外法线反向、
     * 横向（观众右手）翻过来，纵向保持世界向上 —— 这样从背面看字也是正的。
     */
    private static Plate mirrored(Plate front, Vec3 origin, Vec3 normal, Vec3 up) {
        final double distance = front.centre().subtract(origin).dot(normal);
        final Vec3 centre = front.centre().subtract(normal.scale(2D * distance));
        final Vec3 outward = front.outward().subtract(normal.scale(2D * front.outward().dot(normal))).normalize();
        final Vec3 upOnPlane = up.subtract(outward.scale(outward.dot(up)));
        final Vec3 vAxis = upOnPlane.lengthSqr() < 1E-8D ? front.vAxis() : upOnPlane.normalize();
        final Vec3 uAxis = vAxis.cross(outward).normalize();
        return new Plate(centre, uAxis, vAxis, front.halfU(), front.halfV(), outward);
    }

    /** 模型空间点 → 世界坐标（看 {@link #CENTRE_X} 那一组常量的说明）。 */
    private static Vec3 mapPoint(Vec3 point, Vec3 origin, Vec3 normal, Vec3 up, Vec3 right) {
        return origin
                .add(normal.scale(-(point.x - CENTRE_X) / 16D))
                .add(up.scale((point.y - CENTRE_Y) / 16D))
                .add(right.scale((point.z - CENTRE_Z) / 16D));
    }

    /** 模型空间方向 → 世界方向（只换基底、不平移，单位化后当法线 / 坐标轴用）。 */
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
