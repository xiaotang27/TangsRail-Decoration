package top.xiaotang27.trdm.tools;

import top.xiaotang27.trdm.render.TrdmHeaderTextures;
import top.xiaotang27.trdm.render.TrdmPisAssets;
import top.xiaotang27.trdm.render.TrdmPisPanel;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.file.Path;

/**
 * 离线量 PIS 版面各层的 CPU 成本（不开游戏）。
 * <p>
 * 「多块屏 + 视频」卡不卡，取决于渲染线程上每秒要做多少次「重画版面 + 把 BufferedImage
 * 转成贴图像素 + 上传」。这个工具只量前两步（上传要 GL，量不了），数字用来判断哪条路径
 * 值得优化、优化后还剩多少。转像素这里用 {@link ByteBuffer} 模拟 NativeImage 的
 * 小端 RGBA 内存布局（离线环境装不起 LWJGL 的 NativeImage）。
 * <p>
 * 运行：{@code gradlew benchPis}
 */
public final class PisBakeBench {

    /** 和 {@code TrdmPisTextures.PLATE_WIDTH/HEIGHT} 一致：768×432。 */
    private static final int SCALE = 6;
    private static final int WIDTH = TrdmPisPanel.CANVAS_WIDTH * SCALE;
    private static final int HEIGHT = TrdmPisPanel.CANVAS_HEIGHT * SCALE;

    /** 视频帧贴图的典型尺寸（{@code TrdmPisVideo.MAX_WIDTH} = 512，16:9）。 */
    private static final int VIDEO_WIDTH = 512;
    private static final int VIDEO_HEIGHT = 288;

    private static final int WARMUP = 10;
    private static final int ROUNDS = 40;

    private PisBakeBench() {
    }

    public static void main(String[] args) throws Exception {
        final Path assets = Path.of("src/main/resources/assets/trdm/textures/block/pis");
        TrdmHeaderTextures.primeBundledFont(Path.of("src/main/resources/assets/trdm/font/sourcehansanshwsc-vf.ttf"));
        TrdmPisAssets.primeFromDirectory(assets);

        final BufferedImage background = TrdmPisAssets.image(TrdmPisAssets.BACKGROUND);
        final BufferedImage head = TrdmPisAssets.image(TrdmPisAssets.CAR_HEAD);
        final BufferedImage middle = TrdmPisAssets.image(TrdmPisAssets.CAR_MIDDLE);
        final BufferedImage tail = TrdmPisAssets.image(TrdmPisAssets.CAR_TAIL);
        final BufferedImage ad = TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT);
        if (background == null) {
            throw new IllegalStateException("找不到 PIS 素材：" + assets.toAbsolutePath());
        }

        final TrdmPisPanel.View view = new TrdmPisPanel.View(
                new TrdmPisPanel.Arrival(3 * 60 + 12, "梅江会展中心|MEIJIANG HUIZHANZHONGXIN", 6),
                new TrdmPisPanel.Arrival(9 * 60 + 48, "南何庄|NANHEZHUANG", 6),
                "20:31", "2026/12/10 星期四",
                "欢迎乘坐天津地铁 6 号线，请先下后上，注意脚下安全。      (C)TRTIMC 2026", 42.7F);

