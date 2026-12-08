package top.xiaotang27.trdm.render;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 站外线路导向牌正反版面的回归测试（纯离线，不启动游戏）。
 * <p>
 * 覆盖两件事：
 * <ol>
 *     <li>背面是正面的<b>布局镜像</b>：正面箭头在右时背面箭头必须在左（反过来也一样），
 *     这样两面观众视线里的箭头才指向世界里的同一个方向；</li>
 *     <li>线路标签本身<b>不能被镜像</b>：背面标签块里的文字方向必须和正面一致，
 *     否则会出现「箭头对了、字反了」的版面。</li>
 * </ol>
 */
class LineGuideSignAtlasTest {

    private static final float ASPECT = 20.4124F / 7.392F;
    private static final int BADGE_COLOR = 0x9CB46D;

    private static int width;
    private static int height;
    private static TrdmSignAssets.Sprite logo;
    private static TrdmSignAssets.Sprite arrowRightSprite;
    private static TrdmSignAssets.Sprite arrowLeftSprite;

    @BeforeAll
    static void setUp() {
        TrdmSignAssets.primeFromDirectory(Path.of("src/main/resources/assets/trdm/textures/block/sign"));
        final TrdmHeaderTextures.TextureSize size = TrdmHeaderTextures.bigSignTextureSize(ASPECT);
        width = size.width();
        height = size.height();
        logo = TrdmSignAssets.sprite(TrdmSignAssets.STATION_LOGO);
        // 和 TrdmHeaderTextures.getLineGuideSign 同一套素材：MTR 原版箭头朝左，翻过来朝右
        arrowRightSprite = TrdmSignAssets.tintedSprite(TrdmSignAssets.MTR_ARROW, 0xFFFFFF, true);
        arrowLeftSprite = TrdmSignAssets.tintedSprite(TrdmSignAssets.MTR_ARROW, 0xFFFFFF, false);
    }

    @Test
    void backFaceIsMirrorLayoutWithUprightBadge() {
        final List<TrdmHeaderTextures.Badge> badges = List.of(new TrdmHeaderTextures.Badge(BADGE_COLOR, "1号线", "Line 1"));
        for (final boolean arrowRight : new boolean[]{false, true}) {
            final BufferedImage front = renderFace(arrowRight, false, badges);
            final BufferedImage back = renderFace(arrowRight, true, badges);

            // 箭头：正面和背面必须分列两侧，且方向相反（贴图坐标里）
            final double frontArrowX = arrowCentreX(front);
            final double backArrowX = arrowCentreX(back);
            final double frontBadgeX = badgeCentreX(front);
            final double backBadgeX = badgeCentreX(back);

            if (arrowRight) {
                assertTrue(frontArrowX < width * 0.4F, "这张版面的正面箭头应该在左侧");
                assertTrue(backArrowX > width * 0.6F, "背面箭头应该换到右侧");
                assertTrue(frontBadgeX > width * 0.6F, "正面线路标签应该在右侧");
                assertTrue(backBadgeX < width * 0.4F, "背面线路标签应该换到左侧");
            } else {
                assertTrue(frontArrowX > width * 0.6F, "这张版面的正面箭头应该在右侧");
                assertTrue(backArrowX < width * 0.4F, "背面箭头应该换到左侧");
                assertTrue(frontBadgeX < width * 0.4F, "正面线路标签应该在左侧");
                assertTrue(backBadgeX > width * 0.6F, "背面线路标签应该换到右侧");
            }

            // 标签块本身不能镜像：背面标签和正面标签应该几乎一样，和「镜像后的正面标签」差很多
            final BufferedImage frontBadge = badgeCrop(front);
            final BufferedImage backBadge = badgeCrop(back);
            assertEquals(frontBadge.getWidth(), backBadge.getWidth(), 2, "正反面标签块宽度应一致");
            assertEquals(frontBadge.getHeight(), backBadge.getHeight(), 2, "正反面标签块高度应一致");
            final double same = bestDiff(frontBadge, backBadge);
            final double mirrored = bestDiff(mirror(frontBadge), backBadge);
            assertTrue(same < 12.0D, "背面标签块应与正面一致，实际差异=" + same);
            assertTrue(same + 3.0D < mirrored, "背面标签文字被镜像了：same=" + same + " mirrored=" + mirrored);
        }
    }

    @Test
    void bothFacesPointToTheSameWorldDirection() {
        // 用户实机场景：牌子 facing=west，牌面轴线是南北；正面观众朝东、右手边是南（+Z），
        // 背面观众朝西、右手边是北（-Z）。正 / 背面的贴图 u 方向都和各自观众的右手一致。
        // 所以「贴图上箭头在右」= 指向观众右手：正面 -> +Z，背面 -> -Z；
        // 箭头在左则反过来。两面最终必须落在同一个世界方向（这里期望 +Z = 红色羊毛延伸方向）。
        final List<TrdmHeaderTextures.Badge> badges = List.of(new TrdmHeaderTextures.Badge(BADGE_COLOR, "1号线", "Line 1"));
        for (final boolean arrowRight : new boolean[]{false, true}) {
            final BufferedImage front = renderFace(arrowRight, false, badges);
            final BufferedImage back = renderFace(arrowRight, true, badges);
            final boolean frontArrowOnRight = arrowCentreX(front) > width * 0.5F;
            final boolean backArrowOnRight = arrowCentreX(back) > width * 0.5F;

            final int frontWorldZ = frontArrowOnRight ? 1 : -1;
            final int backWorldZ = backArrowOnRight ? -1 : 1;
            assertEquals(frontWorldZ, backWorldZ, "正反两面的箭头必须指向同一个世界方向");
            // 实机这块牌子的 arrowRight=false 时，正面箭头在右、背面箭头在左，两面都指向 +Z（红色羊毛方向）
            assertEquals(arrowRight ? -1 : 1, frontWorldZ, "箭头设置必须对应正面的世界方向");
        }
    }

