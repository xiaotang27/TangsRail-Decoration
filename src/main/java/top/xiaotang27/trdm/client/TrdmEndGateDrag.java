package top.xiaotang27.trdm.client;

import mtr.block.IBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import top.xiaotang27.trdm.block.BlockTrdmPSDEndGate;

/**
 * 端门「按住右键向下拖动调开度」的客户端状态机：短按切换开关（0 档 ↔ 满档），向下拖开大、向上拖关小，
 * 松手落到最近的 1/15 档（状态共 16 档）；免潜行，潜行 + 刷子仍打开屏蔽门外观设置。
 * 拖动期间 {@code MouseHandlerTurnMixin} 截取 {@code MouseHandler#turnPlayer} 的位移喂给 {@link #onMouseDelta}，不再转视角。
 * 连续角度由客户端 tick 按累积位移计算；方块状态仅 16 档，靠原版同步，无需额外网络通道。
 */
public final class TrdmEndGateDrag {

    /** 满开角（度）。 */
    public static final float MAX_ANGLE = 90F;
    private static final double PIXELS_PER_FULL_ANGLE = 200D;
    private static final double DRAG_THRESHOLD_PX = 4D;
    /** 端门合并段最大宽度（格），须与渲染端 MAX_RUN 一致。 */
    private static final int MAX_RUN = 64;

    /** 按住的方块位置；null 表示未按住。 */
    private static BlockPos pressPos;
    private static float pressAngle;
    /** 连续开度角（度，0~90），渲染端直接使用。 */
    private static float angle;
    private static double accumulatedPx;
    private static boolean dragging;
    private static int lastSentStep;

    private TrdmEndGateDrag() {
    }

    /** 右键按下开始跟踪；同一格重复触发则忽略。 */
    public static void begin(BlockPos pos, BlockState state) {
        if (pressPos != null && pressPos.equals(pos)) {
            return;
        }
        pressPos = pos.immutable();
        final int step = BlockTrdmPSDEndGate.openStep(state);
        pressAngle = step / (float) BlockTrdmPSDEndGate.OPEN_STEPS * MAX_ANGLE;
        angle = pressAngle;
        accumulatedPx = 0D;
        dragging = false;
        lastSentStep = step;
    }

    /** 右键按住期间为 true，此时锁定视角。 */
    public static boolean isPressing() {
        return pressPos != null;
    }

    public static boolean dragging() {
        return dragging && pressPos != null;
    }

    /** 当前开度进度（0~1），未拖动时返回 -1。 */
    public static float progress() {
        if (!dragging || pressPos == null) {
            return -1F;
        }
        return Math.max(0F, Math.min(1F, angle / MAX_ANGLE));
    }

    /** 鼠标位移（像素，y 向下为正）：向下拖 dy > 0 时开度增大。 */
    public static void onMouseDelta(double dx, double dy) {
        if (pressPos == null) {
            return;
        }
        accumulatedPx += Math.abs(dy);
        if (!dragging && accumulatedPx > DRAG_THRESHOLD_PX) {
            dragging = true;
        }
        if (!dragging) {
            return;
        }
        final float deltaAngle = (float) (dy / PIXELS_PER_FULL_ANGLE * MAX_ANGLE);
        angle = Math.max(0F, Math.min(MAX_ANGLE, angle + deltaAngle));
    }

    /** 显示角度（度）：拖动中的段返回连续角度，其余返回方块状态量化角。 */
    public static float angleDegrees(BlockState state, BlockPos renderedPos) {
        final float quantised = BlockTrdmPSDEndGate.openStep(state)
                / (float) BlockTrdmPSDEndGate.OPEN_STEPS * MAX_ANGLE;
        if (!dragging || pressPos == null) {
            return quantised;
        }
        return sameRun(renderedPos, pressPos) ? angle : quantised;
    }

    public static boolean indicatorAt(BlockPos renderedPos) {
        return dragging && pressPos != null && sameRun(renderedPos, pressPos);
    }

    /** 每客户端 tick：拖动中按档位变化同步，松手时提交。 */
    public static void tick(Minecraft client) {
        if (pressPos == null) {
            return;
        }
        final Level level = client.level;
        if (level == null || client.player == null) {
            reset();
            return;
        }
        // 按住期间方块被拆除或替换则放弃
        final BlockState state = level.getBlockState(pressPos);
        if (!(state.getBlock() instanceof BlockTrdmPSDEndGate)) {
            reset();
            return;
        }

        if (client.mouseHandler.isRightPressed()) {
            if (dragging) {
                final int step = quantise(angle);
                if (step != lastSentStep) {
                    lastSentStep = step;
                    TrdmControlClient.sendEndGateOpen(pressPos, step);
                }
            }
            return;
        }

        if (dragging) {
            TrdmControlClient.sendEndGateOpen(pressPos, quantise(angle));
        } else {
            final int current = BlockTrdmPSDEndGate.openStep(state);
            TrdmControlClient.sendEndGateOpen(pressPos,
                    current > 0 ? 0 : BlockTrdmPSDEndGate.OPEN_STEPS);
        }
        reset();
    }

    /** 连续角度四舍五入为状态档位。 */
    private static int quantise(float degrees) {
        final int step = Math.round(degrees / MAX_ANGLE * BlockTrdmPSDEndGate.OPEN_STEPS);
        return Math.max(0, Math.min(BlockTrdmPSDEndGate.OPEN_STEPS, step));
    }

    private static void reset() {
        pressPos = null;
        dragging = false;
        accumulatedPx = 0D;
    }

    /** 两格是否同属一段端门（同方块、同朝向、沿门排相连）；合并段是一扇门，拖动任一格时整段都显示连续角度。 */
    private static boolean sameRun(BlockPos a, BlockPos b) {
        final Level level = Minecraft.getInstance().level;
        if (level == null) {
            return false;
        }
        final BlockState state = level.getBlockState(b);
        if (!(state.getBlock() instanceof BlockTrdmPSDEndGate)) {
            return false;
        }
        final Direction facing = IBlock.getStatePropertySafe(state, HorizontalDirectionalBlock.FACING);
        if (!(level.getBlockState(a).getBlock() instanceof BlockTrdmPSDEndGate)
                || IBlock.getStatePropertySafe(level.getBlockState(a), HorizontalDirectionalBlock.FACING) != facing) {
            return false;
        }
        for (final Direction direction : new Direction[]{facing.getClockWise(), facing.getCounterClockWise()}) {
            BlockPos current = b;
            for (int i = 1; i <= MAX_RUN; i++) {
                current = current.relative(direction);
                final BlockState next = level.getBlockState(current);
                if (!(next.getBlock() instanceof BlockTrdmPSDEndGate)
                        || IBlock.getStatePropertySafe(next, HorizontalDirectionalBlock.FACING) != facing) {
                    break;
                }
                if (current.equals(a)) {
                    return true;
                }
            }
        }
        return a.equals(b);
    }
}
