package top.xiaotang27.trdm.client;

import mtr.block.IBlock;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import top.xiaotang27.trdm.block.BlockTrdmBigStationSign;
import top.xiaotang27.trdm.block.BlockTrdmLineGuideSign;
import top.xiaotang27.trdm.block.BlockTrdmPSDTop;
import top.xiaotang27.trdm.block.BlockTrdmPis;
import top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard;
import top.xiaotang27.trdm.block.PsdLightHolder;
import top.xiaotang27.trdm.block.PsdLightKind;
import top.xiaotang27.trdm.block.SignRuns;
import top.xiaotang27.trdm.control.PsdStyles;
import top.xiaotang27.trdm.net.TrdmControlNetwork;
import top.xiaotang27.trdm.render.TrdmHeaderTextures;

import java.util.List;

/** 各设置界面的客户端入口；只能在客户端分支调用，专用服务器不能加载此类。 */
public final class TrdmControlClient {

    public enum SelectMode {
        /** 屏蔽门集控装置（带隔离开关）。 */
        CONTROL_DEVICE,
        /** 站名牌（仅站台列表）。 */
        STATION_SIGN,
        /** PIS 屏幕：选择跟随的站台（仅站台列表）。 */
        PIS
    }

    private TrdmControlClient() {
    }

    /** 方块所属车站：优先取范围内车站，否则回退到最近站台的车站；服务端校验规则相同。 */
    public static mtr.data.Station resolveStation(BlockPos pos) {
        final mtr.data.Station station = top.xiaotang27.trdm.control.StationScope.stationAt(mtr.client.ClientData.STATIONS, pos);
        if (station != null) {
            return station;
        }
        final long closestPlatformId = mtr.data.RailwayData.getClosePlatformId(
                mtr.client.ClientData.PLATFORMS, mtr.client.ClientData.DATA_CACHE, pos);
        return closestPlatformId == 0 ? null
                : top.xiaotang27.trdm.control.StationScope.stationOf(
                        mtr.client.ClientData.DATA_CACHE.platformIdToStation, closestPlatformId);
    }

    public static void openPlatformSelect(BlockPos targetPos, long selectedPlatformId, boolean isolated, SelectMode mode) {
        Minecraft.getInstance().setScreen(new PsdControlScreen(targetPos, selectedPlatformId, isolated, mode));
    }

    public static void openPisPlatformSelect(BlockPos pisPos, long selectedPlatformId, Screen parent) {
        Minecraft.getInstance().setScreen(
                new PsdControlScreen(parent, pisPos, selectedPlatformId, false, SelectMode.PIS));
    }

    public static void openPisSettings(BlockPos targetPos) {
        Minecraft.getInstance().setScreen(new PisSettingsScreen(targetPos));
    }

    public static void openStandingInfoBoard(BlockPos pos) {
        final Level level = Minecraft.getInstance().level;
        if (level == null || !(level.getBlockEntity(pos)
                instanceof BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard board)) {
            return;
        }
        Minecraft.getInstance().setScreen(new StandingInfoBoardScreen(pos, board.getDocument(), board.getRev(),
                TrdmControlClient::sendStandingInfoBoard));
    }

    /** 立式信息牌：回传整份文档；rev 用于拒绝过期保存。 */
    public static void sendStandingInfoBoard(BlockPos pos, int rev, String json) {
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(pos);
        buf.writeVarInt(rev);
        buf.writeUtf(json == null ? "" : json, 8192);
        ClientPlayNetworking.send(TrdmControlNetwork.STANDING_INFO_BOARD, buf);
    }

    /** 站外线路导向牌：刷子右键打开设置界面。 */
    public static void openLineGuideSign(BlockPos pos) {
        final Level level = Minecraft.getInstance().level;
        if (level == null
                || !(level.getBlockEntity(pos) instanceof BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign sign)) {
            return;
        }
        Minecraft.getInstance().setScreen(
                new LineGuideSignScreen(pos, sign.getMode(), sign.isArrowRight(), sign.getLines()));
    }

