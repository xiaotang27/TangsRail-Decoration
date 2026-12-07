package top.xiaotang27.trdm.board;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 信息牌文档数据层的纯 Java 校验（不碰渲染，同 fare 包约定）：
 * JSON 往返、数值 clamp、元素上限、未知类型丢弃、id 唯一、线元素不被 clamp 撑粗、
 * 图层顺序、贴图路径校验、8 KiB 上限、颜色与不透明度换算。
 */
class SignDocumentTest {

    // ===== JSON 往返与解析 =====

    @Test
    void jsonRoundTripKeepsFields() {
        final SignDocument doc = SignDocument.demo();
        final SignDocument back = SignDocument.parse(doc.toJsonString());

        assertNotNull(back);
        assertEquals(doc.elements.size(), back.elements.size());
        assertEquals(doc.bg, back.bg);

        final SignElement.Text title = (SignElement.Text) back.byId("e2");
        assertNotNull(title);
        assertEquals("人民广场", title.text);
        assertEquals(2, title.size);
        assertEquals(0xFFFFFFFF, title.color);
        assertEquals(SignElement.Align.CENTER, title.align);
        assertEquals(SignElement.VerticalAlign.MIDDLE, title.valign);
        assertTrue(title.shadow);
        assertFalse(title.outline);
        assertEquals(SignElement.Fit.SHRINK, title.fit);

        final SignElement.Rect band = (SignElement.Rect) back.byId("e1");
        assertNotNull(band);
        assertEquals(0xFF1E5AA8, band.fill);
        assertEquals(90F, band.w);
        assertEquals(20F, band.h);
    }

    @Test
    void unknownVersionIsRejected() {
        assertNull(SignDocument.parse("{\"v\":99,\"elements\":[]}"));
        assertNull(SignDocument.parse("{\"v\":0,\"elements\":[]}"));
    }

    @Test
    void malformedJsonIsRejected() {
        assertNull(SignDocument.parse("{not json"));
        assertNull(SignDocument.parse("[1,2,3]"));
        assertNull(SignDocument.parse(null));
    }

    @Test
    void blankJsonYieldsEmptyDocument() {
        final SignDocument doc = SignDocument.parse("");
        assertNotNull(doc);
        assertTrue(doc.isEmpty());
    }

    @Test
    void transparentBackgroundSurvivesRoundTrip() {
        final SignDocument doc = new SignDocument(null);
        doc.add(new SignElement.Text(doc.nextId(), 0F, 0F, 10F, 10F));
        assertNull(SignDocument.parse(doc.toJsonString()).bg);

        final SignDocument opaque = new SignDocument(0xFF101820);
        opaque.add(new SignElement.Text(opaque.nextId(), 0F, 0F, 10F, 10F));
        assertEquals(0xFF101820, SignDocument.parse(opaque.toJsonString()).bg);
    }

    @Test
    void copyIsIndependent() {
        final SignDocument doc = SignDocument.demo();
        final SignDocument copy = doc.copy();
        assertEquals(doc.toJsonString(), copy.toJsonString());

        copy.elements.clear();
        assertFalse(doc.isEmpty());
        assertEquals(4, doc.elements.size());
    }

    @Test
    void imageRoundTripKeepsSourceRegion() {
        final SignDocument doc = new SignDocument();
        final SignElement.Image image = new SignElement.Image(doc.nextId(), 72F, 46F, 14F, 14F);
        image.src = "minecraft:textures/item/minecart.png";
        image.u = 2;
        image.v = 3;
        image.sw = 8;
        image.sh = 9;
        image.tint = 0x80FF0000;
        doc.add(image);

        final SignElement.Image back = (SignElement.Image) SignDocument.parse(doc.toJsonString())
                .elements.get(0);
        assertEquals(image.src, back.src);
        assertEquals(2, back.u);
        assertEquals(3, back.v);
        assertEquals(8, back.sw);
        assertEquals(9, back.sh);
        assertEquals(0x80FF0000, back.tint);
    }

    // ===== 元素上限与未知类型 =====

