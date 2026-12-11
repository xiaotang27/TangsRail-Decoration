package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.IBlock;
import mtr.data.IGui;
import mtr.render.MoreRenderLayers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.block.BlockTrdmPis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PIS 屏幕渲染器：<b>模型 + 镜像复制出来的另一半 + 面板上的三层画面</b>。
 *
 * <h2>三层画面（每帧只画几个四边形，几乎不做 CPU 计算）</h2>
 * <ol>
 *   <li><b>版面层</b>：背景 + 到站 + 时钟 + 日期 + 车厢。按内容指纹缓存，同一站台的所有屏
 *       共用一张贴图；只有分钟数 / 车次 / 日期变了才在后台重烘（见 {@link TrdmPisTextures}）。</li>
 *   <li><b>媒体层</b>：mp4 / gif / 静态广告。mp4 一条视频只有一张共享贴图、一帧上传一次；
 *       所有屏共用（见 {@link TrdmPisMedia} / {@link TrdmPisVideo}）。</li>
 *   <li><b>跑马灯层</b>：一整轮文字烘成一条贴图，滚动只改四边形 UV，不再重画版面。</li>
 * </ol>
 * 原来每块屏各自 10 Hz 重烘 768×432 版面、30 Hz 重合成并上传，一块屏每秒就要三百多毫秒
 * 渲染线程时间；现在屏的数量基本只影响顶点数，不再影响贴图上传量。
 */
