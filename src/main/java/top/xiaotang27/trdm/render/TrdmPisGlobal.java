package top.xiaotang27.trdm.render;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** PIS 全局跑马灯：各屏先滚这段，再滚屏内自己的文字。 */
public final class TrdmPisGlobal {

    /** 配置目录下的文件名。 */
    private static final String FILE_NAME = "trdm.json";
    private static final String KEY = "pis_global_ticker";
    /** 全局文字与屏内文字之间的间隔。 */
    private static final String SEPARATOR = "        ";

    private static String globalTicker = "";
    private static boolean loaded;

    private TrdmPisGlobal() {
    }

    /** 全局文字，未配置时为空串。 */
    public static synchronized String ticker() {
        load();
        return globalTicker;
    }

    /** 设置全局文字并立即写盘；null 按空串处理。 */
    public static synchronized void setTicker(String text) {
        load();
        globalTicker = text == null ? "" : text;
        save();
    }

    /** 拼接全局与屏内文字，全局在前，中间留间隔。 */
    public static synchronized String combined(String own) {
        final String global = ticker();
        final String personal = own == null ? "" : own;
        if (global.isEmpty()) {
            return personal;
        }
        if (personal.isEmpty()) {
            return global;
        }
        return global + SEPARATOR + personal;
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            final Path file = file();
            if (!Files.isRegularFile(file)) {
                return;
            }
            final String content = Files.readString(file, StandardCharsets.UTF_8);
            final JsonObject root = JsonParser.parseString(content).getAsJsonObject();
            if (root.has(KEY)) {
                globalTicker = root.get(KEY).getAsString();
            }
        } catch (Exception ignored) {
        }
    }

    private static void save() {
        try {
            final Path file = file();
            final JsonObject root = new JsonObject();
            if (Files.isRegularFile(file)) {
                try {
                    // 保留已有配置项。
                    final JsonObject existing = JsonParser.parseString(
                            Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                    for (final String key : existing.keySet()) {
                        root.add(key, existing.get(key));
                    }
                } catch (Exception ignored) {
                    // 已有文件损坏时只写本项。
                }
            }
            root.addProperty(KEY, globalTicker);
            Files.createDirectories(file.getParent());
            Files.writeString(file, root.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }
}