    /** 站外线路导向牌：先本地修改（同帧生效），再回传整份内容，不等回包。 */
    public static void sendLineGuideSign(BlockPos pos, int mode, boolean arrowRight,
                                         List<TrdmHeaderTextures.Badge> lines) {
        final List<TrdmHeaderTextures.Badge> snapshot = lines == null
                ? List.of() : new java.util.ArrayList<>(lines);
        if (Minecraft.getInstance().level != null
                && Minecraft.getInstance().level.getBlockEntity(pos)
                instanceof BlockTrdmLineGuideSign.TileEntityTrdmLineGuideSign sign) {
            sign.setContent(mode, arrowRight, snapshot);
        }
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(pos);
        buf.writeVarInt(mode);
        buf.writeBoolean(arrowRight);
        buf.writeVarInt(snapshot.size());
        for (final TrdmHeaderTextures.Badge badge : snapshot) {
            // 长度上限须与 TrdmControlNetwork 的 readUtf 一致，超长会被截断
            buf.writeInt(badge.color());
            buf.writeUtf(badge.chineseName() == null ? "" : badge.chineseName(), 32);
            buf.writeUtf(badge.englishName() == null ? "" : badge.englishName(), 64);
        }
        ClientPlayNetworking.send(TrdmControlNetwork.LINE_GUIDE_SIGN, buf);
    }

    /** PIS 屏幕：先本地修改以即时刷新，再回传整份设置。 */
    public static void sendPisSettings(BlockPos targetPos, String ticker, boolean adsEnabled,
                                       java.util.List<String> order, java.util.Map<String, Boolean> enabled,
                                       java.util.Map<String, Integer> times) {
        if (Minecraft.getInstance().level != null
                && Minecraft.getInstance().level.getBlockEntity(targetPos)
                instanceof BlockTrdmPis.TileEntityTrdmPis pis) {
            pis.setTicker(ticker);
            pis.setAdsEnabled(adsEnabled);
            pis.setAds(order, enabled, times);
        }
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(targetPos);
        buf.writeUtf(ticker == null ? "" : ticker, 512);
        buf.writeBoolean(adsEnabled);
        buf.writeVarInt(order.size());
        for (final String id : order) {
            buf.writeUtf(id, 128);
            buf.writeBoolean(!Boolean.FALSE.equals(enabled.get(id)));
            buf.writeVarInt(times.getOrDefault(id, 0));
        }
        ClientPlayNetworking.send(TrdmControlNetwork.PIS_SETTINGS, buf);
    }

    /** 大站名牌：刷子右键打开设置界面（站名后缀、电梯牌、出口）。 */
    public static void openBigSignMenu(BlockPos targetPos, String selectedExit, boolean zhanStyle, boolean elevator) {
        Minecraft.getInstance().setScreen(new TrdmExitSelectScreen(targetPos, selectedExit, zhanStyle, elevator));
    }

    /** 屏蔽门：蹲下 + 刷子右键打开外观设置；样式存在上方门楣方块。 */
    public static void openPsdAppearance(BlockPos clickedPos) {
        final Level level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        final BlockPos headerPos = BlockTrdmPSDTop.findHeaderAbove(level, clickedPos);
        if (headerPos == null) {
            final net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
            if (player != null) {
                player.displayClientMessage(Component.translatable("gui.trdm.psd_style.no_header"), true);
            }
            return;
        }
        int headerStyle = PsdStyles.DEFAULT_HEADER;
        int bandStyle = PsdStyles.DEFAULT_BAND;
        final BlockState headerState = level.getBlockState(headerPos);
        if (headerState.getBlock() instanceof BlockTrdmPSDTop) {
            headerStyle = BlockTrdmPSDTop.headerStyle(headerState);
            bandStyle = BlockTrdmPSDTop.bandStyle(headerState);
        }
        Minecraft.getInstance().setScreen(new PsdAppearanceScreen(headerPos, headerStyle, bandStyle));
    }

    /** 大站名牌：回传选中的出口名（空串表示清除）。 */
    public static void sendExitSelection(BlockPos targetPos, String exitName) {
        final String safe = exitName == null ? "" : exitName;
        // 本地立即改整段出口，不等回包、当帧生效
        for (final BlockPos member : runOf(targetPos)) {
            if (Minecraft.getInstance().level != null
                    && Minecraft.getInstance().level.getBlockEntity(member)
                    instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign sign) {
                sign.setExitName(safe);
            }
        }
        top.xiaotang27.trdm.render.TrdmBigSignContent.invalidate();
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(targetPos);
        buf.writeUtf(safe, 64);
        ClientPlayNetworking.send(TrdmControlNetwork.SELECT_EXIT, buf);
    }

