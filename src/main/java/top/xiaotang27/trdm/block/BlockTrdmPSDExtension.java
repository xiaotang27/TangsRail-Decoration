package top.xiaotang27.trdm.block;

import mtr.block.BlockPSDAPGBase;
import mtr.block.BlockPSDAPGDoorBase;
import mtr.block.BlockPSDTop;
import mtr.block.IBlock;
import mtr.mappings.BlockEntityMapper;
import mtr.mappings.EntityBlockMapper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;

/**
 * 高站台门延伸板：放在门楣同高度，把门楣向两边 / 拐角延伸，造型沿用现成门楣模型：STRAIGHT = 普通无倒角门楣（psd_top_left + psd_top_right 拼成整格）；CORNER_LEFT / CORNER_RIGHT = L 形直角门楣（psd_top_end_square_left/right）；END_WALL = 过弯后的端门门楣（psd_end_gate_top，4px 厚、与端门齐平），并继续往两边传播。
 * 直线段竖向接缝随下方门 / 合并玻璃 / 门楣分组（同 MTR 原版）：一扇门、一组刷子合并的玻璃内部无缝，仅玻璃组两端、玻璃与滑动门之间用带边线的半模型。
 * 放置同原版楼梯：facing 取玩家朝向（门楣正面朝外），形状按四邻自动推——内侧（facing 反向）贴着朝另一条边的延伸板且左右至少一块同朝向直线段 → 转角，L 朝左 / 右由内侧板朝向定；左右紧贴内侧带同朝向直线段的转角板，或贴着已判为 END_WALL 的同朝向延伸板 → END_WALL（前者为过弯第一格，后者续传端门门楣）；其余 → 直线段。
 */
public class BlockTrdmPSDExtension extends Block implements EntityBlockMapper {

    /** 门楣正面朝向（朝外的一侧）。 */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /** 这一段用哪套门楣模型，见类注释。 */
    public static final EnumProperty<EnumShape> SHAPE = EnumProperty.create("shape", EnumShape.class);

    /** 直线段竖向接缝侧别，随下方门 / 合并玻璃 / 门楣分组（同 MTR 原版门楣）：left / right 单侧压边，middle 两侧无缝，single 两侧压边。 */
    public static final EnumProperty<IBlock.EnumSide> SIDE = IBlock.SIDE_EXTENDED;

    /** 这一格装了灯时为 true，方块发光（同门楣，见 {@link BlockTrdmPSDTop#LIT}）。 */
    public static final BooleanProperty LIT = BlockStateProperties.LIT;

    /** 普通门楣 / 转角门楣按 6px 厚做选中框；端门门楣 4px。 */
    private static final int STRAIGHT_THICKNESS = 6;
    private static final int END_WALL_THICKNESS = 4;

    public BlockTrdmPSDExtension() {
        super(Properties.of().requiresCorrectToolForDrops().strength(2).noOcclusion()
                .lightLevel(state -> state.getValue(LIT) ? PsdLightHolder.ATTACHED_LIGHT_LEVEL : 0));
        registerDefaultState(defaultBlockState()
                .setValue(FACING, Direction.NORTH)
                .setValue(SHAPE, EnumShape.STRAIGHT)
                .setValue(SIDE, IBlock.EnumSide.MIDDLE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, SHAPE, SIDE, LIT);
    }

    /** 同楼梯：朝向取玩家水平朝向，形状按放置时四周延伸板自动推，接缝侧别随下方门 / 玻璃分组。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = defaultBlockState().setValue(FACING, context.getHorizontalDirection());
        state = withSide(state, context.getLevel(), context.getClickedPos());
        return withShape(state, context.getLevel(), context.getClickedPos());
    }

    /** 任意邻格变化都重推形状，接缝侧别随下方门 / 玻璃 / 门楣分组更新。 */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return withShape(withSide(state, level, pos), level, pos);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        final int thickness = state.getValue(SHAPE) == EnumShape.END_WALL ? END_WALL_THICKNESS : STRAIGHT_THICKNESS;
        return IBlock.getVoxelShapeByDirection(0, 0, 0, 16, 16, thickness, state.getValue(FACING));
    }

    @Override
    public Item asItem() {
        return Trdm.PSD_EXTENSION_ITEM;
    }

    private static BlockState withShape(BlockState state, BlockGetter level, BlockPos pos) {
        return state.setValue(SHAPE, computeShape(level, pos, state.getValue(FACING)));
    }

    private static BlockState withSide(BlockState state, BlockGetter level, BlockPos pos) {
        return state.setValue(SIDE, computeSide(level, pos));
    }

