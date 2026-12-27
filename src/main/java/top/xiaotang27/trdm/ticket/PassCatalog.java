package top.xiaotang27.trdm.ticket;

import java.util.List;

/** 内置通票目录：一日票、三日票、青春18券，均为有效期内不限次、全网免费。 */
public final class PassCatalog {

    /** 通票定义：id 写入物品 NBT，须保持稳定；nameKey 为翻译键；priceEmeralds 单位为绿宝石；days 为首次入闸当天起算的连续自然日数。 */
    public record Definition(String id, String nameKey, int priceEmeralds, int days) {
    }

    public static final List<Definition> ALL = List.of(
            new Definition("day1", "item.trdm.pass.day1", 10, 1),
            new Definition("day3", "item.trdm.pass.day3", 25, 3),
            new Definition("seishun", "item.trdm.pass.seishun", 50, 5)
    );

    private PassCatalog() {
    }

    public static Definition byId(String id) {
        if (id == null) {
            return null;
        }
        for (final Definition definition : ALL) {
            if (definition.id().equals(id)) {
                return definition;
            }
        }
        return null;
    }
}
