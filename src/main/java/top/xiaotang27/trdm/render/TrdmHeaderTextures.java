package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.platform.NativeImage;
import mtr.client.ClientCache;
import mtr.client.ClientData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import top.xiaotang27.trdm.Trdm;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 门楣吊板的动态贴图缓存 + AWT 排版。 */
public final class TrdmHeaderTextures {

    /** 普通吊板贴图高度 512 px：贴进 7/16 格高吊板近看不糊；宽度按门楣段宽高比换算。 */
    private static final int TEXTURE_HEIGHT = 512;

    /** 线路图贴图高度 1024 px：换乘文字仅占高度 3.8%，256 px 高时只有 10 px，故需更高分辨率。 */
    private static final int ROUTE_MAP_TEXTURE_HEIGHT = 1024;

    /** 线路图贴图总宽上限（px）；超过则压高度。 */
    private static final int ROUTE_MAP_MAX_TEXTURE_WIDTH = 4096;

    private static final int PANEL_MAX_TEXTURE_WIDTH = 4096;

    /** 装饰带贴图高度 160 px：带宽 4/16 格，即 640 px/格，人字纹与中央图文近看不糊。 */
    private static final int BAND_TEXTURE_HEIGHT = 160;
    private static final int BAND_MAX_TEXTURE_WIDTH = 4096;

    /** 站名牌贴图 512×384：对应牌面 1 格宽 × 3/4 格高（4:3），约 512 px/格。 */
    private static final int SIGN_TEXTURE_HEIGHT = 384;
    private static final int SIGN_TEXTURE_WIDTH = 512;

    /** 贴图缓存条目上限。太小会使同帧在用的贴图超限，在淘汰与重烘间抖动、画面闪烁。 */
    private static final int MAX_CACHE_SIZE = 128;
    private static final int TEXT_COLOR = 0xFF000000;

    /** 站名牌 / 门楣 / 吊板用系统黑体（SimHei），按候选顺序回退；仅 PIS 屏用 jar 内置思源黑体（{@link #pisFont(float)}）。 */
    private static final String[] FONT_CANDIDATES = {
            "SimHei", "黑体", "Microsoft YaHei",
            "Source Han Sans SC", "思源黑体", "Source Han Sans CN", "Source Han Sans",
            "Noto Sans CJK SC",
            "PingFang SC", "Heiti SC", "WenQuanYi Zen Hei", "Arial Unicode MS"
    };

    private static final String[] LATIN_FONT_CANDIDATES = {
            "Arial", "Liberation Sans", "Helvetica", "DejaVu Sans", "Nimbus Sans", "Segoe UI"
    };

    private static final Pattern ROUTE_NUMBER_PATTERN = Pattern.compile("^\\s*(\\d+)\\s*(.*)$");

    private static final Map<String, ResourceLocation> CACHE = new LinkedHashMap<>(16, 0.75F, true);
    private static final Set<String> PENDING = new HashSet<>();
    /** 烘焙失败的 key：同内容不重试，避免每帧重烘。 */
    private static final Set<String> FAILED = new HashSet<>();
    private static final Queue<Runnable> TASKS = new ConcurrentLinkedQueue<>();
    /** 待延迟释放的已淘汰贴图，避免当帧仍在使用时闪白 / 闪黑。 */
    private static final java.util.Deque<ResourceLocation> PENDING_RELEASE = new java.util.ArrayDeque<>();
    /** 再淘汰这么多张后才真正释放最老一张。 */
    private static final int RELEASE_GRACE = 32;

    private static Font baseFont;
    private static Font latinBaseFont;
    private static float inkRatio = -1F;
    private static float pisInkRatio = -1F;
    private static int counter;

    private TrdmHeaderTextures() {
    }

    /** 取门楣贴图（必要时异步生成）；返回 null 表示仍在烘焙，本帧不画。 */
    public static ResourceLocation get(long platformId, String stationName, List<Badge> badges, float aspect) {
        final String key = "name|" + platformId + "|" + stationName + "|" + badgeKey(badges) + "|" + formatAspect(aspect);
        final List<Badge> badgeSnapshot = new ArrayList<>(badges);
        return resolve(key, () -> generate(stationName, badgeSnapshot, aspect));
    }

    /** 站点信息吊板：箭头 + 开往 X + 下一站 Y；{@code destination} 为终点站（MTR 的「中文|English」原串）。 */
    public static ResourceLocation getStationInfo(long platformId, String destination, String nextStation, boolean arrowLeft, int blocks, float aspect) {
        final String key = "info|" + platformId + "|" + destination + "|" + nextStation + "|" + arrowLeft + "|" + blocks + "|" + formatAspect(aspect);
        return resolve(key, () -> generateStationInfo(destination, nextStation, arrowLeft, blocks, aspect));
    }

    /** 终点站吊板：居中「终点站 / Terminal Station」；内容与平台、方向无关，各牌一致。 */
    public static ResourceLocation getTerminal(long platformId, float aspect) {
        final String key = "terminal|" + platformId + "|" + formatAspect(aspect);
        return resolve(key, () -> generateTerminal(aspect));
    }

    /** 津滨轻轨站名板（门扇上方）：站名 + 线路牌 + 开往 / 下一站 / 上一站；排版见 {@link TrdmJinbinHeaderPanel}。 */
    public static ResourceLocation getJinbinStation(long platformId, int style, String stationName,
                                                    Badge routeBadge, boolean interchange, String destination,
                                                    String nextStation, String previousStation, boolean terminal,
                                                    boolean arrowLeft, float aspect) {
        final String key = "jinbin-station|" + style + "|" + platformId + "|" + stationName + "|" + badgeKey(
                routeBadge == null ? List.of() : List.of(routeBadge))
                + "|" + interchange + "|" + destination + "|" + nextStation + "|" + previousStation + "|" + terminal
                + "|" + arrowLeft + "|" + formatAspect(aspect);
        // 素材先在渲染线程读入缓存，后台只读
        TrdmSignAssets.primeAll();
        return resolve(key, () -> {
            final TextureSize size = panelTextureSize(aspect);
            return toNativeImage(TrdmJinbinHeaderPanel.render(size.width(), size.height(), style, stationName,
                    routeBadge, interchange, destination, nextStation, previousStation, terminal, arrowLeft));
        });
    }

    /** 线路图吊板：线路色横线 + 方向箭头 + 站点图标 + 斜排站名 + 换乘信息 + 图例；版式见 {@link TrdmRouteMap}。 */
    public static ResourceLocation getRouteMapPanel(long platformId, float aspect, boolean arrowLeft,
                                                   float runLeftFraction, float runRightFraction, String signature) {
        final String key = "rmap|" + platformId + "|" + arrowLeft + "|" + formatAspect(aspect)
                + "|" + formatAspect(runLeftFraction) + "|" + formatAspect(runRightFraction) + "|" + signature;
        return resolve(key, () -> generateRouteMapPanel(platformId, aspect, arrowLeft, runLeftFraction, runRightFraction));
    }

    /** 津滨轻轨线路图（bmt / 改造），版式见 {@link TrdmJinbinRouteMap}。 */
    public static ResourceLocation getJinbinRouteMap(long platformId, int style, float aspect, boolean arrowLeft,
                                                    float runLeftFraction, float runRightFraction, String signature) {
        final String key = "jinbin-rmap|" + style + "|" + platformId + "|" + arrowLeft + "|" + formatAspect(aspect)
                + "|" + formatAspect(runLeftFraction) + "|" + formatAspect(runRightFraction) + "|" + signature;
        TrdmSignAssets.primeAll();
        return resolve(key, () -> {
            final TrdmRouteMap.Model model = buildRouteMapModel(platformId, arrowLeft);
            if (model == null) {
                return null;
            }
            final TextureSize size = routeMapTextureSize(aspect);
            return toNativeImage(TrdmJinbinRouteMap.render(size.width(), size.height(), style, model,
                    runLeftFraction, runRightFraction));
        });
    }