    @Test
    void unknownElementTypeIsDropped() {
        final SignDocument doc = SignDocument.parse(
                "{\"v\":1,\"elements\":[{\"type\":\"triangle\",\"x\":0,\"y\":0,\"w\":5,\"h\":5},"
                        + "{\"type\":\"rect\",\"x\":0,\"y\":0,\"w\":5,\"h\":5}]}");
        assertNotNull(doc);
        assertEquals(1, doc.elements.size());
        assertTrue(doc.elements.get(0) instanceof SignElement.Rect);
    }

    @Test
    void elementCountIsCappedAt32() {
        final StringBuilder builder = new StringBuilder("{\"v\":1,\"elements\":[");
        for (int index = 0; index < 40; index++) {
            if (index > 0) {
                builder.append(',');
            }
            builder.append("{\"type\":\"rect\",\"id\":\"e").append(index)
                    .append("\",\"x\":0,\"y\":0,\"w\":4,\"h\":4}");
        }
        final SignDocument doc = SignDocument.parse(builder.append("]}").toString());
        assertNotNull(doc);
        assertEquals(SignElement.MAX_ELEMENTS, doc.elements.size());
    }

    @Test
    void addRefusesBeyondCap() {
        final SignDocument doc = new SignDocument();
        for (int index = 0; index < SignElement.MAX_ELEMENTS; index++) {
            assertTrue(doc.add(new SignElement.Rect(doc.nextId(), 0F, 0F, 4F, 4F)));
        }
        assertFalse(doc.add(new SignElement.Rect(doc.nextId(), 0F, 0F, 4F, 4F)));
        assertEquals(SignElement.MAX_ELEMENTS, doc.elements.size());
    }

    @Test
    void duplicateIdsGetUniqueOnes() {
        final SignDocument doc = SignDocument.parse(
                "{\"v\":1,\"elements\":[{\"type\":\"rect\",\"id\":\"dup\",\"x\":0,\"y\":0,\"w\":4,\"h\":4},"
                        + "{\"type\":\"rect\",\"id\":\"dup\",\"x\":2,\"y\":2,\"w\":4,\"h\":4},"
                        + "{\"type\":\"rect\",\"x\":4,\"y\":4,\"w\":4,\"h\":4}]}");
        assertNotNull(doc);
        assertEquals(3, doc.elements.size());
        for (int a = 0; a < 3; a++) {
            for (int b = a + 1; b < 3; b++) {
                assertFalse(doc.elements.get(a).id.equals(doc.elements.get(b).id),
                        "id 应唯一: " + doc.elements.get(a).id);
            }
        }
        for (final SignElement element : doc.elements) {
            assertNotNull(doc.byId(element.id));
        }
    }

    // ===== clamp =====

    /** 线＝宽或高 ≤1 的退化矩形；clamp 必须在抬最小值之前判定，否则线会被撑成 2 粗。 */
    @Test
    void clampKeepsThinLineThin() {
        final SignElement.Rect line = new SignElement.Rect("l1", 5F, 5F, 40F, 1F);
        line.clamp();
        assertTrue(line.isLine());
        assertEquals(1F, line.h);
        assertEquals(40F, line.w);

        final SignElement.Rect vertical = new SignElement.Rect("l2", 5F, 5F, 1F, 30F);
        vertical.clamp();
        assertTrue(vertical.isLine());
        assertEquals(1F, vertical.w);
    }

    @Test
    void clampEnforcesMinimumSizeOnRegularRect() {
        // 宽高都 >1 才算普通矩形；0.2×0.5 按约定是“线”，clamp 不会把它撑成 2×2
        final SignElement.Rect rect = new SignElement.Rect("r1", 5F, 5F, 1.5F, 1.5F);
        rect.clamp();
        assertFalse(rect.isLine());
        assertEquals(SignElement.MIN_BOX, rect.w);
        assertEquals(SignElement.MIN_BOX, rect.h);
    }

