package top.xiaotang27.trdm.board;

import com.google.gson.JsonObject;

/**
 * 信息牌文档元素：文本 / 矩形（含退化的线）/ 贴图。
 * 字段直接可改（编辑器赋值后整份序列化做撤销快照），因此不做不可变拷贝。
 * 文档里 {@code elements} 的数组顺序 = 图层顺序，靠后的在上。
 */
public sealed abstract class SignElement permits SignElement.Text, SignElement.Rect, SignElement.Image, SignElement.Shape, SignElement.Badge {

    // ===== 上限（主规划 §4.3）=====
    public static final int MAX_ELEMENTS = 32;
    public static final float MIN_X = -8F;
    public static final float MAX_X = 98F;
    public static final float MIN_Y = -8F;
    public static final float MAX_Y = 72F;
    public static final float MIN_BOX = 2F;
    public static final float MAX_BOX_X = 106F;
    public static final float MAX_BOX_Y = 80F;
    public static final int MAX_TEXT_CHARS = 512;
    public static final int MAX_TEXT_LINES = 8;
    public static final int MIN_SIZE = 1;
    public static final int MAX_SIZE = 4;
    public static final int MAX_LINE_GAP = 8;
    public static final int MAX_RADIUS = 8;
    public static final int MAX_STROKE_WIDTH = 4;
    public static final int MAX_RING_WIDTH = 8;
    public static final int MAX_SRC_CHARS = 128;
    public static final int MAX_SRC_EXTENT = 8192;
    public static final int MAX_SRC_SIZE = 4096;

    public String id = "";
    public float x;
    public float y;
    public float w;
    public float h;
    /** 绕元素中心的旋转角（度，正数顺时针）。 */
    public float rotation;
    /** 锁定：不能拖动 / 缩放 / 方向键微调，属性与删除仍可用。 */
    public boolean locked;
    /** 组 id；同组的元素在编辑器里一起选中、一起移动。 */
    public String group = "";

    protected SignElement(final String id, final float x, final float y, final float w, final float h) {
        this.id = id == null ? "" : id;
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
    }

    /**
     * 字号档位 → 实际字形缩放。
     * 旧版 1 档（8px 字身）现在对应 3 档；1/2 档给更小的字，4 档给 1.5 倍标题。
     * 选 0.5 / 2⁄3 / 1 / 1.5 是为了 6× 烘焙时每档都是整数 texel/字体像素（3/4/6/9）。
     */
    public static float fontScale(final int size) {
        return switch (size) {
            case 1 -> 0.5F;
            case 2 -> 2F / 3F;
            case 3 -> 1F;
            default -> 1.5F;
        };
    }

    public abstract Type type();

    /** 写入 JSON（含 type / id / 几何）。 */
    public abstract JsonObject write();

    /** 数值 clamp 到合法区间（子类补自己的字段）。 */
    public abstract void clamp();

    /** 点是否落在元素内（已考虑绕中心的旋转）。 */
    public boolean contains(final float px, final float py) {
        final float lx = localX(px, py);
        final float ly = localY(px, py);
        return lx >= x && lx <= x + w && ly >= y && ly <= y + h;
    }

    /** 世界/画布点 → 元素未旋转时的坐标（绕元素中心反旋）。 */
    public float localX(final float px, final float py) {
        if (rotation == 0F) {
            return px;
        }
        final float cx = x + w / 2F;
        final float cy = y + h / 2F;
        final double rad = Math.toRadians(-rotation);
        final float dx = px - cx;
        final float dy = py - cy;
        return (float) (cx + dx * Math.cos(rad) - dy * Math.sin(rad));
    }

    public float localY(final float px, final float py) {
        if (rotation == 0F) {
            return py;
        }
        final float cx = x + w / 2F;
        final float cy = y + h / 2F;
        final double rad = Math.toRadians(-rotation);
        final float dx = px - cx;
        final float dy = py - cy;
        return (float) (cy + dx * Math.sin(rad) + dy * Math.cos(rad));
    }

