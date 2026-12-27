package top.xiaotang27.trdm.render;

import net.minecraft.client.renderer.LightTexture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 门楣贴图光照插值回归（纯计算）：方块光与天光分别插值，且切分节点落在各方块中心之间，使相邻格接缝处亮度连续。 */
class RunLightingTest {

    @Test
    void blendsBlockAndSkySeparately() {
        final int dark = LightTexture.pack(15, 0);
        final int bright = LightTexture.pack(0, 15);
        final int middle = RunLighting.blend(dark, bright, 0.5F);

        assertEquals(8, LightTexture.block(middle));
        assertEquals(8, LightTexture.sky(middle));
    }

    @Test
    void sameLightIsReturnedUnchanged() {
        final int light = LightTexture.pack(12, 3);
        assertEquals(light, RunLighting.blend(light, light, 0.37F));
    }

    @Test
    void blendStaysInsideLightRange() {
        final int dark = LightTexture.pack(0, 0);
        final int bright = LightTexture.pack(15, 15);
        for (float t = -1F; t <= 2F; t += 0.05F) {
            final int blended = RunLighting.blend(dark, bright, t);
            assertTrue(LightTexture.block(blended) >= 0 && LightTexture.block(blended) <= 15);
            assertTrue(LightTexture.sky(blended) >= 0 && LightTexture.sky(blended) <= 15);
        }
        assertEquals(bright, RunLighting.blend(dark, bright, 1F));
        assertEquals(dark, RunLighting.blend(dark, bright, 0F));
    }

    @Test
    void splitNodesAreHalfBlockApart() {
        assertEquals(0.5F, RunLighting.nextNode(0F));
        assertEquals(0.5F, RunLighting.nextNode(0.0078125F));
        assertEquals(1F, RunLighting.nextNode(0.5F));
        assertEquals(1F, RunLighting.nextNode(0.75F));
        assertEquals(1.5F, RunLighting.nextNode(1F));
        assertEquals(0F, RunLighting.nextNode(-0.25F));
        assertEquals(-0.5F, RunLighting.nextNode(-1F));
    }

    @Test
    void blockCentreKeepsItsOwnLight() {
        final int[] lights = {
                LightTexture.pack(15, 0), LightTexture.pack(11, 2), LightTexture.pack(7, 4)
        };
        for (int index = 0; index < lights.length; index++) {
            final int origin = index;
            assertEquals(lights[index], RunLighting.sample(0.5F,
                    offset -> lights[origin + offset]));
        }
    }

    @Test
    void adjacentBlocksAgreeOnTheirSharedEdge() {
        // 左格右接缝 local x=1 与右格左接缝 local x=0 都取相邻两格各半（t=0.5），故应相等。
        final int[] lights = {
                LightTexture.pack(15, 0), LightTexture.pack(13, 2),
                LightTexture.pack(9, 5), LightTexture.pack(4, 8)
        };
        for (int left = 0; left + 1 < lights.length; left++) {
            final int leftIndex = left;
            final int rightIndex = left + 1;
            final int fromLeftPanel = RunLighting.sample(1F, offset -> lights[leftIndex + offset]);
            final int fromRightPanel = RunLighting.sample(0F, offset -> lights[rightIndex + offset]);
            assertEquals(fromLeftPanel, fromRightPanel,
                    "第 " + leftIndex + " 格与第 " + rightIndex + " 格的接缝亮度必须一致");
        }
    }
}
