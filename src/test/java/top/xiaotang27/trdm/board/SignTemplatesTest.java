package top.xiaotang27.trdm.board;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 内置模板（M5）的数据校验：非空、不超限、id 唯一、三种模板各有内容。 */
class SignTemplatesTest {

    @Test
    void everyPresetBuildsWithinLimits() {
        for (final SignTemplates.Preset preset : SignTemplates.Preset.values()) {
            final SignDocument doc = SignTemplates.build(preset);
            assertFalse(doc.elements.isEmpty(), preset + " 不应为空");
            assertTrue(doc.elements.size() <= SignElement.MAX_ELEMENTS, preset + " 元素过多");
            assertTrue(doc.isWithinSizeLimit(), preset + " 超过 8 KiB");
            final Set<String> ids = new HashSet<>();
            for (final SignElement element : doc.elements) {
                assertTrue(ids.add(element.id), preset + " 有重复 id: " + element.id);
                assertFalse(element.id.isEmpty(), preset + " 有空 id");
            }
        }
    }

    @Test
    void stationTemplateHasNameAndTitle() {
        final SignDocument doc = SignTemplates.build(SignTemplates.Preset.STATION);
        assertEquals(0xFF0B1E33, doc.bg);
        assertTrue(doc.elements.stream().anyMatch(element -> element instanceof SignElement.Text text
                && text.text.contains("人民广场")));
        assertTrue(doc.elements.stream().anyMatch(element -> element instanceof SignElement.Text text
                && text.text.contains("号线")));
    }

    @Test
    void exitTemplateHasExitAndGate() {
        final SignDocument doc = SignTemplates.build(SignTemplates.Preset.EXIT);
        assertTrue(doc.elements.stream().anyMatch(element -> element instanceof SignElement.Text text
                && text.text.equals("出口")));
        assertTrue(doc.elements.stream().anyMatch(element -> element instanceof SignElement.Text text
                && text.text.contains("Gate 1")));
    }

    @Test
    void noticeTemplateHasHeadingAndBody() {
        final SignDocument doc = SignTemplates.build(SignTemplates.Preset.NOTICE);
        assertTrue(doc.elements.stream().anyMatch(element -> element instanceof SignElement.Text text
                && text.text.equals("公告")));
        assertTrue(doc.elements.stream().anyMatch(element -> element instanceof SignElement.Text text
                && text.text.contains("临时")));
    }

    @Test
    void presetsAreIndependentCopies() {
        final SignDocument first = SignTemplates.build(SignTemplates.Preset.STATION);
        final SignDocument second = SignTemplates.build(SignTemplates.Preset.STATION);
        assertFalse(first.elements.get(0) == second.elements.get(0));
        final SignElement.Text text = (SignElement.Text) first.elements.stream()
                .filter(element -> element instanceof SignElement.Text).findFirst().orElseThrow();
        text.text = "改了";
        assertTrue(second.elements.stream().anyMatch(element -> element instanceof SignElement.Text other
                && other.text.contains("人民广场")));
    }
}
