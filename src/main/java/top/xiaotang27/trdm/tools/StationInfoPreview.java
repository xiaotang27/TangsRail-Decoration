package top.xiaotang27.trdm.tools;

import top.xiaotang27.trdm.render.TrdmHeaderTextures;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

/** 离线烘焙「开往 / 下一站」站点信息吊板，核对长玻璃段是否被横向拉伸。 */
public final class StationInfoPreview {

    /** 与渲染端一致：SIDE_PADDING 每边 0.125/16，带宽 7/16 格（1 − 上下留白）。 */
    private static final float SIDE_PADDING = 0.125F / 16F;
    private static final float BAND_HEIGHT = 7F / 16F;

    private StationInfoPreview() {
    }

    public static void main(String[] args) throws Exception {
        final Path outDir = Path.of("build/preview");
        Files.createDirectories(outDir);

        for (int blocks = 2; blocks <= 8; blocks++) {
            final float aspect = (blocks - SIDE_PADDING * 2F) / BAND_HEIGHT;
            for (final boolean arrowLeft : new boolean[]{true, false}) {
                final BufferedImage image = TrdmHeaderTextures.stationInfoImage(
                        "曹庄|CaoZhuang", "天津站|Tianjinzhan", arrowLeft, blocks, aspect);
                final Path target = outDir.resolve(String.format("info_%d_%s.png", blocks, arrowLeft ? "L" : "R"));
                ImageIO.write(image, "PNG", target.toFile());
                System.out.printf("%d 格  aspect %.3f  ->  %dx%d  (贴图宽高比 %.3f)%n",
                        blocks, aspect, image.getWidth(), image.getHeight(), image.getWidth() / (float) image.getHeight());
            }
        }
    }
}
