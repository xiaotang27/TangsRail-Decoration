package top.xiaotang27.trdm.render;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 站外线路导向牌灯箱版面：地铁标志居中，箭头与内容分列两侧，箭头朝左时内容在右，反之亦然。
 * 内容模式：线路导向为一排线路编号块，Metro 为「地铁」大字加「Metro」小字。
 * 背面单独烘焙：编号块倒序、Metro 右对齐，文字本身不镜像，使两面都能正读且世界中的箭头方向、编号块位置一致。
 * 尺寸以贴图高度 h 为单位；按内容数量选间距，标称总宽超限时整组等比缩小。
 * 仅限烘焙线程调用；素材与文案由 TrdmHeaderTextures 预取传入，烘焙线程不能访问语言表或资源管理器。
 */
public final class TrdmLineGuideSignPanel {

    private static final int BACKGROUND_COLOR = 0xFF000000;

    // 版面比例，以贴图高度 h 为单位。
    private static final float PADDING = 0.16F;
    private static final float LOGO_SIZE = 0.50F;
    private static final float BADGE_SIZE = 0.46F;
    private static final float GAP_SINGLE = 0.30F;
    private static final float GAP_DOUBLE = 0.18F;
    private static final float GAP_METRO = 0.26F;
    private static final float GAP_TAGS = 0.07F;
    private static final float BADGE_OUTLINE = 0.06F;
    /** 可用宽度留出 3% 余量，吸收逐块取整的累计误差，避免末块被裁边。 */
    private static final float FIT_MARGIN = 0.03F;

    /** 箭头按正方形绘制，与地铁标志同为 LOGO_SIZE；贴图用 MTR 原版 sign/arrow.png（64×64 白色左箭头）。 */
    private static final float ARROW_SIZE = LOGO_SIZE;

    private static final float METRO_CJK_SIZE = 0.42F;
    private static final float METRO_EN_SIZE = 0.20F;
    private static final float METRO_LINE_GAP = 0.04F;

    private TrdmLineGuideSignPanel() {
    }

