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
 * 碰撞箱按模型本身的形状拼（底座 / 八角杆 / 每根皮带和它的卡座），不是整格，
 * 所以走路时挡人的位置和画出来的隔离带一致；选中框仍用整格，不然中部只有一条悬空的皮带，鼠标点不到。
 * 光照完全不参与（{@link #getLightBlock} 返回 0、{@link #propagatesSkylightDown} 返回 true、{@code noOcclusion()}），
 * 放在灯下、窗边都不会产生影子或压暗周围方块。
 * 底座要立在地面上，所以下面必须有完整的上表面，下面被拆掉时整格跟着消失。
 */
public class BlockTrdmIsolationBarrier extends Block {

    /** 这一格的正北 / 正东 / 正南 / 正西是否紧贴着另一段隔离带。 */
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;

    // ---- 碰撞箱：按模型的实际形状拼（坐标都是模型单位，16 = 1 格） ----

    /** 八角底座（9 × 9 单位）的包围盒。 */
    private static final VoxelShape BASE = pxBox(3.5, 0.0, 3.5, 12.5, 1.02425, 12.5);
    /** 八角杆：3 单位见方，从底座顶一直立到 20.98 单位（1.31 m）。 */
    private static final VoxelShape SHAFT = pxBox(6.5, 0.5, 6.5, 9.5, 20.97706, 9.5);

    /** 黑卡座：贴在杆四面、皮带高度的小方块（y 17.3–20.3）。 */
    private static final VoxelShape CLAMP_N = pxBox(7.60813, 17.30668, 5.84404, 8.37746, 20.3211, 6.57143);
    private static final VoxelShape CLAMP_S = pxBox(7.60813, 17.30668, 9.42857, 8.37746, 20.3211, 10.15596);
    private static final VoxelShape CLAMP_E = pxBox(9.42857, 17.30668, 7.60813, 10.15596, 20.3211, 8.37746);
    private static final VoxelShape CLAMP_W = pxBox(5.84404, 17.30668, 7.60813, 6.57143, 20.3211, 8.37746);

    /** 红色皮带：端头 / 交汇格是半格（杆心到格边），中部是整格；y 17.77–19.81 = 1.11–1.24 m。 */
    private static final VoxelShape BELT_N = pxBox(7.94364, 17.77307, 0.0, 8.02097, 19.81278, 5.84404);
    private static final VoxelShape BELT_S = pxBox(7.97903, 17.77307, 10.15596, 8.05636, 19.81278, 16.0);
    private static final VoxelShape BELT_E = pxBox(10.15596, 17.77307, 7.94364, 16.0, 19.81278, 8.02097);
    private static final VoxelShape BELT_W = pxBox(0.0, 17.77307, 7.97903, 5.84404, 19.81278, 8.05636);
    private static final VoxelShape BELT_NS = pxBox(7.94364, 17.77307, 0.0, 8.02097, 19.81278, 16.0);
    private static final VoxelShape BELT_EW = pxBox(0.0, 17.77307, 7.94364, 16.0, 19.81278, 8.02097);

    /** 16 种连接状态各自的碰撞箱，按 n=1 / e=2 / s=4 / w=8 编号。 */
    private static final VoxelShape[] SHAPES = new VoxelShape[16];

    static {
        for (int mask = 0; mask < SHAPES.length; mask++) {
            SHAPES[mask] = buildShape((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0, (mask & 8) != 0);
        }
    }

    private static VoxelShape pxBox(double x1, double y1, double z1, double x2, double y2, double z2) {
        return Shapes.box(x1 / 16.0, y1 / 16.0, z1 / 16.0, x2 / 16.0, y2 / 16.0, z2 / 16.0);
    }

    /** 和 blockstates/isolation_barrier.json 选模型的规则一一对应。 */
    private static VoxelShape buildShape(boolean north, boolean east, boolean south, boolean west) {
        final int count = (north ? 1 : 0) + (east ? 1 : 0) + (south ? 1 : 0) + (west ? 1 : 0);
        // 中部：只有皮带，没有杆和底座
        if (count == 2 && north && south) {
            return BELT_NS;
        }
        if (count == 2 && east && west) {
            return BELT_EW;
        }
        // 孤立杆：底座 + 杆 + 正反两块卡座
        VoxelShape shape = Shapes.or(BASE, SHAFT);
        if (count == 0) {
            return Shapes.or(shape, CLAMP_N, CLAMP_S);
        }
        // 端头 / 拐角 / 丁字 / 十字：杆 + 每个连接方向的半段皮带和正面卡座
        if (north) shape = Shapes.or(shape, BELT_N, CLAMP_N);
        if (east) shape = Shapes.or(shape, BELT_E, CLAMP_E);
        if (south) shape = Shapes.or(shape, BELT_S, CLAMP_S);
        if (west) shape = Shapes.or(shape, BELT_W, CLAMP_W);
        // 皮带背面那一侧没有皮带时，模型会补一块背面卡座，碰撞箱跟着补
        if (north && !south) shape = Shapes.or(shape, CLAMP_S);
        if (south && !north) shape = Shapes.or(shape, CLAMP_N);
        if (east && !west) shape = Shapes.or(shape, CLAMP_W);
        if (west && !east) shape = Shapes.or(shape, CLAMP_E);
        return shape;
    }

    private static VoxelShape shapeOf(BlockState state) {
        return SHAPES[(state.getValue(NORTH) ? 1 : 0) | (state.getValue(EAST) ? 2 : 0)
                | (state.getValue(SOUTH) ? 4 : 0) | (state.getValue(WEST) ? 8 : 0)];
    }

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

    /** 碰撞箱跟着模型走（底座 / 杆 / 皮带 / 卡座），不是整格。 */
    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeOf(state);
    }

    /** 选中框仍然用整格：中部那格只有一条悬空的皮带，按模型形状鼠标就点不到了。 */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.block();
    }

    /** 别挡光：模型基本是空气，天光要能照下来。 */
    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    /** 别压暗周围：光照衰减为 0（配合 noOcclusion，附近方块的明暗和没放隔离带时一样）。 */
    @Override
    public int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return 0;
    }

    @Override
    public Item asItem() {
        return Trdm.ISOLATION_BARRIER_ITEM;
    }
}
