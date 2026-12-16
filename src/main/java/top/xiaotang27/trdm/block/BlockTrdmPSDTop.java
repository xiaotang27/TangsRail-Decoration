package top.xiaotang27.trdm.block;

import mtr.Items;
import mtr.block.BlockPSDAPGBase;
import mtr.block.BlockPSDAPGDoorBase;
import mtr.block.BlockPSDAPGGlassBase;
import mtr.block.BlockPSDAPGGlassEndBase;
import mtr.block.BlockPSDTop;
import mtr.block.IBlock;
import mtr.mappings.BlockDirectionalMapper;
import mtr.mappings.BlockEntityMapper;
import mtr.mappings.EntityBlockMapper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;

/**
 * TRD 屏蔽门门楣（第三格），逻辑主体照抄 MTR 的 BlockPSDTop，差异有三条（都是本 mod 的需求）：
 * <ol>
 */
public class BlockTrdmPSDTop extends BlockDirectionalMapper implements EntityBlockMapper, IBlock {

    private static final float PERSISTENT_OFFSET = 7.5F;
    public static final float PERSISTENT_OFFSET_SMALL = PERSISTENT_OFFSET / 16;

    /**
     * 沿一排门楣横向遍历的上限，纯粹防死循环。
     */
    private static final int MAX_RUN_LENGTH = 256;

    /** 往上找门楣最多找几格（门扇 / 玻璃都是 2 格高，门楣在第三格）。 */
    private static final int HEADER_SEARCH_HEIGHT = 4;

    /**
     * 吊版样式（方块状态，跟箭头方向一样靠 setBlockAndUpdate 存盘和同步）。
     * <p>
     * <b>范围只能取实际会用到的值</b>：方块状态数是各属性取值数的<b>乘积</b>，
     * 这里取多了会指数级放大 —— 门楣本来就有 facing(4)×side(4)×air_left(2)×air_right(2)×
     * arrow_direction(4)×persistent(4)，所以这两个属性每多一个值，状态数就翻一倍。
     * 之前写成 0..15 时门楣一共 262,144 个状态（加 end_gate 后 524,288），
     * 每个状态都要在加载期建成对象再烘焙模型 —— 直接表现就是「加载本 mod 很久不动」。
     * 现在按 {@link top.xiaotang27.trdm.control.PsdStyles#HEADER_STYLES} 的实际长度收到 0..2
     * （天津 / 津滨 / 津滨改造），门楣状态数约 12,288；加上 {@link #LIT} 后是 24,576。
     */
    public static final IntegerProperty HEADER_STYLE = IntegerProperty.create("header_style", 0, 2);
    /**
     * 玻璃装饰线样式（方块状态）。范围说明同上：见 {@link top.xiaotang27.trdm.control.PsdStyles#BAND_STYLES}，
     * 目前只有 0（天津装饰线）和 1（只画人字），所以取 0..1。
     */
    public static final IntegerProperty BAND_STYLE = IntegerProperty.create("band_style", 0, 1);

    public static final BooleanProperty AIR_LEFT = BooleanProperty.create("air_left");
    public static final BooleanProperty AIR_RIGHT = BooleanProperty.create("air_right");
    /**
     * 这一格门楣上装着灯（荧光灯管 / 顶部灯）时为 true，方块发光（等级见
     * {@link PsdLightHolder#ATTACHED_LIGHT_LEVEL}，比独立墙灯低两档，避免门楣整面被钳成纯白）。
     * <p>
     * 灯的数据存在方块实体里；这个状态位由 {@link PsdLightHolder#markLightChanged} 在装灯 / 拆灯时同步，
     * 方块自身的 {@code Properties.lightLevel} 只认方块状态，所以必须把「有没有灯」也放进状态里，
     * 门楣才能像独立放置的墙灯一样照亮周围。
     */
    public static final BooleanProperty LIT = BlockStateProperties.LIT;
    /**
     * 这一格门楣下面是不是<b>端门</b>。
     * <p>
     * 端门的门楣要满足两条普通门楣不满足的要求，所以单独走一套模型：
     * <ul>
     *     <li>和端头玻璃的门楣齐平：面板厚 2/16~6/16（普通门楣是 0/16~6/16，会多探出 2 像素）；</li>
     *     <li>直角：不带 MTR 原版那种底部曲线倒角。</li>
     * </ul>
     * 对应 blockstate 里的 {@code trdm:block/psd_end_gate_top}。
     */
    public static final BooleanProperty END_GATE = BooleanProperty.create("end_gate");
    public static final IntegerProperty ARROW_DIRECTION = IntegerProperty.create("arrow_direction", 0, 3);
    public static final EnumProperty<EnumPersistent> PERSISTENT = EnumProperty.create("persistent", EnumPersistent.class);

