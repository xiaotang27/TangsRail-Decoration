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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 由资源包驱动的 PIS 广告资源。 */
public final class TrdmPisAds {

    public static final ResourceLocation CONFIG = new ResourceLocation(Trdm.MOD_ID, "pis_ads.json");
    public static final String TEXTURE_DIRECTORY = "textures/block/pis/ads/";

    public record Ad(String id, String name, int timeMs, ResourceLocation texture) {

        public boolean video() {
            return TrdmPisVideo.isVideo(texture);
        }
    }

    private static List<Ad> cached;
    private static List<String> cachedIds;
    private static boolean loaded;

    private TrdmPisAds() {
    }

    /** 当前广告列表（JSON 顺序）；读不到为空列表。 */
    public static synchronized List<Ad> list() {
        if (loaded) {
            return cached == null ? List.of() : cached;
        }
        loaded = true;
        cached = read();
        cachedIds = null;
        return cached;
    }

    /** 默认播放顺序的共享 id 列表，请勿逐屏创建。 */
    public static synchronized List<String> ids() {
        if (cachedIds == null) {
            final List<String> ids = new ArrayList<>();
            for (final Ad ad : list()) {
                ids.add(ad.id());
            }
            cachedIds = List.copyOf(ids);
        }
        return cachedIds;
    }

    /** 资源包变化或重新扫描时清缓存。 */
    public static synchronized void invalidate() {
        loaded = false;
        cached = null;
        cachedIds = null;
    }

    public static int count() {
        return list().size();
    }

    /** 提供 {@code pis_ads.json} 的资源包数（模组未内置此文件）。 */
    public static int packCount() {
        try {
            final Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return 0;
            }
            return minecraft.getResourceManager().getResourceStack(CONFIG).size();
        } catch (Exception e) {
            return 0;
        }
    }

    public static Ad byId(String id) {
        if (id == null) {
            return null;
        }
        for (final Ad ad : list()) {
            if (ad.id().equals(id)) {
                return ad;
            }
        }
        return null;
    }

    private static List<Ad> read() {
        try {
            final Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return List.of();
            }
            final Optional<Resource> resource = minecraft.getResourceManager().getResource(CONFIG);
            if (resource.isEmpty()) {
                return List.of();
            }
            try (InputStreamReader reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
                final JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                if (!root.has("pis_ads") || !root.get("pis_ads").isJsonObject()) {
                    return List.of();
                }
                final JsonObject ads = root.getAsJsonObject("pis_ads");
                final List<Ad> result = new ArrayList<>();
                for (final Map.Entry<String, JsonElement> entry : ads.entrySet()) {
                    if (!entry.getValue().isJsonObject()) {
                        continue;
                    }
                    final JsonObject value = entry.getValue().getAsJsonObject();
                    final String rawName = value.has("name") ? value.get("name").getAsString() : "";
                    if (rawName.isEmpty()) {
                        continue;
                    }
                    // 无扩展名按 png；.gif / .mp4 为动图 / 视频。
                    final String name = rawName.indexOf('.') >= 0 ? rawName : rawName + ".png";
                    final ResourceLocation texture = new ResourceLocation(Trdm.MOD_ID, TEXTURE_DIRECTORY + name);
                    final int time;
                    if (value.has("time")) {
                        time = Math.max(100, value.get("time").getAsInt());
                    } else {
                        // 未写 time：视频按自身时长，其他默认 5 秒。
                        final long duration = TrdmPisVideo.durationMs(texture);
                        time = duration > 0 ? (int) Math.min(duration, 600_000L) : 5000;
                    }
                    result.add(new Ad(entry.getKey(), name, time, texture));
                }
                return result;
            }
        } catch (Exception ignored) {
            return List.of();
        }
    }

    /** 按启用状态、顺序与各自 {@code time} 计算当前广告；{@code ids} 可为屏幕覆盖的顺序。 */
    public static Ad current(List<String> ids, Map<String, Boolean> enabled, Map<String, Integer> times) {
        final Map<String, Ad> byId = new LinkedHashMap<>();
        for (final Ad ad : list()) {
            byId.put(ad.id(), ad);
        }
        final List<Ad> playable = new ArrayList<>();
        final List<Integer> durations = new ArrayList<>();
        for (final String id : ids) {
            final Ad ad = byId.get(id);
            if (ad == null || Boolean.FALSE.equals(enabled.get(id))) {
                continue;
            }
            // 0/负数表示未设置（未编辑的 NBT 条目为 0），改用广告自身时长；否则保存后全变成 100 ms，像只有一张图在闪。
            final Integer time = times.get(id);
            playable.add(ad);
            durations.add(time == null || time <= 0 ? ad.timeMs() : Math.max(100, time));
        }
        if (playable.isEmpty()) {
            return null;
        }
        long total = 0;
        for (final int duration : durations) {
            total += duration;
        }
        long now = System.currentTimeMillis() % Math.max(1, total);
        for (int index = 0; index < playable.size(); index++) {
            now -= durations.get(index);
            if (now < 0) {
                return playable.get(index);
            }
        }
        return playable.get(playable.size() - 1);
    }
}
