package top.xiaotang27.trdm.control;

import mtr.data.Station;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 车站出口名的选项集。 */
public final class ExitNames {

    private ExitNames() {
    }

    /** 去除数字后缀（A1 → A）；无后缀原样返回。 */
    public static String groupKey(String exitName) {
        final String name = exitName == null ? "" : exitName.trim();
        int end = name.length();
        while (end > 0 && Character.isDigit(name.charAt(end - 1))) {
            end--;
        }
        if (end == 0 || end == name.length()) {
            return name;
        }
        return name.substring(0, end).trim();
    }

    /** 对应整个出入口名（A1 → A）；无后缀或全数字返回空串。 */
    public static String baseOf(String exitName) {
        final String name = exitName == null ? "" : exitName.trim();
        int end = name.length();
        while (end > 0 && Character.isDigit(name.charAt(end - 1))) {
            end--;
        }
        if (end == 0 || end == name.length()) {
            return "";
        }
        return name.substring(0, end).trim();
    }

    /** 数字后缀（A1 → 1）；无后缀返回 null，排在 A1 前。 */
    private static Integer numberPart(String exitName) {
        final String name = exitName == null ? "" : exitName.trim();
        int start = name.length();
        while (start > 0 && Character.isDigit(name.charAt(start - 1))) {
            start--;
        }
        if (start == name.length()) {
            return null;
        }
        try {
            return Integer.parseInt(name.substring(start));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 本站全部可选出口名，按字母、数字排序，A 在 A1 前。 */
    public static List<String> options(Station station) {
        final List<String> result = new ArrayList<>();
        if (station == null || station.exits == null) {
            return result;
        }
        final Set<String> all = new LinkedHashSet<>();
        for (final String name : station.exits.keySet()) {
            all.add(name);
            final String base = baseOf(name);
            if (!base.isEmpty()) {
                all.add(base);
            }
        }
        result.addAll(all);
        result.sort(ExitNames::compare);
        return result;
    }

    /** option 对应的真实出口名（A → [A1, A2]）。 */
    public static List<String> membersOf(Station station, String option) {
        final List<String> members = new ArrayList<>();
        if (station == null || station.exits == null || option == null) {
            return members;
        }
        for (final String name : station.exits.keySet()) {
            if (groupKey(name).equals(option)) {
                members.add(name);
            }
        }
        members.sort(ExitNames::compare);
        return members;
    }

    /** 是否本站有效选项：真实出口名或归并出的出入口名。 */
    public static boolean isKnown(Station station, String exitName) {
        if (station == null || exitName == null || exitName.trim().isEmpty()) {
            return false;
        }
        return options(station).contains(exitName.trim());
    }

    /** 按字母分组，组内字母本身在前，再按数字大小。 */
    public static int compare(String a, String b) {
        final int byGroup = groupKey(a).compareToIgnoreCase(groupKey(b));
        if (byGroup != 0) {
            return byGroup;
        }
        final Integer numberA = numberPart(a);
        final Integer numberB = numberPart(b);
        if (numberA == null && numberB == null) {
            return String.valueOf(a).compareToIgnoreCase(String.valueOf(b));
        }
        if (numberA == null) {
            return -1;
        }
        if (numberB == null) {
            return 1;
        }
        if (!numberA.equals(numberB)) {
            return Integer.compare(numberA, numberB);
        }
        return String.valueOf(a).compareToIgnoreCase(String.valueOf(b));
    }
}
