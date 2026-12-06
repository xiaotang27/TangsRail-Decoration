package top.xiaotang27.trdm.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.board.SignDocument;

/**
 * 立式信息牌：模型（方座 + 立杆 + 斜面板）外壳由 {@code RenderTrdmStandingInfoBoard} 画，
 * 面板上的动态贴图由刷子右键打开的编辑器生成。
 *
 * <p>方块本身是 {@link RenderShape#INVISIBLE}：外壳和面板都在 BER 里画，
 * 这样面板才能按方块朝向取到模型 {@code dttt} 元素的四边形（主规划 §8）。
 *
 * <p>方块实体只存一份 JSON 文档 + 修订号；服务端校验后递增 rev 并走块实体同步，
 * 客户端 rev 一变就重烘贴图。
 */
public class BlockTrdmStandingInfoBoard extends BaseEntityBlock {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    /** 文档 JSON（≤8 KiB）与修订号。 */
    public static final String KEY_DOCUMENT = "doc";
    public static final String KEY_REV = "rev";

    public BlockTrdmStandingInfoBoard() {
        super(Properties.of().strength(1F).noOcclusion());
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(FACING);
    }

    /** 牌面朝向玩家（和线路导向牌一致）。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    /**
     * 方座 + 立杆在格内；斜面板在方块上方（模型 y 到 21.3 像素），
     * 必须一起算进 shape，否则玩家瞄着牌面右键时射线打不到方块、刷子开不了界面。
     * 牌面按模型包围盒给一个 0.5 见方的盒子，四个朝向都盖得住。
     */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return Shapes.or(box(5.8D, 0D, 5.8D, 10.2D, 16D, 10.2D),
                box(4D, 16D, 4D, 12D, 21.5D, 12D));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityTrdmStandingInfoBoard(pos, state);
    }

    @Override
    public Item asItem() {
        return Trdm.STANDING_INFO_BOARD_ITEM;
    }

    /** 刷子右键 → 编辑界面；空手右键不拦截。 */
    @Override
    public InteractionResult use(BlockState state, Level world, BlockPos pos, Player player, InteractionHand hand,
                                 BlockHitResult hitResult) {
        if (BlockTrdmPSDControl.isHoldingBrush(player)) {
            if (world.isClientSide && world.getBlockEntity(pos) instanceof TileEntityTrdmStandingInfoBoard) {
                top.xiaotang27.trdm.client.TrdmControlClient.openStandingInfoBoard(pos);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /** 文档 + rev；内容校验在 {@link #setDocument(String)}。 */
    public static class TileEntityTrdmStandingInfoBoard extends BlockEntity {

        private String document = "";
        private int rev;
        /** 文档内容指纹（SHA-256）：内容相同的牌共享同一张烘焙贴图。 */
        private String contentKey;

        public TileEntityTrdmStandingInfoBoard(BlockPos pos, BlockState state) {
            super(Trdm.STANDING_INFO_BOARD_BE, pos, state);
        }

        public String getDocumentJson() {
            return document;
        }

        /** 给编辑器用的副本；解析不了就给一张空文档，不抛异常。 */
        public SignDocument getDocument() {
            final SignDocument parsed = SignDocument.parse(document);
            return parsed == null ? new SignDocument() : parsed;
        }

        public int getRev() {
            return rev;
        }

        /**
         * 内容指纹：SHA-256(document)。同样的文档（比如同一个模板放的很多牌）
         * 会命中同一张烘焙贴图，避免每块牌各烘一张 540×384。
         */
        public String getContentKey() {
            if (contentKey == null) {
                contentKey = hash(document);
            }
            return contentKey;
        }

        private static String hash(final String text) {
            try {
                final MessageDigest digest = MessageDigest.getInstance("SHA-256");
                final byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
                final StringBuilder builder = new StringBuilder(bytes.length * 2);
                for (final byte value : bytes) {
                    builder.append(Character.forDigit(value >> 4 & 0xF, 16));
                    builder.append(Character.forDigit(value & 0xF, 16));
                }
                return builder.toString();
            } catch (final Exception e) {
                // 理论上不会发生；退化到长度+哈希，至少还能用
                return "fallback:" + text.length() + ":" + Integer.toHexString(text.hashCode());
            }
        }

        /**
         * 服务端写入口：再 sanitize 一次并卡 8 KiB，rev 自增后同步给客户端。
         * 客户端不应直接调用（编辑器改的是副本，走 C2S 包）。
         */
        public void setDocument(final String json) {
            final SignDocument parsed = SignDocument.parse(json);
            if (parsed == null) {
                return;
            }
            parsed.sanitize();
            if (!parsed.isWithinSizeLimit()) {
                return;
            }
            document = parsed.toJsonString();
            contentKey = null;
            rev++;
            markSynced();
        }

        private void markSynced() {
            setChanged();
            if (level instanceof ServerLevel serverLevel) {
                serverLevel.getChunkSource().blockChanged(worldPosition);
            }
        }

        @Override
        protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putString(KEY_DOCUMENT, document);
            tag.putInt(KEY_REV, rev);
        }

        @Override
        public void load(CompoundTag tag) {
            super.load(tag);
            document = tag.getString(KEY_DOCUMENT);
            rev = tag.getInt(KEY_REV);
            contentKey = null;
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
