package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockTrdmWallLight;
import top.xiaotang27.trdm.block.PsdLightHolder;
import top.xiaotang27.trdm.block.PsdLightKind;

import java.util.List;
import java.util.Map;

/**
 * 灯的方块实体渲染：门楣、延伸板的灯由 {@link #renderAttachment} 按 facing 旋转，独立墙灯由 {@link #renderWallLight} 按 {@link BlockTrdmWallLight.EnumMount} 摆放。
 * 灯管以 {@code 0xF000F0} 自发光；color 贴图底座受环境光并乘灯色，金属底座同样受光。
 */
public final class TrdmLightRenderer {

    private static final ResourceLocation MODEL_TUBE = Trdm.id("models/block/psd_toplight_1.json");
    private static final ResourceLocation MODEL_PLAIN = Trdm.id("models/block/psd_toplight_2.json");
    private static final ResourceLocation MODEL_COLOR = Trdm.id("models/block/psd_toplight_3.json");

    private static final ResourceLocation TEXTURE_TUBE = Trdm.id("textures/block/lighrt_psdtop_1.png");
    private static final ResourceLocation TEXTURE_COLOR = Trdm.id("textures/block/psdtop_3_color.png");

    private static final int FULLBRIGHT = 0xF000F0;
    private static final int WHITE = 0xFFFFFFFF;

    /** 模型 1 灯管中心的 x（(6.144+7.0)/2）；独立放置时移到格子中心。 */
    private static final double TUBE_CENTRE_X = (6.144D + 7.0D) / 2.0D;
    private static final double WALL_LIGHT_CENTRE = 8.0D;
    /** 灯管中心到方块中心的偏移：模型 +x 与世界同向用 POS，反向用 NEG。 */
    private static final double CENTRE_POS = (WALL_LIGHT_CENTRE - TUBE_CENTRE_X) / 16.0D;
    private static final double CENTRE_NEG = (WALL_LIGHT_CENTRE + TUBE_CENTRE_X) / 16.0D;

    private TrdmLightRenderer() {
    }

    /**
     * 门楣、延伸板上的灯（模型 1 贴装形态及 2/3）。模型 2/3 原坐标在轨道侧 x=0，
     * 须经 {@link #platformRotation} 转到站台侧 x=6 再按 facing 旋转；模型 1 已在站台侧。
     */
    public static void renderAttachment(BlockState state, PsdLightHolder holder, PoseStack matrices,
                                        MultiBufferSource buffers, int light) {
        if (!state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return;
        }
        final Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        final Matrix4f facingTransform = facingMatrix(facing);
        if (holder.hasTubeLight()) {
            renderModel(matrices, MODEL_TUBE, facingTransform, -1, buffers, light);
        }
        final PsdLightKind top = holder.topLight();
        if (top == PsdLightKind.PLAIN) {
            renderModel(matrices, MODEL_PLAIN, facingTransform.mul(platformRotation()), -1, buffers, light);
        } else if (top == PsdLightKind.COLOR) {
            renderModel(matrices, MODEL_COLOR, facingTransform.mul(platformRotation()),
                    holder.topLightColor(), buffers, light);
        }
    }

    private static Matrix4f facingMatrix(Direction facing) {
        final float degrees = switch (facing) {
            case NORTH -> 90F;
            case EAST -> 180F;
            case SOUTH -> 270F;
            default -> 0F;
        };
        return new Matrix4f()
                .translate(0.5F, 0.0F, 0.5F)
                .rotateY((float) Math.toRadians(-degrees))
                .translate(-0.5F, 0.0F, -0.5F);
    }

    /** 将模型 2/3 从 x=0 绕竖轴转 180° 到站台侧 x=6；不用镜像，以免法线翻面、底座受光错误。 */
    private static Matrix4f platformRotation() {
        return new Matrix4f()
                .translate(3.0F / 16.0F, 0.0F, 0.5F)
                .rotateY((float) Math.PI)
                .translate(-3.0F / 16.0F, 0.0F, -0.5F);
    }

    public static void renderWallLight(BlockState state, PoseStack matrices, MultiBufferSource buffers, int light) {
        final BlockTrdmWallLight.EnumMount mount = state.getValue(BlockTrdmWallLight.MOUNT);
        final Direction facing = state.getValue(BlockTrdmWallLight.FACING);
        final Matrix4f transform = mountTransform(mount, facing);
        renderModel(matrices, MODEL_TUBE, transform, -1, buffers, light);
    }

