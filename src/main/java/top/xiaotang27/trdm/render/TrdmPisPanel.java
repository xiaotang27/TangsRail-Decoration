package top.xiaotang27.trdm.render;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/** PIS 版面，移植自 JCM 的 {@code pids_tj_custom.js}。 */
public final class TrdmPisPanel {

    /** 画布尺寸；1920×1080 设计稿按 15 px = 1 单位换算。 */
    public static final int CANVAS_WIDTH = 128;
    public static final int CANVAS_HEIGHT = 72;

    /** 基准字号（画布单位）；汉字宽度约等于字号。 */
    private static final float TEXT_UNIT = 9F;

    // 以下文字尺寸为字形墨水高度（画布单位），绘制时换算为字号。
    /** 左栏竖中线，对齐背景「天津地铁欢迎您」的「铁」字中心（约 17.0）。 */
    private static final float LEFT_X = 17.0F;
    private static final float ETA_Y = 18F;
    private static final float DEST_Y = 24F;
    private static final float ROW_STEP = 20F;
    /** 「已到站 / 即将进站」四字需放入左栏，字号小一档。 */
    private static final float INK_ETA = 4.0F;
    private static final float INK_MINUTES = 6.0F;
    /** 「N 分钟」数字的横坐标，较 LEFT_X 偏左，给右侧单位留位。 */
    private static final float MINUTES_X = 15.5F;
    private static final float INK_UNIT_TEXT = 1.53F;
    private static final float UNIT_X = 20.3F;
    private static final float UNIT_DY = 1.8F;
    private static final float INK_DEST = 2.4F;
    private static final float CLOCK_Y = 54F;
    private static final float DATE_Y = 60.5F;
    /** 时钟字号放大一档，保证左栏放得下「23:58」。 */
    private static final float INK_CLOCK = 6.0F;
    /** 背景欢迎语的宽度（画布单位，tjpids.png 的 54..455 px）；日期放大字号撑到同宽。 */
    private static final float INK_WELCOME_WIDTH = 26.7F;

    private static final float AD_X = 36F;
    private static final float AD_Y = 2F;
    private static final float AD_W = 90F;
    private static final float AD_H = 54F;

    /** 跑马灯文字竖直中心，略高于裁剪条中心以视觉居中。 */
    private static final float TICKER_Y = 60.5F;
    private static final float TICKER_START_X = 37F;
    private static final float TICKER_END_X = 126F;
    /** 跑马灯整体滚动速度（画布单位/秒）。 */
    public static final float TICKER_SPEED = 16F;
    /** 每轮文字后的空档（画布单位）。 */
    private static final float TICKER_LOOP_GAP = 14F;
    /** 裁剪区，贴合背景的浅蓝跑马灯条。 */
    private static final float TICKER_CLIP_TOP = 58F;
    private static final float TICKER_CLIP_BOTTOM = 64F;
    /** 白字，字形高度基本顶满浅蓝条。 */
    private static final int TICKER_COLOR = 0xFFFFFF;
    private static final float INK_TICKER = 4.2F;

    private static final float CAR_W = 14F;
    private static final float CAR_GAP = 1.2F;
    private static final float CAR_H = 6F;
    private static final float CAR_BOTTOM = 2F;
    private static final float INK_CAR_NUMBER = 1.53F;
    private static final float CAR_MIDDLE_NUMBER_DX = 2.9F;

    private static final int ETA_COLOR = 0xFFFF00;
    private static final int TEXT_COLOR = 0xFFFFFF;

    /** 一趟车；{@code etaSeconds <= 0} 为已到站，{@code < 60} 为即将进站。 */
    public record Arrival(int etaSeconds, String destination, int carCount) {
    }

    /** 一帧画面；{@code tickerOffset} 为已滚画布单位（{@code TICKER_SPEED × 秒数}）。 */
    public record View(Arrival first, Arrival second, String clock, String date,
                       String ticker, float tickerOffset) {
    }

    private TrdmPisPanel() {
    }

    public static BufferedImage render(int width, int height, View view, BufferedImage ad,
                                       BufferedImage carHead, BufferedImage carMiddle, BufferedImage carTail) {
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        renderInto(image, view, ad, carHead, carMiddle, carTail);
        return image;
    }

