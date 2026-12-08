package top.xiaotang27.trdm.block;

import mtr.block.IBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.render.TrdmHeaderTextures;

import java.util.ArrayList;
import java.util.List;

/**
 * 站外线路导向牌：地铁站在出入口 / 站厅里挂的「◀ [地铁标志] 1号线 3号线」灯箱牌。
 * <p>
 * 模型（吊杆 + 灯箱 + 两侧斜撑）和灯箱版面全部由 {@code RenderTrdmLineGuideSign} 画，
 * 所以这里只留碰撞箱和一点点状态；刷子右键打开设置界面选内容（线路标签 / 地铁 Metro）。
 */
public class BlockTrdmLineGuideSign extends BaseEntityBlock {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /** 灯箱内容模式：0 = 线路导向（箭头 + 标志 + 线路标签），1 = 地铁 Metro。 */
    public static final String KEY_CONTENT_MODE = "content_mode";
    /**
     * 箭头画在哪一侧：false = <b>正面观众看到的箭头在右侧</b>，true = 在左侧（贴图上半）。
     * 背面会自动烘一张左右镜像的版面，所以两面在世界里的箭头方向一致；NBT 键名沿用
     * {@code arrow_right}，但值是「正面观众看到的箭头侧」的<b>反向</b>存储，避免改旧存档的键名。
     */
    public static final String KEY_ARROW_RIGHT = "arrow_right";
    /** 线路标签列表（顺序就是画在牌子上的顺序）。 */
    public static final String KEY_LINES = "lines";

    /** 默认取「地铁 Metro」：刚放下的牌子先有东西可看，要线路再进界面勾。 */
    public static final int MODE_LINES = 0;
    public static final int MODE_METRO = 1;
    public static final int DEFAULT_MODE = MODE_METRO;

    public BlockTrdmLineGuideSign() {
        super(Properties.of().strength(1F).noOcclusion());
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(FACING);
    }

    /** FACING = 牌面朝向（字朝哪边）。放置时朝向玩家。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    /** 模型和版面都由方块实体渲染器画，原版模型渲染器这里不再出图（否则会画两遍）。 */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    /**
     * 碰撞箱只取柱子和牌面所在的那一格范围：牌子本身在 z 上超出 1 格，
     * 但碰撞箱跟着伸出格子外面的话会挡住相邻通道，所以按「整格宽、12/16 高、14/16 深」算。
     */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return IBlock.getVoxelShapeByDirection(0, 0, 1, 16, 12, 15, IBlock.getStatePropertySafe(state, FACING));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityTrdmLineGuideSign(pos, state);
    }

    @Override
    public Item asItem() {
        return Trdm.LINE_GUIDE_SIGN_ITEM;
    }

    @Override
    public InteractionResult use(BlockState state, Level world, BlockPos pos, Player player, InteractionHand hand,
                                 BlockHitResult hitResult) {
        // 刷子右键 → 导向牌设置界面（内容模式 / 箭头方向 / 勾线路）
        if (BlockTrdmPSDControl.isHoldingBrush(player)) {
            if (world.isClientSide && world.getBlockEntity(pos) instanceof TileEntityTrdmLineGuideSign) {
                top.xiaotang27.trdm.client.TrdmControlClient.openLineGuideSign(pos);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /**
     * 导向牌的方块实体：只存版面内容（模式 / 箭头方向 / 线路标签），几何全在模型里。
     * <p>
     * 线路标签复用吊板的编号块 {@link TrdmHeaderTextures.Badge}，这样牌面上的
     * 线路编号和既有吊板长得一模一样。
     */
    public static class TileEntityTrdmLineGuideSign extends BlockEntity {

        private int mode = DEFAULT_MODE;
        private boolean arrowRight;
        private final List<TrdmHeaderTextures.Badge> lines = new ArrayList<>();

        public TileEntityTrdmLineGuideSign(BlockPos pos, BlockState state) {
            super(Trdm.LINE_GUIDE_SIGN_BE, pos, state);
        }

        public int getMode() {
            return mode;
        }

        public boolean isArrowRight() {
            return arrowRight;
        }

        /** 返回不可变副本：渲染线程读、界面线程改，别让两边共享同一个 List。 */
        public List<TrdmHeaderTextures.Badge> getLines() {
            return List.copyOf(lines);
        }

        /** 一次性写入整份内容（界面每次改动都整份下发，省得处理增量同步）。 */
        public void setContent(int mode, boolean arrowRight, List<TrdmHeaderTextures.Badge> lines) {
            this.mode = mode;
            this.arrowRight = arrowRight;
            this.lines.clear();
            if (lines != null) {
                this.lines.addAll(lines);
            }
            markSynced();
        }

        /** 改完数据要标脏 + 让区块把新的块实体数据推给客户端，否则牌面不会自己刷新。 */
        private void markSynced() {
            setChanged();
            if (level instanceof ServerLevel serverLevel) {
                serverLevel.getChunkSource().blockChanged(worldPosition);
            }
        }

        @Override
        protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putInt(KEY_CONTENT_MODE, mode);
            tag.putBoolean(KEY_ARROW_RIGHT, arrowRight);
            final ListTag list = new ListTag();
            for (final TrdmHeaderTextures.Badge badge : lines) {
                final CompoundTag entry = new CompoundTag();
                entry.putInt("color", badge.color());
                entry.putString("cjk", badge.chineseName() == null ? "" : badge.chineseName());
                entry.putString("en", badge.englishName() == null ? "" : badge.englishName());
                list.add(entry);
            }
            tag.put(KEY_LINES, list);
        }

        @Override
        public void load(CompoundTag tag) {
            super.load(tag);
            mode = tag.contains(KEY_CONTENT_MODE) ? tag.getInt(KEY_CONTENT_MODE) : DEFAULT_MODE;
            arrowRight = tag.getBoolean(KEY_ARROW_RIGHT);
            lines.clear();
            final ListTag list = tag.getList(KEY_LINES, 10);
            for (int index = 0; index < list.size(); index++) {
                final CompoundTag entry = list.getCompound(index);
                final String cjk = entry.getString("cjk");
                final String en = entry.getString("en");
                if (cjk.isEmpty() && en.isEmpty()) {
                    continue;
                }
                lines.add(new TrdmHeaderTextures.Badge(entry.getInt("color"), cjk, en));
            }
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
}
