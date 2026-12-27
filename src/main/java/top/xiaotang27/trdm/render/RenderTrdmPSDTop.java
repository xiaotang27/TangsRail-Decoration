package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import mtr.block.BlockPSDAPGDoorBase;
import mtr.block.BlockPSDAPGGlassBase;
import mtr.block.BlockPSDAPGGlassEndBase;
import mtr.block.IBlock;
import mtr.client.ClientCache;
import mtr.client.ClientData;
import mtr.client.IDrawing;
import mtr.data.IGui;
import mtr.data.Platform;
import mtr.data.Station;
import mtr.mappings.BlockEntityRendererMapper;
import mtr.mappings.UtilitiesClient;
import mtr.render.RenderRouteBase;
import mtr.render.RenderTrains;
import mtr.render.StoredMatrixTransformations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import mtr.render.MoreRenderLayers;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockTrdmPSDDoor;
import top.xiaotang27.trdm.block.BlockTrdmPSDEndGate;
import top.xiaotang27.trdm.block.BlockTrdmPSDTop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 门楣渲染器：不继承 MTR RenderRouteBase，沿用其几何与坐标约定。 */
public class RenderTrdmPSDTop extends BlockEntityRendererMapper<BlockTrdmPSDTop.TileEntityTrdmPSDTop> implements IGui, IBlock {

    private static final float Z_OFFSET = (2 - SMALL_OFFSET_16) / 16F;
    private static final float TOP_PADDING = 7.5F / 16F;
    private static final float BOTTOM_PADDING = 1.5F / 16F;
    private static final float SIDE_PADDING = 0.125F / 16F;
    private static final float COLOR_STRIP_START = 14.5F / 16F;
    private static final float COLOR_STRIP_END = 15F / 16F;
    /** 色带下延到的位置：模型 y 越大越靠下（见 rotateZ(180)），16/16 即吊板下沿，色带厚 1.5/16。 */
    private static final float COLOR_STRIP_BOTTOM = 16F / 16F;

    private static final float BAND_HEIGHT = TrdmDecalBand.HEIGHT_BLOCKS;
    /** 装饰带竖直中心：吊板坐标中门楣 0~1、两格玻璃 1~3，故两格中缝为 2。 */
    private static final float BAND_CENTRE_Y = 2F;
    /** 装饰带从中缝整体上抬的量（格），视觉上更贴门楣下沿。 */
    private static final float BAND_Y_LIFT = 2F / 16F;
    /** 玻璃板两面沿 facing 离方块中心的距离：6/16 朝站台，4/16 朝轨道。 */
    private static final float GLASS_SURFACE_PLATFORM = 6F / 16F;
    private static final float GLASS_SURFACE_TRACK = 4F / 16F;
    /** 两面各向外微移，避免与玻璃面共面闪烁。 */
    private static final float BAND_Z_NUDGE = 0.004F;
    /** 装饰带两端各内收的量（格）：玻璃段两端有框，收进框内才不顶到边。 */
    private static final float BAND_END_INSET = 1F / 16F;

    private static final boolean TRANSPARENT_WHITE = true;

    private static final float END_FRONT_OFFSET = 1 / (Mth.SQRT_OF_TWO * 16);
    private static final float BOTTOM_DIAGONAL_OFFSET = ((float) Math.sqrt(3) - 1) / 32;
    private static final float ROOT_TWO_SCALED = Mth.SQRT_OF_TWO / 16;
    private static final float BOTTOM_END_DIAGONAL_OFFSET = END_FRONT_OFFSET - BOTTOM_DIAGONAL_OFFSET / Mth.SQRT_OF_TWO;

    public RenderTrdmPSDTop(BlockEntityRenderDispatcher dispatcher) {
        super(dispatcher);
    }

    @Override
    public void render(BlockTrdmPSDTop.TileEntityTrdmPSDTop entity, float tickDelta, PoseStack matrices, MultiBufferSource vertexConsumers, int light, int overlay) {
        final Level world = entity.getLevel();
        if (world == null) {
            return;
        }

        final BlockPos pos = entity.getBlockPos();
        final BlockState state = world.getBlockState(pos);
        final Direction facing = IBlock.getStatePropertySafe(state, HorizontalDirectionalBlock.FACING);
        // 逐格 UV 若照抄各 BER 的 uv2，会出现一格亮一格暗；这里沿整排门楣连续采样方块光，见 RunLight。
        final RunLight runLight = new RunLight(world, pos, facing.getClockWise());

        final StoredMatrixTransformations storedMatrixTransformations = new StoredMatrixTransformations();
        storedMatrixTransformations.add(matricesNew -> {
            matricesNew.translate(0.5 + pos.getX(), pos.getY(), 0.5 + pos.getZ());
            UtilitiesClient.rotateYDegrees(matricesNew, -facing.toYRot());
        });

        // 端头由 trdm:block/psd_top_end_square_* 模型绘制。

        if (RenderTrains.shouldNotRender(pos, RenderTrains.maxTrainRenderDistance, null)) {
            return;
        }

        // 贴装灯：模型 1 朝站台，2/3 朝轨道；先于站台 ID 判断绘制，未选站台也显示。
        TrdmLightRenderer.renderAttachment(state, entity, matrices, vertexConsumers, light);

        final long platformId = entity.getPlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE);
        if (platformId == 0) {
            return;
        }

        final Block blockBelow = world.getBlockState(pos.below()).getBlock();
        // 端门门楣不画吊板、线路图、色带和装饰条；端门灯与随门转的装饰条由 RenderTrdmPSDEndGate 绘制。
        if (blockBelow instanceof BlockTrdmPSDEndGate) {
            return;
        }
        final boolean doorBelow = blockBelow instanceof BlockPSDAPGDoorBase;
        final boolean glassBelow = blockBelow instanceof BlockPSDAPGGlassBase && !(blockBelow instanceof BlockPSDAPGGlassEndBase);

        storedMatrixTransformations.add(matricesNew -> {
            matricesNew.translate(0, 1, 0);
            UtilitiesClient.rotateZDegrees(matricesNew, 180);
            matricesNew.translate(-0.5, -getAdditionalOffset(state), Z_OFFSET);
        });

