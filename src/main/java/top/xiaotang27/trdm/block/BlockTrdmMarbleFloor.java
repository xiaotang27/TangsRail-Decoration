package top.xiaotang27.trdm.block;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;

/**
 * 大理石地板：站厅 / 站台铺装的石质整方块。无方块状态属性与方块实体，模型用原版 minecraft:block/cube_all，六面同贴图；深灰斑点 marble_floor_1 与米白 marble_floor_2 共用这个类，仅模型贴图路径不同。
 * 强度 / 抗爆 1.5 / 6.0，同石砖；需镐采集（由 mineable/pickaxe 标签归入）。
 */
public class BlockTrdmMarbleFloor extends Block {

    public BlockTrdmMarbleFloor() {
        super(Properties.of()
                .mapColor(MapColor.STONE)
                .strength(1.5F, 6.0F)
                .requiresCorrectToolForDrops()
                .sound(SoundType.STONE));
    }
}