    /** 站名牌贴图（1 × 3/4 格，4:3）；{@code stationName} 为 MTR 的「中文|English」本站名。 */
    public static ResourceLocation getStationSign(String stationName, String nextStation, int routeColor, boolean terminal) {
        final String key = "sign|" + stationName + "|" + nextStation + "|"
                + Integer.toHexString(routeColor & 0xFFFFFF) + "|" + terminal;
        // 文案先在渲染线程取好（语言表非线程安全）
        final String nextLabel = terminal
                ? Component.translatable("gui.trdm.station_sign.terminal").getString()
                : Component.translatable("gui.trdm.station_sign.next").getString();
        final String nextLabelEn = terminal
                ? Component.translatable("gui.trdm.station_sign.terminal_en").getString()
                : Component.translatable("gui.trdm.station_sign.next_en").getString();
        // 同步烘焙：站台一改，当帧就换牌面
        return resolveNow(key, () -> toNativeImage(TrdmStationSignPanel.render(
                SIGN_TEXTURE_WIDTH, SIGN_TEXTURE_HEIGHT, stationName, nextStation, routeColor,
                terminal, nextLabel, nextLabelEn)));
    }

    /** 大站名牌贴图：按整段宽高比烘焙（牌高 3/4 格，宽随合并段长度变），长牌只降分辨率不拉伸；渲染端按格切片，各取自己的 u 段。{@code stationName} 为 MTR「中文|English」本站名。 */
    public static ResourceLocation getBigStationSign(String stationName, List<Badge> badges, String exitName,
                                                     boolean zhanSuffix, boolean elevator, float aspect) {
        final List<Badge> badgeSnapshot = new ArrayList<>(badges);
        final String key = "bigsign|" + stationName + "|" + badgeKey(badgeSnapshot) + "|"
                + exitName + "|" + zhanSuffix + "|" + elevator + "|" + formatAspect(aspect);
        // 素材与文案在渲染线程备好，烘焙线程只读
        TrdmSignAssets.primeAll();
        final TrdmSignAssets.Sprite logo = TrdmSignAssets.sprite(TrdmSignAssets.STATION_LOGO);
        // 无障碍电梯图标：resources/assets/trdm/textures/block/sign/ 下有图才加载，缺失为 null（版面不占位）
        final TrdmSignAssets.Sprite elevatorIcon = elevator
                ? TrdmSignAssets.sprite(TrdmSignAssets.ACCESSIBLE_ELEVATOR) : null;
        final String elevatorCjk = Component.translatable("gui.trdm.big_sign.elevator_cjk").getString();
        final String elevatorEn = Component.translatable("gui.trdm.big_sign.elevator_en").getString();
        final String[] nameParts = splitName(stationName);
        final String cjk = nameParts[0];
        // ZHAN 牌名一律再加「站」（西站 → 西站站）；STATION 仅在缺「站」时补
        final String chineseBase = cjk.isEmpty()
                ? cjk
                : zhanSuffix || !cjk.endsWith("站") ? cjk + "站" : cjk;
        // 电梯牌在站名后接「无障碍电梯」
        final String chineseName = elevator ? chineseBase + elevatorCjk : chineseBase;
        final String suffix = zhanSuffix
                ? Component.translatable("gui.trdm.big_sign.suffix_zhan").getString()
                : Component.translatable("gui.trdm.big_sign.suffix_station").getString();
        final String base = nameParts[1].isEmpty() ? cjk : nameParts[1];
        final String upperBase = base.toUpperCase(Locale.ROOT);
        // 英文同规则：ZHAN 再加后缀（XI ZHAN → XI ZHAN ZHAN）
        final String latinBase = zhanSuffix || !upperBase.endsWith(suffix)
                ? upperBase + " " + suffix
                : upperBase;
        final String latin = elevator ? latinBase + " " + elevatorEn : latinBase;
        // 同步烘焙：出口、站名改完当帧生效，不能先画旧图
        return resolveNow(key, () -> {
            final TextureSize size = bigSignTextureSize(aspect);
            return toNativeImage(TrdmBigStationSignPanel.render(size.width(), size.height(),
                    chineseName, latin, badgeSnapshot, exitName == null ? "" : exitName, logo, elevatorIcon));
        });
    }

    /**
     * 站外线路导向牌灯箱版面：一张 W×2H 贴图装两面，上（v 0~0.5）正面、下（v 0.5~1）背面。
     * <p>两面各烘一份「布局左右镜像、元素不镜像」的版面，使两面的箭头世界同向、线路标签同侧，字仍为正；拼成一张后两面只差 v，避免误用对方版面。
     * @param mode 0 = 线路导向，1 = 地铁 Metro
     * @param arrowRight 存储的箭头设置：false = 正面箭头在右，true = 在左；背面自动镜像（箭头换边、编号块倒序、字不翻）
     * @param aspect 单个牌面的宽高比（贴图宽 / 半贴图高）
     */
    public static ResourceLocation getLineGuideSign(int mode, List<Badge> badges, boolean arrowRight, float aspect) {
        final List<Badge> badgeSnapshot = new ArrayList<>(badges);
        final String key = "linesign|" + mode + "|" + badgeKey(badgeSnapshot) + "|" + arrowRight
                + "|" + formatAspect(aspect);
        // 素材与文案在渲染线程备好（语言表非线程安全）
        TrdmSignAssets.primeAll();
        final TrdmSignAssets.Sprite logo = TrdmSignAssets.sprite(TrdmSignAssets.STATION_LOGO);
        // MTR arrow.png 原为朝左白箭头，朝右时镜像；正面箭头侧 = arrowRight，背面整体镜像，素材与箭头侧均取反
        final TrdmSignAssets.Sprite frontArrow = TrdmSignAssets.tintedSprite(TrdmSignAssets.MTR_ARROW, 0xFFFFFF,
                arrowRight);
        final TrdmSignAssets.Sprite backArrow = TrdmSignAssets.tintedSprite(TrdmSignAssets.MTR_ARROW, 0xFFFFFF,
                !arrowRight);
        final String metroCjk = Component.translatable("gui.trdm.line_sign.metro_cjk").getString();
        final String metroEn = Component.translatable("gui.trdm.line_sign.metro_en").getString();
        // 同步烘焙：增减线路当帧换图
        return resolveNow(key, () -> {
            final TextureSize size = bigSignTextureSize(aspect);
            final int width = size.width();
            final int height = size.height();
            // 上半 = 正面所见（同背面版布局：箭头换边、编号块倒序，使箭头仍朝观众所选侧）；下半为镜像版，贴背面后两面同向
            final BufferedImage front = TrdmLineGuideSignPanel.render(width, height, mode, badgeSnapshot,
                    !arrowRight, true, logo, backArrow, metroCjk, metroEn);
            final BufferedImage back = TrdmLineGuideSignPanel.render(width, height, mode, badgeSnapshot,
                    arrowRight, false, logo, frontArrow, metroCjk, metroEn);
            return toNativeImage(composeLineGuideSignAtlas(front, back));
        });
    }

    /** 正反两张同尺寸版面上下拼成一张贴图（上正下背）；单独公开供离线预览 / 单元测试核对。 */
    public static BufferedImage composeLineGuideSignAtlas(BufferedImage front, BufferedImage back) {
        final int width = Math.max(front.getWidth(), back.getWidth());
        final int height = front.getHeight() + back.getHeight();
        final BufferedImage atlas = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = atlas.createGraphics();
        try {
            graphics.drawImage(front, 0, 0, null);
            graphics.drawImage(back, 0, front.getHeight(), null);
        } finally {
            graphics.dispose();
        }
        return atlas;
    }

    /** 大站名牌贴图尺寸：高 384 px（牌高 3/4 格，≈512 px/格），宽按牌宽换算；宽高比上限 64（≈48 格），超宽则压高度保比例，只降分辨率不缩窄。 */
    public static TextureSize bigSignTextureSize(float aspect) {
        final float safe = Math.min(Math.max(aspect, 1F), 64F);
        float widthPx = 384F * safe;
        float heightPx = 384F;
        if (widthPx > 4096F) {
            widthPx = 4096F;
            heightPx = widthPx / safe;
        }
        return new TextureSize(Math.max(48, Math.round(widthPx)), Math.max(48, Math.round(heightPx)));
    }

    public record TextureSize(int width, int height) {
        public float aspect() {
            return width / (float) height;
        }
    }

