package top.xiaotang27.trdm.render;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import top.xiaotang27.trdm.Trdm;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** 屏蔽门玻璃装饰带：人字纹与中央图文条带。 */
public final class TrdmDecalBand {

    /** 装饰带高度（格）：4/16 × 2/3 = 1/6。 */
    public static final float HEIGHT_BLOCKS = 4F / 16F * 2F / 3F;

    /** 中央文字与 logo 的透明底 PNG；替换原图时保持同名同路径。 */
    public static final String CENTRE_TEXTURE = "textures/block/band/band_center.png";

    // 版面比例，以带高为单位。
    private static final double CHEVRON_PITCH = 0.264;
    private static final double CHEVRON_STROKE = 0.113;
    private static final double CHEVRON_HALF = 0.377;
    private static final double CHEVRON_SLOPE = 0.423;
    private static final double CHEVRON_MARGIN = 0.162;
    /** 中央图文两侧的留白（带高的倍数）。 */
    private static final double CENTRE_GAP = 1.8;
    private static final double CENTRE_HEIGHT = 0.70;
    private static final double CENTRE_MAX_WIDTH = 0.66;

    private static volatile TrdmSignAssets.Sprite centre;
    private static volatile TrdmSignAssets.Sprite centreMirrored;
    private static volatile boolean centreMissing;

    private TrdmDecalBand() {
    }

