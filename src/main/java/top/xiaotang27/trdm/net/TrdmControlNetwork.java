package top.xiaotang27.trdm.net;

import mtr.block.IBlock;
import mtr.data.Station;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.Vec3;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockTrdmPSDControl;
import top.xiaotang27.trdm.block.BlockTrdmBigStationSign;
import top.xiaotang27.trdm.block.BlockTrdmPSDTop;
import top.xiaotang27.trdm.block.BlockTrdmPis;
import top.xiaotang27.trdm.block.BlockTrdmLineGuideSign;
import top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard;
import top.xiaotang27.trdm.block.BlockTrdmStationSign;
import top.xiaotang27.trdm.block.PsdLightColors;
import top.xiaotang27.trdm.block.PsdLightHolder;
import top.xiaotang27.trdm.block.PsdLightKind;
import top.xiaotang27.trdm.block.SignRuns;
import top.xiaotang27.trdm.control.PsdDoorControl;
import top.xiaotang27.trdm.control.StationScope;

import java.util.List;

/** 集控装置及标牌、屏蔽门、PIS 等设置的 C2S 网络包。 */
public final class TrdmControlNetwork {

    /** C2S：BlockPos（装置）+ long 站台 id（0 清除）。 */
    public static final ResourceLocation SELECT_PLATFORM = Trdm.id("psd_control_select");

    /** C2S：BlockPos（装置），切换屏蔽门隔离。 */
    public static final ResourceLocation TOGGLE_ISOLATE = Trdm.id("psd_control_isolate");

    /** C2S：BlockPos（大站名牌）+ String 出口名（空串清除）。 */
    public static final ResourceLocation SELECT_EXIT = Trdm.id("big_station_sign_exit");

    /** C2S：BlockPos（大站名牌）+ 是否 ZHAN 站名样式 + 是否无障碍电梯牌。 */
    public static final ResourceLocation BIG_SIGN_OPTIONS = Trdm.id("big_sign_options");

    /** C2S：BlockPos（门楣）+ 吊版样式 + 玻璃装饰线样式。 */
    public static final ResourceLocation PSD_APPEARANCE = Trdm.id("psd_appearance");

    /** C2S：BlockPos（门楣或延伸板）+ 可染色顶部灯颜色（0xRRGGBB）。 */
    public static final ResourceLocation PSD_LIGHT_COLOR = Trdm.id("psd_light_color");

    /** C2S：BlockPos（PIS 屏幕）+ 跑马文字 + 广告开关 + 广告条目（id、开关、时长），整份覆盖。 */
    public static final ResourceLocation PIS_SETTINGS = Trdm.id("pis_settings");

    /** C2S：BlockPos（导向牌）+ mode（VarInt）+ arrowRight（Boolean）+ count（VarInt）+ 每项 color（Int）、cjk（Utf≤32）、en（Utf≤64），整份覆盖。 */
    public static final ResourceLocation LINE_GUIDE_SIGN = Trdm.id("line_guide_sign");

    /** C2S：BlockPos（信息牌）+ rev（VarInt 修订号）+ 文档 JSON（Utf）。服务端拒绝过期 rev，sanitize 后写回并递增 rev。 */
    public static final ResourceLocation STANDING_INFO_BOARD = Trdm.id("standing_info_board");

    /** C2S：BlockPos（端门任意格）+ 开度档位（VarInt，0 全关，BlockTrdmPSDEndGate.OPEN_STEPS 全开）。开合完全由客户端决定；服务端只校验距离和方块类型后整段应用。 */
    public static final ResourceLocation END_GATE_OPEN = Trdm.id("psd_end_gate_open");

    /** 端门可操作半径（格），平方比较。 */
    private static final double END_GATE_MAX_DISTANCE_SQR = 8 * 8;

    /** 普通配置最大操作距离 64 格，防止改包远程修改他人装置。 */
    private static final double MAX_SELECT_DISTANCE_SQR = 64 * 64;

    /** 信息牌编辑距离上限 8 格，比普通设置更严。 */
    private static final double SIGN_MAX_DISTANCE_SQR = 8 * 8;