    /** 线路图贴图尺寸：宽高比过大时固定总宽上限并压低高度，保持与四边形同比例（不拉伸），代价是分辨率略低。 */
    public static TextureSize routeMapTextureSize(float aspect) {
        final float safe = Math.min(Math.max(aspect, 0.5F), 48F);
        float widthPx = ROUTE_MAP_TEXTURE_HEIGHT * safe;
        float heightPx = ROUTE_MAP_TEXTURE_HEIGHT;
        if (widthPx > ROUTE_MAP_MAX_TEXTURE_WIDTH) {
            widthPx = ROUTE_MAP_MAX_TEXTURE_WIDTH;
            heightPx = widthPx / safe;
        }
        return new TextureSize(Math.max(48, Math.round(widthPx)), Math.max(48, Math.round(heightPx)));
    }

    public static TextureSize panelTextureSize(float aspect) {
        final float safe = Math.min(Math.max(aspect, 0.5F), 96F);
        float widthPx = TEXTURE_HEIGHT * safe;
        float heightPx = TEXTURE_HEIGHT;
        if (widthPx > PANEL_MAX_TEXTURE_WIDTH) {
            widthPx = PANEL_MAX_TEXTURE_WIDTH;
            heightPx = widthPx / safe;
        }
        return new TextureSize(Math.max(24, Math.round(widthPx)), Math.max(24, Math.round(heightPx)));
    }

    /** 装饰带贴图（线路色底 + 两端人字纹 + 中央图文）；{@code style} 见 {@link top.xiaotang27.trdm.control.PsdStyles}。 */
    public static ResourceLocation getDecalBand(int style, int routeColor, float aspect, boolean arrowLeft,
                                                boolean mirrorCentre) {
        return getDecalBand(style, routeColor, aspect, arrowLeft, mirrorCentre, false);
    }

    /** 同上，可关闭人字纹（{@code noChevron}）：端门只画线路色底 + 中央 slogan。 */
    public static ResourceLocation getDecalBand(int style, int routeColor, float aspect, boolean arrowLeft,
                                                boolean mirrorCentre, boolean noChevron) {
        final boolean chevronOnly = style == top.xiaotang27.trdm.control.PsdStyles.BAND_CHEVRON_ONLY;
        final String key = "band|" + style + "|" + Integer.toHexString(routeColor & 0xFFFFFF) + "|"
                + formatAspect(aspect) + "|" + arrowLeft + "|" + mirrorCentre + "|" + noChevron;
        // 中央图须在渲染线程先读（仅人字纹样式用不到），烘焙线程只读快照
        if (!chevronOnly) {
            TrdmDecalBand.primeCentre();
        }
        final TrdmSignAssets.Sprite centre = chevronOnly ? null : TrdmDecalBand.centreSprite(mirrorCentre);
        // 同步烘焙：线路色一换当帧重烘
        return resolveNow(key, () -> {
            final TextureSize size = bandTextureSize(aspect);
            return toNativeImage(TrdmDecalBand.render(size.width(), size.height(), routeColor, arrowLeft, centre,
                    chevronOnly, noChevron));
        });
    }

    /** 装饰带贴图尺寸：过宽时压高度保比例。 */
    public static TextureSize bandTextureSize(float aspect) {
        final float safe = Math.min(Math.max(aspect, 0.5F), 96F);
        float widthPx = BAND_TEXTURE_HEIGHT * safe;
        float heightPx = BAND_TEXTURE_HEIGHT;
        if (widthPx > BAND_MAX_TEXTURE_WIDTH) {
            widthPx = BAND_MAX_TEXTURE_WIDTH;
            heightPx = widthPx / safe;
        }
        return new TextureSize(Math.max(16, Math.round(widthPx)), Math.max(16, Math.round(heightPx)));
    }

    private static NativeImage generateRouteMapPanel(long platformId, float aspect, boolean arrowLeft,
                                                     float runLeftFraction, float runRightFraction) {
        final TrdmRouteMap.Model model = buildRouteMapModel(platformId, arrowLeft);
        if (model == null) {
            return null;
        }
        final TextureSize size = routeMapTextureSize(aspect);
        return toNativeImage(TrdmRouteMap.render(size.width(), size.height(), model, runLeftFraction, runRightFraction));
    }