    /** 预读中央图（渲染线程调用；烘焙线程只读缓存）。 */
    public static synchronized void primeCentre() {
        if (centre != null || centreMissing) {
            return;
        }
        try {
            final ResourceLocation location = new ResourceLocation(Trdm.MOD_ID, CENTRE_TEXTURE);
            final Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(location);
            if (resource.isPresent()) {
                try (final InputStream stream = resource.get().open()) {
                    final BufferedImage image = ImageIO.read(stream);
                    if (image != null) {
                        centre = TrdmSignAssets.toSprite(image);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        centreMissing = centre == null;
        centreMirrored = centre == null ? null : TrdmSignAssets.mirror(centre);
    }

    /** 离线预览用：直接从磁盘读中央图。 */
    public static synchronized void primeCentreFromFile(Path file) {
        if (centre != null) {
            return;
        }
        try {
            if (file != null && Files.isRegularFile(file)) {
                final BufferedImage image = ImageIO.read(file.toFile());
                if (image != null) {
                    centre = TrdmSignAssets.toSprite(image);
                }
            }
        } catch (Exception ignored) {
        }
        centreMissing = centre == null;
        centreMirrored = centre == null ? null : TrdmSignAssets.mirror(centre);
    }

    public static TrdmSignAssets.Sprite centreSprite() {
        return centre;
    }

    /** 站台侧用不镜像版，轨道侧用水平镜像版，使两面 slogan 都正向；人字纹另行绘制，不随此镜像。 */
    public static TrdmSignAssets.Sprite centreSprite(boolean mirrored) {
        return mirrored ? centreMirrored : centre;
    }

    public static BufferedImage render(int width, int height, int routeColor, boolean pointLeft,
                                       TrdmSignAssets.Sprite centre, boolean chevronOnly) {
        return render(width, height, routeColor, pointLeft, centre, chevronOnly, false);
    }

    /** 烘焙整条装饰带；noChevron=true 时只画线路色底与中央图文，不画人字纹（端门用）。 */
    public static BufferedImage render(int width, int height, int routeColor, boolean pointLeft,
                                       TrdmSignAssets.Sprite centre, boolean chevronOnly, boolean noChevron) {
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        // chevronOnly 时不铺底，让玻璃本色透出。
        if (!chevronOnly) {
            graphics.setColor(new Color(routeColor | 0xFF000000, true));
            graphics.fillRect(0, 0, width, height);
        }

        final double h = height;
        final double midY = height / 2D;

        // 中央图文按墨迹高度定缩放，过宽则限制在贴图宽度的 66%。
        double centreWidth = 0;
        if (!chevronOnly && centre != null && centre.inkW() > 0 && centre.inkH() > 0) {
            final double scale = Math.min(CENTRE_HEIGHT * h / centre.inkH(),
                    CENTRE_MAX_WIDTH * width / centre.inkW());
            centreWidth = centre.inkW() * scale;
            TrdmSignAssets.drawSpriteInk(graphics, centre,
                    (float) (width / 2D - centreWidth / 2D), (float) (midY - centre.inkH() * scale / 2D),
                    (float) centreWidth, (float) (centre.inkH() * scale));
        }

        if (noChevron) {
            graphics.dispose();
            return image;
        }

        // 两端人字纹；chevronOnly 时染成线路色。
        final double margin = CHEVRON_MARGIN * h;
        final double gap = centreWidth > 0 ? CENTRE_GAP * h : 0;
        // 仅画人字时，两侧各多铺一个人字宽度，避免正中间留下窄缝。
        final double seam = chevronOnly ? chevronExtent(h) : 0;
        final double leftZoneEnd = width / 2D - centreWidth / 2D - gap + seam;
        final double rightZoneStart = width / 2D + centreWidth / 2D + gap - seam;
        graphics.setColor(new Color((chevronOnly ? routeColor : 0xFFFFFF) | 0xFF000000, true));
        drawChevronZone(graphics, margin, leftZoneEnd, h, midY, pointLeft, false);
        drawChevronZone(graphics, rightZoneStart, width - margin, h, midY, pointLeft, true);

        graphics.dispose();
        return image;
    }

    private static double chevronExtent(double h) {
        return (CHEVRON_SLOPE * CHEVRON_HALF + CHEVRON_STROKE) * h;
    }

    /** 在区间内按节距排人字纹；anchorRight=true 时从右端（外端）往左排。 */
    private static void drawChevronZone(Graphics2D graphics, double from, double to, double h, double midY,
                                        boolean pointLeft, boolean anchorRight) {
        if (to <= from) {
            return;
        }
        final double pitch = CHEVRON_PITCH * h;
        final double extent = chevronExtent(h);
        if (anchorRight) {
            for (double position = to - pitch / 2D;; position -= pitch) {
                final double tip = pointLeft ? position - extent : position;
                final double shapeLeft = pointLeft ? tip : tip - extent;
                if (shapeLeft < from) {
                    break;
                }
                drawChevron(graphics, tip, midY, h, pointLeft);
            }
        } else {
            for (double position = from + pitch / 2D;; position += pitch) {
                final double tip = pointLeft ? position : position + extent;
                final double shapeRight = pointLeft ? tip + extent : tip;
                if (shapeRight > to) {
                    break;
                }
                drawChevron(graphics, tip, midY, h, pointLeft);
            }
        }
    }

    /** 绘制单个人字：尖角在 tipX，笔画宽与上下延伸由 CHEVRON_STROKE / CHEVRON_HALF 按带高缩放。 */
    private static void drawChevron(Graphics2D graphics, double tipX, double midY, double h, boolean pointLeft) {
        final double s = pointLeft ? 1 : -1;
        final double dy = CHEVRON_HALF * h;
        final double dx = CHEVRON_SLOPE * dy;
        final double stroke = CHEVRON_STROKE * h;
        final Path2D path = new Path2D.Double();
        path.moveTo(tipX + s * dx, midY - dy);
        path.lineTo(tipX + s * (dx + stroke), midY - dy);
        path.lineTo(tipX + s * stroke, midY);
        path.lineTo(tipX + s * (dx + stroke), midY + dy);
        path.lineTo(tipX + s * dx, midY + dy);
        path.lineTo(tipX, midY);
        path.closePath();
        graphics.fill(path);
    }

    public static BufferedImage preview(int width, int height, int routeColor, boolean pointLeft, boolean chevronOnly) {
        return render(width, height, routeColor, pointLeft, centre, chevronOnly);
    }
}
