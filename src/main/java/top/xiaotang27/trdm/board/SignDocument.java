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

/**
 * 信息牌文档：90×64 单位画布 + 背景 + 有序元素表（数组顺序 = 图层顺序）。
 * 只负责数据与校验，不碰任何渲染类，因此服务端 sanitize 可安全调用。
 */
public final class SignDocument {

    public static final int VERSION = 1;
    public static final int CANVAS_W = 90;
    public static final int CANVAS_H = 64;
    /** 文档上限 8 KiB（UTF-8），与网络包 writeUtf 的长度上限一致。 */
    public static final int MAX_BYTES = 8192;

    private static final String BG_TRANSPARENT = "transparent";

    /** 背景色；null = 透明（烘焙后需做预乘反算）。 */
    public Integer bg;
    public final List<SignElement> elements = new ArrayList<>();

    public SignDocument() {
        this(null);
    }

    public SignDocument(final Integer bg) {
        this.bg = bg;
    }

    // ===== 序列化 =====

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

    /** 解析文档；版本不认识或结构非法返回 null（主规划 §4.3：v 不认识就拒绝）。 */
    public static SignDocument parse(final String json) {
        if (json == null) {
            return null;
        }
        if (json.isBlank()) {
            // 空串是“新文档”，null 是“没有数据”，两者语义不同
            return new SignDocument();
        }
        try {
            // 严格模式：Gson 的 parseString 是宽容模式，"{not json" 之类也能解析出对象，
            // 服务端解析客户端 JSON 时不能接受这种半截输入。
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

    // ===== 编辑操作 =====

    /** 深拷贝（走 JSON 往返，文档 ≤8 KiB，代价可忽略），编辑器改副本用。 */
    public SignDocument copy() {
        final SignDocument copy = parse(toJsonString());
        return copy == null ? new SignDocument(bg) : copy;
    }

    /**
     * 服务端安全边界（主规划 §4.3 / §10）：裁到元素上限、逐项 clamp、去重 id、
     * 去未知类型、丢弃贴图路径非法的元素。
     * parse 已经做了大部分，这里保证手工改过的文档也能过。
     *
     * <p>贴图只验**格式**不验存在性：服务端不知道客户端装了什么资源包（主规划 §6.4）。
     */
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
            // 路径非法（含 .. 或不在 textures/ 下）＝试图跳出 assets 目录，整个元素丢弃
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

    /** 文档是否在允许的大小内（主规划 §4.3：8 KiB）；服务端与保存前都该查。 */
    public boolean isWithinSizeLimit() {
        return byteSize() <= MAX_BYTES;
    }

    /** 补齐空 id 与重复 id，保证每个元素有唯一 id（图层列表与属性面板按 id 定位）。 */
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

    /** 加入元素；超过上限返回 false。新元素在最上层。 */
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

    /** 图层上移（数组往后交换 = 更靠上层）。 */
    public boolean moveUp(final String id) {
        final int index = indexOf(id);
        if (index < 0 || index >= elements.size() - 1) {
            return false;
        }
        swap(index, index + 1);
        return true;
    }

    /** 图层下移。 */
    public boolean moveDown(final String id) {
        final int index = indexOf(id);
        if (index <= 0) {
            return false;
        }
        swap(index, index - 1);
        return true;
    }

    /**
     * 拖拽排序：把元素移动到数组的最终下标（0 = 最底层）。
     * 下标按“移除后再插入”的语义，正好等于最终位置。
     */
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

    /** 复制一个元素并叠放偏移 2 单位（Ctrl+D）。 */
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

    /**
     * 批量复制（Ctrl+D / 多选）：按传入顺序依次复制并叠放偏移 2 单位。
     * 达到元素上限后停止，返回实际复制出的副本（可能为空）。
     */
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

    /** 批量删除，返回删掉的个数。 */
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

    /**
     * 批量上移一层：保持选中元素的相对顺序，整组一起越过上方未选中的元素。
     * 从数组高位往低位移动，相邻的选中元素不会互相卡住。
     */
    public boolean raiseAll(final Collection<String> ids) {
        return shiftAll(ids, true);
    }

    /** 批量下移一层（与 {@link #raiseAll} 对称，从低位往高位移动）。 */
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

    /** 生成一个未占用的 id。 */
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

    /** 文档字节数（UTF-8），用于超限提示。 */
    public int byteSize() {
        return toJsonString().getBytes(StandardCharsets.UTF_8).length;
    }

    public boolean isEmpty() {
        return elements.isEmpty();
    }

    // ===== 样例（调试命令 / 无方块时预览用）=====

    /** 三行双语站名牌样例（主规划 §11 M1 的 /trdm sign demo）。 */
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
