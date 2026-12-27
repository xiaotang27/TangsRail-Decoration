package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import top.xiaotang27.trdm.Trdm;

import java.awt.image.BufferedImage;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * PIS 版面层：静态版面（背景、到站、时钟、日期、车厢）与跑马灯条。
 * <p>版面按内容指纹缓存，同站台多屏共用，仅在分钟数 / 车次 / 日期等变化时重烘（{@link TrdmPisPanel#contentKey}）；跑马灯单独贴图，滚动只平移 UV。
 * 贴图只在渲染线程创建 / 上传 / 释放；AWT 烘焙与 {@link NativeImage} 填充在后台线程，渲染线程仅在 {@code WorldRenderEvents.END} 按预算上传。
 */
public final class TrdmPisTextures {

    /** 版面贴图尺寸：128×72 画布 × 6。 */
    public static final int PLATE_WIDTH = TrdmPisPanel.CANVAS_WIDTH * 6;
    public static final int PLATE_HEIGHT = TrdmPisPanel.CANVAS_HEIGHT * 6;
    /** 跑马灯像素密度（画布单位 → 像素）。 */
    private static final int TICKER_SCALE = 6;

    /** 版面缓存上限（每张 768×432）。 */
    private static final int MAX_PLATES = 32;
    /** 跑马灯文字缓存上限（每条为一整轮文字）。 */
    private static final int MAX_TICKERS = 32;
    /** 后台烘焙队列上限；队满时请求被丢弃，下一帧再排。 */
    private static final int MAX_JOBS = 64;
    /** 每帧最多上传的新贴图数（768×432 上传约 0.3 ms/张）。 */
    private static final int UPLOADS_PER_FRAME = 3;
    /** 超限时只淘汰超过这么久（毫秒）未用的贴图。 */
    private static final long STALE_MS = 5000L;
    /** 超过这么久（毫秒）未用即回收，避免旧内容长期占显存。 */
    private static final long IDLE_TRIM_MS = 60_000L;

    private static final Map<String, PlateEntry> PLATES = new LinkedHashMap<>(16, 0.75F, true);
    private static final Map<String, TickerEntry> TICKERS = new LinkedHashMap<>(16, 0.75F, true);
    /** 稳定的贴图 id 池：id 不能随内容无限增长（MTR 按 id 缓存 RenderType）。 */
    private static final java.util.Deque<ResourceLocation> FREE_PLATE_IDS = new java.util.ArrayDeque<>();
    private static final java.util.Deque<ResourceLocation> FREE_TICKER_IDS = new java.util.ArrayDeque<>();
    private static final Set<String> PLATE_PENDING = new LinkedHashSet<>();
    private static final Set<String> TICKER_PENDING = new LinkedHashSet<>();
    private static final Set<String> PLATE_FAILED = new LinkedHashSet<>();
    private static final Set<String> TICKER_FAILED = new LinkedHashSet<>();
    private static final LinkedBlockingQueue<Job> JOBS = new LinkedBlockingQueue<>(MAX_JOBS);
    private static final ConcurrentLinkedQueue<Baked> DONE = new ConcurrentLinkedQueue<>();

    private static boolean initialized;
    private static boolean idsReady;
    private static Thread worker;
    /** 资源重载 / 换世界时 +1；generation 不匹配的后台结果丢弃。 */
    private static int generation;
    private static int fallbackIdCounter;
    private static long lastBakeNanos;
    private static long totalBakes;

    private TrdmPisTextures() {
    }

    /** 烘好的版面；{@code alive} 在贴图被淘汰后置 false，屏下一帧起不再绘制。 */
    static final class PlateEntry {
        final String key;
        final ResourceLocation id;
        volatile boolean alive = true;
        long lastUsed;

        private PlateEntry(String key, ResourceLocation id) {
            this.key = key;
            this.id = id;
            this.lastUsed = System.currentTimeMillis();
        }
    }

    static final class TickerEntry {
        final String text;
        final ResourceLocation id;
        final float loopUnits;
        volatile boolean alive = true;
        long lastUsed;

        private TickerEntry(String text, ResourceLocation id, float loopUnits) {
            this.text = text;
            this.id = id;
            this.loopUnits = loopUnits;
            this.lastUsed = System.currentTimeMillis();
        }
    }

    /** 渲染线程取版面贴图：命中即返回；否则排队烘焙并返回 null，调用方继续用上一张。 */
    static PlateEntry plate(String key, TrdmPisPanel.View view) {
        ensureInit();
        final PlateEntry cached = PLATES.get(key);
        if (cached != null) {
            cached.lastUsed = System.currentTimeMillis();
            return cached;
        }
        if (PLATE_FAILED.contains(key)) {
            return null;
        }
        if (PLATE_PENDING.add(key)) {
            final boolean queued = JOBS.offer(new PlateJob(key, view, Images.capture(), generation));
            if (!queued) {
                PLATE_PENDING.remove(key);
            }
        }
        return null;
    }

    static TickerEntry ticker(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        ensureInit();
        final TickerEntry cached = TICKERS.get(text);
        if (cached != null) {
            cached.lastUsed = System.currentTimeMillis();
            return cached;
        }
        if (TICKER_FAILED.contains(text)) {
            return null;
        }
        if (TICKER_PENDING.add(text)) {
            final boolean queued = JOBS.offer(new TickerJob(text, generation));
            if (!queued) {
                TICKER_PENDING.remove(text);
            }
        }
        return null;
    }

    /** 渲染线程注册后台烘好的贴图（{@code WorldRenderEvents.END} 调用）；每帧有上传预算，避免跨分钟时几十张 768×432 一次全传。 */
    public static void uploadPending() {
        for (int uploaded = 0; uploaded < UPLOADS_PER_FRAME; uploaded++) {
            final Baked baked = DONE.poll();
            if (baked == null) {
                return;
            }
            if (baked.generation() != generation) {
                baked.close();
                continue;
            }
            if (baked instanceof BakedPlate plate) {
                PLATE_PENDING.remove(plate.key());
                if (plate.image() == null) {
                    PLATE_FAILED.add(plate.key());
                    continue;
                }
                // 同内容重复烘好（极少见）：先释放旧条目并回收 id
                final PlateEntry previous = PLATES.remove(plate.key());
                if (previous != null) {
                    release(previous);
                    FREE_PLATE_IDS.addFirst(previous.id);
                }
                while (PLATES.size() >= MAX_PLATES && evictStalePlate(System.currentTimeMillis(), STALE_MS)) {
                    // 只清没人用的；都在显示时允许暂时超限，避免互相踢掉
                }
                final ResourceLocation id = nextId(FREE_PLATE_IDS, "pis_plate");
                register(id, plate.image());
                PLATES.put(plate.key(), new PlateEntry(plate.key(), id));
                totalBakes++;
            } else if (baked instanceof BakedTicker ticker) {
                TICKER_PENDING.remove(ticker.text());
                if (ticker.image() == null) {
                    TICKER_FAILED.add(ticker.text());
                    continue;
                }
                final TickerEntry previous = TICKERS.remove(ticker.text());
                if (previous != null) {
                    release(previous);
                    FREE_TICKER_IDS.addFirst(previous.id);
                }
                while (TICKERS.size() >= MAX_TICKERS && evictStaleTicker(System.currentTimeMillis(), STALE_MS)) {
                }
                final ResourceLocation id = nextId(FREE_TICKER_IDS, "pis_ticker");
                register(id, ticker.image());
                TICKERS.put(ticker.text(), new TickerEntry(ticker.text(), id, ticker.loopUnits()));
                totalBakes++;
            }
            lastBakeNanos = baked.nanos();
        }
    }

    /** 资源重载 / 换世界：释放全部贴图并作废后台结果，只在渲染线程调用。 */
    public static void invalidateAll() {
        generation++;
        for (final PlateEntry entry : PLATES.values()) {
            release(entry);
        }
        PLATES.clear();
        for (final TickerEntry entry : TICKERS.values()) {
            release(entry);
        }
        TICKERS.clear();
        PLATE_PENDING.clear();
        TICKER_PENDING.clear();
        PLATE_FAILED.clear();
        TICKER_FAILED.clear();
        idsReady = true;
        FREE_PLATE_IDS.clear();
        for (int index = 0; index < MAX_PLATES; index++) {
            FREE_PLATE_IDS.addLast(new ResourceLocation(Trdm.MOD_ID, "dynamic/pis_plate_" + index));
        }
        FREE_TICKER_IDS.clear();
        for (int index = 0; index < MAX_TICKERS; index++) {
            FREE_TICKER_IDS.addLast(new ResourceLocation(Trdm.MOD_ID, "dynamic/pis_ticker_" + index));
        }
        JOBS.clear();
        Baked baked;
        while ((baked = DONE.poll()) != null) {
            baked.close();
        }
    }

    public static String stats() {
        return "plates=" + PLATES.size() + "/" + MAX_PLATES
                + " tickers=" + TICKERS.size() + "/" + MAX_TICKERS
                + " queued=" + JOBS.size()
                + " bakes=" + totalBakes
                + " last=" + String.format(java.util.Locale.ROOT, "%.1f", lastBakeNanos / 1_000_000D) + "ms";
    }

    /**
     * 把缓存的版面 RenderType 预先放入本帧 BufferSource。
     * <p>版面走写深度的 opaque {@code beacon_beam}，广告 / 跑马灯走不写深度的 translucent 变体；BufferSource 按 RenderType 首次入队顺序 flush，
     * 若 overlay 先入队、版面后入队，后画的版面会盖掉 overlay。故每块屏画内容前先调用，把所有版面类型排在 overlay 前。
     */
    static void primePlateRenderTypes(net.minecraft.client.renderer.MultiBufferSource buffers) {
        if (PLATES.isEmpty()) {
            return;
        }
        for (final PlateEntry entry : PLATES.values()) {
            if (entry.alive) {
                buffers.getBuffer(mtr.render.MoreRenderLayers.getLight(entry.id, false));
            }
        }
    }

    private static void ensureInit() {
        if (initialized) {
            return;
        }
        initialized = true;
        // 字体与资源管理器的首次读取须在渲染线程完成；后台线程只用已加载的 Font / BufferedImage
        TrdmPisAssets.image(TrdmPisAssets.BACKGROUND);
        TrdmPisAssets.image(TrdmPisAssets.CAR_HEAD);
        TrdmPisAssets.image(TrdmPisAssets.CAR_MIDDLE);
        TrdmPisAssets.image(TrdmPisAssets.CAR_TAIL);
        TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT);
        TrdmHeaderTextures.pisFont(24F);
        TrdmHeaderTextures.pisInkRatio();
        ensureIds();

        worker = new Thread(TrdmPisTextures::work, "trdm-pis-bake");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY + 1);
        worker.start();
    }

    private static void ensureIds() {
        if (idsReady) {
            return;
        }
        idsReady = true;
        for (int index = 0; index < MAX_PLATES; index++) {
            FREE_PLATE_IDS.addLast(new ResourceLocation(Trdm.MOD_ID, "dynamic/pis_plate_" + index));
        }
        for (int index = 0; index < MAX_TICKERS; index++) {
            FREE_TICKER_IDS.addLast(new ResourceLocation(Trdm.MOD_ID, "dynamic/pis_ticker_" + index));
        }
    }

    private static void work() {
        while (true) {
            final Job job;
            try {
                job = JOBS.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            Baked baked;
            try {
                baked = job.bake();
            } catch (Throwable ignored) {
                baked = job.failure();
            }
            if (baked != null) {
                DONE.add(baked);
            }
        }
    }

    private static ResourceLocation nextId(java.util.Deque<ResourceLocation> freeIds, String prefix) {
        final ResourceLocation id = freeIds.pollFirst();
        if (id != null) {
            return id;
        }
        // 兜底（正常不会走到）：避免 NPE
        return new ResourceLocation(Trdm.MOD_ID, "dynamic/" + prefix + "_fallback_" + (fallbackIdCounter++));
    }

    private static void register(ResourceLocation id, NativeImage image) {
        final long start = System.nanoTime();
        final PisTexture texture = new PisTexture(image);
        Minecraft.getInstance().getTextureManager().register(id, texture);
        // 像素已进 GPU，释放 CPU 副本（768×432 RGBA ≈ 1.3 MiB/张）
        texture.releasePixels();
        lastBakeNanos = System.nanoTime() - start;
    }

    private static void release(PlateEntry entry) {
        if (entry != null) {
            entry.alive = false;
            Minecraft.getInstance().getTextureManager().release(entry.id);
        }
    }

    private static void release(TickerEntry entry) {
        if (entry != null) {
            entry.alive = false;
            Minecraft.getInstance().getTextureManager().release(entry.id);
        }
    }

    private static boolean evictStalePlate(long now, long maxIdleMs) {
        final Iterator<Map.Entry<String, PlateEntry>> iterator = PLATES.entrySet().iterator();
        if (!iterator.hasNext()) {
            return false;
        }
        final PlateEntry entry = iterator.next().getValue();
        // 访问顺序即 LRU：队头未过期，后面的只会更新
        if (now - entry.lastUsed <= maxIdleMs) {
            return false;
        }
        iterator.remove();
        release(entry);
        FREE_PLATE_IDS.addFirst(entry.id);
        return true;
    }

    private static boolean evictStaleTicker(long now, long maxIdleMs) {
        final Iterator<Map.Entry<String, TickerEntry>> iterator = TICKERS.entrySet().iterator();
        if (!iterator.hasNext()) {
            return false;
        }
        final TickerEntry entry = iterator.next().getValue();
        if (now - entry.lastUsed <= maxIdleMs) {
            return false;
        }
        iterator.remove();
        release(entry);
        FREE_TICKER_IDS.addFirst(entry.id);
        return true;
    }

    /** 客户端 tick：清理超限且闲置的旧贴图。 */
    public static void maintain() {
        final long now = System.currentTimeMillis();
        while (PLATES.size() > MAX_PLATES && evictStalePlate(now, STALE_MS)) {
        }
        while (TICKERS.size() > MAX_TICKERS && evictStaleTicker(now, STALE_MS)) {
        }
        while (evictStalePlate(now, IDLE_TRIM_MS)) {
        }
        while (evictStaleTicker(now, IDLE_TRIM_MS)) {
        }
    }

    /** 上传后释放 CPU 像素的 DynamicTexture：{@code setPixels(null)} 后 {@code close()} 不再 releaseId，故覆写 close 补上。 */
    private static final class PisTexture extends DynamicTexture {
        private PisTexture(NativeImage image) {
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

    /** 后台任务：只做纯 Java 绘制与 NativeImage 填充，不碰 GL / 资源管理器。 */
    private interface Job {
        Baked bake();

        Baked failure();
    }

    private record Images(BufferedImage background, BufferedImage head, BufferedImage middle, BufferedImage tail) {

        static Images capture() {
            return new Images(
                    TrdmPisAssets.image(TrdmPisAssets.BACKGROUND),
                    TrdmPisAssets.image(TrdmPisAssets.CAR_HEAD),
                    TrdmPisAssets.image(TrdmPisAssets.CAR_MIDDLE),
                    TrdmPisAssets.image(TrdmPisAssets.CAR_TAIL));
        }
    }

    private record PlateJob(String key, TrdmPisPanel.View view, Images images, int generation) implements Job {

        @Override
        public Baked bake() {
            final long start = System.nanoTime();
            final BufferedImage image = new BufferedImage(PLATE_WIDTH, PLATE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
            TrdmPisPanel.renderBaseInto(image, view, images.background(), images.head(), images.middle(), images.tail());
            final NativeImage nativeImage = TrdmPisPixels.create(image);
            return new BakedPlate(key, nativeImage, generation, System.nanoTime() - start);
        }

        @Override
        public Baked failure() {
            return new BakedPlate(key, null, generation, 0L);
        }
    }

    private record TickerJob(String text, int generation) implements Job {

        @Override
        public Baked bake() {
            final long start = System.nanoTime();
            final TrdmPisPanel.TickerStrip strip = TrdmPisPanel.renderTickerStrip(text, TICKER_SCALE);
            final NativeImage nativeImage = TrdmPisPixels.create(strip.image());
            return new BakedTicker(text, strip.loopUnits(), nativeImage, generation, System.nanoTime() - start);
        }

        @Override
        public Baked failure() {
            return new BakedTicker(text, 0F, null, generation, 0L);
        }
    }

    private interface Baked {
        int generation();

        NativeImage image();

        long nanos();

        void close();
    }

    private record BakedPlate(String key, NativeImage image, int generation, long nanos) implements Baked {

        @Override
        public void close() {
            if (image != null) {
                image.close();
            }
        }
    }

    private record BakedTicker(String text, float loopUnits, NativeImage image, int generation, long nanos)
            implements Baked {

        @Override
        public void close() {
            if (image != null) {
                image.close();
            }
        }
    }
}
