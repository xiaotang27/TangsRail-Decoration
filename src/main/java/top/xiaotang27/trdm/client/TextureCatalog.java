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
 * 贴图目录：把 {@code assets/*&#47;textures/**&#47;*.png} 扫成一份可搜索的列表，
 * 顺带管「动图首帧」和「最近插入」这两件编辑器侧的小事。
 *
 * <p>只存 {@code namespace:textures/....png} 字符串，不持有图片；过滤逻辑是纯函数，可以单测。
 * 列表在第一次打开浏览器时扫一次，资源重载（F3+T / 换包）后由 {@code TrdmClient} 调
 * {@link #invalidate()} 清空重建。
 */
public final class TextureCatalog {

    /** 过滤时表示「全部命名空间 / 全部分类」。 */
    public static final String ALL = "all";

    /**
     * 一条贴图记录。
     *
     * @param id        完整资源路径（{@code namespace:textures/block/stone.png}）
     * @param namespace 命名空间（{@code minecraft} / {@code mtr} / …）
     * @param category  {@code textures/} 下面的第一级目录（block / item / gui / …）
     * @param name      文件名去掉 {@code .png}
     */
    public record Entry(String id, String namespace, String category, String name) {
    }

    /** 最近插入的贴图，最多 12 条；只在本客户端会话内有效。 */
    private static final int RECENT_LIMIT = 12;
    private static final Deque<String> RECENT = new ArrayDeque<>();

    /** 动图检测缓存：{是否动图, 声明的帧高}。 */
    private static final Map<String, int[]> ANIMATED = new HashMap<>();

    private static List<Entry> cache;

    private TextureCatalog() {
    }

    // ===== 目录 =====

    /** 全部贴图；第一次调用时扫资源管理器。 */
    public static List<Entry> entries() {
        if (cache == null) {
            cache = load();
        }
        return cache;
    }

    /** 资源重载后调用：目录与动图缓存都作废。 */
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
            // 和文档校验用同一套规则：挡住 .. / 空段 / 非法字符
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

    /** 稳定排序：原版优先，其次命名空间，最后按完整 id。 */
    public static List<Entry> sort(final List<Entry> entries) {
        final List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator
                .comparing((Entry entry) -> !"minecraft".equals(entry.namespace()))
                .thenComparing(Entry::namespace)
                .thenComparing(Entry::id));
        return sorted;
    }

    /** 命名空间下拉项：{@code all} + 目录里出现过的命名空间（原版在前）。 */
    public static List<String> namespaces(final List<Entry> entries) {
        final Set<String> values = new LinkedHashSet<>();
        values.add(ALL);
        for (final Entry entry : entries) {
            values.add(entry.namespace());
        }
        return List.copyOf(values);
    }

    /** 分类下拉项：{@code all} + 目录里出现过的第一级目录。 */
    public static List<String> categories(final List<Entry> entries) {
        final Set<String> values = new LinkedHashSet<>();
        values.add(ALL);
        for (final Entry entry : entries) {
            values.add(entry.category());
        }
        return List.copyOf(values);
    }

    // ===== 过滤 =====

    /**
     * 过滤目录。{@code query} 对完整 id 做不区分大小写的子串匹配；
     * {@code namespace} / {@code category} 为 {@link #ALL} 时不过滤。
     */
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

    // ===== 最近插入 =====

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

    /** 清空最近列表（单测与「清空最近」入口用）。 */
    public static void clearRecent() {
        RECENT.clear();
    }

    // ===== 源区域 / 动图 =====

    /**
     * 贴图的可用源区域，返回 {@code {整图宽, 整图高, 取用宽, 取用高}}。
     * 静态图就是整张；动图取第一帧（帧高默认等于图宽，和原版一致），v1 不逐帧播。
     *
     * @return 读不到（缺图 / 坏图）返回 {@code null}
     */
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

    /** 这张贴图是不是 {@code .mcmeta} 里带 {@code animation} 的动图。 */
    public static boolean isAnimated(final String id) {
        final ResourceLocation location = ResourceLocation.tryParse(id);
        return location != null && animation(location)[0] == 1;
    }

    /**
     * 读贴图旁边的 {@code .png.mcmeta}，只看 {@code animation} 和它的 {@code height}。
     * 结果按 id 缓存；资源重载时随目录一起清空。
     */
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
                    // 坏 mcmeta 当静态图处理，不刷日志
                }
            }
        }
        ANIMATED.put(key, result);
        return result;
    }
}
