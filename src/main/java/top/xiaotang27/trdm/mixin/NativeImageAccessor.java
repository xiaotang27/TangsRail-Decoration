package top.xiaotang27.trdm.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 只读暴露 {@link NativeImage} 的原生像素地址。PIS 每帧要写 512×288 像素，公开的 setPixelRGBA 逐像素有格式/边界检查和 JNI 开销；拿到地址后可先在 int[] 换好通道，再 memIntBuffer.put(...) 一次拷入（近似 memcpy）。 */
@Mixin(NativeImage.class)
public interface NativeImageAccessor {

    @Accessor("pixels")
    long trdm$pixels();
}
