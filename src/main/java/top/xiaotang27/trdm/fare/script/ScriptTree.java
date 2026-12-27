package top.xiaotang27.trdm.fare.script;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 积木语句树纯模型操作（分支、移动、删除、值引用），不涉及画布与界面。语句链沿帽子 next、普通语句 next、if 的 after 串联；if 的 next 为那么分支，otherwise 为否则分支。 */
public final class ScriptTree {

    /** 语句链分支：TOP 主链，THEN/ELSE 为 if 的两支。 */
    public enum Branch {
        TOP,
        THEN,
        ELSE
    }

    /** 语句链起点；TOP 的 ownerId 为空串，否则为 if 节点 ID。 */
    public record Slot(String ownerId, Branch branch) {

        public static Slot top() {
            return new Slot("", Branch.TOP);
        }
    }

    public record ValueOwner(String ownerId, String slot) {
    }

    private ScriptTree() {
    }

    /** 分支槽须为有效 if 分支，且不能放进该 if 自己的分支。 */
    private static boolean validSlot(FareScript script, Slot slot, String id) {
        if (slot.branch() == Branch.TOP) {
            return true;
        }
        if (slot.ownerId() == null || slot.ownerId().equals(id)) {
            return false;
        }
        final ScriptNode owner = script.node(slot.ownerId());
        if (owner == null || !"if".equals(owner.type)) {
            return false;
        }
        return !isDescendant(script, owner.id, id);
    }

    public static String first(FareScript script, Slot slot) {
        if (script == null || slot == null) {
            return null;
        }
        if (slot.branch() == Branch.TOP) {
            final ScriptNode hat = script.node(script.hat);
            return hat == null ? null : blankToNull(hat.next);
        }
        final ScriptNode owner = script.node(slot.ownerId());
        if (owner == null) {
            return null;
        }
        return blankToNull(slot.branch() == Branch.THEN ? owner.next : owner.otherwise);
    }

    public static void setFirst(FareScript script, Slot slot, String id) {
        if (script == null || slot == null) {
            return;
        }
        if (slot.branch() == Branch.TOP) {
            final ScriptNode hat = script.node(script.hat);
            if (hat != null) {
                hat.next = id;
            }
            return;
        }
        final ScriptNode owner = script.node(slot.ownerId());
        if (owner == null) {
            return;
        }
        if (slot.branch() == Branch.THEN) {
            owner.next = id;
        } else {
            owner.otherwise = id;
        }
    }

    /** 同链下一个语句；if 的整体后继是 after。 */
    public static String next(FareScript script, String statementId) {
        if (script == null || statementId == null) {
            return null;
        }
        final ScriptNode node = script.node(statementId);
        if (node == null) {
            return null;
        }
        return blankToNull("if".equals(node.type) ? node.after : node.next);
    }

    public static void setNext(FareScript script, String statementId, String id) {
        if (script == null || statementId == null) {
            return;
        }
        final ScriptNode node = script.node(statementId);
        if (node == null) {
            return;
        }
        if ("if".equals(node.type)) {
            node.after = id;
        } else {
            node.next = id;
        }
    }

    public static void clearLink(FareScript script, String statementId) {
        setNext(script, statementId, null);
    }