    /** 清空并复用已有图像，避免渲染器每帧分配大图触发 GC。 */
    public static void renderInto(BufferedImage target, View view, BufferedImage ad,
                                  BufferedImage carHead, BufferedImage carMiddle, BufferedImage carTail) {
        drawInto(target, view, ad, TrdmPisAssets.image(TrdmPisAssets.BACKGROUND),
                carHead, carMiddle, carTail, true);
    }

    /** 只画静态版面（不含广告、跑马灯）；跑马灯由渲染器按 30Hz 单独叠加。 */
    public static void renderBaseInto(BufferedImage target, View view,
                                      BufferedImage carHead, BufferedImage carMiddle, BufferedImage carTail) {
        renderBaseInto(target, view, TrdmPisAssets.image(TrdmPisAssets.BACKGROUND),
                carHead, carMiddle, carTail);
    }

    /** 背景图由调用方提供：后台烘焙须先在渲染线程取好素材，勿跨线程访问资源管理器。 */
    public static void renderBaseInto(BufferedImage target, View view, BufferedImage background,
                                      BufferedImage carHead, BufferedImage carMiddle, BufferedImage carTail) {
        drawInto(target, view, null, background, carHead, carMiddle, carTail, false);
    }

    /** 将跑马灯单独叠到合成图（渲染器按 30Hz 调用）。 */
    public static void drawTickerInto(Graphics2D graphics, int width, String ticker, float offset) {
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        drawTicker(graphics, width / (float) CANVAS_WIDTH, ticker, offset);
    }

    private static void drawInto(BufferedImage target, View view, BufferedImage ad, BufferedImage background,
                                 BufferedImage carHead, BufferedImage carMiddle, BufferedImage carTail,
                                 boolean withTicker) {
        final int width = target.getWidth();
        final int height = target.getHeight();
        final Graphics2D graphics = target.createGraphics();
        try {
            graphics.setComposite(java.awt.AlphaComposite.Clear);
            graphics.fillRect(0, 0, width, height);
            graphics.setComposite(java.awt.AlphaComposite.SrcOver);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            final float scale = width / (float) CANVAS_WIDTH;

            if (background != null) {
                graphics.drawImage(background, 0, 0, width, height, null);
            }

            drawArrival(graphics, scale, view.first(), ETA_Y, DEST_Y);
            drawArrival(graphics, scale, view.second(), ETA_Y + ROW_STEP, DEST_Y + ROW_STEP);

            drawCentred(graphics, scale, view.clock(), LEFT_X, CLOCK_Y, INK_CLOCK, TEXT_COLOR, true);
            drawFitted(graphics, scale, view.date(), LEFT_X, DATE_Y, INK_WELCOME_WIDTH, TEXT_COLOR);

            drawAd(graphics, scale, ad);

            if (withTicker) {
                drawTicker(graphics, scale, view.ticker(), view.tickerOffset());
            }

            drawCars(graphics, scale, view.first(), carHead, carMiddle, carTail);
        } finally {
            graphics.dispose();
        }
    }

    /** 广告区的像素矩形 {@code {x, y, 宽, 高}}，位置须与 {@link #render} 一致，供渲染器叠画帧。 */
    public static int[] adRect(int width) {
        final float scale = width / (float) CANVAS_WIDTH;
        return new int[]{
                Math.round(AD_X * scale),
                Math.round(AD_Y * scale),
                Math.round(AD_W * scale),
                Math.round(AD_H * scale),
        };
    }

    /**
     * 底图缓存键：仅含影响底图像素的输入；到站时间按显示档位归一化，跨整分钟、换车、时钟或日期变化才重烘。
     * 广告和跑马灯是独立图层，不入键。
     */
    public static String contentKey(View view) {
        final StringBuilder key = new StringBuilder(96);
        appendArrivalKey(key, view.first());
        key.append('|');
        appendArrivalKey(key, view.second());
        key.append('|').append(view.clock()).append('|').append(view.date());
        return key.toString();
    }

    private static void appendArrivalKey(StringBuilder key, Arrival arrival) {
        if (arrival == null) {
            key.append("none");
            return;
        }
        // 与 drawArrival 档位一致：<=0 已到站、<60 即将进站、其余取整分钟。
        final int eta = arrival.etaSeconds();
        if (eta <= 0) {
            key.append('A');
        } else if (eta < 60) {
            key.append('S');
        } else {
            key.append(eta / 60);
        }
        key.append(',').append(cjkOnly(arrival.destination())).append(',').append(arrival.carCount());
    }

