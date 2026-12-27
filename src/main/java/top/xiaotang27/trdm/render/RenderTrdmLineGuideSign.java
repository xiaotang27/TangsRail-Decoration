package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.IBlock;
import mtr.data.IGui;
import mtr.render.MoreRenderLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmLineGuideSign;
import top.xiaotang27.trdm.render.TrdmHeaderTextures.Badge;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 站外线路导向牌渲染器：模型与三段折面灯箱版面都在这里画（方块本身 INVISIBLE）。
 * <p>灯箱正反都亮，每面由中段直面与两端 22.5° 折角组成；平面贴图按展开长度切三段贴到对应折面，图案在折角处连续。
 * 背面观众在 −X 侧，u 沿相反节点顺序走；背面版面另烘为左右镜像、元素不镜像，使两面字都正向且箭头在世界中同向。
 * 正反版面同处一张动态贴图（v 0~0.5 正面、0.5~1 背面）；版面只在内容变化时重烘，每帧只取图并铺 6 个四边形。
 */
public class RenderTrdmLineGuideSign<T extends BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign>
        implements BlockEntityRenderer<T>, IBlock, IGui {

    /** 满亮：灯箱自发光，否则夜里会变灰。 */
    private static final int FULL_BRIGHT = 0xF000F0;

    // 折面几何（模型像素，由 line_guide_sign.json 的 Cheek / Cap 反算）

    /** 正面中段模型 x：Cheek 外沿 9.732，取折线节点 9.729。 */
    private static final float FRONT_X = 9.729F;
    /** 背面中段模型 x：CheekLeft 外沿 6.268。 */
    private static final float BACK_X = 6.268F;
    /** 中段与折角交界 z：Cheek 的 z 半宽 7.405。 */
    private static final float Z_FLAT = 7.405F;
    /** 牌子最外端 z（折角结束）：9.993。 */
    private static final float Z_END = 9.993F;
    /** 正面折角另一端 x：8.657（较中段向 −X 收 1.072）。 */
    private static final float X_FLAT_END_FRONT = 8.657F;
    /** 背面折角另一端 x：7.340。 */
    private static final float X_FLAT_END_BACK = 7.340F;
    /** 灯箱竖直范围：Panel / Cheek 的 y 4.304 ~ 11.696（高 7.392）。 */
    private static final float Y_TOP = 11.696F;
    private static final float Y_BOTTOM = 4.304F;

    /** u 切分：展开长 20.4124 = 中段 14.810 + 2 × 2.8012，单折角占 0.13724。 */
    private static final float U1 = 0.13724F;
    private static final float U2 = 0.86276F;
    /** 22.5° 折角的 cos / sin：用于折面法线（段长 2.8012 的 x 收缩 1.072、z 走向 2.588）。 */
    private static final float COS22 = 0.9238795F;
    private static final float SIN22 = 0.3826834F;

    /** 单面贴图宽高比 = 展开宽 20.4124 / 高 7.392；烘焙按此比例出图，避免拉歪。 */
    private static final float TEXTURE_ASPECT = 20.4124F / 7.392F;
    private static final float V_FRONT = 0F;
    private static final float V_SPLIT = 0.5F;
    private static final float V_BACK = 1F;
    /** 每个四边形沿法线外移 0.01 像素，避免与模型面共面闪烁（斜撑外沿与贴图面仅差千分之几像素）。 */
    private static final float PANEL_GAP = 0.01F / 16F;


    public RenderTrdmLineGuideSign() {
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
        if (!(state.getBlock() instanceof BlockTrdmLineGuideSign)) {
            return;
        }
        final Direction facing = IBlock.getStatePropertySafe(state, BlockTrdmLineGuideSign.FACING);

        // 坐标轴：模型 +X → 法线，+Y → 上，+Z → −right（观众右手反向）
        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 right = up.cross(normal);
        // BER 的 pose 已平移到方块最小角，中心即 (0.5, 0.5, 0.5)；不能再加 Vec3.atCenterOf(pos)，否则坐标在 pose 里重复相加
        final Vec3 origin = new Vec3(0.5, 0.5, 0.5);
        final Matrix4f pose = matrices.last().pose();

        // 外壳：整份模型（底座、立柱、斜撑）一次画完，模型中心 (8, 8, 0)
        TrdmModel.emitModel(pose, vertexConsumers, TrdmModel.loadRotated(TrdmModel.LINE_GUIDE_SIGN),
                origin, normal, up, right.scale(-1), 8F, 8F, 0F, 1F / 16F, light, Set.of());

        // 灯箱版面：正反各按展开长度切三段，每段一个四边形
        // 版面只在内容变化时重烘；本地再按内容指纹缓存，避免每帧重复 primeAll、精灵查表和 Component 取值
        final ResourceLocation texture = resolveTexture(entity, pos);
        if (texture == null) {
            // 首张贴图尚未烘好：这帧只画外壳，不铺白图
            return;
        }

        final VertexConsumer plate = vertexConsumers.getBuffer(MoreRenderLayers.getLight(texture, false));

        // 正面（法线 +X）：u 沿模型 z 从 +Z_END 到 −Z_END；段 0/1/2 = +z 折角 / 平面 / −z 折角
        emitSegment(pose, plate, origin, normal, up, right,
                X_FLAT_END_FRONT, Z_END, FRONT_X, Z_FLAT, COS22, SIN22, 0F, U1, V_FRONT, V_SPLIT, FULL_BRIGHT);
        emitSegment(pose, plate, origin, normal, up, right,
                FRONT_X, Z_FLAT, FRONT_X, -Z_FLAT, 1F, 0F, U1, U2, V_FRONT, V_SPLIT, FULL_BRIGHT);
        emitSegment(pose, plate, origin, normal, up, right,
                FRONT_X, -Z_FLAT, X_FLAT_END_FRONT, -Z_END, COS22, -SIN22, U2, 1F, V_FRONT, V_SPLIT, FULL_BRIGHT);

        // 背面（法线 −X）：z 从 −Z_END 到 +Z_END，使 −X 侧观众的从左到右对应 u 递增，配合镜像版面正读
        emitSegment(pose, plate, origin, normal, up, right,
                X_FLAT_END_BACK, -Z_END, BACK_X, -Z_FLAT, -COS22, -SIN22, 0F, U1, V_SPLIT, V_BACK, FULL_BRIGHT);
        emitSegment(pose, plate, origin, normal, up, right,
                BACK_X, -Z_FLAT, BACK_X, Z_FLAT, -1F, 0F, U1, U2, V_SPLIT, V_BACK, FULL_BRIGHT);
        emitSegment(pose, plate, origin, normal, up, right,
                BACK_X, Z_FLAT, X_FLAT_END_BACK, Z_END, -COS22, SIN22, U2, 1F, V_SPLIT, V_BACK, FULL_BRIGHT);
    }

    /** 一段折面的贴图四边形。x/z 为模型像素（中心 8），(nx, nz) 为该段朝外法线的模型分量；u 按展开长度切分，v 为面内区间（正面 0~0.5、背面 0.5~1）。 */
    private static void emitSegment(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 origin, Vec3 normal, Vec3 up,
                                    Vec3 right, float xStart, float zStart, float xEnd, float zEnd,
                                    float nx, float nz, float u0, float u1, float v0, float v1, int light) {
        final Vec3 outward = dir(normal, right, nx, nz);
        final Vec3 offset = outward.scale(PANEL_GAP);
        emitQuad(pose, vertexConsumer,
                at(origin, normal, up, right, xStart, Y_TOP, zStart).add(offset),
                at(origin, normal, up, right, xEnd, Y_TOP, zEnd).add(offset),
                at(origin, normal, up, right, xEnd, Y_BOTTOM, zEnd).add(offset),
                at(origin, normal, up, right, xStart, Y_BOTTOM, zStart).add(offset),
                u0, u1, v0, v1, outward, IGui.ARGB_WHITE, light);
    }

    /** 模型点 → 世界坐标：{@code origin + normal*((x-8)/16) + up*((y-8)/16) - right*(z/16)}；必须与 {@link TrdmModel#emitModel} 的换算一致，否则贴图面与外壳错开。 */
    private static Vec3 at(Vec3 origin, Vec3 normal, Vec3 up, Vec3 right, float x, float y, float z) {
        return origin.add(normal.scale((x - 8F) / 16F))
                .add(up.scale((y - 8F) / 16F))
                .add(right.scale(-z / 16F));
    }

    /** 模型 x-z 法线 → 世界方向（+X → normal，+Z → −right）。 */
    private static Vec3 dir(Vec3 normal, Vec3 right, float nx, float nz) {
        return normal.scale(nx).add(right.scale(-nz)).normalize();
    }

    /** 画四边形：四角已是世界坐标，u 沿 tl→tr、v 从上到下。顶点顺序按 (tr−tl)×(br−tl) 与 outward 的叉积判定，否则朝向 / 正反面翻转时会被背面剔除（同 {@code RenderTrdmPis.emitQuad}）。 */
    private static void emitQuad(Matrix4f pose, VertexConsumer vertexConsumer,
                                 Vec3 topLeft, Vec3 topRight, Vec3 bottomRight, Vec3 bottomLeft,
                                 float u0, float u1, float v0, float v1, Vec3 outward, int argb, int light) {
        final Vec3[] corners = {topLeft, topRight, bottomRight, bottomLeft};
        final float[] u = {u0, u1, u1, u0};
        final float[] v = {v0, v0, v1, v1};

        final Vec3 ab = topRight.subtract(topLeft);
        final Vec3 ac = bottomRight.subtract(topLeft);
        final Vec3 cross = new Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x);
        final boolean reversed = cross.dot(outward) < 0;

        for (int index = 0; index < 4; index++) {
            final int actual = reversed ? 3 - index : index;
            final Vec3 corner = corners[actual];
            vertexConsumer.vertex(pose, (float) corner.x, (float) corner.y, (float) corner.z)
                    .color(argb)
                    .uv(u[actual], v[actual])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal((float) outward.x, (float) outward.y, (float) outward.z)
                    .endVertex();
        }
    }

    /** 取本牌的版面贴图（正反同图），按「位置 + 内容指纹」缓存；指纹 = 模式 + 箭头方向 + 线路列表（颜色与名字）。指纹不变直接复用，变了（刷子改过设置）才重新要图；烘焙中先退回该牌上一张，避免闪一帧空白。 */
    private static ResourceLocation resolveTexture(BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign blockEntity,
                                                   BlockPos pos) {
        final String key = textureKey(blockEntity);
        final Cached cached = CACHE.get(pos);
        if (cached != null && cached.key().equals(key)) {
            return cached.texture();
        }
        final ResourceLocation fresh = TrdmHeaderTextures.getLineGuideSign(blockEntity.getMode(),
                blockEntity.getLines(), blockEntity.isArrowRight(), TEXTURE_ASPECT);
        if (fresh == null) {
            return cached == null ? null : cached.texture();
        }
        if (CACHE.size() > 1024) {
            CACHE.clear();
        }
        CACHE.put(pos, new Cached(key, fresh));
        return fresh;
    }

    private static String textureKey(BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign blockEntity) {
        final StringBuilder builder = new StringBuilder();
        builder.append(blockEntity.getMode()).append('|').append(blockEntity.isArrowRight());
        for (final TrdmHeaderTextures.Badge badge : blockEntity.getLines()) {
            builder.append('|').append(Integer.toHexString(badge.color()))
                    .append(',').append(badge.chineseName()).append(',').append(badge.englishName());
        }
        return builder.toString();
    }

    private record Cached(String key, ResourceLocation texture) {
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }

    /** 「位置 → 上次贴图」缓存；改设置才换图。 */
    private static final Map<BlockPos, Cached> CACHE = new HashMap<>();

}
