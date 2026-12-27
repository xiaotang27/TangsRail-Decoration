package top.xiaotang27.trdm.fare.script;

import java.util.ArrayList;
import java.util.List;

/** 积木脚本：一个 on_fare 帽子块加若干节点，用于计算票价。 */
public final class FareScript {

    /** Schema 2：里程单位由米改为公里。 */
    public static final int SCHEMA_VERSION = 2;
    public static final int MAX_NODES = 200;

    public int schemaVersion = SCHEMA_VERSION;
    public String hat = "";
    public final List<ScriptNode> nodes = new ArrayList<>();

    public ScriptNode node(String id) {
        if (id == null) {
            return null;
        }
        for (final ScriptNode node : nodes) {
            if (id.equals(node.id)) {
                return node;
            }
        }
        return null;
    }

    public FareScript copy() {
        final FareScript copy = new FareScript();
        copy.schemaVersion = schemaVersion;
        copy.hat = hat;
        for (final ScriptNode node : nodes) {
            copy.nodes.add(node.copy());
        }
        return copy;
    }

    public boolean isEmpty() {
        return hat == null || hat.isBlank() || nodes.isEmpty();
    }
}
