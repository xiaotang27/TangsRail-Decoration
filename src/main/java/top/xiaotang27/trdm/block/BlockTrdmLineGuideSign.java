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

/** 站外线路导向牌：出入口 / 站厅的「◀ [地铁标志] 1号线 3号线」灯箱牌。模型与版面全由 RenderTrdmLineGuideSign 绘制，方块只留碰撞箱与少量状态；刷子右键打开设置界面选内容（线路标签 / 地铁 Metro）。 */
public class BlockTrdmLineGuideSign extends BaseEntityBlock {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /** 内容模式：0 = 线路导向（箭头 + 标志 + 线路标签），1 = 地铁 Metro。 */
    public static final String KEY_CONTENT_MODE = "content_mode";
    /**
     * 箭头位置：false = 正面观众看到箭头在右，true = 在左（贴图上半）。背面会烘左右镜像版面，两面箭头方向一致；NBT 键名沿用 arrow_right，但值存的是「正面所见箭头侧」的反向，以兼容旧存档。
     */
    public static final String KEY_ARROW_RIGHT = "arrow_right";
    /** 线路标签列表，顺序即绘制顺序。 */
    public static final String KEY_LINES = "lines";

    /** 默认「地铁 Metro」：刚放下的牌子就有内容，要线路再进界面勾选。 */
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

    /** 牌面朝向（字朝哪边），放置时朝向玩家。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    /** 模型与版面均由方块实体渲染器绘制，这里不出图以免画两遍。 */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    /** 碰撞箱只取柱子与牌面所在格内（整格宽、12/16 高、14/16 深）；牌子在 z 上超出 1 格，碰撞箱跟着伸出会挡相邻通道。 */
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
        // 刷子右键：打开导向牌设置（内容模式 / 箭头方向 / 勾线路）
        if (BlockTrdmPSDControl.isHoldingBrush(player)) {
            if (world.isClientSide && world.getBlockEntity(pos) instanceof TileEntityTrdmLineGuideSign) {
                top.xiaotang27.trdm.client.TrdmControlClient.openLineGuideSign(pos);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /** 导向牌方块实体：只存版面内容（模式 / 箭头方向 / 线路标签），几何全在模型里；线路标签复用吊板的编号块 {@link TrdmHeaderTextures.Badge}，与既有吊板样式一致。 */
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

        /** 返回不可变副本：渲染线程读、界面线程改，避免共享同一个 List。 */
        public List<TrdmHeaderTextures.Badge> getLines() {
            return List.copyOf(lines);
        }

        /** 整份写入内容：界面每次改动都全量下发，无需增量同步。 */
        public void setContent(int mode, boolean arrowRight, List<TrdmHeaderTextures.Badge> lines) {
            this.mode = mode;
            this.arrowRight = arrowRight;
            this.lines.clear();
            if (lines != null) {
                this.lines.addAll(lines);
            }
            markSynced();
        }

        /** 改完须标脏并让区块把新方块实体数据推给客户端，否则牌面不会刷新。 */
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
