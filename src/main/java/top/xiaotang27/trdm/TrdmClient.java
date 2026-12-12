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

/**
 * 仅客户端入口。客户端专用类只能在这里引用，否则服务端加载主类时会 ClassNotFound。
 */
public class TrdmClient implements ClientModInitializer {

    /** 打开 {@code -Dtrdm.debugSign=true} 会把「蹲下 + 刷子」的命中情况打进日志。 */
    private static final boolean DEBUG = Boolean.getBoolean("trdm.debugSign");

    /**
     * 「打开通用设置」的请求标记：聊天命令不能当场 {@code setScreen}，见命令注册处的注释。
     * 标记在 {@code END_CLIENT_TICK} 里消费，那时聊天界面已经关掉，不会再被它覆盖。
     */
    private static boolean configScreenRequested;

    /**
     * 「打开立式信息牌编辑器」的请求标记，消费时机同上。
     * M2 阶段方块与网络包还没做，先用命令开一个本地样例文档，方便验界面。
     */
    private static boolean signEditorRequested;
    private static BlockPos signEditorPos;
    /** PIS 每秒一次的清理节拍（视频解码器 / 拆掉的屏的状态）。 */
    private static int pisHousekeepingTicks;

    @Override
    public void onInitializeClient() {
        // 票务交易结果接收
        top.xiaotang27.trdm.client.TicketClientNetwork.register();
        // 站台停车位置偏移：接收服务端快照 + 往 MTR 站台设置界面追加控件
        top.xiaotang27.trdm.client.StopOffsetClientNetwork.register();
        top.xiaotang27.trdm.client.PlatformStopOffsetUi.register();
        // PIS：MTR 没同步过来的站台时刻表（屏离站台较远时手动选站台用）
        top.xiaotang27.trdm.client.PisScheduleClient.register();
        // 门扇：TRD 自己的渲染器（RenderTrdmPSDDoor）

        // /trdm config → 通用设置界面（客户端命令，装了 ModMenu 时也会多一个入口）
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> dispatcher.register(
                        net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("trdm").then(
                                net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal("config").executes(context -> {
                                    top.xiaotang27.trdm.Trdm.LOGGER.info("[config-screen] 命令触发");
                                    // 这里绝对不能直接 setScreen，也不能用 client.execute：
                                    // 客户端命令是 ChatScreen.keyPressed 里同步执行的，执行完 ChatScreen 还会
                                    // setScreen(null) 把刚打开的界面关掉；而 Minecraft#execute 在渲染线程上
                                    // （非任务重入时）是立即执行，所以照样会被关掉——原来的 bug 就在这里。
                                    // 只记下请求，等本 tick 末尾聊天界面关掉后再开。
                                    configScreenRequested = true;
                                    return 1;
                                }))
                                // /trdm sign → 立式信息牌文本编辑器（M2 骨架，暂用本地样例文档）
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
                                        .literal("sign").executes(context -> {
                                            // 同样不能当场 setScreen：命令在 ChatScreen.keyPressed 里
                                            // 同步执行，执行完聊天界面会 setScreen(null) 把刚开的界面
                                            // 关掉，所以只排队，等 END_CLIENT_TICK 消费。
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
                                            Trdm.LOGGER.info("[sign-editor] 命令触发 @ {}", signEditorPos);
                                            return 1;
                                        }))
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
                                        .literal("signstats").executes(context -> {
                                            context.getSource().sendFeedback(net.minecraft.network.chat.Component
                                                    .literal("[sign] " + top.xiaotang27.trdm.render.SignTextureBaker
                                                            .stats()));
                                            return 1;
                                        }))
                                // /trdm pisstats → PIS 版面 / 跑马灯 / 视频贴图的缓存情况
                                .then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
                                        .literal("pisstats").executes(context -> {
                                            context.getSource().sendFeedback(net.minecraft.network.chat.Component
                                                    .literal("[pis] "
                                                            + top.xiaotang27.trdm.render.TrdmPisTextures.stats()
                                                            + " " + top.xiaotang27.trdm.render.TrdmPisMedia.stats()
                                                            + " " + top.xiaotang27.trdm.render.TrdmPisVideo.stats()));
                                            return 1;
                                        }))));
        // 离开世界时释放动态牌贴图（每张 540×384，LRU 上限 64 份唯一内容）
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    top.xiaotang27.trdm.render.SignTextureBaker.invalidateAll();
                    top.xiaotang27.trdm.render.TrdmBigSignContent.invalidate();
                    invalidatePis();
                });

        BlockEntityRendererRegistry.register(Trdm.PSD_DOOR_1_BE, context -> new RenderTrdmPSDDoor<>(null, 0));

        // 通用设置快捷键：默认不绑定按键，玩家在「选项-控制-按键绑定」里自己设一个；单人存档也能用
        final net.minecraft.client.KeyMapping configKey = new net.minecraft.client.KeyMapping(
                "key.trdm.config", -1, "key.categories.trdm");
        net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(configKey);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // 命令只负责排队，这里才是真正开界面：此时 ChatScreen 已经 setScreen(null) 过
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
            // 端门「按住右键拖动调开度」的状态机
            TrdmEndGateDrag.tick(client);
            // 票务系统若使用游戏内时间，每 tick 同步一次
            if (client.level != null) {
                top.xiaotang27.trdm.ticket.TrdmClock.updateGameTime(client.level);
            }
            // PIS：把排队中的「补发时刻表」请求发出去（内部有节流）
            top.xiaotang27.trdm.client.PisScheduleClient.tick();
            // 把 TRDM 字体灌进 MTR 的牌面缓存（MTR 初始化好 / 资源重载之后各来一次）
            TrdmMtrFonts.tick();
            // PIS：每秒清一次没人看的视频解码器 / 拆掉的屏的缓存状态。
            // 放在 tick（而不是世界渲染里）是为了不在渲染中途释放 GL 贴图。
            if (++pisHousekeepingTicks >= 20) {
                pisHousekeepingTicks = 0;
                top.xiaotang27.trdm.render.TrdmPisVideo.sweep();
                top.xiaotang27.trdm.render.TrdmPisMedia.releaseRetired();
                top.xiaotang27.trdm.render.TrdmPisTextures.maintain();
                top.xiaotang27.trdm.render.RenderTrdmPis.tick();
            }
        });

        // 资源重载（F3+T、换资源包）之后，等下一 tick 再把字体灌回 MTR 的缓存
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
                        // 站台门地面箭头缓存的是烘焙模型里的四边形，换资源包后要重新取
                        top.xiaotang27.trdm.render.TrdmPlatformArrows.clearCache();
                        // 信息牌：贴图目录、缺图判定、源尺寸都按旧包缓存，重载后一律作废
                        top.xiaotang27.trdm.board.SignCanvas.invalidateTextureCache();
                        top.xiaotang27.trdm.client.TextureCatalog.invalidate();
                        top.xiaotang27.trdm.render.TrdmModel.invalidate();
                        top.xiaotang27.trdm.render.SignSurface.invalidate();
                        top.xiaotang27.trdm.render.SignTextureBaker.invalidateAll();
                        top.xiaotang27.trdm.render.TrdmBigSignContent.invalidate();
                        // PIS：版面 / 跑马灯 / 广告图都按旧资源包缓存过，重载后全部作废
                        invalidatePis();
                    }
                });

        // 门楣：线路图 / 站名 / 方向箭头 / 站台色带 + 玻璃上的装饰带
        BlockEntityRendererRegistry.register(Trdm.PSD_TOP_BE, context -> new RenderTrdmPSDTop(null));
        // 延伸板上的顶部灯（延伸板本体仍是静态模型，灯走 BER）
        BlockEntityRendererRegistry.register(Trdm.PSD_EXTENSION_BE,
                context -> new RenderTrdmPSDExtension<>(null));
        // 独立放置的墙上的荧光灯管
        BlockEntityRendererRegistry.register(Trdm.WALL_LIGHT_BE, context -> new RenderTrdmWallLight(null));

        // 端门：关着走静态玻璃模型，开着由这个渲染器把「整段」玻璃当一扇大门摆开 90°
        BlockEntityRendererRegistry.register(Trdm.PSD_END_GATE_BE, context -> new RenderTrdmPSDEndGate<>(null));

        // 端门拖动时屏幕右侧的开度指示条（屏幕空间 UI）
        TrdmEndGateHud.register();
        TrdmVersionHud.register();

        // 站名牌：本站 + 下一站 + 线路色带
        BlockEntityRendererRegistry.register(Trdm.STATION_SIGN_BE, context -> new RenderTrdmStationSign<>());

        // 大站名牌：深灰横牌（后缀和无障碍电梯牌由方块实体决定）
        BlockEntityRendererRegistry.register(Trdm.BIG_SIGN_1_BE, context -> new RenderTrdmBigStationSign<>());

        // 悬挂式站外站名牌：同一个内容，吊在天花板下、单面有字、自发光
        BlockEntityRendererRegistry.register(Trdm.HUNG_SIGN_BE, context -> new RenderTrdmHungBigSign<>());

        // PIS 乘客信息屏：16:9，实时到站数据 + 连续滚动的跑马灯
        BlockEntityRendererRegistry.register(Trdm.PIS_BE, context -> new RenderTrdmPis<>());

        // 站外线路导向牌：模型 + 灯箱版面（箭头 / 地铁标志 / 线路标签）
        BlockEntityRendererRegistry.register(Trdm.LINE_GUIDE_SIGN_BE,
                context -> new RenderTrdmLineGuideSign<>());

        // 乘客咨询显示屏（样式 2）：复用 PIS 的版面管线，模型换成背靠背双面
        BlockEntityRendererRegistry.register(Trdm.PIS_2_BE, context -> new RenderTrdmPis2<>());

        // 立式信息牌：外壳 + dttt 动态面板；贴图在 WorldRenderEvents.END 里离屏烘焙
        BlockEntityRendererRegistry.register(Trdm.STANDING_INFO_BOARD_BE,
                context -> new top.xiaotang27.trdm.render.RenderTrdmStandingInfoBoard<>());
        net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents.END.register(
                context -> {
                    top.xiaotang27.trdm.render.SignTextureBaker.bakePending();
                    // PIS 的版面 / 跑马灯贴图在渲染线程注册（后台只烘像素）
                    top.xiaotang27.trdm.render.TrdmPisTextures.uploadPending();
                });

        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_DOOR_1, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_GLASS_1, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_GLASS_END_1, RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_TOP, RenderType.cutout());
        // 端门也是玻璃：漏了这条会按 solid 画，透明像素变成白板
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_END_GATE, RenderType.cutout());
        // 技术方块（端门门扇模型）也按玻璃层画，透明处才不会变成实心白块
        BlockRenderLayerMap.INSTANCE.putBlock(Trdm.PSD_END_GATE_MODELS, RenderType.cutout());

        // 「蹲下 + 刷子右键屏蔽门」→ 外观设置。
        // 走 UseBlockCallback 而不是只挂在方块的 use 上：这个回调在「方块自己的 use」之前触发，
        // 门被刷子/其他逻辑先吃掉的情况也能拦到；返回 SUCCESS 后原版不会再把这个交互发给服务端，
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            top.xiaotang27.trdm.render.TrdmHeaderTextures.shutdown();
            invalidatePis();
        });

        UseBlockCallback.EVENT.register(TrdmClient::onUseBlock);
    }

    /** PIS 的全部动态贴图 / 解码器 / 数据缓存作废（渲染线程调用）。 */
    private static void invalidatePis() {
        top.xiaotang27.trdm.render.RenderTrdmPis.invalidate();
        top.xiaotang27.trdm.render.TrdmPisTextures.invalidateAll();
        top.xiaotang27.trdm.render.TrdmPisMedia.invalidateAll();
        // 里面会顺带 TrdmPisVideo.clear()（释放视频贴图）
        top.xiaotang27.trdm.render.TrdmPisAssets.clear();
        top.xiaotang27.trdm.render.TrdmPisData.clear();
        top.xiaotang27.trdm.render.TrdmPisAds.invalidate();
    }

    /** 真正把通用设置界面推到最前面（只在客户端 tick 里调用）。 */
    private static void openConfigScreen(net.minecraft.client.Minecraft client) {
        try {
            client.setScreen(new top.xiaotang27.trdm.client.TrdmConfigScreen(null));
            Trdm.LOGGER.info("[config-screen] 已打开界面，当前界面: {}，画布 {}x{}", client.screen,
                    client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight());
        } catch (Throwable e) {
            Trdm.LOGGER.error("[config-screen] 打开界面失败", e);
        }
    }

    /**
     * 打开立式信息牌编辑器（只在客户端 tick 里调用）。
     * M2 阶段方块与网络包还没做：文档取本地样例，保存回调只写日志，
     * 等 M1 的方块 / TileEntity / C2S 包就位后换成真实的读写与下发。
     */
    private static void openSignEditor(net.minecraft.client.Minecraft client) {
        try {
            final BlockPos pos = signEditorPos == null ? BlockPos.ZERO : signEditorPos;
            // 正对着的方块就是信息牌 → 打开真实文档；否则退回本地样例文档（纯界面调试用）
            if (client.level != null && client.level.getBlockEntity(pos)
                    instanceof top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard) {
                top.xiaotang27.trdm.client.TrdmControlClient.openStandingInfoBoard(pos);
                Trdm.LOGGER.info("[sign-editor] 已打开真实信息牌 @ {}", pos);
                return;
            }
            client.setScreen(new top.xiaotang27.trdm.client.StandingInfoBoardScreen(pos,
                    top.xiaotang27.trdm.board.SignDocument.demo(), 0,
                    (targetPos, rev, json) -> Trdm.LOGGER.info("[sign-editor] 样例保存 @ {} rev={} {} 字节",
                            targetPos, rev, json.length())));
            Trdm.LOGGER.info("[sign-editor] 已打开样例界面 @ {}", pos);
        } catch (Throwable e) {
            Trdm.LOGGER.error("[sign-editor] 打开界面失败", e);
        }
    }

    private static InteractionResult onUseBlock(Player player, Level world, InteractionHand hand, BlockHitResult hitResult) {
        if (!world.isClientSide) {
            return InteractionResult.PASS;
        }
        final BlockPos pos = hitResult.getBlockPos();
        final Block block = world.getBlockState(pos).getBlock();
        // 可染色顶部灯：不按 Shift、手持刷子右键 → 打开「设置颜色」。
        // 放在门楣自己的 use 之前拦下来，否则门楣会先把这次右键当成「翻箭头」吃掉。
        if (hand == InteractionHand.MAIN_HAND && !player.isShiftKeyDown()
                && BlockTrdmPSDControl.isHoldingBrush(player)
                && world.getBlockEntity(pos) instanceof PsdLightHolder holder
                && holder.topLight() == PsdLightKind.COLOR) {
            TrdmControlClient.openPsdLightColor(pos);
            return InteractionResult.SUCCESS;
        }
        // 端门：右键按下先记一次「候选拖动」——
        // 没拖动就松手 = 短按（开/关），按住向下拖 = 调开度（状态机见 TrdmEndGateDrag）。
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
        if (DEBUG) {
            Trdm.LOGGER.info("[psd appearance] sneak + {} on {} ({})", player.getMainHandItem(), pos,
                    block.getClass().getSimpleName());
        }
        if (!BlockTrdmPSDControl.isHoldingBrush(player)) {
            return InteractionResult.PASS;
        }
        if (DEBUG) {
            Trdm.LOGGER.info("[psd appearance] opening appearance screen for {}", pos);
        }
        TrdmControlClient.openPsdAppearance(pos);
        return InteractionResult.SUCCESS;
    }
}
