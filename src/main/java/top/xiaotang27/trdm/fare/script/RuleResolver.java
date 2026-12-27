package top.xiaotang27.trdm.fare.script;

/** 运行期解析“使用规则”积木引用的规则；缺失、停用或循环引用返回 null，由调用方跳过。 */
@FunctionalInterface
public interface RuleResolver {

    /** 返回所引用规则的票价（元）；null 表示跳过。 */
    Double resolve(String ruleId, ScriptContext context);
}
