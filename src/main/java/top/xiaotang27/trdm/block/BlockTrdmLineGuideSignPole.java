package top.xiaotang27.trdm.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;

/**
 * 站外导向牌杆：单独一格的立杆（模型 {@code line_guide_sign_pole.json}，x / z 7.2~8.8、y 0~16 像素），
 * 用来把导向牌抬到 3 米以上、从站外远远就能看到。
 * <p>
 * 和 {@link BlockTrdmPisPole} 一样是纯模型方块：没有方块实体、没有 facing ——
 * 杆子上下一样粗，转不转看起来都一样，多一个朝向属性只会让方块状态无谓地翻 4 倍。
 */
public class BlockTrdmLineGuideSignPole extends Block {

    public BlockTrdmLineGuideSignPole() {
        super(Properties.of().strength(1F).noOcclusion());
    }

    /** 碰撞箱取杆子的近似：模型横截面 7.2~8.8（1.6 像素），取整成 7~9 好算又有手感。 */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return Block.box(7, 0, 7, 9, 16, 9);
    }

    @Override
    public Item asItem() {
        return Trdm.LINE_GUIDE_SIGN_POLE_ITEM;
    }
}