    /** mode=0 为线路导向，其他为地铁 Metro；width / height 为贴图像素尺寸。badges 按从标志向外的顺序（可空）；arrowRight 为贴图坐标中的箭头侧，背面由调用方取反；backFace 为背面：编号块倒序、Metro 右对齐、文字不镜像，arrow 改传镜像版；metroCjk 由渲染线程预取。 */
    public static BufferedImage render(int width, int height, int mode, List<TrdmHeaderTextures.Badge> badges,
                                       boolean arrowRight, boolean backFace,
                                       TrdmSignAssets.Sprite logo, TrdmSignAssets.Sprite arrow,
                                       String metroCjk, String metroEn) {
        final int safeWidth = Math.max(1, width);
        final int safeHeight = Math.max(1, height);
        final BufferedImage image = new BufferedImage(safeWidth, safeHeight, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            final float h = safeHeight;
            final float w = safeWidth;

            graphics.setColor(new Color(BACKGROUND_COLOR, true));
            graphics.fillRect(0, 0, safeWidth, safeHeight);

            final String cjk = metroCjk == null ? "" : metroCjk;
            final String en = metroEn == null ? "" : metroEn;

            final boolean metro = mode != 0;
            // 背面倒序编号块；先复制，入参可能是不可变列表。
            final List<TrdmHeaderTextures.Badge> badgeList;
            if (backFace && badges != null && badges.size() > 1) {
                badgeList = new ArrayList<>(badges);
                Collections.reverse(badgeList);
            } else {
                badgeList = badges == null ? List.<TrdmHeaderTextures.Badge>of() : badges;
            }
            final int badgeCount = metro ? 0 : badgeList.size();

            final int contentItems = metro ? 1 : badgeCount;
            final float gapFactor = metro ? GAP_METRO
                    : badgeCount <= 1 ? GAP_SINGLE
                    : badgeCount == 2 ? GAP_DOUBLE
                    : GAP_TAGS;
            final float badgeFactor = badgeCount <= 1 ? gapFactor
                    : badgeCount == 2 ? GAP_DOUBLE * 0.8F
                    : GAP_TAGS;

            final float padding = PADDING * h;
            final float gap = gapFactor * h;
            final float badgeHeight = BADGE_SIZE * h;
            final float logoNominal = logo == null ? 0F : LOGO_SIZE * h;
            final float arrowNominal = arrow == null ? 0F : ARROW_SIZE * h;

            // 各编号块宽度不同（纯文字线路名更长），逐块测量后累加。
            final float[] badgeWidths = new float[badgeCount];
            float contentWidth = 0F;
            if (metro) {
                contentWidth = Math.max(textWidth(graphics, cjk, TrdmHeaderTextures.font(METRO_CJK_SIZE * h)),
                        textWidth(graphics, en, TrdmHeaderTextures.latinFont(METRO_EN_SIZE * h)));
            } else {
                for (int index = 0; index < badgeCount; index++) {
                    badgeWidths[index] = TrdmHeaderTextures.badgeWidth(graphics, badgeHeight, badgeList.get(index));
                    contentWidth += badgeWidths[index] + (index < badgeCount - 1 ? badgeFactor * h : 0F);
                }
            }

            // 单条内容时标志居中、两侧用松间距；多条线路居中放不下，改排成一行。
            final boolean hasArrow = arrow != null;
            final boolean hasLogo = logo != null;
            final boolean hasContent = contentWidth > 0F;
            final boolean centred = contentItems <= 1;
            final float middleY = h / 2F;

            if (centred) {
                drawCentred(graphics, w, h, middleY, metro, arrowRight, backFace, hasArrow, hasLogo, hasContent,
                        logo, arrow, badgeList, badgeWidths, contentWidth, padding, gap, logoNominal,
                        arrowNominal, badgeHeight, cjk, en);
            } else {
                drawRow(graphics, w, h, middleY, metro, arrowRight, backFace, hasArrow, hasLogo, hasContent,
                        logo, arrow, badgeList, badgeWidths, contentWidth, padding, gap, logoNominal,
                        arrowNominal, badgeHeight, cjk, en);
            }
        } finally {
            graphics.dispose();
        }
        return image;
    }

    /** 单条内容：标志居中，箭头与内容贴两侧；缩放按两侧较大者算，因为标志居中后每侧只有半幅可用宽度。 */
    private static void drawCentred(Graphics2D graphics, float w, float h, float middleY, boolean metro,
                                    boolean arrowRight, boolean backFace, boolean hasArrow, boolean hasLogo, boolean hasContent,
                                    TrdmSignAssets.Sprite logo, TrdmSignAssets.Sprite arrow,
                                    List<TrdmHeaderTextures.Badge> badgeList, float[] badgeWidths,
                                    float contentWidth, float padding, float gap, float logoNominal,
                                    float arrowNominal, float badgeHeight, String cjk, String en) {
        // arrowRight 是本面贴图中的箭头侧：箭头在右则内容在左。
        final boolean contentOnLeft = arrowRight;
        final float logoHalf = logoNominal / 2F;
        final float leftNeighbour = contentOnLeft ? contentWidth : (hasArrow ? arrowNominal : 0F);
        final float rightNeighbour = contentOnLeft ? (hasArrow ? arrowNominal : 0F) : contentWidth;
        final float leftExtent = logoHalf + (leftNeighbour > 0F ? gap + leftNeighbour : 0F);
        final float rightExtent = logoHalf + (rightNeighbour > 0F ? gap + rightNeighbour : 0F);
        final float halfAvailable = Math.max(1F, w / 2F - padding);
        final float widest = Math.max(leftExtent, rightExtent);
        final float scale = widest > halfAvailable ? halfAvailable / widest : 1F;

        final float drawGap = gap * scale;
        final float drawLogo = logoNominal * scale;
        final float drawArrow = arrowNominal * scale;
        final float drawBadgeHeight = badgeHeight * scale;
        final float drawContentWidth = contentWidth * scale;
        final float centreX = w / 2F;

        final float logoLeft = centreX - drawLogo / 2F;
        final float logoRight = centreX + drawLogo / 2F;
        final float leftEdge = logoLeft - drawGap;
        final float rightEdge = logoRight + drawGap;

        if (hasLogo) {
            TrdmSignAssets.drawSpriteInk(graphics, logo, logoLeft, middleY - drawLogo / 2F, drawLogo, drawLogo);
        }
        if (hasArrow) {
            final float arrowX = contentOnLeft ? rightEdge : leftEdge - drawArrow;
            TrdmSignAssets.drawSpriteInk(graphics, arrow, arrowX, middleY - drawArrow / 2F, drawArrow, drawArrow);
        }
        if (hasContent) {
            final float contentX = contentOnLeft ? leftEdge - drawContentWidth : rightEdge;
            if (metro) {
                // 背面文字块贴着标志对齐，与正面保持相同的位置关系。
                drawMetroText(graphics, contentX, middleY, h, scale, cjk, en, backFace, drawContentWidth);
            } else {
                drawBadges(graphics, contentX, middleY, h, scale, badgeList, badgeWidths, drawBadgeHeight, drawGap);
            }
        }
    }

