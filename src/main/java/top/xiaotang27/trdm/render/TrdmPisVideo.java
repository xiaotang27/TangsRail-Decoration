package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.jcodec.api.awt.AWTFrameGrab;
import org.jcodec.common.DemuxerTrackMeta;
import org.jcodec.common.io.ByteBufferSeekableByteChannel;
import org.jcodec.scale.AWTUtil;
import top.xiaotang27.trdm.Trdm;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PIS 广告的 <b>mp4 播放器</b>（纯 Java 解码，jar 里自带 JCodec，不依赖系统装 ffmpeg）。
 *
 * <h2>为什么贴图放在这里、而不是每块屏各一份</h2>
 * 解码器本来就是按「视频文件」共享的（{@link #CLIPS}），但原来的实现让<b>每块屏</b>
 * 各自把当前帧拷进自己的 NativeImage、各自上传一张贴图：同屏 8 块屏放同一个视频，
 * 每帧就要做 8 次逐像素拷贝 + 8 次 GL 上传，这就是「多放几块屏就卡」的主因。
 * <p>
 * 现在一条视频只有<b>一个解码线程 + 一张贴图</b>：解码线程写当前帧，渲染线程每解出一帧
 * 只上传一次，所有屏都拿同一个 {@link ResourceLocation}。屏的数量不再影响视频的 CPU 开销。
 * <p>
 * 生命周期：渲染线程每帧调 {@link #texture(ResourceLocation)}（会保活），离开视野 4 s 后
 * 由客户端 tick 里的 {@link #sweep()} 关掉解码线程并释放贴图；关贴图必须在渲染线程做。
 */
public final class TrdmPisVideo {

    /** 认这些扩展名是视频。 */
    private static final String[] EXTENSIONS = {".mp4", ".m4v", ".mov"};
    /** 多久没人要帧就停线程、放掉解码器。 */
    private static final long IDLE_MS = 4000L;
    /** 解出来的帧超过这个宽度就缩小（广告区在贴图上只有 720 像素宽，再大纯浪费）。 */
    private static final int MAX_WIDTH = 512;
    /** 视频文件体积上限：整个文件要读进内存给解码器当可寻址通道，太大直接拒掉。 */
    private static final long MAX_VIDEO_BYTES = 64L * 1024 * 1024;
    /** 容器里读不到帧率时的兜底。 */
    private static final float FALLBACK_FPS = 25F;
    /** 同时最多保留几条视频的解码器（多块屏各放各的片子时兜个底）。 */
    private static final int MAX_CLIPS = 4;
    /** 超出上限时，只有「这么久没被任何屏用到」的片子才允许被踢掉。 */
    private static final long EVICT_IDLE_MS = 1000L;

    private static final Map<String, Clip> CLIPS = new HashMap<>();
    /** 每条视频固定一个贴图 id：反复打开 / 关闭也不新增（MTR 按 id 缓存 RenderType）。 */
    private static final Map<String, ResourceLocation> VIDEO_IDS = new HashMap<>();
    /** 读不出来 / 解不出帧的视频，30 s 内别再重试（否则每帧都会重新读一遍文件、起一个线程）。 */
    private static final Map<String, Long> FAILED_UNTIL = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long RETRY_MS = 30_000L;
    /** 本次渲染中被替换掉、等下一次 tick 再释放贴图的解码器（不在渲染中途删 GL 贴图）。 */
    private static final List<Clip> RETIRED = new ArrayList<>();
    /** 视频时长缓存（毫秒）：广告 json 没写 time 时用它当默认显示时长。 */
    private static final Map<String, Long> DURATIONS = new HashMap<>();
    private static int textureCounter;

    private TrdmPisVideo() {
    }

    /**
     * 视频时长（毫秒）；不是视频 / 读不出来返回 -1。
     * 用广告 json 里没写 {@code time} 的片子拿它当默认显示时长。
     */
    public static long durationMs(ResourceLocation location) {
        if (!isVideo(location)) {
            return -1L;
        }
        final String key = location.toString();
        synchronized (DURATIONS) {
            final Long cached = DURATIONS.get(key);
            if (cached != null) {
                return cached;
            }
        }
        long result = -1L;
        try {
            final Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(location);
            if (resource.isPresent()) {
                try (InputStream stream = resource.get().open()) {
                    final byte[] data = stream.readAllBytes();
                    final AWTFrameGrab grab = AWTFrameGrab.createAWTFrameGrab(
                            ByteBufferSeekableByteChannel.readFromByteBuffer(ByteBuffer.wrap(data)));
                    final DemuxerTrackMeta meta = grab.getVideoTrack().getMeta();
                    final int frames = meta.getTotalFrames();
                    final double seconds = meta.getTotalDuration();
                    if (seconds > 0) {
                        result = Math.round(seconds * 1000.0D);
                    } else if (frames > 0) {
                        result = Math.round(frames * 1000.0D / FALLBACK_FPS);
                    }
                }
            }
        } catch (Throwable e) {
            Trdm.LOGGER.warn("[pis] 读不出视频时长 {} : {}", location.getPath(), e.toString());
        }
        synchronized (DURATIONS) {
            DURATIONS.put(key, result);
        }
        return result;
    }

    /** 这个资源是不是视频。 */
    public static boolean isVideo(ResourceLocation location) {
        if (location == null || !top.xiaotang27.trdm.TrdmConfig.pisVideoEnabled()) {
            return false;
        }
        // 资源路径在 ResourceLocation 里一定是小写，不用每帧 toLowerCase 造字符串
        final String path = location.getPath();
        for (final String extension : EXTENSIONS) {
            if (path.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 当前这一帧的贴图（渲染线程）。第一帧还没解出来返回 {@code null}，调用方这一帧先不画广告。
     * 同一条视频的所有屏返回同一个 {@link ResourceLocation}。
     */
    public static ResourceLocation texture(ResourceLocation location) {
        final Clip clip = clip(location);
        if (clip == null) {
            return null;
        }
        clip.touch();
        return clip.upload();
    }

    /** 已经上传过的最后一帧；不启动解码、不保活（远处 LOD 用）。 */
    public static ResourceLocation cachedTexture(ResourceLocation location) {
        if (!isVideo(location)) {
            return null;
        }
        final Clip clip = CLIPS.get(location.toString());
        return clip == null || clip.closed ? null : clip.textureId;
    }

    /**
     * 关掉没人看的解码器并释放贴图。<b>客户端 tick 调用</b>（主线程 = 渲染线程），
     * 不在世界渲染中途动 GL 贴图。
     */
    public static void sweep() {
        final long now = System.currentTimeMillis();
        // 先释放上一帧里被替换掉的贴图（那时还在渲染中途，不能删）
        for (final Clip clip : RETIRED) {
            clip.closed = true;
            clip.releaseTexture();
        }
        RETIRED.clear();
        FAILED_UNTIL.entrySet().removeIf(entry -> now >= entry.getValue());
        final List<Clip> release = new ArrayList<>();
        final java.util.Iterator<Map.Entry<String, Clip>> iterator = CLIPS.entrySet().iterator();
        while (iterator.hasNext()) {
            final Clip clip = iterator.next().getValue();
            if (clip.closed || now - clip.lastRequest > IDLE_MS) {
                iterator.remove();
                release.add(clip);
            }
        }
        for (final Clip clip : release) {
            clip.closed = true;
            clip.releaseTexture();
        }
    }

    /** 资源包重载 / 退出世界 / 关掉视频开关时全部关掉（渲染线程）。 */
    public static void clear() {
        for (final Clip clip : CLIPS.values()) {
            clip.closed = true;
            clip.releaseTexture();
        }
        CLIPS.clear();
        for (final Clip clip : RETIRED) {
            clip.closed = true;
            clip.releaseTexture();
        }
        RETIRED.clear();
        FAILED_UNTIL.clear();
    }

    /** 有几个解码器还活着（调试用）。 */
    public static int activeClips() {
        return CLIPS.size();
    }

    /** 给 /trdm pisstats 用的简短统计。 */
    public static String stats() {
        int textures = 0;
        for (final Clip clip : CLIPS.values()) {
            if (clip.textureId != null) {
                textures++;
            }
        }
        return "clips=" + CLIPS.size() + "/" + MAX_CLIPS + " textures=" + textures;
    }

    // ===== 内部实现 =====

    private static Clip clip(ResourceLocation location) {
        if (!isVideo(location)) {
            return null;
        }
        final String key = location.toString();
        final long now = System.currentTimeMillis();
        final Long failedUntil = FAILED_UNTIL.get(key);
        if (failedUntil != null) {
            if (now < failedUntil) {
                return null;
            }
            FAILED_UNTIL.remove(key);
        }
        final Clip existing = CLIPS.get(key);
        if (existing != null && !existing.closed) {
            return existing;
        }
        if (existing != null) {
            CLIPS.remove(key);
            existing.closed = true;
            RETIRED.add(existing);
        }
        // 上限之外只踢「确实没人用」的：刚切广告时新旧两条会短暂并存
        if (CLIPS.size() >= MAX_CLIPS) {
            Clip oldest = null;
            for (final Clip candidate : CLIPS.values()) {
                if (now - candidate.lastRequest <= EVICT_IDLE_MS) {
                    continue;
                }
                if (oldest == null || candidate.lastRequest < oldest.lastRequest) {
                    oldest = candidate;
                }
            }
            if (oldest != null) {
                CLIPS.values().remove(oldest);
                oldest.closed = true;
                RETIRED.add(oldest);
            }
        }
        final Clip created = Clip.create(location, key);
        if (created == null) {
            FAILED_UNTIL.put(key, now + RETRY_MS);
            return null;
        }
        CLIPS.put(key, created);
        return created;
    }

    /** 一条视频的解码状态；只有 {@link #clip(ResourceLocation)} 会创建它。 */
    private static final class Clip {

        /** 资源路径（{@link #VIDEO_IDS} 的键）。 */
        private final String key;
        private final byte[] data;
        /** 当前帧；解码线程写、渲染线程读，所以是 volatile。 */
        volatile BufferedImage current;
        /** 每出一帧 +1，用来判断要不要重新上传贴图。 */
        volatile int frameSeq;
        volatile long lastRequest = System.currentTimeMillis();
        volatile boolean closed;

        /** 以下字段只在渲染线程读写。 */
        private DynamicTexture texture;
        /** 所有屏共用这张贴图的 id。 */
        private ResourceLocation textureId;
        private NativeImage nativeImage;
        private int[] scratch;
        private int uploadedSeq = -1;

        private Clip(String key, byte[] data) {
            this.key = key;
            this.data = data;
        }

        static Clip create(ResourceLocation location, String key) {
            try {
                final Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(location);
                if (resource.isEmpty()) {
                    Trdm.LOGGER.warn("[pis] 找不到视频 {}", location);
                    return null;
                }
                final byte[] data;
                try (InputStream stream = resource.get().open()) {
                    data = stream.readAllBytes();
                }
                if (data.length == 0) {
                    Trdm.LOGGER.warn("[pis] 视频 {} 是空文件", location.getPath());
                    return null;
                }
                if (data.length > MAX_VIDEO_BYTES) {
                    Trdm.LOGGER.warn("[pis] 视频 {} 太大（{} MB），跳过不播（上限 {} MB）",
                            location.getPath(), data.length / (1024 * 1024), MAX_VIDEO_BYTES / (1024 * 1024));
                    return null;
                }
                final Clip clip = new Clip(key, data);
                final Thread worker = new Thread(clip::run, "trdm-pis-video");
                worker.setDaemon(true);
                worker.setPriority(Thread.MIN_PRIORITY + 1);
                worker.start();
                return clip;
            } catch (Exception e) {
                Trdm.LOGGER.warn("[pis] 读不了视频 {} : {}", location, e.toString());
                return null;
            }
        }

        void touch() {
            lastRequest = System.currentTimeMillis();
        }

        /**
         * 把最新一帧传到贴图上（渲染线程）。帧没变就直接返回旧的 id；
         * 一块屏调一次和十块屏调一次，实际上传次数一样（第二次起 seq 没变）。
         */
        ResourceLocation upload() {
            final BufferedImage frame = current;
            if (frame == null) {
                return null;
            }
            final int seq = frameSeq;
            final boolean sameSize = nativeImage != null && texture != null
                    && nativeImage.getWidth() == frame.getWidth()
                    && nativeImage.getHeight() == frame.getHeight();
            if (sameSize) {
                if (seq != uploadedSeq) {
                    scratch = TrdmPisPixels.fill(nativeImage, frame, scratch);
                    texture.upload();
                    uploadedSeq = seq;
                }
                return textureId;
            }
            releaseTexture();
            nativeImage = new NativeImage(NativeImage.Format.RGBA, frame.getWidth(), frame.getHeight(), false);
            scratch = TrdmPisPixels.fill(nativeImage, frame, null);
            texture = new DynamicTexture(nativeImage);
            texture.setFilter(true, false);
            final ResourceLocation id = VIDEO_IDS.computeIfAbsent(key,
                    ignored -> new ResourceLocation(Trdm.MOD_ID, "dynamic/pis_video_" + (textureCounter++)));
            // 同一个 id 可能还有一个上帧淘汰、尚未释放的旧贴图：
            // 让 register 关掉它，别再让 RETIRED 把它当新贴图释放掉。
            for (final java.util.Iterator<Clip> iterator = RETIRED.iterator(); iterator.hasNext(); ) {
                final Clip retired = iterator.next();
                if (retired != this && id.equals(retired.textureId)) {
                    retired.textureId = null;
                    retired.texture = null;
                    retired.nativeImage = null;
                    iterator.remove();
                }
            }
            textureId = id;
            Minecraft.getInstance().getTextureManager().register(textureId, texture);
            uploadedSeq = seq;
            return textureId;
        }

        /** 释放贴图（渲染线程；解码线程绝不碰 GL）。 */
        void releaseTexture() {
            if (textureId != null) {
                Minecraft.getInstance().getTextureManager().release(textureId);
                textureId = null;
                texture = null;
                nativeImage = null;   // DynamicTexture.close() 已经关掉这张 NativeImage
            } else if (nativeImage != null) {
                nativeImage.close();
                nativeImage = null;
            }
            scratch = null;
            uploadedSeq = -1;
        }

        /**
         * 解码线程：自己按帧率走时钟。
         * <p>
         */
        private void run() {
            try {
                final AWTFrameGrab grab = AWTFrameGrab.createAWTFrameGrab(
                        ByteBufferSeekableByteChannel.readFromByteBuffer(ByteBuffer.wrap(data)));
                float fps = FALLBACK_FPS;
                try {
                    final DemuxerTrackMeta meta = grab.getVideoTrack().getMeta();
                    final int frames = meta.getTotalFrames();
                    final double seconds = meta.getTotalDuration();
                    if (frames > 0 && seconds > 0) {
                        final float measured = (float) (frames / seconds);
                        if (measured >= 1F && measured <= 120F) {
                            fps = measured;
                        }
                    }
                } catch (Exception ignored) {
                    // 读不到元数据就用兜底帧率
                }
                Trdm.LOGGER.info("[pis] 开始播视频（{} 帧/秒，{} KB）", fps, data.length / 1024);

                long passStart = System.currentTimeMillis();
                int decoded = 0;
                int emptyReads = 0;
                org.jcodec.api.PictureWithMetadata pending = null;
                double pendingTimestamp = 0.0D;
                while (!closed) {
                    final long now = System.currentTimeMillis();
                    if (now - lastRequest > IDLE_MS) {
                        break;
                    }
                    // 先取一帧（含它自己的时间戳），再按「这一帧该在什么时候出现」等
                    if (pending == null) {
                        final org.jcodec.api.PictureWithMetadata next = grab.getNativeFrameWithMetadata();
                        if (next == null || next.getPicture() == null) {
                            if (++emptyReads > 3) {
                                // 连着读到空帧，说明这个文件一帧都解不出来，别在这儿空转
                                Trdm.LOGGER.warn("[pis] 视频解不出任何帧（{} KB），停止播放，改用默认广告图",
                                        data.length / 1024);
                                FAILED_UNTIL.put(key, System.currentTimeMillis() + RETRY_MS);
                                break;
                            }
                            // 片尾：回开头，重新计时，广告是循环播的
                            decoded = 0;
                            passStart = System.currentTimeMillis();
                            grab.seekToFrameSloppy(0);
                            continue;
                        }
                        emptyReads = 0;
                        pending = next;
                        // 用容器里这一帧自己的时间戳排程：变帧率（手机录屏/VFR）的片子
                        // 按「帧号 / 平均帧率」推会一快一慢，看着就像抽搐
                        double timestamp = next.getTimestamp();
                        if (Double.isNaN(timestamp) || timestamp < 0 || timestamp > 6000) {
                            timestamp = decoded / (double) fps;
                        }
                        pendingTimestamp = timestamp;
                    }
                    final long dueAt = passStart + Math.round(pendingTimestamp * 1000.0D);
                    final long behind = now - dueAt;
                    if (behind < -1L) {
                        // 细粒度等待：一次睡 50ms 会被系统时钟粒度放大，帧间距就抖了
                        Thread.sleep(Math.min(5L, Math.max(1L, (-behind) / 2L)));
                        continue;
                    }
                    if (behind > 500L) {
                        // 卡了一下（GC / 加载区块）：把整条时间轴往后挪，避免连发一串帧
                        passStart += behind;
                    }
                    current = scale(AWTUtil.toBufferedImage(pending.getPicture()));
                    frameSeq++;
                    pending = null;
                    decoded++;
                }
            } catch (Throwable e) {
                Trdm.LOGGER.warn("[pis] 视频解码失败: {}", e.toString());
                FAILED_UNTIL.put(key, System.currentTimeMillis() + RETRY_MS);
            } finally {
                closed = true;
                current = null;
            }
        }

        /** 统一解成 TYPE_INT_ARGB：渲染线程拷像素时 getRGB 是纯内存拷贝，不用再做色彩模型转换。 */
        private BufferedImage scale(BufferedImage source) {
            final int targetWidth = source.getWidth() <= MAX_WIDTH
                    ? source.getWidth()
                    : MAX_WIDTH;
            final int targetHeight = Math.max(1, Math.round(
                    source.getHeight() * (targetWidth / (float) source.getWidth())));
            final BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
            final Graphics2D graphics = target.createGraphics();
            try {
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
            } finally {
                graphics.dispose();
            }
            return target;
        }
    }
}
