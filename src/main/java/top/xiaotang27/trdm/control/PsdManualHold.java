package top.xiaotang27.trdm.control;

import mtr.block.BlockPSDAPGDoorBase;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 屏蔽门手动接管：保持开启或关闭（隔离）共用一套机制，门按 tick 逐步开合。 */
public final class PsdManualHold {

    /** 每隔这么多 tick 重扫门与装置，补新门并移除已拆门。 */
    private static final int RESCAN_INTERVAL = 600;

    private static final float STEP_PER_TICK = 1F / BlockPSDAPGDoorBase.MAX_OPEN_VALUE;

    /** 装置位置 → 接管状态；仅服务端内存，不持久化。 */
    private static final Map<GlobalPos, Entry> HELD = new HashMap<>();
    /** 被接管门的位置（含维度），供 Mixin O(1) 查询。 */
    private static final Set<GlobalPos> HELD_DOORS = new HashSet<>();

    private PsdManualHold() {
    }

    private static final class Entry {

        private final long platformId;
        private final List<BlockPos> doors = new ArrayList<>();
        /** true 开启，false 关闭（隔离）。 */
        private boolean open;
        /** 当前开度（0~1），每 tick 向目标靠一步。 */
        private float progress = -1F;
        /** 已交还控制，等门关完后移除记录。 */
        private boolean releaseWhenClosed;
        private int rescanTimer;

        private Entry(long platformId) {
            this.platformId = platformId;
        }
    }

    public static void registerServerTick() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (HELD.isEmpty()) {
                return;
            }
            final Iterator<Map.Entry<GlobalPos, Entry>> iterator = HELD.entrySet().iterator();
            while (iterator.hasNext()) {
                final Map.Entry<GlobalPos, Entry> mapEntry = iterator.next();
                final GlobalPos devicePos = mapEntry.getKey();
                final Entry entry = mapEntry.getValue();
                final ServerLevel world = server.getLevel(devicePos.dimension());
                if (world == null) {
                    iterator.remove();
                    refreshDoorIndex();
                    continue;
                }

                if (--entry.rescanTimer <= 0) {
                    entry.rescanTimer = RESCAN_INTERVAL;
                    // 装置被拆除：停止压门。
                    if (world.hasChunkAt(devicePos.pos()) && world.getBlockEntity(devicePos.pos()) == null) {
                        PsdDoorControl.apply(world, entry.doors, 0);
                        iterator.remove();
                        refreshDoorIndex();
                        continue;
                    }
                    final List<BlockPos> found = PsdDoorControl.findDoors(world, entry.platformId);
                    entry.doors.clear();
                    if (found != null) {
                        entry.doors.addAll(found);
                    }
                    entry.progress = sampleProgress(world, entry.doors);
                    refreshDoorIndex();
                }

                if (entry.doors.isEmpty()) {
                    continue;
                }
                if (entry.progress < 0F) {
                    entry.progress = sampleProgress(world, entry.doors);
                }

                    // 按 MTR 列车速度逐步开合，不瞬移。
                entry.progress = Mth.clamp(entry.progress + (entry.open ? STEP_PER_TICK : -STEP_PER_TICK), 0F, 1F);
                PsdDoorControl.apply(world, entry.doors, Math.round(entry.progress * BlockPSDAPGDoorBase.MAX_OPEN_VALUE));

                        // 交还后等门关完再移除，保证动画完整。
                if (entry.releaseWhenClosed && !entry.open && entry.progress <= 0F) {
                    iterator.remove();
                    refreshDoorIndex();
                }
            }
        });
    }

    /** 开始或更新接管，门从当前开度逐步趋向 open 状态。 */
    public static int hold(ServerLevel world, BlockPos devicePos, long platformId, List<BlockPos> doors, boolean open) {
        final Entry entry = HELD.computeIfAbsent(GlobalPos.of(world.dimension(), devicePos), key -> new Entry(platformId));
        entry.open = open;
        entry.releaseWhenClosed = false;
        entry.doors.clear();
        entry.doors.addAll(doors);
        entry.progress = sampleProgress(world, doors);
        refreshDoorIndex();
        return PsdDoorControl.apply(world, entry.doors, Math.round(entry.progress * BlockPSDAPGDoorBase.MAX_OPEN_VALUE));
    }

    /** 仅登记接管状态，门列表留待下 tick 扫描（区块重载后用）。 */
    public static void register(ServerLevel world, BlockPos devicePos, long platformId, boolean open) {
        final Entry entry = HELD.computeIfAbsent(GlobalPos.of(world.dimension(), devicePos), key -> new Entry(platformId));
        entry.open = open;
        entry.progress = -1F;
    }

    /** 结束接管并交还 MTR；closeDoors=true 时先逐步关门，关完再移除记录。 */
    public static int release(ServerLevel world, BlockPos devicePos, boolean closeDoors) {
        final GlobalPos key = GlobalPos.of(world.dimension(), devicePos);
        final Entry entry = HELD.get(key);
        if (entry == null) {
            return 0;
        }

        if (closeDoors && entry.progress > 0.001F) {
            // 保持关闭指令直至开度归零。
            entry.open = false;
            entry.releaseWhenClosed = true;
            return entry.doors.size();
        }

        HELD.remove(key);
        refreshDoorIndex();
        return closeDoors ? PsdDoorControl.apply(world, entry.doors, 0) : 0;
    }

    /** 该位置的门是否被接管（Mixin 用）；上下各查一格，门的任意半格都算。 */
    public static boolean isHeldDoor(Level world, BlockPos pos) {
        if (HELD_DOORS.isEmpty()) {
            return false;
        }
        final ResourceKey<Level> dimension = world.dimension();
        return HELD_DOORS.contains(GlobalPos.of(dimension, pos))
                || HELD_DOORS.contains(GlobalPos.of(dimension, pos.above()))
                || HELD_DOORS.contains(GlobalPos.of(dimension, pos.below()));
    }

    public static boolean isHolding(Level world, BlockPos devicePos) {
        return HELD.containsKey(GlobalPos.of(world.dimension(), devicePos));
    }

    private static void refreshDoorIndex() {
        HELD_DOORS.clear();
        for (final Map.Entry<GlobalPos, Entry> mapEntry : HELD.entrySet()) {
            final ResourceKey<Level> dimension = mapEntry.getKey().dimension();
            for (final BlockPos pos : mapEntry.getValue().doors) {
                HELD_DOORS.add(GlobalPos.of(dimension, pos));
            }
        }
    }

    private static float sampleProgress(ServerLevel world, List<BlockPos> doors) {
        for (final BlockPos pos : doors) {
            if (world.getBlockEntity(pos) instanceof BlockPSDAPGDoorBase.TileEntityPSDAPGDoorBase door) {
                return Mth.clamp(door.getOpenValue() / (float) BlockPSDAPGDoorBase.MAX_OPEN_VALUE, 0F, 1F);
            }
        }
        return 0F;
    }
}