    /** 多条线路：按箭头侧排成一行，总宽超限时整组等比缩小。 */
    private static void drawRow(Graphics2D graphics, float w, float h, float middleY, boolean metro,
                                boolean arrowRight, boolean backFace, boolean hasArrow, boolean hasLogo, boolean hasContent,
                                TrdmSignAssets.Sprite logo, TrdmSignAssets.Sprite arrow,
                                List<TrdmHeaderTextures.Badge> badgeList, float[] badgeWidths,
                                float contentWidth, float padding, float gap, float logoNominal,
                                float arrowNominal, float badgeHeight, String cjk, String en) {
        final float total = padding * 2F + (hasArrow ? arrowNominal : 0F) + (hasLogo ? logoNominal : 0F)
                + contentWidth + gap * Math.max(0, (hasArrow ? 1 : 0) + (hasLogo ? 1 : 0) + (hasContent ? 1 : 0) - 1);
        final float scale = fitScale(total, w);

        final float drawGap = gap * scale;
        final float drawArrow = arrowNominal * scale;
        final float drawLogo = logoNominal * scale;
        final float drawBadgeHeight = badgeHeight * scale;
        final float drawContentWidth = contentWidth * scale;

        // 槽位 0=箭头、1=标志、2=内容；箭头在右时倒序。
        final boolean arrowAtLeft = !arrowRight;
        final int[] order = arrowAtLeft ? new int[]{0, 1, 2} : new int[]{2, 1, 0};
        // 整行居中：(宽 − 总宽) / 2，同时不小于左留白。
        float cursor = Math.max(padding * scale, (w - total * scale) / 2F);
        for (final int slot : order) {
            if (slot == 0) {
                if (hasArrow) {
                    TrdmSignAssets.drawSpriteInk(graphics, arrow, cursor, middleY - drawArrow / 2F,
                            drawArrow, drawArrow);
                    cursor += drawArrow + drawGap;
                }
            } else if (slot == 1) {
                if (hasLogo) {
                    TrdmSignAssets.drawSpriteInk(graphics, logo, cursor, middleY - drawLogo / 2F,
                            drawLogo, drawLogo);
                    cursor += drawLogo + drawGap;
                }
            } else if (hasContent) {
                if (metro) {
                    drawMetroText(graphics, cursor, middleY, h, scale, cjk, en, backFace, drawContentWidth);
                } else {
                    drawBadges(graphics, cursor, middleY, h, scale, badgeList, badgeWidths, drawBadgeHeight, drawGap);
                }
                cursor += drawContentWidth + drawGap;
            }
        }
    }

