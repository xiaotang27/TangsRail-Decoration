package top.xiaotang27.trdm.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import top.xiaotang27.trdm.board.SignCanvas;
import top.xiaotang27.trdm.board.SignElement;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 贴图目录：扫描资源包 PNG 生成可搜索列表，并管理最近插入与动图首帧检测。
 * 只保存资源 id、不持有图片；过滤为纯函数。首次打开时扫描，资源重载后由 {@code TrdmClient} 调用 {@link #invalidate()} 清空重建。
 */
public final class TextureCatalog {

    /** 过滤时代表全部命名空间或分类。 */
    public static final String ALL = "all";

    /** 贴图记录：{@code id} 为完整资源路径，{@code category} 为 {@code textures/} 下第一级目录，{@code name} 为去掉 {@code .png} 的文件名。 */
    public record Entry(String id, String namespace, String category, String name) {
    }

    /** 最近插入的贴图 id，最多 12 条，仅当前客户端会话有效。 */
    private static final int RECENT_LIMIT = 12;
    private static final Deque<String> RECENT = new ArrayDeque<>();

    /** 动图缓存：{是否动图, 声明的帧高}。 */
    private static final Map<String, int[]> ANIMATED = new HashMap<>();

    private static List<Entry> cache;

    private TextureCatalog() {
    }

    /** 全部贴图，首次调用时扫描。 */
    public static List<Entry> entries() {
        if (cache == null) {
            cache = load();
        }
        return cache;
    }

    /** 资源重载后使目录与动图缓存失效。 */
    public static void invalidate() {
        cache = null;
        ANIMATED.clear();
    }

    private static List<Entry> load() {
        final Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) {
            return List.of();
        }
        final Map<ResourceLocation, Resource> found = mc.getResourceManager()
                .listResources("textures", path -> path.getPath().endsWith(".png"));
        final List<Entry> result = new ArrayList<>(found.size());
        for (final ResourceLocation location : found.keySet()) {
            final String id = location.toString();
            // 与文档校验共用规则，拦截 ..、空段和非法字符
            if (!SignElement.isTexturePathValid(id)) {
                continue;
            }
            final String path = location.getPath();
            final String rest = path.substring("textures/".length());
            final int slash = rest.indexOf('/');
            final String category = slash < 0 ? "misc" : rest.substring(0, slash);
            final String file = slash < 0 ? rest : rest.substring(slash + 1);
            final String name = file.endsWith(".png") ? file.substring(0, file.length() - 4) : file;
            result.add(new Entry(id, location.getNamespace(), category, name));
        }
        return List.copyOf(sort(result));
    }

    /** 排序：原版优先，其次命名空间，最后按完整 id。 */
    public static List<Entry> sort(final List<Entry> entries) {
        final List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator
                .comparing((Entry entry) -> !"minecraft".equals(entry.namespace()))
                .thenComparing(Entry::namespace)
                .thenComparing(Entry::id));
        return sorted;
    }

    /** 命名空间下拉项：{@code all} 加目录中出现的命名空间（原版在前）。 */
    public static List<String> namespaces(final List<Entry> entries) {
        final Set<String> values = new LinkedHashSet<>();
        values.add(ALL);
        for (final Entry entry : entries) {
            values.add(entry.namespace());
        }
        return List.copyOf(values);
    }

    /** 分类下拉项：{@code all} 加目录中出现的一级分类。 */
    public static List<String> categories(final List<Entry> entries) {
        final Set<String> values = new LinkedHashSet<>();
        values.add(ALL);
        for (final Entry entry : entries) {
            values.add(entry.category());
        }
        return List.copyOf(values);
    }

    /** 过滤目录：{@code query} 对完整 id 做不区分大小写子串匹配，{@code namespace} / {@code category} 为 {@link #ALL} 时不过滤。 */
    public static List<Entry> filter(final List<Entry> all, final String query, final String namespace,
                                     final String category, final boolean recentOnly) {
        final String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        final List<Entry> source = recentOnly ? recentEntries(all) : all;
        final List<Entry> result = new ArrayList<>();
        for (final Entry entry : source) {
            if (!ALL.equals(namespace) && !entry.namespace().equals(namespace)) {
                continue;
            }
            if (!ALL.equals(category) && !entry.category().equals(category)) {
                continue;
            }
            if (!needle.isEmpty() && !entry.id().toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            result.add(entry);
        }
        return result;
    }

    private static List<Entry> recentEntries(final List<Entry> all) {
        if (RECENT.isEmpty()) {
            return List.of();
        }
        final Map<String, Entry> byId = new HashMap<>();
        for (final Entry entry : all) {
            byId.put(entry.id(), entry);
        }
        final List<Entry> result = new ArrayList<>();
        for (final String id : RECENT) {
            final Entry entry = byId.get(id);
            if (entry != null) {
                result.add(entry);
            }
        }
        return result;
    }

    public static void pushRecent(final String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        RECENT.remove(id);
        RECENT.addFirst(id);
        while (RECENT.size() > RECENT_LIMIT) {
            RECENT.removeLast();
        }
    }

    public static boolean hasRecent() {
        return !RECENT.isEmpty();
    }

    public static void clearRecent() {
        RECENT.clear();
    }

    /** 可用源区域 {@code {整图宽, 整图高, 取用宽, 取用高}}：静态图为整张，动图只取第一帧（帧高默认同图宽），不逐帧播放；缺图 / 坏图返回 {@code null}。 */
    public static int[] region(final String id) {
        final ResourceLocation location = ResourceLocation.tryParse(id);
        if (location == null) {
            return null;
        }
        final int[] size = SignCanvas.textureSize(location);
        if (size == null || size[0] <= 0 || size[1] <= 0) {
            return null;
        }
        int sw = size[0];
        int sh = size[1];
        final int[] animation = animation(location);
        if (animation[0] == 1) {
            final int frame = animation[1] > 0 ? animation[1] : size[0];
            sh = Math.max(1, Math.min(sh, frame));
        }
        return new int[]{size[0], size[1], sw, sh};
    }

    /** 是否带 {@code .mcmeta} 动画。 */
    public static boolean isAnimated(final String id) {
        final ResourceLocation location = ResourceLocation.tryParse(id);
        return location != null && animation(location)[0] == 1;
    }

    /** 读取 {@code .mcmeta} 的 {@code animation.height}，按 id 缓存，资源重载时清空。 */
    private static int[] animation(final ResourceLocation location) {
        final String key = location.toString();
        final int[] cached = ANIMATED.get(key);
        if (cached != null) {
            return cached;
        }
        int[] result = {0, 0};
        final Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getResourceManager() != null) {
            final ResourceLocation meta = new ResourceLocation(location.getNamespace(),
                    location.getPath() + ".mcmeta");
            final Optional<Resource> resource = mc.getResourceManager().getResource(meta);
            if (resource.isPresent()) {
                try (InputStream stream = resource.get().open()) {
                    final JsonObject root = JsonParser.parseReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                    if (root.has("animation") && root.get("animation").isJsonObject()) {
                        int height = 0;
                        final JsonObject animation = root.getAsJsonObject("animation");
                        if (animation.has("height")) {
                            try {
                                height = animation.get("height").getAsInt();
                            } catch (final RuntimeException ignored) {
                                height = 0;
                            }
                        }
                        result = new int[]{1, Math.max(0, height)};
                    }
                } catch (final Exception ignored) {
                    // 损坏的 mcmeta 按静态图处理
                }
            }
        }
        ANIMATED.put(key, result);
        return result;
    }
}
