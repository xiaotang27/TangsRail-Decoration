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
 * 站外线路导向牌渲染器：<b>模型 + 折面灯箱版面</b>，全部在这里画（方块本身是 INVISIBLE）。
 * <p>
 * 牌子是<b>正反两面都亮的 3 段折面灯箱</b>：灯箱在俯视图上不是一块平板，而是
 * 「中间一段直面 + 两端各一段 22.5° 折角」。贴图却只有一张平面图，所以把整张图按
 * <b>展开长度</b>切成三段（折角各占 {@code 2.8012 / 20.4124 = 13.7%}），每段单独贴到
 * 对应的折面上：这样 22.5° 的折角处图案是连续的，不会在折角上一刀切断或者被压扁。
 * <p>
 * 背面同理：模型背面的三个面和正面镜像对称，但观众站在 -X 一侧，所以 u 走的是相反方向的
 * 三个节点（见下面的段表），贴出来的字两面看都是正的，而不是镜像。
 * 也正因为背面是正着铺图的，两张版面必须是镜像关系：背面单独烘一张「左右镜像、元素不镜像」的图
 * （箭头 / 内容换边、编号块顺序倒过来），否则两面观众看到的版面一样、箭头就指向相反的世界方向。
 * <p>
 * 版面是烘出来的静态图（改内容才换一张），所以这里每帧只做「取图 + 铺 6 个四边形」。
 */
