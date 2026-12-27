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
 * 离线烘焙站外线路导向牌预览图，核对箭头、地铁标志、线路编号块与 Metro 字样的排版缩放。
 * 每份 {@code _front} 为正面，{@code _back} 为镜像背面（箭头换边、编号倒序、字仍正向），
 * 上下拼成 {@code _atlas} 即游戏贴图（v 0~0.5 正面、0.5~1 背面）；背面反向箭头对应同一世界方向。
 * 文案为字面量，无游戏环境无需语言表。
 */
public final class LineGuideSignPreview {

    /** 与渲染器 TEXTURE_ASPECT 一致：内容区 20 × 7.392 像素。 */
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
                + (TrdmSignAssets.tintedSprite(TrdmSignAssets.MTR_ARROW, 0xFFFFFF, false) == null
                ? "missing" : "loaded"));

        // 同游戏：用 MTR 原版 arrow.png，原图朝左，镜像后朝右。
        final TrdmSignAssets.Sprite arrowRightSprite = TrdmSignAssets.tintedSprite(
                TrdmSignAssets.MTR_ARROW, 0xFFFFFF, true);
        final TrdmSignAssets.Sprite arrowLeftSprite = TrdmSignAssets.tintedSprite(
                TrdmSignAssets.MTR_ARROW, 0xFFFFFF, false);

        // 3 号线（蓝）+ 5 号线（橙），箭头朝右。
        write(outDir, "line_sign_lines_35_right", 0,
                badges("3号线|Line 3", 0x1B86B8, "5号线|Line 5", 0xF07F13), true,
                arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_35_left", 0,
                badges("3号线|Line 3", 0x1B86B8, "5号线|Line 5", 0xF07F13), false,
                arrowLeftSprite, arrowRightSprite);
        write(outDir, "line_sign_lines_1", 0, badges("8号线|Line 8", 0x8B1A8B), false,
                arrowLeftSprite, arrowRightSprite);
        // 1 号线 + 箭头朝右：背面应镜像为箭头朝左，字仍正向。
        write(outDir, "line_sign_lines_1_right", 0, badges("1号线|Line 1", 0x9CB46D), true,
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

    /** @param arrowRight 正面观众看到的箭头侧（true 为右），与 BE 存储的 arrowRight 相反 */
    private static void write(Path outDir, String name, int mode, List<TrdmHeaderTextures.Badge> badges,
                              boolean arrowRight, TrdmSignAssets.Sprite arrowLeftSprite,
                              TrdmSignAssets.Sprite arrowRightSprite) throws Exception {
        final TrdmHeaderTextures.TextureSize size = TrdmHeaderTextures.bigSignTextureSize(ASPECT);
        final TrdmSignAssets.Sprite logo = TrdmSignAssets.sprite(TrdmSignAssets.STATION_LOGO);
        final BufferedImage front = TrdmLineGuideSignPanel.render(size.width(), size.height(), mode, badges,
                arrowRight, false, logo, arrowRight ? arrowRightSprite : arrowLeftSprite, "地铁", "Metro");
        final BufferedImage back = TrdmLineGuideSignPanel.render(size.width(), size.height(), mode, badges,
                !arrowRight, true, logo, arrowRight ? arrowLeftSprite : arrowRightSprite, "地铁", "Metro");
        final BufferedImage atlas = new BufferedImage(size.width(), size.height() * 2, BufferedImage.TYPE_INT_ARGB);
        final java.awt.Graphics2D graphics = atlas.createGraphics();
        try {
            graphics.drawImage(front, 0, 0, null);
            graphics.drawImage(back, 0, size.height(), null);
        } finally {
            graphics.dispose();
        }
        final Path frontPath = outDir.resolve(name + "_front.png");
        final Path backPath = outDir.resolve(name + "_back.png");
        final Path atlasPath = outDir.resolve(name + "_atlas.png");
        ImageIO.write(front, "PNG", frontPath.toFile());
        ImageIO.write(back, "PNG", backPath.toFile());
        ImageIO.write(atlas, "PNG", atlasPath.toFile());
        System.out.println("wrote " + atlasPath.toAbsolutePath() + "  " + size.width() + "x" + (size.height() * 2));
    }
}
