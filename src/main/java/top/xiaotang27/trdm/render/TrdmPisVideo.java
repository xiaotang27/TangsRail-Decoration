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
 * PIS 广告 MP4 播放器：纯 Java JCodec 解码，不依赖系统 ffmpeg。
 * 每条视频共用解码线程和贴图：渲染线程每有新帧只上传一次，各屏共用 ResourceLocation，避免逐屏拷贝和重复 GL 上传。
 * texture() 调用会保活；离开视野 4 s 由客户端 tick 的 sweep() 停线程并释放贴图（仅渲染线程）。
 */
public final class TrdmPisVideo {

    private static final String[] EXTENSIONS = {".mp4", ".m4v", ".mov"};
    /** 无请求这么久后停线程、释放解码器。 */
    private static final long IDLE_MS = 4000L;
    /** 解码帧宽度上限（像素）；广告区在贴图中仅 720 像素宽，过大纯属浪费。 */
    private static final int MAX_WIDTH = 512;
    /** 视频文件大小上限：整文件读入内存供解码器随机访问，过大直接拒绝。 */
    private static final long MAX_VIDEO_BYTES = 64L * 1024 * 1024;
    private static final float FALLBACK_FPS = 25F;
    private static final int MAX_CLIPS = 4;
    /** 超限淘汰只清理这么长时间未被任何屏使用的视频。 */
    private static final long EVICT_IDLE_MS = 1000L;

    private static final Map<String, Clip> CLIPS = new HashMap<>();
    /** 每条视频固定一个贴图 id，反复开关不新增（MTR 按 id 缓存 RenderType）。 */
    private static final Map<String, ResourceLocation> VIDEO_IDS = new HashMap<>();
    /** 读取或解码失败的视频 30 s 内不重试，避免每帧重新读文件、起线程。 */
    private static final Map<String, Long> FAILED_UNTIL = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long RETRY_MS = 30_000L;
    /** 被替换、待下个 tick 释放贴图的解码器；不在渲染中途删除 GL 贴图。 */
    private static final List<Clip> RETIRED = new ArrayList<>();
    /** 视频时长缓存（毫秒）；广告 json 未写 time 时用作默认时长。 */
    private static final Map<String, Long> DURATIONS = new HashMap<>();
    private static int textureCounter;

    private TrdmPisVideo() {
    }

