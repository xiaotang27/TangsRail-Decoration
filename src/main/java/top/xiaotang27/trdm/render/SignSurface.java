package top.xiaotang27.trdm.render;

import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import top.xiaotang27.trdm.Trdm;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 信息牌面板（模型里名为 {@code dttt} 的零厚度元素）的四边形。
 *
 * <p><b>坐标空间：方块局部坐标</b>（BER 的 pose 已经把原点平移到方块最小角），
 * 不是世界坐标。这些向量可以直接喂给 {@code RenderTrdmPis.emitQuad}，但<b>不能</b>
 * 拿去 {@code BlockPos.containing} / {@code level.getBrightness} 之类叫「世界位置」的接口：
 * 那样会落到世界原点附近的方块上，牌面会一直跟着那里（别的方块）的光照走。
 * 要世界位置，先加 {@code entity.getBlockPos()}。
 *
 * <p>取面方式与 {@code RenderTrdmPis2} 一致：零厚度元素只有 EAST/WEST 两个面有面积，
 * 取 WEST 面的 TL/TR/BR/BL 四角，应用元素自己的 −45° 旋转，再按方块朝向映射进去。
 * 结果按朝向缓存；资源重载时 {@link #invalidate()}。
 *
 * <p>面板宽高（单位：格）也在这里给出：{@code halfU * 2}、{@code halfV * 2}，
 * 与模型 {@code dttt} 面的 0.47862 × 0.34051 格一致。
 */
public record SignSurface(Vec3 centre, Vec3 uAxis, Vec3 vAxis, Vec3 normal, float halfU, float halfV) {

    /** 完整模型（含 dttt）在 assets 里的路径；BER 外壳也读这一份。 */
    public static final ResourceLocation MODEL = new ResourceLocation(Trdm.MOD_ID,
            "models/block/standing_info_board.json");
    public static final String ELEMENT = "dttt";

    private static final Map<Direction, SignSurface> CACHE = new EnumMap<>(Direction.class);

    /**
     * 取某个朝向的面板。{@code uAxis} 指向观众右手、{@code vAxis} 指向上、{@code normal} 朝观众。
     * 模型里找不到 {@code dttt} 时返回 {@code null}（BER 跳过面板，外壳照画）。
     */
    public static SignSurface of(final Direction facing) {
        if (CACHE.containsKey(facing)) {
            return CACHE.get(facing);
        }
        final SignSurface surface = build(facing);
        CACHE.put(facing, surface);
        return surface;
    }

    public static void invalidate() {
        CACHE.clear();
    }

    private static SignSurface build(final Direction facing) {
        final List<TrdmModel.RotElement> elements = TrdmModel.loadRotated(MODEL);
        TrdmModel.RotElement element = null;
        for (final TrdmModel.RotElement candidate : elements) {
            if (ELEMENT.equals(candidate.name())) {
                element = candidate;
                break;
            }
        }
        if (element == null) {
            return null;
        }

        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0D, 1D, 0D);
        final Vec3 right = up.cross(normal);
        final Vec3 xAxis = normal.scale(-1D);
        final Vec3 origin = new Vec3(0.5D, 0.5D, 0.5D);

        final Vec3[] model = TrdmModel.faceCorners(element, Direction.WEST);
        final Vec3[] world = new Vec3[4];
        for (int index = 0; index < 4; index++) {
            world[index] = map(element.rotate(model[index]), origin, xAxis, up, right);
        }

        final Vec3 uAxis = world[1].subtract(world[0]).normalize();
        final Vec3 vAxis = world[0].subtract(world[3]).normalize();
        Vec3 outward = uAxis.cross(vAxis).normalize();
        final Vec3 expected = mapVector(element.rotateVector(TrdmModel.faceNormal(Direction.WEST)),
                xAxis, up, right).normalize();
        if (outward.dot(expected) < 0D) {
            outward = outward.scale(-1D);
        }

        final Vec3 centre = world[0].add(world[2]).scale(0.5D);
        final float halfU = (float) (world[1].distanceTo(world[0]) / 2D);
        final float halfV = (float) (world[0].distanceTo(world[3]) / 2D);
        return new SignSurface(centre, uAxis, vAxis, outward, halfU, halfV);
    }

    /** 模型像素坐标 → 世界坐标：中心 (8,8,8) 映射到方块中心，1 像素 = 1/16 格。 */
    private static Vec3 map(final Vec3 point, final Vec3 origin, final Vec3 xAxis, final Vec3 yAxis,
                            final Vec3 zAxis) {
        return origin
                .add(xAxis.scale((point.x - 8D) / 16D))
                .add(yAxis.scale((point.y - 8D) / 16D))
                .add(zAxis.scale((point.z - 8D) / 16D));
    }

    private static Vec3 mapVector(final Vec3 vector, final Vec3 xAxis, final Vec3 yAxis, final Vec3 zAxis) {
        return xAxis.scale(vector.x).add(yAxis.scale(vector.y)).add(zAxis.scale(vector.z));
    }
}
