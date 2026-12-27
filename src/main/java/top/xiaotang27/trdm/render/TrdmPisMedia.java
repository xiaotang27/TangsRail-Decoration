package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import top.xiaotang27.trdm.Trdm;

import java.awt.image.BufferedImage;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * PIS 广告区媒体层：mp4 / gif / 静态图都从这里取贴图，各屏共用。
 * <p>mp4 的贴图与解码器在 {@link TrdmPisVideo}，同一视频共用一张；gif 各帧只解一次，按时间选帧更新同一张贴图；png 加载上传一次后复用。
 * <p>只在渲染线程调用。
 */
public final class TrdmPisMedia {

    /** 媒体贴图缓存上限（一个站台通常只有几张广告）。 */
    private static final int MAX_ENTRIES = 8;
    /** 超限时只淘汰超过这么久（毫秒）未用的贴图。 */
    private static final long STALE_MS = 5000L;

    private static final Map<String, Entry> CACHE = new LinkedHashMap<>(8, 0.75F, true);
    /** 每个广告源固定一个贴图 id（MTR 按 id 缓存 RenderType）。 */
    private static final Map<String, ResourceLocation> IDS = new java.util.HashMap<>();
    /** 已被淘汰、待下次 tick 释放的贴图（不在渲染中途删 GL 贴图）。 */
    private static final java.util.List<Entry> RETIRED = new java.util.ArrayList<>();
    /** 无广告时的内置默认图缓存键。 */
    private static final String DEFAULT_KEY = TrdmPisAssets.DIRECTORY + TrdmPisAssets.AD_DEFAULT + ".png";
    private static int textureCounter;

    private TrdmPisMedia() {
    }

    private static final class Entry {
        private final ResourceLocation id;
        /** {@code image} 仅 gif 保留用于逐帧更新，静态图为 null。 */
        private final DynamicTexture texture;
        private final NativeImage image;
        private int[] scratch;
        private int frame = Integer.MIN_VALUE;
        private long lastUsed;

        private Entry(ResourceLocation id, DynamicTexture texture, NativeImage image) {
            this.id = id;
            this.texture = texture;
            this.image = image;
        }
    }

