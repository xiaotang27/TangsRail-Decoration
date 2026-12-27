package top.xiaotang27.trdm.mixin;

import mtr.data.Train;
import mtr.data.TransportMode;
import mtr.path.PathData;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.xiaotang27.trdm.control.PlatformStopOffsets;

import java.util.List;

/**
 * 让 MTR 按站台的「停车位置偏移」停车：路径中 {@code dwellTime > 0} 的 {@link PathData} 对应的 distances[nextStoppingIndex] 同时决定制动距离与车头越过后的 railProgress 回拉，故制动目标与到达判定必须一起偏移，否则会被拽回原停车点。
 * 这里接住 simulateTrain 对 distances 的 List.get：仅当前停车索引、对应站台已启用偏移且非手动驾驶时加偏移，其余调用原样返回；服务端与客户端共用，车位置一致。
 * 负偏移时车停在停车点之前，离站时 getNextStoppingIndex() 会再次选中这个「还没到」的站台而原地反复停站。故 {@link Train#startUp} 依据上一 tick 记下的 elapsedDwellTicks 确认刚在站台停稳过，再把下一站跳到该站之后；被前车挡住而半路停车的不会误跳。
 */
@Mixin(Train.class)
public abstract class TrainStopOffsetMixin {

    @Shadow
    @Final
    public List<PathData> path;

    @Shadow
    @Final
    protected List<Double> distances;

    @Shadow
    @Final
    public TransportMode transportMode;

    @Shadow
    protected int nextStoppingIndex;

    @Shadow
    protected double railProgress;

    @Shadow
    protected boolean isCurrentlyManual;

    @Shadow
    @Final
    protected int repeatIndex1;

    @Shadow
    @Final
    protected int repeatIndex2;

    @Shadow
    protected int nextPlatformIndex;

    @Shadow
    protected float elapsedDwellTicks;

    /** 上一 tick 末的停站计时，用于区分「在站台停稳」与「被区间挡住」。 */
    @Unique
    private float trdm$lastDwellTicks;

    /** 上次按偏移停稳的路径索引，只用于「停在站台前」的离站。 */
    @Unique
    private int trdm$offsetStopIndex = -1;

    /** 接住 simulateTrain 的所有 List.get；不用 ordinal 指定调用点（MTR 改方法体就会错位），靠列表与索引识别停车目标。 */
    @Redirect(
            method = "simulateTrain(Lnet/minecraft/world/level/Level;FLmtr/data/Depot;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/List;get(I)Ljava/lang/Object;")
    )
    private Object trdm$offsetPlatformStopDistance(List<Object> list, int index) {
        final Object value = list.get(index);
        if ((Object) list != this.distances || this.isCurrentlyManual || this.transportMode.continuousMovement) {
            return value;
        }
        // 只偏移当前停车索引；路径末点是终点，不能挪。
        if (index != this.nextStoppingIndex || index <= 0 || index >= this.path.size() - 1) {
            return value;
        }
        // 循环线回卷 / 重复段用 repeatIndex，不偏移。
        if (index == this.repeatIndex1 || index == this.repeatIndex2 || index == this.repeatIndex1 - 1) {
            return value;
        }
        final long platformId = this.path.get(index).savedRailBaseId;
        if (platformId == 0) {
            return value;
        }
        final double offset = PlatformStopOffsets.effectiveOffset(platformId);
        if (offset == 0) {
            return value;
        }

        final double original = (Double) value;
        final double target = PlatformStopOffsets.offsetStopDistance(original, offset,
                this.distances.get(this.distances.size() - 1));

        // 车头已到或越过偏移目标：记下站点供离站用。
        if (this.railProgress >= target - 1.0E-6) {
            this.trdm$offsetStopIndex = index;
        }
        return target;
    }

    /** 每 tick 开头备份上一 tick 的停站计时，供 {@link Train#startUp} 判断：elapsedDwellTicks 读档时由存档恢复，放开头才不会漏掉首 tick 就可能发生的离站。 */
    @Inject(method = "simulateTrain(Lnet/minecraft/world/level/Level;FLmtr/data/Depot;)V", at = @At("HEAD"))
    private void trdm$rememberDwellProgress(Level world, float ticksElapsed, mtr.data.Depot depot, CallbackInfo callbackInfo) {
        this.trdm$lastDwellTicks = this.elapsedDwellTicks;
    }

    /** 从「停在站台前」离站时跳过刚停过的站台，否则 getNextStoppingIndex() 会再次选中它。仅当上一 tick 仍在停站计时（trdm$lastDwellTicks > 0）才生效：被前方区间挡住而中途停车时该值为 0，不能误跳未到的站台。 */
    @Inject(method = "startUp(Lnet/minecraft/world/level/Level;IIZ)V", at = @At("HEAD"))
    private void trdm$skipPlatformLeftBehind(Level world, int trainCars, int trainSpacing, boolean isOppositeRail,
                                              CallbackInfo callbackInfo) {
        final int offsetStopIndex = this.trdm$offsetStopIndex;
        this.trdm$offsetStopIndex = -1;
        if (world == null || world.isClientSide() || this.isCurrentlyManual || this.trdm$lastDwellTicks <= 0) {
            return;
        }
        // 离站前 nextPlatformIndex 仍是刚停的站台，Train.startUp 稍后才更新。
        final int departedIndex = this.nextPlatformIndex;
        if (departedIndex <= 0 || departedIndex >= this.path.size() || this.nextStoppingIndex != departedIndex) {
            return;
        }
        final long platformId = this.path.get(departedIndex).savedRailBaseId;
        // 正常停车本 tick 已记下索引；读档后索引丢失，则用「停站计时 + 仍为负偏移」补判，避免重开后原地反复停站。
        final PlatformStopOffsets.Entry entry = PlatformStopOffsets.entry(platformId);
        final boolean reloadedOffsetStop = offsetStopIndex != departedIndex
                && entry != null && entry.enabled() && entry.offsetHundredths() < 0;
        if (offsetStopIndex != departedIndex && !reloadedOffsetStop) {
            return;
        }
        // 仅在停车点之前才需跳过；正向偏移时车头已越过，nextStoppingIndex 会自然前进。
        if (this.railProgress > this.distances.get(departedIndex) + 1.0E-3) {
            return;
        }
        int nextIndex = departedIndex + 1;
        while (nextIndex < this.path.size() && this.path.get(nextIndex).dwellTime <= 0) {
            nextIndex++;
        }
        this.nextStoppingIndex = Math.min(nextIndex, this.path.size() - 1);
    }
}
