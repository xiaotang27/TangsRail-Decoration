package top.xiaotang27.trdm.fare;

import top.xiaotang27.trdm.fare.script.FareScript;
import top.xiaotang27.trdm.fare.script.ScriptContext;
import top.xiaotang27.trdm.fare.script.ScriptNode;
import top.xiaotang27.trdm.fare.script.ScriptRuntime;
import top.xiaotang27.trdm.fare.script.ScriptTier;
import top.xiaotang27.trdm.fare.script.Scripts;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 计费规则：金额统一用分（long）；不持有玩家或世界状态，报价时只读。 */
public final class FareRule {

    public enum Kind {
        /** MTR 原版：2 元 + 每跨一个收费区 1 元。 */
        MTR_VANILLA,
        FLAT,
        INTERVAL_TABLE,
        DISTANCE_TABLE,
        SCRIPT
    }

    /** 阶梯行：upTo 为含上限（null 表示开放式末行）；fareCents 单位为分。 */
    public record Tier(Long upTo, long fareCents) {
    }

    public static final String VANILLA_ID = "mtr_vanilla";
    public static final String VANILLA_NAME = "MTR 原版计费";

    public String id;
    public String name;
    public boolean enabled = true;
    /** 本规则封顶价（分）；0 不封顶且不计入全局最高票价。 */
    public long maxFareCents;
    public Kind kind;
    public long flatFareCents;
    /** 阶梯表按 upTo 升序，末行可为开放式。 */
    public final List<Tier> tiers = new ArrayList<>();
    /** SCRIPT 规则使用的脚本；其他类型为 null。 */
    public FareScript script;

    public FareRule(String id, String name, Kind kind) {
        this.id = id;
        this.name = name;
        this.kind = kind;
    }

    public static FareRule vanilla() {
        return new FareRule(VANILLA_ID, VANILLA_NAME, Kind.MTR_VANILLA);
    }

    /** 深拷贝供编辑器用；Tier 不可变可共享。 */
    public FareRule copy() {
        final FareRule copy = new FareRule(id, name, kind);
        copy.enabled = enabled;
        copy.maxFareCents = maxFareCents;
        copy.flatFareCents = flatFareCents;
        copy.tiers.addAll(tiers);
        copy.script = script == null ? null : script.copy();
        return copy;
    }

    public boolean isVanilla() {
        return kind == Kind.MTR_VANILLA;
    }

    /** 脚本含“当前线路”条件时不能跨线路合并分段。 */
    public boolean hasLineCondition() {
        if (script == null) {
            return false;
        }
        for (final ScriptNode node : script.nodes) {
            if ("line_is".equals(node.type)) {
                return true;
            }
        }
        return false;
    }

    public Set<String> referencedRuleIds() {
        final Set<String> ids = new LinkedHashSet<>();
        if (script == null) {
            return ids;
        }
        for (final ScriptNode node : script.nodes) {
            if (!"use_rule".equals(node.type)) {
                continue;
            }
            final String id = node.fields.get("rule");
            if (id != null && !id.isBlank()) {
                ids.add(id);
            }
        }
        return ids;
    }

    public long baseFareCents(long intervals, long meters, int fromZone, int toZone) {
        return baseFareCents(intervals, meters, fromZone, toZone, 0L, "", null);
    }

    public long baseFareCents(long intervals, long meters, int fromZone, int toZone,
                              top.xiaotang27.trdm.fare.script.RuleResolver resolver) {
        return baseFareCents(intervals, meters, fromZone, toZone, 0L, "", resolver);
    }

    public long baseFareCents(long intervals, long meters, int fromZone, int toZone,
                              long routeId, String routeName,
                              top.xiaotang27.trdm.fare.script.RuleResolver resolver) {
        return baseFareCents(intervals, meters, fromZone, toZone, routeId, routeName,
                CardRuleStats.ZERO, resolver);
    }

    public long baseFareCents(long intervals, long meters, int fromZone, int toZone,
                              long routeId, String routeName, CardRuleStats cardStats,
                              top.xiaotang27.trdm.fare.script.RuleResolver resolver) {
        return baseFareCents(intervals, meters, fromZone, toZone, routeId, routeName,
                cardStats, QuoteEnvironment.ZERO, resolver);
    }