    @Test
    void moveToReordersLayers() {
        final SignDocument doc = new SignDocument();
        doc.add(new SignElement.Rect("a", 0F, 0F, 10F, 10F));
        doc.add(new SignElement.Rect("b", 0F, 0F, 10F, 10F));
        doc.add(new SignElement.Rect("c", 0F, 0F, 10F, 10F));

        assertTrue(doc.moveTo("a", 2));
        assertEquals(List.of("b", "c", "a"), doc.elements.stream().map(e -> e.id).toList());
        assertTrue(doc.moveTo("a", 0));
        assertEquals(List.of("a", "b", "c"), doc.elements.stream().map(e -> e.id).toList());
        assertFalse(doc.moveTo("a", 0));
        assertFalse(doc.moveTo("nope", 1));
    }

    @Test
    void clampKeepsCoordinatesInBounds() {
        final SignElement.Rect rect = new SignElement.Rect("r2", -500F, 900F, 10F, 10F);
        rect.clamp();
        assertEquals(SignElement.MIN_X, rect.x);
        assertEquals(SignElement.MAX_Y, rect.y);
    }

    @Test
    void clampCapsTextSizeAndLineGap() {
        final SignElement.Text text = new SignElement.Text("t1", 0F, 0F, 40F, 10F);
        text.size = 99;
        text.lineGap = 500;
        text.clamp();
        assertEquals(SignElement.MAX_SIZE, text.size);
        assertEquals(SignElement.MAX_LINE_GAP, text.lineGap);

        text.size = -3;
        text.lineGap = -7;
        text.clamp();
        assertEquals(SignElement.MIN_SIZE, text.size);
        assertEquals(0, text.lineGap);
    }

    @Test
    void clampCapsImageSourceRegion() {
        final SignElement.Image image = new SignElement.Image("i1", 0F, 0F, 10F, 10F);
        image.src = "minecraft:textures/item/x.png";
        image.u = -5;
        image.v = -9;
        image.sw = 0;
        image.sh = 99999;
        image.clamp();
        assertEquals(0, image.u);
        assertEquals(0, image.v);
        assertEquals(1, image.sw);
        assertEquals(SignElement.MAX_SRC_SIZE, image.sh);

        // u+sw 不能超过 8192
        image.u = 8000;
        image.sw = 4000;
        image.clamp();
        assertTrue(image.u + image.sw <= SignElement.MAX_SRC_EXTENT);
    }

    @Test
    void sanitizeTruncatesTextLengthAndLines() {
        final SignElement.Text text = new SignElement.Text("t2", 0F, 0F, 40F, 10F);
        text.text = "字".repeat(900);
        text.clamp();
        assertEquals(SignElement.MAX_TEXT_CHARS, text.text.length());

        final SignElement.Text many = new SignElement.Text("t3", 0F, 0F, 40F, 10F);
        many.text = "\n".repeat(40) + "尾";
        many.clamp();
        // 8 行上限＝7 个换行
        assertEquals(SignElement.MAX_TEXT_LINES - 1, many.text.chars().filter(c -> c == '\n').count());
    }

    @Test
    void sanitizeStripsControlCharactersButKeepsNewline() {
        final SignElement.Text text = new SignElement.Text("t4", 0F, 0F, 40F, 10F);
        text.text = "第一行\n第二行\t第三行" + (char) 1 + (char) 7;
        text.clamp();
        assertEquals("第一行\n第二行第三行", text.text);
        assertTrue(text.text.contains("\n"));
        assertFalse(text.text.contains("\t"));
    }

    // ===== 贴图路径校验（服务端安全边界，主规划 §10）=====

    @Test
    void acceptsValidTexturePaths() {
        assertTrue(SignElement.isTexturePathValid("minecraft:textures/item/minecart.png"));
        assertTrue(SignElement.isTexturePathValid("trdm:textures/block/model_metal.png"));
        assertTrue(SignElement.isTexturePathValid("textures/item/x.png"));   // 缺省命名空间
        assertTrue(SignElement.isTexturePathValid("mod_id:textures/a/b-c_d.e.png"));
    }

    @Test
    void rejectsPathTraversal() {
        // ResourceLocation 本身允许 ..，必须自己挡住，否则文档能跳到 assets 外
        assertFalse(SignElement.isTexturePathValid("minecraft:textures/../secret.png"));
        assertFalse(SignElement.isTexturePathValid("../textures/item/x.png"));
        assertFalse(SignElement.isTexturePathValid("minecraft:textures/../../etc/passwd"));
    }

