package top.xiaotang27.trdm.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;

/**
 * 隔离带：立在地面上的隔离带柱子 + 红色皮带，按四邻自动在「杆 / 端头 / 中部 / 拐角 / 丁字 / 十字」之间切换。
 * <p>
 * 和盲道 {@link BlockTrdmTactilePaving} 完全同一套思路：四个水平方向各一个布尔量，只根据
 * 「紧贴着的邻格是不是隔离带」重算；具体出哪个模型交给 {@code blockstates/isolation_barrier.json}：
 * <ul>
 *     <li>没有邻格 → 只出杆（一格孤立）</li>
 *     <li>一个邻格 → 端头：杆 + 黑卡座 + 半段皮带，皮带朝邻格</li>
 *     <li>两个正对邻格 → 中部：只画整段皮带，不出杆</li>
 *     <li>两个相邻 / 三个 / 四个邻格 → 拐角 / 丁字 / 十字：格心立杆，皮带按方向接出</li>
 * </ul>
 * 这样一段连续的隔离带就是「杆 隔离带 - 中部 - 中部 - 隔离带 杆」，相邻两格的皮带重叠 0.01 单位，接缝看不出来。
 * <p>
 * 碰撞箱 / 选中框都按整格算：隔离带本来就是用来挡人的，整格挡住最省事，也不会出现
 * 「皮带看得见、人却穿过去」的情况；模型比一格高（杆顶 1.53 m）的部分不参与碰撞。
 * 底座要立在地面上，所以下面必须有完整的上表面，下面被拆掉时整格跟着消失。
 */
public class BlockTrdmIsolationBarrier extends Block {

    /** 这一格的正北 / 正东 / 正南 / 正西是否紧贴着另一段隔离带。 */
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;

    /** 模型比一格高（杆顶 1.53 m），碰撞箱 / 选中框仍按整格算。 */
    private static final VoxelShape SHAPE = Shapes.block();

    public BlockTrdmIsolationBarrier() {
        super(Properties.of()
                .mapColor(MapColor.METAL)
                .strength(0.5F)
                .sound(SoundType.METAL)
                .noOcclusion());
        registerDefaultState(defaultBlockState()
                .setValue(NORTH, false)
                .setValue(EAST, false)
                .setValue(SOUTH, false)
                .setValue(WEST, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(NORTH, EAST, SOUTH, WEST);
    }

    /**
     * 直接按点击位置放：点顶面、点侧面都行，只要目标格下面有完整上表面、能立住底座。
     * 位置就是 {@link BlockPlaceContext#getClickedPos()}（点击面的相邻格），放不下就返回 null。
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        final BlockPos pos = context.getClickedPos();
        final BlockState state = defaultBlockState();
        if (!state.canSurvive(context.getLevel(), pos)) {
            return null;
        }
        return withConnections(state, context.getLevel(), pos);
    }

    /** 底座要立在地面上：下面必须是完整的上表面（完整方块 / 上半台阶），否则不放。 */
    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        final BlockPos below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    /**
     * 任意邻格变动都重算四向连接；脚下没了就整格掉掉。
     * 连接标记只看「邻格是不是隔离带」，所以杆 / 端头 / 中部 / 交汇格的重画由 blockstate 直接选模型，不需要额外逻辑。
     */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (!state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return withConnections(state, level, pos);
    }

    /** 把四个方向的「邻格是不是隔离带」写进状态。 */
    private static BlockState withConnections(BlockState state, BlockGetter level, BlockPos pos) {
        BlockState result = state;
        for (final Direction direction : Direction.Plane.HORIZONTAL) {
            result = result.setValue(connectionProperty(direction),
                    level.getBlockState(pos.relative(direction)).getBlock() instanceof BlockTrdmIsolationBarrier);
        }
        return result;
    }

    private static BooleanProperty connectionProperty(Direction direction) {
        return switch (direction) {
            case NORTH -> NORTH;
            case EAST -> EAST;
            case SOUTH -> SOUTH;
            case WEST -> WEST;
            default -> throw new IllegalArgumentException("Not a horizontal direction: " + direction);
        };
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public Item asItem() {
        return Trdm.ISOLATION_BARRIER_ITEM;
    }
}