    public long baseFareCents(long intervals, long meters, int fromZone, int toZone,
                              long routeId, String routeName, CardRuleStats cardStats,
                              QuoteEnvironment environment,
                              top.xiaotang27.trdm.fare.script.RuleResolver resolver) {
        final CardRuleStats stats = cardStats == null ? CardRuleStats.ZERO : cardStats;
        final QuoteEnvironment env = environment == null ? QuoteEnvironment.ZERO : environment;
        return switch (kind) {
            case MTR_VANILLA -> vanillaFareCents(fromZone, toZone);
            case FLAT -> Math.max(0L, flatFareCents);
            case INTERVAL_TABLE -> tierFareCents(intervals);
            case DISTANCE_TABLE -> tierFareCents(meters);
            case SCRIPT -> scriptFareCents(intervals, meters, fromZone, toZone,
                    routeId, routeName, stats, env, resolver);
        };
    }

    private long vanillaFareCents(int fromZone, int toZone) {
        return FareEngine.VANILLA_BASE_CENTS
                + FareEngine.VANILLA_ZONE_CENTS * Math.abs(toZone - fromZone);
    }

    /** 执行脚本；缺失或编译、运行失败时回退 MTR 原版。 */
    private long scriptFareCents(long intervals, long meters, int fromZone, int toZone,
                                 long routeId, String routeName, CardRuleStats cardStats,
                                 QuoteEnvironment environment,
                                 top.xiaotang27.trdm.fare.script.RuleResolver resolver) {
        if (script == null || script.isEmpty()) {
            return vanillaFareCents(fromZone, toZone);
        }
        try {
            final double yuan = ScriptRuntime.evaluate(script,
                    new ScriptContext(intervals, meters, fromZone, toZone, routeId, routeName,
                            cardStats.rides(), cardStats.amountCents(), cardStats.meters(),
                            environment.hour(), environment.minute(), environment.weekday(),
                            environment.cardDayRides(), environment.cardDayAmountCents(),
                            environment.cardMonthRides(), environment.cardMonthAmountCents(),
                            environment.cardPolicies()),
                    resolver);
            if (!Double.isFinite(yuan)) {
                return vanillaFareCents(fromZone, toZone);
            }
            return Math.max(0L, Math.round(yuan * 100.0));
        } catch (RuntimeException exception) {
            return vanillaFareCents(fromZone, toZone);
        }
    }

    /** 按数值查阶梯票价，超出时取末行。 */
    public long tierFareCents(long value) {
        if (tiers.isEmpty()) {
            return 0L;
        }
        for (final Tier tier : tiers) {
            if (tier.upTo() == null || value <= tier.upTo()) {
                return Math.max(0L, tier.fareCents());
            }
        }
        return Math.max(0L, tiers.get(tiers.size() - 1).fareCents());
    }

    /** 将旧预设转为等价积木脚本；MTR 原版或已是积木返回 null。 */
    public FareScript toScript() {
        if (kind == Kind.MTR_VANILLA) {
            return null;
        }
        if (kind == Kind.SCRIPT) {
            return script == null ? null : script.copy();
        }
        if ((kind == Kind.INTERVAL_TABLE || kind == Kind.DISTANCE_TABLE) && tiers.isEmpty()) {
            return null;
        }
        final FareScript result = Scripts.empty();
        final ScriptNode hat = result.node(result.hat);
        if (hat == null) {
            return null;
        }
        final ScriptNode set = new ScriptNode(Scripts.uniqueId(result, "s"), "set_fare");
        hat.next = set.id;
        result.nodes.add(set);

        if (kind == Kind.FLAT) {
            final ScriptNode number = new ScriptNode(Scripts.uniqueId(result, "v"), "number");
            number.fields.put("value", Double.toString(Math.max(0L, flatFareCents) / 100.0));
            set.inputs.put("value", number.id);
            result.nodes.add(number);
        } else {
            final ScriptNode table = new ScriptNode(Scripts.uniqueId(result, "v"),
                    kind == Kind.INTERVAL_TABLE ? "table_intervals" : "table_meters");
            for (final Tier tier : tiers) {
                final Double upTo = tier.upTo() == null ? null
                        : kind == Kind.DISTANCE_TABLE
                        ? (double) tier.upTo() / 1000.0
                        : (double) tier.upTo();
                table.tiers.add(new ScriptTier(upTo, Math.max(0L, tier.fareCents()) / 100.0));
            }
            set.inputs.put("value", table.id);
            result.nodes.add(table);
        }
        return result;
    }

    /** 将旧预设原地升级为积木规则；已是积木或 MTR 原版返回 false。 */
    public boolean migrateToScript() {
        if (kind == Kind.MTR_VANILLA || kind == Kind.SCRIPT) {
            return false;
        }
        final FareScript converted = toScript();
        if (converted == null) {
            return false;
        }
        script = converted;
        kind = Kind.SCRIPT;
        return true;
    }
}
