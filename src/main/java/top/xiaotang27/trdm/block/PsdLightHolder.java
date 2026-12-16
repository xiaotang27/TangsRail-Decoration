package top.xiaotang27.trdm.block;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import top.xiaotang27.trdm.Trdm;

/**
 * 门楣 / 延伸板方块实体上的灯光数据。两个方块实体（门楣的 {@code TileEntityTrdmPSDTop}、
 * 延伸板的 {@code TileEntityTrdmPSDExtension}）各存一份：
 * <ul>
 *     <li>{@code tube}：模型 1「墙上的荧光灯管」，贴装在门楣朝站台那一侧的吊顶下；</li>
 *     <li>{@code top}：模型 2 / 3 的顶部灯，贴装在门楣朝轨道那一侧、底座贴天花板；</li>
 *     <li>{@code color}：模型 3 的<b>底座</b>颜色（0xRRGGBB），只对 {@link PsdLightKind#COLOR} 有意义。
 *         灯管本身始终是白色自发光，不跟着染色。</li>
 * </ul>
 * 装在任何一种载体上时，方块状态的 {@code lit} 位会被置上，方块按
 * {@link #ATTACHED_LIGHT_LEVEL} 发光（独立放置的墙灯是 15 级，见 {@link BlockTrdmWallLight}）。
 * <p>
 * 两种灯在模型上分别位于门楣的两侧，互不重叠，所以可以同时存在。
 * <p>
 * 数据存在方块实体里而不是方块状态里：颜色是任意 24 位值，塞进方块状态会让门楣的状态数爆炸；
 * 渲染端用 BER 读方块实体画灯，也就不需要给每一组状态配一个模型。
 */
public interface PsdLightHolder {

    /**
     * 装在门楣 / 延伸板上的灯给所在方块的光照等级。
     * <p>
     * 独立放置的墙灯是 15 级；装到门楣上时取 13 级：15 级（以及 14 级）在光照贴图里会被钳成纯白，
     * 门楣整面跟着变白、失去暖色和明暗过渡，看起来像「整块门楣自己在发光」。13 级正好是
     * 门楣上方隔两格放一盏 15 级吸顶灯时门楣实际吃到的亮度，能保留自然的暖色和渐变。
     */
    int ATTACHED_LIGHT_LEVEL = 13;

    String KEY_TUBE_LIGHT = "psd_tube_light";
    String KEY_TOP_LIGHT = "psd_top_light";
    String KEY_TOP_LIGHT_COLOR = "psd_top_light_color";
    /** 颜色是不是玩家手动设过：手动的灯不跟随附近的颜色。 */
    String KEY_TOP_LIGHT_COLOR_MANUAL = "psd_top_light_color_manual";
    /** 可染色灯没设置过颜色时的默认色（纯白）。 */
    int DEFAULT_COLOR = 0xFFFFFF;

    boolean hasTubeLight();

    void setTubeLight(boolean value);

    PsdLightKind topLight();

    int topLightColor();

    /** 颜色是否被玩家手动固定；没手动设过的灯会跟随附近延伸板 / 门楣的颜色。 */
    boolean isTopLightColorManual();

    /**
     * @param manualColor true = 手动设置的颜色（不再跟随附近颜色）；
     *                    false = 从附近颜色继承来的
     */
    void setTopLight(PsdLightKind kind, int rgb, boolean manualColor);

    default void setTopLight(PsdLightKind kind, int rgb) {
        setTopLight(kind, rgb, isTopLightColorManual());
    }

    /** 颜色传染：用附近传过来的颜色覆盖，并把「手动」标记清掉。 */
    void inheritTopLightColor(int rgb);

    /** 设置颜色界面 / 网络包用：手动设色，固定下来不再跟随。 */
    void setTopLightColor(int rgb);

    default boolean hasAnyLight() {
        return hasTubeLight() || topLight() != PsdLightKind.NONE;
    }

    /** 把颜色夹到 24 位；拆包 / 旧存档里的越界值不会画成花屏。 */
    static int sanitizeColor(int rgb) {
        return rgb & 0xFFFFFF;
    }

    /**
     * 改了灯的数据之后必须调一次：方块实体标脏 + 把方块状态的 {@code lit} 位对齐到「有没有灯」+
     * 通知这个区块重发方块实体数据。{@code lit} 位决定方块是否发光（1.20.1 的光照引擎
     * 只认方块状态里的 lightLevel，不读方块实体）；状态真的变化时 {@code setBlock} 会触发光照重算。
     * 客户端本地预测时同样更新本地状态，不会向服务端发包（服务端随后会广播权威状态）。
     */
    static void markLightChanged(BlockEntity blockEntity) {
        blockEntity.setChanged();
        final Level level = blockEntity.getLevel();
        if (level == null) {
            return;
        }
        final BlockPos pos = blockEntity.getBlockPos();
        final boolean lit = blockEntity instanceof PsdLightHolder holder && holder.hasAnyLight();
        applyLit(level, pos, lit);
        if (level instanceof ServerLevel serverLevel) {
            serverLevel.getChunkSource().blockChanged(pos);
        }
    }

    /**
     * 把方块状态的 {@code lit} 位对齐到「有没有灯」。状态已经一致时什么都不做，
     * 这样只改灯色（灯还亮着）不会反复触发光照重算。
     */
    static void applyLit(Level level, BlockPos pos, boolean lit) {
        final BlockState state = level.getBlockState(pos);
        if (!state.hasProperty(BlockStateProperties.LIT)
                || state.getValue(BlockStateProperties.LIT) == lit) {
            return;
        }
        level.setBlock(pos, state.setValue(BlockStateProperties.LIT, lit), Block.UPDATE_CLIENTS);
    }

    /**
     * 拆除这一格门楣 / 延伸板上已经装好的灯：能拆的都拆下来，按原物品掉回世界。
     * 可染色灯拆下来后颜色丢失（物品本身不存颜色），重新装回去时是默认白色。
     *
     * @return 是否真的拆了东西（没装灯返回 false，调用方继续走原来的右键逻辑）
     */
    static boolean removeLights(Level level, BlockPos pos) {
        if (level.isClientSide || !(level.getBlockEntity(pos) instanceof PsdLightHolder holder)) {
            return false;
        }
        boolean removed = false;
        if (holder.hasTubeLight()) {
            holder.setTubeLight(false);
            Block.popResource(level, pos, new ItemStack(Trdm.WALL_LIGHT_ITEM));
            removed = true;
        }
        final PsdLightKind top = holder.topLight();
        if (top != PsdLightKind.NONE) {
            final int color = holder.topLightColor();
            holder.setTopLight(PsdLightKind.NONE, color);
            Block.popResource(level, pos, new ItemStack(
                    top == PsdLightKind.COLOR ? Trdm.PSD_TOP_LIGHT_COLOR_ITEM : Trdm.PSD_TOP_LIGHT_ITEM));
            removed = true;
        }
        return removed;
    }
}
