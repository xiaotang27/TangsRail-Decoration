package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.platform.NativeImage;
import org.lwjgl.system.MemoryUtil;
import top.xiaotang27.trdm.mixin.NativeImageAccessor;

import java.awt.image.BufferedImage;
import java.nio.IntBuffer;

/**
 * {@link BufferedImage} → {@link NativeImage} 的整块拷贝。
 * <p>
 * 原来的写法是「{@code getRGB} 一次 + 逐像素 {@code setPixelRGBA}」，每块 768×432 的版面
 * 要调 33 万次带边界检查的方法。这里把像素先换好通道放进一个复用的 {@code int[]}，
 * 再整块写进 NativeImage 的原生内存（一次 memcpy），渲染线程上的开销小一个数量级。
 * <p>
 * 通道交换和原来的写法逐位一致：NativeImage RGBA 在小端内存里的 int 是 {@code AABBGGRR}，
 * 所以把 ARGB 的 R/B 换位。
 */
public final class TrdmPisPixels {

    private TrdmPisPixels() {
    }

    /** 新建一张和图片同尺寸的 RGBA NativeImage（调用方负责 {@link NativeImage#close()}）。 */
    public static NativeImage create(BufferedImage source) {
        final NativeImage target = new NativeImage(NativeImage.Format.RGBA,
                source.getWidth(), source.getHeight(), false);
        fill(target, source, null);
        return target;
    }

    /**
     * 把整张图片写进 NativeImage（尺寸必须一致）。
     *
     * @param scratch 复用的像素缓冲；不够大或为 {@code null} 时新建，并作为返回值带回去给下次用
     * @return 这次实际用的像素缓冲（调用方存起来，下一次传回来）
     */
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
            // 理论上不会走到；万一拿不到地址，退回逐像素写入（慢但不会画错）
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    target.setPixelRGBA(x, y, scratch[y * width + x]);
                }
            }
        }
        return scratch;
    }
}
