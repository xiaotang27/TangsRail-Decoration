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

/**
 * 集控装置的网络包：只有一条 C2S —— 「把这个装置的站台设成 X」。
 * <p>
 */
public final class TrdmControlNetwork {

    /** C2S：BlockPos（装置位置）+ long（站台 id，0 = 清除）。 */
    public static final ResourceLocation SELECT_PLATFORM = Trdm.id("psd_control_select");

    /** C2S：BlockPos（装置位置）—— 切换这个装置的「屏蔽门隔离」。 */
    public static final ResourceLocation TOGGLE_ISOLATE = Trdm.id("psd_control_isolate");

    /** C2S：BlockPos（大站名牌位置）+ String（出口名，空串 = 清除）。 */
    public static final ResourceLocation SELECT_EXIT = Trdm.id("big_station_sign_exit");

    /** C2S：BlockPos（大站名牌位置）+ 是否 ZHAN + 是否无障碍电梯牌。 */
    public static final ResourceLocation BIG_SIGN_OPTIONS = Trdm.id("big_sign_options");

    /** C2S：BlockPos（门楣位置）+ 吊版样式 + 玻璃装饰线样式。 */
    public static final ResourceLocation PSD_APPEARANCE = Trdm.id("psd_appearance");

    /** C2S：BlockPos（门楣 / 延伸板）+ 可染色顶部灯的颜色（0xRRGGBB）。 */
    public static final ResourceLocation PSD_LIGHT_COLOR = Trdm.id("psd_light_color");

    /** C2S：BlockPos（PIS 屏幕）+ 跑马文字 + 广告开关 + 广告覆盖项。 */
    public static final ResourceLocation PIS_SETTINGS = Trdm.id("pis_settings");

    /**
     * C2S：BlockPos（导向牌位置）+ 内容模式 + 箭头方向 + 线路标签列表，整份覆盖。
     * <p>
     * 载荷格式见 PLAN §5.1：{@code writeBlockPos} / {@code writeVarInt(mode)} / {@code writeBoolean} /
     * {@code writeVarInt(count)} / 每项 {@code writeInt(color) + writeUtf(cjk,32) + writeUtf(en,64)}。
     */
    public static final ResourceLocation LINE_GUIDE_SIGN = Trdm.id("line_guide_sign");

    /**
     * C2S：BlockPos（信息牌位置）+ int rev（打开界面时的修订号）+ String 文档 JSON。
     * 服务端按 rev 拒绝过期保存，sanitize 后写方块实体并递增 rev。
     */
    public static final ResourceLocation STANDING_INFO_BOARD = Trdm.id("standing_info_board");

    /**
     * C2S：BlockPos（端门任意一格）+ 开度档位（0 = 全关，{@code BlockTrdmPSDEndGate.OPEN_STEPS} = 全开）。
     * <p>
     * 端门的开合<b>完全由客户端决定</b>：短按右键 = 全开/全关，按住右键向下拖动 = 连续给档位
     * （客户端本地按连续角度显示，见 {@code TrdmEndGateDrag}）。
     * 服务端只做距离和方块类型的最小校验，然后整段一起改。
     */
    public static final ResourceLocation END_GATE_OPEN = Trdm.id("psd_end_gate_open");

    /** 端门允许远程操作的半径（格，平方后比较）。 */
    private static final double END_GATE_MAX_DISTANCE_SQR = 8 * 8;

    /** 配置必须在装置旁边操作（防止改包远程改别人的装置）。 */
    private static final double MAX_SELECT_DISTANCE_SQR = 64 * 64;

    /** 信息牌编辑必须在牌子旁边（8 格），比普通设置更严。 */
    private static final double SIGN_MAX_DISTANCE_SQR = 8 * 8;

    /** 打开 {@code -Dtrdm.debugSign=true} 会把大站名牌的出口选择打到日志里。 */
    private static final boolean DEBUG = Boolean.getBoolean("trdm.debugSign");

    private TrdmControlNetwork() {
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(SELECT_PLATFORM, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final long platformId = buf.readLong();
            // 网络线程不能碰世界，丢回主线程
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

    /**
     * 站外线路导向牌：整份内容写回牌子自己的方块实体。
     * <p>
     * 和 PIS 一样只校验「在附近 + 手里是刷子 + 那格真是导向牌」，不做任何内容合法性判断
     * （线路标签只是颜色 + 中英文文字，乱填也只是画得难看）。
     */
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
        if (DEBUG) {
            Trdm.LOGGER.info("[line guide sign] pos={} mode={} arrowRight={} lines={}", pos, mode, arrowRight,
                    lines.size());
        }
    }

    /** 立式信息牌：整份文档写回方块实体；rev 不一致说明别人改过，直接丢弃这次保存。 */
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
            if (DEBUG) {
                Trdm.LOGGER.info("[sign] 拒绝过期保存 pos={} rev={} current={}", pos, rev, board.getRev());
            }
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
        if (DEBUG) {
            Trdm.LOGGER.info("[sign] 保存 pos={} bytes={}", pos, doc.byteSize());
        }
    }