    /** 追加到分支末尾；已在链上的节点会先摘下。 */
    public static void append(FareScript script, Slot slot, String id) {
        if (script == null || slot == null || script.node(id) == null || !validSlot(script, slot, id)) {
            return;
        }
        detach(script, id);
        final String firstId = first(script, slot);
        if (firstId == null) {
            setFirst(script, slot, id);
            clearLink(script, id);
            return;
        }
        String cursor = firstId;
        String last = firstId;
        int guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            last = cursor;
            cursor = next(script, cursor);
        }
        setNext(script, last, id);
        clearLink(script, id);
    }

    /** 插到 beforeId 前；为空则追加。 */
    public static void insertBefore(FareScript script, Slot slot, String id, String beforeId) {
        if (script == null || slot == null || script.node(id) == null || !validSlot(script, slot, id)) {
            return;
        }
        detach(script, id);
        final String firstId = first(script, slot);
        if (firstId == null) {
            setFirst(script, slot, id);
            clearLink(script, id);
            return;
        }
        if (beforeId == null || beforeId.isBlank() || beforeId.equals(id)) {
            append(script, slot, id);
            return;
        }
        if (firstId.equals(beforeId)) {
            setFirst(script, slot, id);
            setNext(script, id, beforeId);
            return;
        }
        String previous = firstId;
        String cursor = next(script, firstId);
        int guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            if (cursor.equals(beforeId)) {
                setNext(script, previous, id);
                setNext(script, id, beforeId);
                return;
            }
            previous = cursor;
            cursor = next(script, cursor);
        }
        append(script, slot, id);
    }

    /** 摘下语句，保留其分支和值并断开旧链；返回是否找到。 */
    public static boolean detach(FareScript script, String id) {
        if (script == null || id == null) {
            return false;
        }
        final boolean found = detachFrom(script, Slot.top(), id, new HashSet<>());
        if (found) {
            clearLink(script, id);
        }
        return found;
    }

    private static boolean detachFrom(FareScript script, Slot slot, String id, Set<Slot> visited) {
        if (!visited.add(slot)) {
            return false;
        }
        final String firstId = first(script, slot);
        String previous = null;
        String cursor = firstId;
        int guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            final String next = next(script, cursor);
            if (cursor.equals(id)) {
                if (previous == null) {
                    setFirst(script, slot, next);
                } else {
                    setNext(script, previous, next);
                }
                return true;
            }
            previous = cursor;
            cursor = next;
        }
        cursor = firstId;
        guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            final ScriptNode node = script.node(cursor);
            final String next = next(script, cursor);
            if (node != null && "if".equals(node.type)) {
                if (detachFrom(script, new Slot(node.id, Branch.THEN), id, visited)
                        || detachFrom(script, new Slot(node.id, Branch.ELSE), id, visited)) {
                    return true;
                }
            }
            cursor = next;
        }
        return false;
    }

    /** candidate 是否在 ancestor 的 if 分支内，不含 after。 */
    public static boolean isDescendant(FareScript script, String candidate, String ancestor) {
        if (script == null || candidate == null || ancestor == null) {
            return false;
        }
        final ScriptNode node = script.node(ancestor);
        if (node == null || !"if".equals(node.type)) {
            return false;
        }
        return descendantIn(script, ancestor, candidate, new HashSet<>());
    }

    private static boolean descendantIn(FareScript script, String statementId, String target, Set<String> seen) {
        if (statementId == null || !seen.add(statementId)) {
            return false;
        }
        final ScriptNode node = script.node(statementId);
        if (node == null) {
            return false;
        }
        for (final String child : new String[]{node.next, node.otherwise}) {
            if (child == null || child.isBlank()) {
                continue;
            }
            if (child.equals(target) || descendantIn(script, child, target, seen)) {
                return true;
            }
        }
        return false;
    }

    public static int countStatements(FareScript script) {
        final Set<String> seen = new HashSet<>();
        countFrom(script, first(script, Slot.top()), seen);
        return seen.size();
    }

    private static void countFrom(FareScript script, String firstId, Set<String> seen) {
        String cursor = firstId;
        int guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            if (!seen.add(cursor) || script.node(cursor) == null) {
                return;
            }
            final ScriptNode node = script.node(cursor);
            if ("if".equals(node.type)) {
                countFrom(script, node.next, seen);
                countFrom(script, node.otherwise, seen);
            }
            cursor = next(script, cursor);
        }
    }

    /** 收集语句及其嵌套分支、值槽，不含后续兄弟。 */
    public static void collectSubtree(FareScript script, String id, Set<String> out) {
        collectStatement(script, id, out);
    }

    private static void collectStatement(FareScript script, String id, Set<String> out) {
        if (script == null || id == null || out == null) {
            return;
        }
        final ScriptNode node = script.node(id);
        if (node == null || !out.add(id)) {
            return;
        }
        for (final String valueId : node.inputs.values()) {
            collectValueTree(script, valueId, out);
        }
        if ("if".equals(node.type)) {
            collectChain(script, node.next, out);
            collectChain(script, node.otherwise, out);
        }
    }

    private static void collectChain(FareScript script, String firstId, Set<String> out) {
        String cursor = firstId;
        int guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            if (out.contains(cursor)) {
                return;
            }
            collectStatement(script, cursor, out);
            cursor = next(script, cursor);
        }
    }

    public static void collectValueTree(FareScript script, String id, Set<String> out) {
        if (script == null || id == null || out == null || !out.add(id)) {
            return;
        }
        final ScriptNode node = script.node(id);
        if (node == null) {
            return;
        }
        for (final String child : node.inputs.values()) {
            collectValueTree(script, child, out);
        }
    }

    /** 删除从帽子不可达的语句与值节点。 */
    public static void prune(FareScript script) {
        if (script == null) {
            return;
        }
        final Set<String> reachable = new HashSet<>();
        final ScriptNode hat = script.node(script.hat);
        if (hat != null) {
            reachable.add(hat.id);
            collectReachable(script, hat.next, reachable);
        }
        script.nodes.removeIf(node -> !reachable.contains(node.id)
                && !"comment".equals(node.type));
    }

    private static void collectReachable(FareScript script, String firstId, Set<String> reachable) {
        String cursor = firstId;
        int guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            if (!reachable.add(cursor)) {
                return;
            }
            final ScriptNode node = script.node(cursor);
            if (node == null) {
                return;
            }
            for (final String valueId : node.inputs.values()) {
                collectValueReachable(script, valueId, reachable);
            }
            if ("if".equals(node.type)) {
                collectReachable(script, node.next, reachable);
                collectReachable(script, node.otherwise, reachable);
            }
            cursor = next(script, cursor);
        }
    }

    private static void collectValueReachable(FareScript script, String valueId, Set<String> reachable) {
        if (valueId == null || !reachable.add(valueId)) {
            return;
        }
        final ScriptNode node = script.node(valueId);
        if (node == null) {
            return;
        }
        for (final String child : node.inputs.values()) {
            collectValueReachable(script, child, reachable);
        }
    }

    public static ValueOwner ownerOfValue(FareScript script, String valueId) {
        if (script == null || valueId == null) {
            return null;
        }
        for (final ScriptNode node : script.nodes) {
            for (final java.util.Map.Entry<String, String> entry : node.inputs.entrySet()) {
                if (valueId.equals(entry.getValue())) {
                    return new ValueOwner(node.id, entry.getKey());
                }
            }
        }
        return null;
    }

    public static String containingStatement(FareScript script, String valueId) {
        if (script == null || valueId == null) {
            return null;
        }
        return findContaining(script, first(script, Slot.top()), valueId,
                new HashSet<>(), new HashSet<>());
    }

    private static String findContaining(FareScript script, String statementId, String target,
                                         Set<String> visitedStatements, Set<String> visitedValues) {
        String cursor = statementId;
        int guard = 0;
        while (cursor != null && guard++ < FareScript.MAX_NODES) {
            if (!visitedStatements.add(cursor)) {
                return null;
            }
            final ScriptNode statement = script.node(cursor);
            if (statement == null) {
                return null;
            }
            for (final String valueId : statement.inputs.values()) {
                if (valueContains(script, valueId, target, visitedValues)) {
                    return cursor;
                }
            }
            if ("if".equals(statement.type)) {
                final String inThen = findContaining(script, statement.next, target,
                        visitedStatements, visitedValues);
                if (inThen != null) {
                    return inThen;
                }
                final String inElse = findContaining(script, statement.otherwise, target,
                        visitedStatements, visitedValues);
                if (inElse != null) {
                    return inElse;
                }
            }
            cursor = next(script, cursor);
        }
        return null;
    }

    private static boolean valueContains(FareScript script, String valueId, String target,
                                         Set<String> visitedValues) {
        if (valueId == null) {
            return false;
        }
        if (valueId.equals(target)) {
            return true;
        }
        if (!visitedValues.add(valueId)) {
            return false;
        }
        final ScriptNode node = script.node(valueId);
        if (node == null) {
            return false;
        }
        for (final String child : node.inputs.values()) {
            if (valueContains(script, child, target, visitedValues)) {
                return true;
            }
        }
        return false;
    }

    public static void removeValueReferences(FareScript script, String valueId) {
        if (script == null || valueId == null) {
            return;
        }
        for (final ScriptNode node : script.nodes) {
            node.inputs.entrySet().removeIf(entry -> valueId.equals(entry.getValue()));
        }
    }

    /** 供剪贴板复制语句或值子树，保留原 ID 与内部连接；语句不含 after 之后的兄弟。 */
    public static List<ScriptNode> copyNodes(FareScript source, String rootId, boolean statement) {
        if (source == null || rootId == null || source.node(rootId) == null) {
            return List.of();
        }
        final Set<String> ids = new HashSet<>();
        if (statement) {
            collectSubtree(source, rootId, ids);
        } else {
            collectValueTree(source, rootId, ids);
        }
        final List<ScriptNode> copies = new java.util.ArrayList<>();
        for (final ScriptNode node : source.nodes) {
            if (ids.contains(node.id)) {
                copies.add(node.copy());
            }
        }
        return copies;
    }

    /** 为剪贴板节点重新分配 ID 并加入目标脚本，返回新根 ID；不加链，需调用方 append/insertBefore。 */
    public static String duplicate(FareScript target, List<ScriptNode> clipboard, String sourceRootId) {
        if (target == null || clipboard == null || clipboard.isEmpty() || sourceRootId == null) {
            return null;
        }
        final java.util.Map<String, String> idMap = new java.util.HashMap<>();
        final Set<String> reserved = new HashSet<>();
        for (final ScriptNode source : clipboard) {
            if (source.id == null || source.id.isBlank()) {
                continue;
            }
            idMap.put(source.id, freshId(target, reserved));
        }
        if (!idMap.containsKey(sourceRootId)) {
            return null;
        }
        final List<ScriptNode> copies = new java.util.ArrayList<>();
        for (final ScriptNode source : clipboard) {
            final String id = idMap.get(source.id);
            if (id == null) {
                continue;
            }
            final ScriptNode copy = new ScriptNode(id, source.type);
            copy.x = 0;
            copy.y = 0;
            copy.fields.putAll(source.fields);
            copy.tiers.addAll(source.tiers);
            for (final java.util.Map.Entry<String, String> entry : source.inputs.entrySet()) {
                final String mapped = idMap.get(entry.getValue());
                if (mapped != null) {
                    copy.inputs.put(entry.getKey(), mapped);
                }
            }
            copy.next = idMap.get(source.next);
            copy.otherwise = idMap.get(source.otherwise);
            copy.after = idMap.get(source.after);
            copies.add(copy);
        }
        target.nodes.addAll(copies);
        return idMap.get(sourceRootId);
    }

    private static String freshId(FareScript script, Set<String> reserved) {
        int index = 1;
        while (script.node("c" + index) != null || reserved.contains("c" + index)) {
            index++;
        }
        final String id = "c" + index;
        reserved.add(id);
        return id;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
