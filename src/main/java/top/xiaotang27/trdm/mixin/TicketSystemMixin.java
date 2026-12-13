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
 * 接管 MTR 闸机/检票机的通过判定：TRDM 票务启用时改用 TRDM 车票与交通卡。
 * <p>
 * <b>优先级</b>：{@link Integer#MAX_VALUE} 让这个 HEAD 注入排在其他修改票务系统的模组之后应用，
 * 因而在调用时最先执行。TRDM 票务开启时它会直接取消原方法并给出结果，其他模组的闸机判定
 * （包括同样的 HEAD 注入和 JCM 那类只改 {@code onExit} 的逻辑）都不会再参与；TRDM 票务关闭时
 * 它不取消，原版和其他模组的逻辑照常执行。
 */
@Mixin(value = TicketSystem.class, priority = Integer.MAX_VALUE)
public abstract class TicketSystemMixin {

    @Inject(method = "passThrough", at = @At("HEAD"), cancellable = true, require = 0,
            // 注入阶段也放到最后：HEAD 注入是「插到当前第一条指令之前」，
            // 越晚注入就越靠前执行；配合上面 MAX_VALUE 的 mixin 优先级，
            // 即使别的票务模组用 InjectorOrder.LATE 也抢不到 TRDM 前面。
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