    @Test
    void rejectsWrongPrefixOrExtension() {
        assertFalse(SignElement.isTexturePathValid("minecraft:models/block/x.png"));
        assertFalse(SignElement.isTexturePathValid("minecraft:textures/item/x.json"));
        assertFalse(SignElement.isTexturePathValid("minecraft:textures/item/x.png.mcmeta"));
    }

    @Test
    void rejectsEmptyMalformedAndOversizedPaths() {
        assertFalse(SignElement.isTexturePathValid(null));
        assertFalse(SignElement.isTexturePathValid(""));
        assertFalse(SignElement.isTexturePathValid("minecraft:textures/"));
        assertFalse(SignElement.isTexturePathValid("a:b:c/textures/x.png"));      // 多冒号
        assertFalse(SignElement.isTexturePathValid("Minecraft:textures/x/x.png")); // 大写命名空间
        assertFalse(SignElement.isTexturePathValid("minecraft:textures//x.png"));  // 双斜杠
        assertFalse(SignElement.isTexturePathValid("minecraft:textures/ x.png"));  // 空格
        assertFalse(SignElement.isTexturePathValid(
                "minecraft:textures/" + "a".repeat(200) + ".png"));                // 超长
    }

    @Test
    void sanitizeDropsElementWithIllegalTexturePath() {
        final SignDocument doc = new SignDocument();
        final SignElement.Image bad = new SignElement.Image("bad", 0F, 0F, 10F, 10F);
        bad.src = "minecraft:textures/../../secret.png";
        final SignElement.Image good = new SignElement.Image("good", 0F, 0F, 10F, 10F);
        good.src = "minecraft:textures/item/x.png";
        doc.elements.add(bad);
        doc.elements.add(good);
        doc.sanitize();

        assertEquals(1, doc.elements.size());
        assertEquals("good", doc.elements.get(0).id);
    }

    // ===== 图层顺序 =====

    @Test
    void moveUpAndDownSwapArrayOrder() {
        final SignDocument doc = new SignDocument();
        doc.add(new SignElement.Rect("a", 0F, 0F, 4F, 4F));
        doc.add(new SignElement.Rect("b", 0F, 0F, 4F, 4F));
        doc.add(new SignElement.Rect("c", 0F, 0F, 4F, 4F));

        assertTrue(doc.moveUp("a"));
        assertEquals(List.of("b", "a", "c"), doc.elements.stream().map(e -> e.id).toList());
        assertTrue(doc.moveDown("c"));
        assertEquals(List.of("b", "c", "a"), doc.elements.stream().map(e -> e.id).toList());
    }

    @Test
    void moveAtBoundariesIsNoOp() {
        final SignDocument doc = new SignDocument();
        doc.add(new SignElement.Rect("a", 0F, 0F, 4F, 4F));
        doc.add(new SignElement.Rect("b", 0F, 0F, 4F, 4F));

        // 最上层不能再上移，最底层不能再下移（数组顺序＝图层顺序，靠后在上）
        assertFalse(doc.moveUp("b"));
        assertFalse(doc.moveDown("a"));
        assertFalse(doc.moveUp("missing"));
        assertFalse(doc.moveDown("missing"));
        assertEquals(2, doc.elements.size());
    }

    @Test
    void duplicateOffsetsAndAssignsNewId() {
        final SignDocument doc = new SignDocument();
        final SignElement.Rect source = new SignElement.Rect("a", 10F, 20F, 30F, 12F);
        source.fill = 0xFF123456;
        source.radius = 3;
        doc.add(source);

        final SignElement copy = doc.duplicate("a");
        assertNotNull(copy);
        assertFalse(copy.id.equals("a"));
        assertEquals(12F, copy.x);
        assertEquals(22F, copy.y);
        assertEquals(30F, copy.w);
        assertEquals(12F, copy.h);
        final SignElement.Rect rect = (SignElement.Rect) copy;
        assertEquals(0xFF123456, rect.fill);
        assertEquals(3, rect.radius);
        assertEquals(2, doc.elements.size());
    }

