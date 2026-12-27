package top.xiaotang27.trdm.fare.script;

import java.util.List;

public final class Scripts {

    private Scripts() {
    }

    /** 只有帽子块的空脚本。 */
    public static FareScript empty() {
        final FareScript script = new FareScript();
        final ScriptNode hat = new ScriptNode("hat", "on_fare");
        script.hat = hat.id;
        script.nodes.add(hat);
        return script;
    }

    /** 统一票价脚本（元）。 */
    public static FareScript flat(double yuan) {
        final FareScript script = empty();
        final ScriptNode set = new ScriptNode(uniqueId(script, "s"), "set_fare");
        final ScriptNode number = new ScriptNode(uniqueId(script, "v"), "number");
        number.fields.put("value", Double.toString(yuan));
        set.inputs.put("value", number.id);
        script.node(script.hat).next = set.id;
        script.nodes.add(set);
        script.nodes.add(number);
        return script;
    }

    /** 阶梯表脚本；tableType 为区间或里程。 */
    public static FareScript table(String tableType, List<ScriptTier> tiers) {
        final FareScript script = empty();
        final ScriptNode set = new ScriptNode(uniqueId(script, "s"), "set_fare");
        final ScriptNode table = new ScriptNode(uniqueId(script, "v"), tableType);
        table.tiers.addAll(tiers);
        set.inputs.put("value", table.id);
        script.node(script.hat).next = set.id;
        script.nodes.add(set);
        script.nodes.add(table);
        return script;
    }

    /** 确保有可用帽子块，兜底手改 JSON 漏写。 */
    public static void ensureHat(FareScript script) {
        if (script.node(script.hat) != null && "on_fare".equals(script.node(script.hat).type)) {
            return;
        }
        for (final ScriptNode node : script.nodes) {
            if ("on_fare".equals(node.type)) {
                script.hat = node.id;
                return;
            }
        }
        final ScriptNode hat = new ScriptNode(uniqueId(script, "hat"), "on_fare");
        script.hat = hat.id;
        script.nodes.add(0, hat);
    }

    public static String uniqueId(FareScript script, String prefix) {
        int index = 1;
        while (script.node(prefix + index) != null) {
            index++;
        }
        return prefix + index;
    }
}
