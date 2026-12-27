package top.xiaotang27.trdm.fare;

import java.util.List;

/**
 * 一次报价结果，金额单位为分。totalCents 已扣换乘优惠并受各段封顶；maxFareCapCents 是全局最高票价，只用于无票补票和界面展示，不封顶总价。
 * connected 表示当前图中是否连通，不可达时 totalCents 按最高票价兜底；transferDiscountCents 是本次实际减免。
 */
public record FareQuote(long totalCents, long maxFareCapCents, boolean connected,
                        long transferDiscountCents, List<FareLeg> legs) {

    public FareQuote {
        legs = List.copyOf(legs);
    }

    /** 单段票价明细；intervals = 站数−1。 */
    public record FareLeg(long routeId, String routeName, String ruleId, String ruleName,
                          long intervals, long meters, long fareCents, boolean capped) {
    }

    public boolean capped() {
        for (final FareLeg leg : legs) {
            if (leg.capped()) {
                return true;
            }
        }
        return false;
    }
}