    @Test
    void atlasKeepsFrontOnTopAndBackOnBottom() {
        final List<TrdmHeaderTextures.Badge> badges = List.of(new TrdmHeaderTextures.Badge(BADGE_COLOR, "1号线", "Line 1"));
        final BufferedImage front = renderFace(true, false, badges);
        final BufferedImage back = renderFace(true, true, badges);
        final BufferedImage atlas = TrdmHeaderTextures.composeLineGuideSignAtlas(front, back);

        assertEquals(width, atlas.getWidth());
        assertEquals(height * 2, atlas.getHeight());
        for (int y = 0; y < height; y += 17) {
            for (int x = 0; x < width; x += 17) {
                assertEquals(front.getRGB(x, y), atlas.getRGB(x, y), "贴图上半必须是正面版面");
                assertEquals(back.getRGB(x, y), atlas.getRGB(x, height + y), "贴图下半必须是背面版面");
            }
        }
    }

    /**
     * 按游戏里的合成参数烘一面：{@code backHalf=false} 是贴图上半（正面观众看到的版面），
     * {@code true} 是下半（贴图坐标里整块镜像，贴到背面后同向）。
     */
    private static BufferedImage renderFace(boolean arrowRight, boolean backHalf,
                                            List<TrdmHeaderTextures.Badge> badges) {
        final boolean textureArrowRight = backHalf ? arrowRight : !arrowRight;
        final TrdmSignAssets.Sprite arrow = textureArrowRight ? arrowRightSprite : arrowLeftSprite;
        return TrdmLineGuideSignPanel.render(width, height, 0, badges, textureArrowRight, backHalf, logo, arrow,
                "地铁", "Metro");
    }

    private static double arrowCentreX(BufferedImage image) {
        double sum = 0D;
        int count = 0;
        final int x0 = 0;
        final int x1 = image.getWidth();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = x0; x < x1; x++) {
                final int argb = image.getRGB(x, y);
                final int r = (argb >> 16) & 0xFF;
                final int g = (argb >> 8) & 0xFF;
                final int b = argb & 0xFF;
                // 箭头是纯白；只取左右两端的三分之一，避开中间的地铁标志
                if (r > 230 && g > 230 && b > 230 && (x < image.getWidth() / 3 || x > image.getWidth() * 2 / 3)) {
                    sum += x;
                    count++;
                }
            }
        }
        assertTrue(count > 0, "没有找到箭头像素");
        return sum / count;
    }

    private static double badgeCentreX(BufferedImage image) {
        final int[] box = badgeBox(image);
        return (box[0] + box[2]) / 2D;
    }

    private static BufferedImage badgeCrop(BufferedImage image) {
        final int[] box = badgeBox(image);
        return image.getSubimage(box[0], box[1], box[2] - box[0] + 1, box[3] - box[1] + 1);
    }

    private static int[] badgeBox(BufferedImage image) {
        int minX = image.getWidth();
        int minY = image.getHeight();
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                final int argb = image.getRGB(x, y);
                final int r = (argb >> 16) & 0xFF;
                final int g = (argb >> 8) & 0xFF;
                final int b = argb & 0xFF;
                if (g > 90 && g > b + 20 && g > r + 20) {
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        assertTrue(maxX >= minX, "没有找到线路标签像素");
        return new int[]{minX, minY, maxX, maxY};
    }

    private static BufferedImage mirror(BufferedImage image) {
        final BufferedImage flipped = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                flipped.setRGB(image.getWidth() - 1 - x, y, image.getRGB(x, y));
            }
        }
        return flipped;
    }

    /** 允许 ±2 像素错位，返回最小平均色差（0~255）。 */
    private static double bestDiff(BufferedImage a, BufferedImage b) {
        double best = Double.MAX_VALUE;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                double sum = 0D;
                int count = 0;
                for (int y = 0; y < b.getHeight(); y++) {
                    for (int x = 0; x < b.getWidth(); x++) {
                        final int ax = x + dx;
                        final int ay = y + dy;
                        if (ax < 0 || ay < 0 || ax >= a.getWidth() || ay >= a.getHeight()) {
                            continue;
                        }
                        final int ca = a.getRGB(ax, ay);
                        final int cb = b.getRGB(x, y);
                        sum += Math.abs(((ca >> 16) & 0xFF) - ((cb >> 16) & 0xFF));
                        sum += Math.abs(((ca >> 8) & 0xFF) - ((cb >> 8) & 0xFF));
                        sum += Math.abs((ca & 0xFF) - (cb & 0xFF));
                        count += 3;
                    }
                }
                best = Math.min(best, sum / Math.max(1, count));
            }
        }
        return best;
    }
}
