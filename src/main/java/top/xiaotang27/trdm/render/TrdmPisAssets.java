package top.xiaotang27.trdm.render;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import top.xiaotang27.trdm.Trdm;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** PIS 屏幕的位图素材缓存。 */
public final class TrdmPisAssets {

    public static final String BACKGROUND = "tjpids";
    public static final String CAR_HEAD = "tc";
    public static final String CAR_MIDDLE = "zj";
    public static final String CAR_TAIL = "0tc";
    /** 资源包未提供广告时的默认图。 */
    public static final String AD_DEFAULT = "adsdef";

    public static final String DIRECTORY = "textures/block/pis/";

    private static final Map<String, BufferedImage> IMAGES = new HashMap<>();
    private static final Map<String, BufferedImage> ADS = new HashMap<>();
    private static final Map<String, Gif> GIFS = new HashMap<>();
    private static final Set<String> MISSING = new HashSet<>();

    private static final int MAX_GIF_FRAMES = 120;
    /** 单张 GIF 全部帧的内存上限，超出则降分辨率。 */
    private static final long GIF_BUDGET_BYTES = 32L * 1024 * 1024;

    private TrdmPisAssets() {
    }

    public record Gif(List<BufferedImage> frames, int[] delays, int totalMs) {

        public int frameAt(long nowMs) {
            if (frames.isEmpty() || totalMs <= 0) {
                return 0;
            }
            int time = (int) Math.floorMod(nowMs, (long) totalMs);
            for (int index = 0; index < delays.length; index++) {
                time -= delays[index];
                if (time < 0) {
                    return index;
                }
            }
            return frames.size() - 1;
        }

        public BufferedImage imageAt(long nowMs) {
            return frames.get(frameAt(nowMs));
        }
    }

    /** 读取内置素材位图。 */
    public static synchronized BufferedImage image(String name) {
        final BufferedImage cached = IMAGES.get(name);
        if (cached != null || MISSING.contains(name)) {
            return cached;
        }
        final BufferedImage loaded = readMinecraft(new ResourceLocation(Trdm.MOD_ID, DIRECTORY + name + ".png"));
        if (loaded == null) {
            MISSING.add(name);
            return null;
        }
        IMAGES.put(name, loaded);
        return loaded;
    }

    /** 读取任意资源包中的广告图。 */
    public static synchronized BufferedImage ad(ResourceLocation location) {
        if (location == null) {
            return null;
        }
        final String key = location.toString();
        if (ADS.containsKey(key)) {
            return ADS.get(key);
        }
        if (MISSING.contains(key)) {
            return null;
        }
        final BufferedImage loaded = readMinecraft(location);
        if (loaded == null) {
            MISSING.add(key);
            return null;
        }
        ADS.put(key, loaded);
        return loaded;
    }

    /** 按扩展名识别 GIF。 */
    public static boolean isGif(ResourceLocation location) {
        // 资源路径已规范为小写，免去 toLowerCase。
        return location != null && location.getPath().endsWith(".gif");
    }

    /** 解码并缓存 GIF；非 GIF 或失败返回 {@code null}。 */
    public static synchronized Gif gif(ResourceLocation location) {
        if (!isGif(location)) {
            return null;
        }
        final String key = location.toString();
        final Gif cached = GIFS.get(key);
        if (cached != null || MISSING.contains(key)) {
            return cached;
        }
        final Gif loaded = readGif(location);
        if (loaded == null) {
            MISSING.add(key);
            return null;
        }
        GIFS.put(key, loaded);
        return loaded;
    }

    /** 资源包重载时清空全部图片缓存与视频。 */
    public static synchronized void clear() {
        IMAGES.clear();
        ADS.clear();
        GIFS.clear();
        MISSING.clear();
        TrdmPisVideo.clear();
    }

