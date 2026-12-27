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
 * PIS 屏幕渲染器：双格镜像模型加版面、媒体、跑马灯三层，每帧只提交少量四边形。
 * 版面与媒体贴图跨屏共享：版面仅在分钟数、车次或日期变化时后台重烘，mp4 每帧上传一次，跑马灯只平移 UV
 * （{@link TrdmPisTextures}、{@link TrdmPisMedia}、{@link TrdmPisVideo}）。
 */
public class RenderTrdmPis<T extends BlockTrdmPis.TileEntityTrdmPis>
        implements BlockEntityRenderer<T>, IBlock, IGui {

    private static final float PLATE_FACE_PX = 2F;
    private static final float SCREEN_CENTRE_Y = -4F / 16F;
    /** 屏幕贴图比面板每边小一圈（左右 1 px、上下 0.8 px 黑边），宽 22 px、高按 16:9。 */
    private static final float SCREEN_HALF_WIDTH = 11F / 16F;
    private static final float SCREEN_HALF_HEIGHT = 11F / (16F / 9F) / 16F;
    /** 贴图外移 0.02 像素，防深度冲突。 */
    static final float SURFACE_GAP = 0.02F / 16F;
    /** 媒体、跑马灯比版面外移 0.0008 格。 */
    static final float LAYER_GAP = 0.0008F;
    /** 吊杆顶端高 1.5 格（模型立杆只到 y = 16）。 */
    private static final float ROD_TOP_PX = 24F;
    private static final String ROD_ELEMENT = "Pole";
    /** 立杆位置：x = 8（居中）、z = 9（偏中心 1 px，对齐显示屏柱）。 */
    private static final float ROD_F_PX = 8F;
    private static final float ROD_Z_PX = 9F;
    private static final float ROD_SIZE_PX = 1F;
    private static final float ROD_BOTTOM_PX = 9F;
    private static final ResourceLocation SHELL_METAL = new ResourceLocation("mtr", "textures/block/metal.png");

    private static final float SHADE_UP = 1.0F;
    private static final float SHADE_DOWN = 0.5F;
    private static final float SHADE_FRONT = 0.8F;
    private static final float SHADE_SIDE = 0.6F;

    static final int MAX_LIGHT_GLOWING = 0xF000F0;

    /** 超出此距离不绘制（同立式信息牌）。 */
    private static final double RENDER_DISTANCE_SQ = 256D * 256D;
    /** 超出此距离视频与 gif 只显示末帧。 */
    private static final double ANIMATE_DISTANCE_SQ = 64D * 64D;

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
        // 双格屏只在左格绘制整份模型（居中于交界），右格跳过。
        final Direction rightDirection = BlockTrdmPis.rightOf(facing);
        final boolean hasRight = world.getBlockState(pos.relative(rightDirection)).getBlock() instanceof BlockTrdmPis;
        final boolean hasLeft = world.getBlockState(pos.relative(rightDirection.getOpposite())).getBlock() instanceof BlockTrdmPis;
        if (hasLeft && !hasRight) {
            return;
        }
        // 双格屏模型与贴图整体右移半格，对齐两格中心。
        final double pairShift = hasRight ? 0.5D : 0D;

        final long now = System.currentTimeMillis();
        final ScreenState screen = STATES.computeIfAbsent(pos.immutable(), ignored -> new ScreenState());
        screen.refresh(entity, pos, now);

        // 模型轴：+X→facing，+Z→-right，+Y→上。
        final Vec3 normal = Vec3.atLowerCornerOf(facing.getNormal());
        final Vec3 up = new Vec3(0, 1, 0);
        final Vec3 right = up.cross(normal);
        final Vec3 origin = new Vec3(0.5, 0.5, 0.5).add(right.scale(pairShift));
        final Matrix4f pose = matrices.last().pose();

        // 外壳：每个元素画左右两半，拼成完整屏幕。
        emitModel(pose, vertexConsumers, TrdmModel.load(TrdmModel.PIDS), origin, normal, right, up, light);
        emitRods(pose, vertexConsumers, origin, normal, right, up, light);

        final Vec3 middle = origin.add(up.scale(SCREEN_CENTRE_Y));
        final double faceOffset = PLATE_FACE_PX / 16D + SURFACE_GAP;
        final List<Surface> surfaces = new ArrayList<>(2);
        surfaces.add(new RectSurface(middle.add(normal.scale(faceOffset)), right, up, normal,
                SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT));
        surfaces.add(new RectSurface(middle.subtract(normal.scale(faceOffset)), right.scale(-1), up,
                normal.scale(-1), SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT));
        drawContent(pose, vertexConsumers, surfaces, screen, now, animate);
    }

    /** 提交屏幕的三层画面（样式 1、2 共用）；按贴图是否就绪逐层绘制。 */
    static void drawContent(Matrix4f pose, MultiBufferSource buffers, List<Surface> surfaces,
                            ScreenState screen, long now, boolean animate) {
        // BufferSource 按首次 getBuffer 出队：版面（写深度 opaque beacon_beam）若晚于广告/跑马灯（不写深度 translucent），
        // 后画的版面会盖掉它们；故先入队缓存中的全部版面类型。
        TrdmPisTextures.primePlateRenderTypes(buffers);

        final TrdmPisTextures.PlateEntry plate = screen.plate();
        if (plate != null) {
            final VertexConsumer consumer = buffers.getBuffer(MoreRenderLayers.getLight(plate.id, false));
            for (final Surface surface : surfaces) {
                surface.emit(pose, consumer, 0F, 0F, 1F, 1F, 0F, 0F, 1F, 1F, 0F);
            }
        }

        final ResourceLocation media = screen.adsEnabled()
                ? TrdmPisMedia.texture(screen.ad(), now, animate)
                : null;
        if (media != null) {
            final int[] rect = TrdmPisPanel.adRect(TrdmPisTextures.PLATE_WIDTH);
            final float u0 = rect[0] / (float) TrdmPisTextures.PLATE_WIDTH;
            final float v0 = rect[1] / (float) TrdmPisTextures.PLATE_HEIGHT;
            final float u1 = (rect[0] + rect[2]) / (float) TrdmPisTextures.PLATE_WIDTH;
            final float v1 = (rect[1] + rect[3]) / (float) TrdmPisTextures.PLATE_HEIGHT;
            // 广告可能含透明像素，须用带混合的层，否则 alpha=0 变黑块。
            final VertexConsumer consumer = buffers.getBuffer(MoreRenderLayers.getLight(media, true));
            for (final Surface surface : surfaces) {
                surface.emit(pose, consumer, u0, v0, u1, v1, 0F, 0F, 1F, 1F, LAYER_GAP);
            }
        }

        final TrdmPisTextures.TickerEntry ticker = screen.ticker();
        if (ticker != null) {
            final float[] rect = TrdmPisPanel.tickerRect();
            final float v0 = rect[1] / (float) TrdmPisPanel.CANVAS_HEIGHT;
            final float v1 = rect[3] / (float) TrdmPisPanel.CANVAS_HEIGHT;
            final double seconds = now / 1000.0D;
            final float offsetUnits = (float) ((seconds * TrdmPisPanel.TICKER_SPEED) % ticker.loopUnits);
            final List<TrdmPisPanel.TickerSegment> segments =
                    TrdmPisPanel.tickerSegments(offsetUnits, ticker.loopUnits);
            if (!segments.isEmpty()) {
                // 跑马灯为透明底，须用带混合的层，否则无字处发黑。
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

    interface Surface {

        /** u0/u1/v0/v1 为归一化画布坐标（v 向下，0~1）；tu0/tu1 为贴图横向 UV（跑马灯滚动用）。 */
        void emit(Matrix4f pose, VertexConsumer consumer,
                  float u0, float v0, float u1, float v1,
                  float tu0, float tv0, float tu1, float tv1, float push);
    }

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

    /** 每块屏的节流缓存：站台、版面数据和当前共享贴图。 */
    static final class ScreenState {
        /** 版面与广告每 100 ms 刷新一次（显示粒度为分钟）。 */
        private static final long REFRESH_MS = 100L;
        /** 最近站台每 1 s 查询一次（遍历所有站台）。 */
        private static final long PLATFORM_MS = 1000L;
        private static final TrdmPisPanel.View EMPTY_VIEW = new TrdmPisPanel.View(
                null, null, "", "", "", 0F);

        private TrdmPisPanel.View view = EMPTY_VIEW;
        /** 缓存的版面键，避免每帧重拼。 */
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
                // 手动选站台或切回自动：立即按新值计算，不等缓存过期。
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

        /** 当前版面贴图：未变则复用；变了排后台重烘，期间继续画旧图。 */
        TrdmPisTextures.PlateEntry plate() {
            final TrdmPisTextures.PlateEntry current = plate;
            // 每帧查询以刷新 LRU，防止可见贴图多于缓存上限时互相淘汰、反复重烘。
            final TrdmPisTextures.PlateEntry ready = TrdmPisTextures.plate(plateKey, view);
            if (ready != null) {
                plate = ready;
                return ready;
            }
            return current != null && current.alive ? current : null;
        }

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

    /** 资源重载或退出世界时作废全部屏状态与贴图引用。 */
    public static void invalidate() {
        STATES.clear();
    }

    /** 客户端 tick（每秒一次）：清理已拆除或超过 60 s 未出现的屏。 */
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

    /** 每个模型元素按左右两半各画一遍，面用模型里的 UV 与贴图。 */
    private static void emitModel(Matrix4f pose, MultiBufferSource buffers, List<TrdmModel.Element> elements,
                                  Vec3 origin, Vec3 normal, Vec3 right, Vec3 up, int light) {
        final Map<ResourceLocation, VertexConsumer> consumers = new HashMap<>();
        for (final TrdmModel.Element element : elements) {
            if (ROD_ELEMENT.equals(element.name())) {
                // 立杆由 emitRods 按格单独画，跳过模型自带立杆。
                continue;
            }
            final float top = element.y2();
            for (int half = 0; half < 2; half++) {
                // 宽度沿 right，right 增大对应模型 z 减小。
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

                // 六面映射：模型 +X→+normal、+Z→-right、+Y→+up。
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

    /** 每格吊杆对准模型立杆（x = 8、z = 9），与上方同 z 的显示屏柱相接；从 y = 9 伸到 {@link #ROD_TOP_PX}。 */
    private static void emitRods(Matrix4f pose, MultiBufferSource buffers, Vec3 origin, Vec3 normal, Vec3 right,
                                 Vec3 up, int light) {
        final VertexConsumer vertexConsumer = buffers.getBuffer(RenderType.entityCutout(SHELL_METAL));
        final float centerH = (ROD_BOTTOM_PX + ROD_TOP_PX) / 2F;
        final float halfH = (ROD_TOP_PX - ROD_BOTTOM_PX) / 2F;
        for (int cell = 0; cell < 2; cell++) {
            // 两格中心线加立杆偏移：z = 9 即向 -right 偏 1 px。
            final float cellCentre = cell == 0 ? -0.5F : 0.5F;
            final float r = cellCentre + (8F - ROD_Z_PX) / 16F;
            final Vec3 centre = origin
                    .add(right.scale(r))
                    .add(up.scale((centerH - 8F) / 16F));
            emitBox(pose, vertexConsumer, centre, normal, right, up,
                    ROD_SIZE_PX / 2F / 16F, ROD_SIZE_PX / 2F / 16F, halfH / 16F, light);
        }
    }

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

    /** 以 centre 为中心画矩形，uAxis 横向、vAxis 纵向（v=0 在上）。 */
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