    /** 大站名牌：整段同时修改站名后缀（ZHAN / STATION）与电梯牌。 */
    public static void sendBigSignOptions(BlockPos targetPos, boolean zhanStyle, boolean elevator) {
        for (final BlockPos member : runOf(targetPos)) {
            if (Minecraft.getInstance().level != null
                    && Minecraft.getInstance().level.getBlockEntity(member)
                    instanceof BlockTrdmBigStationSign.TileEntityTrdmBigStationSign sign) {
                sign.setOptions(zhanStyle, elevator);
            }
        }
        top.xiaotang27.trdm.render.TrdmBigSignContent.invalidate();
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(targetPos);
        buf.writeBoolean(zhanStyle);
        buf.writeBoolean(elevator);
        ClientPlayNetworking.send(TrdmControlNetwork.BIG_SIGN_OPTIONS, buf);
    }

    /** 门楣：整排同时修改吊版与玻璃装饰线样式；样式存于方块状态，客户端不预测，等服务端同步。 */
    public static void sendPsdAppearance(BlockPos headerPos, int headerStyle, int bandStyle) {
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(headerPos);
        buf.writeVarInt(headerStyle);
        buf.writeVarInt(bandStyle);
        ClientPlayNetworking.send(TrdmControlNetwork.PSD_APPEARANCE, buf);
    }

    public static void openPsdLightColor(BlockPos pos) {
        final Level level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof PsdLightHolder holder
                && holder.topLight() == PsdLightKind.COLOR) {
            Minecraft.getInstance().setScreen(new PsdLightColorScreen(pos, holder.topLightColor()));
        } else {
            final net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
            if (player != null) {
                player.displayClientMessage(Component.translatable("gui.trdm.psd_light_color.no_light"), true);
            }
        }
    }

    /** 可染色顶部灯：仅改本地实体（拖动取色时逐帧预览），不发包。 */
    public static void applyPsdLightColorLocal(BlockPos pos, int rgb) {
        final Level level = Minecraft.getInstance().level;
        if (level != null && level.getBlockEntity(pos) instanceof PsdLightHolder holder
                && holder.topLight() == PsdLightKind.COLOR) {
            holder.setTopLightColor(rgb);
        }
    }

    /** 可染色顶部灯：先本地修改以同帧生效，再发服务端持久化并广播。 */
    public static void sendPsdLightColor(BlockPos pos, int rgb) {
        applyPsdLightColorLocal(pos, rgb);
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(pos);
        buf.writeInt(rgb & 0xFFFFFF);
        ClientPlayNetworking.send(TrdmControlNetwork.PSD_LIGHT_COLOR, buf);
    }

    public static void sendSelection(BlockPos targetPos, long platformId) {
        // PIS 屏幕：先改本地，避免退回设置界面时仍显示旧站台；服务端随后会同步同值
        if (Minecraft.getInstance().level != null
                && Minecraft.getInstance().level.getBlockEntity(targetPos) instanceof BlockTrdmPis.TileEntityTrdmPis pis) {
            pis.setPlatformId(platformId);
        }
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(targetPos);
        buf.writeLong(platformId);
        ClientPlayNetworking.send(TrdmControlNetwork.SELECT_PLATFORM, buf);
    }

    /** 端门：发送开度档位（0 = 全关）；短按切换 0 / 满档，拖动按档位变化发送。服务端修改方块状态后自动同步回来。 */
    public static void sendEndGateOpen(BlockPos gatePos, int step) {
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(gatePos);
        buf.writeVarInt(step);
        ClientPlayNetworking.send(TrdmControlNetwork.END_GATE_OPEN, buf);
    }

    public static void sendToggleIsolate(BlockPos targetPos) {
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBlockPos(targetPos);
        ClientPlayNetworking.send(TrdmControlNetwork.TOGGLE_ISOLATE, buf);
    }

    /** 这一格所属的合并段（大站名牌 / 门楣）：整段只由段首绘制，共用数据必须整段一起改才会刷新。 */
    private static List<BlockPos> runOf(BlockPos pos) {
        final Level level = Minecraft.getInstance().level;
        if (level == null) {
            return List.of(pos);
        }
        final BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof BlockTrdmBigStationSign || state.getBlock() instanceof BlockTrdmPSDTop) {
            final Direction facing = IBlock.getStatePropertySafe(state, HorizontalDirectionalBlock.FACING);
            return SignRuns.collect(level, pos, state.getBlock(), HorizontalDirectionalBlock.FACING, facing);
        }
        return List.of(pos);
    }
}
