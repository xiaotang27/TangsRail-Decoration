package top.xiaotang27.trdm.client;

import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import top.xiaotang27.trdm.block.BlockTrdmPSDEndGate;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 端门开合角的客户端缓动：缓存角度按固定角速度追向量化目标角，使开关门和档位变化平滑过渡。
 * 拖动中完全跟手（{@link TrdmEndGateDrag}）并写回缓存，松手后从这里继续；缓存以铰链格坐标为键，久未访问即清理。
 */
public final class TrdmEndGateAnim {

    /** 缓动角速度（度/秒）。 */
    private static final float DEGREES_PER_SECOND = 220F;
    /** 单帧最多推进的毫秒数，避免首帧跳到位。 */
    private static final long MAX_FRAME_MS = 100L;
    /** 多久未访问即清理（毫秒）。 */
    private static final long STALE_MS = 10_000L;
    private static final int PRUNE_THRESHOLD = 128;

    private static final Map<BlockPos, Entry> CACHE = new HashMap<>();

    private TrdmEndGateAnim() {
    }

    private static final class Entry {
        private float angle;
        private long atMs;

        private Entry(float angle, long atMs) {
            this.angle = angle;
            this.atMs = atMs;
        }
    }

    /** 该格当前绘制角度（度，含缓动 / 拖动）。 */
    public static float angleDegrees(BlockState state, BlockPos pos) {
        final int step = BlockTrdmPSDEndGate.openStep(state);
        final float target = step / (float) BlockTrdmPSDEndGate.OPEN_STEPS * TrdmEndGateDrag.MAX_ANGLE;
        final long now = Util.getMillis();
        final Entry entry = CACHE.computeIfAbsent(pos.immutable(), key -> new Entry(0F, now));

        // 开关都朝目标角缓动（门扇完全由渲染器绘制，不会与静态玻璃重影）
        // 拖动中跟手并写回缓存，松手后从这里继续缓动
        if (TrdmEndGateDrag.indicatorAt(pos)) {
            final float drag = TrdmEndGateDrag.angleDegrees(state, pos);
            entry.angle = drag;
            entry.atMs = now;
            return drag;
        }

        final long dt = Math.min(MAX_FRAME_MS, Math.max(0L, now - entry.atMs));
        entry.atMs = now;
        final float maxDelta = DEGREES_PER_SECOND * dt / 1000F;
        final float delta = target - entry.angle;
        if (Math.abs(delta) <= maxDelta) {
            entry.angle = target;
        } else {
            entry.angle += Math.copySign(maxDelta, delta);
        }
        prune(now);
        return entry.angle;
    }

    /** 清理久未访问的条目。 */
    private static void prune(long now) {
        if (CACHE.size() < PRUNE_THRESHOLD) {
            return;
        }
        final Iterator<Map.Entry<BlockPos, Entry>> iterator = CACHE.entrySet().iterator();
        while (iterator.hasNext()) {
            if (now - iterator.next().getValue().atMs > STALE_MS) {
                iterator.remove();
            }
        }
    }
}
