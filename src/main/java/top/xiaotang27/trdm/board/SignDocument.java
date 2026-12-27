package top.xiaotang27.trdm.board;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 信息牌文档：90×64 画布、背景和有序元素（数组顺序即图层顺序）；纯数据校验，可供服务端 sanitize。 */
public final class SignDocument {

    public static final int VERSION = 1;
    public static final int CANVAS_W = 90;
    public static final int CANVAS_H = 64;
    /** 文档上限 8 KiB（UTF-8），与 writeUtf 上限一致。 */
    public static final int MAX_BYTES = 8192;

    private static final String BG_TRANSPARENT = "transparent";

    /** 背景色；null 为透明（烘焙后需预乘反算）。 */
    public Integer bg;
    public final List<SignElement> elements = new ArrayList<>();

    public SignDocument() {
        this(null);
    }

    public SignDocument(final Integer bg) {
        this.bg = bg;
    }

    public JsonObject toJson() {
        final JsonObject json = new JsonObject();
        json.addProperty("v", VERSION);
        final JsonArray canvas = new JsonArray();
        canvas.add(CANVAS_W);
        canvas.add(CANVAS_H);
        json.add("canvas", canvas);
        json.addProperty("bg", bg == null ? BG_TRANSPARENT : SignColor.format(bg));
        final JsonArray array = new JsonArray();
        for (final SignElement element : elements) {
            array.add(element.write());
        }
        json.add("elements", array);
        return json;
    }

    public String toJsonString() {
        return toJson().toString();
    }

