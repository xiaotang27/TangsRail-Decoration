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
 * 乘客咨询显示屏（样式 2）：和 PIS 一样是动态版面屏，但换成另一套外壳模型。
 * <p>
 * 和 {@link BlockTrdmPis} 的区别只有两点，其余全部复用：
 * <ul>
 *   <li><b>只占一格</b>：不再自动放配对格，拆的时候也不用管邻居；</li>
 *   <li>方块实体直接继承 {@link BlockTrdmPis.TileEntityTrdmPis}：站台选择、跑马灯、广告设置
 *       全在父类里，{@code TrdmControlNetwork} / {@code TrdmControlClient} 里现成的
 *       {@code instanceof BlockTrdmPis.TileEntityTrdmPis} 判断自动覆盖这个新类型。</li>
 * </ul>
 * 模型和版面由 {@code RenderTrdmPis2} 画（和 JCM 一样是单面一块画面）。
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

    /** 配对格在本方块的哪一侧：观众背后的那一格（朝向相同，模型本身跨两格）。 */
    public static Direction backOf(Direction facing) {
        return facing.getOpposite();
    }

    /**
     * 模型 {@code rv_pids_sil_1.json} 的 z 从 −7 一直跨到 32 像素 = <b>两格深</b>
     * （前半组的屏幕面板在 z=10，后半组在 z=32），所以放一格要补上背后那格，
     * 两格的朝向相同 —— 模型由前面那一格一次画完。
     */
    @Override
    public void setPlacedBy(Level world, BlockPos pos, BlockState state, @Nullable LivingEntity placer,
                            ItemStack stack) {
        super.setPlacedBy(world, pos, state, placer, stack);
        if (world.isClientSide) {
            return;
        }
        final BlockPos partner = pos.relative(backOf(IBlock.getStatePropertySafe(state, FACING)));
        if (world.getBlockState(partner).canBeReplaced()) {
            world.setBlock(partner, state, Block.UPDATE_ALL);
        }
    }

    /** 拆一格就把背后那格一起拆掉（只掉一份）。 */
    @Override
    public void playerWillDestroy(Level world, BlockPos pos, BlockState state, Player player) {
        if (!world.isClientSide) {
            final BlockPos partner = pos.relative(backOf(IBlock.getStatePropertySafe(state, FACING)));
            if (world.getBlockState(partner).getBlock() instanceof BlockTrdmPis2) {
                world.removeBlock(partner, false);
            }
        }
        super.playerWillDestroy(world, pos, state, player);
    }

    /**
     * 外壳交给**原版模型渲染器**（和 JCM 的 {@code RVPIDSSIL1Block} 一样）：
     * 这里返回 {@code MODEL}，外壳朝向由方块状态 {@code facing → y} 决定，
     * 方块实体渲染器只负责把动态画面铺到正面 —— 和 JCM 的
     * {@code RVPIDSSILRenderer.renderPIDS} 分工完全相同。
     */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    /**
     * 碰撞箱：整格宽、9 像素高（模型 Main 那一块 + 斜翼的下沿）。
     * JCM 的样式 2 用的是 {@code (0, -2, 0, 16, 9, 16)}，负 Y 的碰撞箱在这里不合法，所以从 0 起算。
     */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return IBlock.getVoxelShapeByDirection(0, 0, 0, 16, 9, 16, IBlock.getStatePropertySafe(state, FACING));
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
        // 刷子右键 → 复用 PIS 的设置界面（这块屏只有一格，直接就是被点中的那格）
        if (BlockTrdmPSDControl.isHoldingBrush(player)) {
            if (world.isClientSide && world.getBlockEntity(pos) instanceof TileEntityTrdmPis2) {
                top.xiaotang27.trdm.client.TrdmControlClient.openPisSettings(pos);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /**
     * 方块实体：字段 / 存读 / 同步全部继承 {@link BlockTrdmPis.TileEntityTrdmPis}，
     * 这里只换掉注册的 BlockEntityType（不换的话客户端会按 PIS_BE 去查渲染器）。
     */
    public static class TileEntityTrdmPis2 extends BlockTrdmPis.TileEntityTrdmPis {

        public TileEntityTrdmPis2(BlockPos pos, BlockState state) {
            super(Trdm.PIS_2_BE, pos, state);
        }
    }
}
