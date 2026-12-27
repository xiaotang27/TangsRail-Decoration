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
 * 立式信息牌：外壳（方座 + 立杆 + 斜面板）由 RenderTrdmStandingInfoBoard 绘制，面板动态贴图由刷子右键打开的编辑器生成。
 * 方块为 RenderShape.INVISIBLE：外壳与面板都在 BER 绘制，才能按朝向取到模型 dttt 元素的四边形。
 * 方块实体只存一份 JSON 文档 + 修订号；服务端校验后递增 rev 并同步方块实体，客户端 rev 一变就重烘贴图。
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

    /** 牌面朝向玩家，与线路导向牌一致。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    /** 方座 + 立杆在格内，斜面板伸到方块上方（模型 y 至 21.3 像素），必须一起计入 shape，否则瞄准牌面右键时射线打不到、刷子开不了界面；牌面用模型包围盒的 0.5 见方盒子，四朝向都盖得住。 */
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

    /** 刷子右键打开编辑界面；空手右键不拦截。 */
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

    /** 存文档与 rev；内容校验见 setDocument。 */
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

        /** 给编辑器用的副本；解析失败返回空文档，不抛异常。 */
        public SignDocument getDocument() {
            final SignDocument parsed = SignDocument.parse(document);
            return parsed == null ? new SignDocument() : parsed;
        }

        public int getRev() {
            return rev;
        }

        /** 内容指纹 SHA-256(document)：相同文档（如同一模板放的许多牌）命中同一张烘焙贴图，避免每块各烘一张 540×384。 */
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
                // 理论上不会发生；退化到长度 + 哈希，至少可用
                return "fallback:" + text.length() + ":" + Integer.toHexString(text.hashCode());
            }
        }

        /** 服务端写入口：再 sanitize 并校验 8 KiB 上限，rev 自增后同步客户端；客户端勿直接调用（编辑器改副本，经 C2S 包提交）。 */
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
