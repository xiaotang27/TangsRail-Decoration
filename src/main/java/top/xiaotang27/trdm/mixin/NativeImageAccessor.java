package top.xiaotang27.trdm.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 直接拿 {@link NativeImage} 的原生内存地址。
 * <p>
 * PIS 的视频帧每帧要写一次 512×288（约 15 万像素）。用公开的 {@code setPixelRGBA}
 * 逐像素调用，每次都有格式检查 + 边界检查 + JNI 调用；拿到地址后可以先用一整块
 * {@code int[]} 换好通道，再 {@code memIntBuffer.put(...)} 一次拷进去（≈一条 memcpy）。
 * 只读字段，不改变 NativeImage 的行为。
 */
@Mixin(NativeImage.class)
public interface NativeImageAccessor {

    @Accessor("pixels")
    long trdm$pixels();
}