    private TrdmControlNetwork() {
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(SELECT_PLATFORM, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final long platformId = buf.readLong();
            // 网络线程不能碰世界，交主线程处理。
            server.execute(() -> handleSelection(player, pos, platformId));
        });
        ServerPlayNetworking.registerGlobalReceiver(TOGGLE_ISOLATE, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            server.execute(() -> handleIsolate(player, pos));
        });
        ServerPlayNetworking.registerGlobalReceiver(SELECT_EXIT, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final String exitName = buf.readUtf(64);
            server.execute(() -> handleExitSelection(player, pos, exitName));
        });
        ServerPlayNetworking.registerGlobalReceiver(BIG_SIGN_OPTIONS, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final boolean zhanStyle = buf.readBoolean();
            final boolean elevator = buf.readBoolean();
            server.execute(() -> handleBigSignOptions(player, pos, zhanStyle, elevator));
        });
        ServerPlayNetworking.registerGlobalReceiver(PSD_APPEARANCE, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int headerStyle = buf.readVarInt();
            final int bandStyle = buf.readVarInt();
            server.execute(() -> handlePsdAppearance(player, pos, headerStyle, bandStyle));
        });
        ServerPlayNetworking.registerGlobalReceiver(PSD_LIGHT_COLOR, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int rgb = buf.readInt();
            server.execute(() -> handlePsdLightColor(player, pos, rgb));
        });
        ServerPlayNetworking.registerGlobalReceiver(END_GATE_OPEN, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int step = buf.readVarInt();
            server.execute(() -> handleEndGateOpen(player, pos, step));
        });
        ServerPlayNetworking.registerGlobalReceiver(PIS_SETTINGS, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final String ticker = buf.readUtf(512);
            final boolean adsEnabled = buf.readBoolean();
            final int count = buf.readVarInt();
            final java.util.List<String> order = new java.util.ArrayList<>();
            final java.util.Map<String, Boolean> enabled = new java.util.HashMap<>();
            final java.util.Map<String, Integer> times = new java.util.HashMap<>();
            for (int index = 0; index < count; index++) {
                final String id = buf.readUtf(128);
                final boolean adEnabled = buf.readBoolean();
                final int time = buf.readVarInt();
                order.add(id);
                enabled.put(id, adEnabled);
                times.put(id, time);
            }
            server.execute(() -> handlePisSettings(player, pos, ticker, adsEnabled, order, enabled, times));
        });
        ServerPlayNetworking.registerGlobalReceiver(LINE_GUIDE_SIGN, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int mode = buf.readVarInt();
            final boolean arrowRight = buf.readBoolean();
            final int count = buf.readVarInt();
            final List<top.xiaotang27.trdm.render.TrdmHeaderTextures.Badge> lines = new java.util.ArrayList<>();
            for (int index = 0; index < count; index++) {
                final int color = buf.readInt();
                final String cjk = buf.readUtf(32);
                final String en = buf.readUtf(64);
                lines.add(new top.xiaotang27.trdm.render.TrdmHeaderTextures.Badge(color, cjk, en));
            }
            server.execute(() -> handleLineGuideSign(player, pos, mode, arrowRight, lines));
        });
        ServerPlayNetworking.registerGlobalReceiver(STANDING_INFO_BOARD, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int rev = buf.readVarInt();
            final String json = buf.readUtf(8192);
            server.execute(() -> handleStandingInfoBoard(player, pos, rev, json));
        });
    }

    /** 站外线路导向牌：整份写回方块实体；只校验距离、主手刷子和方块类型，不校验标签内容。 */
    private static void handleLineGuideSign(ServerPlayer player, BlockPos pos, int mode, boolean arrowRight,
                                            List<top.xiaotang27.trdm.render.TrdmHeaderTextures.Badge> lines) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!BlockTrdmPSDControl.isHoldingBrush(player)) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(serverLevel.getBlockEntity(pos)
                instanceof BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign sign)) {
            return;
        }
        sign.setContent(mode, arrowRight, lines);
    }

    /** 按 rev 校验，解析并 sanitize 后整份写回；过期保存直接丢弃。 */
    private static void handleStandingInfoBoard(ServerPlayer player, BlockPos pos, int rev, String json) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > SIGN_MAX_DISTANCE_SQR) {
            return;
        }
        if (!BlockTrdmPSDControl.isHoldingBrush(player)) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(serverLevel.getBlockEntity(pos)
                instanceof BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard board)) {
            return;
        }
        if (rev != board.getRev()) {
            return;
        }
        final top.xiaotang27.trdm.board.SignDocument doc =
                top.xiaotang27.trdm.board.SignDocument.parse(json);
        if (doc == null) {
            return;
        }
        doc.sanitize();
        if (!doc.isWithinSizeLimit()) {
            return;
        }
        board.setDocument(doc.toJsonString());
    }

    private static void handlePisSettings(ServerPlayer player, BlockPos pos, String ticker, boolean adsEnabled,
                                          java.util.List<String> order, java.util.Map<String, Boolean> enabled,
                                          java.util.Map<String, Integer> times) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(serverLevel.getBlockEntity(pos) instanceof BlockTrdmPis.TileEntityTrdmPis pis)) {
            return;
        }
        pis.setTicker(ticker);
        pis.setAdsEnabled(adsEnabled);
        pis.setAds(order, enabled, times);
    }

    private static void handleBigSignOptions(ServerPlayer player, BlockPos pos, boolean zhanStyle, boolean elevator) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        applyToRun(serverLevel, pos, BlockTrdmBigStationSign.FACING,
                member -> {
                    if (serverLevel.getBlockEntity(member)
                            instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign sign) {
                        sign.setOptions(zhanStyle, elevator);
                    }
                });
    }

    private static void handlePsdAppearance(ServerPlayer player, BlockPos pos, int headerStyle, int bandStyle) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        applyToRun(serverLevel, pos, net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING,
                member -> BlockTrdmPSDTop.applyStyles(serverLevel, member, headerStyle, bandStyle));
        player.displayClientMessage(Component.translatable("gui.trdm.psd_style.applied"), true);
    }

    /** 只改被点那一格颜色，方块实体自行标脏并广播。 */
    private static void handlePsdLightColor(ServerPlayer player, BlockPos pos, int rgb) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(serverLevel.getBlockEntity(pos) instanceof PsdLightHolder holder)
                || holder.topLight() != PsdLightKind.COLOR) {
            return;
        }
        // 手动改色固定此灯，并把颜色传播给连通且未手动设色的灯。
        holder.setTopLightColor(rgb);
        PsdLightColors.propagate(serverLevel, pos, rgb);
    }

    private static void handleEndGateOpen(ServerPlayer player, BlockPos pos, int step) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > END_GATE_MAX_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(serverLevel.getBlockState(pos).getBlock()
                instanceof top.xiaotang27.trdm.block.BlockTrdmPSDEndGate)) {
            return;
        }
        top.xiaotang27.trdm.block.BlockTrdmPSDEndGate.setOpenAround(serverLevel, pos, step);
    }

    /** 大站名牌写入出口名；服务端只校验距离与方块实体，不检查出口归属。 */
    private static void handleExitSelection(ServerPlayer player, BlockPos pos, String exitName) {        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)
                || !(player.level().getBlockEntity(pos) instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign)) {
            return;
        }

        final String safe = exitName == null ? "" : exitName.trim();
        // 合并牌共用出口，须逐格写入；仅写点击格时段首仍读旧值。
        applyToRun(serverLevel, pos, BlockTrdmBigStationSign.FACING,
                member -> {
                    if (serverLevel.getBlockEntity(member)
                            instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign memberSign) {
                        memberSign.setExitName(safe);
                    }
                });

        if (safe.isEmpty()) {
            player.displayClientMessage(Component.translatable("gui.trdm.psd_control.cleared"), false);
        } else {
            player.displayClientMessage(Component.translatable("gui.trdm.big_sign.exit_selected", safe), false);
        }
    }

    private static void handleIsolate(ServerPlayer player, BlockPos pos) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level().getBlockEntity(pos) instanceof BlockTrdmPSDControl.TileEntityTrdmPSDControl control)
                || !(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (control.getPlatformId() == 0) {
            player.displayClientMessage(Component.translatable("gui.trdm.psd_control.no_platform"), true);
            return;
        }

        final long platformId = control.getPlatformId();
        final String label = PsdDoorControl.platformLabel(serverLevel, platformId);
        final String platformName = label == null ? String.valueOf(platformId) : label;

            // 开启隔离前先确认站台存在且找得到门。
        if (!control.isIsolated()) {
            final List<BlockPos> doors = PsdDoorControl.findDoors(serverLevel, platformId);
            if (doors == null) {
                player.displayClientMessage(Component.translatable("gui.trdm.psd_control.missing_platform"), true);
                return;
            }
            if (doors.isEmpty()) {
                player.displayClientMessage(Component.translatable("gui.trdm.psd_control.no_doors", platformName), true);
                return;
            }
        }

        final boolean isolated = control.toggleIsolated(serverLevel);
        player.displayClientMessage(Component.translatable(
                isolated ? "gui.trdm.psd_control.isolated_on" : "gui.trdm.psd_control.isolated_off",
                platformName), false);
    }

    private static void handleSelection(ServerPlayer player, BlockPos pos, long platformId) {
        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        final net.minecraft.world.level.block.entity.BlockEntity entity = player.level().getBlockEntity(pos);

        if (entity instanceof BlockTrdmPSDControl.TileEntityTrdmPSDControl control) {
            if (platformId != 0 && !sameStation(serverLevel, pos, platformId, player)) {
                return;
            }
            control.setPlatformId(serverLevel, platformId);
            sendSelectedMessage(player, serverLevel, platformId);
            return;
        }

        if (entity instanceof BlockTrdmPis.TileEntityTrdmPis pis) {
            // PIS 可在站区外，允许选任意现有站台；0 跟随最近站台。
            if (platformId != 0 && !platformExists(serverLevel, platformId)) {
                player.displayClientMessage(Component.translatable("gui.trdm.psd_control.missing_platform"), true);
                return;
            }
            pis.setPlatformId(platformId);
            sendSelectedMessage(player, serverLevel, platformId);
            return;
        }

        if (entity instanceof BlockTrdmStationSign.TileEntityTrdmStationSign) {
            if (platformId != 0 && !sameStation(serverLevel, pos, platformId, player)) {
                return;
            }
            applyToRun(serverLevel, pos, BlockTrdmStationSign.FACING,
                    member -> {
                        if (serverLevel.getBlockEntity(member)
                                instanceof BlockTrdmStationSign.TileEntityTrdmStationSign memberSign) {
                            memberSign.setPlatformId(platformId);
                        }
                    });
            sendSelectedMessage(player, serverLevel, platformId);
        }
    }

    /** 将整段合并牌共用的数据写入段内每一格，保证段首读到新值。 */
    private static void applyToRun(ServerLevel level, BlockPos pos, DirectionProperty property,
                                   java.util.function.Consumer<BlockPos> action) {
        final net.minecraft.world.level.block.state.BlockState state = level.getBlockState(pos);
        final Direction facing = IBlock.getStatePropertySafe(state, property);
        for (final BlockPos member : SignRuns.collect(level, pos, state.getBlock(), property, facing)) {
            action.accept(member);
        }
    }

    /** 只允许选同车站站台；不通过则提示并返回 false。 */
    private static boolean sameStation(ServerLevel serverLevel, BlockPos pos, long platformId, ServerPlayer player) {
        final Station deviceStation = PsdDoorControl.deviceStation(serverLevel, pos);
        final Station platformStation = PsdDoorControl.platformStation(serverLevel, platformId);
        if (StationScope.sameStation(deviceStation, platformStation)) {
            return true;
        }
        player.displayClientMessage(Component.translatable("gui.trdm.psd_control.wrong_station"), false);
        return false;
    }

    private static boolean platformExists(ServerLevel serverLevel, long platformId) {
        final mtr.data.RailwayData railwayData = mtr.data.RailwayData.getInstance(serverLevel);
        return railwayData != null
                && railwayData.platforms.stream().anyMatch(platform -> platform.id == platformId);
    }

    private static void sendSelectedMessage(ServerPlayer player, ServerLevel serverLevel, long platformId) {
        if (platformId == 0) {
            player.displayClientMessage(Component.translatable("gui.trdm.psd_control.cleared"), false);
            return;
        }
        final String label = PsdDoorControl.platformLabel(serverLevel, platformId);
        player.displayClientMessage(Component.translatable("gui.trdm.psd_control.selected",
                label == null ? String.valueOf(platformId) : label), false);
    }
}
