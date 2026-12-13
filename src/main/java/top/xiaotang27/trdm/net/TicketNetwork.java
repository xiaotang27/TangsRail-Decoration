package top.xiaotang27.trdm.net;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.fare.FareConfig;
import top.xiaotang27.trdm.fare.FareJson;
import top.xiaotang27.trdm.server.ServerFareConfig;
import top.xiaotang27.trdm.ticket.TicketPurchase;

/** 票务交易网络包：C2S 请求 + S2C 结果 + 服务端配置同步。 */
public final class TicketNetwork {

    /** C2S：BlockPos + 目的站 id + 票面额 + 数量 + 是否按价格购买。 */
    public static final ResourceLocation BUY_SINGLE = Trdm.id("ticket_buy_single");

    /** C2S：BlockPos + 充值金额（绿宝石）。 */
    public static final ResourceLocation BUY_CARD = Trdm.id("ticket_buy_card");

    /** C2S：BlockPos + 充值金额（绿宝石），要求主手持交通卡。 */
    public static final ResourceLocation TOPUP = Trdm.id("ticket_topup");

    /** C2S：BlockPos + 通票定义 ID + 数量。 */
    public static final ResourceLocation BUY_PASS = Trdm.id("ticket_buy_pass");

    /** C2S：BlockPos（客服终端），按主手车票/交通卡补车费。 */
    public static final ResourceLocation PAY_FARE = Trdm.id("ticket_pay_fare");

    /** C2S：BlockPos + 入闸站 id，补写主手票卡的入站记录。 */
    public static final ResourceLocation RECORD_ENTRY = Trdm.id("ticket_record_entry");

    /** C2S：BlockPos + 出闸站 id，补写主手票卡的出站记录。 */
    public static final ResourceLocation RECORD_EXIT = Trdm.id("ticket_record_exit");

    /** C2S：BlockPos（客服终端），无票补票并领取出站票。 */
    public static final ResourceLocation EXIT_TICKET = Trdm.id("ticket_exit_ticket");

    /** C2S：BlockPos + 政策 ID 列表，客服终端给主手交通卡设置政策。 */
    public static final ResourceLocation SET_CARD_POLICIES = Trdm.id("ticket_card_policies");

    /** C2S：BlockPos + 客服终端模型序号，刷子选择模型后写回方块。 */
    public static final ResourceLocation SET_TERMINAL_MODEL = Trdm.id("ticket_terminal_model");

    /** S2C：成功标志 + 翻译键 + 数值。 */
    public static final ResourceLocation RESULT = Trdm.id("ticket_result");

    /** S2C：配置 JSON + 该玩家能否编辑。 */
    public static final ResourceLocation CONFIG_SYNC = Trdm.id("ticket_config_sync");

    /** C2S：设置页保存的完整配置 JSON。 */
    public static final ResourceLocation CONFIG_UPDATE = Trdm.id("ticket_config_update");

