package top.xiaotang27.trdm.render;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.data.IGui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.Trdm;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 极简的「原版方块模型」（{@code .json} 里的 elements / faces）加载与绘制。
 * <p>
 */
public final class TrdmModel {

    /** PIDS 本体（屏幕外壳 + 两侧挡板 + 短立杆）。 */
    public static final ResourceLocation PIDS = new ResourceLocation(Trdm.MOD_ID, "models/block/pids_rv.json");
    /** 加长立杆（0~24 像素，1.5 格高）。 */
    public static final ResourceLocation POLE_EXTENDED =
            new ResourceLocation(Trdm.MOD_ID, "models/block/rv_pids_pole_extended.json");
    /** 站外线路导向牌：吊牌 + 斜撑，斜撑元素带 ±22.5° 的 rotation。 */
    public static final ResourceLocation LINE_GUIDE_SIGN =
            new ResourceLocation(Trdm.MOD_ID, "models/block/line_guide_sign.json");
    /** 乘客咨询显示屏（样式 2）：PIS 的换贴图版，两侧斜翼带 ±22.5° 的 rotation。 */
    public static final ResourceLocation PIDS2 =
            new ResourceLocation(Trdm.MOD_ID, "models/block/rv_pids_sil_1.json");

    /** 一个面：UV（0~16 方块纹理坐标）+ 贴图。 */
    public record Face(ResourceLocation texture, float u1, float v1, float u2, float v2) {
    }

    /** 一个立方体：坐标是 0~16 的方块像素（y 可以超出 0..16）。 */
    public record Element(String name, float x1, float y1, float z1, float x2, float y2, float z2,
                          Map<Direction, Face> faces) {
    }

    /**
     * 带元素旋转的立方体：坐标语义同 {@link Element}，另外记一份
     * {@code rotation{angle, axis, origin}} —— 绕 {@code (ox, oy, oz)} 沿 axis 转 angle 度。
     * <p>
     * 两个新模型（导向牌的斜撑、样式 2 的斜翼）都有 ±22.5° 的元素旋转，
     * 而 {@link #load} 只认 {@code from/to}（它服务的 PIDS / 灯管模型没有旋转），
     * 硬套会把斜撑画成直的，所以另开一条读取路径。
     *
     * @param rotated 模型里有没有写 {@code rotation}（没有时 angle/axis/origin 无意义）
     * @param axis    0 = X、1 = Y、2 = Z
     * @param angleX  欧拉角格式（Blockbench 通用格式导出的 {@code rotation{x,y,z}}）的 X 分量；
     *                单轴格式时三个欧拉角全 0，旋转走 angle/axis
     * @param angleY  欧拉角 Y 分量
     * @param angleZ  欧拉角 Z 分量
     */
    public record RotElement(String name, float x1, float y1, float z1, float x2, float y2, float z2,
                             boolean rotated, float angle, int axis, float angleX, float angleY, float angleZ,
                             float ox, float oy, float oz, Map<Direction, Face> faces) {

        /** 欧拉角格式：三个分量只要有一个非零就走 {@link #rotateEuler}。 */
        public boolean euler() {
            return angleX != 0F || angleY != 0F || angleZ != 0F;
        }

        /** 模型空间里绕 pivot 施加本元素的旋转（单轴或欧拉角）。 */
        public Vec3 rotate(Vec3 point) {
            if (!rotated) {
                return point;
            }
            final Vec3 pivot = new Vec3(ox, oy, oz);
            return rotateVector(point.subtract(pivot)).add(pivot);
        }

        /** 只旋转向量（法线用），不带 pivot 平移。 */
        public Vec3 rotateVector(Vec3 vector) {
            if (!rotated) {
                return vector;
            }
            return euler() ? rotateEuler(vector, angleX, angleY, angleZ)
                    : TrdmModel.rotate(vector, angle, axis);
        }
    }

    private static final Map<ResourceLocation, List<Element>> CACHE = new HashMap<>();
    /** 带旋转版本单独一份缓存：两种读取结果的类型不同，混在一起就得每帧互相清缓存。 */
    private static final Map<ResourceLocation, List<RotElement>> ROTATED_CACHE = new HashMap<>();

    private TrdmModel() {
    }

