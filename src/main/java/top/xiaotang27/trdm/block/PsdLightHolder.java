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

/** 门楣 / 延伸板方块实体各存一份的灯光数据：tube = 模型 1 墙上荧光灯管（门楣朝站台侧吊顶下）；top = 模型 2 / 3 顶部灯（朝轨道侧、底座贴天花板）；color = 模型 3 底座色（0xRRGGBB，仅 COLOR 有效，灯管始终白色自发光、不染色）。装灯后状态 lit 置位，按 ATTACHED_LIGHT_LEVEL 发光（独立墙灯 15 级）；两种灯分居门楣两侧、互不重叠，可共存。数据存方块实体而非方块状态：颜色为任意 24 位值，塞进状态会让状态数爆炸；BER 直接读方块实体画灯，无需按状态配模型。 */
public interface PsdLightHolder {

    /** 装在门楣 / 延伸板上的灯给方块的光照等级：独立墙灯 15，门楣取 13——15 / 14 级会被光照贴图钳成纯白，整面失暖色与明暗过渡；13 恰为上方隔两格一盏 15 级吸顶灯照到门楣的实际亮度，保留暖色渐变。 */
    int ATTACHED_LIGHT_LEVEL = 13;

    String KEY_TUBE_LIGHT = "psd_tube_light";
    String KEY_TOP_LIGHT = "psd_top_light";
    String KEY_TOP_LIGHT_COLOR = "psd_top_light_color";
    /** 颜色是否玩家手动设定：手动灯不跟随附近颜色。 */
    String KEY_TOP_LIGHT_COLOR_MANUAL = "psd_top_light_color_manual";
    /** 可染色灯没设置过颜色时的默认色（纯白）。 */
    int DEFAULT_COLOR = 0xFFFFFF;

    boolean hasTubeLight();

    void setTubeLight(boolean value);

    PsdLightKind topLight();

    int topLightColor();

    /** 颜色是否被玩家手动固定；否则跟随附近延伸板 / 门楣的颜色。 */
    boolean isTopLightColorManual();

    /** manualColor：true = 手动设色（不再跟随附近颜色），false = 继承附近颜色。 */
    void setTopLight(PsdLightKind kind, int rgb, boolean manualColor);

    default void setTopLight(PsdLightKind kind, int rgb) {
        setTopLight(kind, rgb, isTopLightColorManual());
    }

    /** 用附近传来的颜色覆盖，并清除手动标记。 */
    void inheritTopLightColor(int rgb);

    /** 设置颜色界面 / 网络包用：手动设色并固定，不再跟随。 */
    void setTopLightColor(int rgb);

    default boolean hasAnyLight() {
        return hasTubeLight() || topLight() != PsdLightKind.NONE;
    }

    /** 把颜色夹到 24 位，避免拆包或旧存档的越界值画成花屏。 */
    static int sanitizeColor(int rgb) {
        return rgb & 0xFFFFFF;
    }

    /** 改灯数据后必须调用：标脏方块实体、方块状态 lit 对齐「有没有灯」、通知区块重发方块实体数据。1.20.1 光照只读状态 lightLevel 不读方块实体，故 lit 决定发光；状态真变时 setBlock 触发光照重算。客户端本地预测也更新本地状态、不发包，之后以服务端广播为准。 */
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

    /** 把方块状态 lit 位对齐到「有没有灯」；已一致则不操作，只改灯色（灯仍亮）不会反复触发光照重算。 */
    static void applyLit(Level level, BlockPos pos, boolean lit) {
        final BlockState state = level.getBlockState(pos);
        if (!state.hasProperty(BlockStateProperties.LIT)
                || state.getValue(BlockStateProperties.LIT) == lit) {
            return;
        }
        level.setBlock(pos, state.setValue(BlockStateProperties.LIT, lit), Block.UPDATE_CLIENTS);
    }

    /** 拆掉这一格所有已装灯，按原物品掉回世界；可染色灯的颜色会丢失（物品不存颜色），重装为默认白色。返回是否真的拆了东西，未装灯返回 false，调用方继续原右键逻辑。 */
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