    /** 绘制一排带白色粗描边和间距的线路编号块，样式与吊板一致。 */
    private static void drawBadges(Graphics2D graphics, float x, float midY, float h, float scale,
                                   List<TrdmHeaderTextures.Badge> badges, float[] widths, float badgeHeight,
                                   float drawGap) {
        // 描边随缩放变细，但不低于 2 像素，避免小牌描边糊成灰边。
        final float outline = Math.max(2F, badgeHeight * BADGE_OUTLINE);
        float cursor = x;
        for (int index = 0; index < badges.size(); index++) {
            final float drawWidth = widths[index] * scale;
            TrdmHeaderTextures.drawBadge(graphics, Math.round(cursor), Math.round(midY - badgeHeight / 2F),
                    Math.round(drawWidth), Math.round(badgeHeight), badges.get(index), outline);
            cursor += drawWidth + (index < badges.size() - 1 ? drawGap : 0F);
        }
    }

    /**
     * 绘制「地铁」大字和「Metro」小字：两行合为一块在 h/2 居中，避免有无英文时中文上下跳。
     * rightAlign=true 时整块右对齐（背面用），文字本身不镜像。
     */
    private static void drawMetroText(Graphics2D graphics, float x, float midY, float h, float scale,
                                      String cjk, String en, boolean rightAlign, float blockWidth) {
        final Font cjkFont = TrdmHeaderTextures.font(METRO_CJK_SIZE * h * scale);
        final Font enFont = TrdmHeaderTextures.latinFont(METRO_EN_SIZE * h * scale);
        final FontMetrics cjkMetrics = graphics.getFontMetrics(cjkFont);
        final FontMetrics enMetrics = graphics.getFontMetrics(enFont);
        final boolean hasCjk = !cjk.isEmpty();
        final boolean hasEn = !en.isEmpty();

        final float lineGap = METRO_LINE_GAP * h * scale;
        final float cjkInk = cjkMetrics.getAscent() + cjkMetrics.getDescent();
        final float enInk = enMetrics.getAscent() + enMetrics.getDescent();
        float blockHeight = 0F;
        if (hasCjk) {
            blockHeight += cjkInk;
        }
        if (hasEn) {
            blockHeight += (hasCjk ? lineGap : 0F) + enInk;
        }

        final float cjkX = rightAlign ? x + Math.max(0F, blockWidth - cjkMetrics.stringWidth(cjk)) : x;
        final float enX = rightAlign ? x + Math.max(0F, blockWidth - enMetrics.stringWidth(en)) : x;
        graphics.setColor(new Color(0xFFFFFFFF, true));
        float baseline = midY - blockHeight / 2F;
        if (hasCjk) {
            baseline += cjkMetrics.getAscent();
            graphics.setFont(cjkFont);
            graphics.drawString(cjk, cjkX, baseline);
            baseline += cjkMetrics.getDescent();
        }
        if (hasEn) {
            if (hasCjk) {
                baseline += lineGap;
            }
            baseline += enMetrics.getAscent();
            graphics.setFont(enFont);
            graphics.drawString(en, enX, baseline);
        }
    }


    /** 超宽时求等比缩放；预留 FIT_MARGIN 吸收逐块取整误差，避免末块被裁边。 */
    private static float fitScale(float total, float width) {
        if (total <= 0F) {
            return 1F;
        }
        final float usable = width * (1F - FIT_MARGIN);
        return total > usable ? usable / total : 1F;
    }

    private static float textWidth(Graphics2D graphics, String text, Font font) {
        if (text == null || text.isEmpty()) {
            return 0F;
        }
        graphics.setFont(font);
        return graphics.getFontMetrics(font).stringWidth(text);
    }
}
