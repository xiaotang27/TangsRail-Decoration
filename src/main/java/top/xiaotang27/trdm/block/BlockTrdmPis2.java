package top.xiaotang27.trdm.block;

import mtr.block.IBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import top.xiaotang27.trdm.Trdm;

/**
 * 乘客咨询显示屏（样式 2）：同 PIS 的动态版面屏，换用外壳模型 rv_pids_sil_1.json——两格宽的双面灯箱（约 2.1 格宽、1.3 格深），故沿「观众右手」方向占两格：放一格自动补右格，拆一格两格同拆。
 * 方块实体直接继承 {@link BlockTrdmPis.TileEntityTrdmPis}，站台选择、跑马灯、广告设置都在父类，TrdmControlNetwork / TrdmControlClient 现有的 instanceof 判断自动覆盖此类型。
 * 外壳与画面均由 RenderTrdmPis2 绘制：屏幕位置、大小取自模型 screen 元素，16:9 铺在该面上，正面 / 背面各一块。
 */
public class BlockTrdmPis2 extends BaseEntityBlock {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public BlockTrdmPis2() {
        super(Properties.of().strength(1F).noOcclusion());
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    /** 外壳交给方块实体渲染器（RenderTrdmPis2 用 TrdmModel.emitModel 绘制）：模型是 Blockbench 通用格式导出（欧拉角 rotation、坐标超出 [-16,32]、零厚度面板），且整牌跨两格、要按 facing 换轴，原版模型渲染器无法处理。 */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    /** 碰撞箱：机身到 12 像素高，只编码单格范围（整牌约 1.3 格深，超出方块的部分不计入）；两格沿横轴拼成两格宽。 */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return Block.box(0, 0, 0, 16, 12, 16);
    }

    /** 放下一格时自动补上右侧另一格（屏幕占两格）。 */
    @Override
    public void setPlacedBy(Level world, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(world, pos, state, placer, stack);
        if (world.isClientSide) {
            return;
        }
        final BlockPos partner = pos.relative(BlockTrdmPis.rightOf(IBlock.getStatePropertySafe(state, FACING)));
        if (world.getBlockState(partner).canBeReplaced()) {
            world.setBlock(partner, state, Block.UPDATE_ALL);
        }
    }

    /** 拆一格时连配对的另一格一起拆掉（只掉一份）。 */
    @Override
    public void playerWillDestroy(Level world, BlockPos pos, BlockState state, Player player) {
        if (!world.isClientSide) {
            final Direction right = BlockTrdmPis.rightOf(IBlock.getStatePropertySafe(state, FACING));
            for (final Direction direction : new Direction[]{right, right.getOpposite()}) {
                final BlockPos partner = pos.relative(direction);
                if (world.getBlockState(partner).getBlock() instanceof BlockTrdmPis2) {
                    world.removeBlock(partner, false);
                }
            }
        }
        super.playerWillDestroy(world, pos, state, player);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityTrdmPis2(pos, state);
    }

    @Override
    public Item asItem() {
        return Trdm.PIS_2_ITEM;
    }

    @Override
    public InteractionResult use(BlockState state, Level world, BlockPos pos, Player player, InteractionHand hand,
                                 BlockHitResult hitResult) {
        // 刷子右键：复用 PIS 设置界面；整屏由左边那格负责渲染，设置写到该格
        if (BlockTrdmPSDControl.isHoldingBrush(player)) {
            final BlockPos target = BlockTrdmPis.renderedPos(world, pos, IBlock.getStatePropertySafe(state, FACING));
            if (world.isClientSide && world.getBlockEntity(target) instanceof TileEntityTrdmPis2) {
                top.xiaotang27.trdm.client.TrdmControlClient.openPisSettings(target);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /** 字段、存读、同步全继承 {@link BlockTrdmPis.TileEntityTrdmPis}，这里只换注册的 BlockEntityType，否则客户端会按 PIS_BE 查找渲染器。 */
    public static class TileEntityTrdmPis2 extends BlockTrdmPis.TileEntityTrdmPis {

        public TileEntityTrdmPis2(BlockPos pos, BlockState state) {
            super(Trdm.PIS_2_BE, pos, state);
        }
    }
}
