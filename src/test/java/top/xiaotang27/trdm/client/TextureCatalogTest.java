package top.xiaotang27.trdm.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 贴图目录的纯逻辑校验（不打开游戏、不碰资源管理器）：
 * 排序、命名空间 / 分类过滤、搜索。
 */
class TextureCatalogTest {

    private static final List<TextureCatalog.Entry> ALL = List.of(
            new TextureCatalog.Entry("zmod:textures/block/x.png", "zmod", "block", "x"),
            new TextureCatalog.Entry("minecraft:textures/item/diamond.png", "minecraft", "item", "diamond"),
            new TextureCatalog.Entry("minecraft:textures/block/stone.png", "minecraft", "block", "stone"),
            new TextureCatalog.Entry("mtr:textures/gui/sign.png", "mtr", "gui", "sign")
    );

    @Test
    void sortPutsMinecraftFirstThenNamespace() {
        final List<TextureCatalog.Entry> sorted = TextureCatalog.sort(ALL);
        assertEquals("minecraft", sorted.get(0).namespace());
        assertEquals("minecraft", sorted.get(1).namespace());
        assertEquals("mtr", sorted.get(2).namespace());
        assertEquals("zmod", sorted.get(3).namespace());
        assertEquals("stone", sorted.get(0).name());
    }

    @Test
    void filterMatchesQueryNamespaceAndCategory() {
        assertEquals(2, TextureCatalog.filter(ALL, "minecraft", TextureCatalog.ALL, TextureCatalog.ALL,
                false).size());
        assertEquals(1, TextureCatalog.filter(ALL, "", "minecraft", "block", false).size());
        assertEquals("stone", TextureCatalog.filter(ALL, "", "minecraft", "block", false).get(0).name());
        assertEquals(1, TextureCatalog.filter(ALL, "sign", TextureCatalog.ALL, TextureCatalog.ALL,
                false).size());
        assertEquals(0, TextureCatalog.filter(ALL, "no-such-texture", TextureCatalog.ALL, TextureCatalog.ALL,
                false).size());
    }

    @Test
    void namespacesStartWithAllThenMinecraft() {
        final List<String> namespaces = TextureCatalog.namespaces(TextureCatalog.sort(ALL));
        assertEquals(TextureCatalog.ALL, namespaces.get(0));
        assertEquals("minecraft", namespaces.get(1));
    }

    @Test
    void recentFilterKeepsMostRecentFirst() {
        TextureCatalog.clearRecent();
        TextureCatalog.pushRecent("minecraft:textures/block/stone.png");
        TextureCatalog.pushRecent("mtr:textures/gui/sign.png");
        final List<TextureCatalog.Entry> recent = TextureCatalog.filter(ALL, "", TextureCatalog.ALL,
                TextureCatalog.ALL, true);
        assertEquals(2, recent.size());
        assertEquals("mtr:textures/gui/sign.png", recent.get(0).id());
        assertEquals("minecraft:textures/block/stone.png", recent.get(1).id());
    }

    @Test
    void categoriesAreDerivedFromFirstPathSegment() {
        final List<String> categories = TextureCatalog.categories(TextureCatalog.sort(ALL));
        assertEquals(TextureCatalog.ALL, categories.get(0));
        assertEquals(List.of("block", "item", "gui"), categories.subList(1, categories.size()));
    }
}