    /** 跑马灯四边形段：画布位置 u0~u1 与贴图坐标 tu0~tu1 均归一化到 0~1。 */
    public record TickerSegment(float u0, float u1, float tu0, float tu1) {
    }

    /**
     * 按滚动偏移把整轮跑马灯贴图切成四边形。窗口覆盖 {@code [offset - 窗口宽, offset]}，按轮宽取模；
     * 一轮比窗口窄时重复铺段（最多 8 段）。渲染只需平移 UV，无需重画文字或上传整张版面。
     * {@code offsetUnits}/{@code loopUnits} 均为画布单位，后者为一轮宽度。
     */
    public static java.util.List<TickerSegment> tickerSegments(float offsetUnits, float loopUnits) {
        final float visible = TICKER_END_X - TICKER_START_X;
        if (loopUnits <= 0F || visible <= 0F) {
            return java.util.List.of();
        }
        // 窗口左端在整轮中的位置；负数取模后归一到 [0, loop)。
        float textureStart = (offsetUnits - visible) % loopUnits;
        if (textureStart < 0F) {
            textureStart += loopUnits;
        }
        final java.util.List<TickerSegment> segments = new java.util.ArrayList<>(2);
        float cursor = TICKER_START_X;
        for (int guard = 0; guard < 8 && cursor < TICKER_END_X - 0.0001F; guard++) {
            final float width = Math.min(TICKER_END_X - cursor, loopUnits - textureStart);
            if (width <= 0.0001F) {
                break;
            }
            segments.add(new TickerSegment(
                    cursor / CANVAS_WIDTH, (cursor + width) / CANVAS_WIDTH,
                    textureStart / loopUnits, (textureStart + width) / loopUnits));
            cursor += width;
            textureStart = 0F;
        }
        return segments;
    }

    public static void drawAd(Graphics2D graphics, int width, BufferedImage ad) {
        if (ad == null) {
            return;
        }
        final int[] rect = adRect(width);
        graphics.drawImage(ad, rect[0], rect[1], rect[0] + rect[2], rect[1] + rect[3],
                0, 0, ad.getWidth(), ad.getHeight(), null);
    }

    private static void drawAd(Graphics2D graphics, float scale, BufferedImage ad) {
        if (ad == null) {
            return;
        }
        graphics.drawImage(ad, Math.round(AD_X * scale), Math.round(AD_Y * scale),
                Math.round((AD_X + AD_W) * scale), Math.round((AD_Y + AD_H) * scale),
                0, 0, ad.getWidth(), ad.getHeight(), null);
    }

    private static void drawArrival(Graphics2D graphics, float scale, Arrival arrival, float etaY, float destY) {
        if (arrival == null) {
            return;
        }
        final int eta = arrival.etaSeconds();
        if (eta <= 0) {
            drawCentred(graphics, scale, "已到站", LEFT_X, etaY, INK_ETA, ETA_COLOR, true);
        } else if (eta < 60) {
            drawCentred(graphics, scale, "即将进站", LEFT_X, etaY, INK_ETA, ETA_COLOR, true);
        } else {
            drawCentred(graphics, scale, String.valueOf(eta / 60), MINUTES_X, etaY, INK_MINUTES, ETA_COLOR, false);
            drawCentred(graphics, scale, "分钟", UNIT_X, etaY + UNIT_DY, INK_UNIT_TEXT, TEXT_COLOR, true);
        }
        drawCentred(graphics, scale, "开往:" + cjkOnly(arrival.destination()), LEFT_X, destY, INK_DEST,
                TEXT_COLOR, true);
    }