    /**
     * 广告区当前应显示的贴图。
     * @param ad 当前广告（{@code null} 用内置默认图）
     * @param nowMs 当前时间（毫秒，供 gif 取帧）
     * @param animate 是否允许动态更新；远处小屏只显示最后一帧以省上传带宽
     */
    public static ResourceLocation texture(TrdmPisAds.Ad ad, long nowMs, boolean animate) {
        if (ad == null) {
            return staticTexture(DEFAULT_KEY, TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT));
        }
        final ResourceLocation source = ad.texture();
        if (TrdmPisVideo.isVideo(source)) {
            if (!animate) {
                // 远处不解码 / 上传：有最后一帧就用，否则留黑（不回退默认图）
                return TrdmPisVideo.cachedTexture(source);
            }
            final ResourceLocation video = TrdmPisVideo.texture(source);
            return video != null ? video
                    : staticTexture(DEFAULT_KEY, TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT));
        }
        if (TrdmPisAssets.isGif(source)) {
            final ResourceLocation gif = gifTexture(source, nowMs, animate);
            return gif != null ? gif
                    : staticTexture(DEFAULT_KEY, TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT));
        }
        final BufferedImage image = TrdmPisAssets.ad(source);
        return image != null ? staticTexture(source.toString(), image)
                : staticTexture(DEFAULT_KEY, TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT));
    }

    /** 资源包重载 / 退出世界：释放全部媒体贴图，只在渲染线程调用。 */
    public static void invalidateAll() {
        for (final Entry entry : CACHE.values()) {
            release(entry);
        }
        CACHE.clear();
        releaseRetired();
    }

    /** 释放已淘汰贴图（客户端 tick / END 调用，不在渲染中途动 GL）。 */
    public static void releaseRetired() {
        for (final Entry entry : RETIRED) {
            release(entry);
        }
        RETIRED.clear();
        // 只淘汰超时未用的：多屏各放各的广告时不会互相踢掉
        final long now = System.currentTimeMillis();
        final Iterator<Map.Entry<String, Entry>> iterator = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_ENTRIES && iterator.hasNext()) {
            final Entry entry = iterator.next().getValue();
            if (now - entry.lastUsed <= STALE_MS) {
                // 访问顺序即 LRU：队头未过期，后面的只会更新
                break;
            }
            RETIRED.add(entry);
            iterator.remove();
        }
    }

    public static String stats() {
        return "media=" + CACHE.size() + "/" + MAX_ENTRIES;
    }

    private static ResourceLocation staticTexture(String key, BufferedImage image) {
        if (image == null) {
            return null;
        }
        final Entry cached = CACHE.get(key);
        if (cached != null) {
            cached.lastUsed = System.currentTimeMillis();
            return cached.id;
        }
        final NativeImage nativeImage = TrdmPisPixels.create(image);
        // 静态图上传后即释放 CPU 像素（1280 宽 16:9 约 3.5 MiB）
        final StaticTexture texture = new StaticTexture(nativeImage);
        final ResourceLocation id = idFor(key);
        // 同 id 可能还有上一帧淘汰未释放的旧贴图：register 会关闭它，先从 RETIRED 移除以免重复释放
        RETIRED.removeIf(entry -> entry.id.equals(id));
        Minecraft.getInstance().getTextureManager().register(id, texture);
        texture.releasePixels();
        final Entry entry = new Entry(id, texture, null);
        entry.lastUsed = System.currentTimeMillis();
        put(key, entry);
        return id;
    }

    private static ResourceLocation gifTexture(ResourceLocation source, long nowMs, boolean animate) {
        final TrdmPisAssets.Gif gif = TrdmPisAssets.gif(source);
        if (gif == null) {
            return null;
        }
        final String key = source.toString();
        final int frame = gif.frameAt(nowMs);
        Entry entry = CACHE.get(key);
        if (entry == null) {
            final BufferedImage image = gif.frames().get(frame);
            final NativeImage nativeImage = TrdmPisPixels.create(image);
            final DynamicTexture texture = new DynamicTexture(nativeImage);
            texture.setFilter(true, false);
            final ResourceLocation id = idFor(key);
            RETIRED.removeIf(retired -> retired.id.equals(id));
            Minecraft.getInstance().getTextureManager().register(id, texture);
            entry = new Entry(id, texture, nativeImage);
            entry.frame = frame;
            entry.lastUsed = System.currentTimeMillis();
            put(key, entry);
            return id;
        }
        entry.lastUsed = System.currentTimeMillis();
        if (animate && frame != entry.frame) {
            entry.scratch = TrdmPisPixels.fill(entry.image, gif.frames().get(frame), entry.scratch);
            entry.texture.upload();
            entry.frame = frame;
        }
        return entry.id;
    }

    private static ResourceLocation idFor(String key) {
        return IDS.computeIfAbsent(key,
                ignored -> new ResourceLocation(Trdm.MOD_ID, "dynamic/pis_media_" + (textureCounter++)));
    }

    private static void put(String key, Entry entry) {
        final Entry old = CACHE.put(key, entry);
        if (old != null) {
            RETIRED.add(old);
        }
    }

    private static void release(Entry entry) {
        if (entry == null) {
            return;
        }
        Minecraft.getInstance().getTextureManager().release(entry.id);
    }

    /** 释放像素的静态贴图：{@code setPixels(null)} 后 {@code DynamicTexture.close()} 不再 releaseId，故覆写 close 补上。 */
    private static final class StaticTexture extends DynamicTexture {
        private StaticTexture(NativeImage image) {
            super(image);
            setFilter(true, false);
        }

        private void releasePixels() {
            setPixels(null);
        }

        @Override
        public void close() {
            releaseId();
        }
    }
}