    /** 解析文档；版本未知或结构非法返回 null。 */
    public static SignDocument parse(final String json) {
        if (json == null) {
            return null;
        }
        if (json.isBlank()) {
            // 空串表示“新文档”，null 表示“没有数据”。
            return new SignDocument();
        }
        try {
        // 严格解析：Gson.parseString 会容忍 "{not json" 这类半截输入，服务端不能接受。
            final JsonReader reader = new JsonReader(new StringReader(json));
            reader.setLenient(false);
            final JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
                return null;
            }
            final JsonObject root = parsed.getAsJsonObject();
            final int version = root.has("v") && root.get("v").isJsonPrimitive() ? root.get("v").getAsInt() : VERSION;
            if (version != VERSION) {
                return null;
            }
            final SignDocument doc = new SignDocument();
            if (root.has("bg") && root.get("bg").isJsonPrimitive()) {
                final String bgText = root.get("bg").getAsString();
                doc.bg = BG_TRANSPARENT.equalsIgnoreCase(bgText) ? null : SignColor.parse(bgText, 0xFFFFFFFF);
            }
            if (root.has("elements") && root.get("elements").isJsonArray()) {
                for (final JsonElement item : root.getAsJsonArray("elements")) {
                    if (!item.isJsonObject() || doc.elements.size() >= SignElement.MAX_ELEMENTS) {
                        continue;
                    }
                    final SignElement element = SignElement.read(item.getAsJsonObject());
                    if (element != null) {
                        doc.elements.add(element);
                    }
                }
            }
            doc.assignIds();
            return doc;
        } catch (final Exception e) {
            return null;
        }
    }

    public SignDocument copy() {
        final SignDocument copy = parse(toJsonString());
        return copy == null ? new SignDocument(bg) : copy;
    }

    /** 服务端安全边界：限制数量、逐项 clamp、去重 id、丢弃未知类型与非法贴图路径。贴图只验格式不验存在性，因为服务端不知道客户端资源包。 */
    public void sanitize() {
        while (elements.size() > SignElement.MAX_ELEMENTS) {
            elements.remove(elements.size() - 1);
        }
        final Set<String> seen = new HashSet<>();
        for (int index = elements.size() - 1; index >= 0; index--) {
            final SignElement element = elements.get(index);
            if (element == null) {
                elements.remove(index);
                continue;
            }
            element.clamp();
            // 非法贴图路径可能跳出 assets 目录，整个元素丢弃。
            if (element instanceof SignElement.Image image && !SignElement.isTexturePathValid(image.src)) {
                elements.remove(index);
                continue;
            }
            if (!seen.add(element.id)) {
                elements.remove(index);
            }
        }
        assignIds();
    }

    public boolean isWithinSizeLimit() {
        return byteSize() <= MAX_BYTES;
    }

    /** 补齐空 id 与重复 id；图层和属性面板按 id 定位。 */
    public void assignIds() {
        final Set<String> used = new HashSet<>();
        for (final SignElement element : elements) {
            if (element.id.isEmpty() || !used.add(element.id)) {
                int next = 1;
                while (!used.add("e" + next)) {
                    next++;
                }
                element.id = "e" + next;
            }
        }
    }

    public SignElement byId(final String id) {
        for (final SignElement element : elements) {
            if (element.id.equals(id)) {
                return element;
            }
        }
        return null;
    }

    public int indexOf(final String id) {
        for (int index = 0; index < elements.size(); index++) {
            if (elements.get(index).id.equals(id)) {
                return index;
            }
        }
        return -1;
    }

    /** 加入最上层；超过上限返回 false。 */
    public boolean add(final SignElement element) {
        if (elements.size() >= SignElement.MAX_ELEMENTS) {
            return false;
        }
        element.clamp();
        if (element.id.isEmpty()) {
            element.id = nextId();
        }
        elements.add(element);
        return true;
    }

    public boolean remove(final String id) {
        final int index = indexOf(id);
        if (index < 0) {
            return false;
        }
        elements.remove(index);
        return true;
    }

    public boolean moveUp(final String id) {
        final int index = indexOf(id);
        if (index < 0 || index >= elements.size() - 1) {
            return false;
        }
        swap(index, index + 1);
        return true;
    }

    public boolean moveDown(final String id) {
        final int index = indexOf(id);
        if (index <= 0) {
            return false;
        }
        swap(index, index - 1);
        return true;
    }

    /** 拖拽排序到最终下标（0 最底层），入参为移除后再插入的最终位置。 */
    public boolean moveTo(final String id, final int index) {
        final int from = indexOf(id);
        if (from < 0 || index < 0 || index >= elements.size() || from == index) {
            return false;
        }
        elements.add(index, elements.remove(from));
        return true;
    }

    private void swap(final int a, final int b) {
        final SignElement temp = elements.get(a);
        elements.set(a, elements.get(b));
        elements.set(b, temp);
    }

    /** 复制元素并偏移 2 单位叠放。 */
    public SignElement duplicate(final String id) {
        final SignElement source = byId(id);
        if (source == null || elements.size() >= SignElement.MAX_ELEMENTS) {
            return null;
        }
        final JsonObject json = source.write();
        json.addProperty("id", nextId());
        json.addProperty("x", source.x + 2F);
        json.addProperty("y", source.y + 2F);
        final SignElement copy = SignElement.read(json);
        if (copy == null) {
            return null;
        }
        elements.add(copy);
        return copy;
    }

    /** 按顺序批量复制，副本各偏移 2 单位；达到上限即停，返回实际副本（可空）。 */
    public List<SignElement> duplicateAll(final Collection<String> ids) {
        final List<SignElement> copies = new ArrayList<>();
        if (ids == null) {
            return copies;
        }
        for (final String id : ids) {
            final SignElement copy = duplicate(id);
            if (copy == null) {
                break;
            }
            copies.add(copy);
        }
        return copies;
    }

    public int removeAll(final Collection<String> ids) {
        if (ids == null) {
            return 0;
        }
        int removed = 0;
        for (final String id : new ArrayList<>(ids)) {
            if (remove(id)) {
                removed++;
            }
        }
        return removed;
    }

    /** 整组上移一层，保持选中项相对顺序并越过紧邻未选中项。 */
    public boolean raiseAll(final Collection<String> ids) {
        return shiftAll(ids, true);
    }

    public boolean lowerAll(final Collection<String> ids) {
        return shiftAll(ids, false);
    }

    private boolean shiftAll(final Collection<String> ids, final boolean up) {
        if (ids == null || ids.isEmpty()) {
            return false;
        }
        final List<SignElement> ordered = new ArrayList<>();
        for (final String id : ids) {
            final SignElement element = byId(id);
            if (element != null) {
                ordered.add(element);
            }
        }
        ordered.sort(Comparator.comparingInt(element -> indexOf(element.id)));
        if (up) {
            java.util.Collections.reverse(ordered);
        }
        boolean changed = false;
        for (final SignElement element : ordered) {
            changed |= up ? moveUp(element.id) : moveDown(element.id);
        }
        return changed;
    }

    public String nextId() {
        final Set<String> used = new HashSet<>();
        for (final SignElement element : elements) {
            used.add(element.id);
        }
        int next = 1;
        while (used.contains("e" + next)) {
            next++;
        }
        return "e" + next;
    }

    public int byteSize() {
        return toJsonString().getBytes(StandardCharsets.UTF_8).length;
    }

    public boolean isEmpty() {
        return elements.isEmpty();
    }

    public static SignDocument demo() {
        final SignDocument doc = new SignDocument(0xFF101820);

        final SignElement.Rect band = new SignElement.Rect("e1", 0F, 0F, 90F, 20F);
        band.fill = 0xFF1E5AA8;
        band.radius = 0;
        doc.elements.add(band);

        final SignElement.Text title = new SignElement.Text("e2", 3F, 2F, 84F, 16F);
        title.text = "人民广场";
        title.size = 2;
        title.color = 0xFFFFFFFF;
        title.align = SignElement.Align.CENTER;
        title.valign = SignElement.VerticalAlign.MIDDLE;
        doc.elements.add(title);

        final SignElement.Text english = new SignElement.Text("e3", 3F, 24F, 84F, 12F);
        english.text = "People's Square";
        english.size = 1;
        english.color = 0xFFD9D9D9;
        english.align = SignElement.Align.CENTER;
        english.valign = SignElement.VerticalAlign.TOP;
        doc.elements.add(english);

        final SignElement.Text hint = new SignElement.Text("e4", 3F, 44F, 84F, 12F);
        hint.text = "1 号线 · 2 号线";
        hint.size = 1;
        hint.color = 0xFFFFD700;
        hint.align = SignElement.Align.CENTER;
        hint.valign = SignElement.VerticalAlign.TOP;
        doc.elements.add(hint);

        doc.sanitize();
        return doc;
    }
}
