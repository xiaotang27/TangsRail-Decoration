package top.xiaotang27.trdm.render;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 站外线路导向牌正反版面离线回归：背面为布局镜像（正面箭头在右则背面在左），使两面箭头指向同一世界方向；线路标签不镜像，背面文字方向须与正面一致。 */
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
        // 同 TrdmHeaderTextures.getLineGuideSign 素材：MTR 原版箭头朝左，翻转朝右。
        arrowRightSprite = TrdmSignAssets.tintedSprite(TrdmSignAssets.MTR_ARROW, 0xFFFFFF, true);
        arrowLeftSprite = TrdmSignAssets.tintedSprite(TrdmSignAssets.MTR_ARROW, 0xFFFFFF, false);
    }

    @Test
    void backFaceIsMirrorLayoutWithUprightBadge() {
        final List<TrdmHeaderTextures.Badge> badges = List.of(new TrdmHeaderTextures.Badge(BADGE_COLOR, "1号线", "Line 1"));
        for (final boolean arrowRight : new boolean[]{false, true}) {
            final BufferedImage front = renderFace(arrowRight, false, badges);
            final BufferedImage back = renderFace(arrowRight, true, badges);

            // 箭头：正反面分列两侧、方向相反（贴图坐标）。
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

            // 标签不镜像：背面标签应与正面几乎一致，明显异于镜像后的正面标签。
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
        // 牌 facing=west：正面观众朝东（右手南=+Z），背面朝西（右手北=-Z）；两面贴图 u 均沿各自观众右手，故贴图箭头在右时正面指 +Z、背面指 -Z，在左则相反，两面须同指一个世界方向。
        final List<TrdmHeaderTextures.Badge> badges = List.of(new TrdmHeaderTextures.Badge(BADGE_COLOR, "1号线", "Line 1"));
        for (final boolean arrowRight : new boolean[]{false, true}) {
            final BufferedImage front = renderFace(arrowRight, false, badges);
            final BufferedImage back = renderFace(arrowRight, true, badges);
            final boolean frontArrowOnRight = arrowCentreX(front) > width * 0.5F;
            final boolean backArrowOnRight = arrowCentreX(back) > width * 0.5F;

            final int frontWorldZ = frontArrowOnRight ? 1 : -1;
            final int backWorldZ = backArrowOnRight ? -1 : 1;
            assertEquals(frontWorldZ, backWorldZ, "正反两面的箭头必须指向同一个世界方向");
            // arrowRight=false：正面箭头在右、背面在左，两面同指 +Z（红羊毛方向）。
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

    /** 按游戏合成参数烘焙一面：{@code backHalf=false} 为上半正面，{@code true} 为下半镜像背面。 */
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
                // 只统计左右各 1/3 的纯白箭头，避开中间地铁标志。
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