    /** 视频时长（毫秒）；非视频或读取失败返回 -1，广告 json 缺 time 时用作默认时长。 */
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
        } catch (Throwable ignored) {
        }
        synchronized (DURATIONS) {
            DURATIONS.put(key, result);
        }
        return result;
    }

    public static boolean isVideo(ResourceLocation location) {
        if (location == null || !top.xiaotang27.trdm.TrdmConfig.pisVideoEnabled()) {
            return false;
        }
        // ResourceLocation 路径恒为小写，无需每帧 toLowerCase。
        final String path = location.getPath();
        for (final String extension : EXTENSIONS) {
            if (path.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }

    /** 取当前帧贴图（渲染线程）；首帧未就绪返回 null，同视频各屏共用同一 ResourceLocation。 */
    public static ResourceLocation texture(ResourceLocation location) {
        final Clip clip = clip(location);
        if (clip == null) {
            return null;
        }
        clip.touch();
        return clip.upload();
    }

    /** 已上传的最后一帧；不启动解码、不保活（供远处 LOD 用）。 */
    public static ResourceLocation cachedTexture(ResourceLocation location) {
        if (!isVideo(location)) {
            return null;
        }
        final Clip clip = CLIPS.get(location.toString());
        return clip == null || clip.closed ? null : clip.textureId;
    }

    /** 关闭无人使用的解码器并释放贴图；由客户端 tick 调用（主线程 = 渲染线程），不在世界渲染中动 GL 贴图。 */
    public static void sweep() {
        final long now = System.currentTimeMillis();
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

    /** 资源包重载、退出世界或关闭视频开关时全部关闭（渲染线程）。 */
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

    public static int activeClips() {
        return CLIPS.size();
    }

    public static String stats() {
        int textures = 0;
        for (final Clip clip : CLIPS.values()) {
            if (clip.textureId != null) {
                textures++;
            }
        }
        return "clips=" + CLIPS.size() + "/" + MAX_CLIPS + " textures=" + textures;
    }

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
        // 达上限时只淘汰闲置超过 EVICT_IDLE_MS 的视频；刚切广告时新旧两条会短暂并存。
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

    private static final class Clip {

        private final String key;
        private final byte[] data;
        /** 当前帧；解码线程写、渲染线程读，故为 volatile。 */
        volatile BufferedImage current;
        volatile int frameSeq;
        volatile long lastRequest = System.currentTimeMillis();
        volatile boolean closed;

        /** 以下字段仅渲染线程读写。 */
        private DynamicTexture texture;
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
                    return null;
                }
                final byte[] data;
                try (InputStream stream = resource.get().open()) {
                    data = stream.readAllBytes();
                }
                if (data.length == 0) {
                    return null;
                }
                if (data.length > MAX_VIDEO_BYTES) {
                    return null;
                }
                final Clip clip = new Clip(key, data);
                final Thread worker = new Thread(clip::run, "trdm-pis-video");
                worker.setDaemon(true);
                worker.setPriority(Thread.MIN_PRIORITY + 1);
                worker.start();
                return clip;
            } catch (Exception ignored) {
                return null;
            }
        }

        void touch() {
            lastRequest = System.currentTimeMillis();
        }

        /** 将最新一帧上传到贴图（渲染线程）；帧序号未变时直接复用，多屏调用只触发一次实际上传。 */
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
            // 同 id 可能对应上一帧已淘汰、尚未释放的旧贴图：交给 register 关闭并从 RETIRED 移除，避免二次释放。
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
                nativeImage = null;   // DynamicTexture.close() 已关闭此 NativeImage
            } else if (nativeImage != null) {
                nativeImage.close();
                nativeImage = null;
            }
            scratch = null;
            uploadedSeq = -1;
        }

        /** 解码线程：按各帧时间戳自行控制播放节奏。 */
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
                }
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
                    if (pending == null) {
                        final org.jcodec.api.PictureWithMetadata next = grab.getNativeFrameWithMetadata();
                        if (next == null || next.getPicture() == null) {
                            if (++emptyReads > 3) {
                                // 连续读到空帧，判定无法解码并停止重试。
                                FAILED_UNTIL.put(key, System.currentTimeMillis() + RETRY_MS);
                                break;
                            }
                            // 片尾回到开头循环播放并重新计时。
                            decoded = 0;
                            passStart = System.currentTimeMillis();
                            grab.seekToFrameSloppy(0);
                            continue;
                        }
                        emptyReads = 0;
                        pending = next;
                        // 用容器中该帧自身的时间戳排程；VFR（如手机录屏）按帧号/平均帧率推算会忽快忽慢。
                        double timestamp = next.getTimestamp();
                        if (Double.isNaN(timestamp) || timestamp < 0 || timestamp > 6000) {
                            timestamp = decoded / (double) fps;
                        }
                        pendingTimestamp = timestamp;
                    }
                    final long dueAt = passStart + Math.round(pendingTimestamp * 1000.0D);
                    final long behind = now - dueAt;
                    if (behind < -1L) {
                        // 细粒度等待；粗粒度 sleep 会被系统时钟粒度放大，造成帧间距抖动。
                        Thread.sleep(Math.min(5L, Math.max(1L, (-behind) / 2L)));
                        continue;
                    }
                    if (behind > 500L) {
                        // 卡顿（GC、加载区块）后整体后移时间轴，避免补发一串帧。
                        passStart += behind;
                    }
                    current = scale(AWTUtil.toBufferedImage(pending.getPicture()));
                    frameSeq++;
                    pending = null;
                    decoded++;
                }
            } catch (Throwable ignored) {
                FAILED_UNTIL.put(key, System.currentTimeMillis() + RETRY_MS);
            } finally {
                closed = true;
                current = null;
            }
        }

        /** 统一成 TYPE_INT_ARGB：渲染线程用 getRGB 拷贝像素时无需再做色彩模型转换。 */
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
