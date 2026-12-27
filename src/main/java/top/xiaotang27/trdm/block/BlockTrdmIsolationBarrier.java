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
 * 隔离带：地面立柱 + 红色皮带，按四邻在杆 / 端头 / 中部 / 拐角 / 丁字 / 十字间切换。与盲道 {@link BlockTrdmTactilePaving} 同思路：四个方向各一布尔量，只看紧邻是否隔离带；模型由 blockstates/isolation_barrier.json 选：无邻格 → 仅杆；一邻格 → 端头（杆 + 黑卡座 + 朝邻格的半段皮带）；两正对邻格 → 中部仅整段皮带、无杆；两相邻 / 三 / 四邻格 → 拐角 / 丁字 / 十字，格心立杆、皮带按向接出。相邻两格皮带重叠 0.01 单位，看不出接缝。
 * 碰撞箱按模型实际形状（底座 / 八角杆 / 每根皮带与卡座）拼，不是整格，挡人位置与外观一致；选中框仍用整格，否则中部只有悬空皮带、鼠标点不到。
 * 不参与光照（getLightBlock 返回 0、propagatesSkylightDown 返回 true，配合 noOcclusion），不会投影或压暗周围。底座须立在地面上，下方被拆则整格消失。
 */
public class BlockTrdmIsolationBarrier extends Block {

    /** 各方向（北 / 东 / 南 / 西）是否紧贴另一段隔离带。 */
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;

    // 碰撞箱：按模型实际形状拼（模型单位，16 = 1 格）

    /** 八角底座（9 × 9 单位）的包围盒。 */
    private static final VoxelShape BASE = pxBox(3.5, 0.0, 3.5, 12.5, 1.02425, 12.5);
    /** 八角杆：3 单位见方，自底座顶立到 20.98 单位（1.31 m）。 */
    private static final VoxelShape SHAFT = pxBox(6.5, 0.5, 6.5, 9.5, 20.97706, 9.5);

    /** 黑卡座：贴在杆四面、皮带高度的小块（y 17.3–20.3）。 */
    private static final VoxelShape CLAMP_N = pxBox(7.60813, 17.30668, 5.84404, 8.37746, 20.3211, 6.57143);
    private static final VoxelShape CLAMP_S = pxBox(7.60813, 17.30668, 9.42857, 8.37746, 20.3211, 10.15596);
    private static final VoxelShape CLAMP_E = pxBox(9.42857, 17.30668, 7.60813, 10.15596, 20.3211, 8.37746);
    private static final VoxelShape CLAMP_W = pxBox(5.84404, 17.30668, 7.60813, 6.57143, 20.3211, 8.37746);

    /** 红色皮带：端头 / 交汇格为半格（杆心到格边），中部为整格；y 17.77–19.81 = 1.11–1.24 m。 */
    private static final VoxelShape BELT_N = pxBox(7.94364, 17.77307, 0.0, 8.02097, 19.81278, 5.84404);
    private static final VoxelShape BELT_S = pxBox(7.97903, 17.77307, 10.15596, 8.05636, 19.81278, 16.0);
    private static final VoxelShape BELT_E = pxBox(10.15596, 17.77307, 7.94364, 16.0, 19.81278, 8.02097);
    private static final VoxelShape BELT_W = pxBox(0.0, 17.77307, 7.97903, 5.84404, 19.81278, 8.05636);
    private static final VoxelShape BELT_NS = pxBox(7.94364, 17.77307, 0.0, 8.02097, 19.81278, 16.0);
    private static final VoxelShape BELT_EW = pxBox(0.0, 17.77307, 7.94364, 16.0, 19.81278, 8.02097);

    /** 16 种连接状态的碰撞箱，按 n=1 / e=2 / s=4 / w=8 编码。 */
    private static final VoxelShape[] SHAPES = new VoxelShape[16];

    static {
        for (int mask = 0; mask < SHAPES.length; mask++) {
            SHAPES[mask] = buildShape((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0, (mask & 8) != 0);
        }
    }

    private static VoxelShape pxBox(double x1, double y1, double z1, double x2, double y2, double z2) {
        return Shapes.box(x1 / 16.0, y1 / 16.0, z1 / 16.0, x2 / 16.0, y2 / 16.0, z2 / 16.0);
    }

    /** 与 blockstates/isolation_barrier.json 的选型规则一一对应。 */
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
        // 端头 / 拐角 / 丁字 / 十字：杆 + 各连接方向的半段皮带与正面卡座
        if (north) shape = Shapes.or(shape, BELT_N, CLAMP_N);
        if (east) shape = Shapes.or(shape, BELT_E, CLAMP_E);
        if (south) shape = Shapes.or(shape, BELT_S, CLAMP_S);
        if (west) shape = Shapes.or(shape, BELT_W, CLAMP_W);
        // 皮带背面没有皮带时，模型补背面卡座，碰撞箱跟着补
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

    /** 直接按点击位置放：顶面、侧面都可以，只要目标格下方有完整上表面；位置即 getClickedPos()，放不下返回 null。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        final BlockPos pos = context.getClickedPos();
        final BlockState state = defaultBlockState();
        if (!state.canSurvive(context.getLevel(), pos)) {
            return null;
        }
        return withConnections(state, context.getLevel(), pos);
    }

    /** 底座须立在地面上：下方要有完整上表面（完整方块 / 上半台阶）。 */
    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        final BlockPos below = pos.below();
        return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
    }

    /** 任意邻格变动都重算四向连接，脚下没了就整格消失；重画只靠连接标记让 blockstate 选模型，无需额外逻辑。 */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (!state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return withConnections(state, level, pos);
    }

    /** 把四个方向是否邻接隔离带写入状态。 */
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

    /** 碰撞箱随模型（底座 / 杆 / 皮带 / 卡座），不是整格。 */
    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeOf(state);
    }

    /** 选中框仍用整格：中部只有一条悬空皮带，按模型形状鼠标点不到。 */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.block();
    }

    /** 不挡天光：模型基本是空气。 */
    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    /** 不压暗周围：光照衰减为 0，配合 noOcclusion，附近明暗与未放置时相同。 */
    @Override
    public int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
        return 0;
    }

    @Override
    public Item asItem() {
        return Trdm.ISOLATION_BARRIER_ITEM;
    }
}
