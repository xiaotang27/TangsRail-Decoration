package top.xiaotang27.trdm.render;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 大站名牌/站外吊牌离线回归（纯 AWT）：超过 8 格的牌按格切片铺满整段，贴图宽高比须与牌面一致、不被宽度上限拉伸；
 * 纯文字线路（如「都营红线」）的标识底色须用线路原色，而非兑白浅色。
 */
class BigSignRenderingTest {

    @Test
    void longSignTextureKeepsAspectRatio() {
        // 16 格长牌：宽高比 = 16 / (12/16) ≈ 21.33。
        final float aspect = 16F / (12F / 16F);
        final TrdmHeaderTextures.TextureSize size = TrdmHeaderTextures.bigSignTextureSize(aspect);
        assertEquals(aspect, size.aspect(), 0.05F, "长牌贴图的宽高比必须和牌面一致（不能横向拉伸）");
        assertTrue(size.width() <= 4096, "贴图宽度必须压在 4096 以内");
        assertTrue(size.height() >= 48, "贴图高度不能小于 48 像素");
    }

    @Test
    void textOnlyLineBadgeUsesLineColor() {
        final int lineColor = 0x00C853;
        final List<TrdmHeaderTextures.Badge> badges = List.of(
                new TrdmHeaderTextures.Badge(lineColor, "都营红线", "Toei Red Line"));
        final TrdmHeaderTextures.TextureSize size = TrdmHeaderTextures.bigSignTextureSize(6F / (12F / 16F));
        final BufferedImage image = TrdmBigStationSignPanel.render(size.width(), size.height(),
                "中央站", "CENTRAL STATION", badges, "C1", null, null);

        int matches = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xFFFFFF) == lineColor) {
                    matches++;
                }
            }
        }
        assertTrue(matches > 100, "纯文字线路标识的底色必须是线路原色，实际匹配像素=" + matches);
    }
}
