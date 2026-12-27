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
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;

/**
 * 盲道砖：贴地的一层薄片，无碰撞可踩。四个水平方向各一个布尔量（NORTH / EAST / SOUTH / WEST），放置或邻格变化时只按「相邻是否盲道砖」重算；线 / 点由 blockstates/tactile_paving.json 选模型：两正对邻格 → 线（南北不转、东西 y=90），无邻格、端点、转角、丁字、十字 → 点，故连续段总是两端点中间线、分叉处落点。
 * 贴片只是贴地平面（tactile_paving_dot.json / tactile_paving_line.json，双面绘制），须放在完整方块顶面，下方被拆即消失。
 */
public class BlockTrdmTactilePaving extends Block {

    /** 各方向（北 / 东 / 南 / 西）是否紧贴另一块盲道砖。 */
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;

    /** 选中框高 1/16 格，供鼠标点选；碰撞箱由 noCollission() 置空。 */
    private static final VoxelShape SHAPE = Shapes.box(0.0D, 0.0D, 0.0D, 1.0D, 0.0625D, 1.0D);

    public BlockTrdmTactilePaving() {
        super(Properties.of()
                .mapColor(MapColor.STONE)
                .strength(0.5F)
                .sound(SoundType.STONE)
                .noCollission()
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

    /** 只允许点方块顶面放置（盲道是地面贴片）；放置位置由 getClickedPos() 给出。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getClickedFace() != Direction.UP) {
            return null;
        }
        final BlockPos pos = context.getClickedPos();
        final BlockState state = defaultBlockState();
        if (!state.canSurvive(context.getLevel(), pos)) {
            return null;
        }
        return withConnections(state, context.getLevel(), pos);
    }

    /** 下方必须有完整上表面（完整方块 / 上半台阶）。 */
    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        final BlockPos below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    /** 任意邻格变动都重算四向连接，脚下没了就整块消失；重画只靠连接标记让 blockstate 选模型，无额外逻辑。 */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (!state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return withConnections(state, level, pos);
    }

    /** 把四个方向是否邻接盲道砖写入状态。 */
    private static BlockState withConnections(BlockState state, BlockGetter level, BlockPos pos) {
        BlockState result = state;
        for (final Direction direction : Direction.Plane.HORIZONTAL) {
            result = result.setValue(connectionProperty(direction),
                    level.getBlockState(pos.relative(direction)).getBlock() instanceof BlockTrdmTactilePaving);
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

    /** 无碰撞，但也不让寻路把这一格当障碍绕开（同地毯可踩上）。 */
    @Override
    public boolean isPathfindable(BlockState state, BlockGetter level, BlockPos pos, PathComputationType type) {
        return true;
    }

    @Override
    public Item asItem() {
        return Trdm.TACTILE_PAVING_ITEM;
    }
}
