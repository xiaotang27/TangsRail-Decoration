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

/** 原版方块模型（{@code .json} 中的 {@code elements} / {@code faces}）的加载与绘制。 */
public final class TrdmModel {

    /** PIDS 本体：屏幕外壳、两侧挡板和短立杆。 */
    public static final ResourceLocation PIDS = new ResourceLocation(Trdm.MOD_ID, "models/block/pids_rv.json");
    /** 加长立杆：0~24 像素，1.5 格高。 */
    public static final ResourceLocation POLE_EXTENDED =
            new ResourceLocation(Trdm.MOD_ID, "models/block/rv_pids_pole_extended.json");
    /** 站外线路导向牌：吊牌和带 ±22.5° 旋转的斜撑。 */
    public static final ResourceLocation LINE_GUIDE_SIGN =
            new ResourceLocation(Trdm.MOD_ID, "models/block/line_guide_sign.json");
    /** 乘客咨询显示屏（样式 2）：换贴图的 PIS，两侧斜翼旋转 ±22.5°。 */
    public static final ResourceLocation PIDS2 =
            new ResourceLocation(Trdm.MOD_ID, "models/block/rv_pids_sil_1.json");

    /** 面：UV 为 0~16 方块纹理坐标，附带贴图。 */
    public record Face(ResourceLocation texture, float u1, float v1, float u2, float v2) {
    }

    /** 立方体：坐标为 0~16 方块像素，y 可超出该范围。 */
    public record Element(String name, float x1, float y1, float z1, float x2, float y2, float z2,
                          Map<Direction, Face> faces) {
    }

    /**
     * 带元素旋转的立方体，坐标语义同 {@link Element}；绕 {@code origin} 沿 {@code axis} 旋转 {@code angle} 度。
     * {@link #load} 只认 {@code from/to}，带旋转的模型须走 {@link #loadRotated}。
     * {@code rotated} 为 false 时旋转字段无效；{@code axis} 为 0/1/2（X/Y/Z）；
     * {@code angleX/Y/Z} 为 Blockbench 欧拉角分量，非全零时走欧拉角旋转，否则用单轴 {@code angle/axis}。
     */
    public record RotElement(String name, float x1, float y1, float z1, float x2, float y2, float z2,
                             boolean rotated, float angle, int axis, float angleX, float angleY, float angleZ,
                             float ox, float oy, float oz, Map<Direction, Face> faces) {

        public boolean euler() {
            return angleX != 0F || angleY != 0F || angleZ != 0F;
        }

        public Vec3 rotate(Vec3 point) {
            if (!rotated) {
                return point;
            }
            final Vec3 pivot = new Vec3(ox, oy, oz);
            return rotateVector(point.subtract(pivot)).add(pivot);
        }

        public Vec3 rotateVector(Vec3 vector) {
            if (!rotated) {
                return vector;
            }
            return euler() ? rotateEuler(vector, angleX, angleY, angleZ)
                    : TrdmModel.rotate(vector, angle, axis);
        }
    }

    private static final Map<ResourceLocation, List<Element>> CACHE = new HashMap<>();
    /** 旋转模型单独缓存，避免与普通模型缓存互相驱逐。 */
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

    /** 资源重载时清空缓存。 */
    public static synchronized void invalidate() {
        CACHE.clear();
        ROTATED_CACHE.clear();
    }

    /** 读取带元素旋转的模型（带缓存）。 */
    public static synchronized List<RotElement> loadRotated(ResourceLocation location) {
        final List<RotElement> cached = ROTATED_CACHE.get(location);
        if (cached != null) {
            return cached;
        }
        final List<RotElement> elements = readRotated(location);
        ROTATED_CACHE.put(location, elements);
        return elements;
    }

    private static List<RotElement> readRotated(ResourceLocation location) {
        try {
            final Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return List.of();
            }
            final Optional<Resource> resource = minecraft.getResourceManager().getResource(location);
            if (resource.isEmpty()) {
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
                            // Blockbench 欧拉角格式：{x, y, z, origin}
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
        } catch (Exception ignored) {
            return List.of();
        }
    }

