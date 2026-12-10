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
 * 让 MTR 列车按站台的「停车位置偏移」停车，而不是永远停在路径里那个固定点。
 * <p>
 * MTR 的停车点是路径里 {@code dwellTime > 0} 的那个 {@link PathData} 对应的
 * {@code distances[nextStoppingIndex]}：列车算制动距离时拿它减当前 {@code railProgress}，
 * 车头越过它时再强制把 {@code railProgress} 拉回这个值。所以只改一处不够 ——
 * 制动目标和到达判定必须一起挪，否则车会在原停车点被拽回去。
 * <p>
 * 这里在 {@code simulateTrain} 里把「对 {@code distances} 的 List.get」整体接住：
 * 只有当取的是 {@code nextStoppingIndex} 这个索引、对应站台有启用的偏移、且不是手动驾驶时，
 * 返回值才加上偏移。其它调用（读 {@code path}、循环线路的 repeatIndex、手动挡的强制停车点、
 * 路径最后一点）原样返回。服务端和客户端共用这段代码，所以两边算出来的车位置一致。
 * <p>
 * 偏移为负时列车停在站台停车点之前，离站时 {@code getNextStoppingIndex()} 会再次找到
 * 「前面还没到」的同一个站台，导致原地反复停站。这里在每 tick 末记住
 * {@code elapsedDwellTicks}，在 {@link Train#startUp} 开头判断「刚才确实是在站台停稳过」，
 * 再把下一站跳到这个站台之后 —— 列车因为前方区间被占用而在半路停的那次不会误跳。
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

    /** 上一 tick 结束时的停站计时；离站时用来看「刚才是真的在站台停过」还是「被区间挡住」。 */
    @Unique
    private float trdm$lastDwellTicks;

    /** 上一次按偏移停稳在哪个路径索引；只用来处理「停在站台前面」的离站。 */
    @Unique
    private int trdm$offsetStopIndex = -1;

    /**
     * 接住 {@code simulateTrain} 里所有对 {@code List} 的 get。
     * <p>
     * 没有按 ordinal 指定第几个调用点，是因为 MTR 改一版方法体 ordinal 就全错位；
     * 这里靠「列表是不是 distances + 索引是不是 nextStoppingIndex」来认停车目标，
     * 对 MTR 方法内部的其它 List.get 都是原样返回。
     */
    @Redirect(
            method = "simulateTrain(Lnet/minecraft/world/level/Level;FLmtr/data/Depot;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/List;get(I)Ljava/lang/Object;")
    )
    private Object trdm$offsetPlatformStopDistance(List<Object> list, int index) {
        final Object value = list.get(index);
        if ((Object) list != this.distances || this.isCurrentlyManual || this.transportMode.continuousMovement) {
            return value;
        }
        // 只认「当前要停的那个索引」；路径最后一点是线路终点，不能挪。
        if (index != this.nextStoppingIndex || index <= 0 || index >= this.path.size() - 1) {
            return value;
        }
        // 循环线路回卷 / 重复段用的是 repeatIndex，不要跟着偏移。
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

        // 车头已经到（或越过）这个偏移目标：记下站点，离站时用。
        if (this.railProgress >= target - 1.0E-6) {
            this.trdm$offsetStopIndex = index;
        }
        return target;
    }

    /**
     * 每 tick 开头留一份「上一 tick 的停站计时」，给 {@link Train#startUp} 判断用。
     * <p>
     * 放在开头而不是结尾，读档后也能用：列车重开时 {@code elapsedDwellTicks} 是从存档
     * 恢复的，第一 tick 还没走到结尾就可能在同一个 tick 里离站。
     */
    @Inject(method = "simulateTrain(Lnet/minecraft/world/level/Level;FLmtr/data/Depot;)V", at = @At("HEAD"))
    private void trdm$rememberDwellProgress(Level world, float ticksElapsed, mtr.data.Depot depot, CallbackInfo callbackInfo) {
        this.trdm$lastDwellTicks = this.elapsedDwellTicks;
    }

    /**
     * 列车从「停在站台前面」的位置离站时，跳过刚刚停过的那个站台，
     * 否则 {@code getNextStoppingIndex()} 会再次把它当成下一站。
     * <p>
     * 只有上一 tick 还在停站计时（{@code trdm$lastDwellTicks > 0}）才动手：列车被前方区间
     * 挡住而在中途停住时这个值是 0，不能把前方还没到的站台跳掉。
     */
    @Inject(method = "startUp(Lnet/minecraft/world/level/Level;IIZ)V", at = @At("HEAD"))
    private void trdm$skipPlatformLeftBehind(Level world, int trainCars, int trainSpacing, boolean isOppositeRail,
                                              CallbackInfo callbackInfo) {
        final int offsetStopIndex = this.trdm$offsetStopIndex;
        this.trdm$offsetStopIndex = -1;
        if (world == null || world.isClientSide() || this.isCurrentlyManual || this.trdm$lastDwellTicks <= 0) {
            return;
        }
        // 离站前 nextPlatformIndex 仍是刚才停的那个站台；Train.startUp 稍后才会把它改成新目标。
        final int departedIndex = this.nextPlatformIndex;
        if (departedIndex <= 0 || departedIndex >= this.path.size() || this.nextStoppingIndex != departedIndex) {
            return;
        }
        final long platformId = this.path.get(departedIndex).savedRailBaseId;
        // 正常情况下本 tick 停车时已经记下了索引；读档后索引没了，就用「停站计时 + 站台
        // 当前仍是负偏移」补一次，避免服务器在列车停站时重开后卡在原地反复停站。
        final PlatformStopOffsets.Entry entry = PlatformStopOffsets.entry(platformId);
        final boolean reloadedOffsetStop = offsetStopIndex != departedIndex
                && entry != null && entry.enabled() && entry.offsetHundredths() < 0;
        if (offsetStopIndex != departedIndex && !reloadedOffsetStop) {
            return;
        }
        // 只有停在了站台停车点之前才需要跳过；正向偏移时车头已经越过它，nextStoppingIndex 会自然前进。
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
