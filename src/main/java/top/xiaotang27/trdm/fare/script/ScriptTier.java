package top.xiaotang27.trdm.fare.script;

/** 阶梯行：upTo 为 null 表示开放式上限；fareYuan 单位为元（double）。 */
public record ScriptTier(Double upTo, double fareYuan) {
}
