package top.xiaotang27.trdm.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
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
 * 站台停车位置偏移存档 {@code <world>/data/trdm_stop_offsets.json}：顶层 schemaVersion: 1 与 platforms（站台 id → enabled、offset）。
 * 不改 MTR 的 platforms/ 数据文件及平台网络包；独立 JSON 避免字段被 MTR 升级或其它插件读坏。
 * offset 单位格、最多两位小数：正数让车停得更靠前，负数提前停下。
 */
public final class ServerStopOffsets {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static Path path;

    /** 服务端权威副本：单人游戏里客户端退出世界会清空 {@link PlatformStopOffsets}，此时直接读它保存或同步会写出空配置；客户端表仅负责列车物理和界面。 */
    private static final Map<Long, PlatformStopOffsets.Entry> ENTRIES = new HashMap<>();

    private ServerStopOffsets() {
    }

    /** 启动时读一次；无文件即全部不偏移。 */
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
        } catch (Exception ignored) {
            ENTRIES.clear();
            PlatformStopOffsets.clear();
        }
    }

    /** 每次改动后立即落盘。 */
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
        } catch (IOException ignored) {
        }
    }

    /** 写入或覆盖一个站台，并同步到列车物理读取的共享表。 */
    public static synchronized void set(long platformId, boolean enabled, int offsetHundredths) {
        if (platformId == 0) {
            return;
        }
        final PlatformStopOffsets.Entry entry = new PlatformStopOffsets.Entry(enabled, offsetHundredths);
        ENTRIES.put(platformId, entry);
        PlatformStopOffsets.put(platformId, entry.enabled(), entry.offsetHundredths());
    }

    /** 进服同步用的整份快照。 */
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
                // 跳过损坏的单个站台数据，不影响其它站台。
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
