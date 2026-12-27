package top.xiaotang27.trdm.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * 可染色顶部灯的「颜色传染」：新装的灯继承相邻连通的门楣 / 延伸板上最近一盏可染色灯的颜色；玩家在「设置颜色」里改过的灯标为手动、不再跟随；手动改色会把新颜色传给连通的非手动灯，遇到手动灯即停，不越过单独定制的颜色。
 * 连通只看门楣 / 延伸板方块本身（六方向相邻），因此拐角、直段、端墙段都能串起来。
 */
public final class PsdLightColors {

    /** 单次搜索上限，防止超长门排一次扫描过多。 */
    private static final int MAX_VISITED = 256;

    private PsdLightColors() {
    }

    /** 找连通范围内最近一盏可染色灯的颜色，没有则返回默认白色。 */
    public static int findNearbyColor(Level level, BlockPos origin) {
        final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        final Set<BlockPos> seen = new HashSet<>();
        enqueueNeighbours(origin, queue);
        while (!queue.isEmpty() && seen.size() < MAX_VISITED) {
            final BlockPos pos = queue.poll();
            if (!seen.add(pos)) {
                continue;
            }
            if (!isLightBoard(level, pos)) {
                continue;
            }
            if (level.getBlockEntity(pos) instanceof PsdLightHolder holder
                    && holder.topLight() == PsdLightKind.COLOR) {
                return holder.topLightColor();
            }
            enqueueNeighbours(pos, queue);
        }
        return PsdLightHolder.DEFAULT_COLOR;
    }

    /** 把手动设定的颜色传给连通的非手动可染色灯；手动灯是边界，不改也不穿过。只在服务端调用，客户端等方块实体同步。 */
    public static void propagate(Level level, BlockPos origin, int rgb) {
        if (level.isClientSide) {
            return;
        }
        final int color = PsdLightHolder.sanitizeColor(rgb);
        final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        final Set<BlockPos> seen = new HashSet<>();
        enqueueNeighbours(origin, queue);
        while (!queue.isEmpty() && seen.size() < MAX_VISITED) {
            final BlockPos pos = queue.poll();
            if (!seen.add(pos)) {
                continue;
            }
            if (!isLightBoard(level, pos)) {
                continue;
            }
            if (level.getBlockEntity(pos) instanceof PsdLightHolder holder) {
                if (holder.topLight() == PsdLightKind.COLOR) {
                    if (holder.isTopLightColorManual()) {
                        // 手动灯是边界：不改它，也不越过它
                        continue;
                    }
                    holder.inheritTopLightColor(color);
                }
            }
            enqueueNeighbours(pos, queue);
        }
    }

    private static boolean isLightBoard(Level level, BlockPos pos) {
        final net.minecraft.world.level.block.Block block = level.getBlockState(pos).getBlock();
        return block instanceof BlockTrdmPSDTop || block instanceof BlockTrdmPSDExtension;
    }

    private static void enqueueNeighbours(BlockPos pos, ArrayDeque<BlockPos> queue) {
        for (final Direction direction : Direction.values()) {
            queue.add(pos.relative(direction));
        }
    }
}
