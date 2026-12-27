package top.xiaotang27.trdm.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 装饰薄板：1/16 格（1px）厚的带贴面片，给已有方块表面贴花纹（大理石铺地、穿孔板吊顶），不整块占格。
 * 与贴地盲道 {@link BlockTrdmTactilePaving} 同为贴片语义：有依托才存在，依托被拆即整片消失。
 * {@link #TOP} 为 false 铺地（y 0–1/16），为 true 吊顶（y 15/16–1，点方块底面放置）。无碰撞箱，选中框随朝向取对应那层。
 */
public class BlockTrdmDecorativePlate extends Block {

    /** 薄板贴在格子的顶部（吊顶）还是底部（铺地）。 */
    public static final BooleanProperty TOP = BooleanProperty.create("top");

    private static final VoxelShape SHAPE_BOTTOM = Shapes.box(0.0D, 0.0D, 0.0D, 1.0D, 0.0625D, 1.0D);
    private static final VoxelShape SHAPE_TOP = Shapes.box(0.0D, 0.9375D, 0.0D, 1.0D, 1.0D, 1.0D);

    private BlockTrdmDecorativePlate(MapColor mapColor, SoundType sound) {
        super(Properties.of()
                .mapColor(mapColor)
                .strength(0.5F)
                .sound(sound)
                .noCollission()
                .noOcclusion());
        registerDefaultState(defaultBlockState().setValue(TOP, false));
    }

    /** 大理石薄板。 */
    public static BlockTrdmDecorativePlate stone() {
        return new BlockTrdmDecorativePlate(MapColor.STONE, SoundType.STONE);
    }

    /** 穿孔吊顶薄板。 */
    public static BlockTrdmDecorativePlate metal() {
        return new BlockTrdmDecorativePlate(MapColor.COLOR_LIGHT_GRAY, SoundType.METAL);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(TOP);
    }

    /** 点方块底面贴为吊顶，点顶面或侧面铺在地面；无依托（如悬空点侧面）不放。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        final BlockState state = defaultBlockState().setValue(TOP, context.getClickedFace() == Direction.DOWN);
        return state.canSurvive(context.getLevel(), context.getClickedPos()) ? state : null;
    }

    /** 铺地要求下方方块上表面结实，吊顶要求上方方块下表面结实。 */
    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        final Direction support = state.getValue(TOP) ? Direction.UP : Direction.DOWN;
        final BlockPos anchorPos = pos.relative(support);
        return level.getBlockState(anchorPos).isFaceSturdy(level, anchorPos, support.getOpposite());
    }

    /** 依托没了就整片消失。 */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return state.canSurvive(level, pos) ? state : Blocks.AIR.defaultBlockState();
    }

    /** 选中框随朝向取格底（铺地）或格顶（吊顶）那层。 */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(TOP) ? SHAPE_TOP : SHAPE_BOTTOM;
    }
}