    /**
     * 几何 clamp：坐标不出 [-8,98]×[-8,72]，尺寸不小于 2。
     * 线是宽或高 ≤1 的退化矩形，必须在抬到最小值**之前**用原始值判定，否则线会被 clamp 撑成 2 粗。
     */
    public void clampGeometry() {
        rotation = ((rotation % 360F) + 540F) % 360F - 180F;
        if (group == null || group.length() > 24) {
            group = group == null ? "" : group.substring(0, 24);
        }
        final boolean thin = w <= 1F || h <= 1F;
        x = clamp(x, MIN_X, MAX_X);
        y = clamp(y, MIN_Y, MAX_Y);
        if (thin) {
            w = clamp(w, 0F, MAX_BOX_X);
            h = clamp(h, 0F, MAX_BOX_Y);
        } else {
            w = clamp(w, MIN_BOX, MAX_BOX_X);
            h = clamp(h, MIN_BOX, MAX_BOX_Y);
        }
    }

    /**
     * 不用 {@code Mth.clamp}：数据层要保持纯 Java，才能离线单测
     * （同 build.gradle 里 fare 包的约定，MC 类不进测试 classpath）。
     */
    protected static float clamp(final float value, final float min, final float max) {
        return value < min ? min : Math.min(value, max);
    }

    protected static int clamp(final int value, final int min, final int max) {
        return value < min ? min : Math.min(value, max);
    }

    /** 线＝宽或高 ≤1 的退化矩形（主规划 §4.2），v1 不单开类型。 */
    public boolean isLine() {
        return this instanceof Rect && (w <= 1F || h <= 1F);
    }

    protected JsonObject writeCommon(final String type) {
        final JsonObject json = new JsonObject();
        json.addProperty("type", type);
        json.addProperty("id", id);
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("w", w);
        json.addProperty("h", h);
        if (rotation != 0F) {
            json.addProperty("rotation", rotation);
        }
        if (locked) {
            json.addProperty("locked", true);
        }
        if (group != null && !group.isEmpty()) {
            json.addProperty("group", group);
        }
        return json;
    }