    /** 画模型；transform 将 0~16 像素映射到方块坐标，tintRgb 为 0xRRGGBB（-1 不染）。 */
    private static void renderModel(PoseStack matrices, ResourceLocation modelLocation, Matrix4f transform,
                                    int tintRgb, MultiBufferSource buffers, int light) {
        final List<TrdmModel.Element> elements = TrdmModel.load(modelLocation);
        if (elements.isEmpty()) {
            return;
        }
        final int tint = tintRgb < 0 ? -1 : tintRgb & 0xFFFFFF;
        final Matrix4f pose = matrices.last().pose();
        for (final TrdmModel.Element element : elements) {
            for (final Map.Entry<Direction, TrdmModel.Face> entry : element.faces().entrySet()) {
                final TrdmModel.Face face = entry.getValue();
                final Vec3[] raw = TrdmModel.corners(element, entry.getKey(), Vec3.ZERO, Direction.WEST, 1F);
                final Vec3[] corners = new Vec3[4];
                for (int index = 0; index < 4; index++) {
                    corners[index] = transformPoint(transform, raw[index]);
                }
                final Vec3 outward = faceNormal(corners);
                final boolean colourFace = face.texture().equals(TEXTURE_COLOR);
                final boolean tubeFace = face.texture().equals(TEXTURE_TUBE);
                final int argb = colourFace && tint >= 0 ? 0xFF000000 | tint : WHITE;
                final int packedLight = tubeFace ? FULLBRIGHT : light;
                final VertexConsumer consumer = buffers.getBuffer(RenderType.entityCutoutNoCull(face.texture()));
                TrdmModel.emit(pose, consumer, corners, face, outward, packedLight, argb);
            }
        }
    }

    /**
     * 独立摆放模型 1：原坐标底座法线为 +y、灯管沿 z、中心 x≈6.57（门楣站台侧 6 px）。
     * 按底座朝向重设正交基：u/v/w 为模型 +x/+y/+z 的像，v 是底座法线，w 是灯管方向；底座贴住所指表面，灯管在面内水平。
     * 贴墙时灯管中心抬到 y≈0.5 格，贴顶或地面时移到格子中心。
     */
    private static Matrix4f mountTransform(BlockTrdmWallLight.EnumMount mount, Direction facing) {
        final boolean runAlongX = facing.getAxis() == Direction.Axis.X;
        final Vec3 u;
        final Vec3 v;
        final Vec3 w;
        final Vec3 t;
        switch (mount) {
            case UP -> {
                v = new Vec3(0, 1, 0);
                if (runAlongX) {
                    // 沿 x：+z→东，+x→北，z 向居中。
                    w = new Vec3(1, 0, 0);
                    u = new Vec3(0, 0, -1);
                    t = new Vec3(0, 0, CENTRE_NEG);
                } else {
                    // 沿 z：+z→南，+x→东，x 向居中。
                    w = new Vec3(0, 0, 1);
                    u = new Vec3(1, 0, 0);
                    t = new Vec3(CENTRE_POS, 0, 0);
                }
            }
            case DOWN -> {
                v = new Vec3(0, -1, 0);
                if (runAlongX) {
                    w = new Vec3(1, 0, 0);
                    u = new Vec3(0, 0, 1);
                    t = new Vec3(0, 1, CENTRE_POS);
                } else {
                    w = new Vec3(0, 0, 1);
                    u = new Vec3(-1, 0, 0);
                    t = new Vec3(CENTRE_NEG, 1, 0);
                }
            }
            case NORTH -> {
                // 朝北：灯管沿 x，模型 +x 朝下以抬高灯管。
                v = new Vec3(0, 0, -1);
                w = new Vec3(1, 0, 0);
                u = new Vec3(0, -1, 0);
                t = new Vec3(0, CENTRE_NEG, 1);
            }
            case SOUTH -> {
                v = new Vec3(0, 0, 1);
                w = new Vec3(1, 0, 0);
                u = new Vec3(0, 1, 0);
                t = new Vec3(0, CENTRE_POS, 0);
            }
            case WEST -> {
                v = new Vec3(-1, 0, 0);
                w = new Vec3(0, 0, 1);
                u = new Vec3(0, 1, 0);
                t = new Vec3(1, CENTRE_POS, 0);
            }
            case EAST -> {
                v = new Vec3(1, 0, 0);
                w = new Vec3(0, 0, 1);
                u = new Vec3(0, -1, 0);
                t = new Vec3(0, CENTRE_NEG, 0);
            }
            default -> {
                v = new Vec3(0, 1, 0);
                w = new Vec3(0, 0, 1);
                u = new Vec3(1, 0, 0);
                t = new Vec3(CENTRE_POS, 0, 0);
            }
        }

        final Matrix4f matrix = new Matrix4f();
        matrix.m00((float) u.x).m01((float) u.y).m02((float) u.z).m03(0F);
        matrix.m10((float) v.x).m11((float) v.y).m12((float) v.z).m13(0F);
        matrix.m20((float) w.x).m21((float) w.y).m22((float) w.z).m23(0F);
        matrix.m30((float) t.x).m31((float) t.y).m32((float) t.z).m33(1F);
        return matrix;
    }

    private static Vec3 transformPoint(Matrix4f matrix, Vec3 point) {
        final Vector3f vector = new Vector3f((float) point.x, (float) point.y, (float) point.z);
        matrix.transformPosition(vector);
        return new Vec3(vector.x, vector.y, vector.z);
    }

    private static Vec3 faceNormal(Vec3[] corners) {
        final Vec3 ab = corners[1].subtract(corners[0]);
        final Vec3 ac = corners[2].subtract(corners[0]);
        final Vec3 normal = ab.cross(ac);
        return normal.lengthSqr() < 1.0E-12D ? new Vec3(0, 1, 0) : normal.normalize();
    }
}
