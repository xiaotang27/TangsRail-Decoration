package top.xiaotang27.trdm.mixin;

import mtr.data.SavedRailBase;
import mtr.screen.SavedRailScreenBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 读取 MTR 站台设置界面的当前编辑对象与左侧标签宽度。TRDM 不改写 PlatformScreen，而是用 Fabric ScreenEvents 向同一界面追加控件，从外部取不到这两个 protected 字段。 */
@Mixin(SavedRailScreenBase.class)
public interface SavedRailScreenBaseAccessor {

    @Accessor("savedRailBase")
    SavedRailBase trdm$savedRailBase();

    @Accessor("textWidth")
    int trdm$textWidth();
}