    public BlockTrdmPSDTop() {
        super(Properties.of().requiresCorrectToolForDrops().strength(2).noOcclusion()
                .lightLevel(state -> state.getValue(LIT) ? PsdLightHolder.ATTACHED_LIGHT_LEVEL : 0));
    }

    @Override
    public InteractionResult use(BlockState state, Level world, BlockPos pos, Player player, InteractionHand interactionHand, BlockHitResult blockHitResult) {
        // 潜行 + 空手右键：拆掉这一格上已经装好的灯，按原物品掉回世界
        if (player.isShiftKeyDown() && player.getMainHandItem().isEmpty()) {
            if (world.isClientSide) {
                return world.getBlockEntity(pos) instanceof PsdLightHolder light && light.hasAnyLight()
                        ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            return PsdLightHolder.removeLights(world, pos) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        // 蹲下 + 刷子：打开屏蔽门外观设置（吊版 / 玻璃装饰线样式）。
        // 放在最前面，门楣也算「屏蔽门」的一部分 —— 点哪一格都能开。
        final InteractionResult appearance = openAppearanceOnShiftBrush(world, pos, player);
        if (appearance != null) {
            return appearance;
        }
        return IBlock.checkHoldingItem(world, player, item -> {
            if (item == Items.BRUSH.get()) {
                // 刷子：翻转整排门楣的箭头方向。站点信息 / 滑动门 / 线路图吊板都能刷，
                // 刷哪一格都是整面墙一起换向（站点信息版面和线路图都读 ARROW_DIRECTION）
                cycleArrowDirection(world, pos, IBlock.getStatePropertySafe(state, FACING));
            } else {
                final boolean shouldBePersistent = IBlock.getStatePropertySafe(state, PERSISTENT) == EnumPersistent.NONE;
                setPersistentState(world, pos, shouldBePersistent);
                final Direction facing = IBlock.getStatePropertySafe(state, FACING);
                propagate(world, pos, facing.getClockWise(), offsetPos -> setPersistentState(world, offsetPos, shouldBePersistent), 1);
                propagate(world, pos, facing.getCounterClockWise(), offsetPos -> setPersistentState(world, offsetPos, shouldBePersistent), 1);
            }
        }, null, Items.BRUSH.get(), net.minecraft.world.item.Items.SHEARS);
    }

    /**
     * 「蹲下 + 刷子右键」屏蔽门 / 玻璃 / 端头玻璃：打开这一段的「屏蔽门外观设置」
     * （吊版样式 + 玻璃装饰线样式）。
     */
    public static InteractionResult openAppearanceOnShiftBrush(Level world, BlockPos pos, Player player) {
        if (!player.isShiftKeyDown() || !BlockTrdmPSDControl.isHoldingBrush(player)) {
            return null;
        }
        if (world.isClientSide) {
            top.xiaotang27.trdm.client.TrdmControlClient.openPsdAppearance(pos);
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * 找到这次点击对应的门楣：点的是门楣本身就用它，点的是门扇 / 玻璃 / 端头玻璃就往上看
     * （门扇和玻璃都是 2 格高，门楣在第三格）。找不到返回 null。
     */
    public static BlockPos findHeaderAbove(BlockGetter world, BlockPos pos) {
        if (world.getBlockState(pos).getBlock() instanceof BlockTrdmPSDTop) {
            return pos;
        }
        for (int offset = 1; offset <= HEADER_SEARCH_HEIGHT; offset++) {
            final BlockPos candidate = pos.above(offset);
            if (world.getBlockState(candidate).getBlock() instanceof BlockTrdmPSDTop) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * 翻转整排门楣的箭头方向（{@link #ARROW_DIRECTION} 每次 +1，奇偶翻转 = 左右互换）。
     * 站点信息吊板的版面镜像和线路图的 flip 都读这个值，所以刷一次整排（含线路图）一起跟着换向，
     * 文字内容本身不变。
     */
    private static void cycleArrowDirection(Level world, BlockPos pos, Direction facing) {
        final BlockState state = world.getBlockState(pos);
        final int arrowDirection = (IBlock.getStatePropertySafe(state, ARROW_DIRECTION) + 1) % 4;
        setArrowDirection(world, pos, arrowDirection);
        setArrowDirectionAlong(world, pos, facing, facing.getClockWise(), arrowDirection);
        setArrowDirectionAlong(world, pos, facing, facing.getCounterClockWise(), arrowDirection);
    }

    private static void setArrowDirectionAlong(Level world, BlockPos pos, Direction facing, Direction direction, int arrowDirection) {
        BlockPos current = pos.relative(direction);
        for (int i = 1; i <= MAX_RUN_LENGTH; i++) {
            final BlockState state = world.getBlockState(current);
            if (!(state.getBlock() instanceof BlockTrdmPSDTop) || IBlock.getStatePropertySafe(state, FACING) != facing) {
                return;
            }
            setArrowDirection(world, current, arrowDirection);
            current = current.relative(direction);
        }
    }

    private static void setArrowDirection(Level world, BlockPos pos, int arrowDirection) {
        final BlockState state = world.getBlockState(pos);
        if (IBlock.getStatePropertySafe(state, ARROW_DIRECTION) != arrowDirection) {
            world.setBlockAndUpdate(pos, state.setValue(ARROW_DIRECTION, arrowDirection));
        }
    }

    /**
     * 判断这一格门楣是否应该画「站点信息吊板」。
     * <p>
     */
    public static boolean isStationInfoPanel(BlockGetter world, BlockPos pos, Direction facing) {
        if (!isPlainGlassHeader(world, pos)) {
            return false;
        }

        BlockPos leftMost = pos;
        for (int i = 0; i < MAX_RUN_LENGTH && isHeader(world, leftMost.relative(facing.getCounterClockWise())); i++) {
            leftMost = leftMost.relative(facing.getCounterClockWise());
        }

        int glassGroupIndex = -1;
        boolean inGlass = false;
        BlockPos current = leftMost;
        for (int i = 0; i < MAX_RUN_LENGTH; i++) {
            final boolean glass = isPlainGlassHeader(world, current);
            if (glass && !inGlass) {
                glassGroupIndex++;
            }
            inGlass = glass;
            if (current.equals(pos)) {
                break;
            }
            final BlockPos next = current.relative(facing.getClockWise());
            if (!isHeader(world, next)) {
                break;
            }
            current = next;
        }

        return glassGroupIndex >= 0 && glassGroupIndex % 2 == 0;
    }

    private static boolean isPlainGlassHeader(BlockGetter world, BlockPos pos) {
        if (!isHeader(world, pos)) {
            return false;
        }
        final Block below = world.getBlockState(pos.below()).getBlock();
        return below instanceof BlockPSDAPGGlassBase && !(below instanceof BlockPSDAPGGlassEndBase);
    }

    private static boolean isHeader(BlockGetter world, BlockPos pos) {
        return world.getBlockState(pos).getBlock() instanceof BlockTrdmPSDTop;
    }

    private void setPersistentState(Level world, BlockPos pos, boolean shouldBePersistent) {
        final Block blockBelow = world.getBlockState(pos.below()).getBlock();
        if (blockBelow instanceof BlockPSDAPGBase) {
            if (shouldBePersistent) {
                final EnumPersistent persistent = blockBelow instanceof BlockPSDAPGDoorBase ? EnumPersistent.ARROW
                        : blockBelow instanceof BlockPSDAPGGlassEndBase ? EnumPersistent.BLANK : EnumPersistent.ROUTE;
                world.setBlockAndUpdate(pos, world.getBlockState(pos).setValue(PERSISTENT, persistent));
            } else {
                world.setBlockAndUpdate(pos, world.getBlockState(pos).setValue(PERSISTENT, EnumPersistent.NONE));
            }
        }
    }

    @Override
    public Item asItem() {
        return Trdm.PSD_GLASS_ITEM_1;
    }

    @Override
    public ItemStack getCloneItemStack(BlockGetter blockGetter, BlockPos blockPos, BlockState blockState) {
        return new ItemStack(asItem());
    }

    @Override
    public void playerWillDestroy(Level world, BlockPos pos, BlockState state, Player player) {
        final Block blockDown = world.getBlockState(pos.below()).getBlock();
        if (blockDown instanceof BlockPSDAPGBase) {
            blockDown.playerWillDestroy(world, pos.below(), world.getBlockState(pos.below()), player);
            world.setBlockAndUpdate(pos.below(), Blocks.AIR.defaultBlockState());
        }
        super.playerWillDestroy(world, pos, state, player);
    }

    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState newState, LevelAccessor world, BlockPos pos, BlockPos posFrom) {
        if (direction == Direction.DOWN && IBlock.getStatePropertySafe(state, PERSISTENT) == EnumPersistent.NONE && !(newState.getBlock() instanceof BlockPSDAPGBase)) {
            return Blocks.AIR.defaultBlockState();
        } else {
            return getActualState(world, pos);
        }
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter blockGetter, BlockPos pos, CollisionContext collisionContext) {
        final boolean notPersistent = IBlock.getStatePropertySafe(state, PERSISTENT) == EnumPersistent.NONE;
        final Direction facing = IBlock.getStatePropertySafe(state, FACING);
        final double yBottom = notPersistent ? 0 : PERSISTENT_OFFSET;
        VoxelShape shape = IBlock.getVoxelShapeByDirection(0, yBottom, 0, 16, 16, 6, facing);
        final boolean airLeft = IBlock.getStatePropertySafe(state, AIR_LEFT);
        final boolean airRight = IBlock.getStatePropertySafe(state, AIR_RIGHT);
        if (airLeft || airRight) {
            // 端头 L 形：沿门排的腿 + 回折板，与 psd_top_end_square_left / right 对齐
            shape = Shapes.or(shape,
                    BlockTrdmPSDGlassEnd.cornerBox(new double[]{2, yBottom, 0, 6, 16, 16}, facing));
            shape = Shapes.or(shape, BlockTrdmPSDGlassEnd.cornerBox(
                    airRight && !airLeft
                            ? new double[]{4, yBottom, 0, 16, 16, 4}
                            : new double[]{4, yBottom, 12, 16, 16, 16},
                    facing));
        }
        return shape;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, SIDE_EXTENDED, AIR_LEFT, AIR_RIGHT, ARROW_DIRECTION, PERSISTENT, HEADER_STYLE, BAND_STYLE,
                END_GATE, LIT);
    }

    /** 这一格门楣当前选的吊版样式。 */
    public static int headerStyle(BlockState state) {
        return IBlock.getStatePropertySafe(state, HEADER_STYLE);
    }

    /** 这一格门楣当前选的玻璃装饰线样式。 */
    public static int bandStyle(BlockState state) {
        return IBlock.getStatePropertySafe(state, BAND_STYLE);
    }

    /**
     * 改一格门楣的样式。样式是<b>方块状态</b>（不是方块实体 NBT）：MTR 的 BE 基类把
     * {@code saveAdditional} 写成了 final，加不了自己的数据；而方块状态本来就会存盘，
     * 改完自动同步给客户端，渲染端下一帧就能读到。
     */
    public static void applyStyles(Level world, BlockPos pos, int headerStyle, int bandStyle) {
        final BlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockTrdmPSDTop)) {
            return;
        }
        // 属性范围只有 0..2（见 HEADER_STYLE 的注释），网络包送来的值先夹一下，
        // 免得手滑或旧版客户端给出越界值直接抛 IllegalArgumentException。
        final int header = Mth.clamp(headerStyle, 0, 2);
        final int band = Mth.clamp(bandStyle, 0, 1);
        if (headerStyle(state) == header && bandStyle(state) == band) {
            return;
        }
        world.setBlockAndUpdate(pos, state.setValue(HEADER_STYLE, header).setValue(BAND_STYLE, band));
    }

    @Override
    public BlockEntityMapper createBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityTrdmPSDTop(pos, state);
    }

    /**
     * 门楣状态推导，和 MTR 原版一致：
     * <ul>
     */
    public static BlockState getActualState(BlockGetter world, BlockPos pos) {
        Direction facing = null;
        EnumSide side = null;
        boolean airLeft = false;
        boolean airRight = false;

        final BlockState stateBelow = world.getBlockState(pos.below());
        final Block blockBelow = stateBelow.getBlock();
        final BlockState oldState = world.getBlockState(pos);
        if (blockBelow instanceof BlockPSDAPGBase) {
            facing = IBlock.getStatePropertySafe(stateBelow, FACING);
            // side 跟下方的门 / 玻璃自己走（MTR 原版行为）：
            // 一扇门 2 格，用门的 SIDE（左/右）；一组合并玻璃用玻璃的 SIDE_EXTENDED（左/中/右）。
            // 这样门楣的 edge 模型只出现在一扇门 / 一组玻璃的两端，段内用无缝贴图。
            if (blockBelow instanceof BlockPSDAPGDoorBase) {
                side = IBlock.getStatePropertySafe(stateBelow, BlockPSDAPGDoorBase.SIDE);
            } else {
                side = IBlock.getStatePropertySafe(stateBelow, SIDE_EXTENDED);
            }
            final boolean leftConnected = isHeader(world, pos.relative(facing.getCounterClockWise()));
            final boolean rightConnected = isHeader(world, pos.relative(facing.getClockWise()));
            final boolean persistent = IBlock.getStatePropertySafe(oldState, PERSISTENT) != EnumPersistent.NONE;
            if (blockBelow instanceof BlockPSDAPGGlassEndBase && !persistent) {
                // 端头玻璃：空着的那一侧弯成端头
                airLeft = !leftConnected;
                airRight = !rightConnected;
            }
        }

        BlockState newState = (oldState.getBlock() instanceof BlockTrdmPSDTop ? oldState : Trdm.PSD_TOP.defaultBlockState())
                .setValue(AIR_LEFT, airLeft)
                .setValue(AIR_RIGHT, airRight)
                // 下面是端门就换成「齐平 + 直角」那套门楣模型（见 END_GATE 的注释）
                .setValue(END_GATE, blockBelow instanceof BlockTrdmPSDEndGate);
        if (facing != null) {
            newState = newState.setValue(FACING, facing);
        }
        if (side != null) {
            newState = newState.setValue(SIDE_EXTENDED, side);
        }
        return newState;
    }

    public static class TileEntityTrdmPSDTop extends BlockPSDTop.TileEntityRouteBase implements PsdLightHolder {

        /** 模型 1：贴在门楣朝站台那侧、吊顶下的荧光灯管。 */
        private boolean tubeLight;
        /** 模型 2 / 3：贴在门楣朝轨道那侧、底座贴天花板的顶部灯。 */
        private PsdLightKind topLight = PsdLightKind.NONE;
        /** 模型 3 的染色；对模型 2 没有意义。 */
        private int topLightColor = DEFAULT_COLOR;
        /** 颜色是不是玩家在「设置颜色」里手动设过；没设过的会跟随附近颜色。 */
        private boolean topLightColorManual;

        public TileEntityTrdmPSDTop(BlockPos pos, BlockState state) {
            super(Trdm.PSD_TOP_BE, pos, state);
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

        // 基类的 saveAdditional / load 是 final，MTR 留了这两个可覆盖的钩子
        @Override
        public void readCompoundTag(CompoundTag tag) {
            super.readCompoundTag(tag);
            tubeLight = tag.getBoolean(KEY_TUBE_LIGHT);
            topLight = PsdLightKind.byName(tag.getString(KEY_TOP_LIGHT));
            topLightColor = tag.contains(KEY_TOP_LIGHT_COLOR)
                    ? PsdLightHolder.sanitizeColor(tag.getInt(KEY_TOP_LIGHT_COLOR)) : DEFAULT_COLOR;
            // 旧存档没有 manual 字段：已经染过色的灯按「手动设过」处理，免得被附近颜色覆盖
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

    public enum EnumPersistent implements net.minecraft.util.StringRepresentable {

        NONE("none"), ARROW("arrow"), ROUTE("route"), BLANK("blank");

        private final String name;

        EnumPersistent(String nameIn) {
            name = nameIn;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }
}
