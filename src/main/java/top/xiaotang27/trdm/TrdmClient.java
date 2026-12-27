package top.xiaotang27.trdm;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import top.xiaotang27.trdm.block.BlockTrdmPSDControl;
import top.xiaotang27.trdm.block.BlockTrdmPSDDoor;
import top.xiaotang27.trdm.block.BlockTrdmPSDEndGate;
import top.xiaotang27.trdm.block.BlockTrdmPSDGlass;
import top.xiaotang27.trdm.block.BlockTrdmPSDGlassEnd;
import top.xiaotang27.trdm.block.BlockTrdmPSDTop;
import top.xiaotang27.trdm.block.PsdLightHolder;
import top.xiaotang27.trdm.block.PsdLightKind;
import top.xiaotang27.trdm.client.TrdmControlClient;
import top.xiaotang27.trdm.client.TrdmEndGateDrag;
import top.xiaotang27.trdm.client.TrdmEndGateHud;
import top.xiaotang27.trdm.client.TrdmVersionHud;
import top.xiaotang27.trdm.client.TrdmMtrFonts;
import top.xiaotang27.trdm.render.RenderTrdmPSDDoor;
import top.xiaotang27.trdm.render.RenderTrdmPSDEndGate;
import top.xiaotang27.trdm.render.RenderTrdmPSDExtension;
import top.xiaotang27.trdm.render.RenderTrdmPSDTop;
import top.xiaotang27.trdm.render.RenderTrdmWallLight;
import top.xiaotang27.trdm.render.RenderTrdmBigStationSign;
import top.xiaotang27.trdm.render.RenderTrdmHungBigSign;
import top.xiaotang27.trdm.render.RenderTrdmPis;
import top.xiaotang27.trdm.render.RenderTrdmPis2;
import top.xiaotang27.trdm.render.RenderTrdmLineGuideSign;
import top.xiaotang27.trdm.render.RenderTrdmStationSign;

/** 仅客户端入口；客户端专用类只能在此引用，否则服务端会 ClassNotFound。 */
public class TrdmClient implements ClientModInitializer {

    /** 通用设置界面的延迟打开请求，在 END_CLIENT_TICK 消费。 */
    private static boolean configScreenRequested;

    private static boolean signEditorRequested;
    private static BlockPos signEditorPos;
    private static int pisHousekeepingTicks;

