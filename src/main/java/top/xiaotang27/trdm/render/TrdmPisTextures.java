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
 * PIS 的<b>版面层</b>：静态版面（背景 + 到站 + 时钟 + 日期 + 车厢）和跑马灯条。
 *
 * <h2>为什么要按内容共享</h2>
 * 原来每块屏各自持有一张 768×432 的贴图，10 Hz 重画、30 Hz 重合成并上传。离线实测
 * （{@code gradlew benchPis}）一次完整重画 ≈ 10 ms，一块屏一秒就要 300 ms 渲染线程时间，
 * 同屏 4 块就已经不可能 60 fps。
 * <p>
 * 现在：
 * <ul>
 *   <li><b>版面按内容指纹缓存</b>：同一站台的 10 块屏只烘 1 张，只在「分钟数变了 / 换车 /
 *       跨分钟 / 换日期」时重烘（见 {@link TrdmPisPanel#contentKey}）。</li>
 *   <li><b>跑马灯单独一条贴图</b>：文字变化才生成一次，滚动完全靠四边形 UV 平移，
 *       不再为了滚动而重传整张版面。</li>
 *   <li><b>AWT 烘焙挪到后台线程</b>：渲染线程只负责在 {@code WorldRenderEvents.END}
 *       里做一次 GL 上传（按每帧预算），版面内容变化时不会卡帧。</li>
 * </ul>
 * 所有贴图都只在渲染线程创建 / 上传 / 释放；后台线程只做纯 Java 的 AWT 绘制和
 * {@link NativeImage} 内存填充。
 */
public final class TrdmPisTextures {

    /** 版面贴图尺寸（128×72 画布 × 6）。 */
    public static final int PLATE_WIDTH = TrdmPisPanel.CANVAS_WIDTH * 6;
    public static final int PLATE_HEIGHT = TrdmPisPanel.CANVAS_HEIGHT * 6;
    /** 跑马灯贴图的像素密度（画布单位 → 像素）。 */
    private static final int TICKER_SCALE = 6;

    /** 版面缓存上限：同一时刻不同站台/不同内容的屏最多保留这么多张（每张 768×432）。 */
    private static final int MAX_PLATES = 32;
    /** 跑马灯文字缓存上限（每条是一整轮文字的透明贴图）。 */
    private static final int MAX_TICKERS = 32;
    /** 后台烘焙队列上限：屏很多又同时换内容时，超出的请求下一帧再排。 */
    private static final int MAX_JOBS = 64;
    /** 每帧最多上传几张新贴图（一张 768×432 的 GL 上传约 0.3 ms）。 */
    private static final int UPLOADS_PER_FRAME = 3;
    /** 超过缓存上限时，只有「这么久没被任何屏用到」的贴图才允许淘汰。 */
    private static final long STALE_MS = 5000L;
    /** 没人看超过这么久就直接回收（一块屏一分钟换一次内容，历史版本不该一直占显存）。 */
    private static final long IDLE_TRIM_MS = 60_000L;

    private static final Map<String, PlateEntry> PLATES = new LinkedHashMap<>(16, 0.75F, true);
    private static final Map<String, TickerEntry> TICKERS = new LinkedHashMap<>(16, 0.75F, true);
    /** 稳定的贴图 id 池：内容每分钟变一次，不能让 id 无限增长（MTR 会按 id 缓存 RenderType）。 */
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
    /** 每次资源重载 / 换世界 +1：后台算到一半的旧结果直接丢掉。 */
    private static int generation;
    private static int fallbackIdCounter;
    private static long lastBakeNanos;
    private static long totalBakes;

    private TrdmPisTextures() {
    }

    /** 一张烘好的版面。{@code alive} 在贴图被 LRU 淘汰后置 false，持有它的屏下一帧就不再画。 */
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

    /** 一条烘好的跑马灯贴图。 */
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

    /**
     * 渲染线程取版面贴图：命中就返回；没有就排后台烘焙，这一帧返回 null
     * （调用方继续用自己上一张，不会闪黑）。
     */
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

    /** 渲染线程取跑马灯贴图：文字没变就一直用同一张。 */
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

    /**
     * 渲染线程把后台烘好的结果注册成贴图（{@code WorldRenderEvents.END} 调用）。
     * 每帧有预算，避免同一分钟换内容时几十张 768×432 在一次 END 里全传上去。
     */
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
                // 同一内容重复烘好（极少见）先把旧的让出来，id 收回池子复用
                final PlateEntry previous = PLATES.remove(plate.key());
                if (previous != null) {
                    release(previous);
                    FREE_PLATE_IDS.addFirst(previous.id);
                }
                while (PLATES.size() >= MAX_PLATES && evictStalePlate(System.currentTimeMillis(), STALE_MS)) {
                    // 只清没人看的；都还在显示就允许暂时超过上限，避免每帧互相踢掉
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
                    // 同上
                }
                final ResourceLocation id = nextId(FREE_TICKER_IDS, "pis_ticker");
                register(id, ticker.image());
                TICKERS.put(ticker.text(), new TickerEntry(ticker.text(), id, ticker.loopUnits()));
                totalBakes++;
            }
            lastBakeNanos = baked.nanos();
        }
    }

    /** 资源重载 / 换世界：释放所有 PIS 贴图，后台结果作废。只在渲染线程调用。 */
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
        // id 池重建：所有标准 id 都回到池子里（贴图已经释放，可以重新注册）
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

    /** 给 /trdm pisstats 用的简短统计。 */
    public static String stats() {
        return "plates=" + PLATES.size() + "/" + MAX_PLATES
                + " tickers=" + TICKERS.size() + "/" + MAX_TICKERS
                + " queued=" + JOBS.size()
                + " bakes=" + totalBakes
                + " last=" + String.format(java.util.Locale.ROOT, "%.1f", lastBakeNanos / 1_000_000D) + "ms";
    }

    /**
     * 把当前缓存的版面 RenderType 先放进这一帧的 BufferSource。
     * <p>
     * 版面走 opaque 的 {@code beacon_beam}（写深度），广告/跑马灯走 translucent 变体
     * （不写深度）。BufferSource 是按 RenderType 第一次入队的顺序 flush 的；如果某块屏的
     * overlay 类型先入队、它自己的版面类型后入队，后画的版面会盖掉 overlay。
     * 每块屏画内容前先调一次，把所有版面类型排在 overlay 前面。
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

    // ===== 内部实现 =====

    private static void ensureInit() {
        if (initialized) {
            return;
        }
        initialized = true;
        // 字体资源的第一读、Minecraft 资源管理器的读取都必须在渲染线程先做一次；
        // 后台线程只拿已经加载好的 Font / BufferedImage 用。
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
            } catch (Throwable e) {
                Trdm.LOGGER.error("[pis] 后台烘焙失败", e);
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
        // 正常走不到：池子大小和缓存上限一致。留个兜底，避免 NPE。
        return new ResourceLocation(Trdm.MOD_ID, "dynamic/" + prefix + "_fallback_" + (fallbackIdCounter++));
    }

    private static void register(ResourceLocation id, NativeImage image) {
        final long start = System.nanoTime();
        final PisTexture texture = new PisTexture(image);
        Minecraft.getInstance().getTextureManager().register(id, texture);
        // 像素已经进 GPU：CPU 侧不再保留一份（768×432 RGBA ≈ 1.3 MiB/张）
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

    /** 淘汰最久没用的版面（必须确实没人看），把它的 id 还回池子。 */
    private static boolean evictStalePlate(long now, long maxIdleMs) {
        final Iterator<Map.Entry<String, PlateEntry>> iterator = PLATES.entrySet().iterator();
        if (!iterator.hasNext()) {
            return false;
        }
        final PlateEntry entry = iterator.next().getValue();
        // 访问顺序 = 最近使用顺序：队头都不旧，后面更不会旧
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

    /** 客户端 tick 调用：清掉超过上限且没人看的、以及很久没人看的旧贴图。 */
    public static void maintain() {
        final long now = System.currentTimeMillis();
        while (PLATES.size() > MAX_PLATES && evictStalePlate(now, STALE_MS)) {
            // keep trimming
        }
        while (TICKERS.size() > MAX_TICKERS && evictStaleTicker(now, STALE_MS)) {
            // keep trimming
        }
        while (evictStalePlate(now, IDLE_TRIM_MS)) {
            // 历史版本 / 离开视野很久的屏：一分钟没人用就回收
        }
        while (evictStaleTicker(now, IDLE_TRIM_MS)) {
            // 同上
        }
    }

    /**
     * 上传后释放 CPU 像素的 DynamicTexture：{@code setPixels(null)} 之后再 release 时，
     * 原版 {@code DynamicTexture.close()} 不会 releaseId，所以这里补一个覆写。
     */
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

    /** 后台任务：只做纯 Java 的绘制 + NativeImage 内存填充，绝不碰 GL / 资源管理器。 */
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
