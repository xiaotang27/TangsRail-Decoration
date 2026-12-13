package top.xiaotang27.trdm.fare;

import top.xiaotang27.trdm.fare.script.RuleResolver;
import top.xiaotang27.trdm.fare.script.ScriptContext;
import top.xiaotang27.trdm.fare.script.ScriptRuntime;
import top.xiaotang27.trdm.ticket.PassRule;
import top.xiaotang27.trdm.ticket.TimeBasis;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 票务设置 + 规则 + 线路绑定。
 * <p>
 * 与 {@link FareJson} 对应；字段含义见 {@code TRDM票务系统实现规划.md} 第 4 章。
 * 一条线路只能绑定一条规则：{@link #routeRules} 的键是“维度|线路 ID”，值是该规则的 ID。
 */
public final class FareConfig {

    public static final int SCHEMA_VERSION = 1;
    public static final String DEFAULT_DIMENSION = "minecraft:overworld";

    /** 计费模式。 */
    public enum Mode {
        /** MTR 原版公式：2 + |收费区差|。 */
        MTR_VANILLA,
        /** 自定义规则；未绑定规则的线路仍回退 MTR 原版公式。 */
        CUSTOM
    }

    /** 求最短路径时的权重。 */
    public enum Metric {
        /** 区间数。 */
        INTERVALS,
        /** 里程（米）。 */
        DISTANCE
    }

    public int schemaVersion = SCHEMA_VERSION;
    public long revision;
    /** 总开关：新存档默认关闭，由管理员在「票务系统」页确认后开启（见设计文档 8.8）。 */
    public boolean enabled = false;
    public Mode mode = Mode.CUSTOM;
    public Metric metric = Metric.INTERVALS;
    /** 票务时间依据：系统时间或游戏内时间。 */
    public TimeBasis timeBasis = TimeBasis.SYSTEM;
    /** 每次换乘减多少钱（分）；0 = 不优惠。 */
    public long transferDiscountCents;
    /** 相邻分段使用同一规则时合并后再算，避免重复收起步价。 */
    public boolean mergeSameRule = true;

    public final List<FareRule> rules = new ArrayList<>();
    public final Map<String, String> routeRules = new LinkedHashMap<>();
    /** 可配置的通票模板（名称/售价/天数）。 */
    public final List<PassRule> passRules = new ArrayList<>();
    /** 交通卡优惠政策定义，只有 ID + 名称。 */
    public final List<DiscountPolicy> discountPolicies = new ArrayList<>();

    public static String bindingKey(String dimension, long routeId) {
        return (dimension == null || dimension.isBlank() ? DEFAULT_DIMENSION : dimension) + "|" + routeId;
    }

    public FareRule ruleById(String id) {
        if (id == null) {
            return null;
        }
        for (final FareRule rule : rules) {
            if (id.equals(rule.id)) {
                return rule;
            }
        }
        return null;
    }

    /** 直接或间接被 {@code ruleId} 引用的规则，不含自身，按首次出现顺序去重。 */
    public List<FareRule> transitiveRuleDependencies(String ruleId) {
        final List<FareRule> result = new ArrayList<>();
        collectRuleDependencies(ruleId, new LinkedHashSet<>(), result);
        return result;
    }

    private void collectRuleDependencies(String ruleId, Set<String> visiting, List<FareRule> result) {
        final FareRule rule = ruleById(ruleId);
        if (rule == null || !visiting.add(ruleId)) {
            return;
        }
        for (final String referencedId : rule.referencedRuleIds()) {
            final FareRule referenced = ruleById(referencedId);
            if (referenced != null && !result.contains(referenced)) {
                result.add(referenced);
                collectRuleDependencies(referencedId, visiting, result);
            }
        }
    }

    /** 直接引用 {@code ruleId} 的其他规则。 */
    public List<FareRule> rulesReferencing(String ruleId) {
        final List<FareRule> result = new ArrayList<>();
        for (final FareRule rule : rules) {
            if (!rule.id.equals(ruleId) && rule.referencedRuleIds().contains(ruleId)) {
                result.add(rule);
            }
        }
        return result;
    }

    /**
     * 供“使用规则”积木在运行期解析其他规则。
     * <p>
     * {@code visiting} 保存当前调用链；规则不存在、被停用或出现循环引用时返回 {@code null}，
     * 积木会被跳过而不会让整条规则报错。
     */
    public RuleResolver ruleResolver(Set<String> visiting) {
        return new RuleResolver() {
            @Override
            public Double resolve(String ruleId, ScriptContext context) {
                if (ruleId == null || ruleId.isBlank() || !visiting.add(ruleId)) {
                    return null;
                }
                try {
                    final FareRule referenced = ruleById(ruleId);
                    if (referenced == null || !referenced.enabled) {
                        return null;
                    }
                    long cents = referenced.baseFareCents(context.intervals(), context.meters(),
                            context.fromZone(), context.toZone(), context.routeId(),
                            context.routeName(), this);
                    if (referenced.maxFareCents > 0L && cents > referenced.maxFareCents) {
                        cents = referenced.maxFareCents;
                    }
                    return Math.max(0L, cents) / 100.0;
                } finally {
                    visiting.remove(ruleId);
                }
            }
        };
    }

    /**
     * 查线路绑定的规则。
     * <p>
     * 未绑定、绑到已删除的规则或规则被停用时返回 {@code null}，由报价引擎回退 MTR 原版公式。
     */
    public FareRule boundRule(String dimension, long routeId) {
        final FareRule rule = ruleById(routeRules.get(bindingKey(dimension, routeId)));
        return rule != null && rule.enabled ? rule : null;
    }

    /** 全局最高票价（分）：所有启用规则 {@code maxFare} 的最大值；没有规则时为 0。 */
    public long maxFareCapCents() {
        long max = 0L;
        for (final FareRule rule : rules) {
            if (rule.enabled && !rule.isVanilla() && rule.maxFareCents > max) {
                max = rule.maxFareCents;
            }
        }
        return max;
    }

    /**
     * 全网最低票价（分）：所有启用规则里可能出现的最低票价。
     * <p>
     * 入闸时用它判断“余额是否至少够坐一次车”；没有规则时按 MTR 原版起步价 2 元。
     */
    public long minimumFareCents() {
        long min = Long.MAX_VALUE;
        for (final FareRule rule : rules) {
            if (!rule.enabled || rule.isVanilla()) {
                continue;
            }
            long fare = switch (rule.kind) {
                case FLAT -> rule.flatFareCents;
                case INTERVAL_TABLE, DISTANCE_TABLE -> {
                    long lowest = Long.MAX_VALUE;
                    for (final FareRule.Tier tier : rule.tiers) {
                        lowest = Math.min(lowest, tier.fareCents());
                    }
                    yield lowest == Long.MAX_VALUE ? 0L : lowest;
                }
                case MTR_VANILLA -> FareEngine.VANILLA_BASE_CENTS;
                // 积木脚本按“零区间/零里程”试算一个最低票价；失败按原版起步价。
                case SCRIPT -> {
                    if (rule.script == null) {
                        yield FareEngine.VANILLA_BASE_CENTS;
                    }
                    try {
                        final Set<String> visiting = new HashSet<>();
                        visiting.add(rule.id);
                        final double yuan = ScriptRuntime.evaluate(rule.script,
                                new ScriptContext(0L, 0L, 0, 0), ruleResolver(visiting));
                        yield Math.max(0L, Math.round(yuan * 100.0));
                    } catch (RuntimeException exception) {
                        yield FareEngine.VANILLA_BASE_CENTS;
                    }
                }
            };
            min = Math.min(min, Math.max(0L, fare));
        }
        return min == Long.MAX_VALUE ? FareEngine.VANILLA_BASE_CENTS : min;
    }

    public void touch() {
        revision++;
    }

    /**
     * 用一个新配置覆盖当前对象（保留对象引用，界面上缓存的 {@code rules} 列表仍然有效）。
     * 用于服务端同步快照。
     */
    public void copyFrom(FareConfig other) {
        if (other == null || other == this) {
            return;
        }
        schemaVersion = other.schemaVersion;
        revision = other.revision;
        enabled = other.enabled;
        mode = other.mode;
        metric = other.metric;
        timeBasis = other.timeBasis;
        transferDiscountCents = other.transferDiscountCents;
        mergeSameRule = other.mergeSameRule;
        rules.clear();
        for (final FareRule rule : other.rules) {
            rules.add(rule.copy());
        }
        routeRules.clear();
        routeRules.putAll(other.routeRules);
        passRules.clear();
        for (final PassRule pass : other.passRules) {
            passRules.add(pass.copy());
        }
        discountPolicies.clear();
        for (final DiscountPolicy policy : other.discountPolicies) {
            discountPolicies.add(policy.copy());
        }
    }
}