    @Test
    void duplicateRefusesAtCap() {
        final SignDocument doc = new SignDocument();
        for (int index = 0; index < SignElement.MAX_ELEMENTS; index++) {
            doc.add(new SignElement.Rect(doc.nextId(), 0F, 0F, 4F, 4F));
        }
        assertNull(doc.duplicate(doc.elements.get(0).id));
        assertEquals(SignElement.MAX_ELEMENTS, doc.elements.size());
    }

    @Test
    void removeById() {
        final SignDocument doc = SignDocument.demo();
        final int before = doc.elements.size();
        assertTrue(doc.remove("e2"));
        assertEquals(before - 1, doc.elements.size());
        assertNull(doc.byId("e2"));
        assertFalse(doc.remove("e2"));
        assertFalse(doc.remove("missing"));
    }

    // ===== 文档体积上限 =====

    @Test
    void demoDocumentIsWithinSizeLimit() {
        final SignDocument doc = SignDocument.demo();
        assertTrue(doc.isWithinSizeLimit());
        assertTrue(doc.byteSize() < SignDocument.MAX_BYTES);
    }

    @Test
    void oversizedDocumentIsDetected() {
        final SignDocument doc = new SignDocument();
        // 32 个元素各塞满 512 个汉字（UTF-8 每字 3 字节）才撑得过 8 KiB
        for (int index = 0; index < 32; index++) {
            final SignElement.Text text = new SignElement.Text("big" + index, 0F, 0F, 80F, 20F);
            text.text = "站".repeat(512);
            doc.elements.add(text);
        }
        doc.sanitize();
        assertFalse(doc.isWithinSizeLimit(), "应超出 8 KiB，实际 " + doc.byteSize() + " 字节");
    }

    // ===== 颜色与不透明度 =====

    @Test
    void parsesRgbAndArgbFormats() {
        assertEquals(0xFFFFFFFF, SignColor.parse("#FFFFFF", 0));
        assertEquals(0xFFFFFFFF, SignColor.parse("FFFFFF", 0));
        assertEquals(0xFF000000, SignColor.parse("#000000", 0xFF112233));
        assertEquals(0x80FF0000, SignColor.parse("#80FF0000", 0));
        assertEquals(0xFFFFFFFF, SignColor.parse("#FFF", 0));        // 3 位简写
        assertEquals(0xFFAABBCC, SignColor.parse("  #aabbcc  ", 0)); // 小写与空格
    }

    @Test
    void parseFallsBackOnInvalidInput() {
        assertEquals(0xFF112233, SignColor.parse(null, 0xFF112233));
        assertEquals(0xFF112233, SignColor.parse("", 0xFF112233));
        assertEquals(0xFF112233, SignColor.parse("#GGGGGG", 0xFF112233));
        assertEquals(0xFF112233, SignColor.parse("#12345", 0xFF112233));
        assertEquals(0xFF112233, SignColor.parse("transparent", 0xFF112233));
    }

    @Test
    void formatsMatchDocumentAndUiConventions() {
        // 文档存 8 位，界面字段只暴露 6 位（UI 方案 §5.4：alpha 归不透明度管）
        assertEquals("#80FF0000", SignColor.format(0x80FF0000));
        assertEquals("#FF0000", SignColor.formatRgb(0x80FF0000));
    }

    @Test
    void applyRgbKeepsAlphaAndOpacityKeepsRgb() {
        // 改 RGB 不动 alpha
        assertEquals(0x80123456, SignFormat.replaceRgb(0x80FF0000, 0x123456));
        // 改 alpha 不动 RGB
        assertEquals(0x00FF0000, SignFormat.applyOpacity(0xFFFF0000, 0F));
        assertEquals(0x80FF0000, SignFormat.applyOpacity(0x00FF0000, 50F));
        assertEquals(0xFFFF0000, SignFormat.applyOpacity(0x00FF0000, 100F));
    }

