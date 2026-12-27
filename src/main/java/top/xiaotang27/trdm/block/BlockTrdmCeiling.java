package top.xiaotang27.trdm.block;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;

/** 站厅吊顶用的穿孔金属整方块：模型用原版 {@code minecraft:block/cube_all}；贴图 64×64、每 4 像素一个方孔（每格 16×16 孔），四边无缝平铺，底面同样穿孔；金属声、需镐采集。 */
public class BlockTrdmCeiling extends Block {

    public BlockTrdmCeiling() {
        super(Properties.of()
                .mapColor(MapColor.COLOR_LIGHT_GRAY)
                .strength(1.5F, 6.0F)
                .requiresCorrectToolForDrops()
                .sound(SoundType.METAL));
    }
}