public class RenderTrdmLineGuideSign<T extends BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign>
        implements BlockEntityRenderer<T>, IBlock, IGui {

    /** 满亮：灯箱自己发光，不吃世界光照，否则夜里会变成一块灰牌。 */
    private static final int FULL_BRIGHT = 0xF000F0;

    // ===== 折面几何（模型像素；全部由 line_guide_sign.json 的 Cheek / Cap 元素反算，见 PLAN2 §2.1）=====

    /** 正面平面（中段）所在的模型 x：Cheek 的外沿 9.732，取折线节点 9.729。 */
    private static final float FRONT_X = 9.729F;
    /** 背面平面（中段）所在的模型 x：CheekLeft 的外沿 6.268。 */
    private static final float BACK_X = 6.268F;
    /** 中段与折角的交界 z：Cheek 的 z 半宽 7.405。 */
    private static final float Z_FLAT = 7.405F;
    /** 牌子最外端的 z（折角结束处）9.993。 */
    private static final float Z_END = 9.993F;
    /** 正面折角的另一端 x：8.657（往 -X 收 1.072 = 2.8012 × sin22.5）。 */
    private static final float X_FLAT_END_FRONT = 8.657F;
    /** 背面折角的另一端 x：7.340。 */
    private static final float X_FLAT_END_BACK = 7.340F;
    /** 灯箱竖直范围：Panel / Cheek 的 y 4.304 ~ 11.696（高 7.392）。 */
    private static final float Y_TOP = 11.696F;
    private static final float Y_BOTTOM = 4.304F;

    /**
     * 贴图的 u 切分：展开长度 = 中段 14.810 + 两侧折角 2 × 2.8012 = 20.4124，
     * 单个折角占 2.8012 / 20.4124 = 0.13724。
     */
    private static final float U1 = 0.13724F;
    private static final float U2 = 0.86276F;
    /** 22.5° 折角的余弦 / 正弦：折面法线要用（折角段长 2.8012 的 x 收缩 1.072 = 2.8012 × sin、z 走向 2.588 = 2.8012 × cos）。 */
    private static final float COS22 = 0.9238795F;
    private static final float SIN22 = 0.3826834F;

    /** 贴图宽高比 = 内容区 20 / 7.392（烘焙时按这个比例出图，边长才不会被拉歪）。 */
    private static final float TEXTURE_ASPECT = 20.4124F / 7.392F;
    /** 每个四边形沿自己的法线再挪 0.01 像素：和模型面共面会打架（斜撑外沿和贴图面只差千分之几像素）。 */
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

        // ===== 坐标轴：模型 +X → 牌面法线、+Y → 上、+Z → -right（观众右手方向的反向）=====
        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 right = up.cross(normal);
        // 方块实体渲染器的 pose 已经平移到这一格的原点（方块最小角），所以中心就是格子中心。
        // 不能写 Vec3.atCenterOf(pos)：那会把方块坐标在 pose 里再加一遍，牌子会整体飞到几百格外。
        final Vec3 origin = new Vec3(0.5, 0.5, 0.5);
        final Matrix4f pose = matrices.last().pose();

        // 外壳：整份模型（含底座、立柱、灯箱斜撑）一次画完，模型中心 (8, 8, 0)
        TrdmModel.emitModel(pose, vertexConsumers, TrdmModel.loadRotated(TrdmModel.LINE_GUIDE_SIGN),
                origin, normal, up, right.scale(-1), 8F, 8F, 0F, 1F / 16F, light, Set.of());

        // ===== 灯箱版面：正反各一张图，按展开长度切成三段，各自贴 3 个四边形 =====
        // 版面是「改了内容才换一张」的静态图，所以这里按内容做一层本地缓存：
        // 每帧都去 getLineGuideSign 会走一遍 primeAll + 精灵查表 + 两个 Component 取值，
        // 一块牌看着不多，一屋子牌就是实打实的每帧开销（实机反馈「放了这些牌子之后特别卡」）。
        ResourceLocation texture = resolveTexture(entity, pos, false);
        if (texture == null) {
            // 第一张还没好：这帧先只画外壳，别铺一张白图
            return;
        }

        final VertexConsumer plate = vertexConsumers.getBuffer(MoreRenderLayers.getLight(texture, false));
        // 背面：整块版面镜像（箭头换边 + 编号块顺序倒过来，文字仍然正着画）。
        // 贴到背面后两面在世界里的箭头方向一致 —— 和屏蔽门装饰线人字纹「两面同向」同一个目的。
        final ResourceLocation textureBack = resolveTexture(entity, pos, true);
        final VertexConsumer plateBack = textureBack == null
                ? plate : vertexConsumers.getBuffer(MoreRenderLayers.getLight(textureBack, false));

        // 正面（法线 +X）：观众在 +X 一侧，u 从左往右走 = 模型 z 从 +Z_END 减到 -Z_END。
        // 段 0 = +z 折角、段 1 = 正面平面、段 2 = -z 折角
        emitSegment(pose, plate, origin, normal, up, right,
                X_FLAT_END_FRONT, Z_END, FRONT_X, Z_FLAT, COS22, SIN22, 0F, U1, FULL_BRIGHT);
        emitSegment(pose, plate, origin, normal, up, right,
                FRONT_X, Z_FLAT, FRONT_X, -Z_FLAT, 1F, 0F, U1, U2, FULL_BRIGHT);
        emitSegment(pose, plate, origin, normal, up, right,
                FRONT_X, -Z_FLAT, X_FLAT_END_FRONT, -Z_END, COS22, -SIN22, U2, 1F, FULL_BRIGHT);

        // 背面（法线 -X）：段表按 z 从 -Z_END 走到 +Z_END，也就是观众翻到 -X 一侧时
        // 他眼里的「从左往右」正好对应 u 从小往大 —— 两面都<b>正着读</b>，不是镜像。
        // 因为贴图是正着铺的，背面不能直接复用正面那张（同一张图铺到背面，观众会看到镜像的版面），
        // 所以背面单独烘一张<b>镜像版面</b>：箭头 / 内容换边、编号块顺序倒过来、箭头素材也翻过来，
        // 每个元素本身仍然正着画。这样两面在世界里的箭头朝同一个方向，编号块也落在同一侧。
        emitSegment(pose, plateBack, origin, normal, up, right,
                X_FLAT_END_BACK, -Z_END, BACK_X, -Z_FLAT, -COS22, -SIN22, 0F, U1, FULL_BRIGHT);
        emitSegment(pose, plateBack, origin, normal, up, right,
                BACK_X, -Z_FLAT, BACK_X, Z_FLAT, -1F, 0F, U1, U2, FULL_BRIGHT);
        emitSegment(pose, plateBack, origin, normal, up, right,
                BACK_X, Z_FLAT, X_FLAT_END_BACK, Z_END, -COS22, SIN22, U2, 1F, FULL_BRIGHT);
    }

    /**
     * 一段折面上的贴图四边形。
     *
     * @param xStart 起点模型 x（像素，模型坐标系，中心 8）
     * @param zStart 起点模型 z
     * @param xEnd   终点模型 x
     * @param zEnd   终点模型 z
     * @param nx     这一段朝外法线的模型 x 分量
     * @param nz     这一段朝外法线的模型 z 分量
     * @param u0     这段在贴图里占的 u 起点（按展开长度切）
     * @param u1     这段在贴图里占的 u 终点
     */
    private static void emitSegment(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 origin, Vec3 normal, Vec3 up,
                                    Vec3 right, float xStart, float zStart, float xEnd, float zEnd,
                                    float nx, float nz, float u0, float u1, int light) {
        final Vec3 outward = dir(normal, right, nx, nz);
        final Vec3 offset = outward.scale(PANEL_GAP);
        emitQuad(pose, vertexConsumer,
                at(origin, normal, up, right, xStart, Y_TOP, zStart).add(offset),
                at(origin, normal, up, right, xEnd, Y_TOP, zEnd).add(offset),
                at(origin, normal, up, right, xEnd, Y_BOTTOM, zEnd).add(offset),
                at(origin, normal, up, right, xStart, Y_BOTTOM, zStart).add(offset),
                u0, u1, 0F, 1F, outward, IGui.ARGB_WHITE, light);
    }

    /**
     * 模型点 {@code (x, y, z)} → 世界坐标，换算和 {@link TrdmModel#emitModel} 完全同一套：
     * {@code emitModel(..., xAxis = normal, yAxis = up, zAxis = right.scale(-1), center = (8, 8, 0))}，
     * 也就是 {@code origin + normal*((x-8)/16) + up*((y-8)/16) - right*(z/16)}。
     * 两处必须用同一个换算，否则贴图面和外壳会错开。
     */
    private static Vec3 at(Vec3 origin, Vec3 normal, Vec3 up, Vec3 right, float x, float y, float z) {
        return origin.add(normal.scale((x - 8F) / 16F))
                .add(up.scale((y - 8F) / 16F))
                .add(right.scale(-z / 16F));
    }

    /** 模型 x-z 平面上的法线方向 → 世界方向（模型 +X → normal、模型 +Z → -right）。 */
    private static Vec3 dir(Vec3 normal, Vec3 right, float nx, float nz) {
        return normal.scale(nx).add(right.scale(-nz)).normalize();
    }

    /**
     * 一片四边形：{@code tl/tr/br/bl} 已是世界坐标，{@code u} 沿 tl→tr、{@code v} 沿上→下（v = 0 在上）。
     * <p>
     * 顶点顺序按 {@code (tr-tl)×(br-tl)} 和 {@code outward} 的叉积现场判一次：u / v 基向量会随方块朝向、
     * 正反面翻过来，写死顺序会让背面剔除把这一面吃掉（和 {@code RenderTrdmPis.emitQuad} 同一套写法）。
     */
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

    /**
     * 取这块牌某一面当前的版面贴图，并按「面 + 内容指纹」缓存。
     * <p>
     * 内容指纹 = 模式 + 箭头方向 + 正 / 背面 + 线路列表（颜色和名字）。指纹没变就直接返回上次那张，
     * 完全不碰烘焙侧；指纹变了（刷子改过设置）才去要一张新的。
     * 烘焙中（{@code getLineGuideSign} 返回 null）时先退到这一面上一张，避免闪一帧空白 ——
     * 注意缓存按「位置 + 面」分开存：退到上一张时绝不能退成另一面的图，否则背面会突然
     * 显示正面的版面（箭头就指反了）。
     */
    private static ResourceLocation resolveTexture(BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign blockEntity,
                                                   BlockPos pos, boolean backSide) {
        final PosFace cacheKey = new PosFace(pos, backSide);
        final String key = textureKey(blockEntity, backSide);
        final Cached cached = CACHE.get(cacheKey);
        if (cached != null && cached.key().equals(key)) {
            return cached.texture();
        }
        final ResourceLocation fresh = TrdmHeaderTextures.getLineGuideSign(blockEntity.getMode(),
                blockEntity.getLines(), blockEntity.isArrowRight(), backSide, TEXTURE_ASPECT);
        if (fresh == null) {
            return cached == null ? null : cached.texture();
        }
        if (CACHE.size() > 1024) {
            CACHE.clear();
        }
        CACHE.put(cacheKey, new Cached(key, fresh));
        return fresh;
    }

    /** 内容指纹：只拼真正影响版面样子的东西。 */
    private static String textureKey(BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign blockEntity,
                                     boolean backSide) {
        final StringBuilder builder = new StringBuilder();
        builder.append(blockEntity.getMode()).append('|').append(blockEntity.isArrowRight())
                .append('|').append(backSide);
        for (final TrdmHeaderTextures.Badge badge : blockEntity.getLines()) {
            builder.append('|').append(Integer.toHexString(badge.color()))
                    .append(',').append(badge.chineseName()).append(',').append(badge.englishName());
        }
        return builder.toString();
    }

    /** 一块牌的某一面上次取到的贴图和它的内容指纹。 */
    private record Cached(String key, ResourceLocation texture) {
    }

    /** 「方块位置 + 哪一面」：正反两面各存一条，退避时才不会把另一面的图拿来用。 */
    private record PosFace(BlockPos pos, boolean back) {
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }

    /** 牌子的「位置 + 面 + 内容指纹」→ 贴图。改设置才会换，平时每帧只做一次字符串比较。 */
    private static final Map<PosFace, Cached> CACHE = new HashMap<>();

}