    /** 把 MTR 线路数据转为线路图模型。 */
    static TrdmRouteMap.Model buildRouteMapModel(long platformId, boolean arrowLeft) {
        final List<ClientCache.PlatformRouteDetails> routes = ClientData.DATA_CACHE.requestPlatformIdToRoutes(platformId);
        if (routes.isEmpty()) {
            return null;
        }
        final List<ClientCache.PlatformRouteDetails> sorted = new ArrayList<>(routes);
        sorted.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.routeName, b.routeName));
        final ClientCache.PlatformRouteDetails route = sorted.get(0);
        final List<ClientCache.PlatformRouteDetails.StationDetails> stations = route.stationDetails;
        if (stations.isEmpty()) {
            return null;
        }

        // 素材须在渲染线程预读入缓存
        TrdmSignAssets.primeAll();

        final String[] routeName = splitRouteNameRaw(route.routeName);
        final List<TrdmRouteMap.Station> entries = new ArrayList<>();
        for (final ClientCache.PlatformRouteDetails.StationDetails details : stations) {
            final String[] parts = splitName(details.stationName);
            final List<TrdmRouteMap.Line> interchange = new ArrayList<>();
            for (final ClientCache.ColorNameTuple tuple : details.interchangeRoutes) {
                final String[] lineName = splitRouteNameRaw(tuple.name);
                // MTR 数据偶尔把本站线路也列入换乘，剔掉自己
                if (lineName[0].equals(routeName[0]) && lineName[1].equals(routeName[1])) {
                    continue;
                }
                interchange.add(new TrdmRouteMap.Line(tuple.color, lineName[0], lineName[1]));
            }
            interchange.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.chineseName(), b.chineseName()));
            entries.add(new TrdmRouteMap.Station(parts[0].isEmpty() ? parts[1] : parts[0],
                    parts[0].isEmpty() ? "" : parts[1], interchange));
        }

        return new TrdmRouteMap.Model(entries, route.currentStationIndex, route.routeColor,
                routeName[0], routeName[1], arrowLeft);
    }

    /** 线路名拆成「中文 / 英文」，英文保持原大小写。 */
    private static String[] splitRouteNameRaw(String routeName) {
        final String name = routeName == null ? "" : routeName.trim();
        final String[] parts = name.split("\\|");
        if (parts.length == 1) {
            return new String[]{name, ""};
        }
        final StringBuilder english = new StringBuilder();
        for (int i = 1; i < parts.length; i++) {
            final String part = parts[i].trim();
            if (!part.isEmpty()) {
                if (english.length() > 0) {
                    english.append(' ');
                }
                english.append(part);
            }
        }
        return new String[]{parts[0].trim(), english.toString()};
    }

    private static void fillBackground(Graphics2D graphics, int width, int height) {
        graphics.setColor(new Color(0xFFFFFFFF, true));
        graphics.fillRect(0, 0, width, height);
    }

    private static NativeImage toNativeImage(BufferedImage image) {
        final int width = image.getWidth();
        final int height = image.getHeight();
        final int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        final NativeImage nativeImage = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                nativeImage.setPixelRGBA(x, y, toNativePixel(pixels[y * width + x]));
            }
        }
        return nativeImage;
    }

    private static String formatAspect(float aspect) {
        return String.format(Locale.ROOT, "%.4f", aspect);
    }

    private static ResourceLocation resolve(String key, java.util.function.Supplier<NativeImage> supplier) {
        flush();

        final ResourceLocation cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        if (PENDING.add(key)) {
            CompletableFuture.supplyAsync(() -> {
                try {
                    return supplier.get();
                } catch (Exception ignored) {
                    return null;
                }
            }).thenAccept(image -> TASKS.add(() -> register(key, image)));
        }

        return null;
    }

    /** 当场烘焙并在这一帧注册（阻塞渲染线程）。 */
    private static ResourceLocation resolveNow(String key, java.util.function.Supplier<NativeImage> supplier) {
        flush();
        if (FAILED.size() > 64) {
            FAILED.clear();
        }

        final ResourceLocation cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        if (FAILED.contains(key)) {
            return null;
        }

        final NativeImage image;
        try {
            image = supplier.get();
        } catch (Exception ignored) {
            FAILED.add(key);
            return null;
        }
        if (image == null) {
            FAILED.add(key);
            return null;
        }
        register(key, image);
        return CACHE.get(key);
    }

    private static String badgeKey(List<Badge> badges) {
        final StringBuilder builder = new StringBuilder();
        for (final Badge badge : badges) {
            builder.append(badge.color()).append(':').append(badge.chineseName()).append(':').append(badge.englishName()).append(';');
        }
        return builder.toString();
    }

    /** 在渲染线程执行排队的贴图注册任务。 */
    private static void flush() {
        Runnable task;
        while ((task = TASKS.poll()) != null) {
            task.run();
        }
    }

    /** 客户端关闭中：此时不碰 TextureManager，避免 close() 遍历时并发修改。 */
    private static volatile boolean SHUTTING_DOWN;

    public static void shutdown() {
        SHUTTING_DOWN = true;
        TASKS.clear();
        PENDING.clear();
    }

    private static void register(String key, NativeImage image) {
        if (SHUTTING_DOWN) {
            PENDING.remove(key);
            return;
        }
        PENDING.remove(key);
        if (image == null) {
            return;
        }

        final DynamicTexture texture = new DynamicTexture(image);
        // 线性过滤：矢量文字双线性采样锯齿更少
        texture.setFilter(true, false);
        final ResourceLocation location = new ResourceLocation(Trdm.MOD_ID, "dynamic/header_" + (counter++));
        Minecraft.getInstance().getTextureManager().register(location, texture);
        CACHE.put(key, location);

        while (CACHE.size() > MAX_CACHE_SIZE) {
            final Iterator<Map.Entry<String, ResourceLocation>> iterator = CACHE.entrySet().iterator();
            final ResourceLocation eldest = iterator.next().getValue();
            iterator.remove();
            // 不立刻 release：当帧可能仍有渲染器在用，提前释放会闪白 / 闪黑；挂入待释放队列，再淘汰一批后释放
            PENDING_RELEASE.addLast(eldest);
            while (PENDING_RELEASE.size() > RELEASE_GRACE) {
                Minecraft.getInstance().getTextureManager().release(PENDING_RELEASE.pollFirst());
            }
        }
    }

    /** 离线预览：直接画门楣「站名吊板」，不注册贴图、不碰渲染线程。 */
    public static BufferedImage previewStationNamePanel(String stationName, List<Badge> badges, float aspect) {
        final TextureSize size = panelTextureSize(aspect);
        final int width = size.width();
        final int height = size.height();
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        final Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            fillBackground(graphics, width, height);
            layout(graphics, width, height, stationName, badges);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static NativeImage generate(String stationName, List<Badge> badges, float aspect) {        // 等比尺寸，避免横向拉伸
        final TextureSize size = panelTextureSize(aspect);
        final int width = size.width();
        final int height = size.height();
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            fillBackground(graphics, width, height);
            layout(graphics, width, height, stationName, badges);
        } finally {
            graphics.dispose();
        }

        final int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        final NativeImage nativeImage = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                nativeImage.setPixelRGBA(x, y, toNativePixel(pixels[y * width + x]));
            }
        }
        return nativeImage;
    }

    private static NativeImage generateTerminal(float aspect) {
        final TextureSize size = panelTextureSize(aspect);
        final int width = size.width();
        final int height = size.height();
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            fillBackground(graphics, width, height);
            drawStationName(graphics, width / 2, height / 2, "终点站", "Terminal Station",
                    height * 0.44F, height * 0.22F, Math.max(1, Math.round(height * 0.085F)));
        } finally {
            graphics.dispose();
        }

        final int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        final NativeImage nativeImage = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                nativeImage.setPixelRGBA(x, y, toNativePixel(pixels[y * width + x]));
            }
        }
        return nativeImage;
    }

    /** 站点信息吊板：箭头 + 开往 X / TO X + 下一站 / Next Station + Y / Y EN；箭头朝右时整版水平镜像。 */
    private static NativeImage generateStationInfo(String destination, String nextStation, boolean arrowLeft, int blocks, float aspect) {
        return toNativeImage(stationInfoImage(destination, nextStation, arrowLeft, blocks, aspect));
    }

    /** 站点信息吊板图像本体；离线预览共用此入口。 */
    public static BufferedImage stationInfoImage(String destination, String nextStation, boolean arrowLeft, int blocks, float aspect) {
        final TextureSize size = panelTextureSize(aspect);
        final int width = size.width();
        final int height = size.height();
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            fillBackground(graphics, width, height);
            layoutStationInfo(graphics, width, height, destination, nextStation, arrowLeft, blocks);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static void layoutStationInfo(Graphics2D graphics, int width, int height, String destination, String nextStation, boolean arrowLeft, int blocks) {
        final String[] destinationParts = splitName(destination);
        final String[] nextParts = splitName(nextStation);

        final String destinationChinese = destinationParts[0].isEmpty() ? destinationParts[1] : "开往" + destinationParts[0];
        final String destinationEnglish = destinationParts[0].isEmpty() || destinationParts[1].isEmpty() ? "" : "TO " + destinationParts[1];
        final String nextLabelChinese = "下一站";
        final String nextLabelEnglish = "Next Station";
        final String nextChinese = nextParts[0].isEmpty() ? nextParts[1] : nextParts[0];
        final String nextEnglish = nextParts[0].isEmpty() ? "" : nextParts[1];

        float destinationChineseSize = height * 0.37F;
        float destinationEnglishSize = height * 0.16F;
        float nextLabelChineseSize = height * 0.12F;
        float nextLabelEnglishSize = height * 0.095F;
        float nextChineseSize = height * 0.12F;
        float nextEnglishSize = height * 0.095F;
        float arrowWidth = height * 0.53F;
        float arrowHeight = height * 0.32F;
        final float margin = width * 0.05F;
        final float arrowGap = height * 0.12F;
        final float blockGap = height * 0.18F;
        final float labelGap = height * 0.10F;
        final float destinationLineGap = height * 0.10F;
        final float nextLineGap = height * 0.015F;
        final boolean wide = blocks >= 3;

        // 箭头素材须在渲染线程预读（资源管理器非线程安全）
        TrdmArrowAsset.getArrow();

        // 整组放不下时等比缩小全部字号与箭头
        for (int iteration = 0; iteration < 4; iteration++) {
            final float destinationCell = Math.max(
                    textWidth(graphics, destinationChinese, font(destinationChineseSize)),
                    destinationEnglish.isEmpty() ? 0 : textWidth(graphics, destinationEnglish, latinFont(destinationEnglishSize)));
            final float nextCell = nextCellWidth(graphics, nextLabelChinese, nextLabelEnglish, nextChinese, nextEnglish,
                    nextLabelChineseSize, nextLabelEnglishSize, nextChineseSize, nextEnglishSize, labelGap);
            final float needed = arrowWidth + arrowGap + destinationCell + blockGap + nextCell;
            final float available = wide ? width * 2F / 3F : width - margin * 2F;
            if (needed <= available || needed <= 0) {
                break;
            }
            final float shrink = Math.max(0.3F, available / needed * 0.97F);
            destinationChineseSize *= shrink;
            destinationEnglishSize *= shrink;
            nextLabelChineseSize *= shrink;
            nextLabelEnglishSize *= shrink;
            nextChineseSize *= shrink;
            nextEnglishSize *= shrink;
            arrowWidth *= shrink;
            arrowHeight *= shrink;
        }

        final Font destinationChineseFont = font(destinationChineseSize);
        final Font destinationEnglishFont = latinFont(destinationEnglishSize);
        final Font nextLabelChineseFont = font(nextLabelChineseSize);
        final Font nextLabelEnglishFont = latinFont(nextLabelEnglishSize);
        final Font nextChineseFont = font(nextChineseSize);
        final Font nextEnglishFont = latinFont(nextEnglishSize);

        final float destinationBigWidth = textWidth(graphics, destinationChinese, destinationChineseFont);
        final float destinationEnglishWidth = textWidth(graphics, destinationEnglish, destinationEnglishFont);
        final float nextLabelChineseWidth = textWidth(graphics, nextLabelChinese, nextLabelChineseFont);
        final float nextLabelEnglishWidth = textWidth(graphics, nextLabelEnglish, nextLabelEnglishFont);
        final float nextChineseWidth = textWidth(graphics, nextChinese, nextChineseFont);
        final float nextEnglishWidth = textWidth(graphics, nextEnglish, nextEnglishFont);

        // 下一站列分两子列：标签列与站名列，上下对应
        final float nextLabelColumn = Math.max(nextLabelChineseWidth, nextLabelEnglishWidth);
        final float nextNameColumn = Math.max(nextChineseWidth, nextEnglishWidth);
        final float destinationCell = Math.max(destinationBigWidth, destinationEnglishWidth);
        final float nextCell = nextLabelColumn + labelGap + nextNameColumn;
        final float groupWidth = arrowWidth + arrowGap + destinationCell + blockGap + nextCell;

        final FontMetrics destinationChineseMetrics = graphics.getFontMetrics(destinationChineseFont);
        final FontMetrics destinationEnglishMetrics = graphics.getFontMetrics(destinationEnglishFont);
        final FontMetrics nextChineseMetrics = graphics.getFontMetrics(nextChineseFont);

        final int totalHeight = destinationChineseMetrics.getAscent() + Math.round(destinationLineGap) + destinationEnglishMetrics.getAscent();
        final int top = (height - totalHeight) / 2;
        final int destinationChineseBaseline = top + destinationChineseMetrics.getAscent();
        final int englishBaseline = destinationChineseBaseline + Math.round(destinationLineGap) + destinationEnglishMetrics.getAscent();
        // 下一站列行距更小，但英文基线仍与左侧英文齐平
        final int nextChineseBaseline = englishBaseline - Math.round(nextLineGap) - nextChineseMetrics.getAscent();

        final float startX;
        final float endX;
        if (wide) {
            startX = width / 6F;
            endX = width * 5F / 6F;
        } else {
            startX = Math.max(margin, (width - groupWidth) / 2F);
            endX = startX + groupWidth;
        }

        final float arrowX;
        final float destinationX;
        final float nextX;
        if (arrowLeft) {
            arrowX = startX;
            destinationX = startX + arrowWidth + arrowGap;
            nextX = endX - nextCell;
        } else {
            arrowX = endX - arrowWidth;
            destinationX = endX - arrowWidth - arrowGap - destinationCell;
            nextX = startX;
        }

        graphics.setColor(new Color(TEXT_COLOR, true));

        drawMaybeBold(graphics, destinationChinese, align(destinationX, destinationCell, destinationBigWidth, arrowLeft), destinationChineseBaseline, destinationChineseFont, true);
        if (!destinationEnglish.isEmpty()) {
            drawMaybeBold(graphics, destinationEnglish, align(destinationX, destinationCell, destinationEnglishWidth, arrowLeft), englishBaseline, destinationEnglishFont, true);
        }

        graphics.setFont(nextLabelChineseFont);
        graphics.drawString(nextLabelChinese, align(nextX, nextLabelColumn, nextLabelChineseWidth, arrowLeft), nextChineseBaseline);
        graphics.setFont(nextChineseFont);
        graphics.drawString(nextChinese, align(nextX + nextLabelColumn + labelGap, nextNameColumn, nextChineseWidth, arrowLeft), nextChineseBaseline);

        graphics.setFont(nextLabelEnglishFont);
        graphics.drawString(nextLabelEnglish, align(nextX, nextLabelColumn, nextLabelEnglishWidth, arrowLeft), englishBaseline);
        if (!nextEnglish.isEmpty()) {
            graphics.setFont(nextEnglishFont);
            graphics.drawString(nextEnglish, align(nextX + nextLabelColumn + labelGap, nextNameColumn, nextEnglishWidth, arrowLeft), englishBaseline);
        }

        drawArrow(graphics, arrowX, (height - arrowHeight) / 2F, arrowWidth, arrowHeight, arrowLeft);
    }

    private static float nextCellWidth(Graphics2D graphics, String labelChinese, String labelEnglish, String nextChinese, String nextEnglish,
                                       float labelChineseSize, float labelEnglishSize, float chineseSize, float englishSize, float labelGap) {
        final float labelColumn = Math.max(
                textWidth(graphics, labelChinese, font(labelChineseSize)),
                textWidth(graphics, labelEnglish, latinFont(labelEnglishSize)));
        final float nameColumn = Math.max(
                textWidth(graphics, nextChinese, font(chineseSize)),
                nextEnglish.isEmpty() ? 0 : textWidth(graphics, nextEnglish, latinFont(englishSize)));
        return labelColumn + labelGap + nameColumn;
    }

    private static float align(float cellX, float cellWidth, float itemWidth, boolean arrowLeft) {
        return arrowLeft ? cellX : cellX + cellWidth - itemWidth;
    }

    /** AWT 不会给无粗体字重的字体（如 SimHei）合成粗体，这里横向重描约 1~2 px 模拟。 */
    private static void drawMaybeBold(Graphics2D graphics, String text, float x, float baseline, Font font, boolean bold) {
        graphics.setFont(font);
        graphics.drawString(text, x, baseline);
        if (bold) {
            graphics.drawString(text, x + Math.max(0.8F, font.getSize2D() * 0.025F), baseline);
        }
    }

    /** 实心箭头：优先用 {@code trdm:textures/block/sign/arrow.png}（朝右素材，朝左时翻转），缺失时退回同比例矢量多边形。 */
    private static void drawArrow(Graphics2D graphics, float x, float y, float width, float height, boolean left) {
        final BufferedImage asset = TrdmArrowAsset.getArrow();
        final int x1 = Math.round(x);
        final int y1 = Math.round(y);
        final int x2 = Math.round(x + width);
        final int y2 = Math.round(y + height);

        if (asset != null) {
            if (left) {
                // 朝左时对调目标矩形左右端即水平翻转
                graphics.drawImage(asset, x2, y1, x1, y2, 0, 0, asset.getWidth(), asset.getHeight(), null);
            } else {
                graphics.drawImage(asset, x1, y1, x2, y2, 0, 0, asset.getWidth(), asset.getHeight(), null);
            }
            return;
        }

        final int tipX = x1;
        final int endX = x2;
        final int centerY = Math.round(y + height / 2F);
        final int halfHeight = Math.max(1, Math.round(height / 2F));
        final int headWidth = Math.max(2, Math.round(width * 0.53F));
        final int halfShaft = Math.max(1, Math.round(height * 0.20F));

        if (left) {
            graphics.fillPolygon(
                    new int[]{tipX, tipX + headWidth, tipX + headWidth, endX, endX, tipX + headWidth, tipX + headWidth},
                    new int[]{centerY, centerY - halfHeight, centerY - halfShaft, centerY - halfShaft, centerY + halfShaft, centerY + halfShaft, centerY + halfHeight},
                    7);
        } else {
            graphics.fillPolygon(
                    new int[]{endX, endX - headWidth, endX - headWidth, tipX, tipX, endX - headWidth, endX - headWidth},
                    new int[]{centerY, centerY - halfHeight, centerY - halfShaft, centerY - halfShaft, centerY + halfShaft, centerY + halfShaft, centerY + halfHeight},
                    7);
        }
    }

    /** BufferedImage 为 ARGB，setPixelRGBA 需要 R/B 互换（同 MTR 的 invertColor）。 */
    private static int toNativePixel(int argb) {
        return (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >> 16) & 0xFF);
    }

    private static void layout(Graphics2D graphics, int width, int height, String stationName, List<Badge> badges) {
        final String[] nameParts = splitName(stationName);
        final String chinese = nameParts[0];
        final String english = nameParts[1];

        final int count = badges.size();
        // 换乘标志两侧都要：单线时同一标志左右各画一次，多线按半数分到两侧
        final int leftCount;
        final int rightCount;
        if (count == 1) {
            leftCount = 1;
            rightCount = 1;
        } else {
            leftCount = (count + 1) / 2;
            rightCount = count - leftCount;
        }

        float badgeSize = height * 0.62F;
        float badgeGap = height * 0.08F;
        float margin = height * 0.05F;
        float labelGap = height * 0.10F;

        // 两侧标志各最多占可用宽度的 30%，超出则等比缩小
        final float sideBudget = (width - margin * 2) * 0.30F;
        final int rightFrom = count == 1 ? 0 : leftCount;
        float widestGroup = Math.max(groupWidth(graphics, badges, 0, leftCount, badgeSize, badgeGap),
                groupWidth(graphics, badges, rightFrom, rightCount, badgeSize, badgeGap));
        if (widestGroup > sideBudget && widestGroup > 0) {
            final float shrink = sideBudget / widestGroup;
            badgeSize *= shrink;
            badgeGap *= shrink;
        }

        final float usedByBadges = Math.max(groupWidth(graphics, badges, 0, leftCount, badgeSize, badgeGap),
                groupWidth(graphics, badges, rightFrom, rightCount, badgeSize, badgeGap));
        final float available = width - margin * 2 - 2 * usedByBadges - 2 * labelGap;

        float chineseSize = height * 0.44F;
        float englishSize = height * 0.22F;
        final float natural = Math.max(
                textWidth(graphics, chinese, font(chineseSize)),
                english.isEmpty() ? 0 : textWidth(graphics, english, latinFont(englishSize)));
        if (natural > available && natural > 0) {
            final float shrink = Math.max(0.25F, available / natural);
            chineseSize *= shrink;
            englishSize *= shrink;
        }

        final int centerX = width / 2;
        final int centerY = height / 2;

        if (leftCount > 0) {
            float x = margin;
            for (int i = 0; i < leftCount; i++) {
                final Badge badge = badges.get(i % count);
                final float badgeWidth = badgeWidth(graphics, badgeSize, badge);
                drawBadge(graphics, Math.round(x), Math.round((height - badgeSize) / 2F),
                        Math.round(badgeWidth), Math.round(badgeSize), badge, 0F);
                x += badgeWidth + badgeGap;
            }
        }
        if (rightCount > 0) {
            float x = width - margin - groupWidth(graphics, badges, rightFrom, rightCount, badgeSize, badgeGap);
            for (int i = 0; i < rightCount; i++) {
                final Badge badge = badges.get(count == 1 ? 0 : leftCount + i);
                final float badgeWidth = badgeWidth(graphics, badgeSize, badge);
                drawBadge(graphics, Math.round(x), Math.round((height - badgeSize) / 2F),
                        Math.round(badgeWidth), Math.round(badgeSize), badge, 0F);
                x += badgeWidth + badgeGap;
            }
        }

        drawStationName(graphics, centerX, centerY, chinese, english, chineseSize, englishSize, Math.max(1, Math.round(height * 0.085F)));
    }

    private static float groupWidth(Graphics2D graphics, java.util.List<Badge> badges, int from, int blocks,
                                    float height, float gap) {
        if (blocks <= 0 || badges.isEmpty()) {
            return 0F;
        }
        float total = 0F;
        for (int i = 0; i < blocks; i++) {
            total += badgeWidth(graphics, height, badges.get((from + i) % badges.size()));
        }
        return total + (blocks - 1) * gap;
    }

    /** 中文在上、英文在下，两行水平居中；英文按字号缩放到与中文同宽（不改字距）。 */
    static void drawStationName(Graphics2D graphics, int centerX, int centerY, String chinese, String english, float chineseSize, float englishSize, int lineGap) {
        drawStationName(graphics, centerX, centerY, chinese, english, chineseSize, englishSize, lineGap, 0.25F, 0.85F);
    }

    /** 同上，可指定英文缩放范围（站名牌英文更小，吊板要铺满中文行宽）。 */
    static void drawStationName(Graphics2D graphics, int centerX, int centerY, String chinese, String english,
                                float chineseSize, float englishSize, int lineGap,
                                float englishMinScale, float englishMaxScale) {
        if (chinese.isEmpty() && english.isEmpty()) {
            return;
        }

        graphics.setColor(new Color(TEXT_COLOR, true));

        if (english.isEmpty()) {
            drawCentered(graphics, chinese, font(chineseSize), centerX, centerY);
            return;
        }
        if (chinese.isEmpty()) {
            drawCentered(graphics, english, latinFont(englishSize), centerX, centerY);
            return;
        }

        final Font chineseFont = font(chineseSize);
        final FontMetrics chineseMetrics = graphics.getFontMetrics(chineseFont);
        final float chineseWidth = textWidth(graphics, chinese, chineseFont);

        englishSize = fitFontSize(graphics, english, englishSize, chineseWidth, englishMinScale, englishMaxScale, chineseSize);
        final Font englishFont = latinFont(englishSize);
        final FontMetrics englishMetrics = graphics.getFontMetrics(englishFont);

        final int totalHeight = chineseMetrics.getAscent() + lineGap + englishMetrics.getAscent();
        final int top = centerY - totalHeight / 2;
        final int chineseBaseline = top + chineseMetrics.getAscent();

        drawCenteredAtBaseline(graphics, chinese, chineseFont, centerX, chineseBaseline);
        drawCenteredAtBaseline(graphics, english, englishFont, centerX, chineseBaseline + lineGap + englishMetrics.getAscent());
    }

    /** 求使文字宽等于目标宽度的字号，并夹到 [minScale, maxScale] × referenceSize。 */
    private static float fitFontSize(Graphics2D graphics, String text, float nominalSize, float targetWidth, float minScale, float maxScale, float referenceSize) {
        final float measured = textWidth(graphics, text, latinFont(nominalSize));
        if (measured <= 0 || targetWidth <= 0) {
            return nominalSize;
        }
        final float fitted = nominalSize * targetWidth / measured;
        return Math.max(referenceSize * minScale, Math.min(referenceSize * maxScale, fitted));
    }

    private static void drawCentered(Graphics2D graphics, String text, Font font, int centerX, int centerY) {
        final FontMetrics metrics = graphics.getFontMetrics(font);
        graphics.setFont(font);
        graphics.drawString(text, centerX - textWidth(graphics, text, font) / 2F, centerY + (metrics.getAscent() - metrics.getDescent()) / 2F);
    }

    private static void drawCenteredAtBaseline(Graphics2D graphics, String text, Font font, int centerX, float baseline) {
        graphics.setFont(font);
        graphics.drawString(text, centerX - textWidth(graphics, text, font) / 2F, baseline);
    }

    static void drawBadge(Graphics2D graphics, int x, int y, int size, Badge badge) {
        drawBadge(graphics, x, y, size, size, badge, 0F);
    }

    /** 画线路编号标识；{@code outlineWidth} 为白色描边粗细（像素，0 = 不描边）。 */
    static void drawBadge(Graphics2D graphics, int x, int y, int size, Badge badge, float outlineWidth) {
        drawBadge(graphics, x, y, size, size, badge, outlineWidth);
    }

    /** 纯文字线路名：中文字号 / 牌高。 */
    private static final float TEXT_NAME_SIZE = 0.38F;
    /** 纯文字线路名：英文字号 / 牌高。 */
    private static final float TEXT_SUB_SIZE = 0.24F;
    /** 纯文字线路名：文字到左右边框的留白（相对牌高）。 */
    private static final float TEXT_PADDING = 0.17F;

    static float badgeWidth(Graphics2D graphics, float height, Badge badge) {
        if (!isTextOnly(badge)) {
            return height;
        }
        final String chinese = badge.chineseName() == null ? "" : badge.chineseName();
        final String english = badge.englishName() == null ? "" : badge.englishName();
        float textWidth = 0F;
        if (graphics != null) {
            textWidth = textWidth(graphics, chinese, font(height * TEXT_NAME_SIZE));
            if (!english.isEmpty()) {
                textWidth = Math.max(textWidth, textWidth(graphics, english, latinFont(height * TEXT_SUB_SIZE)));
            }
        } else {
            // 无画布时按每汉字约 0.6 倍牌高估算，仅作占位
            textWidth = height * 0.6F * Math.max(1, chinese.length());
        }
        return Math.max(height, textWidth + height * TEXT_PADDING * 2F);
    }

    /** 是否纯文字线路（线路名无数字，按「津静线」样式绘制）。 */
    static boolean isTextOnly(Badge badge) {
        return badge != null && splitRouteNumber(badge.chineseName())[0].isEmpty();
    }

    /** 画指定宽度的线路编号标识：纯文字线路走文字牌，其余走数字编号块。 */
    static void drawBadge(Graphics2D graphics, int x, int y, int width, int height, Badge badge, float outlineWidth) {
        if (isTextOnly(badge)) {
            drawTextBadge(graphics, x, y, width, height, badge);
            return;
        }
        final int size = Math.min(width, height);
        final Color fill = new Color(badge.color() | 0xFF000000, true);
        final int arc = Math.max(2, Math.round(size * 0.18F));
        graphics.setColor(fill);
        graphics.fillRoundRect(x, y, size, size, arc, arc);

        if (outlineWidth > 0F) {
            final float inset = outlineWidth / 2F;
            graphics.setStroke(new BasicStroke(outlineWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            graphics.setColor(new Color(0xFFFFFFFF, true));
            graphics.drawRoundRect(Math.round(x + inset), Math.round(y + inset),
                    Math.round(size - outlineWidth), Math.round(size - outlineWidth), arc, arc);
        }

        final int textColor = isLightColor(badge.color()) ? 0xFF000000 : 0xFFFFFFFF;
        graphics.setColor(new Color(textColor, true));

        final String[] numberParts = splitRouteNumber(badge.chineseName());
        final String number = numberParts[0];
        final String suffix = numberParts[1];
        final String english = badge.englishName();

        // 大数字占左半，右侧「号线」上、「Line N」下
        final float padding = size * 0.06F;
        final float gap = size * 0.04F;

        float numberSize = size * 0.72F;
        float suffixSize = size * 0.25F;
        float englishSize = size * 0.21F;
        // 数字用 Arial，不用黑体
        Font numberFont = latinFont(numberSize);
        Font suffixFont = font(suffixSize);
        Font englishFont = latinFont(englishSize);
        float numberWidth = textWidth(graphics, number, numberFont);
        float suffixWidth = suffix.isEmpty() ? 0 : textWidth(graphics, suffix, suffixFont);
        float englishWidth = english.isEmpty() ? 0 : textWidth(graphics, english, englishFont);
        float columnWidth = Math.max(suffixWidth, englishWidth);

        final float available = size - padding * 2 - gap;
        final float natural = numberWidth + columnWidth;
        if (natural > available && natural > 0) {
            final float shrink = available / natural;
            numberSize *= shrink;
            suffixSize *= shrink;
            englishSize *= shrink;
            numberFont = latinFont(numberSize);
            suffixFont = font(suffixSize);
            englishFont = latinFont(englishSize);
            numberWidth = textWidth(graphics, number, numberFont);
            suffixWidth = suffix.isEmpty() ? 0 : textWidth(graphics, suffix, suffixFont);
            englishWidth = english.isEmpty() ? 0 : textWidth(graphics, english, englishFont);
            columnWidth = Math.max(suffixWidth, englishWidth);
        }

        // 「Line N」缩放到与「号线」同宽（不改字距）
        if (!suffix.isEmpty() && !english.isEmpty()) {
            englishSize = fitFontSize(graphics, english, englishSize, suffixWidth, 0.5F, 1.5F, suffixSize);
            englishFont = latinFont(englishSize);
            englishWidth = textWidth(graphics, english, englishFont);
        }
        final float columnBlockWidth = Math.max(suffixWidth, englishWidth);

        final FontMetrics numberMetrics = graphics.getFontMetrics(numberFont);
        graphics.setFont(numberFont);
        graphics.drawString(number, x + padding, y + (size + numberMetrics.getAscent() - numberMetrics.getDescent()) / 2F);

        if (columnBlockWidth <= 0) {
            return;
        }

        final FontMetrics suffixMetrics = graphics.getFontMetrics(suffixFont);
        final FontMetrics englishMetrics = graphics.getFontMetrics(englishFont);
        final int columnGap = Math.max(1, Math.round(size * 0.02F));
        float remaining = 0;
        if (!suffix.isEmpty()) {
            remaining += suffixMetrics.getAscent();
        }
        if (!english.isEmpty()) {
            remaining += englishMetrics.getAscent();
        }
        if (!suffix.isEmpty() && !english.isEmpty()) {
            remaining += columnGap;
        }

        float cursorY = y + (size - remaining) / 2F;
        final float columnX = x + padding + numberWidth + gap;

        if (!suffix.isEmpty()) {
            graphics.setFont(suffixFont);
            graphics.drawString(suffix, columnX, cursorY + suffixMetrics.getAscent());
            cursorY += suffixMetrics.getAscent() + columnGap;
        }
        if (!english.isEmpty()) {
            graphics.setFont(englishFont);
            graphics.drawString(english, columnX, cursorY + englishMetrics.getAscent());
        }
    }

    /** 纯文字线路名标识：线路原色铺底、白色圆角边框，文字按底色亮度取黑白。 */
    private static void drawTextBadge(Graphics2D graphics, int x, int y, int width, int height, Badge badge) {
        final String chinese = badge.chineseName() == null ? "" : badge.chineseName();
        final String english = badge.englishName() == null ? "" : badge.englishName();
        final int arc = Math.max(2, Math.round(height * 0.18F));

        final int fill = badge.color() | 0xFF000000;
        graphics.setColor(new Color(fill, true));
        graphics.fillRoundRect(x, y, width, height, arc, arc);

        final float border = Math.max(2F, height * 0.05F);
        graphics.setStroke(new BasicStroke(border, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        graphics.setColor(new Color(0xFFFFFFFF, true));
        graphics.drawRoundRect(Math.round(x + border / 2F), Math.round(y + border / 2F),
                Math.round(width - border), Math.round(height - border), arc, arc);

        final float pad = height * TEXT_PADDING;
        final float available = width - pad * 2F;

        float nameSize = height * TEXT_NAME_SIZE;
        Font nameFont = font(nameSize);
        float nameWidth = textWidth(graphics, chinese, nameFont);
        if (nameWidth > available && nameWidth > 0) {
            nameSize *= available / nameWidth;
            nameFont = font(nameSize);
            nameWidth = textWidth(graphics, chinese, nameFont);
        }

        float subSize = english.isEmpty() ? 0F : height * TEXT_SUB_SIZE;
        Font subFont = latinFont(subSize);
        float subWidth = english.isEmpty() ? 0F : textWidth(graphics, english, subFont);
        if (subWidth > available && subWidth > 0) {
            subSize *= available / subWidth;
            subFont = latinFont(subSize);
            subWidth = textWidth(graphics, english, subFont);
        }

        final FontMetrics nameMetrics = graphics.getFontMetrics(nameFont);
        final FontMetrics subMetrics = english.isEmpty() ? null : graphics.getFontMetrics(subFont);
        final float lineGap = english.isEmpty() ? 0F : height * 0.02F;
        final float blockHeight = nameMetrics.getAscent() + (subMetrics == null ? 0F : lineGap + subMetrics.getAscent());
        final float top = y + (height - blockHeight) / 2F;

        final int textColor = isLightColor(fill) ? 0xFF000000 : 0xFFFFFFFF;
        graphics.setColor(new Color(textColor, true));
        graphics.setFont(nameFont);
        graphics.drawString(chinese, x + (width - nameWidth) / 2F, top + nameMetrics.getAscent());
        if (subMetrics != null) {
            graphics.setFont(subFont);
            graphics.drawString(english, x + (width - subWidth) / 2F,
                    top + nameMetrics.getAscent() + lineGap + subMetrics.getAscent());
        }
    }

    /** 站名按 MTR 约定「中文|English」拆成两段。 */
    static String[] splitName(String stationName) {
        final String name = stationName == null ? "" : stationName;
        final String[] parts = name.split("\\|");
        if (parts.length == 1) {
            final String single = parts[0].trim();
            return isCjk(single) ? new String[]{single, ""} : new String[]{"", single.toUpperCase(Locale.ROOT)};
        }
        final StringBuilder english = new StringBuilder();
        for (int i = 1; i < parts.length; i++) {
            final String part = parts[i].trim();
            if (!part.isEmpty()) {
                if (english.length() > 0) {
                    english.append(' ');
                }
                english.append(part);
            }
        }
        return new String[]{parts[0].trim(), english.toString().toUpperCase(Locale.ROOT)};
    }

    /** 「1号线」→「1」「号线」：拆出数字前缀与后缀。 */
    private static String[] splitRouteNumber(String routeName) {
        final String name = routeName == null ? "" : routeName.trim();
        final Matcher matcher = ROUTE_NUMBER_PATTERN.matcher(name);
        if (matcher.matches()) {
            return new String[]{matcher.group(1), matcher.group(2).trim()};
        }
        return new String[]{"", name};
    }

    static boolean isCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            final Character.UnicodeBlock block = Character.UnicodeBlock.of(text.charAt(i));
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                    || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS || block == Character.UnicodeBlock.HIRAGANA
                    || block == Character.UnicodeBlock.KATAKANA || block == Character.UnicodeBlock.HANGUL_SYLLABLES
                    || block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLightColor(int color) {
        final int red = (color >> 16) & 0xFF;
        final int green = (color >> 8) & 0xFF;
        final int blue = color & 0xFF;
        return 0.299F * red + 0.587F * green + 0.114F * blue > 140;
    }

    /** 中文字体「字形墨水高度 / 字号」比例，首次测量后缓存。 */
    public static synchronized float inkRatio() {
        if (inkRatio > 0F) {
            return inkRatio;
        }
        inkRatio = measureInkRatio(font(100F));
        return inkRatio;
    }

    public static Font font(float size) {
        return baseFont().deriveFont(Font.PLAIN, Math.max(1F, size));
    }

    /** PIS 屏专用：jar 内置思源黑体，读不到退回系统黑体。 */
    public static Font pisFont(float size) {
        final Font bundled = bundledFont();
        final Font chosen = bundled != null && bundled.canDisplayUpTo("号线站") < 0 ? bundled : baseFont();
        return chosen.deriveFont(Font.PLAIN, Math.max(1F, size));
    }

    /** PIS 版面的「墨水高度 / 字号」比例（思源黑体单独测量）。 */
    public static synchronized float pisInkRatio() {
        if (pisInkRatio > 0F) {
            return pisInkRatio;
        }
        pisInkRatio = measureInkRatio(pisFont(100F));
        return pisInkRatio;
    }

    private static float measureInkRatio(Font font) {
        try {
            final int probeSize = 100;
            final BufferedImage image = new BufferedImage(probeSize * 3, probeSize * 3, BufferedImage.TYPE_INT_ARGB);
            final Graphics2D graphics = image.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setFont(font);
            graphics.setColor(Color.BLACK);
            graphics.drawString("0号线", 10, probeSize * 2);
            graphics.dispose();
            int minY = image.getHeight();
            int maxY = -1;
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    if (((image.getRGB(x, y) >>> 24) & 0xFF) > 8) {
                        minY = Math.min(minY, y);
                        maxY = Math.max(maxY, y);
                        break;
                    }
                }
            }
            return maxY >= minY ? (maxY - minY + 1) / (float) probeSize : 0.9F;
        } catch (Exception e) {
            return 0.9F;
        }
    }

    /** 英文用 Arial；它没有汉字字形，中英混排须分开取字体。 */
    static Font latinFont(float size) {
        return latinBaseFont().deriveFont(Font.PLAIN, Math.max(1F, size));
    }

    private static synchronized Font latinBaseFont() {
        if (latinBaseFont != null) {
            return latinBaseFont;
        }
        // 英文同样用系统字体，不受「使用TRDM字体」开关影响
        final Set<String> available = new HashSet<>(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ROOT)));
        for (final String candidate : LATIN_FONT_CANDIDATES) {
            if (available.contains(candidate)) {
                latinBaseFont = new Font(candidate, Font.PLAIN, 32);
                return latinBaseFont;
            }
        }
        latinBaseFont = new Font(Font.SANS_SERIF, Font.PLAIN, 32);
        return latinBaseFont;
    }

    private static synchronized Font baseFont() {
        if (baseFont != null) {
            return baseFont;
        }
        // TRDM 自己的牌子一律用系统黑体：「使用TRDM字体」开关只作用于 MTR 原版牌面（见 client/TrdmMtrFonts），思源黑体仅供 PIS
        final Set<String> available = new HashSet<>(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ROOT)));
        for (final String candidate : FONT_CANDIDATES) {
            if (available.contains(candidate)) {
                final Font font = new Font(candidate, Font.PLAIN, 32);
                if (font.canDisplayUpTo("号线站") < 0) {
                    baseFont = font;
                    return baseFont;
                }
            }
        }
        for (final String candidate : available) {
            final Font font = new Font(candidate, Font.PLAIN, 32);
            if (font.canDisplayUpTo("号线站") < 0) {
                baseFont = font;
                return baseFont;
            }
        }
        baseFont = new Font(Font.SANS_SERIF, Font.PLAIN, 32);
        return baseFont;
    }

    // 打进 jar 的思源黑体

    /** TRDM 字体：随 mod 打包的 Noto（中文 Noto Serif CJK / 英文 Noto Sans）。放在 {@code trdm:} 而非 {@code mtr:font/}，避免两模组资源包覆盖顺序不定而读到 MTR 的字体。 */
    private static final ResourceLocation TRDM_CJK_FONT =
            new ResourceLocation(Trdm.MOD_ID, "font/noto-serif-cjk-tc-semibold.ttf");
    private static final ResourceLocation TRDM_LATIN_FONT =
            new ResourceLocation(Trdm.MOD_ID, "font/noto-sans-semibold.ttf");
    private static Font trdmCjk;
    private static Font trdmLatin;
    private static boolean trdmFontChecked;

    /** 中文 TRDM 字体；缺失返回 null，调用方回退系统字体。 */
    public static synchronized Font trdmCjkFont() {
        if (!trdmFontChecked) {
            trdmFontChecked = true;
            trdmLatin = readFont(TRDM_LATIN_FONT);
            trdmCjk = readFont(TRDM_CJK_FONT);
        }
        return trdmCjk;
    }

    /** 英文 TRDM 字体；读不到返回 null。 */
    public static synchronized Font trdmLatinFont() {
        if (!trdmFontChecked) {
            trdmCjkFont();
        }
        return trdmLatin;
    }

    private static Font readFont(ResourceLocation location) {
        try {
            final Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return null;
            }
            final var resource = minecraft.getResourceManager().getResource(location);
            if (resource.isEmpty()) {
                return null;
            }
            try (final java.io.InputStream stream = resource.get().open()) {
                return Font.createFont(Font.TRUETYPE_FONT, stream);
            }
        } catch (Exception ignored) {
            return null;
        }
    }
    /** jar 内字体路径（资源路径只能小写）。 */
    public static final ResourceLocation BUNDLED_FONT =
            new ResourceLocation(Trdm.MOD_ID, "font/sourcehansanshwsc-vf.ttf");

    private static Font bundledBaseFont;
    private static boolean bundledFontChecked;

    /** 取 jar 内置思源黑体，缺失返回 null 并退回系统字体。首次调用须在渲染线程，或用 {@link #primeBundledFont(Path)} 预加载。 */
    public static synchronized Font bundledFont() {
        if (bundledFontChecked) {
            return bundledBaseFont;
        }
        bundledFontChecked = true;
        try {
            final Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) {
                return null;
            }
            final var resource = minecraft.getResourceManager().getResource(BUNDLED_FONT);
            if (resource.isEmpty()) {
                return null;
            }
            try (final java.io.InputStream stream = resource.get().open()) {
                bundledBaseFont = Font.createFont(Font.TRUETYPE_FONT, stream);
            }
        } catch (Exception ignored) {
            bundledBaseFont = null;
        }
        return bundledBaseFont;
    }

    /** 离线预览用：直接从磁盘 ttf 读字体。 */
    public static synchronized void primeBundledFont(Path file) {
        if (bundledBaseFont != null) {
            return;
        }
        try {
            if (file != null && Files.isRegularFile(file)) {
                bundledBaseFont = Font.createFont(Font.TRUETYPE_FONT, file.toFile());
            }
        } catch (Exception ignored) {
        }
        bundledFontChecked = true;
    }

    /** 换字体后调用：清空字体与贴图缓存，下次绘制重选并重烘。 */
    public static synchronized void resetFonts() {
        baseFont = null;
        latinBaseFont = null;
        inkRatio = -1F;
        pisInkRatio = -1F;
        trdmFontChecked = false;
        trdmCjk = null;
        trdmLatin = null;
        CACHE.clear();
        PENDING.clear();
        FAILED.clear();
    }
    private static float textWidth(Graphics2D graphics, String text, Font font) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        graphics.setFont(font);
        return graphics.getFontMetrics(font).stringWidth(text);
    }

    public record Badge(int color, String chineseName, String englishName) {
    }
}