    /** 接缝侧别只看下方一格：门 → 其 SIDE（一扇门 2 格，左右各有外缘）；玻璃 / 端头玻璃 / 端门 → 其 SIDE_EXTENDED（刷子合并的整组玻璃）；普通门楣 / 延伸板 → 其自身 side（可继承同组接缝）；其它（空气、站台地面）→ MIDDLE 整格无缝。 */
    private static IBlock.EnumSide computeSide(BlockGetter level, BlockPos pos) {
        final BlockState below = level.getBlockState(pos.below());
        final Block block = below.getBlock();
        if (block instanceof BlockPSDAPGDoorBase) {
            return IBlock.getStatePropertySafe(below, BlockPSDAPGDoorBase.SIDE);
        }
        if (block instanceof BlockPSDAPGBase) {
            return IBlock.getStatePropertySafe(below, IBlock.SIDE_EXTENDED);
        }
        if (block instanceof BlockTrdmPSDTop) {
            return IBlock.getStatePropertySafe(below, IBlock.SIDE_EXTENDED);
        }
        if (block instanceof BlockPSDTop) {
            return IBlock.getStatePropertySafe(below, IBlock.SIDE_EXTENDED);
        }
        if (block instanceof BlockTrdmPSDExtension) {
            return IBlock.getStatePropertySafe(below, SIDE);
        }
        return IBlock.EnumSide.MIDDLE;
    }

    /** 只按四邻的朝向 + 位置推形状，不依赖邻格 shape 是否已刷新，放置顺序反过来也能在同一 tick 内收敛。 */
    private static EnumShape computeShape(BlockGetter level, BlockPos pos, Direction facing) {
        final Direction inward = facing.getOpposite();
        final BlockState inwardState = level.getBlockState(pos.relative(inward));
        if (isPerpendicularExtension(inwardState, facing)) {
            // 内侧板朝另一条边且左右有同朝向直线段 → 转角；L 回折边随内侧板朝向：如 facing=west，内侧朝南 → psd_top_end_square_left（回折边在南），朝北 → right。
            final boolean hasRun = isSameFacing(level, pos.relative(facing.getClockWise()), facing)
                    || isSameFacing(level, pos.relative(facing.getCounterClockWise()), facing);
            if (hasRun) {
                return inwardState.getValue(FACING) == facing.getCounterClockWise()
                        ? EnumShape.CORNER_LEFT
                        : EnumShape.CORNER_RIGHT;
            }
        }

        for (final Direction run : new Direction[]{facing.getClockWise(), facing.getCounterClockWise()}) {
            final BlockPos neighborPos = pos.relative(run);
            final BlockState neighbor = level.getBlockState(neighborPos);
            if (!isExtension(neighbor)) {
                continue;
            }
            // 过弯第一格：邻格是转角板（朝向与自己垂直，且其另一侧有同朝向直线段）。
            if (neighbor.getValue(FACING).getAxis() != facing.getAxis()
                    && hasSameFacingRun(level, neighborPos, neighbor.getValue(FACING))) {
                return EnumShape.END_WALL;
            }
            // 过弯后续格：同朝向邻格已是端门门楣，顺着传下去。
            if (neighbor.getValue(FACING) == facing && neighbor.getValue(SHAPE) == EnumShape.END_WALL) {
                return EnumShape.END_WALL;
            }
        }
        return EnumShape.STRAIGHT;
    }

    private static boolean isExtension(BlockState state) {
        return state.getBlock() instanceof BlockTrdmPSDExtension;
    }

    private static boolean isPerpendicularExtension(BlockState state, Direction facing) {
        return isExtension(state) && state.getValue(FACING).getAxis() != facing.getAxis();
    }

    private static boolean isSameFacing(BlockGetter level, BlockPos pos, Direction facing) {
        final BlockState state = level.getBlockState(pos);
        return isExtension(state) && state.getValue(FACING) == facing;
    }

    /** 沿门楣方向左右是否有同朝向的延伸板。 */
    private static boolean hasSameFacingRun(BlockGetter level, BlockPos pos, Direction facing) {
        return isSameFacing(level, pos.relative(facing.getClockWise()), facing)
                || isSameFacing(level, pos.relative(facing.getCounterClockWise()), facing);
    }

