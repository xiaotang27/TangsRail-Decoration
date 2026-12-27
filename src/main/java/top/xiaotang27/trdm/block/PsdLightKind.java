package top.xiaotang27.trdm.block;

import net.minecraft.util.StringRepresentable;

/**
 * 门楣 / 延伸板上可装的顶部灯：NONE = 没装；PLAIN = 模型 2 金属色顶部灯（不可染色）；COLOR = 模型 3 可染色顶部灯（颜色由刷子右键界面设置）。
 * 墙上荧光灯管（模型 1）是另一项数据，见 {@link PsdLightHolder#hasTubeLight()}。
 */
public enum PsdLightKind implements StringRepresentable {

    NONE("none"),
    PLAIN("plain"),
    COLOR("color");

    private final String name;

    PsdLightKind(String name) {
        this.name = name;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    /** 读到未知值时退回 {@link #NONE}，兼容旧存档与拆包。 */
    public static PsdLightKind byName(String name) {
        for (final PsdLightKind kind : values()) {
            if (kind.name.equals(name)) {
                return kind;
            }
        }
        return NONE;
    }
}