    private TicketNetwork() {
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(BUY_SINGLE, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final long destination = buf.readLong();
            final long faceCents = buf.readLong();
            final int quantity = buf.readVarInt();
            final boolean byPrice = buf.readBoolean();
            final boolean cardPayment = buf.readBoolean();
            server.execute(() -> send(player,
                    TicketPurchase.buySingle(player, pos, destination, faceCents, quantity,
                            byPrice, cardPayment)));
        });
        ServerPlayNetworking.registerGlobalReceiver(BUY_CARD, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int topUp = buf.readVarInt();
            server.execute(() -> send(player, TicketPurchase.buyCard(player, pos, topUp)));
        });
        ServerPlayNetworking.registerGlobalReceiver(TOPUP, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int amount = buf.readVarInt();
            server.execute(() -> send(player, TicketPurchase.topUpCard(player, pos, amount)));
        });
        ServerPlayNetworking.registerGlobalReceiver(BUY_PASS, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final String definitionId = buf.readUtf(64);
            final int quantity = buf.readVarInt();
            final boolean cardPayment = buf.readBoolean();
            server.execute(() -> send(player,
                    TicketPurchase.buyPass(player, pos, definitionId, quantity, cardPayment)));
        });
        ServerPlayNetworking.registerGlobalReceiver(PAY_FARE, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            server.execute(() -> send(player, TicketPurchase.payFare(player, pos)));
        });
        ServerPlayNetworking.registerGlobalReceiver(RECORD_ENTRY, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final long station = buf.readLong();
            server.execute(() -> send(player, TicketPurchase.recordEntry(player, pos, station)));
        });
        ServerPlayNetworking.registerGlobalReceiver(RECORD_EXIT, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final long station = buf.readLong();
            server.execute(() -> send(player, TicketPurchase.recordExit(player, pos, station)));
        });
        ServerPlayNetworking.registerGlobalReceiver(EXIT_TICKET, (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            server.execute(() -> send(player, TicketPurchase.buyExitTicket(player, pos)));
        });
        ServerPlayNetworking.registerGlobalReceiver(SET_CARD_POLICIES,
                (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int count = buf.readVarInt();
            final java.util.List<String> policies = new java.util.ArrayList<>();
            for (int index = 0; index < count; index++) {
                policies.add(buf.readUtf(64));
            }
            server.execute(() -> send(player,
                    TicketPurchase.setCardPolicies(player, pos, policies)));
        });
        ServerPlayNetworking.registerGlobalReceiver(SET_TERMINAL_MODEL,
                (server, player, handler, buf, responseSender) -> {
            final BlockPos pos = buf.readBlockPos();
            final int ordinal = buf.readVarInt();
            server.execute(() -> {
                if (!top.xiaotang27.trdm.block.BlockTrdmPSDControl.isHoldingBrush(player)) {
                    return;
                }
                if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 64.0) {
                    return;
                }
                final net.minecraft.world.level.block.state.BlockState state =
                        player.serverLevel().getBlockState(pos);
                if (!state.is(Trdm.CUSTOMER_SERVICE_TERMINAL)
                        || !(state.getBlock() instanceof top.xiaotang27.trdm.block.BlockCustomerServiceTerminal)) {
                    return;
                }
                final top.xiaotang27.trdm.block.BlockCustomerServiceTerminal.Model[] models =
                        top.xiaotang27.trdm.block.BlockCustomerServiceTerminal.Model.values();
                if (ordinal < 0 || ordinal >= models.length) {
                    return;
                }
                top.xiaotang27.trdm.block.BlockCustomerServiceTerminal.setModel(
                        player.serverLevel(), pos, models[ordinal]);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(CONFIG_UPDATE, (server, player, handler, buf, responseSender) -> {
            final String json = buf.readUtf(1_000_000);
            server.execute(() -> handleConfigUpdate(server, player, json));
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            sendConfig(handler.player);
            // 服务端启用了 TRDM 票务：进服时在聊天栏提醒一次，避免玩家/管理员
            // 以为服务器同时装了别的票务模组时两套设置还能并存。
            if (ServerFareConfig.config().enabled) {
                handler.player.sendSystemMessage(Component.translatable("chat.trdm.ticket.server_enabled"));
            }
        });
    }

    /** 把服务端权威配置发给某个玩家。 */
    public static void sendConfig(ServerPlayer player) {
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeUtf(FareJson.write(ServerFareConfig.config()), 1_000_000);
        buf.writeBoolean(canEdit(player));
        ServerPlayNetworking.send(player, CONFIG_SYNC, buf);
    }

    private static boolean canEdit(ServerPlayer player) {
        if (player.hasPermissions(2)) {
            return true;
        }
        final MinecraftServer server = player.getServer();
        return server != null && server.getSingleplayerProfile() != null
                && server.getSingleplayerProfile().getId().equals(player.getUUID());
    }

    private static void broadcastConfig(MinecraftServer server) {
        for (final ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendConfig(player);
        }
    }

    private static void handleConfigUpdate(MinecraftServer server, ServerPlayer player, String json) {
        if (!canEdit(player)) {
            sendConfig(player);
            return;
        }
        try {
            final FareConfig parsed = FareJson.parse(json);
            ServerFareConfig.replace(parsed);
            broadcastConfig(server);
        } catch (Exception exception) {
            Trdm.LOGGER.error("应用客户端票务配置失败: {}", player.getGameProfile().getName(), exception);
            sendConfig(player);
        }
    }

    public static void send(ServerPlayer player, TicketPurchase.Result result) {
        final FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(result.success());
        buf.writeUtf(result.key(), 200);
        buf.writeLong(result.value());
        ServerPlayNetworking.send(player, RESULT, buf);
    }
}
