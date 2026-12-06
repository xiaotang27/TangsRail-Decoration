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
 * 站外线路导向牌的灯箱版面（照参考图那种黑底白字的横向牌子）。
 * <p>
 * 版面以<b>地铁标志居中</b>为锚点，箭头和内容分别贴在标志两侧：
 * <pre>
 * 箭头朝左：[◀箭头]  [地铁标志]  [内容…]
 * 箭头朝右：[内容…]  [地铁标志]  [▶箭头]
 * </pre>
 * 标志永远落在牌子正中间，所以整块牌子的视觉重心是稳的，不管箭头朝哪边、勾了几条线。
 * <p>
 * 「内容」两种模式：线路导向是一排线路编号块（和吊板同一套 {@code drawBadge}），
 * 地铁 Metro 是「地铁」大字 + 下面一行「Metro」。
 * <p>
 * <b>正反两面为什么烘两张图：</b>牌子两面在世界里看是不同的两面，同一张图直接贴两面时，
 * 站在另一面的观众看到的是镜像 —— 箭头虽然会跟着镜像指向同一世界方向（屏蔽门人字纹就是
 * 这么处理的，见 {@code TrdmDecalBand}），但线路名 / 「地铁 Metro」这些字也会反。
 * 所以背面单独烘一张：把<b>整块版面左右镜像</b>，即箭头和内容换边、编号块顺序倒过来，
 * 但每个元素本身不镜像（字仍然是正的）。贴到背面之后，两面在<b>世界里</b>的箭头方向、
 * 编号块左右位置完全一致，正面观众和背面观众各自都能正着读。
 * <p>
 * 所有尺寸都以<b>贴图高度 h</b> 为单位。间距按内容多少分两档：
 * 只有一条线路（或 Metro 字样）时用松间距 {@link #GAP_LOOSE}，否则用紧间距 {@link #GAP_TIGHT} ——
 * 元素少的时候松一点才不显得三块东西挤在中间，多了又得收紧。
 * 先按标称尺寸量一遍总宽，超宽就整组等比缩小（勾的线路多了不能挤成糊字）。
 * <p>
 * 这个类只在烘焙线程跑，素材与文案由 {@code TrdmHeaderTextures.getLineGuideSign} 事先取好传进来
 * （烘焙线程不能碰语言表 / 资源管理器）。
 */
public final class TrdmLineGuideSignPanel {

    /** 底色：纯黑（灯箱不亮的那部分就是黑的）。 */
    private static final int BACKGROUND_COLOR = 0xFF000000;

    // ===== 版面比例（单位：贴图高度 h），比大站名牌小一档 =====
    private static final float PADDING = 0.16F;
    private static final float LOGO_SIZE = 0.50F;
    private static final float BADGE_SIZE = 0.46F;
    /** 只勾了一条线路时的间距：元素最少，放开排。 */
    private static final float GAP_SINGLE = 0.30F;
    /** 两条线路时的间距：比单条收一点，但仍要明显分开。 */
    private static final float GAP_DOUBLE = 0.18F;
    /** 「地铁 Metro」字样时的间距：两行字本身占得宽，比单线路小一点。 */
    private static final float GAP_METRO = 0.26F;
    /** 三条以上线路标签之间的间距：要排得下，收紧。 */
    private static final float GAP_TAGS = 0.07F;
    /** 线路编号块的白色描边（相对块高），最大号时至少 2 像素。 */
    private static final float BADGE_OUTLINE = 0.06F;
    /** 排版留白：内容最多只用到贴图宽度的 97%，防止逐块四舍五入累加后贴边被裁。 */
    private static final float FIT_MARGIN = 0.03F;

    /**
     * 箭头画成正方形，和地铁标志一样大（{@link #LOGO_SIZE}）。
     * 用的是 MTR 原版 {@code sign/arrow.png}（64×64、近似占满的白色左箭头）——
     * 旧的 {@code trdm:sign/arrow.png} 是 574×339 的宽扁剪影，画出来比标志和编号块宽一截，轻重不匀。
     */
    private static final float ARROW_SIZE = LOGO_SIZE;

    // ===== 地铁 Metro 那两行字 =====
    private static final float METRO_CJK_SIZE = 0.42F;
    private static final float METRO_EN_SIZE = 0.20F;
    /** 两行字之间的空当：比行距小，两行读起来是一个整体。 */
    private static final float METRO_LINE_GAP = 0.04F;

    private TrdmLineGuideSignPanel() {
    }

    /**
     * @param width      贴图宽（像素）
     * @param height     贴图高（像素）
     * @param mode       0 = 线路导向、1 = 地铁 Metro
     * @param badges     要画的线路标签（顺序 = 从标志往外画的顺序，可能是 null / 空）
     * @param arrowRight 箭头画在贴图的右边（<b>贴图坐标</b>；背面已经由调用方取反，
     *                   所以这里传的是「这一面贴图上箭头在哪边」）
     * @param backFace   true = 背面：整块版面按贴图坐标左右镜像 —— 编号块顺序倒过来
     *                   （箭头 / 内容的换边已由 {@code arrowRight} 取反完成），
     *                   Metro 两行字改成右对齐，文字本身不镜像
     * @param logo       地铁标志（{@code TrdmSignAssets.STATION_LOGO}），画在牌子正中间
     * @param arrow      箭头（MTR 原版 {@code sign/arrow.png} 着白后的 Sprite；背面传镜像版）
     * @param metroCjk   「地铁」两个字（渲染线程取的，烘焙线程不碰语言表）
     * @param metroEn    「Metro」
     */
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

            final boolean metro = mode != 0;          // 0 = 线路导向，其余按「地铁 Metro」画
            // 背面：版面整体左右镜像。箭头 / 内容的换边由调用方把 arrowRight 取反完成，
            // 这里把内容块自己的顺序也倒过来 —— 正面从左到右 3、5，背面烘出来就是从左到右 5、3，
            // 贴到背面（背面观众眼里的左右和贴图坐标相反）之后，两块牌子在世界里的编号块顺序一致。
            // 先复制一份再倒：入参可能是 List.copyOf / List.of 这类不可变列表。
            final List<TrdmHeaderTextures.Badge> badgeList;
            if (backFace && badges != null && badges.size() > 1) {
                badgeList = new ArrayList<>(badges);
                Collections.reverse(badgeList);
            } else {
                badgeList = badges == null ? List.<TrdmHeaderTextures.Badge>of() : badges;
            }
            final int badgeCount = metro ? 0 : badgeList.size();

            // 间距分档：一条最松、两条次之、地铁 Metro 稍松、三条以上收紧
            final int contentItems = metro ? 1 : badgeCount;
            final float gapFactor = metro ? GAP_METRO
                    : badgeCount <= 1 ? GAP_SINGLE
                    : badgeCount == 2 ? GAP_DOUBLE
                    : GAP_TAGS;
            // 编号块之间的间距：两条时也留出明显间隔，三条以上才收紧
            final float badgeFactor = badgeCount <= 1 ? gapFactor
                    : badgeCount == 2 ? GAP_DOUBLE * 0.8F
                    : GAP_TAGS;

            // ===== 标称尺寸（都没缩之前）=====
            final float padding = PADDING * h;
            final float gap = gapFactor * h;
            final float badgeHeight = BADGE_SIZE * h;
            final float logoNominal = logo == null ? 0F : LOGO_SIZE * h;
            final float arrowNominal = arrow == null ? 0F : ARROW_SIZE * h;

            // ===== 内容块：LINES 是一排编号块、METRO 是两行字，先量宽度 =====
            // 每块编号的宽度可能不同（纯文字线路「津静线」是长条），所以要逐块量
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

            // ===== 排版 =====
            // 只有一条内容（一条线路 / Metro 字样）时：标志钉在牌子正中间，箭头和内容分列两侧、
            // 用松间距 —— 元素少，这样整块牌子重心稳、也不至于三块东西挤在一起。
            // 多条线路时退回「一行顺序排」：内容会占掉大半块牌子，再钉住标志就会从右边溢出去。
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

    /**
     * 单条内容：标志居中、箭头和内容贴两侧。
     * <p>
     * 缩放按<b>较大的那一侧</b>算（{@code max(左, 右)}）而不是两边相加 —— 标志钉在正中之后
     * 每侧只有半块牌子的宽度可用，按总和算会把内容挤出牌子外面。
     */
    private static void drawCentred(Graphics2D graphics, float w, float h, float middleY, boolean metro,
                                    boolean arrowRight, boolean backFace, boolean hasArrow, boolean hasLogo, boolean hasContent,
                                    TrdmSignAssets.Sprite logo, TrdmSignAssets.Sprite arrow,
                                    List<TrdmHeaderTextures.Badge> badgeList, float[] badgeWidths,
                                    float contentWidth, float padding, float gap, float logoNominal,
                                    float arrowNominal, float badgeHeight, String cjk, String en) {
        // arrowRight 是这一面贴图上的箭头侧：箭头在右时内容就在左（箭头在左时内容在右）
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

        // 标志的左右边界：箭头 / 内容都从这两条线往外贴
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
                // 背面整块版面左右镜像：文字块贴着标志那一侧对齐，和正面的位置关系一致
                drawMetroText(graphics, contentX, middleY, h, scale, cjk, en, backFace, drawContentWidth);
            } else {
                drawBadges(graphics, contentX, middleY, h, scale, badgeList, badgeWidths, drawBadgeHeight, drawGap);
            }
        }
    }

    /**
     * 多条线路：箭头 / 标志 / 编号块排成一行（箭头在右时把顺序倒过来），
     * 先量总宽，超宽就整组等比缩小。
     */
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

        // 槽位 0 = 箭头、1 = 标志、2 = 内容；箭头朝左时箭头排最左，朝右时排最右
        final boolean arrowAtLeft = !arrowRight;
        final int[] order = arrowAtLeft ? new int[]{0, 1, 2} : new int[]{2, 1, 0};
        // 居中：整行左边界 = (宽 − 总宽) / 2。实机反馈「所有元素都要居中」，不再从左边留白开始排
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

    /** 一排线路编号块：白色粗描边 + 块间距（和吊板上的编号块长得一样）。 */
    private static void drawBadges(Graphics2D graphics, float x, float midY, float h, float scale,
                                   List<TrdmHeaderTextures.Badge> badges, float[] widths, float badgeHeight,
                                   float drawGap) {
        // 描边跟着缩放走，但最细不低于 2 像素，否则小牌子上描边会糊成灰边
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
     * 「地铁」大字 + 下面「Metro」小字。
     * <p>
     * 两行当成<b>一整块</b>在 h/2 上居中：单独给每行居中会让「有没有英文」影响到中文的位置，
     * 切内容模式时字会上下跳。
     *
     * @param rightAlign true = 背面：整块版面左右镜像，块内较短的英文行改成右对齐，
     *                   和正面的位置关系一致（文字本身不镜像，仍然正着读）
     * @param blockWidth 内容块宽度（用于右对齐；左对齐时不用）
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


    /**
     * 内容宽度 → 缩放系数。
     * <p>
     * 留 {@link #FIT_MARGIN} 的余量：编号块是按 {@code Math.round} 后的整数像素画的，
     * 逐块四舍五入累加起来会比量出来的宽度略多一点，正好贴边的话最后一块会被裁掉一条。
     */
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
