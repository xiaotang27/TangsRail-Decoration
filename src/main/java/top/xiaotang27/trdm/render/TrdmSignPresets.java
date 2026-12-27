package top.xiaotang27.trdm.render;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import top.xiaotang27.trdm.Trdm;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** 内置 MTR 指示牌预设，格式同 {@code mtr_custom_resources.json} 的 {@code custom_signs}。 */
public final class TrdmSignPresets {

    public static final ResourceLocation FILE = new ResourceLocation(Trdm.MOD_ID, "sign_presets.json");
    private static final String KEY_SIGNS = "custom_signs";

    public record Entry(String id, ResourceLocation texture, String text, boolean flip, boolean small) {
    }

    private static Map<String, Entry> cached;

    private TrdmSignPresets() {
    }

    /** 全部预设（保持 JSON 顺序）；读不到返回空表。 */
    public static synchronized Map<String, Entry> entries() {
        if (cached != null) {
            return cached;
        }
        cached = read();
        return cached;
    }

    /** 资源包切换时使缓存失效。 */
    public static synchronized void invalidate() {
        cached = null;
    }

    private static Map<String, Entry> read() {
        final Map<String, Entry> result = new LinkedHashMap<>();
        try {
            final Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(FILE);
            if (resource.isEmpty()) {
                return result;
            }
            try (InputStreamReader reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
                final JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                if (!root.has(KEY_SIGNS) || !root.get(KEY_SIGNS).isJsonObject()) {
                    return result;
                }
                for (final Map.Entry<String, JsonElement> entry : root.getAsJsonObject(KEY_SIGNS).entrySet()) {
                    if (!entry.getValue().isJsonObject()) {
                        continue;
                    }
                    final JsonObject value = entry.getValue().getAsJsonObject();
                    if (!value.has("texture_id")) {
                        continue;
                    }
                    result.put(entry.getKey(), new Entry(
                            entry.getKey(),
                            new ResourceLocation(value.get("texture_id").getAsString()),
                            value.has("custom_text") ? value.get("custom_text").getAsString() : "",
                            value.has("flip_custom_text") && value.get("flip_custom_text").getAsBoolean(),
                            !value.has("small") || value.get("small").getAsBoolean()));
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }
}