    private static void drawTicker(Graphics2D graphics, float scale, String ticker, float offset) {
        if (ticker == null || ticker.isEmpty()) {
            return;
        }
        final float inkPx = INK_TICKER * scale;
        final Font font = TrdmHeaderTextures.pisFont(inkPx / TrdmHeaderTextures.pisInkRatio()).deriveFont(Font.BOLD);
        graphics.setFont(font);
        final FontMetrics metrics = graphics.getFontMetrics(font);
        final float textWidth = metrics.stringWidth(ticker);
        if (textWidth <= 0) {
            return;
        }
        final float loopWidth = textWidth + TICKER_LOOP_GAP * scale;

        graphics.setClip(Math.round(TICKER_START_X * scale), Math.round(TICKER_CLIP_TOP * scale),
                Math.round((TICKER_END_X - TICKER_START_X) * scale),
                Math.round((TICKER_CLIP_BOTTOM - TICKER_CLIP_TOP) * scale));

        final float baseline = TICKER_Y * scale + inkPx * 0.42F;
        // 起点在条子右端，随偏移左移；补画下一轮接在后面。
        final float startX = TICKER_END_X * scale - offset * scale;
        graphics.setColor(new Color(TICKER_COLOR | 0xFF000000, true));
        graphics.drawString(ticker, startX, baseline);
        graphics.drawString(ticker, startX + loopWidth, baseline);

        graphics.setClip(null);
    }

    private static void drawCars(Graphics2D graphics, float scale, Arrival arrival,
                                BufferedImage carHead, BufferedImage carMiddle, BufferedImage carTail) {
        final int count = Math.max(1, arrival == null ? 0 : arrival.carCount());
        final float total = count * CAR_W + (count - 1) * CAR_GAP;
        final float startX = (CANVAS_WIDTH - total) / 2F;
        final float carY = CANVAS_HEIGHT - CAR_H - CAR_BOTTOM;
        for (int index = 0; index < count; index++) {
            final float carX = startX + index * (CAR_W + CAR_GAP);
            final BufferedImage sprite = count == 1 ? carHead
                    : index == 0 ? carHead
                    : index == count - 1 ? carTail
                    : carMiddle;
            if (sprite != null) {
                graphics.drawImage(sprite, Math.round(carX * scale), Math.round(carY * scale),
                        Math.round((carX + CAR_W) * scale), Math.round((carY + CAR_H) * scale),
                        0, 0, sprite.getWidth(), sprite.getHeight(), null);
            }
            float textX = carX + CAR_W / 2F;
            if (index > 0 && index < count - 1) {
                textX -= CAR_MIDDLE_NUMBER_DX;
            }
            drawCentred(graphics, scale, String.valueOf(index + 1), textX, carY + CAR_H / 2F - 1.2F,
                    INK_CAR_NUMBER, TEXT_COLOR, false);
        }
    }

    /** 靠缩放字号把一行字撑到指定宽度，不改字距；用于日期与背景欢迎语对齐。 */
    private static void drawFitted(Graphics2D graphics, float scale, String text, float x, float y,
                                   float targetWidthUnits, int color) {
        if (text == null || text.isEmpty()) {
            return;
        }
        final float probePx = 200F;
        final Font probe = TrdmHeaderTextures.pisFont(probePx).deriveFont(Font.BOLD);
        final float naturalWidth = graphics.getFontMetrics(probe).stringWidth(text);
        if (naturalWidth <= 0F) {
            return;
        }
        final float fontSize = probePx * (targetWidthUnits * scale) / naturalWidth;
        final Font font = TrdmHeaderTextures.pisFont(fontSize).deriveFont(Font.BOLD);
        graphics.setFont(font);
        final FontMetrics metrics = graphics.getFontMetrics(font);
        final float inkPx = fontSize * TrdmHeaderTextures.pisInkRatio();
        final float baseline = y * scale + inkPx * 0.42F;
        graphics.setColor(new Color(color | 0xFF000000, true));
        graphics.drawString(text, x * scale - metrics.stringWidth(text) / 2F, baseline);
    }

    /** 以 (x, y) 居中绘字；{@code inkUnits} 为字形墨水高度（画布单位）。 */
    private static void drawCentred(Graphics2D graphics, float scale, String text, float x, float y,
                                    float inkUnits, int color, boolean cjk) {
        if (text == null || text.isEmpty()) {
            return;
        }
        final float inkPx = inkUnits * scale;
        final float fontSize = inkPx / TrdmHeaderTextures.pisInkRatio();
        // 全版面统一用思源黑体（中文、数字、英文同一套字形）。
        final Font font = TrdmHeaderTextures.pisFont(fontSize).deriveFont(Font.BOLD);
        graphics.setFont(font);
        final FontMetrics metrics = graphics.getFontMetrics(font);
        graphics.setColor(new Color(color | 0xFF000000, true));
        final float px = x * scale;
        // 按字形墨水而非行高垂直居中。
        final float baseline = y * scale + inkPx * 0.42F;
        graphics.drawString(text, px - metrics.stringWidth(text) / 2F, baseline);
    }

