package top.xiaotang27.trdm.mixin;

import mtr.client.ClientCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.awt.Font;

/** MTR 在 ClientCache 用 AWT 字体 font / fontCjk 画牌面文字且无公开设置接口；渲染前换成 TRDM 字体后须调 ClientData.DATA_CACHE.resetFonts() 清缓存并把动态牌面排入重绘队列，原版指示牌、站名牌、路线图才会按新字体重画。 */
@Mixin(ClientCache.class)
public interface ClientCacheFontAccessor {

    @Accessor("font")
    void trdm$setFont(Font font);

    @Accessor("fontCjk")
    void trdm$setFontCjk(Font font);
}