public class RenderTrdmPis<T extends BlockTrdmPis.TileEntityTrdmPis>
        implements BlockEntityRenderer<T>, IBlock, IGui {

    // ===== 模型尺寸（像素，1 格 = 16）=====

    /** 挡板外表面离方块中心 2 像素（模型 x = 6 / x = 10）。 */
    private static final float PLATE_FACE_PX = 2F;
    /** 屏幕板心高度：模型挡板中心 y = 4，方块中心是 y = 8。 */
    private static final float SCREEN_CENTRE_Y = -4F / 16F;
    /**
     * 屏幕贴图比面板小一圈（左右各留 1 像素、上下各留 0.8 像素的黑色边框），
     * 宽 22 像素、高按 16:9 = 12.375 像素。
     */
    private static final float SCREEN_HALF_WIDTH = 11F / 16F;
    private static final float SCREEN_HALF_HEIGHT = 11F / (16F / 9F) / 16F;
    /** 贴图往挡板外面挪一点，别和板面深度打架（0.02 像素）。 */
    static final float SURFACE_GAP = 0.02F / 16F;
    /** 媒体 / 跑马灯比版面再往外挪 0.0008 格，压在版面上。 */
    static final float LAYER_GAP = 0.0008F;
    /** 吊杆从模型立杆一直伸到 1.5 格高（模型立杆本身只到 y = 16）。 */
    private static final float ROD_TOP_PX = 24F;
    /** 模型里立杆元素的名字：它的位置就是吊杆接口，交给 {@link #emitRods} 单独画。 */
    private static final String ROD_ELEMENT = "Pole";
    /** 立杆在方块里的位置：x = 8（居中）、z = 9（比方块中心偏 1 像素，和显示屏柱那个模型一致）。 */
    private static final float ROD_F_PX = 8F;
    private static final float ROD_Z_PX = 9F;
    /** 立杆粗细（像素）和底端高度（挡板顶 y = 11 起）。 */
    private static final float ROD_SIZE_PX = 1F;
    private static final float ROD_BOTTOM_PX = 9F;
    private static final ResourceLocation SHELL_METAL = new ResourceLocation("mtr", "textures/block/metal.png");

    /** 原版方块模型的六面明暗。 */
    private static final float SHADE_UP = 1.0F;
    private static final float SHADE_DOWN = 0.5F;
    private static final float SHADE_FRONT = 0.8F;
    private static final float SHADE_SIDE = 0.6F;

    static final int MAX_LIGHT_GLOWING = 0xF000F0;

    /** 超过这个距离不提交绘制（和立式信息牌一致）。 */
    private static final double RENDER_DISTANCE_SQ = 256D * 256D;
    /** 超过这个距离视频 / gif 只显示最后一帧，不再上传（远看只有几个像素）。 */
    private static final double ANIMATE_DISTANCE_SQ = 64D * 64D;

    /** 每块屏的轻量状态：解析好的站台 / 版面数据 / 当前持有的共享贴图。 */
    static final Map<BlockPos, ScreenState> STATES = new HashMap<>();

    public RenderTrdmPis() {
    }

    @Override
    public void render(T entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        final Level world = entity.getLevel();
        if (world == null) {
            return;
        }
        final BlockPos pos = entity.getBlockPos();
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmPis)) {
            return;
        }
        final Minecraft minecraft = Minecraft.getInstance();
        final Vec3 camera = minecraft.gameRenderer.getMainCamera().getPosition();
        final double distanceSq = camera.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        if (distanceSq > RENDER_DISTANCE_SQ) {
            return;
        }
        final boolean animate = distanceSq <= ANIMATE_DISTANCE_SQ;

        final Direction facing = IBlock.getStatePropertySafe(state, BlockTrdmPis.FACING);
        // 整块屏占两格：左边那格统一画整份模型（居中在两格交界上），右边那格不画，免得叠两层
        final Direction rightDirection = BlockTrdmPis.rightOf(facing);
        final boolean hasRight = world.getBlockState(pos.relative(rightDirection)).getBlock() instanceof BlockTrdmPis;
        final boolean hasLeft = world.getBlockState(pos.relative(rightDirection.getOpposite())).getBlock() instanceof BlockTrdmPis;
        if (hasLeft && !hasRight) {
            return;
        }
        // 两格拼起来时整个模型（含动态贴图）挪到两格总中心：自身中心 + 半格
        final double pairShift = hasRight ? 0.5D : 0D;

        final long now = System.currentTimeMillis();
        final ScreenState screen = STATES.computeIfAbsent(pos.immutable(), ignored -> new ScreenState());
        screen.refresh(entity, pos, now);

        // ===== 坐标轴：模型 +X → facing，模型 +Z → -right（观众右手方向的反向），+Y → 上 =====
        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 right = up.cross(normal);
        // 模型、屏幕都挂在这个原点上，贴图自然跟着一起挪
        final Vec3 origin = new Vec3(0.5, 0.5, 0.5).add(right.scale(pairShift));
        final Matrix4f pose = matrices.last().pose();

        // 外壳：整份模型（含 UV / 贴图）画两遍，拼成完整屏幕
        emitModel(pose, vertexConsumers, TrdmModel.load(TrdmModel.PIDS), origin, normal, right, up, light);
        // 吊杆：每格一根，对准显示屏柱的立杆位置，往上接到 1.5 格
        emitRods(pose, vertexConsumers, origin, normal, right, up, light);

        // ===== 屏幕：盖在挡板外表面上，正面一块、背面一块 =====
        final Vec3 middle = origin.add(up.scale(SCREEN_CENTRE_Y));
        final double faceOffset = PLATE_FACE_PX / 16D + SURFACE_GAP;
        final List<Surface> surfaces = new ArrayList<>(2);
        surfaces.add(new RectSurface(middle.add(normal.scale(faceOffset)), right, up, normal,
                SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT));
        surfaces.add(new RectSurface(middle.subtract(normal.scale(faceOffset)), right.scale(-1), up,
                normal.scale(-1), SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT));
        drawContent(pose, vertexConsumers, surfaces, screen, now, animate);
    }

    /**
     * 把一个屏幕表面的三层画面全部提交掉（样式 1 / 样式 2 共用）。
     * 每层只在贴图存在时画，都是 2 个四边形/面，没有逐像素工作。
     */
    static void drawContent(Matrix4f pose, MultiBufferSource buffers, List<Surface> surfaces,
                            ScreenState screen, long now, boolean animate) {
        // 版面用 opaque 的 beacon_beam（写深度），广告/跑马灯用 translucent 变体（不写深度）。
        // 两种 RenderType 在 BufferSource 里按「第一次 getBuffer 的顺序」出队：如果某块屏的
        // 广告/跑马灯类型先入队、版面类型后入队，后画的版面会把不写深度的 translucent 层盖掉。
        // 这里先把缓存里所有版面类型入队，保证它们都排在 overlay 之前。
        TrdmPisTextures.primePlateRenderTypes(buffers);

        // ===== 1. 版面层（共享贴图，内容不变时一直复用）=====
        final TrdmPisTextures.PlateEntry plate = screen.plate();
        if (plate != null) {
            final VertexConsumer consumer = buffers.getBuffer(MoreRenderLayers.getLight(plate.id, false));
            for (final Surface surface : surfaces) {
                surface.emit(pose, consumer, 0F, 0F, 1F, 1F, 0F, 0F, 1F, 1F, 0F);
            }
        }

        // ===== 2. 媒体层（视频 / gif / 静态广告，所有屏共用一张贴图）=====
        final ResourceLocation media = screen.adsEnabled()
                ? TrdmPisMedia.texture(screen.ad(), now, animate)
                : null;
        if (media != null) {
            final int[] rect = TrdmPisPanel.adRect(TrdmPisTextures.PLATE_WIDTH);
            final float u0 = rect[0] / (float) TrdmPisTextures.PLATE_WIDTH;
            final float v0 = rect[1] / (float) TrdmPisTextures.PLATE_HEIGHT;
            final float u1 = (rect[0] + rect[2]) / (float) TrdmPisTextures.PLATE_WIDTH;
            final float v1 = (rect[1] + rect[3]) / (float) TrdmPisTextures.PLATE_HEIGHT;
            // 广告图可能带透明像素：必须走带混合的层，否则 alpha=0 会被画成黑块
            final VertexConsumer consumer = buffers.getBuffer(MoreRenderLayers.getLight(media, true));
            for (final Surface surface : surfaces) {
                surface.emit(pose, consumer, u0, v0, u1, v1, 0F, 0F, 1F, 1F, LAYER_GAP);
            }
        }

        // ===== 3. 跑马灯层（整条贴图 + UV 平移）=====
        final TrdmPisTextures.TickerEntry ticker = screen.ticker();
        if (ticker != null) {
            final float[] rect = TrdmPisPanel.tickerRect();
            final float v0 = rect[1] / (float) TrdmPisPanel.CANVAS_HEIGHT;
            final float v1 = rect[3] / (float) TrdmPisPanel.CANVAS_HEIGHT;
            // 用 epoch 秒算连续滚动相位（double 取模后再转 float）：
            // 不再像旧实现那样每分钟把 offset 归零，跑马灯不会跳回去/整段空白。
            final double seconds = now / 1000.0D;
            final float offsetUnits = (float) ((seconds * TrdmPisPanel.TICKER_SPEED) % ticker.loopUnits);
            final List<TrdmPisPanel.TickerSegment> segments =
                    TrdmPisPanel.tickerSegments(offsetUnits, ticker.loopUnits);
            if (!segments.isEmpty()) {
                // 跑马灯贴图是透明底的：用 true（beacon_beam 的 translucent 变体），
                // 没有文字的像素才会透出下面的版面背景，而不是留下一条黑带。
                final VertexConsumer consumer = buffers.getBuffer(MoreRenderLayers.getLight(ticker.id, true));
                for (final TrdmPisPanel.TickerSegment segment : segments) {
                    for (final Surface surface : surfaces) {
                        surface.emit(pose, consumer, segment.u0(), v0, segment.u1(), v1,
                                segment.tu0(), 0F, segment.tu1(), 1F, LAYER_GAP);
                    }
                }
            }
        }
    }

    /** 一块屏幕表面：把版面画布坐标映射到世界，再把贴图 UV 贴上去。 */
    interface Surface {

        /**
         * @param u0/u1/v0/v1 画布坐标（0~1，v 从上往下）
         * @param tu0/tu1     贴图横向 UV（跑马灯滚动用）
         */
        void emit(Matrix4f pose, VertexConsumer consumer,
                  float u0, float v0, float u1, float v1,
                  float tu0, float tv0, float tu1, float tv1, float push);
    }

    /** 平面屏幕（样式 1）：整个版面就是一块矩形。 */
    static final class RectSurface implements Surface {
        private final Vec3 centre;
        private final Vec3 uAxis;
        private final Vec3 vAxis;
        private final Vec3 outward;
        private final float halfU;
        private final float halfV;

        RectSurface(Vec3 centre, Vec3 uAxis, Vec3 vAxis, Vec3 outward, float halfU, float halfV) {
            this.centre = centre;
            this.uAxis = uAxis;
            this.vAxis = vAxis;
            this.outward = outward;
            this.halfU = halfU;
            this.halfV = halfV;
        }

        @Override
        public void emit(Matrix4f pose, VertexConsumer consumer,
                         float u0, float v0, float u1, float v1,
                         float tu0, float tv0, float tu1, float tv1, float push) {
            final float centreU = (u0 + u1) / 2F - 0.5F;
            final float centreV = 0.5F - (v0 + v1) / 2F;
            final Vec3 moved = centre
                    .add(uAxis.scale(centreU * 2F * halfU))
                    .add(vAxis.scale(centreV * 2F * halfV))
                    .add(outward.scale(push));
            emitQuad(pose, consumer, moved, uAxis, vAxis,
                    (u1 - u0) * halfU, (v1 - v0) * halfV, outward,
                    IGui.ARGB_WHITE, MAX_LIGHT_GLOWING, tu0, tv0, tu1, tv1);
        }
    }

    /**
     * 每块屏的状态：解析站台 / 版面数据的节流缓存 + 当前持有的共享贴图。
     * 原来这些数据（到站列表复制排序、SimpleDateFormat、广告轮播计算）都是每块屏每帧算一遍。
     */
    static final class ScreenState {
        /** 版面数据 / 广告 100 ms 刷新一次（显示粒度是分钟，够用）。 */
        private static final long REFRESH_MS = 100L;
        /** 自动跟随最近站台的查询 1 s 一次（它会遍历所有站台）。 */
        private static final long PLATFORM_MS = 1000L;
        private static final TrdmPisPanel.View EMPTY_VIEW = new TrdmPisPanel.View(
                null, null, "", "", "", 0F);

        private TrdmPisPanel.View view = EMPTY_VIEW;
        /** 和 view 一起算好的版面内容指纹，避免每帧重新拼字符串。 */
        private String plateKey = "";
        private String tickerText = "";
        private TrdmPisAds.Ad ad;
        private boolean adsEnabled;
        private long refreshAt;
        private long platformId;
        private long platformAt;
        private long lastStored = Long.MIN_VALUE;
        private TrdmPisTextures.PlateEntry plate;
        private TrdmPisTextures.TickerEntry ticker;
        long lastSeen;

        void refresh(BlockTrdmPis.TileEntityTrdmPis entity, BlockPos pos, long now) {
            lastSeen = now;
            final long stored = entity.getPlatformId();
            if (stored != lastStored) {
                // 手动选站台 / 清回自动：立刻按新值算，别等缓存过期
                lastStored = stored;
                platformId = stored;
                platformAt = 0L;
            }
            if (stored != 0) {
                platformId = stored;
            } else if (platformId == 0L || now - platformAt >= PLATFORM_MS) {
                platformId = TrdmPisData.resolvePlatformId(pos, 0L);
                platformAt = now;
            }
            if (now - refreshAt >= REFRESH_MS) {
                refreshAt = now;
                final TrdmPisData.Snapshot snapshot = TrdmPisData.snapshot(platformId);
                tickerText = TrdmPisGlobal.combined(entity.getTicker());
                view = new TrdmPisPanel.View(snapshot.first(), snapshot.second(),
                        snapshot.clock(), snapshot.date(), tickerText, 0F);
                plateKey = TrdmPisPanel.contentKey(view);
                adsEnabled = entity.isAdsEnabled();
                ad = adsEnabled
                        ? TrdmPisAds.current(resolveAdOrder(entity), entity.getAdEnabled(), entity.getAdTimes())
                        : null;
            }
        }

        TrdmPisAds.Ad ad() {
            return ad;
        }

        boolean adsEnabled() {
            return adsEnabled;
        }

        /** 当前版面贴图：内容没变就用手里这张；变了就排后台重烘，先继续画旧的。 */
        TrdmPisTextures.PlateEntry plate() {
            final TrdmPisTextures.PlateEntry current = plate;
            // 每帧都走一次缓存查询：命中时会刷新 LRU 顺序，正在显示的贴图不会被淘汰，
            // 避免「可见内容比缓存上限多」时每帧互相踢掉、无限重烘。
            final TrdmPisTextures.PlateEntry ready = TrdmPisTextures.plate(plateKey, view);
            if (ready != null) {
                plate = ready;
                return ready;
            }
            return current != null && current.alive ? current : null;
        }

        /** 当前跑马灯贴图；文字没变就一直用同一张。 */
        TrdmPisTextures.TickerEntry ticker() {
            if (tickerText.isEmpty()) {
                return null;
            }
            final TrdmPisTextures.TickerEntry current = ticker;
            final TrdmPisTextures.TickerEntry ready = TrdmPisTextures.ticker(tickerText);
            if (ready != null) {
                ticker = ready;
                return ready;
            }
            return current != null && current.alive ? current : null;
        }
    }

    /** 资源重载 / 退出世界：屏的状态（持有的贴图引用）全部作废，下一帧重新解析。 */
    public static void invalidate() {
        STATES.clear();
    }

    /** 客户端 tick（每秒调用一次即可）：清掉拆掉 / 久未出现的屏的状态。 */
    public static void tick() {
        if (STATES.isEmpty()) {
            return;
        }
        final Level level = Minecraft.getInstance().level;
        if (level == null) {
            STATES.clear();
            return;
        }
        final long now = System.currentTimeMillis();
        STATES.entrySet().removeIf(entry -> {
            if (now - entry.getValue().lastSeen > 60_000L) {
                return true;
            }
            final BlockEntity blockEntity = level.getBlockEntity(entry.getKey());
            return !(blockEntity instanceof BlockTrdmPis.TileEntityTrdmPis);
        });
    }

    /**
     * 把模型里的每个元素画两遍（左半块 / 右半块），每个面按模型文件里的 UV 和贴图取样。
     * <p>
     */
    private static void emitModel(Matrix4f pose, MultiBufferSource buffers, List<TrdmModel.Element> elements,
                                  Vec3 origin, Vec3 normal, Vec3 right, Vec3 up, int light) {
        final Map<ResourceLocation, VertexConsumer> consumers = new HashMap<>();
        for (final TrdmModel.Element element : elements) {
            if (ROD_ELEMENT.equals(element.name())) {
                // 立杆单独按格画（见 emitRods），这里跳过模型自带的那个
                continue;
            }
            final float top = element.y2();
            for (int half = 0; half < 2; half++) {
                // 挡板宽度方向（right）：right 增大 = 模型 z 减小
                final float r1 = half == 0 ? -element.z2() / 16F : element.z1() / 16F;
                final float r2 = half == 0 ? -element.z1() / 16F : element.z2() / 16F;
                final float f1 = (element.x1() - 8F) / 16F;
                final float f2 = (element.x2() - 8F) / 16F;
                final float h1 = (element.y1() - 8F) / 16F;
                final float h2 = (top - 8F) / 16F;

                final Vec3 centre = origin
                        .add(normal.scale((f1 + f2) / 2D))
                        .add(right.scale((r1 + r2) / 2D))
                        .add(up.scale((h1 + h2) / 2D));
                final float halfF = (f2 - f1) / 2F;
                final float halfR = Math.abs(r2 - r1) / 2F;
                final float halfH = (h2 - h1) / 2F;

                // 六个面：模型 +X = +normal、+Z = -right、+Y = +up
                emitModelFace(pose, buffers, consumers, centre.add(normal.scale(halfF)), right, up, halfR, halfH,
                        normal, element.faces().get(Direction.EAST), SHADE_FRONT, light);
                emitModelFace(pose, buffers, consumers, centre.add(normal.scale(-halfF)), right, up, halfR, halfH,
                        normal.scale(-1), element.faces().get(Direction.WEST), SHADE_FRONT, light);
                emitModelFace(pose, buffers, consumers, centre.add(right.scale(-halfR)), normal, up, halfF, halfH,
                        right.scale(-1), element.faces().get(Direction.SOUTH), SHADE_FRONT, light);
                emitModelFace(pose, buffers, consumers, centre.add(right.scale(halfR)), normal, up, halfF, halfH,
                        right, element.faces().get(Direction.NORTH), SHADE_FRONT, light);
                emitModelFace(pose, buffers, consumers, centre.add(up.scale(halfH)), right, normal.scale(-1), halfR, halfF,
                        up, element.faces().get(Direction.UP), SHADE_UP, light);
                emitModelFace(pose, buffers, consumers, centre.add(up.scale(-halfH)), right, normal, halfR, halfF,
                        up.scale(-1), element.faces().get(Direction.DOWN), SHADE_DOWN, light);
            }
        }
    }

    /**
     * 吊杆：<b>每格一根</b>，位置就取模型立杆在方块里的位置（x = 8、z = 9），
     * 也就是两格各自中心线，正好和玩家摆在上方的「显示屏柱」（同一个 z = 9）接得上；
     * 高度从挡板顶（y = 9）接到 {@link #ROD_TOP_PX}，伸进上面那格里。
     */
    private static void emitRods(Matrix4f pose, MultiBufferSource buffers, Vec3 origin, Vec3 normal, Vec3 right,
                                 Vec3 up, int light) {
        final VertexConsumer vertexConsumer = buffers.getBuffer(RenderType.entityCutout(SHELL_METAL));
        final float centerH = (ROD_BOTTOM_PX + ROD_TOP_PX) / 2F;
        final float halfH = (ROD_TOP_PX - ROD_BOTTOM_PX) / 2F;
        for (int cell = 0; cell < 2; cell++) {
            // 两格各自的中心线，再加上立杆相对方块中心的偏移（z = 9 ⇒ 往 -right 偏 1 像素）
            final float cellCentre = cell == 0 ? -0.5F : 0.5F;
            final float r = cellCentre + (8F - ROD_Z_PX) / 16F;
            final Vec3 centre = origin
                    .add(right.scale(r))
                    .add(up.scale((centerH - 8F) / 16F));
            emitBox(pose, vertexConsumer, centre, normal, right, up,
                    ROD_SIZE_PX / 2F / 16F, ROD_SIZE_PX / 2F / 16F, halfH / 16F, light);
        }
    }

    /** 一个轴对齐盒子的六个面（法线沿 {@code normal} / {@code right} / {@code up}），带原版那种逐面明暗。 */
    private static void emitBox(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 normal, Vec3 right,
                                Vec3 up, float halfF, float halfR, float halfH, int light) {
        final Vec3 back = normal.scale(-1);
        final Vec3 left = right.scale(-1);
        final Vec3 down = up.scale(-1);
        emitQuad(pose, vertexConsumer, centre.add(normal.scale(halfF)), right, up, halfR, halfH,
                normal, shade(SHADE_FRONT), light);
        emitQuad(pose, vertexConsumer, centre.add(back.scale(halfF)), right, up, halfR, halfH,
                back, shade(SHADE_FRONT), light);
        emitQuad(pose, vertexConsumer, centre.add(right.scale(halfR)), back, up, halfF, halfH,
                right, shade(SHADE_SIDE), light);
        emitQuad(pose, vertexConsumer, centre.add(left.scale(halfR)), back, up, halfF, halfH,
                left, shade(SHADE_SIDE), light);
        emitQuad(pose, vertexConsumer, centre.add(up.scale(halfH)), right, back, halfR, halfF,
                up, shade(SHADE_UP), light);
        emitQuad(pose, vertexConsumer, centre.add(down.scale(halfH)), right, normal, halfR, halfF,
                down, shade(SHADE_DOWN), light);
    }

    /** 模型的一个面：贴图、UV（模型里是 0~16）和明暗都按模型文件来。 */
    private static void emitModelFace(Matrix4f pose, MultiBufferSource buffers,
                                      Map<ResourceLocation, VertexConsumer> consumers, Vec3 centre, Vec3 uAxis,
                                      Vec3 vAxis, float halfU, float halfV, Vec3 outward, TrdmModel.Face face,
                                      float shade, int light) {
        if (face == null || face.texture() == null) {
            return;
        }
        final VertexConsumer vertexConsumer = consumers.computeIfAbsent(face.texture(),
                texture -> buffers.getBuffer(RenderType.entityCutout(texture)));
        emitQuad(pose, vertexConsumer, centre, uAxis, vAxis, halfU, halfV, outward,
                shade(shade), light, face.u1() / 16F, face.v1() / 16F, face.u2() / 16F, face.v2() / 16F);
    }

    /** 一片矩形：以 {@code centre} 为中心，{@code uAxis} 横向、{@code vAxis} 纵向（纹理 v=0 在上）。 */
    static void emitQuad(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 uAxis, Vec3 vAxis,
                         float halfU, float halfV, Vec3 outward, int argb, int light) {
        emitQuad(pose, vertexConsumer, centre, uAxis, vAxis, halfU, halfV, outward, argb, light, 0F, 0F, 1F, 1F);
    }

    static void emitQuad(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 uAxis, Vec3 vAxis,
                         float halfU, float halfV, Vec3 outward, int argb, int light,
                         float u1, float v1, float u2, float v2) {
        final Vec3 topLeft = centre.add(uAxis.scale(-halfU)).add(vAxis.scale(halfV));
        final Vec3 topRight = centre.add(uAxis.scale(halfU)).add(vAxis.scale(halfV));
        final Vec3 bottomRight = centre.add(uAxis.scale(halfU)).add(vAxis.scale(-halfV));
        final Vec3 bottomLeft = centre.add(uAxis.scale(-halfU)).add(vAxis.scale(-halfV));
        final Vec3[] corners = {topLeft, topRight, bottomRight, bottomLeft};
        final float[] u = {u1, u2, u2, u1};
        final float[] v = {v1, v1, v2, v2};

        final Vec3 ab = topRight.subtract(topLeft);
        final Vec3 ac = bottomRight.subtract(topLeft);
        final Vec3 cross = new Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x);
        final boolean reversed = cross.dot(outward) < 0;

        for (int index = 0; index < 4; index++) {
            final int actual = reversed ? 3 - index : index;
            final Vec3 corner = corners[actual];
            vertexConsumer.vertex(pose, (float) corner.x, (float) corner.y, (float) corner.z)
                    .color(argb)
                    .uv(u[actual], v[actual])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal((float) outward.x, (float) outward.y, (float) outward.z)
                    .endVertex();
        }
    }

    /** 按明暗系数给 ARGB 上色（原版方块模型那种六面明暗）。 */
    static int shade(float factor) {
        final int value = Math.max(0, Math.min(255, Math.round(255F * factor)));
        return 0xFF000000 | (value << 16) | (value << 8) | value;
    }

    static List<String> resolveAdOrder(BlockTrdmPis.TileEntityTrdmPis entity) {
        if (!entity.getAdOrder().isEmpty()) {
            return entity.getAdOrder();
        }
        return TrdmPisAds.ids();
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }
}