    @Test
    void opacityRoundTrips() {
        assertEquals(255, SignColor.opacityToAlpha(100F));
        assertEquals(0, SignColor.opacityToAlpha(0F));
        assertEquals(128, SignColor.opacityToAlpha(50.2F));
        // 越界夹到 0–100
        assertEquals(0, SignColor.opacityToAlpha(-30F));
        assertEquals(255, SignColor.opacityToAlpha(900F));
        assertEquals("100", SignColor.alphaToOpacity(0xFFFFFFFF));
        assertEquals("0", SignColor.alphaToOpacity(0x00FFFFFF));
        assertEquals("50.2", SignColor.alphaToOpacity(SignColor.withAlpha(0, 128)));
    }

    @Test
    void withAlphaReplacesOnlyAlpha() {
        assertEquals(0x33123456, SignColor.withAlpha(0xFF123456, 0x33));
        assertEquals(0xFF123456, SignColor.withAlpha(0x00123456, 255));
    }

    // ===== 解析工具 =====

    @Test
    void parseUnitAllowsHalfStepsOnly() {
        assertEquals(3F, SignFormat.parseUnit("3"));
        assertEquals(3F, SignFormat.parseUnit("3.0"));
        assertEquals(3.5F, SignFormat.parseUnit("3.5"));
        // 四分之一被吸到 0.5 步进
        assertEquals(3.5F, SignFormat.parseUnit("3.4"));
        assertEquals(-2F, SignFormat.parseUnit("-2"));
        assertNull(SignFormat.parseUnit(null));
        assertNull(SignFormat.parseUnit(""));
        assertNull(SignFormat.parseUnit("abc"));
        assertNull(SignFormat.parseUnit("NaN"));
    }

    @Test
    void parseIntRejectsOutOfRange() {
        assertEquals(2, SignFormat.parseInt("2", 1, 4));
        // 超范围一律返回 null（UI 方案 §5.3：回退旧值），不做静默 clamp
        assertNull(SignFormat.parseInt("99", 1, 4));
        assertNull(SignFormat.parseInt("0", 1, 4));
        assertNull(SignFormat.parseInt("5", 1, 4));
        assertNull(SignFormat.parseInt("x", 1, 4));
    }

    @Test
    void parsePercentAcceptsBareNumberAndSuffix() {
        assertEquals(100F, SignFormat.parsePercent("100"));
        assertEquals(100F, SignFormat.parsePercent("100%"));
        assertEquals(50.5F, SignFormat.parsePercent(" 50.5 % "));
        assertNull(SignFormat.parsePercent("101"));
        assertNull(SignFormat.parsePercent("-1"));
        assertNull(SignFormat.parsePercent(null));
    }

    @Test
    void parseRgbRejectsWrongLength() {
        assertEquals(0xFFFFFF, SignFormat.parseRgb("#FFFFFF"));
        assertEquals(0xFFFFFF, SignFormat.parseRgb("fff"));
        assertNull(SignFormat.parseRgb("#FFFF"));
        assertNull(SignFormat.parseRgb("#FFFFFFF"));
        assertNull(SignFormat.parseRgb("xyzxyz"));
        assertNull(SignFormat.parseRgb(null));
    }

    @Test
    void trimDropsRedundantZeroFraction() {
        assertEquals("3", SignFormat.trim(3F));
        assertEquals("3.5", SignFormat.trim(3.5F));
        assertEquals("0", SignFormat.trim(0F));
        assertEquals("-1", SignFormat.trim(-1F));
    }

    @Test
    void commonRotationLockAndGroupRoundTrip() {
        final SignDocument doc = new SignDocument(0xFF000000);
        final SignElement.Text text = new SignElement.Text("t1", 10F, 10F, 20F, 10F);
        text.text = "组";
        text.rotation = 450F;
        text.locked = true;
        text.group = "g7";
        doc.elements.add(text);
        doc.assignIds();
        doc.sanitize();

        final SignDocument back = SignDocument.parse(doc.toJsonString());
        assertNotNull(back);
        final SignElement.Text restored = (SignElement.Text) back.byId("t1");
        assertNotNull(restored);
        assertEquals(90F, restored.rotation);
        assertTrue(restored.locked);
        assertEquals("g7", restored.group);
    }

    @Test
    void rotatedElementHitTestUsesLocalSpace() {
        final SignElement.Rect rect = new SignElement.Rect("r", 10F, 10F, 20F, 10F);
        rect.rotation = 90F;
        assertTrue(rect.contains(20F, 15F));
        // 旋转 90° 后，原来左右方向变成上下方向
        assertTrue(rect.contains(20F, 23F));
        assertFalse(rect.contains(30F, 15F));
    }

