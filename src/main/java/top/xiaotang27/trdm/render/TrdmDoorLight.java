package top.xiaotang27.trdm.render;

import java.util.Map;
import java.util.WeakHashMap;

/** 屏蔽门警示灯：门运动时闪烁，停稳后按目标开度常亮。 */
final class TrdmDoorLight {

    /** 停稳后补闪的 tick 数，避免插值临界点抖动导致灯闪断。 */
    private static final int STOP_TAIL_TICKS = 2;

    private static final Map<Object, State> STATES = new WeakHashMap<>();

    private TrdmDoorLight() {
    }

    /** key 为门对应的方块实体；targetValue 是目标开度（0 = 关，MAX_OPEN_VALUE = 全开）。 */
    static boolean isOn(Object key, int targetValue, boolean moving, long gameTime) {
        final State state;
        synchronized (STATES) {
            state = STATES.computeIfAbsent(key, ignored -> new State());
        }

        if (moving) {
            state.movingUntil = gameTime + STOP_TAIL_TICKS;
        }
        final boolean blinking = moving || gameTime <= state.movingUntil;
        final boolean on = blinking ? isFlashOn(gameTime) : targetValue > 0;

        return on;
    }

    /** 每 10 tick 翻转一次（20 tick = 1 秒），亮灭各 0.5 秒。 */
    static boolean isFlashOn(long gameTime) {
        return (gameTime / 10L) % 2 == 0;
    }

    private static final class State {

        private long movingUntil;
    }
}
