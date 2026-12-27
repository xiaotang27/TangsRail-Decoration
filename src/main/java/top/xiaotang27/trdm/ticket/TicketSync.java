package top.xiaotang27.trdm.ticket;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/** 改完 NBT 后同步容器给客户端，否则手中票卡的提示与余额要等下次更新。 */
public final class TicketSync {

    private TicketSync() {
    }

    public static void sync(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.inventoryMenu.broadcastChanges();
        }
    }
}
