package top.xiaotang27.trdm.fare;

import java.util.List;

/** 计费线路快照：按站台顺序、相邻同站去重后的车站序列；circular=true 时首尾间补边。 */
public record FareRoute(long id, String name, List<Long> stationIds, boolean circular) {

    public FareRoute {
        name = name == null ? "" : name;
        stationIds = List.copyOf(stationIds);
    }

    public String displayName() {
        return name.isBlank() ? Long.toString(id) : name;
    }
}
