package top.xiaotang27.trdm.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;

/** 站外导向牌杆：一格立杆（模型 line_guide_sign_pole.json，x/z 7.2~8.8、y 0~16 像素），把导向牌抬到 3 米以上。与 {@link BlockTrdmPisPole} 同为纯模型方块，无方块实体、无 facing：杆上下同粗，加朝向只会让状态翻 4 倍。 */
public class BlockTrdmLineGuideSignPole extends Block {

    public BlockTrdmLineGuideSignPole() {
        super(Properties.of().strength(1F).noOcclusion());
    }

    /** 碰撞箱近似取整：模型截面 7.2~8.8 像素，取 7~9。 */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return Block.box(7, 0, 7, 9, 16, 9);
    }

    @Override
    public Item asItem() {
        return Trdm.LINE_GUIDE_SIGN_POLE_ITEM;
    }
}