    public static synchronized List<Element> load(ResourceLocation location) {
        final List<Element> cached = CACHE.get(location);
        if (cached != null) {
            return cached;
        }
        final List<Element> elements = read(location);
        CACHE.put(location, elements);
        return elements;
    }

    /** 资源包换了之后清缓存。 */
    public static synchronized void invalidate() {
        CACHE.clear();
        ROTATED_CACHE.clear();
    }

    /**
     * 读带元素旋转的模型（缓存版，语义同 {@link #load}）。
     */
    public static synchronized List<RotElement> loadRotated(ResourceLocation location) {
        final List<RotElement> cached = ROTATED_CACHE.get(location);
        if (cached != null) {
            return cached;
        }
        final List<RotElement> elements = readRotated(location);
        ROTATED_CACHE.put(location, elements);
        return elements;
    }

    /**
     * 读 {@code elements[]}，额外解析 {@code rotation}。
     * <p>
     * 没有和 {@link #read} 合并：那个方法的 Element 里没有旋转字段，硬塞进去会改到
     * RenderTrdmPis / TrdmLightRenderer 正在用的数据结构（PLAN §2.4 明确不让动）。
     */
    private static List<RotElement> readRotated(ResourceLocation location) {
        try {
            final Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return List.of();
            }
            final Optional<Resource> resource = minecraft.getResourceManager().getResource(location);
            if (resource.isEmpty()) {
                Trdm.LOGGER.warn("[model] missing {}", location);
                return List.of();
            }
            try (InputStreamReader reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
                final JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                final Map<String, ResourceLocation> textures = new HashMap<>();
                if (root.has("textures")) {
                    for (final Map.Entry<String, JsonElement> entry : root.getAsJsonObject("textures").entrySet()) {
                        final String value = entry.getValue().getAsString();
                        if (!value.startsWith("#")) {
                            textures.put(entry.getKey(), texture(value));
                        }
                    }
                }
                final List<RotElement> elements = new ArrayList<>();
                if (!root.has("elements")) {
                    return elements;
                }
                for (final JsonElement elementJson : root.getAsJsonArray("elements")) {
                    final JsonObject element = elementJson.getAsJsonObject();
                    final float[] from = readVec(element.getAsJsonArray("from"));
                    final float[] to = readVec(element.getAsJsonArray("to"));
                    final String name = element.has("name") ? element.get("name").getAsString() : "";
                    boolean rotated = false;
                    float angle = 0F;
                    int axis = 1;
                    float angleX = 0F;
                    float angleY = 0F;
                    float angleZ = 0F;
                    float originX = 0F;
                    float originY = 0F;
                    float originZ = 0F;
                    if (element.has("rotation")) {
                        final JsonObject rotation = element.getAsJsonObject("rotation");
                        rotated = true;
                        if (rotation.has("angle")) {
                            // 原版单轴格式：{angle, axis, origin}
                            angle = rotation.get("angle").getAsFloat();
                            axis = axisIndex(rotation.has("axis") ? rotation.get("axis").getAsString() : "y");
                        } else {
                            // Blockbench 通用格式（format_version 26.x）：{x, y, z, origin} 欧拉角
                            angleX = rotation.has("x") ? rotation.get("x").getAsFloat() : 0F;
                            angleY = rotation.has("y") ? rotation.get("y").getAsFloat() : 0F;
                            angleZ = rotation.has("z") ? rotation.get("z").getAsFloat() : 0F;
                        }
                        if (rotation.has("origin")) {
                            final float[] pivot = readVec(rotation.getAsJsonArray("origin"));
                            originX = pivot[0];
                            originY = pivot[1];
                            originZ = pivot[2];
                        }
                    }
                    elements.add(new RotElement(name, from[0], from[1], from[2], to[0], to[1], to[2],
                            rotated, angle, axis, angleX, angleY, angleZ,
                            originX, originY, originZ, readFaces(element, textures)));
                }
                return elements;
            }
        } catch (Exception e) {
            Trdm.LOGGER.warn("[model] failed to read {}: {}", location, e.toString());
            return List.of();
        }
    }

    /** 解析一个元素的 {@code faces{}}，贴图按 {@code textures{}} 里的名字（带 # 的引用）解析。 */
    private static Map<Direction, Face> readFaces(JsonObject element, Map<String, ResourceLocation> textures) {
        final Map<Direction, Face> faces = new HashMap<>();
        if (!element.has("faces")) {
            return faces;
        }
        for (final Map.Entry<String, JsonElement> faceEntry : element.getAsJsonObject("faces").entrySet()) {
            final Direction direction = byName(faceEntry.getKey());
            if (direction == null || !faceEntry.getValue().isJsonObject()) {
                continue;
            }
            final JsonObject face = faceEntry.getValue().getAsJsonObject();
            final String textureRef = face.has("texture") ? face.get("texture").getAsString() : "";
            final ResourceLocation textureValue = textures.get(
                    textureRef.startsWith("#") ? textureRef.substring(1) : textureRef);
            if (textureValue == null) {
                continue;
            }
            final float[] uv = face.has("uv") ? readVec(face.getAsJsonArray("uv"))
                    : new float[]{0F, 0F, 16F, 16F};
            faces.put(direction, new Face(textureValue, uv[0], uv[1], uv[2], uv[3]));
        }
        return faces;
    }

    /** 模型里的轴名是小写字符串（{@code "x"} / {@code "y"} / {@code "z"}）。 */
    private static int axisIndex(String axis) {
        return switch (axis.toLowerCase(Locale.ROOT)) {
            case "x" -> 0;
            case "z" -> 2;
            default -> 1;
        };
    }

    private static List<Element> read(ResourceLocation location) {
        try {
            final Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return List.of();
            }
            final Optional<Resource> resource = minecraft.getResourceManager().getResource(location);
            if (resource.isEmpty()) {
                Trdm.LOGGER.warn("[model] missing {}", location);
                return List.of();
            }
            try (InputStreamReader reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
                final JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                final Map<String, ResourceLocation> textures = new HashMap<>();
                if (root.has("textures")) {
                    for (final Map.Entry<String, JsonElement> entry : root.getAsJsonObject("textures").entrySet()) {
                        final String value = entry.getValue().getAsString();
                        if (!value.startsWith("#")) {
                            textures.put(entry.getKey(), texture(value));
                        }
                    }
                }
                final List<Element> elements = new ArrayList<>();
                if (!root.has("elements")) {
                    return elements;
                }
                for (final JsonElement elementJson : root.getAsJsonArray("elements")) {
                    final JsonObject element = elementJson.getAsJsonObject();
                    final float[] from = readVec(element.getAsJsonArray("from"));
                    final float[] to = readVec(element.getAsJsonArray("to"));
                    final String name = element.has("name") ? element.get("name").getAsString() : "";
                    final Map<Direction, Face> faces = new HashMap<>();
                    if (element.has("faces")) {
                        for (final Map.Entry<String, JsonElement> faceEntry : element.getAsJsonObject("faces").entrySet()) {
                            final Direction direction = byName(faceEntry.getKey());
                            if (direction == null || !faceEntry.getValue().isJsonObject()) {
                                continue;
                            }
                            final JsonObject face = faceEntry.getValue().getAsJsonObject();
                            final String textureRef = face.has("texture") ? face.get("texture").getAsString() : "";
                            final ResourceLocation texture = textures.get(
                                    textureRef.startsWith("#") ? textureRef.substring(1) : textureRef);
                            if (texture == null) {
                                continue;
                            }
                            final float[] uv = face.has("uv") ? readVec(face.getAsJsonArray("uv"))
                                    : new float[]{0F, 0F, 16F, 16F};
                            faces.put(direction, new Face(texture, uv[0], uv[1], uv[2], uv[3]));
                        }
                    }
                    elements.add(new Element(name, from[0], from[1], from[2], to[0], to[1], to[2], faces));
                }
                return elements;
            }
        } catch (Exception e) {
            Trdm.LOGGER.warn("[model] failed to read {}: {}", location, e.toString());
            return List.of();
        }
    }

    private static float[] readVec(JsonElement element) {
        final float[] values = new float[Math.min(4, element.getAsJsonArray().size())];
        for (int index = 0; index < values.length; index++) {
            values[index] = element.getAsJsonArray().get(index).getAsFloat();
        }
        return values;
    }

    /**
     * 模型里写的是 {@code mtr:block/metal} 这种「短名」，贴图实际路径是
     * {@code mtr:textures/block/metal.png}；已经是完整路径的原样返回。
     */
    private static ResourceLocation texture(String value) {
        final ResourceLocation raw = new ResourceLocation(value);
        final String path = raw.getPath();
        if (path.startsWith("textures/") || path.endsWith(".png")) {
            return raw;
        }
        return new ResourceLocation(raw.getNamespace(), "textures/" + path + ".png");
    }

    private static Direction byName(String name) {
        for (final Direction direction : Direction.values()) {
            if (direction.getSerializedName().equals(name)) {
                return direction;
            }
        }
        return null;
    }

    /**
     * 画一整个模型。
     * @param origin  方块原点（世界坐标，方块最小角）
     */
    public static void render(PoseStack matrices, List<Element> elements, Vec3 origin, Direction facing,
                              String skipName, float scale, int light, Map<ResourceLocation, List<Face>> out) {
        for (final Element element : elements) {
            if (skipName != null && skipName.equals(element.name())) {
                continue;
            }
            for (final Map.Entry<Direction, Face> entry : element.faces().entrySet()) {
                out.computeIfAbsent(entry.getValue().texture(), ignored -> new ArrayList<>())
                        .add(entry.getValue());
            }
        }
    }

    /** 单个面的四个顶点（世界坐标，已按 facing 旋转、按 1/16 缩放到格）。 */
    public static Vec3[] corners(Element element, Direction face, Vec3 origin, Direction facing, float scale) {
        final float x1 = element.x1() * scale;
        final float y1 = element.y1() * scale;
        final float z1 = element.z1() * scale;
        final float x2 = element.x2() * scale;
        final float y2 = element.y2() * scale;
        final float z2 = element.z2() * scale;

        // 原版模型的顶点顺序（从外面看：左下、右下、右上、左上）
        final float[][] order = switch (face) {
            case NORTH -> new float[][]{{x2, y2, z1}, {x1, y2, z1}, {x1, y1, z1}, {x2, y1, z1}};
            case SOUTH -> new float[][]{{x1, y2, z2}, {x2, y2, z2}, {x2, y1, z2}, {x1, y1, z2}};
            case WEST -> new float[][]{{x1, y2, z1}, {x1, y2, z2}, {x1, y1, z2}, {x1, y1, z1}};
            case EAST -> new float[][]{{x2, y2, z2}, {x2, y2, z1}, {x2, y1, z1}, {x2, y1, z2}};
            case UP -> new float[][]{{x1, y2, z1}, {x1, y2, z2}, {x2, y2, z2}, {x2, y2, z1}};
            case DOWN -> new float[][]{{x1, y1, z2}, {x1, y1, z1}, {x2, y1, z1}, {x2, y1, z2}};
        };

        final Vec3[] result = new Vec3[4];
        for (int index = 0; index < 4; index++) {
            result[index] = rotate(order[index], facing).add(origin);
        }
        return result;
    }

    /**
     * 把「模型坐标」按方块 facing 旋转到世界方向。
     * <p>
     */
    private static Vec3 rotate(float[] point, Direction facing) {
        // 屏幕在模型里朝 ±X，为了让屏幕朝着方块 facing（也就是放下去时朝着玩家），
        // 整体再转 90°：facing=north → y 90（和 blockstates/pis.json 里的 y 值一一对应）
        final float degrees = switch (facing) {
            case NORTH -> 90F;
            case EAST -> 180F;
            case SOUTH -> 270F;
            case WEST -> 0F;
            default -> 90F;
        };
        final float radians = (float) Math.toRadians(degrees);
        final float cos = (float) Math.cos(radians);
        final float sin = (float) Math.sin(radians);
        final float dx = point[0] - 8F;
        final float dz = point[2] - 8F;
        final float rx = dx * cos - dz * sin;
        final float rz = dx * sin + dz * cos;
        return new Vec3((rx + 8F) / 16F, point[1] / 16F, (rz + 8F) / 16F);
    }

    /** 画一个带 UV 的面（UV 用 0~16 的方块纹理坐标），颜色纯白。 */
    public static void emit(Matrix4f pose, VertexConsumer vertexConsumer, Vec3[] corners, Face face,
                            Vec3 outward, int light) {
        emit(pose, vertexConsumer, corners, face, outward, light, IGui.ARGB_WHITE);
    }

    /** 画一个带 UV 的面；{@code argb} 用来给可染色灯的 color 贴图着色。 */
    public static void emit(Matrix4f pose, VertexConsumer vertexConsumer, Vec3[] corners, Face face,
                            Vec3 outward, int light, int argb) {
        final float[] us = {face.u2() / 16F, face.u1() / 16F, face.u1() / 16F, face.u2() / 16F};
        final float[] vs = {face.v1() / 16F, face.v1() / 16F, face.v2() / 16F, face.v2() / 16F};
        final Vec3 ab = corners[1].subtract(corners[0]);
        final Vec3 ac = corners[2].subtract(corners[0]);
        final Vec3 cross = new Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x);
        final boolean reversed = cross.dot(outward) < 0;
        for (int index = 0; index < 4; index++) {
            final int actual = reversed ? 3 - index : index;
            final Vec3 corner = corners[actual];
            vertexConsumer.vertex(pose, (float) corner.x, (float) corner.y, (float) corner.z)
                    .color(argb)
                    .uv(us[actual], vs[actual])
                    .overlayCoords(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal((float) outward.x, (float) outward.y, (float) outward.z)
                    .endVertex();
        }
    }

    // ===== 带旋转的模型：站外线路导向牌 / 乘客咨询显示屏（样式 2）=====

    /** 六面明暗，和原版方块模型一致：上 1.0 / 下 0.5 / 南北 0.8 / 东西 0.6。 */
    private static final float ROT_SHADE_UP = 1.0F;
    private static final float ROT_SHADE_DOWN = 0.5F;
    private static final float ROT_SHADE_NORTH_SOUTH = 0.8F;
    private static final float ROT_SHADE_EAST_WEST = 0.6F;

    /**
     * 画一整个带元素旋转的模型。
     * <p>
     * 模型点映射规则：{@code world = origin + xAxis*((x-centerX)*scale) + yAxis*((y-centerY)*scale)
     * + zAxis*((z-centerZ)*scale)}。
     * <b>中心要传进来</b>：两家的模型中心不在同一处（导向牌 z 中心是 0，样式 2 的 x 中心是 8），
     * 写死 8 会把其中一家整体挪偏半格。
     * <p>
     * 每个元素先把 8 个角绕自己的 {@code rotation} 转一遍，再按<b>旋转前</b>的方位取 6 个面
     * （north = z 最小、south = z 最大、west = x 最小、east = x 最大、up / down 同理），
     * 面法线也跟着转 —— 斜撑、斜翼才不会画成直的。
     *
     * @param origin   方块中心（世界坐标）
     * @param xAxis   模型 +X 映射到的世界方向（单位向量）
     * @param yAxis   模型 +Y 映射到的世界方向
     * @param zAxis   模型 +Z 映射到的世界方向
     * @param centerX 模型空间的映射中心（像素）
     * @param scale   像素 → 格（一般 1/16）
     * @param skipNames 这些名字的元素不画（比如双面屏的第二份要跳过吊杆）
     */
    public static void emitModel(Matrix4f pose, MultiBufferSource buffers, List<RotElement> elements,
                                 Vec3 origin, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis,
                                 float centerX, float centerY, float centerZ, float scale, int light,
                                 Set<String> skipNames) {
        // 历史行为：灯箱类外壳自发光（PIDS / 站名牌 / 导向牌都靠这个）
        emitModel(pose, buffers, elements, origin, xAxis, yAxis, zAxis,
                centerX, centerY, centerZ, scale, light, skipNames, 0xF000F0);
    }

    /**
     * 同上，但可以指定外壳顶点的 {@code uv2}：信息牌这类要跟随环境光的方块传世界光照，
     * 灯箱类继续用满亮 {@code 0xF000F0}。
     */
    public static void emitModel(Matrix4f pose, MultiBufferSource buffers, List<RotElement> elements,
                                 Vec3 origin, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis,
                                 float centerX, float centerY, float centerZ, float scale, int light,
                                 Set<String> skipNames, int faceLight) {
        if (elements.isEmpty()) {
            return;
        }
        // 同一张贴图只取一次 VertexConsumer（和 RenderTrdmPis.emitModelFace 的做法一致）
        final Map<ResourceLocation, VertexConsumer> consumers = new HashMap<>();
        for (final RotElement element : elements) {
            if (skipNames != null && skipNames.contains(element.name())) {
                continue;
            }
            if (element.faces().isEmpty()) {
                continue;
            }
            for (final Direction direction : Direction.values()) {
                final Face face = element.faces().get(direction);
                if (face == null || face.texture() == null) {
                    continue;
                }
                final Vec3[] modelCorners = faceCorners(element, direction);
                final Vec3[] corners = new Vec3[4];
                for (int index = 0; index < 4; index++) {
                    final Vec3 rotated = element.rotate(modelCorners[index]);
                    corners[index] = mapPoint(rotated, origin, xAxis, yAxis, zAxis,
                            centerX, centerY, centerZ, scale);
                }
                final Vec3 rotatedNormal = element.rotateVector(faceNormal(direction));
                // 外壳贴图是用 alpha=0（RGB 纯黑）的像素「裁」出板形的，必须用 cutout 层：
                // MTR 的 getLight() 是 RenderType.beaconBeam，不裁透明像素、也不写深度，
                // 那些裁边会被画成实心黑块（侧壳上的黑边），还会和别的面混在一起。
                final VertexConsumer vertexConsumer = consumers.computeIfAbsent(face.texture(),
                        texture -> buffers.getBuffer(RenderType.entityCutout(texture)));
                emitRotatedQuad(pose, vertexConsumer, corners, face,
                        mapDirection(rotatedNormal, xAxis, yAxis, zAxis), 1.0F, faceLight);
            }
        }
    }

    /**
     * 一个面在模型空间里的四个角，顺序是左上 / 右上 / 右下 / 左下 ——
     * 贴图的 {@code u1,v1} 就在左上，往右 u 增大、往下 v 增大（原版的 UV 约定）。
     * <p>
     * 公开给 {@code RenderTrdmPis2} 用：它按模型里 {@code screen} 元素的大面算动态画面四边形。
     */
    public static Vec3[] faceCorners(RotElement element, Direction direction) {
        final double x1 = element.x1();
        final double y1 = element.y1();
        final double z1 = element.z1();
        final double x2 = element.x2();
        final double y2 = element.y2();
        final double z2 = element.z2();
        return switch (direction) {
            case SOUTH -> new Vec3[]{new Vec3(x1, y2, z2), new Vec3(x2, y2, z2),
                    new Vec3(x2, y1, z2), new Vec3(x1, y1, z2)};
            case NORTH -> new Vec3[]{new Vec3(x2, y2, z1), new Vec3(x1, y2, z1),
                    new Vec3(x1, y1, z1), new Vec3(x2, y1, z1)};
            case EAST -> new Vec3[]{new Vec3(x2, y2, z2), new Vec3(x2, y2, z1),
                    new Vec3(x2, y1, z1), new Vec3(x2, y1, z2)};
            case WEST -> new Vec3[]{new Vec3(x1, y2, z1), new Vec3(x1, y2, z2),
                    new Vec3(x1, y1, z2), new Vec3(x1, y1, z1)};
            case UP -> new Vec3[]{new Vec3(x1, y2, z1), new Vec3(x2, y2, z1),
                    new Vec3(x2, y2, z2), new Vec3(x1, y2, z2)};
            case DOWN -> new Vec3[]{new Vec3(x1, y1, z2), new Vec3(x2, y1, z2),
                    new Vec3(x2, y1, z1), new Vec3(x1, y1, z1)};
        };
    }

    /** 面在模型空间里的朝外法线（公开给 {@code RenderTrdmPis2} 判断哪一面朝观众）。 */
    public static Vec3 faceNormal(Direction direction) {
        return switch (direction) {
            case SOUTH -> new Vec3(0, 0, 1);
            case NORTH -> new Vec3(0, 0, -1);
            case EAST -> new Vec3(1, 0, 0);
            case WEST -> new Vec3(-1, 0, 0);
            case UP -> new Vec3(0, 1, 0);
            case DOWN -> new Vec3(0, -1, 0);
        };
    }

    private static float shadeOf(Direction direction) {
        return switch (direction) {
            case UP -> ROT_SHADE_UP;
            case DOWN -> ROT_SHADE_DOWN;
            case NORTH, SOUTH -> ROT_SHADE_NORTH_SOUTH;
            case EAST, WEST -> ROT_SHADE_EAST_WEST;
        };
    }

    /**
     * 绕原点沿 axis（0 = X、1 = Y、2 = Z）转 {@code angle} 度。
     * <p>
     * 用右手定则（和 JOML 的 {@code Matrix3f#rotation} 同一个方向），也就是原版方块模型
     * {@code rotation} 的实现方式。
     */
    private static Vec3 rotate(Vec3 vector, float angle, int axis) {
        if (angle == 0F) {
            return vector;
        }
        final double radians = Math.toRadians(angle);
        final double cos = Math.cos(radians);
        final double sin = Math.sin(radians);
        return switch (axis) {
            case 0 -> new Vec3(vector.x,
                    vector.y * cos - vector.z * sin,
                    vector.y * sin + vector.z * cos);
            case 2 -> new Vec3(vector.x * cos - vector.y * sin,
                    vector.x * sin + vector.y * cos,
                    vector.z);
            default -> new Vec3(vector.x * cos + vector.z * sin,
                    vector.y,
                    -vector.x * sin + vector.z * cos);
        };
    }

    /**
     * Blockbench 通用格式的欧拉角旋转：先绕 X、再绕 Y、最后绕 Z（各自右手定则），
     * 和 Blockbench 预览里 {@code rotation{x,y,z}} 的语义一致。
     * 本项目的模型只出现「x=±180 配 z=±157.5/±180」这类组合，该顺序与导出预览吻合。
     */
    private static Vec3 rotateEuler(Vec3 vector, float angleX, float angleY, float angleZ) {
        Vec3 result = vector;
        if (angleX != 0F) {
            result = rotate(result, angleX, 0);
        }
        if (angleY != 0F) {
            result = rotate(result, angleY, 1);
        }
        if (angleZ != 0F) {
            result = rotate(result, angleZ, 2);
        }
        return result;
    }

    /** 模型空间点 → 世界坐标（中心可指定，见 {@link #emitModel} 的说明）。 */
    private static Vec3 mapPoint(Vec3 point, Vec3 origin, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis,
                                 float centerX, float centerY, float centerZ, float scale) {
        return origin
                .add(xAxis.scale((point.x - centerX) * scale))
                .add(yAxis.scale((point.y - centerY) * scale))
                .add(zAxis.scale((point.z - centerZ) * scale));
    }

    /** 模型空间方向 → 世界方向（只换基底、不平移，单位化后再当法线用）。 */
    private static Vec3 mapDirection(Vec3 direction, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis) {
        return xAxis.scale(direction.x).add(yAxis.scale(direction.y)).add(zAxis.scale(direction.z)).normalize();
    }

    /** 一个带 UV / 明暗的面；顶点顺序按法线判一次，反了就倒过来（旋转后的元素绕向会变）。 */
    private static void emitRotatedQuad(Matrix4f pose, VertexConsumer vertexConsumer, Vec3[] corners, Face face,
                                        Vec3 outward, float shade, int light) {
        final float[] us = {face.u1() / 16F, face.u2() / 16F, face.u2() / 16F, face.u1() / 16F};
        final float[] vs = {face.v1() / 16F, face.v1() / 16F, face.v2() / 16F, face.v2() / 16F};
        final Vec3 ab = corners[1].subtract(corners[0]);
        final Vec3 ac = corners[2].subtract(corners[0]);
        final Vec3 cross = new Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x);
        final boolean reversed = cross.dot(outward) < 0;
        final int argb = shadeColor(shade);
        for (int index = 0; index < 4; index++) {
            final int actual = reversed ? 3 - index : index;
            final Vec3 corner = corners[actual];
            vertexConsumer.vertex(pose, (float) corner.x, (float) corner.y, (float) corner.z)
                    .color(argb)
                    .uv(us[actual], vs[actual])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal((float) outward.x, (float) outward.y, (float) outward.z)
                    .endVertex();
        }
    }

    /** 明暗系数 → 顶点色（和 RenderTrdmPis.shade 同一套算法）。 */
    private static int shadeColor(float factor) {
        final int value = Math.max(0, Math.min(255, Math.round(255F * factor)));
        return 0xFF000000 | (value << 16) | (value << 8) | value;
    }
}
