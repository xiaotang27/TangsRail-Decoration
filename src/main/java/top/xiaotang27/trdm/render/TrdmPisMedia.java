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
 * PIS 广告区的<b>媒体层</b>：mp4 / gif / 静态图都从这里取一张贴图，<b>所有屏共用</b>。
 *
 * <ul>
 *   <li>mp4：贴图和解码器都在 {@link TrdmPisVideo}，同一条视频只有一张贴图；</li>
 *   <li>gif：整段帧只解一次，按时间算当前帧，<b>一张贴图</b>，所有屏同步；</li>
 *   <li>png：加载一次、上传一次，之后一直是同一张静态贴图。</li>
 * </ul>
 * 原来每块屏各自持有一份视频贴图，同屏 N 块屏就是 N 倍的上传和显存；现在与屏数无关。
 * <p>
 * 只在渲染线程调用。
 */
public final class TrdmPisMedia {

    /** 媒体贴图缓存上限（一个站台的广告轮播一般只有几张）。 */
    private static final int MAX_ENTRIES = 8;
    /** 超过上限时，只有「这么久没被任何屏用到」的贴图才允许淘汰。 */
    private static final long STALE_MS = 5000L;

    private static final Map<String, Entry> CACHE = new LinkedHashMap<>(8, 0.75F, true);
    /** 每个广告源固定一个贴图 id，反复出现也不新增（MTR 按 id 缓存 RenderType）。 */
    private static final Map<String, ResourceLocation> IDS = new java.util.HashMap<>();
    /** 被 LRU 淘汰、等下一次 tick 再释放的贴图（不在渲染中途删 GL 贴图）。 */
    private static final java.util.List<Entry> RETIRED = new java.util.ArrayList<>();
    /** 默认广告（资源包没给广告时）的缓存键。 */
    private static final String DEFAULT_KEY = TrdmPisAssets.DIRECTORY + TrdmPisAssets.AD_DEFAULT + ".png";
    private static int textureCounter;

    private TrdmPisMedia() {
    }

    private static final class Entry {
        private final ResourceLocation id;
        /** 静态图上传后释放像素，所以是 null；gif 需要保留像素逐帧更新。 */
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
     * 广告区当前该用的贴图。
     *
     * @param ad      当前广告（{@code null} = 没广告，用内置默认图）
     * @param nowMs   当前时间（gif 取帧用）
     * @param animate 是否允许更新动态内容：远处的小屏只显示最后一帧，省下上传带宽
     */
    public static ResourceLocation texture(TrdmPisAds.Ad ad, long nowMs, boolean animate) {
        if (ad == null) {
            return staticTexture(DEFAULT_KEY, TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT));
        }
        final ResourceLocation source = ad.texture();
        if (TrdmPisVideo.isVideo(source)) {
            if (!animate) {
                // 远处不再解码/上传：有最后一张就用，没有就让广告区留黑（不闪默认图）
                return TrdmPisVideo.cachedTexture(source);
            }
            final ResourceLocation video = TrdmPisVideo.texture(source);
            // 视频第一帧还没解出来时退回默认广告图（和旧行为一致）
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

    /** 资源包重载 / 退出世界：释放所有媒体贴图。只在渲染线程调用。 */
    public static void invalidateAll() {
        for (final Entry entry : CACHE.values()) {
            release(entry);
        }
        CACHE.clear();
        releaseRetired();
    }

    /** 把 LRU 淘汰的贴图真正释放掉（客户端 tick / END 调用，不在渲染中途动 GL）。 */
    public static void releaseRetired() {
        for (final Entry entry : RETIRED) {
            release(entry);
        }
        RETIRED.clear();
        // 超过上限时只清「确实没人看」的：多块屏各放各的广告时不会每帧互相踢掉
        final long now = System.currentTimeMillis();
        final Iterator<Map.Entry<String, Entry>> iterator = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_ENTRIES && iterator.hasNext()) {
            final Entry entry = iterator.next().getValue();
            if (now - entry.lastUsed <= STALE_MS) {
                // 访问顺序 = 最近使用顺序：队头都还新，后面只会更新
                break;
            }
            RETIRED.add(entry);
            iterator.remove();
        }
    }

    /** 给 /trdm pisstats 用的简短统计。 */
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
        // 静态图不会再变：上传完就释放 CPU 像素（16:9 的 1280 宽图约 3.5 MiB）
        final StaticTexture texture = new StaticTexture(nativeImage);
        final ResourceLocation id = idFor(key);
        // 同一个 id 可能还有一个上帧淘汰、尚未释放的旧贴图：register 会关掉它，别再重复释放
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

    /**
     * 上传后释放 CPU 像素的静态贴图。{@code setPixels(null)} 之后再 release 时，
     * 原版 {@code DynamicTexture.close()} 不会 releaseId，所以补一个覆写。
     */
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