    @Test
    void arrowKeepsAspectAndDirection() {
        final SignElement.Shape arrow = new SignElement.Shape("a", 4F, 8F, 24F, 10F,
                SignElement.Shape.Kind.ARROW);
        arrow.direction = 2;
        arrow.lockRatio = true;
        arrow.clamp();
        assertFalse(arrow.lockRatio);
        assertEquals(24F, arrow.w);
        assertEquals(10F, arrow.h);
        assertEquals(2, arrow.direction);
        final SignElement back = SignElement.read(arrow.write());
        assertNotNull(back);
        final SignElement.Shape restored = (SignElement.Shape) back;
        assertEquals(SignElement.Shape.Kind.ARROW, restored.kind);
        assertEquals(2, restored.direction);
        assertFalse(restored.lockRatio);
    }

    // ===== 形状（圆 / 圆环 / 三角形）=====

    @Test
    void shapeRoundTripKeepsFields() {
        final SignDocument doc = new SignDocument(0xFF000000);
        final SignElement.Shape circle = new SignElement.Shape("s1", 10F, 12F, 20F, 20F,
                SignElement.Shape.Kind.CIRCLE);
        circle.fill = 0xFF123456;
        circle.stroke = 0xFFABCDEF;
        circle.strokeWidth = 2;
        circle.lockRatio = true;
        final SignElement.Shape triangle = new SignElement.Shape("", 30F, 20F, 20F, 18F,
                SignElement.Shape.Kind.TRIANGLE);
        triangle.direction = 3;
        triangle.lockRatio = false;
        doc.elements.add(circle);
        doc.elements.add(triangle);
        doc.assignIds();
        doc.sanitize();

        final SignDocument back = SignDocument.parse(doc.toJsonString());
        assertNotNull(back);
        final SignElement.Shape backCircle = (SignElement.Shape) back.byId("s1");
        assertNotNull(backCircle);
        assertEquals(SignElement.Shape.Kind.CIRCLE, backCircle.kind);
        assertEquals(0xFF123456, backCircle.fill);
        assertEquals(0xFFABCDEF, backCircle.stroke);
        assertEquals(2, backCircle.strokeWidth);
        final SignElement.Shape backTriangle = (SignElement.Shape) back.elements.stream()
                .filter(element -> element instanceof SignElement.Shape shape
                        && shape.kind == SignElement.Shape.Kind.TRIANGLE)
                .findFirst().orElseThrow();
        assertEquals(3, backTriangle.direction);
        assertFalse(backTriangle.lockRatio);
    }

    @Test
    void shapeClampEnforcesRingAndRatio() {
        final SignElement.Shape ring = new SignElement.Shape("r", 0F, 0F, 30F, 18F,
                SignElement.Shape.Kind.RING);
        ring.lockRatio = false;
        ring.ringWidth = 99;
        ring.strokeWidth = 99;
        ring.clamp();
        assertTrue(ring.lockRatio);
        assertEquals(18F, ring.w);
        assertEquals(18F, ring.h);
        assertEquals(SignElement.MAX_RING_WIDTH, ring.ringWidth);
        assertEquals(SignElement.MAX_STROKE_WIDTH, ring.strokeWidth);

        final SignElement.Shape circle = new SignElement.Shape("c", 0F, 0F, 30F, 18F,
                SignElement.Shape.Kind.CIRCLE);
        circle.lockRatio = true;
        circle.clamp();
        assertEquals(18F, circle.w);
        assertEquals(18F, circle.h);

        final SignElement.Shape triangle = new SignElement.Shape("t", 0F, 0F, 30F, 18F,
                SignElement.Shape.Kind.TRIANGLE);
        triangle.lockRatio = false;
        triangle.direction = 9;
        triangle.clamp();
        assertEquals(3, triangle.direction);
        assertEquals(30F, triangle.w);
        assertEquals(18F, triangle.h);
    }