    @Override
    public void onInitializeClient() {
        top.xiaotang27.trdm.client.TicketClientNetwork.register();
        // 站台停车偏移：接收快照并扩展 MTR 站台设置界面。
        top.xiaotang27.trdm.client.StopOffsetClientNetwork.register();
        top.xiaotang27.trdm.client.PlatformStopOffsetUi.register();
        // PIS：补收 MTR 未同步的站台时刻表（屏离站台远时手动选站台）。
        top.xiaotang27.trdm.client.PisScheduleClient.register();

        // /trdm config → 通用设置（ModMenu 也会添加入口）。
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> dispatcher.register(
                        net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("trdm").then(
                                net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("config").executes(context -> {
                                    // 不能直接 setScreen 或 client.execute：命令在 ChatScreen.keyPressed 中同步执行，
                                    // 返回后聊天界面会 setScreen(null)；execute 在渲染线程通常立即执行，同样会被覆盖，故只记请求到 tick 末。
                                    configScreenRequested = true;
                                    return 1;
                                }))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
                                        .literal("sign").executes(context -> {
                                            // 同样只排队，等 END_CLIENT_TICK 消费。
                                            signEditorRequested = true;
                                            signEditorPos = BlockPos.containing(
                                                    context.getSource().getPosition());
                                            final net.minecraft.client.player.LocalPlayer commandPlayer =
                                                    context.getSource().getPlayer();
                                            if (commandPlayer != null) {
                                                final net.minecraft.world.phys.HitResult hit =
                                                        commandPlayer.pick(6.0D, 0.0F, false);
                                                if (hit instanceof net.minecraft.world.phys.BlockHitResult blockHit) {
                                                    signEditorPos = blockHit.getBlockPos();
                                                }
                                            }
                                            return 1;
                                        }))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
                                        .literal("signstats").executes(context -> {
                                            context.getSource().sendFeedback(net.minecraft.network.chat.Component
                                                    .literal("[sign] " + top.xiaotang27.trdm.render.SignTextureBaker
                                                            .stats()));
                                            return 1;
                                        }))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
                                        .literal("pisstats").executes(context -> {
                                            context.getSource().sendFeedback(net.minecraft.network.chat.Component
                                                    .literal("[pis] "
                                                            + top.xiaotang27.trdm.render.TrdmPisTextures.stats()
                                                            + " " + top.xiaotang27.trdm.render.TrdmPisMedia.stats()
                                                            + " " + top.xiaotang27.trdm.render.TrdmPisVideo.stats()));
                                            return 1;
                                        }))));
        // 离开世界时释放动态牌贴图（540×384/张，LRU 上限 64）。
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    top.xiaotang27.trdm.render.SignTextureBaker.invalidateAll();
                    top.xiaotang27.trdm.render.TrdmBigSignContent.invalidate();
                    invalidatePis();
                });

        BlockEntityRendererRegistry.register(Trdm.PSD_DOOR_1_BE, context -> new RenderTrdmPSDDoor<>(null, 0));

        // 通用设置快捷键：默认不绑定，由玩家自行设置。
        final net.minecraft.client.KeyMapping configKey = new net.minecraft.client.KeyMapping(
                "key.trdm.config", -1, "key.categories.trdm");
        net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(configKey);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (configScreenRequested) {
                configScreenRequested = false;
                openConfigScreen(client);
            }
            if (signEditorRequested) {
                signEditorRequested = false;
                openSignEditor(client);
            }
            while (configKey.consumeClick()) {
                openConfigScreen(client);
            }
            TrdmEndGateDrag.tick(client);
            // 票务使用游戏时间时，每 tick 同步一次。
            if (client.level != null) {
                top.xiaotang27.trdm.ticket.TrdmClock.updateGameTime(client.level);
            }
            // PIS：发送排队中的补发时刻表请求（有节流）。
            top.xiaotang27.trdm.client.PisScheduleClient.tick();
            // 将 TRDM 字体灌入 MTR 牌面缓存（初始化与资源重载后）。
            TrdmMtrFonts.tick();
            // PIS：每秒回收无人观看的解码器/废弃屏状态；放 tick 而非渲染中，避免中途释放 GL 贴图。
            if (++pisHousekeepingTicks >= 20) {
                pisHousekeepingTicks = 0;
                top.xiaotang27.trdm.render.TrdmPisVideo.sweep();
                top.xiaotang27.trdm.render.TrdmPisMedia.releaseRetired();
                top.xiaotang27.trdm.render.TrdmPisTextures.maintain();
                top.xiaotang27.trdm.render.RenderTrdmPis.tick();
            }
        });

        // 资源重载后下一 tick 再把字体灌回 MTR 缓存。
        net.fabricmc.fabric.api.resource.ResourceManagerHelper
                .get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES)
                .registerReloadListener(new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
                    @Override
                    public net.minecraft.resources.ResourceLocation getFabricId() {
                        return Trdm.id("mtr_font_sync");
                    }

                    @Override
                    public void onResourceManagerReload(net.minecraft.server.packs.resources.ResourceManager manager) {
                        TrdmMtrFonts.requestSync();
                        // 地面箭头缓存取自烘焙模型四边形，资源重载后需重取。
                        top.xiaotang27.trdm.render.TrdmPlatformArrows.clearCache();
                        // 信息牌贴图目录、缺图判定与源尺寸缓存均作废。
                        top.xiaotang27.trdm.board.SignCanvas.invalidateTextureCache();
                        top.xiaotang27.trdm.client.TextureCatalog.invalidate();
                        top.xiaotang27.trdm.render.TrdmModel.invalidate();
                        top.xiaotang27.trdm.render.SignSurface.invalidate();
                        top.xiaotang27.trdm.render.SignTextureBaker.invalidateAll();
                        top.xiaotang27.trdm.render.TrdmBigSignContent.invalidate();
                        invalidatePis();
                    }
                });

        // 门楣：线路图、站名、方向箭头、站台色带与玻璃装饰带。
        BlockEntityRendererRegistry.register(Trdm.PSD_TOP_BE, context -> new RenderTrdmPSDTop(null));
        // 延伸板顶部灯走 BER，本体仍是静态模型。
        BlockEntityRendererRegistry.register(Trdm.PSD_EXTENSION_BE,
                context -> new RenderTrdmPSDExtension<>(null));
        BlockEntityRendererRegistry.register(Trdm.WALL_LIGHT_BE, context -> new RenderTrdmWallLight(null));

        // 端门：关着用静态玻璃模型，开着由 BER 把整段玻璃旋转 90°。
        BlockEntityRendererRegistry.register(Trdm.PSD_END_GATE_BE, context -> new RenderTrdmPSDEndGate<>(null));

        TrdmEndGateHud.register();
        TrdmVersionHud.register();

        BlockEntityRendererRegistry.register(Trdm.STATION_SIGN_BE, context -> new RenderTrdmStationSign<>());

        // 大站名牌：后缀与无障碍电梯牌由方块实体决定。
        BlockEntityRendererRegistry.register(Trdm.BIG_SIGN_1_BE, context -> new RenderTrdmBigStationSign<>());

        BlockEntityRendererRegistry.register(Trdm.HUNG_SIGN_BE, context -> new RenderTrdmHungBigSign<>());

        BlockEntityRendererRegistry.register(Trdm.PIS_BE, context -> new RenderTrdmPis<>());

        BlockEntityRendererRegistry.register(Trdm.LINE_GUIDE_SIGN_BE,
                context -> new RenderTrdmLineGuideSign<>());

        BlockEntityRendererRegistry.register(Trdm.PIS_2_BE, context -> new RenderTrdmPis2<>());

        // 立式信息牌：外壳 + 动态面板，贴图在 WorldRenderEvents.END 离屏烘焙。
        BlockEntityRendererRegistry.register(Trdm.STANDING_INFO_BOARD_BE,
                context -> new top.xiaotang27.trdm.render.RenderTrdmStandingInfoBoard<>());
        net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents.END.register(
                context -> {
                    top.xiaotang27.trdm.render.SignTextureBaker.bakePending();
                    // PIS 版面/跑马灯贴图在渲染线程上传（后台只烘像素）。
                    top.xiaotang27.trdm.render.TrdmPisTextures.uploadPending();
                });

        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_DOOR_1, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_GLASS_1, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_GLASS_END_1, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_TOP, RenderType.cutout());
        // 端门也是玻璃；漏注册 cutout 会按 solid 绘制，透明像素变成白板。
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_END_GATE, RenderType.cutout());
        // 技术方块（端门门扇模型）也需 cutout，透明处才不变实心白块。
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_END_GATE_MODELS, RenderType.cutout());

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            top.xiaotang27.trdm.render.TrdmHeaderTextures.shutdown();
            invalidatePis();
        });

        // 蹲下+刷子右键屏蔽门 → 外观设置；用 UseBlockCallback 在方块自身 use 前拦截，返回 SUCCESS 后原版不再发给服务端。
        UseBlockCallback.EVENT.register(TrdmClient::onUseBlock);
    }

    /** 作废 PIS 全部动态贴图、解码器与数据缓存（仅渲染线程）。 */
    private static void invalidatePis() {
        top.xiaotang27.trdm.render.RenderTrdmPis.invalidate();
        top.xiaotang27.trdm.render.TrdmPisTextures.invalidateAll();
        top.xiaotang27.trdm.render.TrdmPisMedia.invalidateAll();
        // 内部会调用 TrdmPisVideo.clear() 释放视频贴图。
        top.xiaotang27.trdm.render.TrdmPisAssets.clear();
        top.xiaotang27.trdm.render.TrdmPisData.clear();
        top.xiaotang27.trdm.render.TrdmPisAds.invalidate();
    }

    private static void openConfigScreen(net.minecraft.client.Minecraft client) {
        try {
            client.setScreen(new top.xiaotang27.trdm.client.TrdmConfigScreen(null));
        } catch (Throwable ignored) {
        }
    }

    /** 打开立式信息牌编辑器（仅客户端 tick）：正对信息牌用真实文档，否则退回本地样例。 */
    private static void openSignEditor(net.minecraft.client.Minecraft client) {
        try {
            final BlockPos pos = signEditorPos == null ? BlockPos.ZERO : signEditorPos;
            if (client.level != null && client.level.getBlockEntity(pos)
                    instanceof top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard) {
                top.xiaotang27.trdm.client.TrdmControlClient.openStandingInfoBoard(pos);
                return;
            }
            client.setScreen(new top.xiaotang27.trdm.client.StandingInfoBoardScreen(pos,
                    top.xiaotang27.trdm.board.SignDocument.demo(), 0,
                    (targetPos, rev, json) -> {
                    }));
        } catch (Throwable ignored) {
        }
    }

    private static InteractionResult onUseBlock(Player player, Level world, InteractionHand hand, BlockHitResult hitResult) {
        if (!world.isClientSide) {
            return InteractionResult.PASS;
        }
        final BlockPos pos = hitResult.getBlockPos();
        final Block block = world.getBlockState(pos).getBlock();
        // 可染色顶部灯：不按 Shift、持刷子右键打开颜色设置；须在门楣自身 use 前拦截，否则会被当作「翻箭头」。
        if (hand == InteractionHand.MAIN_HAND && !player.isShiftKeyDown()
                && BlockTrdmPSDControl.isHoldingBrush(player)
                && world.getBlockEntity(pos) instanceof PsdLightHolder holder
                && holder.topLight() == PsdLightKind.COLOR) {
            TrdmControlClient.openPsdLightColor(pos);
            return InteractionResult.SUCCESS;
        }
        // 端门：按下右键先记候选拖动；未拖即松手为开关，向下拖为调开度（见 TrdmEndGateDrag）。
        if (!player.isShiftKeyDown() && hand == InteractionHand.MAIN_HAND
                && block instanceof BlockTrdmPSDEndGate
                && !BlockTrdmPSDControl.isHoldingBrush(player)) {
            TrdmEndGateDrag.begin(pos, world.getBlockState(pos));
            return InteractionResult.SUCCESS;
        }
        if (!player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        final boolean psd = block instanceof BlockTrdmPSDDoor || block instanceof BlockTrdmPSDGlass
                || block instanceof BlockTrdmPSDGlassEnd || block instanceof BlockTrdmPSDTop
                || block instanceof BlockTrdmPSDEndGate;
        if (!psd) {
            return InteractionResult.PASS;
        }
        if (!BlockTrdmPSDControl.isHoldingBrush(player)) {
            return InteractionResult.PASS;
        }
        TrdmControlClient.openPsdAppearance(pos);
        return InteractionResult.SUCCESS;
    }
}