        final BufferedImage plate = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        final int[] pixels = new int[WIDTH * HEIGHT];
        final IntBuffer copyInts = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 4)
                .order(ByteOrder.nativeOrder()).asIntBuffer();

        // ===== 1. 只画静态版面（新的「内容变了才重烘」路径）=====
        for (int i = 0; i < WARMUP; i++) {
            TrdmPisPanel.renderBaseInto(plate, view, head, middle, tail);
        }
        final double baseMs = measure(() -> TrdmPisPanel.renderBaseInto(plate, view, head, middle, tail));

        // ===== 2. 整张版面（含广告 + 跑马灯，老的 30Hz 合成路径）=====
        for (int i = 0; i < WARMUP; i++) {
            TrdmPisPanel.render(WIDTH, HEIGHT, view, ad, head, middle, tail);
        }
        final double fullMs = measure(() -> TrdmPisPanel.render(WIDTH, HEIGHT, view, ad, head, middle, tail));

        // ===== 3. 老路径真正每帧做的事：拿已经画好的底图 + 贴广告 + 画跑马灯 =====
        final BufferedImage composite = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < WARMUP; i++) {
            compose(composite, plate, ad, view);
        }
        final double composeMs = measure(() -> compose(composite, plate, ad, view));

        // ===== 4. 版面 → 贴图像素（整图 getRGB + 换通道 + 批量写）=====
        for (int i = 0; i < WARMUP; i++) {
            convert(plate, pixels, copyInts);
        }
        final double copyMs = measure(() -> convert(plate, pixels, copyInts));

        // ===== 5. 视频帧尺寸的转换（老的「每块屏每帧一次」；新解码输出是 ARGB）=====
        final BufferedImage videoFrame = new BufferedImage(VIDEO_WIDTH, VIDEO_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        final int[] videoPixels = new int[VIDEO_WIDTH * VIDEO_HEIGHT];
        final IntBuffer videoInts = ByteBuffer.allocateDirect(VIDEO_WIDTH * VIDEO_HEIGHT * 4)
                .order(ByteOrder.nativeOrder()).asIntBuffer();
        for (int i = 0; i < WARMUP; i++) {
            convert(videoFrame, videoPixels, videoInts);
        }
        final double videoCopyMs = measure(() -> convert(videoFrame, videoPixels, videoInts));

        // ===== 6. 跑马灯整条贴图（新的「文字变了才生成」路径）=====
        final String ticker = view.ticker();
        for (int i = 0; i < WARMUP; i++) {
            TrdmPisPanel.renderTickerStrip(ticker, SCALE);
        }
        final double tickerMs = measure(() -> TrdmPisPanel.renderTickerStrip(ticker, SCALE));

        System.out.println();
        System.out.printf("渲染线程单次成本（%d×%d）%n", WIDTH, HEIGHT);
        System.out.printf("  静态版面 renderBaseInto        : %.3f ms%n", baseMs);
        System.out.printf("  整张版面 render（含广告+跑马灯）: %.3f ms%n", fullMs);
        System.out.printf("  老路径每帧合成（底图+广告+跑马灯）: %.3f ms%n", composeMs);
        System.out.printf("  版面转贴图像素 (%dx%d)         : %.3f ms%n", WIDTH, HEIGHT, copyMs);
        System.out.printf("  视频帧转贴图像素 (%dx%d)       : %.3f ms%n", VIDEO_WIDTH, VIDEO_HEIGHT, videoCopyMs);
        System.out.printf("  跑马灯整条贴图（一次）          : %.3f ms%n", tickerMs);
        System.out.println();
        System.out.println("老路径：每块屏 10 Hz 重画版面 + 30 Hz 重新合成并整张上传；视频帧每块屏各拷一次");
        for (final int screens : new int[]{1, 2, 4, 8, 16}) {
            final double platePerSecond = (baseMs + copyMs) * 10D + (composeMs + copyMs) * 30D;
            final double total = platePerSecond * screens + videoCopyMs * 30D * screens;
            System.out.printf("  %2d 块：版面+上传 %7.1f ms/s，视频帧拷贝 %6.1f ms/s，合计 %7.1f ms/s%n",
                    screens, platePerSecond * screens, videoCopyMs * 30D * screens, total);
        }
        System.out.println();
        System.out.println("新路径：版面按内容共享、内容变化才在后台烘；跑马灯滚 UV；视频帧所有屏共用一张贴图");
        System.out.printf("  内容变化时的版面成本：%.3f ms（约每分钟一次，后台线程，不占渲染帧）%n", baseMs + copyMs);
        System.out.printf("  视频帧：%.3f ms/帧，所有屏共用（30 fps ≈ %.1f ms/s）%n",
                videoCopyMs, videoCopyMs * 30D);
        System.out.printf("  跑马灯：%.3f ms（文字变化时一次），之后纯 UV 平移%n", tickerMs);
        for (final int screens : new int[]{1, 2, 4, 8, 16}) {
            System.out.printf("  %2d 块：视频帧拷贝仍只有 %.1f ms/s（不再乘屏数）%n",
                    screens, videoCopyMs * 30D);
        }
    }

    private static double measure(final Runnable action) {
        final long start = System.nanoTime();
        for (int i = 0; i < ROUNDS; i++) {
            action.run();
        }
        return (System.nanoTime() - start) / 1_000_000D / ROUNDS;
    }

    /** 模拟老渲染器每 33 ms 做一次的事：把底图、广告、跑马灯合成到一张新图。 */
    private static void compose(final BufferedImage target, final BufferedImage base,
                                final BufferedImage ad, final TrdmPisPanel.View view) {
        final Graphics2D graphics = target.createGraphics();
        try {
            graphics.setComposite(java.awt.AlphaComposite.Src);
            graphics.drawImage(base, 0, 0, null);
            graphics.setComposite(java.awt.AlphaComposite.SrcOver);
            TrdmPisPanel.drawAd(graphics, WIDTH, ad);
            TrdmPisPanel.drawTickerInto(graphics, WIDTH, view.ticker(), view.tickerOffset());
        } finally {
            graphics.dispose();
        }
    }

    /** 整图 getRGB 一次，换好通道后整块写进贴图缓冲（批量 memcpy，不逐像素调 API）。 */
    private static void convert(final BufferedImage image, final int[] pixels, final IntBuffer target) {
        final int width = image.getWidth();
        final int height = image.getHeight();
        image.getRGB(0, 0, width, height, pixels, 0, width);
        for (int i = 0, length = width * height; i < length; i++) {
            final int argb = pixels[i];
            pixels[i] = (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >> 16) & 0xFF);
        }
        target.clear();
        target.put(pixels, 0, width * height);
    }
}
