package top.xiaotang27.trdm.render;

import net.minecraft.client.renderer.LightTexture;

import java.util.function.IntUnaryOperator;

/**
 * 门楣动态贴图的光照插值（纯计算，单独放一份方便单元测试）。
 * <p>
 * 打包后的光照值同时编码方块光与天光（具体位移由 {@link LightTexture} 负责）。
 * 这里只做「相邻两格的方块光 / 天光分别线性插值」——两者必须分开插值，
 * 直接对打包值做整数平均会串位。
 */
final class RunLighting {

    /** 光照节点间隔（格）：本格中心在 local x = 0.5，相邻格中心在 0.5 ± k。 */
    static final float NODE_STEP = 0.5F;

    private RunLighting() {
    }

    static int blend(int packedA, int packedB, float t) {
        if (packedA == packedB) {
            return packedA;
        }
        final float clamped = Math.max(0F, Math.min(1F, t));
        final int blockA = LightTexture.block(packedA);
        final int blockB = LightTexture.block(packedB);
        final int skyA = LightTexture.sky(packedA);
        final int skyB = LightTexture.sky(packedB);
        final int block = Math.round(blockA + (blockB - blockA) * clamped);
        final int sky = Math.round(skyA + (skyB - skyA) * clamped);
        return LightTexture.pack(block, sky);
    }

    /**
     * 取 local x 处的光照：节点 k 位于 local x = 0.5 + k（本格中心 = 0.5），
     * 节点之间线性插值。{@code lightAtOffset} 接收「相对本格的节点下标」（可为负）。
     */
    static int sample(float localX, IntUnaryOperator lightAtOffset) {
        final double offset = localX - 0.5D;
        final int node = (int) Math.floor(offset);
        final float t = (float) (offset - node);
        final int left = lightAtOffset.applyAsInt(node);
        if (t <= 1.0E-4F) {
            return left;
        }
        return blend(left, lightAtOffset.applyAsInt(node + 1), t);
    }

    /** 严格大于 {@code x} 的下一个 0.5 格切分点（用于把贴图四边形切成线性段）。 */
    static float nextNode(float x) {
        return (float) ((Math.floor(x / NODE_STEP) + 1D) * NODE_STEP);
    }
}
