package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.IBlock;
import mtr.data.IGui;
import mtr.render.MoreRenderLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmPis;
import top.xiaotang27.trdm.block.BlockTrdmPis2;

import java.util.List;
import java.util.Set;

/**
 * 乘客咨询显示屏（样式 2）渲染器：<b>外壳 + 屏幕上那两块动态画面</b>，全部在这里画。
 *
 * <p>模型 {@code rv_pids_sil_1.json} 是一块<b>两格宽的双面灯箱</b>：中间是机身和两根吊杆，
 * 左右两端是斜切端板，正面 / 背面两块斜翼中间留出<b>装屏幕的窗口</b>
 * （贴图 {@code rv_pids_sil_1.png} 用完全透明的像素「裁」出板形，所以窗口是能看穿的）。
 * 屏幕的位置和大小<b>不写死在代码里</b>，而是读模型里名字叫 {@code screen} 的元素：
 * 它的大面就是画面要铺的那块平面，画面按 <b>16:9</b> 居中铺进这个面（等比缩放、不拉伸）。
 *
 * <p>模型坐标 → 世界：{@code -X → 方块朝向}（屏幕正对观众）、{@code +Y → 上}、
 * {@code +Z → 观众右手}，映射中心是模型的对称中心 {@code (8, 8, 15)}。
 * 两格沿「观众右手」方向配对（和样式 1 一样），只由左边那格把整份模型画一遍，
 * 画的时候把原点挪到两格交界上，屏幕才落在整块牌子的正中间。
 *
 * <p>模型里原来还有 4 块 {@code model_black} 内衬板（挡在窗口后面），会把窗口糊成一片黑，
 * 已经按用户要求删掉了 —— 窗口现在是透的，画面四周直接看到壳内。
 */
public class RenderTrdmPis2<T extends BlockTrdmPis2.TileEntityTrdmPis2> extends RenderTrdmPis<T> {

    // ===== 模型坐标 → 世界坐标的映射中心（像素，1 格 = 16）=====

    /** 模型左右对称面：模型 x 中心（旋转后 {@code -2.8..18.8} 的中点是 8）。 */
    private static final float CENTRE_X = 8F;
    /** 竖向：按原版约定模型 0~16 就是方块本体，所以中心还是 8（机身偏下、吊杆伸到方块顶）。 */
    private static final float CENTRE_Y = 8F;
    /** 深度方向：模型的对称中心（旋转后 {@code z -2..32} 的中点是 15），落在两格交界上。 */
    private static final float CENTRE_Z = 15F;

    /** 模型里代表屏幕的元素名（Blockbench 里给元素起的名字）。 */
    private static final String SCREEN_ELEMENT = "screen";

    /** 画面离外壳表面往外挪多少格，避免和模型面共面闪烁（0.02 像素；外壳里最靠前的面比它落后 0.015 像素）。 */
    private static final float PLATE_GAP = 0.02F / 16F;

    /** 16:9：动态贴图的长宽比，画面永远按这个比例铺，不够的那一边留空。 */
    private static final float ASPECT = 16F / 9F;

    /** 模型里找不到 {@code screen} 元素时只提醒一次，免得每帧刷日志。 */
    private static boolean missingScreenWarned;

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

        // ===== 版面：和父类逐行一致（站台 → 跑马灯偏移 → 版面视图 → 广告 → 合成上传）=====
        final long now = System.currentTimeMillis();
        final long platformId = TrdmPisData.resolvePlatformId(pos, entity.getPlatformId());
        final float tickerOffset = (now % 60_000L) / 1000F * TrdmPisPanel.TICKER_SPEED;
        final TrdmPisPanel.View view = TrdmPisData.view(platformId,
                TrdmPisGlobal.combined(entity.getTicker()), tickerOffset);

        final Holder holder = HOLDERS.computeIfAbsent(pos, ignored -> new Holder());
        final boolean adsEnabled = entity.isAdsEnabled();
        final TrdmPisAds.Ad ad = adsEnabled
                ? TrdmPisAds.current(resolveAdOrder(entity), entity.getAdEnabled(), entity.getAdTimes())
                : null;
        updatePlate(holder, view, ad, adsEnabled);

        // ===== 两格拼成一整块屏：只让左边那格画一遍（和样式 1 同一套判定），画的时候挪到两格交界上 =====
        final Direction facing = IBlock.getStatePropertySafe(state, BlockTrdmPis2.FACING);
        final Direction rightDirection = BlockTrdmPis.rightOf(facing);
        final boolean hasRight = world.getBlockState(pos.relative(rightDirection)).getBlock() instanceof BlockTrdmPis2;
        final boolean hasLeft = world.getBlockState(pos.relative(rightDirection.getOpposite())).getBlock() instanceof BlockTrdmPis2;
        if (hasLeft && !hasRight) {
            return;
        }
        final double pairShift = hasRight ? 0.5D : 0D;

        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 right = up.cross(normal);
        final Vec3 origin = new Vec3(0.5, 0.5, 0.5).add(right.scale(pairShift));
        final Matrix4f pose = matrices.last().pose();

        // ===== 外壳：模型 -X 朝观众、+Y 上、+Z 观众右手 =====
        final List<TrdmModel.RotElement> elements = TrdmModel.loadRotated(TrdmModel.PIDS2);
        TrdmModel.emitModel(pose, vertexConsumers, elements, origin,
                normal.scale(-1), up, right,
                CENTRE_X, CENTRE_Y, CENTRE_Z, 1F / 16F, light, Set.of());

        if (holder.plateId == null) {
            return;
        }
        // ===== 屏幕：模型里 screen 元素的那个大面，16:9 居中铺满；背面是同尺寸的镜像 =====
        final Plate front = screenPlate(elements, origin, normal, up, right);
        if (front == null) {
            return;
        }
        final Plate back = mirrored(front, origin, normal, up);

