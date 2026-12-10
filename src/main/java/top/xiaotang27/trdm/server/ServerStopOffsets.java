package top.xiaotang27.trdm.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.control.PlatformStopOffsets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

/**
 * 把站台停车位置偏移存进存档：{@code <world>/data/trdm_stop_offsets.json}。
 * <p>
 * 不碰 MTR 自己的 {@code platforms/} 数据文件，也不改 MTR 的平台网络包；这份 JSON
 * 只属于 TRDM，所以 MTR 升级或别的 MTR 插件不会把我们的字段读坏。
 * <p>
 * 文件结构：
 * <pre>
 * {
 *   "schemaVersion": 1,
 *   "platforms": {
 *     "123456789": { "enabled": true, "offset": 2.35 }
 *   }
 * }
 * </pre>
 * {@code offset} 单位是格，最多两位小数，正数向前、负数提前。
 */
public final class ServerStopOffsets {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static Path path;

    /**
     * 服务端自己的一份权威副本。
     * <p>
     * 单人游戏里客户端和服务端共用同一个 JVM，客户端退出世界时会清空
     * {@link PlatformStopOffsets}，如果关服保存直接读那张表，可能把整份配置写成空的；
     * 所以关服保存、进服同步都读这一份，客户端那张表只负责列车物理和界面。
     */
    private static final Map<Long, PlatformStopOffsets.Entry> ENTRIES = new HashMap<>();

    private ServerStopOffsets() {
    }

    /** 服务器启动时读一次；没有文件就是「全部不偏移」。 */
    public static synchronized void load(MinecraftServer server) {
        path = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("trdm_stop_offsets.json");
        if (!Files.isRegularFile(path)) {
            ENTRIES.clear();
            PlatformStopOffsets.clear();
            return;
        }
        try {
            ENTRIES.clear();
            ENTRIES.putAll(parse(Files.readString(path, StandardCharsets.UTF_8)));
            PlatformStopOffsets.replaceAll(ENTRIES);
        } catch (Exception exception) {
            Trdm.LOGGER.error("读取站台停车位置偏移失败: {}", path, exception);
            ENTRIES.clear();
            PlatformStopOffsets.clear();
        }
    }

    /** 每次改动后立刻落盘（文件很小，没必要等关服）。 */
    public static synchronized void save() {
        if (path == null) {
            return;
        }
        try {
            Files.createDirectories(path.getParent());
            final Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temporary, write(ENTRIES), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            Trdm.LOGGER.error("保存站台停车位置偏移失败: {}", path, exception);
        }
    }

    /** 服务端写入 / 覆盖一个站台，同时更新列车物理读取的那张共享表。 */
    public static synchronized void set(long platformId, boolean enabled, int offsetHundredths) {
        if (platformId == 0) {
            return;
        }
        final PlatformStopOffsets.Entry entry = new PlatformStopOffsets.Entry(enabled, offsetHundredths);
        ENTRIES.put(platformId, entry);
        PlatformStopOffsets.put(platformId, entry.enabled(), entry.offsetHundredths());
    }

    /** 给进服同步用的整份快照（服务端权威副本）。 */
    public static synchronized Map<Long, PlatformStopOffsets.Entry> snapshot() {
        return Map.copyOf(ENTRIES);
    }

    public static synchronized void reset() {
        path = null;
        ENTRIES.clear();
    }

    private static Map<Long, PlatformStopOffsets.Entry> parse(String text) {
        final Map<Long, PlatformStopOffsets.Entry> entries = new HashMap<>();
        final JsonElement rootElement = JsonParser.parseString(text);
        if (!rootElement.isJsonObject()) {
            return entries;
        }
        final JsonObject root = rootElement.getAsJsonObject();
        if (!root.has("platforms") || !root.get("platforms").isJsonObject()) {
            return entries;
        }
        for (final Map.Entry<String, JsonElement> item : root.getAsJsonObject("platforms").entrySet()) {
            if (!item.getValue().isJsonObject()) {
                continue;
            }
            try {
                final long platformId = Long.parseLong(item.getKey());
                final JsonObject value = item.getValue().getAsJsonObject();
                final boolean enabled = value.has("enabled") && value.get("enabled").getAsBoolean();
                final int offsetHundredths = value.has("offset")
                        ? (int) Math.round(value.get("offset").getAsDouble() * 100.0) : 0;
                entries.put(platformId, new PlatformStopOffsets.Entry(enabled, offsetHundredths));
            } catch (RuntimeException ignored) {
                // 单个站台的数据坏了就跳过，不影响其它站台。
            }
        }
        return entries;
    }

    private static String write(Map<Long, PlatformStopOffsets.Entry> entries) {
        final JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", 1);
        final JsonObject platforms = new JsonObject();
        entries.forEach((platformId, entry) -> {
            final JsonObject value = new JsonObject();
            value.addProperty("enabled", entry.enabled());
            value.addProperty("offset", entry.blocks());
            platforms.add(Long.toString(platformId), value);
        });
        root.add("platforms", platforms);
        return GSON.toJson(root);
    }
}
