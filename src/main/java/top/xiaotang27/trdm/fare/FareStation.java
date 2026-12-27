package top.xiaotang27.trdm.fare;

/** 计费快照车站：ID、显示名、收费区与 XZ 坐标（1 格 = 1 米）；与 MTR Station 解耦以便离线单测。 */
public record FareStation(long id, String name, int zone, double x, double z) {

    public FareStation {
        name = name == null ? "" : name;
    }

    public String displayName() {
        return name.isBlank() ? Long.toString(id) : name;
    }
}