    /** 取「中文|English」的中文段（对应脚本 {@code TextUtil.getCjkParts}）。 */
    private static String cjkOnly(String destination) {
        if (destination == null) {
            return "";
        }
        final String[] parts = destination.split("\\|");
        return parts[0].trim();
    }

    /** 跑马灯条的画布矩形：左、上、右、下。 */
    public static float[] tickerRect() {
        return new float[]{TICKER_START_X, TICKER_CLIP_TOP, TICKER_END_X, TICKER_CLIP_BOTTOM};
    }

    /** 只渲染静态版面（不含跑马灯），供方块上每秒重烘一次。 */
    public static BufferedImage renderPlate(int width, int height, View view, BufferedImage ad,
                                           BufferedImage carHead, BufferedImage carMiddle, BufferedImage carTail) {
        final View noTicker = new View(view.first(), view.second(), view.clock(), view.date(), "", 0F);
        return render(width, height, noTicker, ad, carHead, carMiddle, carTail);
    }

    /** 跑马灯贴图最大宽度；超出常见 GL 上限 8192 时降分辨率。 */
    private static final int MAX_STRIP_WIDTH = 8192;

    /** 将一整轮跑马灯（文字 + 空档）烘成透明底文字条，供渲染端平移 UV，无需每帧重烘整屏。 */
    public static TickerStrip renderTickerStrip(String ticker, int stripScale) {
        final String text = ticker == null ? "" : ticker;
        int scale = Math.max(1, stripScale);
        float loopUnits = measureTickerLoopUnits(text, scale);
        // 单屏最多可设 512 字，整轮贴图可能超过 GL 纹理宽度上限；降分辨率并保持 loopUnits，
        // UV 不变，宁可略糊也要能建出贴图。
        if (loopUnits * scale > MAX_STRIP_WIDTH) {
            scale = Math.max(1, (int) Math.floor(MAX_STRIP_WIDTH / loopUnits));
            loopUnits = measureTickerLoopUnits(text, scale);
        }
        final float inkPx = INK_TICKER * scale;
        final float fontSize = inkPx / TrdmHeaderTextures.pisInkRatio();

        final int width = Math.max(1, Math.round(loopUnits * scale));
        final int height = Math.max(1, Math.round((TICKER_CLIP_BOTTOM - TICKER_CLIP_TOP) * scale));
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            final Font font = TrdmHeaderTextures.pisFont(fontSize).deriveFont(Font.BOLD);
            graphics.setFont(font);
            graphics.setColor(new Color(TICKER_COLOR | 0xFF000000, true));
            // 基线与 drawTicker 一致；这里是裁剪带局部坐标，需减去顶边。
            final float baseline = (TICKER_Y - TICKER_CLIP_TOP) * scale + inkPx * 0.42F;
            graphics.drawString(text, 0F, baseline);
        } finally {
            graphics.dispose();
        }
        return new TickerStrip(image, loopUnits);
    }

    /** 一整轮文字的宽度（画布单位，含末尾空档）。 */
    private static float measureTickerLoopUnits(String text, int scale) {
        final float inkPx = INK_TICKER * scale;
        final float fontSize = inkPx / TrdmHeaderTextures.pisInkRatio();
        final BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D probeGraphics = probe.createGraphics();
        try {
            probeGraphics.setFont(TrdmHeaderTextures.pisFont(fontSize).deriveFont(Font.BOLD));
            final FontMetrics metrics = probeGraphics.getFontMetrics();
            return metrics.stringWidth(text) / (float) scale + TICKER_LOOP_GAP;
        } finally {
            probeGraphics.dispose();
        }
    }

    /** 跑马灯贴图条；{@code loopUnits} 为一轮宽度（画布单位 = 图宽 / 每单位像素数）。 */
    public record TickerStrip(BufferedImage image, float loopUnits) {
    }
}