        final BlockTrdmPSDTop.EnumPersistent persistent = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.PERSISTENT);

        final GroupKind groupKind = glassBelow ? GroupKind.GLASS : GroupKind.ANY;
        final int leftBlocks;
        final int rightBlocks;
        if (doorBelow) {
            // 门仅两格宽，站名须按单扇门而非相邻整排居中。
            leftBlocks = getDoorRunBlocks(world, pos, facing, true);
            rightBlocks = getDoorRunBlocks(world, pos, facing, false);
        } else {
            leftBlocks = getRunBlocks(world, pos, facing, true, groupKind);
            rightBlocks = getRunBlocks(world, pos, facing, false, groupKind);
        }

        final boolean stationNameMode;
        final boolean routeMapMode;
        if (persistent == BlockTrdmPSDTop.EnumPersistent.ARROW) {
            stationNameMode = true;
            routeMapMode = false;
        } else if (persistent == BlockTrdmPSDTop.EnumPersistent.ROUTE) {
            stationNameMode = false;
            routeMapMode = true;
        } else if (persistent == BlockTrdmPSDTop.EnumPersistent.BLANK) {
            stationNameMode = false;
            routeMapMode = false;
        } else {
            stationNameMode = doorBelow;
            routeMapMode = glassBelow;
        }

        final int color = RenderRouteBase.getShadingColor(facing, ARGB_WHITE);
        final Direction quadFacing = facing.getOpposite();

        if (stationNameMode) {
            renderStationName(storedMatrixTransformations, world, pos, platformId, state, leftBlocks, rightBlocks, quadFacing, color, runLight);
        }
        // 线路图始终由段最左格整张绘制，不看 SIDE_EXTENDED，避免段中缺格切断图。
        if (routeMapMode) {
            renderRouteMap(storedMatrixTransformations, world, pos, platformId, state, facing, leftBlocks, rightBlocks, quadFacing, color, runLight);
        }

        // 延伸色带只用于天津样式；津滨样式贴图铺到模型下沿，无需叠加。
        if (BlockTrdmPSDTop.headerStyle(state) == top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN) {
            renderColorStrip(storedMatrixTransformations, platformId, state, quadFacing, color, runLight);
        }

        // 玻璃装饰带按刷子合并的整组玻璃分段，由组内最左格画一条；未合并段视作整块，端头玻璃不画。
        if (glassBelow) {
            final int groupRightBlocks = getBandRightBlocks(world, pos, facing);
            if (groupRightBlocks >= 0) {
                renderDecalBand(pos, platformId, state, quadFacing, color, light, groupRightBlocks);
            }
        }
    }

    /** 玻璃装饰带：线路色底、两端人字纹和中央文字/logo，画在玻璃两格的中缝高度。 */
    private static void renderDecalBand(BlockPos pos, long platformId, BlockState state, Direction quadFacing,
                                        int color, int light, int rightBlocks) {
        final ClientCache.PlatformRouteDetails routeDetails = getPrimaryRoute(platformId);
        if (routeDetails == null) {
            return;
        }

        final float runWidth = rightBlocks + 1;
        // 内收后的宽度才是实际带长，贴图宽高比按它计算。
        final float startX = BAND_END_INSET;
        final float endX = runWidth - BAND_END_INSET;
        final float bandWidth = Math.max(BAND_HEIGHT, endX - startX);
        final boolean arrowLeft = (IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.ARROW_DIRECTION) & 0b01) == 0;
        // 装饰线样式：0=底色带+slogan，1=仅人字纹并染线路色。
        final int bandStyle = BlockTrdmPSDTop.bandStyle(state);
        // 两面共用不镜像的原图，人字指向行进方向，slogan 保持正向。
        final ResourceLocation texture = TrdmHeaderTextures.getDecalBand(bandStyle, routeDetails.routeColor,
                bandWidth / BAND_HEIGHT, arrowLeft, false);
        if (texture == null) {
            return;
        }

        final Direction blockFacing = quadFacing.getOpposite();
        // 朝站台方向（facing 侧）与沿玻璃段的走向。
        final Vec3 toPlatform = Vec3.atLowerCornerOf(blockFacing.getNormal());
        final Vec3 runDir = Vec3.atLowerCornerOf(blockFacing.getClockWise().getNormal());
        final Vec3 centre = Vec3.atCenterOf(pos);

        final Vec3 platformPlane = toPlatform.scale(GLASS_SURFACE_PLATFORM + BAND_Z_NUDGE);
        final Vec3 trackPlane = toPlatform.scale(GLASS_SURFACE_TRACK - BAND_Z_NUDGE);

        // 中缝在门楣顶面往下 2 格，再上抬 BAND_Y_LIFT。
        final double yCentre = pos.getY() + 1 - BAND_CENTRE_Y + BAND_Y_LIFT;
        final float yTop = (float) (yCentre + BAND_HEIGHT / 2D);
        final float yBottom = (float) (yCentre - BAND_HEIGHT / 2D);
        // 吊板局部 x∈[0,1] 覆盖本格，startX / endX 即装饰带两端。
        final Vec3 runStart = runDir.scale(startX - 0.5);
        final Vec3 runEnd = runDir.scale(endX - 0.5);

        final int trackColor = RenderRouteBase.getShadingColor(quadFacing, ARGB_WHITE);

        // 双面贴纸：两面各朝外同时绘制，共用同一张不镜像贴图。
        RenderTrains.scheduleRender(texture, false, RenderType::entityCutout, (matrices, vertexConsumer) -> {
            final Matrix4f pose = matrices.last().pose();
            emitBandQuad(pose, vertexConsumer, centre, runStart, runEnd, platformPlane, yTop, yBottom,
                    toPlatform, color, light);
            emitBandQuad(pose, vertexConsumer, centre, runStart, runEnd, trackPlane, yTop, yBottom,
                    toPlatform.scale(-1), trackColor, light);
        });
    }

    /** 用四个顶点绘制装饰带一面；绕序按右手定则现场判定，保证正面朝 outward。 */
    private static void emitBandQuad(Matrix4f pose, VertexConsumer vertexConsumer, Vec3 centre, Vec3 runStart, Vec3 runEnd,
                                     Vec3 planeOffset, float yTop, float yBottom,
                                     Vec3 outward, int argb, int light) {
        final double startX = centre.x + runStart.x + planeOffset.x;
        final double endX = centre.x + runEnd.x + planeOffset.x;
        final double startZ = centre.z + runStart.z + planeOffset.z;
        final double endZ = centre.z + runEnd.z + planeOffset.z;

        final double[][] corners = {
                {startX, yTop, startZ, 0, 0},
                {endX, yTop, endZ, 1, 0},
                {endX, yBottom, endZ, 1, 1},
                {startX, yBottom, startZ, 0, 1}
        };

        final double[] ab = {corners[1][0] - corners[0][0], corners[1][1] - corners[0][1], corners[1][2] - corners[0][2]};
        final double[] ac = {corners[2][0] - corners[0][0], corners[2][1] - corners[0][1], corners[2][2] - corners[0][2]};
        final double nx = ab[1] * ac[2] - ab[2] * ac[1];
        final double ny = ab[2] * ac[0] - ab[0] * ac[2];
        final double nz = ab[0] * ac[1] - ab[1] * ac[0];
        final boolean reversed = nx * outward.x + ny * outward.y + nz * outward.z < 0;

        final int order = reversed ? -1 : 1;
        final int first = reversed ? 3 : 0;
        for (int i = 0; i < 4; i++) {
            final double[] corner = corners[Math.floorMod(first + order * i, 4)];
            vertexConsumer.vertex(pose,
                            (float) corner[0], (float) corner[1], (float) corner[2])
                    .color(argb)
                    .uv((float) corner[3], (float) corner[4])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal((float) outward.x, (float) outward.y, (float) outward.z)
                    .endVertex();
        }
    }

    @Override
    public boolean shouldRenderOffScreen(BlockTrdmPSDTop.TileEntityTrdmPSDTop blockEntity) {
        return true;
    }

    // 站名吊板

    private void renderStationName(StoredMatrixTransformations storedMatrixTransformations, Level world, BlockPos pos, long platformId, BlockState state, int leftBlocks, int rightBlocks, Direction facing, int color, RunLight runLight) {
        final String stationName = getStationNameForRendering(platformId);
        if (stationName == null) {
            // 站台未分配到车站时退回方向箭头，与 MTR 一致。
            renderDirectionArrow(storedMatrixTransformations, platformId, state, leftBlocks, rightBlocks, facing, color, runLight);
            return;
        }

        final int headerStyle = BlockTrdmPSDTop.headerStyle(state);
        if (headerStyle != top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN) {
            renderJinbinStationName(storedMatrixTransformations, platformId, state, stationName, leftBlocks,
                    rightBlocks, facing, color, runLight, headerStyle);
            return;
        }

        final float width = leftBlocks + rightBlocks + 1 - SIDE_PADDING * 2;
        final float height = 1 - TOP_PADDING - BOTTOM_PADDING;
        final List<TrdmHeaderTextures.Badge> badges = getBadges(platformId);
        final ResourceLocation texture = TrdmHeaderTextures.get(platformId, stationName, badges, width / height);
        if (texture == null) {
            return;
        }
        scheduleRunQuad(storedMatrixTransformations, texture, leftBlocks, rightBlocks, facing, color, runLight,
                1 - BOTTOM_PADDING);
    }

    /** 津滨风格（bmt / 改造）站名板：站名、左下线路牌及开往 / 下一站 / 上一站；仅换乘站画顶部方形线路标志，颜色随本站台主线路。 */
    private void renderJinbinStationName(StoredMatrixTransformations storedMatrixTransformations, long platformId,
                                         BlockState state, String stationName, int leftBlocks, int rightBlocks,
                                         Direction facing, int color, RunLight runLight, int headerStyle) {
        final float width = leftBlocks + rightBlocks + 1 - SIDE_PADDING * 2;
        // 津滨样式贴图铺到门楣下沿，底部色带画在模型最底层。
        final float height = 1 - TOP_PADDING;
        final int arrowDirection = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.ARROW_DIRECTION);
        final boolean arrowLeft = (arrowDirection & 0b01) == 0;

        final ClientCache.PlatformRouteDetails routeDetails = getPrimaryRoute(platformId);
        final TrdmHeaderTextures.Badge routeBadge = primaryBadge(platformId, routeDetails);
        final boolean interchange = !getBadges(platformId).isEmpty();

        String destination = "";
        String nextStation = "";
        String previousStation = "";
        boolean terminal = false;
        if (routeDetails != null && !routeDetails.stationDetails.isEmpty()) {
            final List<ClientCache.PlatformRouteDetails.StationDetails> stations = routeDetails.stationDetails;
            final int lastIndex = stations.size() - 1;
            final int currentIndex = Mth.clamp(routeDetails.currentStationIndex, 0, lastIndex);
            destination = stations.get(lastIndex).stationName;
            nextStation = stations.get(Math.min(lastIndex, currentIndex + 1)).stationName;
            if (currentIndex > 0) {
                previousStation = stations.get(currentIndex - 1).stationName;
            }
            terminal = currentIndex == lastIndex;
        }

        final ResourceLocation texture = TrdmHeaderTextures.getJinbinStation(platformId, headerStyle, stationName,
                routeBadge, interchange, destination, nextStation, previousStation, terminal, arrowLeft,
                width / height);
        if (texture != null) {
            scheduleRunQuad(storedMatrixTransformations, texture, leftBlocks, rightBlocks, facing, color, runLight, 1F);
        }
    }

    /** 本站台主线路标志，供左下线路牌和顶部方形标志使用。 */
    private static TrdmHeaderTextures.Badge primaryBadge(long platformId,
                                                         ClientCache.PlatformRouteDetails routeDetails) {
        if (routeDetails == null) {
            return null;
        }
        final String[] parts = splitRouteName(routeDetails.routeName);
        return new TrdmHeaderTextures.Badge(routeDetails.routeColor, parts[0], parts[1]);
    }

    /** 换乘站返回本站台停靠各线路的标志；非换乘站返回空表（仅画站名）。 */
    private static List<TrdmHeaderTextures.Badge> getBadges(long platformId) {
        final Station station = ClientData.DATA_CACHE.platformIdToStation.get(platformId);
        if (station == null) {
            return List.of();
        }

        final Map<Integer, ClientCache.ColorNameTuple> stationRoutes = ClientData.DATA_CACHE.stationIdToRoutes.get(station.id);
        final List<ClientCache.PlatformRouteDetails> platformRoutes = ClientData.DATA_CACHE.requestPlatformIdToRoutes(platformId);
        final boolean interchange = (stationRoutes != null && stationRoutes.size() > 1) || platformRoutes.size() > 1;
        if (!interchange) {
            return List.of();
        }

        final List<ClientCache.PlatformRouteDetails> sorted = new ArrayList<>(platformRoutes);
        sorted.sort(Comparator.comparing(details -> details.routeName, String.CASE_INSENSITIVE_ORDER));

        final List<TrdmHeaderTextures.Badge> badges = new ArrayList<>();
        final Set<String> seen = new LinkedHashSet<>();
        for (final ClientCache.PlatformRouteDetails details : sorted) {
            final String[] nameParts = splitRouteName(details.routeName);
            final String key = details.routeColor + "|" + nameParts[0] + "|" + nameParts[1];
            if (seen.add(key)) {
                badges.add(new TrdmHeaderTextures.Badge(details.routeColor, nameParts[0], nameParts[1]));
            }
        }
        return badges;
    }

    private static String[] splitRouteName(String routeName) {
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
        // 英文保持 MTR 原始大小写（如「Line 2」），不强制转大写。
        return new String[]{parts[0].trim(), english.toString()};
    }

    /** 总是返回本站站名，不检查 MTR PSD Display Mode（模式 0 也显示）；仅站台未分配车站时返回 null，由调用方退回方向箭头。 */
    private static String getStationNameForRendering(long platformId) {
        final Station station = ClientData.DATA_CACHE.platformIdToStation.get(platformId);
        return station == null ? null : station.name;
    }

    // 玻璃线路图与站点信息

    private static final int DOOR_GROUP_BLOCKS = 2;

    /** 线路图盖到借来的滑动门吊板时，向前微移以避免共面闪烁。 */
    private static final float SPAN_Z_NUDGE = 0.002F;

    private void renderRouteMap(StoredMatrixTransformations storedMatrixTransformations, Level world, BlockPos pos, long platformId, BlockState state, Direction blockFacing, int leftBlocks, int rightBlocks, Direction facing, int color, RunLight runLight) {
        final int headerStyle = BlockTrdmPSDTop.headerStyle(state);
        // 天津样式按分组奇偶交替站点信息与线路图；津滨样式只画线路图。
        if (headerStyle == top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN
                && BlockTrdmPSDTop.isStationInfoPanel(world, pos, blockFacing)) {
            renderStationInfo(storedMatrixTransformations, platformId, state, leftBlocks, rightBlocks, facing, color, runLight);
            return;
        }
        if (leftBlocks != 0) {
            return;
        }

        final ClientCache.PlatformRouteDetails routeDetails = getPrimaryRoute(platformId);
        if (routeDetails == null) {
            return;
        }
        final int arrowDirection = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.ARROW_DIRECTION);
        final boolean arrowLeft = (arrowDirection & 0b01) == 0;
        final int stationCount = Math.max(1, routeDetails.stationDetails.size());

        final float height = headerStyle == top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN
                ? 1 - TOP_PADDING - BOTTOM_PADDING : 1 - TOP_PADDING;
        final float panelBottom = headerStyle == top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN
                ? 1 - BOTTOM_PADDING : 1F;
        final float minimumWidth = headerStyle == top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN
                ? TrdmRouteMap.minimumAspect(stationCount, arrowLeft) * height
                : TrdmJinbinRouteMap.minimumAspect(stationCount, arrowLeft, headerStyle) * height;
        final float runWidth = leftBlocks + rightBlocks + 1;
        final float runLeftX = -leftBlocks;
        final float runRightX = 1 + rightBlocks;

        // 最紧排版仍放不进本段玻璃时，向右借一组滑动门吊板的宽度；图例仍钉在原玻璃吊板右下角。
        float areaLeftX = runLeftX;
        float areaRightX = runRightX;
        if (minimumWidth > runWidth) {
            final int doorRight = getAdjacentGroupWidth(world, pos, facing, false, GroupKind.DOOR);
            areaRightX += Math.min(DOOR_GROUP_BLOCKS, Math.max(0, doorRight));
        }
        final float areaWidth = areaRightX - areaLeftX;
        // 宽高比不低于 minimumAspect；仍放不下时让四边形越界覆盖相邻位置，不缩图也不裁剪，保证信息完整一致。
        final float minimumAspect = headerStyle == top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN
                ? TrdmRouteMap.minimumAspect(stationCount, arrowLeft)
                : TrdmJinbinRouteMap.minimumAspect(stationCount, arrowLeft, headerStyle);
        final float requestedAspect = Math.max(areaWidth / height, minimumAspect);
        final TrdmHeaderTextures.TextureSize size = TrdmHeaderTextures.routeMapTextureSize(requestedAspect);
        final float usedWidth = size.aspect() * height;
        final float centreX = (areaLeftX + areaRightX) / 2F;
        final float quadLeftX = centreX - usedWidth / 2F;

        final float runLeftFraction = clamp01((runLeftX - quadLeftX) / usedWidth);
        final float runRightFraction = clamp01((quadLeftX + usedWidth - runRightX) / usedWidth);

        // 素材先在渲染线程预读，后台烘焙线程只读缓存。
        TrdmSignAssets.primeAll();
        final ResourceLocation texture = headerStyle == top.xiaotang27.trdm.control.PsdStyles.HEADER_TIANJIN
                ? TrdmHeaderTextures.getRouteMapPanel(platformId, requestedAspect, arrowLeft, runLeftFraction,
                runRightFraction, routeDataSignature(routeDetails))
                : TrdmHeaderTextures.getJinbinRouteMap(platformId, headerStyle, requestedAspect, arrowLeft,
                runLeftFraction, runRightFraction, routeDataSignature(routeDetails));
        if (texture != null) {
            scheduleSpanQuad(storedMatrixTransformations, texture, quadLeftX, quadLeftX + usedWidth, panelBottom,
                    facing, color, runLight);
        }
    }

    /** 整张线路图用一个四边形绘制，可越格盖到相邻滑动门吊板上；前移 SPAN_Z_NUDGE 避免与该吊板贴图共面。 */
    private static void scheduleSpanQuad(StoredMatrixTransformations storedMatrixTransformations, ResourceLocation texture,
                                         float x0, float x1, float bottom, Direction facing, int color,
                                         RunLight runLight) {
        RenderTrains.scheduleRender(texture, false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matrices, vertexConsumer) -> {
            storedMatrixTransformations.transform(matrices);
            emitRunTexture(matrices.last().pose(), matrices.last().normal(), vertexConsumer,
                    x0, x1, TOP_PADDING, bottom, SPAN_Z_NUDGE,
                    0, 0, 1, 1, facing, color, runLight);
            matrices.popPose();
        });
    }

    private static float clamp01(float value) {
        return Math.max(0F, Math.min(1F, value));
    }

    /** 站点信息吊板：箭头、「开往 终点站」和「下一站 下一站名」。 */
    private void renderStationInfo(StoredMatrixTransformations storedMatrixTransformations, long platformId, BlockState state, int leftBlocks, int rightBlocks, Direction facing, int color, RunLight runLight) {
        final int arrowDirection = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.ARROW_DIRECTION);
        final boolean arrowLeft = (arrowDirection & 0b01) == 0;

        final ClientCache.PlatformRouteDetails routeDetails = getPrimaryRoute(platformId);
        if (routeDetails == null) {
            return;
        }
        final List<ClientCache.PlatformRouteDetails.StationDetails> stations = routeDetails.stationDetails;
        if (stations.size() < 2) {
            return;
        }

        final int lastIndex = stations.size() - 1;
        final int currentIndex = Mth.clamp(routeDetails.currentStationIndex, 0, lastIndex);

        final float width = leftBlocks + rightBlocks + 1 - SIDE_PADDING * 2;
        final float height = 1 - TOP_PADDING - BOTTOM_PADDING;
        final int blocks = leftBlocks + rightBlocks + 1;

        // 当前站为线路末站时整块改为居中的「终点站 / Terminal Station」；首站不算，仍显示开往/下一站。
        if (currentIndex == lastIndex) {
            final ResourceLocation terminal = TrdmHeaderTextures.getTerminal(platformId, width / height);
            if (terminal != null) {
                scheduleRunQuad(storedMatrixTransformations, terminal, leftBlocks, rightBlocks, facing, color, runLight,
                        1 - BOTTOM_PADDING);
            }
            return;
        }

        final int nextIndex = Mth.clamp(currentIndex + 1, 0, lastIndex);
        final String destination = stations.get(lastIndex).stationName;
        final String nextStation = stations.get(nextIndex).stationName;
        final ResourceLocation texture = TrdmHeaderTextures.getStationInfo(platformId, destination, nextStation, arrowLeft, blocks, width / height);
        if (texture != null) {
            scheduleRunQuad(storedMatrixTransformations, texture, leftBlocks, rightBlocks, facing, color, runLight,
                    1 - BOTTOM_PADDING);
        }
    }

    /** 线路数据指纹：覆盖当前站、线路名/色、各站名及换乘线路；任一项变化都会令线路图缓存自动重绘。 */
    private static String routeDataSignature(ClientCache.PlatformRouteDetails routeDetails) {
        final StringBuilder builder = new StringBuilder();
        builder.append(routeDetails.currentStationIndex).append('|')
                .append(routeDetails.routeColor).append('|')
                .append(routeDetails.routeName);
        for (final ClientCache.PlatformRouteDetails.StationDetails details : routeDetails.stationDetails) {
            builder.append(';').append(details.stationName);
            for (final ClientCache.ColorNameTuple tuple : details.interchangeRoutes) {
                builder.append(',').append(tuple.color).append('/').append(tuple.name);
            }
        }
        return Integer.toHexString(builder.toString().hashCode()) + "-" + routeDetails.stationDetails.size();
    }

    private static ClientCache.PlatformRouteDetails getPrimaryRoute(long platformId) {
        final List<ClientCache.PlatformRouteDetails> routes = ClientData.DATA_CACHE.requestPlatformIdToRoutes(platformId);
        if (routes.isEmpty()) {
            return null;
        }
        final List<ClientCache.PlatformRouteDetails> sorted = new ArrayList<>(routes);
        sorted.sort(Comparator.comparing(details -> details.routeName, String.CASE_INSENSITIVE_ORDER));
        return sorted.get(0);
    }

    private void renderDirectionArrow(StoredMatrixTransformations storedMatrixTransformations, long platformId, BlockState state, int leftBlocks, int rightBlocks, Direction facing, int color, RunLight runLight) {
        final float width = leftBlocks + rightBlocks + 1 - SIDE_PADDING * 2;
        final float height = 1 - TOP_PADDING - BOTTOM_PADDING;
        scheduleRunQuad(storedMatrixTransformations, getDirectionArrowResource(platformId, state, width / height), leftBlocks, rightBlocks, facing, color, runLight, 1 - BOTTOM_PADDING);
    }

    private static ResourceLocation getDirectionArrowResource(long platformId, BlockState state, float aspectRatio) {
        final int arrowDirection = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.ARROW_DIRECTION);
        return ClientData.DATA_CACHE.getDirectionArrow(platformId, (arrowDirection & 0b01) > 0, (arrowDirection & 0b10) > 0, HorizontalAlignment.CENTER, true, 0.25F, aspectRatio, ARGB_WHITE, ARGB_BLACK, TRANSPARENT_WHITE ? ARGB_WHITE : 0).resourceLocation;
    }

    private static boolean isDisplayMode2(long platformId) {
        final Platform platform = ClientData.DATA_CACHE.platformIdMap.get(platformId);
        return platform != null && platform.getPsdDisplayMode() == 2;
    }

    /** 按 MTR 的方式绘制：整段共用一张贴图，每格裁自己的 UV 区段。 */
    private static void scheduleRunQuad(StoredMatrixTransformations storedMatrixTransformations, ResourceLocation texture, int leftBlocks, int rightBlocks, Direction facing, int color, RunLight runLight, float bottom) {
        final float width = leftBlocks + rightBlocks + 1 - SIDE_PADDING * 2;
        final float x0 = leftBlocks == 0 ? SIDE_PADDING : 0;
        final float x1 = 1 - (rightBlocks == 0 ? SIDE_PADDING : 0);
        final float u0 = (leftBlocks - (leftBlocks == 0 ? 0 : SIDE_PADDING)) / width;
        final float u1 = (width - rightBlocks + (rightBlocks == 0 ? 0 : SIDE_PADDING)) / width;
        RenderTrains.scheduleRender(texture, false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matrices, vertexConsumer) -> {
            storedMatrixTransformations.transform(matrices);
            emitRunTexture(matrices.last().pose(), matrices.last().normal(), vertexConsumer,
                    x0, x1, TOP_PADDING, bottom, 0,
                    u0, 0, u1, 1, facing, color, runLight);
            matrices.popPose();
        });
    }

    /** 按光照节点切分门楣贴图并逐段写 uv2：RunLight.at 在各格中心（local x=0.5+k）间线性，每 0.5 格切开即段内线性；相邻段、格在接缝取同一值，避免亮度跳变。 */
    private static void emitRunTexture(Matrix4f pose, Matrix3f normalMatrix, VertexConsumer consumer,
                                       float x0, float x1, float y1, float y2, float z,
                                       float u0, float v0, float u1, float v1,
                                       Direction facing, int color, RunLight runLight) {
        if (x1 <= x0) {
            return;
        }
        final float span = x1 - x0;
        float start = x0;
        while (start < x1 - 1.0E-4F) {
            float end = Math.min(x1, RunLighting.nextNode(start));
            if (end <= start + 1.0E-4F) {
                end = Math.min(x1, start + RunLighting.NODE_STEP);
            }
            final float uA = u0 + (u1 - u0) * (start - x0) / span;
            final float uB = u0 + (u1 - u0) * (end - x0) / span;
            drawRunQuad(pose, normalMatrix, consumer, start, end, y1, y2, z, uA, v0, uB, v1,
                    facing, color, runLight.at(start), runLight.at(end));
            start = end;
        }
    }

    /** 绘制一段贴图四边形；顶点顺序与 IDrawing.drawTexture 一致（左下、右下、右上、左上）。 */
    private static void drawRunQuad(Matrix4f pose, Matrix3f normalMatrix, VertexConsumer consumer,
                                    float x0, float x1, float y1, float y2, float z,
                                    float u0, float v0, float u1, float v1,
                                    Direction facing, int color, int lightLeft, int lightRight) {
        final float nx = facing.getStepX();
        final float ny = facing.getStepY();
        final float nz = facing.getStepZ();
        emitVertex(pose, normalMatrix, consumer, x0, y2, z, u0, v1, color, lightLeft, nx, ny, nz);
        emitVertex(pose, normalMatrix, consumer, x1, y2, z, u1, v1, color, lightRight, nx, ny, nz);
        emitVertex(pose, normalMatrix, consumer, x1, y1, z, u1, v0, color, lightRight, nx, ny, nz);
        emitVertex(pose, normalMatrix, consumer, x0, y1, z, u0, v0, color, lightLeft, nx, ny, nz);
    }

    private static void emitVertex(Matrix4f pose, Matrix3f normalMatrix, VertexConsumer consumer,
                                   float x, float y, float z,
                                   float u, float v, int color, int light,
                                   float nx, float ny, float nz) {
        consumer.vertex(pose, x, y, z)
                .color(color)
                .uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(normalMatrix, nx, ny, nz)
                .endVertex();
    }

    /** 门楣连续光照：第 k 格中心在 local x=0.5+k，格间分别线性插值方块光与天光；边界取同一采样值，避免逐格 uv2 明暗不一。 */
    private record RunLight(Level world, BlockPos origin, Direction runDir) {

        int at(float localX) {
            return RunLighting.sample(localX,
                    offset -> atBlock(origin.relative(runDir, offset)));
        }

        private int atBlock(BlockPos pos) {
            return LightTexture.pack(world.getBrightness(LightLayer.BLOCK, pos),
                    world.getBrightness(LightLayer.SKY, pos));
        }
    }

    // 分段

    private enum GroupKind {
        /** 普通玻璃（不含端头玻璃），供线路图、站名和装饰带分组；端头玻璃不画装饰带。 */
        GLASS,
        DOOR,
        ANY
    }

    /** 一扇门仅两格宽；同门另一半须为相邻门楣、下方也是门且 SIDE 与本格相反。 */
    private static int getDoorRunBlocks(Level world, BlockPos pos, Direction facing, boolean searchLeft) {
        final EnumSide ownSide = getDoorSide(world, pos);
        if (ownSide == null) {
            return 0;
        }
        final BlockPos neighbour = pos.relative(searchLeft ? facing.getCounterClockWise() : facing.getClockWise());
        if (!(world.getBlockState(neighbour).getBlock() instanceof BlockTrdmPSDTop)) {
            return 0;
        }
        final EnumSide neighbourSide = getDoorSide(world, neighbour);
        return neighbourSide != null && neighbourSide != ownSide ? 1 : 0;
    }

    private static EnumSide getDoorSide(Level world, BlockPos pos) {
        final BlockState below = world.getBlockState(pos.below());
        if (below.getBlock() instanceof BlockPSDAPGDoorBase) {
            return IBlock.getStatePropertySafe(below, BlockPSDAPGDoorBase.SIDE);
        }
        return null;
    }

    /** 从当前格向一侧数同组连续格数（同组贴图相连），不含本格。 */
    private static int getRunBlocks(Level world, BlockPos pos, Direction facing, boolean searchLeft, GroupKind groupKind) {
        int count = 0;
        BlockPos current = pos;
        while (isInGroup(world, current, groupKind)) {
            count++;
            current = current.relative(searchLeft ? facing.getCounterClockWise() : facing.getClockWise());
        }
        return Math.max(0, count - 1);
    }

    private static boolean isInGroup(Level world, BlockPos pos, GroupKind groupKind) {
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmPSDTop)) {
            return false;
        }
        if (groupKind == GroupKind.ANY) {
            return true;
        }
        final Block below = world.getBlockState(pos.below()).getBlock();
        if (groupKind == GroupKind.DOOR) {
            return below instanceof BlockPSDAPGDoorBase;
        }
        return below instanceof BlockPSDAPGGlassBase && !(below instanceof BlockPSDAPGGlassEndBase);
    }

    /** 相邻一组吊板的格数（0=该侧没有）；线路图放不下时用于借用一组滑动门吊板。 */
    private static int getAdjacentGroupWidth(Level world, BlockPos pos, Direction facing, boolean searchLeft, GroupKind groupKind) {
        final BlockPos neighbour = pos.relative(searchLeft ? facing.getCounterClockWise() : facing.getClockWise());
        if (!isInGroup(world, neighbour, groupKind)) {
            return 0;
        }
        return getRunBlocks(world, neighbour, facing, searchLeft, groupKind) + 1;
    }

    // 玻璃合并分组（装饰带分段）

    private static int getBandRightBlocks(Level world, BlockPos pos, Direction facing) {
        final EnumSide ownSide = getMergedGlassSide(world, pos, facing);
        if (ownSide == null) {
            return -1;
        }
        // 整段均未合并时，视作一整块合并玻璃。
        if (ownSide == EnumSide.SINGLE && !hasMergedGlassRun(world, pos, facing)) {
            if (countGlassRun(world, pos, facing, true) != 0) {
                return -1;
            }
            return countGlassRun(world, pos, facing, false);
        }
        return getMergedGlassRightBlocks(world, pos, facing);
    }

    /** 整段连续玻璃（数到滑动门、端头玻璃或断口）中是否有任一块已合并。 */
    private static boolean hasMergedGlassRun(Level world, BlockPos pos, Direction facing) {
        for (final boolean searchLeft : new boolean[]{true, false}) {
            BlockPos current = pos;
            while (true) {
                final BlockPos next = current.relative(searchLeft ? facing.getCounterClockWise() : facing.getClockWise());
                final EnumSide side = getMergedGlassSide(world, next, facing);
                if (side == null) {
                    break;
                }
                if (side != EnumSide.SINGLE) {
                    return true;
                }
                current = next;
            }
        }
        return false;
    }

    /** 从本格向一侧数同朝向的连续普通玻璃格数（不看合并状态，不含本格）。 */
    private static int countGlassRun(Level world, BlockPos pos, Direction facing, boolean searchLeft) {
        int count = 0;
        BlockPos current = pos;
        while (true) {
            final BlockPos next = current.relative(searchLeft ? facing.getCounterClockWise() : facing.getClockWise());
            if (getMergedGlassSide(world, next, facing) == null) {
                return count;
            }
            count++;
            current = next;
        }
    }

    /** 装饰带的一段为刷子连成的一组玻璃，即 MTR connectGlass 写入玻璃方块的 SIDE_EXTENDED 所描述的分组。 */
    private static int getMergedGlassRightBlocks(Level world, BlockPos pos, Direction facing) {
        EnumSide side = getMergedGlassSide(world, pos, facing);
        // RIGHT / MIDDLE 表示左侧已有同组玻璃，交给该组最左格绘制。
        if (side != EnumSide.LEFT && side != EnumSide.SINGLE) {
            return -1;
        }

        int count = 0;
        BlockPos current = pos;
        while (side == EnumSide.LEFT || side == EnumSide.MIDDLE) {
            final BlockPos next = current.relative(facing.getClockWise());
            final EnumSide nextSide = getMergedGlassSide(world, next, facing);
            // 右邻也须声明左侧相连（RIGHT / MIDDLE），否则中间有立柱，不属同一段。
            if (nextSide != EnumSide.RIGHT && nextSide != EnumSide.MIDDLE) {
                break;
            }
            count++;
            current = next;
            side = nextSide;
        }
        return count;
    }

    /** 下方玻璃的 SIDE_EXTENDED；仅当门楣与下方普通玻璃（非端头玻璃）同朝向且均为 facing 时有效，否则返回 null。 */
    private static EnumSide getMergedGlassSide(Level world, BlockPos pos, Direction facing) {
        final BlockState top = world.getBlockState(pos);
        if (!(top.getBlock() instanceof BlockTrdmPSDTop)
                || IBlock.getStatePropertySafe(top, HorizontalDirectionalBlock.FACING) != facing) {
            return null;
        }
        final BlockState below = world.getBlockState(pos.below());
        final Block block = below.getBlock();
        if (!(block instanceof BlockPSDAPGGlassBase) || block instanceof BlockPSDAPGGlassEndBase
                || IBlock.getStatePropertySafe(below, HorizontalDirectionalBlock.FACING) != facing) {
            return null;
        }
        return IBlock.getStatePropertySafe(below, SIDE_EXTENDED);
    }

    // 站台色带

    private static float getAdditionalOffset(BlockState state) {
        return IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.PERSISTENT) == BlockTrdmPSDTop.EnumPersistent.NONE ? 0 : BlockTrdmPSDTop.PERSISTENT_OFFSET_SMALL;
    }

    private static void renderColorStrip(StoredMatrixTransformations storedMatrixTransformations, long platformId, BlockState state, Direction facing, int color, RunLight runLight) {
        final boolean isNotPersistent = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.PERSISTENT) == BlockTrdmPSDTop.EnumPersistent.NONE;
        final boolean airLeft = isNotPersistent && IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.AIR_LEFT);
        final boolean airRight = isNotPersistent && IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.AIR_RIGHT);
        RenderTrains.scheduleRender(ClientData.DATA_CACHE.getColorStrip(platformId).resourceLocation, false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matrices, vertexConsumer) -> {
            storedMatrixTransformations.transform(matrices);
            emitRunTexture(matrices.last().pose(), matrices.last().normal(), vertexConsumer,
                    0, 1, COLOR_STRIP_START, COLOR_STRIP_BOTTOM, 0,
                    0, 0, 1, 1, facing, color, runLight);
            matrices.popPose();
        });
    }

    // MTR 端头弯角几何：AIR_LEFT / AIR_RIGHT 恒为 false，通常不会执行。

    private static void renderEndCaps(StoredMatrixTransformations storedMatrixTransformations, BlockState state, Direction facing, int light) {
        final boolean airLeft = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.AIR_LEFT);
        final boolean airRight = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.AIR_RIGHT);
        final boolean persistent = IBlock.getStatePropertySafe(state, BlockTrdmPSDTop.PERSISTENT) != BlockTrdmPSDTop.EnumPersistent.NONE;
        if (!airLeft && !airRight || persistent) {
            return;
        }
        RenderTrains.scheduleRender(new ResourceLocation("mtr:textures/block/psd_top.png"), false, RenderTrains.QueuedRenderLayer.EXTERIOR, (matrices, vertexConsumer) -> {
            storedMatrixTransformations.transform(matrices);
            if (airLeft) {
                IDrawing.drawTexture(matrices, vertexConsumer, -0.125F, 0, 0.5F, 0.5F, 0, -0.125F, 0.5F, 1, -0.125F, -0.125F, 1, 0.5F, 0, 0, 1, 1, facing, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F - END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, -0.25F - END_FRONT_OFFSET, 0.0625F, 0.25F - END_FRONT_OFFSET, -0.25F - END_FRONT_OFFSET, 1, 0.25F - END_FRONT_OFFSET, 0.5F - END_FRONT_OFFSET, 1, -0.5F - END_FRONT_OFFSET, 0, 0, 1, 0.9375F, facing.getOpposite(), -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F - BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, -0.5F - BOTTOM_END_DIAGONAL_OFFSET, -0.25F - BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, 0.25F - BOTTOM_END_DIAGONAL_OFFSET, -0.25F - END_FRONT_OFFSET, 0.0625F, 0.25F - END_FRONT_OFFSET, 0.5F - END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, 0, 0.9375F, 1, 0.96875F, facing.getOpposite(), -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F, 0, -0.5F, -0.25F, 0, 0.25F, -0.25F - BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, 0.25F - BOTTOM_END_DIAGONAL_OFFSET, 0.5F - BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, -0.5F - BOTTOM_END_DIAGONAL_OFFSET, 0, 0.96875F, 1, 1, facing.getOpposite(), -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F, SMALL_OFFSET, -0.125F, -0.125F, SMALL_OFFSET, 0.5F, -0.125F, SMALL_OFFSET, 0.125F, 0.5F, SMALL_OFFSET, -0.5F, 0.125F, 0.125F, 0.1875F, 0.1875F, facing, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F, 1 - SMALL_OFFSET, -0.5F, -0.125F, 1 - SMALL_OFFSET, 0.125F, -0.125F, 1 - SMALL_OFFSET, 0.5F, 0.5F, 1 - SMALL_OFFSET, -0.125F, 0.125F, 0.125F, 0.1875F, 0.1875F, Direction.UP, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F - END_FRONT_OFFSET, 1 - SMALL_OFFSET, -0.5F - END_FRONT_OFFSET, -0.125F - ROOT_TWO_SCALED, 1 - SMALL_OFFSET, 0.125F, -0.125F, 1 - SMALL_OFFSET, 0.125F, 0.5F, 1 - SMALL_OFFSET, -0.5F, 0.125F, 0.125F, 0.1875F, 0.1875F, Direction.UP, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F, 0.0625F, -0.5F, 0.5F - END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, 0.5F - END_FRONT_OFFSET, 1, -0.5F - END_FRONT_OFFSET, 0.5F, 1, -0.5F, 0.9375F, 0, 1, 0.9375F, facing, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.5F, 0, -0.5F, 0.5F - BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, -0.5F - BOTTOM_END_DIAGONAL_OFFSET, 0.5F - END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, 0.5F, 0.0625F, -0.5F, 0.9375F, 0.9375F, 1, 1, facing, -1, light);
            }
            if (airRight) {
                IDrawing.drawTexture(matrices, vertexConsumer, -0.5F, 0, -0.125F, 0.125F, 0, 0.5F, 0.125F, 1, 0.5F, -0.5F, 1, -0.125F, 0, 0, 1, 1, facing, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.25F + END_FRONT_OFFSET, 0.0625F, 0.25F - END_FRONT_OFFSET, -0.5F + END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, -0.5F + END_FRONT_OFFSET, 1, -0.5F - END_FRONT_OFFSET, 0.25F + END_FRONT_OFFSET, 1, 0.25F - END_FRONT_OFFSET, 0, 0, 1, 0.9375F, facing.getOpposite(), -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.25F + BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, 0.25F - BOTTOM_END_DIAGONAL_OFFSET, -0.5F + BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, -0.5F - BOTTOM_END_DIAGONAL_OFFSET, -0.5F + END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, 0.25F + END_FRONT_OFFSET, 0.0625F, 0.25F - END_FRONT_OFFSET, 0, 0.9375F, 1, 0.96875F, facing.getOpposite(), -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.25F, 0, 0.25F, -0.5F, 0, -0.5F, -0.5F + BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, -0.5F - BOTTOM_END_DIAGONAL_OFFSET, 0.25F + BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, 0.25F - BOTTOM_END_DIAGONAL_OFFSET, 0, 0.96875F, 1, 1, facing.getOpposite(), -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.125F, SMALL_OFFSET, 0.5F, -0.5F, SMALL_OFFSET, -0.125F, -0.5F, SMALL_OFFSET, -0.5F, 0.125F, SMALL_OFFSET, 0.125F, 0.125F, 0.125F, 0.1875F, 0.1875F, facing, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.125F, 1 - SMALL_OFFSET, 0.125F, -0.5F, 1 - SMALL_OFFSET, -0.5F, -0.5F, 1 - SMALL_OFFSET, -0.125F, 0.125F, 1 - SMALL_OFFSET, 0.5F, 0.125F, 0.125F, 0.1875F, 0.1875F, Direction.UP, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, 0.125F + ROOT_TWO_SCALED, 1 - SMALL_OFFSET, 0.125F, -0.5F + END_FRONT_OFFSET, 1 - SMALL_OFFSET, -0.5F - END_FRONT_OFFSET, -0.5F, 1 - SMALL_OFFSET, -0.5F, 0.125F, 1 - SMALL_OFFSET, 0.125F, 0.125F, 0.125F, 0.1875F, 0.1875F, Direction.UP, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, -0.5F + END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, -0.5F, 0.0625F, -0.5F, -0.5F, 1, -0.5F, -0.5F + END_FRONT_OFFSET, 1, -0.5F - END_FRONT_OFFSET, 0, 0, 0.0625F, 0.9375F, facing, -1, light);
                IDrawing.drawTexture(matrices, vertexConsumer, -0.5F + BOTTOM_END_DIAGONAL_OFFSET, BOTTOM_DIAGONAL_OFFSET, -0.5F - BOTTOM_END_DIAGONAL_OFFSET, -0.5F, 0, -0.5F, -0.5F, 0.0625F, -0.5F, -0.5F + END_FRONT_OFFSET, 0.0625F, -0.5F - END_FRONT_OFFSET, 0, 0.9375F, 0.0625F, 1, facing, -1, light);
            }
            matrices.popPose();
        });
    }
}