    /** PIS 屏幕设置：跑马文字 + 广告开关 + 广告覆盖项，写进屏幕自己的方块实体。 */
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
        if (DEBUG) {
            Trdm.LOGGER.info("[pis] pos={} ticker='{}' ads={} entries={}", pos, ticker, adsEnabled, order.size());
        }
    }

    /** 大站名牌：站名后缀（STATION / ZHAN）和无障碍电梯牌，整段一起写。 */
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
        if (DEBUG) {
            Trdm.LOGGER.info("[big sign] pos={} zhan={} elevator={}", pos, zhanStyle, elevator);
        }
    }

    /** 门楣：吊版样式 + 玻璃装饰线样式，整排门楣一起写。 */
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

    /** 可染色顶部灯：只改被点的那一格的颜色；方块实体自己负责标脏 + 广播。 */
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
        // 手动改色：这盏灯固定下来，再把颜色传染给连通的、没手动设过的灯
        holder.setTopLightColor(rgb);
        PsdLightColors.propagate(serverLevel, pos, rgb);
        if (DEBUG) {
            Trdm.LOGGER.info("[psd light] pos={} colour=#{}({})", pos, String.format("%06X", rgb & 0xFFFFFF),
                    rgb & 0xFFFFFF);
        }
    }

    /**
     * 端门：改开度档位（0 = 全关）。只校验「玩家在旁边 + 那格真是端门」，然后整段一起改。
     * 合并后的端门是一扇门，所以点任意一格都是整段动。
     */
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

    /** 大站名牌：选「本车站的出口」，服务端只做长度/归属的最小校验。 */
    private static void handleExitSelection(ServerPlayer player, BlockPos pos, String exitName) {        if (player.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_SELECT_DISTANCE_SQR) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)
                || !(player.level().getBlockEntity(pos) instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign)) {
            return;
        }

        final String safe = exitName == null ? "" : exitName.trim();
        // 一整段合并牌共用同一个出口：只写被点中的那一格的话，段首（唯一真正绘制的那一格）
        // 读到的还是旧值，牌子上不会变，得拆掉一截才“突然”显示出来
        applyToRun(serverLevel, pos, BlockTrdmBigStationSign.FACING,
                member -> {
                    if (serverLevel.getBlockEntity(member)
                            instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign memberSign) {
                        memberSign.setExitName(safe);
                    }
                });

        if (DEBUG) {
            final Station station = PsdDoorControl.deviceStation(serverLevel, pos);
            Trdm.LOGGER.info("[big sign] pos={} exit='{}' station={} exits={}",
                    pos, safe,
                    station == null ? "null" : station.name,
                    station == null ? "?" : station.exits.keySet());
        }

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

        // 开隔离之前先确认这个站台真的找得到门，否则「隔离」了什么也没隔离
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
            // PIS 是纯显示设备，可能放在站区外面（站前广场 / 通道里），所以不限制「只能选本站站台」，
            // 只校验站台还存在；0 = 自动跟随最近的站台。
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
            // 整段牌共用同一个站台，理由同大站名牌
            applyToRun(serverLevel, pos, BlockTrdmStationSign.FACING,
                    member -> {
                        if (serverLevel.getBlockEntity(member)
                                instanceof BlockTrdmStationSign.TileEntityTrdmStationSign memberSign) {
                            memberSign.setPlatformId(platformId);
                        }
                    });
            sendSelectedMessage(player, serverLevel, platformId);
        }
        // 大站名牌不用选站台，它选的是车站出口（见 handleExitSelection）
    }

    /** 把「整段合并牌共用」的数据按段写一遍：段里的每一格都要写，不然段首那格读不到。 */
    private static void applyToRun(ServerLevel level, BlockPos pos, DirectionProperty property,
                                   java.util.function.Consumer<BlockPos> action) {
        final net.minecraft.world.level.block.state.BlockState state = level.getBlockState(pos);
        final Direction facing = IBlock.getStatePropertySafe(state, property);
        for (final BlockPos member : SignRuns.collect(level, pos, state.getBlock(), property, facing)) {
            action.accept(member);
        }
    }

    /** 只允许选「方块所在车站」的站台；不通过时给玩家一条提示并返回 false。 */
    private static boolean sameStation(ServerLevel serverLevel, BlockPos pos, long platformId, ServerPlayer player) {
        final Station deviceStation = PsdDoorControl.deviceStation(serverLevel, pos);
        final Station platformStation = PsdDoorControl.platformStation(serverLevel, platformId);
        if (StationScope.sameStation(deviceStation, platformStation)) {
            return true;
        }
        player.displayClientMessage(Component.translatable("gui.trdm.psd_control.wrong_station"), false);
        return false;
    }

    /** 这个站台在服务端数据里是否还存在（PIS 远离站区时手动选站台用）。 */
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
