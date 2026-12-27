package top.xiaotang27.trdm.tools;

import top.xiaotang27.trdm.render.TrdmHeaderTextures;
import top.xiaotang27.trdm.render.TrdmPisAssets;
import top.xiaotang27.trdm.render.TrdmPisPanel;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 离线核对 PIS 分层渲染的几何与 UV：按与方块渲染器相同的矩形、UV 分段重新合成，并与 {@link TrdmPisPanel#render} 逐像素对比，
 * 差异应仅来自抗锯齿/缩放采样。多个滚动偏移（含回绕）覆盖 {@link TrdmPisPanel#tickerSegments} 各分支。运行：{@code gradlew previewPisLayers}
 */
public final class PisLayerPreview {

    private static final int SCALE = 6;
    private static final int WIDTH = TrdmPisPanel.CANVAS_WIDTH * SCALE;
    private static final int HEIGHT = TrdmPisPanel.CANVAS_HEIGHT * SCALE;
    /** 逐像素对比所用偏移：整张合成仅在约 0~361 内能画满默认跑马灯。 */
    private static final float[] OFFSETS = {89F, 100F, 200F, 300F};
    private static final float[] CONTINUITY_OFFSETS = {0F, 44.5F, 600F, 960F, 1234.5F};

    private PisLayerPreview() {
    }

    public static void main(String[] args) throws Exception {
        final Path assets = Path.of("src/main/resources/assets/trdm/textures/block/pis");
        TrdmHeaderTextures.primeBundledFont(Path.of("src/main/resources/assets/trdm/font/sourcehansanshwsc-vf.ttf"));
        TrdmPisAssets.primeFromDirectory(assets);

        final BufferedImage ad = TrdmPisAssets.image(TrdmPisAssets.AD_DEFAULT);
        final BufferedImage head = TrdmPisAssets.image(TrdmPisAssets.CAR_HEAD);
        final BufferedImage middle = TrdmPisAssets.image(TrdmPisAssets.CAR_MIDDLE);
        final BufferedImage tail = TrdmPisAssets.image(TrdmPisAssets.CAR_TAIL);

        final TrdmPisPanel.View baseView = new TrdmPisPanel.View(
                new TrdmPisPanel.Arrival(2 * 60 + 30, "梅江会展中心|MEIJIANG HUIZHANZHONGXIN", 6),
                new TrdmPisPanel.Arrival(8 * 60, "南何庄|NANHEZHUANG", 6),
                "20:31", "2026/12/10 星期四",
                "欢迎乘坐天津地铁 6 号线，请先下后上，注意脚下安全。      (C)TRTIMC 2026", 0F);

        final BufferedImage base = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        TrdmPisPanel.renderBaseInto(base, baseView, head, middle, tail);
        final BufferedImage baseWithAd = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D baseGraphics = baseWithAd.createGraphics();
        try {
            baseGraphics.setComposite(java.awt.AlphaComposite.Src);
            baseGraphics.drawImage(base, 0, 0, null);
            baseGraphics.setComposite(java.awt.AlphaComposite.SrcOver);
            baseGraphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            TrdmPisPanel.drawAd(baseGraphics, WIDTH, ad);
        } finally {
            baseGraphics.dispose();
        }

        final TrdmPisPanel.TickerStrip strip = TrdmPisPanel.renderTickerStrip(baseView.ticker(), SCALE);
        System.out.printf("ticker strip: %dx%d, loopUnits=%.2f%n",
                strip.image().getWidth(), strip.image().getHeight(), strip.loopUnits());

        // 跑马灯在任意相位都应铺满窗口。
        for (final float offset : CONTINUITY_OFFSETS) {
            final java.util.List<TrdmPisPanel.TickerSegment> segments =
                    TrdmPisPanel.tickerSegments(offset, strip.loopUnits());
            float covered = 0F;
            for (final TrdmPisPanel.TickerSegment segment : segments) {
                covered += (segment.u1() - segment.u0()) * TrdmPisPanel.CANVAS_WIDTH;
            }
            if (segments.isEmpty() || Math.abs(covered - 89F) > 0.001F) {
                throw new AssertionError("跑马灯缺口: offset=" + offset + " segments=" + segments.size()
                        + " covered=" + covered);
            }
        }
        System.out.println("continuity: 所有测试相位都铺满窗口");

        final Path outDir = Path.of("build/preview");
        Files.createDirectories(outDir);

        long total = (long) WIDTH * HEIGHT;
        float worstOffset = 0F;
        double worstSignificant = -1D;
        BufferedImage worstComposed = null;
        BufferedImage worstOld = null;

        for (final float offset : OFFSETS) {
            final TrdmPisPanel.View view = new TrdmPisPanel.View(baseView.first(), baseView.second(),
                    baseView.clock(), baseView.date(), baseView.ticker(), offset);
            final BufferedImage composed = compose(baseWithAd, strip, offset);
            final BufferedImage old = TrdmPisPanel.render(WIDTH, HEIGHT, view, ad, head, middle, tail);

            long changed = 0;
            long significant = 0;
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < WIDTH; x++) {
                    final int a = composed.getRGB(x, y);
                    final int b = old.getRGB(x, y);
                    if (a != b) {
                        changed++;
                    }
                    final int diff = Math.abs(((a >> 24) & 0xFF) - ((b >> 24) & 0xFF))
                            + Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF))
                            + Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF))
                            + Math.abs((a & 0xFF) - (b & 0xFF));
                    if (diff > 96) {
                        significant++;
                    }
                }
            }
            final double significantPercent = significant * 100D / total;
            System.out.printf("offset=%8.1f  changed=%.2f%%  significant=%.2f%%%n",
                    offset, changed * 100D / total, significantPercent);
            if (significantPercent > worstSignificant) {
                worstSignificant = significantPercent;
                worstOffset = offset;
                worstComposed = composed;
                worstOld = old;
            }
        }

        if (worstComposed != null) {
            ImageIO.write(worstComposed, "PNG", outDir.resolve("pis_layers_composed.png").toFile());
            ImageIO.write(worstOld, "PNG", outDir.resolve("pis_layers_old.png").toFile());
            ImageIO.write(strip.image(), "PNG", outDir.resolve("pis_layers_ticker.png").toFile());
            System.out.printf("worst: offset=%.1f significant=%.2f%%, wrote %s%n",
                    worstOffset, worstSignificant, outDir.toAbsolutePath());
        }
    }

    /** 按与 GPU 四边形相同的矩形和 UV 分段合成三层。 */
    private static BufferedImage compose(BufferedImage baseWithAd, TrdmPisPanel.TickerStrip strip, float offset) {
        final BufferedImage composed = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = composed.createGraphics();
        try {
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                    java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                    java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setComposite(java.awt.AlphaComposite.Src);
            graphics.drawImage(baseWithAd, 0, 0, null);
            graphics.setComposite(java.awt.AlphaComposite.SrcOver);

            // 跑马灯层：dest 为画布位置，src 为贴图子区间。
            final float[] rect = TrdmPisPanel.tickerRect();
            final int destTop = Math.round(rect[1] * SCALE);
            final int destBottom = Math.round(rect[3] * SCALE);
            final int stripWidth = strip.image().getWidth();
            final int stripHeight = strip.image().getHeight();
            for (final TrdmPisPanel.TickerSegment segment : TrdmPisPanel.tickerSegments(offset, strip.loopUnits())) {
                final int dx1 = Math.round(segment.u0() * WIDTH);
                final int dx2 = Math.round(segment.u1() * WIDTH);
                final int sx1 = Math.round(segment.tu0() * stripWidth);
                final int sx2 = Math.round(segment.tu1() * stripWidth);
                if (dx2 > dx1 && sx2 > sx1) {
                    graphics.drawImage(strip.image(), dx1, destTop, dx2, destBottom,
                            sx1, 0, sx2, stripHeight, null);
                }
            }
        } finally {
            graphics.dispose();
        }
        return composed;
    }
}
