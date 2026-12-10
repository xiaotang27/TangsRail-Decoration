package top.xiaotang27.trdm.mixin;

import mtr.data.SavedRailBase;
import mtr.screen.SavedRailScreenBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 把 MTR 站台设置界面的「当前编辑对象」和左侧标签宽度读出来。
 * <p>
 * TRDM 不改写 {@code PlatformScreen}，而是在 Fabric 的 {@code ScreenEvents} 里往同一个
 * 界面追加控件；从界面外部拿不到这两个 protected 字段，所以开一个只读访问口。
 */
@Mixin(SavedRailScreenBase.class)
public interface SavedRailScreenBaseAccessor {

    @Accessor("savedRailBase")
    SavedRailBase trdm$savedRailBase();

    @Accessor("textWidth")
    int trdm$textWidth();
}
