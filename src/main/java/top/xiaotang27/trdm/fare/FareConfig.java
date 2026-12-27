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

/** 票务配置、规则与线路绑定，对应 FareJson；routeRules 键为“维度|线路 ID”、值为规则 ID，每条线路仅绑一条规则。 */
public final class FareConfig {

    public static final int SCHEMA_VERSION = 1;
    public static final String DEFAULT_DIMENSION = "minecraft:overworld";

    public enum Mode {
        /** MTR 原版：2 + |收费区差|。 */
        MTR_VANILLA,
        /** 自定义规则；未绑定线路回退原版。 */
        CUSTOM
    }

    /** 最短路径权重：区间数或里程（米）。 */
    public enum Metric {
        INTERVALS,
        DISTANCE
    }

    public int schemaVersion = SCHEMA_VERSION;
    public long revision;
    /** 票务总开关；新存档默认关闭，由管理员在票务系统页开启。 */
    public boolean enabled = false;
    public Mode mode = Mode.CUSTOM;
    public Metric metric = Metric.INTERVALS;
    public TimeBasis timeBasis = TimeBasis.SYSTEM;
    /** 每次换乘减免金额（分）；0 为不优惠。 */
    public long transferDiscountCents;
    /** 相邻分段同规则时合并计费，避免重复起步价。 */
    public boolean mergeSameRule = true;

    public final List<FareRule> rules = new ArrayList<>();
    public final Map<String, String> routeRules = new LinkedHashMap<>();
    public final List<PassRule> passRules = new ArrayList<>();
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

    /** ruleId 直接或间接引用的规则，不含自身，按首次出现顺序去重。 */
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

    public List<FareRule> rulesReferencing(String ruleId) {
        final List<FareRule> result = new ArrayList<>();
        for (final FareRule rule : rules) {
            if (!rule.id.equals(ruleId) && rule.referencedRuleIds().contains(ruleId)) {
                result.add(rule);
            }
        }
        return result;
    }

    /** 供“使用规则”积木运行期解析其他规则；visiting 记录调用链，缺失、停用或循环引用返回 null，该积木跳过。 */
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

    /** 线路绑定的规则；未绑定、已删除或停用时返回 null，报价回退 MTR 原版。 */
    public FareRule boundRule(String dimension, long routeId) {
        final FareRule rule = ruleById(routeRules.get(bindingKey(dimension, routeId)));
        return rule != null && rule.enabled ? rule : null;
    }

    /** 启用规则 maxFare 的最大值（分）；无规则为 0。 */
    public long maxFareCapCents() {
        long max = 0L;
        for (final FareRule rule : rules) {
            if (rule.enabled && !rule.isVanilla() && rule.maxFareCents > max) {
                max = rule.maxFareCents;
            }
        }
        return max;
    }

    /** 启用规则可能出现的最低票价（分），用于入闸判断余额是否够乘车；无规则时按原版 2 元。 */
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
            // 积木脚本以零区间、零里程试算最低票价；失败则按原版起步价。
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

    /** 原地覆盖为 other，保留引用使界面缓存的 rules 仍有效；供服务端同步快照。 */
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