    /** 解析 {@code faces}；贴图引用可带 {@code #}。 */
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
        } catch (Exception ignored) {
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

    /** 短贴图名补全为 {@code textures/<path>.png}；完整路径原样返回。 */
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

    /** 收集模型各面的贴图批次，跳过 {@code skipName} 指定的元素。 */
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

    /** 单个面的四个顶点：世界坐标，按 {@code facing} 旋转并缩放到格。 */
    public static Vec3[] corners(Element element, Direction face, Vec3 origin, Direction facing, float scale) {
        final float x1 = element.x1() * scale;
        final float y1 = element.y1() * scale;
        final float z1 = element.z1() * scale;
        final float x2 = element.x2() * scale;
        final float y2 = element.y2() * scale;
        final float z2 = element.z2() * scale;

        // 从面外看：左下、右下、右上、左上（原版顶点顺序）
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

    /** 按方块朝向旋转模型坐标并换算为格坐标。 */
    private static Vec3 rotate(float[] point, Direction facing) {
        // 屏幕在模型中朝 ±X，需按 facing 再转 90°；映射与 blockstates/pis.json 的 y 值一致。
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

    public static void emit(Matrix4f pose, VertexConsumer vertexConsumer, Vec3[] corners, Face face,
                            Vec3 outward, int light) {
        emit(pose, vertexConsumer, corners, face, outward, light, IGui.ARGB_WHITE);
    }

    /** 用指定 {@code argb} 着色（可染色灯的 color 贴图）。 */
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

    /** 六面明暗系数，与原版方块模型一致。 */
    private static final float ROT_SHADE_UP = 1.0F;
    private static final float ROT_SHADE_DOWN = 0.5F;
    private static final float ROT_SHADE_NORTH_SOUTH = 0.8F;
    private static final float ROT_SHADE_EAST_WEST = 0.6F;

    /**
     * 绘制带元素旋转的模型。
     * 映射：{@code world = origin + xAxis*((x-centerX)*scale) + yAxis*((y-centerY)*scale) + zAxis*((z-centerZ)*scale)}；
     * {@code origin} 为方块中心（世界坐标）。中心必须由调用方给出：导向牌 z 中心为 0，样式 2 的 x 中心为 8。
     * 每个元素先将 8 个角绕自身 {@code rotation} 旋转，再按旋转前的方位取面，法线也随旋转。
     * {@code xAxis/yAxis/zAxis} 为单位方向，{@code scale} 为像素到格的系数（通常 1/16），{@code skipNames} 为跳过的元素名。
     */
    public static void emitModel(Matrix4f pose, MultiBufferSource buffers, List<RotElement> elements,
                                 Vec3 origin, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis,
                                 float centerX, float centerY, float centerZ, float scale, int light,
                                 Set<String> skipNames) {
        // 灯箱外壳（PIDS、站名牌、导向牌）默认满亮自发光。
        emitModel(pose, buffers, elements, origin, xAxis, yAxis, zAxis,
                centerX, centerY, centerZ, scale, light, skipNames, 0xF000F0);
    }

    /** 指定外壳顶点的 {@code uv2}：信息牌跟随环境光，灯箱类传满亮 {@code 0xF000F0}。 */
    public static void emitModel(Matrix4f pose, MultiBufferSource buffers, List<RotElement> elements,
                                 Vec3 origin, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis,
                                 float centerX, float centerY, float centerZ, float scale, int light,
                                 Set<String> skipNames, int faceLight) {
        if (elements.isEmpty()) {
            return;
        }
        // 每张贴图复用一个 VertexConsumer。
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
                // 外壳靠 alpha=0 的黑色像素裁形，必须走 cutout；MTR 的 getLight() 是 beaconBeam，
                // 不裁透明像素也不写深度，会露出黑边并与其他面混叠。
                final VertexConsumer vertexConsumer = consumers.computeIfAbsent(face.texture(),
                        texture -> buffers.getBuffer(RenderType.entityCutout(texture)));
                emitRotatedQuad(pose, vertexConsumer, corners, face,
                        mapDirection(rotatedNormal, xAxis, yAxis, zAxis), 1.0F, faceLight);
            }
        }
    }

    /**
     * 面在模型空间里的四角，顺序为左上、右上、右下、左下（UV 原点在左上，u 向右、v 向下）。
     * {@code RenderTrdmPis2} 用它按 {@code screen} 元素的大面构造动态画面四边形。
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

    /** 面在模型空间里的朝外法线，供 {@code RenderTrdmPis2} 判断朝向。 */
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

    /** 绕 axis（0=X、1=Y、2=Z）按右手定则旋转 angle 度，与原版方块模型一致。 */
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

    /** Blockbench 欧拉角：依次绕 X、Y、Z 右手旋转，与导出预览一致。 */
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

    private static Vec3 mapPoint(Vec3 point, Vec3 origin, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis,
                                 float centerX, float centerY, float centerZ, float scale) {
        return origin
                .add(xAxis.scale((point.x - centerX) * scale))
                .add(yAxis.scale((point.y - centerY) * scale))
                .add(zAxis.scale((point.z - centerZ) * scale));
    }

    private static Vec3 mapDirection(Vec3 direction, Vec3 xAxis, Vec3 yAxis, Vec3 zAxis) {
        return xAxis.scale(direction.x).add(yAxis.scale(direction.y)).add(zAxis.scale(direction.z)).normalize();
    }

    /** 绘制带 UV 与明暗的四边形；旋转后绕向可能反转，按法线决定是否倒序顶点。 */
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

    private static int shadeColor(float factor) {
        final int value = Math.max(0, Math.min(255, Math.round(255F * factor)));
        return 0xFF000000 | (value << 16) | (value << 8) | value;
    }
}
