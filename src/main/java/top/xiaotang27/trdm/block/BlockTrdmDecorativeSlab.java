package top.xiaotang27.trdm.block;

import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;

/**
 * 装饰半砖（8px）：大理石地板 / 天花板的半格版。继承原版 {@link SlabBlock} 直接获得半砖语义：上下半格放置、叠成整块 type=double、含水 waterlogged，手感同石台阶。
 * 模型套原版 {@code minecraft:block/slab} 与 {@code slab_top} 仅换贴图；整块用整方块自己的模型（见 blockstates/*_slab.json 的 type=double）。工厂方法分石材（大理石）与金属（穿孔吊顶板）。
 */
public class BlockTrdmDecorativeSlab extends SlabBlock {

    private BlockTrdmDecorativeSlab(MapColor mapColor, SoundType sound) {
        super(Properties.of()
                .mapColor(mapColor)
                .strength(1.5F, 6.0F)
                .requiresCorrectToolForDrops()
                .sound(sound));
    }

    /** 大理石半砖：石材质感，镐子采集。 */
    public static BlockTrdmDecorativeSlab stone() {
        return new BlockTrdmDecorativeSlab(MapColor.STONE, SoundType.STONE);
    }

    /** 穿孔吊顶板的半砖：金属质感。 */
    public static BlockTrdmDecorativeSlab metal() {
        return new BlockTrdmDecorativeSlab(MapColor.COLOR_LIGHT_GRAY, SoundType.METAL);
    }
}
