package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.platform.NativeImage;
import org.lwjgl.system.MemoryUtil;
import top.xiaotang27.trdm.mixin.NativeImageAccessor;

import java.awt.image.BufferedImage;
import java.nio.IntBuffer;

/** 在复用的 {@code int[]} 中换通道后将 {@link BufferedImage} 整块拷贝到 {@link NativeImage}，避免逐像素写入；小端 RGBA 的 int 为 {@code AABBGGRR}，故交换 ARGB 的 R/B。 */
public final class TrdmPisPixels {

    private TrdmPisPixels() {
    }

    /** 新建同尺寸 RGBA NativeImage，调用方负责 {@link NativeImage#close()}。 */
    public static NativeImage create(BufferedImage source) {
        final NativeImage target = new NativeImage(NativeImage.Format.RGBA,
                source.getWidth(), source.getHeight(), false);
        fill(target, source, null);
        return target;
    }

    /** 将整张图写入同尺寸 NativeImage；{@code scratch} 为可复用缓冲，不足或为 {@code null} 时新建并作为返回值交还。 */
    public static int[] fill(NativeImage target, BufferedImage source, int[] scratch) {
        final int width = source.getWidth();
        final int height = source.getHeight();
        if (target.getWidth() != width || target.getHeight() != height) {
            throw new IllegalArgumentException("NativeImage 尺寸 " + target.getWidth() + "x" + target.getHeight()
                    + " 和图片 " + width + "x" + height + " 不一致");
        }
        final int count = width * height;
        if (scratch == null || scratch.length < count) {
            scratch = new int[count];
        }
        source.getRGB(0, 0, width, height, scratch, 0, width);
        for (int index = 0; index < count; index++) {
            final int argb = scratch[index];
            scratch[index] = (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >> 16) & 0xFF);
        }
        final long address = ((NativeImageAccessor) (Object) target).trdm$pixels();
        if (address != 0L) {
            final IntBuffer buffer = MemoryUtil.memIntBuffer(address, count);
            buffer.put(scratch, 0, count);
        } else {
            // 拿不到原生地址时退回逐像素写入（慢但结果一致）。
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    target.setPixelRGBA(x, y, scratch[y * width + x]);
                }
            }
        }
        return scratch;
    }
}