    private static BufferedImage readMinecraft(ResourceLocation location) {
        try {
            final Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(location);
            if (resource.isEmpty()) {
                return null;
            }
            try (final InputStream stream = resource.get().open()) {
                return clampImage(ImageIO.read(stream));
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 静态广告最大宽度；版面广告区仅 720 px 宽，更大纯属浪费。 */
    private static final int MAX_AD_WIDTH = 1280;

    /** 超宽静态图先缩小再缓存，控制内存占用。 */
    private static BufferedImage clampImage(BufferedImage image) {
        if (image == null || image.getWidth() <= MAX_AD_WIDTH) {
            return image;
        }
        final int width = MAX_AD_WIDTH;
        final int height = Math.max(1, Math.round(image.getHeight() * (width / (float) image.getWidth())));
        return scaleTo(image, width, height);
    }

    private static BufferedImage scaleTo(BufferedImage source, int width, int height) {
        if (source == null) {
            return null;
        }
        if (source.getWidth() == width && source.getHeight() == height) {
            return source;
        }
        final BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final java.awt.Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING,
                    java.awt.RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    /** 用 JDK 解码 GIF 各帧；帧延迟取 {@code GraphicControlExtension.delayTime}（1/100 s）。 */
    private static Gif readGif(ResourceLocation location) {
        try {
            final Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(location);
            if (resource.isEmpty()) {
                return null;
            }
            try (final InputStream stream = resource.get().open();
                 final javax.imageio.stream.ImageInputStream input = ImageIO.createImageInputStream(stream)) {
                if (input == null) {
                    return null;
                }
                final java.util.Iterator<javax.imageio.ImageReader> readers =
                        ImageIO.getImageReadersByFormatName("gif");
                if (!readers.hasNext()) {
                    return null;
                }
                final javax.imageio.ImageReader reader = readers.next();
                try {
                    reader.setInput(input, false, false);
                    final int count = Math.min(MAX_GIF_FRAMES, Math.max(1, reader.getNumImages(true)));
                    // 先按帧数乘单帧尺寸估算内存，统一缩放以满足预算。
                    final int sourceWidth = Math.max(1, reader.getWidth(0));
                    final int sourceHeight = Math.max(1, reader.getHeight(0));
                    final long fullBytes = (long) count * sourceWidth * sourceHeight * 4L;
                    final double downscale = fullBytes > GIF_BUDGET_BYTES
                            ? Math.sqrt(GIF_BUDGET_BYTES / (double) fullBytes)
                            : 1.0D;
                    final int targetWidth = Math.max(1, (int) Math.round(sourceWidth * downscale));
                    final int targetHeight = Math.max(1, (int) Math.round(sourceHeight * downscale));
                    final List<BufferedImage> frames = new java.util.ArrayList<>(count);
                    final int[] delays = new int[count];
                    int total = 0;
                    for (int index = 0; index < count; index++) {
                        final BufferedImage frame = reader.read(index);
                        if (frame == null) {
                            break;
                        }
                        frames.add(scaleTo(frame, targetWidth, targetHeight));
                        final int delay = Math.max(20, readGifDelay(reader, index));
                        delays[index] = delay;
                        total += delay;
                    }
                    if (frames.isEmpty()) {
                        return null;
                    }
                    return new Gif(List.copyOf(frames),
                            java.util.Arrays.copyOf(delays, frames.size()), Math.max(1, total));
                } finally {
                    reader.dispose();
                }
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 帧延时（毫秒），缺省 100 ms。 */
    private static int readGifDelay(javax.imageio.ImageReader reader, int index) {
        try {
            final org.w3c.dom.Node root = reader.getImageMetadata(index)
                    .getAsTree("javax_imageio_gif_image_1.0");
            final org.w3c.dom.NodeList children = root.getChildNodes();
            for (int node = 0; node < children.getLength(); node++) {
                if (!"GraphicControlExtension".equals(children.item(node).getNodeName())) {
                    continue;
                }
                final org.w3c.dom.Node delay = children.item(node).getAttributes().getNamedItem("delayTime");
                if (delay != null) {
                    return Math.max(20, Integer.parseInt(delay.getNodeValue().trim()) * 10);
                }
            }
        } catch (Exception ignored) {
        }
        return 100;
    }

    /** 离线预览：从磁盘目录预载内置素材。 */
    public static synchronized void primeFromDirectory(Path directory) {
        for (final String name : new String[]{BACKGROUND, CAR_HEAD, CAR_MIDDLE, CAR_TAIL, AD_DEFAULT}) {
            try {
                final Path file = directory.resolve(name + ".png");
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                final BufferedImage image = ImageIO.read(file.toFile());
                if (image != null) {
                    IMAGES.put(name, image);
                }
            } catch (Exception ignored) {
            }
        }
    }
}
