package top.xiaotang27.trdm.fare;

import java.util.Set;

/** 报价上下文：时间、交通卡日/月统计与政策资格；无交通卡传 ZERO。 */
public record QuoteEnvironment(int hour, int minute, int weekday,
                               long cardDayRides, long cardDayAmountCents,
                               long cardMonthRides, long cardMonthAmountCents,
                               Set<String> cardPolicies) {

    public static final QuoteEnvironment ZERO =
            new QuoteEnvironment(0, 0, 1, 0L, 0L, 0L, 0L, Set.of());

    public QuoteEnvironment(int hour, int minute, int weekday,
                            long cardDayRides, long cardDayAmountCents,
                            long cardMonthRides, long cardMonthAmountCents) {
        this(hour, minute, weekday, cardDayRides, cardDayAmountCents,
                cardMonthRides, cardMonthAmountCents, Set.of());
    }

    public QuoteEnvironment {
        hour = Math.max(0, Math.min(23, hour));
        minute = Math.max(0, Math.min(59, minute));
        weekday = Math.max(1, Math.min(7, weekday));
        cardDayRides = Math.max(0L, cardDayRides);
        cardDayAmountCents = Math.max(0L, cardDayAmountCents);
        cardMonthRides = Math.max(0L, cardMonthRides);
        cardMonthAmountCents = Math.max(0L, cardMonthAmountCents);
        cardPolicies = cardPolicies == null ? Set.of() : Set.copyOf(cardPolicies);
    }

    public boolean hasPolicy(String policyId) {
        return policyId != null && cardPolicies.contains(policyId);
    }

    public boolean weekend() {
        return weekday >= 6;
    }

    public double cardDayAmountYuan() {
        return cardDayAmountCents / 100.0;
    }

    public double cardMonthAmountYuan() {
        return cardMonthAmountCents / 100.0;
    }
}