    protected static float readFloat(final JsonObject json, final String key, final float def) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsFloat() : def;
    }

    protected static int readInt(final JsonObject json, final String key, final int def) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsInt() : def;
    }

    protected static String readString(final JsonObject json, final String key, final String def) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : def;
    }

    protected static boolean readBool(final JsonObject json, final String key, final boolean def) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsBoolean() : def;
    }

    /** 从 JSON 读一个元素；type 不认识或结构不对返回 null（服务端 sanitize 直接丢弃）。 */
    public static SignElement read(final JsonObject json) {
        if (json == null) {
            return null;
        }
        final Type type = Type.fromId(readString(json, "type", ""));
        if (type == null) {
            return null;
        }
        final String id = readString(json, "id", "");
        final float x = readFloat(json, "x", 0F);
        final float y = readFloat(json, "y", 0F);
        final float w = readFloat(json, "w", 10F);
        final float h = readFloat(json, "h", 10F);
        final float rotation = readFloat(json, "rotation", 0F);
        final boolean locked = readBool(json, "locked", false);
        final String group = readString(json, "group", "");
        final SignElement element = switch (type) {
            case TEXT -> {
                final Text text = new Text(id, x, y, w, h);
                text.text = readString(json, "text", "");
                text.size = readInt(json, "size", 1);
                text.color = SignColor.parse(readString(json, "color", null), Text.DEFAULT_COLOR);
                text.align = Align.fromId(readString(json, "align", Align.LEFT.id), Align.LEFT);
                text.valign = VerticalAlign.fromId(readString(json, "valign", VerticalAlign.TOP.id),
                        VerticalAlign.TOP);
                text.shadow = readBool(json, "shadow", true);
                text.outline = readBool(json, "outline", false);
                text.fit = Fit.fromId(readString(json, "fit", Fit.SHRINK.id), Fit.SHRINK);
                text.lineGap = readInt(json, "lineGap", 0);
                yield text;
            }
            case RECT -> {
                final Rect rect = new Rect(id, x, y, w, h);
                rect.fill = SignColor.parse(readString(json, "fill", null), Rect.DEFAULT_FILL);
                rect.stroke = SignColor.parse(readString(json, "stroke", null), 0);
                rect.strokeWidth = readInt(json, "strokeWidth", 0);
                rect.radius = readInt(json, "radius", 0);
                yield rect;
            }
            case IMAGE -> {
                final Image image = new Image(id, x, y, w, h);
                image.src = readString(json, "src", "");
                image.u = readInt(json, "u", 0);
                image.v = readInt(json, "v", 0);
                image.sw = readInt(json, "sw", 16);
                image.sh = readInt(json, "sh", 16);
                image.tint = SignColor.parse(readString(json, "tint", null), Image.DEFAULT_TINT);
                yield image;
            }
            case BADGE -> {
                final Badge badge = new Badge(id, x, y, w, h);
                badge.text = readString(json, "text", "1");
                badge.routeName = readString(json, "routeName", "");
                badge.routeColor = SignColor.parse(readString(json, "routeColor", null), 0xFF1E8E5A);
                badge.fill = SignColor.parse(readString(json, "fill", null), Badge.DEFAULT_FILL);
                badge.stroke = SignColor.parse(readString(json, "stroke", null), Badge.DEFAULT_STROKE);
                badge.strokeWidth = readInt(json, "strokeWidth", 0);
                badge.radius = readInt(json, "radius", 6);
                badge.textColor = SignColor.parse(readString(json, "textColor", null), Badge.DEFAULT_TEXT);
                badge.textSize = readInt(json, "textSize", 3);
                yield badge;
            }
            case SHAPE -> {
                final Shape.Kind kind = Shape.Kind.fromId(readString(json, "shape", ""));
                if (kind == null) {
                    yield null;
                }
                final Shape shape = new Shape(id, x, y, w, h, kind);
                shape.fill = SignColor.parse(readString(json, "fill", null), Shape.DEFAULT_FILL);
                shape.stroke = SignColor.parse(readString(json, "stroke", null), Shape.DEFAULT_STROKE);
                shape.strokeWidth = readInt(json, "strokeWidth", 0);
                shape.ringWidth = readInt(json, "ringWidth", 3);
                shape.direction = readInt(json, "direction", 0);
                shape.lockRatio = readBool(json, "lock", kind != Shape.Kind.ARROW);
                yield shape;
            }
        };
        if (element == null) {
            return null;
        }
        element.rotation = rotation;
        element.locked = locked;
        element.group = group;
        element.clamp();
        return element;
    }

    /** 去掉控制字符（保留换行）、限长限行数（主规划 §4.3）。 */
    public static String sanitizeText(final String raw) {
        if (raw == null) {
            return "";
        }
        final StringBuilder builder = new StringBuilder(raw.length());
        int lines = 1;
        for (int index = 0; index < raw.length() && builder.length() < MAX_TEXT_CHARS; index++) {
            final char c = raw.charAt(index);
            if (c == '\n') {
                if (lines >= MAX_TEXT_LINES) {
                    break;
                }
                lines++;
                builder.append(c);
            } else if (c == '\r') {
                continue;
            } else if (c >= ' ') {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    /** ResourceLocation 允许的命名字符（小写字母、数字、{@code -_.}）。 */
    private static final String NAMESPACE_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789-_.";
    /** 路径额外允许 {@code /}。 */
    private static final String PATH_CHARS = NAMESPACE_CHARS + "/";
    /** {@code textures/} 长度。 */
    private static final int PREFIX_LEN = "textures/".length();
    /** 最短合法路径：{@code textures/a.png}。 */
    private static final int MIN_PATH_LEN = PREFIX_LEN + 4;

    /**
     * 贴图路径合法性（主规划 §10）：{@code namespace:textures/**.png}、不含 {@code ..}。
     *
     * <p>纯字符串判定，不碰 {@code ResourceLocation} —— 数据层保持纯 Java 才能离线单测
     * （同 build.gradle 里 fare 包的约定）。服务端 sanitize 走这里，客户端再由
     * {@code SignCanvas.resolveTexture} 转成 ResourceLocation。
     */
    public static boolean isTexturePathValid(final String src) {
        if (src == null || src.isEmpty() || src.length() > MAX_SRC_CHARS || src.contains("..")) {
            return false;
        }
        final int colon = src.indexOf(':');
        if (colon != src.lastIndexOf(':')) {
            return false;   // 多于一个冒号
        }
        final String namespace = colon < 0 ? "minecraft" : src.substring(0, colon);
        final String path = colon < 0 ? src : src.substring(colon + 1);
        if (namespace.isEmpty() || !allIn(namespace, NAMESPACE_CHARS)) {
            return false;
        }
        if (path.length() < MIN_PATH_LEN || !path.startsWith("textures/") || !path.endsWith(".png")) {
            return false;
        }
        return allIn(path, PATH_CHARS) && !path.contains("//");
    }

    private static boolean allIn(final String text, final String allowed) {
        for (int index = 0; index < text.length(); index++) {
            if (allowed.indexOf(text.charAt(index)) < 0) {
                return false;
            }
        }
        return true;
    }

    // ===== 类型与枚举 =====

    public enum Type {
        TEXT("text"), RECT("rect"), IMAGE("image"), SHAPE("shape"), BADGE("badge");

        public final String id;

        Type(final String id) {
            this.id = id;
        }

        public static Type fromId(final String id) {
            for (final Type type : values()) {
                if (type.id.equals(id)) {
                    return type;
                }
            }
            return null;
        }
    }

    /** 水平对齐。 */
    public enum Align {
        LEFT("left"), CENTER("center"), RIGHT("right");

        public final String id;

        Align(final String id) {
            this.id = id;
        }

        public static Align fromId(final String id, final Align def) {
            for (final Align value : values()) {
                if (value.id.equals(id)) {
                    return value;
                }
            }
            return def;
        }
    }

    /** 垂直对齐。 */
    public enum VerticalAlign {
        TOP("top"), MIDDLE("middle"), BOTTOM("bottom");

        public final String id;

        VerticalAlign(final String id) {
            this.id = id;
        }

        public static VerticalAlign fromId(final String id, final VerticalAlign def) {
            for (final VerticalAlign value : values()) {
                if (value.id.equals(id)) {
                    return value;
                }
            }
            return def;
        }
    }

    /** 溢出适配：不缩放 / 自动降字号。 */
    public enum Fit {
        NONE("none"), SHRINK("shrink");

        public final String id;

        Fit(final String id) {
            this.id = id;
        }

        public static Fit fromId(final String id, final Fit def) {
            for (final Fit value : values()) {
                if (value.id.equals(id)) {
                    return value;
                }
            }
            return def;
        }
    }

    // ===== 文本 =====

    public static final class Text extends SignElement {

        public static final int DEFAULT_COLOR = 0xFFFFFFFF;

        public String text = "";
        public int size = 1;
        public int color = DEFAULT_COLOR;
        public Align align = Align.LEFT;
        public VerticalAlign valign = VerticalAlign.TOP;
        public boolean shadow = true;
        public boolean outline = false;
        public Fit fit = Fit.SHRINK;
        public int lineGap = 0;

        public Text(final String id, final float x, final float y, final float w, final float h) {
            super(id, x, y, w, h);
        }

        @Override
        public Type type() {
            return Type.TEXT;
        }

        @Override
        public JsonObject write() {
            final JsonObject json = writeCommon(Type.TEXT.id);
            json.addProperty("text", text);
            json.addProperty("size", size);
            json.addProperty("color", SignColor.format(color));
            json.addProperty("align", align.id);
            json.addProperty("valign", valign.id);
            json.addProperty("shadow", shadow);
            json.addProperty("outline", outline);
            json.addProperty("fit", fit.id);
            json.addProperty("lineGap", lineGap);
            return json;
        }

        @Override
        public void clamp() {
            clampGeometry();
            text = sanitizeText(text);
            size = clamp(size, MIN_SIZE, MAX_SIZE);
            lineGap = clamp(lineGap, 0, MAX_LINE_GAP);
        }
    }

    // ===== 矩形（含退化线）=====

    public static final class Rect extends SignElement {

        public static final int DEFAULT_FILL = 0xFF1E5AA8;

        public int fill = DEFAULT_FILL;
        /** 描边色；strokeWidth = 0 时不画。 */
        public int stroke = 0xFF000000;
        public int strokeWidth = 0;
        public int radius = 0;

        public Rect(final String id, final float x, final float y, final float w, final float h) {
            super(id, x, y, w, h);
        }

        @Override
        public Type type() {
            return Type.RECT;
        }

        @Override
        public JsonObject write() {
            final JsonObject json = writeCommon(Type.RECT.id);
            json.addProperty("fill", SignColor.format(fill));
            if (strokeWidth > 0) {
                json.addProperty("stroke", SignColor.format(stroke));
                json.addProperty("strokeWidth", strokeWidth);
            }
            if (radius > 0) {
                json.addProperty("radius", radius);
            }
            return json;
        }

        @Override
        public void clamp() {
            clampGeometry();
            strokeWidth = clamp(strokeWidth, 0, MAX_STROKE_WIDTH);
            radius = clamp(radius, 0, MAX_RADIUS);
        }
    }

    // ===== 形状（圆 / 圆环 / 三角形，v2）=====

    /**
     * 圆形 / 圆环 / 三角形。坐标与矩形一样是画布单位；
     * {@code lockRatio} 为 true 时强制 w=h（圆和圆环默认、三角形可选）。
     */
    public static final class Shape extends SignElement {

        public static final int DEFAULT_FILL = 0xFF1E5AA8;
        public static final int DEFAULT_STROKE = 0xFFFFFFFF;

        /** 形状种类；id 进 JSON。 */
        public enum Kind {
            TRIANGLE("triangle"), CIRCLE("circle"), RING("ring"), ARROW("arrow");

            public final String id;

            Kind(final String id) {
                this.id = id;
            }

            public static Kind fromId(final String id) {
                for (final Kind kind : values()) {
                    if (kind.id.equals(id)) {
                        return kind;
                    }
                }
                return null;
            }
        }

        public Kind kind = Kind.CIRCLE;
        public int fill = DEFAULT_FILL;
        public int stroke = DEFAULT_STROKE;
        public int strokeWidth = 0;
        /** 圆环的环宽（单位），1–8。 */
        public int ringWidth = 3;
        /** 三角形朝向：0 上 / 1 下 / 2 左 / 3 右。 */
        public int direction = 0;
        public boolean lockRatio = true;

        public Shape(final String id, final float x, final float y, final float w, final float h,
                     final Kind kind) {
            super(id, x, y, w, h);
            this.kind = kind == null ? Kind.CIRCLE : kind;
        }

        @Override
        public Type type() {
            return Type.SHAPE;
        }

        @Override
        public JsonObject write() {
            final JsonObject json = writeCommon(Type.SHAPE.id);
            json.addProperty("shape", kind.id);
            json.addProperty("fill", SignColor.format(fill));
            json.addProperty("stroke", SignColor.format(stroke));
            json.addProperty("strokeWidth", strokeWidth);
            json.addProperty("lock", lockRatio);
            if (kind == Kind.RING) {
                json.addProperty("ringWidth", ringWidth);
            }
            if (kind == Kind.TRIANGLE || kind == Kind.ARROW) {
                json.addProperty("direction", direction);
            }
            return json;
        }

        @Override
        public void clamp() {
            clampGeometry();
            strokeWidth = clamp(strokeWidth, 0, MAX_STROKE_WIDTH);
            ringWidth = clamp(ringWidth, 1, MAX_RING_WIDTH);
            direction = clamp(direction, 0, 3);
            if (kind == Kind.RING) {
                // 圆环必须是正圆，否则内外径不好定义
                lockRatio = true;
            }
            if (kind == Kind.ARROW) {
                // 箭头靠长宽比决定箭杆/箭头比例，不做等比锁
                lockRatio = false;
            }
            if (lockRatio) {
                final float side = Math.max(MIN_BOX, Math.min(w, h));
                w = side;
                h = side;
            }
            if (kind == Kind.RING) {
                ringWidth = Math.min(ringWidth, Math.max(1, (int) (Math.min(w, h) / 2F)));
            }
        }
    }

    // ===== 线路徽章 =====

    /** 圆角底 + 居中线路文字；作为单个元素插入，旋转/缩放/复制都按整体处理。 */
    public static final class Badge extends SignElement {

        public static final int DEFAULT_FILL = 0xFF1E5AA8;
        public static final int DEFAULT_STROKE = 0xFFFFFFFF;
        public static final int DEFAULT_TEXT = 0xFFFFFFFF;
        public static final int MAX_TEXT = 8;

        public String text = "1";
        /** 选中的游戏内线路（MTR 的 "1号线|Line 1" 格式）；非空时按 TRDM 线路徽章样式绘制。 */
        public String routeName = "";
        public int routeColor = 0xFF1E8E5A;
        public int fill = DEFAULT_FILL;
        public int stroke = DEFAULT_STROKE;
        public int strokeWidth = 0;
        public int radius = 6;
        public int textColor = DEFAULT_TEXT;
        public int textSize = 3;

        public Badge(final String id, final float x, final float y, final float w, final float h) {
            super(id, x, y, w, h);
        }

        @Override
        public Type type() {
            return Type.BADGE;
        }

        @Override
        public JsonObject write() {
            final JsonObject json = writeCommon(Type.BADGE.id);
            json.addProperty("text", text);
            json.addProperty("routeName", routeName);
            json.addProperty("routeColor", SignColor.format(routeColor));
            json.addProperty("fill", SignColor.format(fill));
            json.addProperty("stroke", SignColor.format(stroke));
            json.addProperty("strokeWidth", strokeWidth);
            json.addProperty("radius", radius);
            json.addProperty("textColor", SignColor.format(textColor));
            json.addProperty("textSize", textSize);
            return json;
        }

        @Override
        public void clamp() {
            clampGeometry();
            text = sanitizeText(text == null ? "" : text.replace('\n', ' '));
            if (text.length() > MAX_TEXT) {
                text = text.substring(0, MAX_TEXT);
            }
            routeName = routeName == null ? "" : routeName.trim();
            if (routeName.length() > 64) {
                routeName = routeName.substring(0, 64);
            }
            if (!routeName.isEmpty()) {
                // TRDM 线路徽章是正方形
                final float side = Math.max(MIN_BOX, Math.min(w, h));
                w = side;
                h = side;
            }
            strokeWidth = clamp(strokeWidth, 0, MAX_STROKE_WIDTH);
            radius = clamp(radius, 0, MAX_RADIUS);
            textSize = clamp(textSize, MIN_SIZE, MAX_SIZE);
        }
    }

    // ===== 贴图（只存引用，不存图）=====

    public static final class Image extends SignElement {

        public static final int DEFAULT_TINT = 0xFFFFFFFF;

        public String src = "";
        public int u = 0;
        public int v = 0;
        public int sw = 16;
        public int sh = 16;
        public int tint = DEFAULT_TINT;

        public Image(final String id, final float x, final float y, final float w, final float h) {
            super(id, x, y, w, h);
        }

        @Override
        public Type type() {
            return Type.IMAGE;
        }

        @Override
        public JsonObject write() {
            final JsonObject json = writeCommon(Type.IMAGE.id);
            json.addProperty("src", src);
            json.addProperty("u", u);
            json.addProperty("v", v);
            json.addProperty("sw", sw);
            json.addProperty("sh", sh);
            json.addProperty("tint", SignColor.format(tint));
            return json;
        }

        @Override
        public void clamp() {
            clampGeometry();
            if (src == null || src.length() > MAX_SRC_CHARS) {
                src = src == null ? "" : src.substring(0, MAX_SRC_CHARS);
            }
            u = Math.max(0, u);
            v = Math.max(0, v);
            sw = clamp(sw, 1, MAX_SRC_SIZE);
            sh = clamp(sh, 1, MAX_SRC_SIZE);
            if (u + sw > MAX_SRC_EXTENT) {
                sw = Math.max(1, MAX_SRC_EXTENT - u);
            }
            if (v + sh > MAX_SRC_EXTENT) {
                sh = Math.max(1, MAX_SRC_EXTENT - v);
            }
        }
    }
}
