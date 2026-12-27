package top.xiaotang27.trdm.block;

import mtr.block.BlockPSDAPGGlassBase;
import mtr.block.IBlock;
import mtr.mappings.BlockEntityMapper;
import mtr.mappings.EntityBlockMapper;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;

/**
 * 屏蔽门端门：沿用普通 PSD 玻璃的 BlockPSDAPGGlassBase（2 格高，状态 half、side、facing），额外加 OPEN；上方门楣是独立的 BlockTrdmPSDTop（不动），只有下面 2 格可动。
 * 刷子右键走 MTR 的 connectGlass（同 BlockPSDAPGGlassBase#use）把左右邻格焊成整段；非刷子右键翻 OPEN，带动本格、上下半格及左右相连的同向格整段旋开。
 * 开着时碰撞箱为空让路，全关时沿用 PSD 玻璃 4px 板；选中框两态都保留玻璃板，否则开门后点不到、关不回来。
 * 关着时 blockstate 指向 MTR 玻璃模型，外观同普通 PSD 玻璃；开着时指向空模型（minecraft:block/air），整段由 RenderTrdmPSDEndGate 绕最外侧竖轴整体摆 90° 绘制——N 格宽的门转开后跨到别的格子，静态模型画不了。
 */
public class BlockTrdmPSDEndGate extends BlockPSDAPGGlassBase implements EntityBlockMapper {

    /** 开度最大档位：0 = 全关，OPEN_STEPS = 全开（每档 6°）。 */
    public static final int OPEN_STEPS = 15;

    /** 开门开度，量化为 0..15 档（0 = 全关，15 = 全开），整段共享同一值。用方块状态而非方块实体浮点，因状态自带同步、无需另建通道；拖动时客户端本地按连续角度显示（见 TrdmEndGateDrag），松手落到最近一档，手感平滑而状态离散。 */
    public static final IntegerProperty OPEN = IntegerProperty.create("open", 0, OPEN_STEPS);

    /** 沿门排横向传播的上限，防死循环。 */
    private static final int MAX_RUN_LENGTH = 256;

    public BlockTrdmPSDEndGate() {
        super();
        registerDefaultState(defaultBlockState().setValue(OPEN, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        // FACING / HALF / SIDE_EXTENDED 来自 MTR 基类，这里只追加 open
        super.createBlockStateDefinition(builder);
        builder.add(OPEN);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        final BlockState state = super.getStateForPlacement(context);
        // 单独立一格按 SINGLE 画（两侧都有灯条）；连成一排后用刷子合并
        return state == null ? null : state.setValue(IBlock.SIDE_EXTENDED, IBlock.EnumSide.SINGLE);
    }

    @Override
    public InteractionResult use(BlockState state, Level world, BlockPos pos, Player player, InteractionHand hand,
                                 BlockHitResult hitResult) {
        // 蹲下 + 刷子：打开屏蔽门外观设置（门楣吊版 / 玻璃装饰线），入口同普通玻璃 / 门扇 / 门楣。
        final InteractionResult appearance = BlockTrdmPSDTop.openAppearanceOnShiftBrush(world, pos, player);
        if (appearance != null) {
            return appearance;
        }
        if (BlockTrdmPSDControl.isHoldingBrush(player)) {
            // 刷子：交给 MTR 的 connectGlass 焊接左右邻格（同普通玻璃）
            return super.use(state, world, pos, player, hand, hitResult);
        }
        // 开合 / 开度由客户端松开右键时发 C2S 包决定：短按 = 全开 / 全关，按住拖动 = 指定开度。服务端此处不处理——原版按住右键每 4 tick 重复触发 use，服务端跟着改会来回跳。
        return InteractionResult.SUCCESS;
    }

    /**
     * 选中框与碰撞箱分开：getShape 沿用 PSD 玻璃那块板（原版取物 ClipContext.Block.OUTLINE 只认它，不能做成空形状，否则开门后点不到、关不回来）；
     * getCollisionShape 只要开了（任意开度，含半开）就返回空形状让路，仅全关（0 档）按玻璃板挡人，按需求半开也须能过人。门扇旋出部分落在别的格子，本格碰撞箱管不到，所以这里永远要么挡、要么空。
     */
    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return isOpen(state) ? Shapes.empty() : super.getShape(state, world, pos, context);
    }

    /** 这一格当前开度档位：0 = 全关，OPEN_STEPS = 全开。 */
    public static int openStep(BlockState state) {
        return IBlock.getStatePropertySafe(state, OPEN);
    }

    /** 是否开着（任意档位 > 0）。 */
    public static boolean isOpen(BlockState state) {
        return openStep(state) > 0;
    }

    /** 点任意一格改开度：本格、上下半格及左右相连的整段一起改；合并后整段共享同一个 OPEN，一起开合。 */
    public static void setOpenAround(Level world, BlockPos pos, int step) {
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmPSDEndGate)) {
            return;
        }
        final int target = Mth.clamp(step, 0, OPEN_STEPS);
        final Direction facing = IBlock.getStatePropertySafe(state, HorizontalDirectionalBlock.FACING);
        final DoubleBlockHalf half = IBlock.getStatePropertySafe(state, IBlock.HALF);
        final BlockPos otherHalf = half == DoubleBlockHalf.UPPER ? pos.below() : pos.above();
        applyOpen(world, pos, target);
        applyOpen(world, otherHalf, target);
        // 上下半格不是同一格，各自沿门排传播
        for (final BlockPos from : new BlockPos[]{pos, otherHalf}) {
            propagateOpen(world, from, facing, facing.getClockWise(), target);
            propagateOpen(world, from, facing, facing.getCounterClockWise(), target);
        }
    }

    /** 只改一格；非端门或已是目标值则跳过。 */
    private static void applyOpen(Level world, BlockPos pos, int step) {
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmPSDEndGate) || openStep(state) == step) {
            return;
        }
        world.setBlockAndUpdate(pos, state.setValue(OPEN, step));
    }

    /** 从 from 沿 direction 逐格改，遇到非同向端门即停。 */
    private static void propagateOpen(Level world, BlockPos from, Direction facing, Direction direction, int step) {
        BlockPos current = from.relative(direction);
        for (int i = 0; i < MAX_RUN_LENGTH; i++) {
            final BlockState state = world.getBlockState(current);
            if (!(state.getBlock() instanceof BlockTrdmPSDEndGate)
                    || IBlock.getStatePropertySafe(state, HorizontalDirectionalBlock.FACING) != facing) {
                return;
            }
            applyOpen(world, current, step);
            current = current.relative(direction);
        }
    }

    @Override
    public BlockEntityMapper createBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityTrdmPSDEndGate(pos, state);
    }

    @Override
    public Item asItem() {
        return Trdm.PSD_END_GATE_ITEM;
    }

    public BlockEntityType<? extends BlockEntityMapper> blockEntityType() {
        return Trdm.PSD_END_GATE_BE;
    }

    public static class TileEntityTrdmPSDEndGate extends BlockEntityMapper {
        public TileEntityTrdmPSDEndGate(BlockPos pos, BlockState state) {
            super(Trdm.PSD_END_GATE_BE, pos, state);
        }
    }
}
