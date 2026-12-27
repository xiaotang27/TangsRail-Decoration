package top.xiaotang27.trdm.fare.script;

public record PassSettings(int priceEmeralds, int days, int discountPercent, int dailyLimit) {

    public PassSettings {
        priceEmeralds = Math.max(0, priceEmeralds);
        days = Math.max(1, days);
        discountPercent = Math.max(0, Math.min(100, discountPercent));
        dailyLimit = Math.max(0, dailyLimit);
    }

    /** dailyLimit ≤ 0 表示每天不限次。 */
    public boolean unlimitedDaily() {
        return dailyLimit <= 0;
    }
}