        final VertexConsumer plate = vertexConsumers.getBuffer(MoreRenderLayers.getLight(holder.plateId, false));
        emitPlate(pose, plate, front, 0F, 0F, 1F, 1F, 0F);
        emitPlate(pose, plate, back, 0F, 0F, 1F, 1F, 0F);

        // ===== 视频广告：单独一张贴图、单独一个四边形压在版面里的广告区上 =====
        // 不跟版面一起烘，所以视频帧一到就能上屏（不受版面 30Hz 合成节流），播 30fps 也顺
        if (holder.videoFrame != null && uploadVideoFrame(holder)) {
            final int[] rect = TrdmPisPanel.adRect(PLATE_WIDTH);
            final float u0 = rect[0] / (float) PLATE_WIDTH;
            final float u1 = (rect[0] + rect[2]) / (float) PLATE_WIDTH;
            final float v0 = rect[1] / (float) PLATE_HEIGHT;
            final float v1 = (rect[1] + rect[3]) / (float) PLATE_HEIGHT;
            final VertexConsumer video = vertexConsumers.getBuffer(
                    MoreRenderLayers.getLight(holder.videoId, false));
            emitPlate(pose, video, front, u0, v0, u1, v1, VIDEO_LAYER_GAP);
            emitPlate(pose, video, back, u0, v0, u1, v1, VIDEO_LAYER_GAP);
        }
    }

    /**
     * 屏幕上的一块画面：世界坐标下的中心、横轴（观众右手）、纵轴（这条屏自己的「上」）、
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

    /**
     * 按模型里 {@code screen} 元素算正面的画面四边形。
     * <p>
     * 做法：元素的两个大面（模型 ±X）里取<b>朝观众</b>那一面，把那 4 个角（已经过元素的 rotation）
     * 映射到世界坐标，再按「投影到平面的世界向上 / 观众右手」量出这个面的宽高，
     * 最后按 16:9 居中裁进这个面 —— 位置和大小全部来自模型，代码里只有比例是写死的。
     *
     * @return 找不到 {@code screen} 元素或没有面朝观众时返回 {@code null}
     */
    private static Plate screenPlate(List<TrdmModel.RotElement> elements, Vec3 origin, Vec3 normal,
                                     Vec3 up, Vec3 right) {
        for (final TrdmModel.RotElement element : elements) {
            if (!SCREEN_ELEMENT.equals(element.name())) {
                continue;
            }
            for (final Direction face : new Direction[]{Direction.EAST, Direction.WEST}) {
                final Vec3[] modelCorners = TrdmModel.faceCorners(element, face);
                if (modelCorners == null) {
                    continue;
                }
                final Vec3[] corners = new Vec3[4];
                for (int index = 0; index < 4; index++) {
                    corners[index] = mapPoint(element.rotate(modelCorners[index]), origin, normal, up, right);
                }
                final Vec3 outward = mapDirection(element.rotateVector(TrdmModel.faceNormal(face)),
                        normal, up, right);
                // 只要朝观众那一面（屏幕元素是块薄板，两面里只有一面朝外）
                if (outward.dot(normal) <= 0D) {
                    continue;
                }
                final Vec3 centre = corners[0].add(corners[1]).add(corners[2]).add(corners[3]).scale(0.25D);
                // 画面的「上」：世界向上投影到屏幕平面上 —— 屏幕是斜的，但画面里的字必须是正的
                final Vec3 upOnPlane = up.subtract(outward.scale(outward.dot(up)));
                if (upOnPlane.lengthSqr() < 1E-8D) {
                    return null;
                }
                final Vec3 vAxis = upOnPlane.normalize();
                final Vec3 uAxis = vAxis.cross(outward).normalize();
                float halfU = 0F;
                float halfV = 0F;
                for (final Vec3 corner : corners) {
                    final Vec3 offset = corner.subtract(centre);
                    halfU = Math.max(halfU, Math.abs((float) offset.dot(uAxis)));
                    halfV = Math.max(halfV, Math.abs((float) offset.dot(vAxis)));
                }
                if (halfU <= 0F || halfV <= 0F) {
                    return null;
                }
                // 16:9：只在屏幕元素这个面里等比居中，宽了就按高度收窄、窄了就按宽度压低
                if (halfU / halfV > ASPECT) {
                    halfU = halfV * ASPECT;
                } else {
                    halfV = halfU / ASPECT;
                }
                return new Plate(centre.add(outward.scale(PLATE_GAP)), uAxis, vAxis,
                        halfU, halfV, outward);
            }
            return null;
        }
        if (!missingScreenWarned) {
            missingScreenWarned = true;
            top.xiaotang27.trdm.Trdm.LOGGER.warn(
                    "[model] {} 里没有名为 '{}' 的元素，动态画面不会显示（检查资源包是否覆盖了模型）",
                    TrdmModel.PIDS2, SCREEN_ELEMENT);
        }
        return null;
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

    /** 画一块画面（可以只画画面里的子矩形，视频广告就是这么压在版面里的广告区上的）。 */
    private static void emitPlate(Matrix4f pose, VertexConsumer vertexConsumer, Plate plate,
                                  float u0, float v0, float u1, float v1, float push) {
        final Plate sub = plate.sub(u0, v0, u1, v1, push);
        emitQuad(pose, vertexConsumer, sub.centre(), sub.uAxis(), sub.vAxis(), sub.halfU(), sub.halfV(),
                sub.outward(), IGui.ARGB_WHITE, MAX_LIGHT_GLOWING, u0, v0, u1, v1);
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