    @Test
    void unknownShapeKindIsDropped() {
        assertNull(SignElement.read(com.google.gson.JsonParser.parseString(
                "{\"type\":\"shape\",\"shape\":\"hexagon\",\"x\":0,\"y\":0,\"w\":10,\"h\":10}")
                .getAsJsonObject()));
    }

    @Test
    void badgeRouteNameForcesSquareAndRoundTrips() {
        final SignElement.Badge badge = new SignElement.Badge("b2", 4F, 8F, 30F, 20F);
        badge.routeName = "1号线|Line 1";
        badge.routeColor = 0xFF6AA84F;
        badge.text = "ignored";
        badge.clamp();
        assertEquals(20F, badge.w);
        assertEquals(20F, badge.h);

        final SignElement back = SignElement.read(badge.write());
        assertNotNull(back);
        final SignElement.Badge restored = (SignElement.Badge) back;
        assertEquals("1号线|Line 1", restored.routeName);
        assertEquals(0xFF6AA84F, restored.routeColor);
        assertEquals(20F, restored.w);
        assertEquals(20F, restored.h);
    }

    @Test
    void badgeRoundTripAndClamp() {
        final SignDocument doc = new SignDocument(0xFF000000);
        final SignElement.Badge badge = new SignElement.Badge("b1", 10F, 20F, 22F, 12F);
        badge.text = "123456789012";
        badge.textColor = 0xFFFF0000;
        badge.textSize = 9;
        badge.radius = 99;
        badge.strokeWidth = 99;
        doc.elements.add(badge);
        doc.assignIds();
        doc.sanitize();

        final SignDocument back = SignDocument.parse(doc.toJsonString());
        assertNotNull(back);
        final SignElement.Badge restored = (SignElement.Badge) back.byId("b1");
        assertNotNull(restored);
        assertEquals("12345678", restored.text);
        assertEquals(0xFFFF0000, restored.textColor);
        assertEquals(SignElement.MAX_SIZE, restored.textSize);
        assertEquals(SignElement.MAX_RADIUS, restored.radius);
        assertEquals(SignElement.MAX_STROKE_WIDTH, restored.strokeWidth);
        assertEquals(22F, restored.w);
        assertEquals(12F, restored.h);
    }

    // ===== 多选批量操作 =====

    @Test
    void duplicateAllCopiesEachSelectedElement() {
        final SignDocument doc = SignDocument.demo();
        final List<SignElement> copies = doc.duplicateAll(List.of("e1", "e2"));

        assertEquals(2, copies.size());
        assertEquals(6, doc.elements.size());
        // 副本获得新 id，并按 +2 单位叠放
        assertSame(copies.get(0), doc.elements.get(4));
        assertFalse(copies.get(0).id.equals("e1"));
        assertEquals(2F, copies.get(0).x);
        assertEquals(2F, copies.get(0).y);
    }

    @Test
    void removeAllDeletesEverySelectedElement() {
        final SignDocument doc = SignDocument.demo();
        assertEquals(2, doc.removeAll(List.of("e2", "e4")));
        assertEquals(2, doc.elements.size());
        assertNull(doc.byId("e2"));
        assertNull(doc.byId("e4"));
        assertNotNull(doc.byId("e1"));
    }

    @Test
    void raiseAllMovesGroupUpOneLayer() {
        final SignDocument doc = SignDocument.demo();
        assertTrue(doc.raiseAll(List.of("e1", "e2")));
        assertEquals(List.of("e3", "e1", "e2", "e4"), ids(doc));
    }

    @Test
    void lowerAllMovesGroupDownOneLayer() {
        final SignDocument doc = SignDocument.demo();
        assertTrue(doc.lowerAll(List.of("e3", "e4")));
        assertEquals(List.of("e1", "e3", "e4", "e2"), ids(doc));
    }

    @Test
    void raiseAllStopsAtTopWithoutCorruptingOrder() {
        final SignDocument doc = SignDocument.demo();
        assertFalse(doc.raiseAll(List.of("e4")));
        assertEquals(List.of("e1", "e2", "e3", "e4"), ids(doc));
    }

    private static List<String> ids(final SignDocument doc) {
        return doc.elements.stream().map(element -> element.id).toList();
    }
}