    /** 延伸板同门楣要挂灯：灯光数据存方块实体，方块状态只多一个 {@link #LIT} 发光位。 */
    @Override
    public BlockEntityMapper createBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityTrdmPSDExtension(pos, state);
    }

    /** 潜行 + 空手右键：拆掉这一格已装的灯。 */
    @Override
    public InteractionResult use(BlockState state, Level world, BlockPos pos, Player player, InteractionHand hand,
                                 BlockHitResult hitResult) {
        if (player.isShiftKeyDown() && player.getMainHandItem().isEmpty()) {
            if (world.isClientSide) {
                return world.getBlockEntity(pos) instanceof PsdLightHolder light && light.hasAnyLight()
                        ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            return PsdLightHolder.removeLights(world, pos) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return super.use(state, world, pos, player, hand, hitResult);
    }

    /** 延伸板灯光数据，字段与读写同门楣的 TileEntityTrdmPSDTop。 */
    public static class TileEntityTrdmPSDExtension extends BlockEntityMapper implements PsdLightHolder {

        private boolean tubeLight;
        private PsdLightKind topLight = PsdLightKind.NONE;
        private int topLightColor = DEFAULT_COLOR;
        private boolean topLightColorManual;

        public TileEntityTrdmPSDExtension(BlockPos pos, BlockState state) {
            super(Trdm.PSD_EXTENSION_BE, pos, state);
        }

        @Override
        public boolean hasTubeLight() {
            return tubeLight;
        }

        @Override
        public void setTubeLight(boolean value) {
            if (tubeLight == value) {
                return;
            }
            tubeLight = value;
            PsdLightHolder.markLightChanged(this);
        }

        @Override
        public PsdLightKind topLight() {
            return topLight;
        }

        @Override
        public int topLightColor() {
            return topLightColor;
        }

        @Override
        public boolean isTopLightColorManual() {
            return topLightColorManual;
        }

        @Override
        public void setTopLight(PsdLightKind kind, int rgb, boolean manualColor) {
            final PsdLightKind safeKind = kind == null ? PsdLightKind.NONE : kind;
            final int safeColor = PsdLightHolder.sanitizeColor(rgb);
            if (topLight == safeKind && topLightColor == safeColor && topLightColorManual == manualColor) {
                return;
            }
            topLight = safeKind;
            topLightColor = safeColor;
            topLightColorManual = manualColor;
            PsdLightHolder.markLightChanged(this);
        }

        @Override
        public void setTopLightColor(int rgb) {
            final int safeColor = PsdLightHolder.sanitizeColor(rgb);
            if (topLightColor == safeColor && topLightColorManual) {
                return;
            }
            topLightColor = safeColor;
            topLightColorManual = true;
            PsdLightHolder.markLightChanged(this);
        }

        @Override
        public void inheritTopLightColor(int rgb) {
            final int safeColor = PsdLightHolder.sanitizeColor(rgb);
            if (topLightColor == safeColor && !topLightColorManual) {
                return;
            }
            topLightColor = safeColor;
            topLightColorManual = false;
            PsdLightHolder.markLightChanged(this);
        }

        @Override
        public void readCompoundTag(CompoundTag tag) {
            super.readCompoundTag(tag);
            tubeLight = tag.getBoolean(KEY_TUBE_LIGHT);
            topLight = PsdLightKind.byName(tag.getString(KEY_TOP_LIGHT));
            topLightColor = tag.contains(KEY_TOP_LIGHT_COLOR)
                    ? PsdLightHolder.sanitizeColor(tag.getInt(KEY_TOP_LIGHT_COLOR)) : DEFAULT_COLOR;
            topLightColorManual = tag.getBoolean(KEY_TOP_LIGHT_COLOR_MANUAL)
                    || (!tag.contains(KEY_TOP_LIGHT_COLOR_MANUAL) && topLight == PsdLightKind.COLOR);
        }

        @Override
        public void writeCompoundTag(CompoundTag tag) {
            super.writeCompoundTag(tag);
            tag.putBoolean(KEY_TUBE_LIGHT, tubeLight);
            tag.putString(KEY_TOP_LIGHT, topLight.getSerializedName());
            tag.putInt(KEY_TOP_LIGHT_COLOR, topLightColor);
            tag.putBoolean(KEY_TOP_LIGHT_COLOR_MANUAL, topLightColorManual);
        }

        @Override
        public CompoundTag getUpdateTag() {
            return saveWithoutMetadata();
        }

        @Override
        public Packet<ClientGamePacketListener> getUpdatePacket() {
            return ClientboundBlockEntityDataPacket.create(this);
        }
    }

    public enum EnumShape implements StringRepresentable {
        STRAIGHT("straight"),
        CORNER_LEFT("corner_left"),
        CORNER_RIGHT("corner_right"),
        END_WALL("end_wall");

        private final String name;

        EnumShape(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }
}
