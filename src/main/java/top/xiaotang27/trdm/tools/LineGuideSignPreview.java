package top.xiaotang27.trdm.tools;

import top.xiaotang27.trdm.render.TrdmHeaderTextures;
import top.xiaotang27.trdm.render.TrdmLineGuideSignPanel;
import top.xiaotang27.trdm.render.TrdmSignAssets;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次性小工具：不开游戏，直接烘焙几张「站外线路导向牌」预览图，用来核对排版
 * （箭头 / 地铁标志 / 线路编号块 / 地铁 Metro 字样，以及勾很多条线路时的等比缩放）。
 * <p>
 * 每份内容烘两张：{@code _front} 是正面观众看到的版面，{@code _back} 是背面那张
 * （贴图坐标里整块版面镜像：箭头 / 内容换边、编号块顺序倒过来，每个元素仍然正着画）。
 * 两张图并排看，箭头应该指向「同一个世界方向」—— 背面观众站在另一侧看这张镜像图，
 * 视线里的箭头和正面观众看到的正好相反，合起来才是世界里同一侧。
 * <p>
 * 和 {@link BigStationSignPreview} 同一套做法：素材走 {@code primeFromDirectory}，
 * 文案直接写字面量 —— 烘焙线程 / 无游戏环境都碰不到语言表。
 */
public final class LineGuideSignPreview {

    /** 和渲染器里 {@code RenderTrdmLineGuideSign.TEXTURE_ASPECT} 保持一致：内容区 20 × 7.392 像素。 */
    private static final float ASPECT = 20F / 7.392F;

    private LineGuideSignPreview() {
    }

    public static void main(String[] args) throws Exception {
        final Path outDir = Path.of("build/preview");
        Files.createDirectories(outDir);
        TrdmSignAssets.primeFromDirectory(Path.of("src/main/resources/assets/trdm/textures/block/sign"));
        System.out.println("logo: "
                + (TrdmSignAssets.sprite(TrdmSignAssets.STATION_LOGO) == null ? "missing" : "loaded"));
        System.out.println("arrow: "
                + (TrdmSignAssets.tintedSprite(TrdmSignAssets.ARROW, 0xFFFFFF, false) == null
                ? "missing" : "loaded"));

        // sign/arrow.png 原图是右箭头，箭头朝左时要镜像；true 的 sprite 朝右、false 的朝左。
        final TrdmSignAssets.Sprite arrowRightSprite = TrdmSignAssets.tintedSprite(
                TrdmSignAssets.ARROW, 0xFFFFFF, false);
        final TrdmSignAssets.Sprite arrowLeftSprite = TrdmSignAssets.tintedSprite(
                TrdmSignAssets.ARROW, 0xFFFFFF, true);

        // 和用户实机截图同款：3 号线（蓝）+ 5 号线（橙），箭头朝右
        write(outDir, "line_sign_lines_35_right", 0,
                badges("3号线|Line 3", 0x1B86B8, "5号线|Line 5", 0xF07F13), true,
                arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_35_left", 0,
                badges("3号线|Line 3", 0x1B86B8, "5号线|Line 5", 0xF07F13), false,
                arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_1", 0, badges("8号线|Line 8", 0x8B1A8B), false,
                arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_metro_right", 1, List.of(), true, arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_metro_left", 1, List.of(), false, arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_2", 0,
                badges("5号线|Line 5", 0xF07F13, "6号线|Line 6", 0x8B1A8B), false,
                arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_4", 0,
                badges("1号线|Line 1", 0xD4001C, "2号线|Line 2", 0x0075C2,
                        "8号线|Line 8", 0x8B1A8B, "津静线|JINJING Line", 0xE4007F), false,
                arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_many", 0,
                badges("1号线|Line 1", 0xD4001C, "2号线|Line 2", 0x0075C2, "3号线|Line 3", 0x1B86B8,
                        "5号线|Line 5", 0xF07F13, "6号线|Line 6", 0x8E2A9C, "8号线|Line 8", 0x8B1A8B,
                        "9号线|Line 9", 0x2E9E4F, "10号线|Line 10", 0xE0B015,
                        "津静线|JINJING Line", 0xE4007F), true, arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_empty", 0, List.of(), false, arrowLeftSprite, arrowRightSprite);
    }

    private static List<TrdmHeaderTextures.Badge> badges(Object... pairs) {
        final List<TrdmHeaderTextures.Badge> result = new ArrayList<>();
        for (int index = 0; index + 1 < pairs.length; index += 2) {
            final String name = (String) pairs[index];
            final int color = (Integer) pairs[index + 1];
            final String[] parts = name.split("\\|", 2);
            result.add(new TrdmHeaderTextures.Badge(color, parts[0], parts.length > 1 ? parts[1] : ""));
        }
        return result;
    }

    private static void write(Path outDir, String name, int mode, List<TrdmHeaderTextures.Badge> badges,
                              boolean arrowRight, TrdmSignAssets.Sprite arrowLeftSprite,
                              TrdmSignAssets.Sprite arrowRightSprite) throws Exception {
        final TrdmHeaderTextures.TextureSize size = TrdmHeaderTextures.bigSignTextureSize(ASPECT);
        final TrdmSignAssets.Sprite logo = TrdmSignAssets.sprite(TrdmSignAssets.STATION_LOGO);
        // 正面：贴图坐标和世界一致，arrowRight 原样传；箭头素材朝右 / 朝左跟着 arrowRight
        final BufferedImage front = TrdmLineGuideSignPanel.render(size.width(), size.height(), mode, badges,
                arrowRight, false, logo, arrowRight ? arrowRightSprite : arrowLeftSprite, "地铁", "Metro");
        // 背面：贴图坐标是正面的镜像 —— arrowRight 取反、编号块顺序由 panel 倒过来、箭头素材也跟着翻，
        // 和 TrdmHeaderTextures.getLineGuideSign(..., backFace=true) 完全同一套参数
        final BufferedImage back = TrdmLineGuideSignPanel.render(size.width(), size.height(), mode, badges,
                !arrowRight, true, logo, arrowRight ? arrowLeftSprite : arrowRightSprite, "地铁", "Metro");
        final Path frontPath = outDir.resolve(name + "_front.png");
        final Path backPath = outDir.resolve(name + "_back.png");
        ImageIO.write(front, "PNG", frontPath.toFile());
        ImageIO.write(back, "PNG", backPath.toFile());
        System.out.println("wrote " + frontPath.toAbsolutePath() + "  " + size.width() + "x" + size.height());
    }
}
