package top.xiaotang27.trdm.fare.script;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 脚本节点：语句用 next、otherwise 串联，值块用 inputs（槽位名 → 节点 ID）引用；ID 须稳定，x/y 仅供画布。 */
public final class ScriptNode {

    public String id;
    public String type;
    /** 普通语句后继；if 的 next 指那么分支首语句，值块忽略。 */
    public String next;
    public String otherwise;
    /** if 整块之后的后继；普通语句用 next。 */
    public String after;
    public int x;
    public int y;
    /** 禁用的块仍在画布上，但编译与执行时跳过。 */
    public boolean disabled;
    public final Map<String, String> inputs = new LinkedHashMap<>();
    /** 各块自行解释的标量参数。 */
    public final Map<String, String> fields = new LinkedHashMap<>();
    public final List<ScriptTier> tiers = new ArrayList<>();

    public ScriptNode() {
    }

    public ScriptNode(String id, String type) {
        this.id = id;
        this.type = type;
    }

    public ScriptNode copy() {
        final ScriptNode copy = new ScriptNode(id, type);
        copy.next = next;
        copy.otherwise = otherwise;
        copy.after = after;
        copy.x = x;
        copy.y = y;
        copy.disabled = disabled;
        copy.inputs.putAll(inputs);
        copy.fields.putAll(fields);
        copy.tiers.addAll(tiers);
        return copy;
    }
}
