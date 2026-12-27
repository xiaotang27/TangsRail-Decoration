package top.xiaotang27.trdm.mixin;

import mtr.data.TicketSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.xiaotang27.trdm.ticket.TicketGateHandler;

/**
 * 接管 MTR 闸机/检票机的通过判定：TRDM 票务启用时改用 TRDM 车票与交通卡并直接取消原方法返回结果，其他模组的闸机逻辑（含同样的 HEAD 注入、JCM 那类只改 onExit 的）均不参与；未启用时不取消，原版与其他模组照常。
 * priority 与注入 order 都取 {@link Integer#MAX_VALUE}：本 HEAD 注入晚于其他票务模组应用、最后注入，因而最先执行；对方用 InjectorOrder.LATE 也抢不到前面。
 */
@Mixin(value = TicketSystem.class, priority = Integer.MAX_VALUE)
public abstract class TicketSystemMixin {

    @Inject(method = "passThrough", at = @At("HEAD"), cancellable = true, require = 0,
            order = Integer.MAX_VALUE)
    private static void trdm$passThrough(Level world, BlockPos pos, Player player, boolean isEntrance,
                                         boolean isExit, SoundEvent entranceSound, SoundEvent concessionarySound,
                                         SoundEvent exitSound, SoundEvent exitConcessionarySound,
                                         SoundEvent failSound, boolean printMessage,
                                         CallbackInfoReturnable<TicketSystem.EnumTicketBarrierOpen> cir) {
        if (!(world instanceof ServerLevel level)) {
            return;
        }
        final TicketSystem.EnumTicketBarrierOpen result =
                TicketGateHandler.handle(level, pos, player, isEntrance, isExit);
        if (result != null) {
            cir.setReturnValue(result);
        }
    }
}
