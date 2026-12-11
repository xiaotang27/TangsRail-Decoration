# 立式信息牌 · 制作规划（纯 MC 字体版）

对象：`立式信息牌.json`（`dttt` 面 7.658 × 5.448 模型像素，绕 Z 轴 −45°，牌心离地 1.148 格）
目标：刷子右键打开类 PowerPoint 的编辑界面，编辑**文本 + 几何图形 + 贴图资源**，烘焙成动态贴图贴到 `dttt` 上。

---

## 0. 结论先行

| 项 | 结论 |
|---|---|
| 字体 | 只用 `Minecraft.getInstance().font`，不打包字体、不碰 AWT |
| 文本怎么变成贴图 | **离屏 FBO 烘焙**：`GuiGraphics` 在 540×384 的 `TextureTarget` 里画 → `NativeImage.downloadTexture` 回读 → `DynamicTexture` |
| 编辑器怎么预览 | 同一套 `SignCanvas.draw(...)`，按 6× 直接画在界面上（同代码、同布局，所见即所烘） |
| 画布 | **90 × 64 单位**，1 单位 = 1 个字体像素（scale 1） |
| 世界密度 | **188 单位 / 格**（1 单位 ≈ 5.318 mm） |
| 贴图 | **540 × 384**（6×），RGBA 约 810 KiB / 块 |
| 内容 | 文本 + 矩形/线 + **assets 贴图引用**（原版 / mod / 资源包） |
| 图像 | 只存 `ResourceLocation` + 源区域，**不传图、不嵌图**；缺图显示占位并提示 |
| 内容上限 | 字号 1–4×；1× 时约 10 汉字/行、7 行；最多 32 个元素 |
| 第一件事 | **M0 先验证 FBO 烘焙**，通过再铺编辑器 |

**为什么不能用 AWT**：MC 的字体是 GPU 字形图集（`FontTexture` 只 `TextureUtil.prepareImage` + 逐字形上传，**不保留 `NativeImage`**），CPU 拿不到字形位图。想“用 MC 字体烘一张图”，只有两条路：FBO 回读，或把文字改成逐帧几何。前者保留“一张动态贴图”的产品形态、z 序和发光都简单；后者每个牌子每帧几十个四边形，且贴图和文字分属不同 `RenderType`，前后遮挡不稳定。

**为什么不是逐帧几何**：`大站名牌` 那套 AWT 烘焙是“一次烘、之后每帧只画一个面”。逐帧画文字会把每帧成本从 1 个四边形抬到几十上百个，还会让“文字压在色块上 / 色块压住文字”这种 PPT 级图层失效。

---

## 1. 已核实的技术前提（1.20.1 / mojmap）

| 需要 | API | 核实结果 |
|---|---|---|
| 画文字 | `Font.drawInBatch(String/Component/FormattedCharSequence, x, y, color, shadow, Matrix4f, MultiBufferSource, DisplayMode, light, overlay)` | 有；`GuiGraphics.drawString` 是它的包装 |
| 换行 | `Font.split(FormattedText, int width)` | 有，返回 `List<FormattedCharSequence>`；CJK 按字断行 |
| 量宽 | `Font.width(String/FormattedText/FormattedCharSequence)`、`Font.lineHeight`（默认 9） | 有 |
| 描边 | `Font.drawInBatch8xOutline(...)` | 有（8 向描边） |
| 文字攒批 | `GuiGraphics` 把文字塞进 `BufferSource`，`fill` 却是即时画 | **z 序要手动 `gg.flush()` 控制** |
| 离屏 | `new TextureTarget(w, h, useDepth, clearError)` → `bindWrite(true)` / `clear(Minecraft.ON_OSX)` | 有 |
| 投影保存 | `RenderSystem.backupProjectionMatrix()` / `restoreProjectionMatrix()` / `setProjectionMatrix(Matrix4f, VertexSorting)` | 有 |
| 回读 | `NativeImage.downloadTexture(int level, boolean flipY)`（下载**当前绑定**的贴图） | 有；`GlStateManager._bindTexture(rt.getColorTextureId())` 先绑 |
| 光照贴图 | `Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer()` | 有；1.20.1 没有公开的 `LIGHTMAP_TEXTURE_LOCATION`，走这个方法绑到 unit 2 |
| 贴图 | `new DynamicTexture(NativeImage)` + `TextureManager.register` | 有 |
| 取模型面 | `TrdmModel.loadRotated` / `faceCorners(RotElement, Direction)` / `emitModel(..., skipNames)` | 有；`RenderTrdmPis2` 已用这套从模型里取屏幕面 |
| 发光层 | `MoreRenderLayers.getLight(ResourceLocation, boolean)` | 有（现有 PIS 在用） |

> 注意：`NativeImage.get/setPixelRGBA` 名义是 RGBA，**实际是 ABGR 打包**（项目里 `SignBakeBench` 就在换 R/B）。预乘反算、通道处理都按 A/B/G/R 取。

---

## 2. 尺寸、坐标与画布

### 2.1 模型读数

| 项 | 值 |
|---|---|
| `dttt` 面 | 7.65793 × 5.44823 模型像素 = **0.47862 × 0.34051 格** |
| 宽高比 | **1.4056**（≈ A3 横放 1.414） |
| 姿态 | 绕 Z 轴 −45°，牌心 (7.449, 18.364, 7.997) px = 离地 1.148 格 |
| 厚度 | 0（`from.x == to.x`，只有 EAST/WEST 两个面有面积，NORTH/SOUTH 退化成线） |
| 朝向 | 未旋转前法线朝 −X；旋转后朝“上 + −X”，随方块 yaw 转到观众方向 |

### 2.2 画布

- **90 × 64 单位**，1 单位 = 1 个字体像素。
- 世界密度 **188 单位/格**：`90 / 0.47862 ≈ 188.05`、`64 / 0.34051 ≈ 187.95`，取 188。
- 物理：1 单位 = **5.318 mm**；整块面 479 × 340 mm。
- 烘焙倍率 **6×** → **540 × 384**：1 单位 = 6 texel，1 texel = 0.886 mm。
- 编辑器缩放 **6×** → 540 × 384 设计像素，和烘焙 1:1；缩放 4×/8× 只影响显示，不影响文档。

### 2.3 字号档位（`size` 是整数倍，不能是 1.5）

| size | 字身高 | 行高 | 一屏行数 | 面板占比 |
|---|---|---|---|---|
| 1× | 8 单位 (42.5 mm) | 9 单位 (47.9 mm) | 7 | 1/7 |
| 2× | 16 单位 (85.1 mm) | 18 单位 | 3 | 1/3.5 |
| 3× | 24 单位 | 27 单位 | 2 | 1/2.4 |
| 4× | 32 单位 | 36 单位 | 1 | 1/1.8 |

推荐：主标题 2×、正文/英文 1×、最多 3 行主信息。**1× 是下限**——再小就低于 MC 字体的原生像素，只能靠缩字号以外的办法（减少内容）。

### 2.4 每行能放多少

| size | 汉字宽 ≈9 | 拉丁宽 ≈6 |
|---|---|---|
| 1× | ≈10 字 | ≈15 字符 |
| 2× | ≈5 字 | ≈7 字符 |

这就是“和原版告示牌差不多密度”的锚点：原版告示牌 0.875 格宽 / 96 px·格⁻¹ ≈ 84 px；这里是 0.479 格宽 / 188 px·格⁻¹ ≈ 90 px。

---

## 3. 架构与类

```
block/BlockTrdmStandingInfoBoard        方块 + TileEntity（doc / rev）
render/RenderTrdmStandingInfoBoard      BER：外壳 + dttt 四边形
board/SignDocument                      文档 + JSON codec + sanitize
board/SignElement                       sealed：TextElement / RectElement / ImageElement…
board/SignCanvas                        画布绘制（GuiGraphics，编辑器和烘焙共用）
board/SignLayout                        纯函数：量宽 / 换行 / 自适应 / 对齐（可单测）
board/SignSurface                       从模型 dttt 取四角 + 法线 + 宽高
board/SignTextureBaker                  FBO 烘焙队列 + DynamicTexture 缓存 + 失效
client/StandingInfoBoardScreen          编辑器（继承 TrdmScreenBase）
client/TexturePickerScreen              贴图浏览器（搜索 / 分组 / 网格 / 插入）
net/TrdmControlNetwork                  + SIGN_DOCUMENT 包
```

数据流：

```
编辑器改本地 doc → 点“完成” → C2S(SIGN_DOCUMENT, pos, rev, json)
   → 服务端 sanitize / rev 校验 → TileEntity.setDocument → markSynced
   → S2C 块实体数据 → 客户端 rev 变化 → SignTextureBaker.request
   → WorldRenderEvents.END 烘焙 → 下一帧 BER 画新贴图
```

---

## 4. 文档模型

### 4.1 JSON（存 NBT 的字符串，不存贴图）

```json
{
  "v": 1,
  "canvas": [90, 64],
  "bg": "transparent",
  "elements": [
    {
      "id": "e1", "type": "rect",
      "x": 0, "y": 0, "w": 90, "h": 18,
      "fill": "#FF1E5AA8", "radius": 0
    },
    {
      "id": "e2", "type": "text",
      "x": 3, "y": 2, "w": 84, "h": 14,
      "text": "人民广场\nPeople's Square",
      "size": 1, "color": "#FFFFFFFF",
      "align": "center", "valign": "middle",
      "shadow": true, "outline": false, "fit": "shrink"
    },
    {
      "id": "e3", "type": "image",
      "x": 72, "y": 46, "w": 14, "h": 14,
      "src": "minecraft:textures/item/minecart.png",
      "u": 0, "v": 0, "sw": 16, "sh": 16,
      "tint": "#FFFFFFFF"
    }
  ]
}
```

### 4.2 字段

| 字段 | 说明 |
|---|---|
| `v` | 文档版本，加载时迁移 |
| `canvas` | 固定 `[90, 64]`，写进文档是为了以后换画布能识别 |
| `bg` | `"transparent"` 或 `#AARRGGBB`；透明时烘焙后要做预乘反算 |
| `elements[]` | **数组顺序 = 图层顺序**（后面的在上），不做显式 z |
| 通用 | `id` / `type` / `x,y,w,h`（单位，允许 0.5） |
| 文本 | `text`（≤512 字，最多 8 行）/ `size` 1–4 / `color` / `align`（left、center、right）/ `valign`（top、middle、bottom）/ `shadow` / `outline` / `fit`（none、shrink）/ `lineGap` |
| 矩形 | `fill` / `stroke` / `strokeWidth` / `radius`（像素圆角） |
| 图像 | `src`（`namespace:textures/**/*.png`）/ `u,v,sw,sh`（源区域，默认整张）/ `tint`（默认白） |
| 线 | 用 `rect` 的退化写法（`h`≤1 或 `w`≤1），v1 不单开类型 |

### 4.3 限制与校验

| 项 | 上限 |
|---|---|
| 元素数 | 32 |
| 单文本 | 512 字符 / 8 行 |
| 文档 | 8 KiB（UTF-8） |
| 字号 | 1–4 |
| 坐标 | clamp 到 `[-8, 98] × [-8, 72]` |
| 颜色 | 只接受 `#AARRGGBB`，解析失败用默认 |
| 图像源 | ≤128 字符，必须 `namespace:textures/**/*.png`；**禁止 `..`**；服务端只验格式，不验存在 |
| 源区域 | `u,v ≥ 0`，`1 ≤ sw,sh ≤ 4096`，`u+sw, v+sh ≤ 8192` |

服务端 `SignDocument.sanitize(json)` 必须做：字节数、元素数、字符串去控制字符（保留 `\n`）、数值 clamp、未知类型丢弃、`v` 不认识就拒绝。**客户端校验只是体验，服务端校验才是安全边界。**

---

## 5. 文本系统

### 5.1 文本元素属性

- 内容：多行，`\n` 分段；空行保留。
- 字号：1–4×（整数）。
- 颜色：ARGB；`drawString` 的 color 直接吃 ARGB。
- 对齐：水平三档 + 垂直三档。
- 装饰：阴影（`shadow=true`）、8 向描边（`drawInBatch8xOutline`）、`§` 行内颜色（v2）。
- 适配：`shrink`（自动降字号）或 `none`（溢出就溢出，编辑器标红）。
- 行距：`Font.lineHeight(9) × size + lineGap`。

### 5.2 排版（纯函数，`SignLayout`）

1. `maxWidth = floor(box.w / size)`（单位换算成“字体像素”）。
2. `lines = font.split(component, maxWidth)`；CJK 按字断、英文按词断。
3. 每行宽 `w = font.width(line) × size`。
4. 水平：`x = box.x + (align==center ? (box.w - w) / 2 : align==right ? box.w - w : 0)`，**取整到单位**（像素字体不要亚像素）。
5. 垂直：总高 `lines × 9 × size + (lines-1) × lineGap`；`valign` 决定起始 y。
6. 绘制：`pose.translate(x * S, y * S, 0)` → `pose.scale(size * S, size * S, 1)` → `drawString(font, line, 0, 0, color, shadow)`。
   `S` = 画布缩放（编辑器 6、烘焙 6）。**先按单位定位、再按 size 放大字形**，位置才不受 size 影响。

> `drawString` 的 x/y 是 `int`，但这里在 (0,0) 画、位置交给 `translate`，所以文本定位可以取 0.5 单位，布局不被 int 限制。

### 5.3 自适应（shrink）

```
for (size = 4; size >= 1; size--) {
    lines = font.split(component, floor(box.w / size));
    height = lines * (9 * size + lineGap);
    if (height <= box.h && 每行 w <= box.w) return size;
}
return 1;  // 还放不下 → 标 overflow
```

编辑器里 `overflow` 画红框 + “内容超出”提示；不会裁切（裁切在 FBO 里做 scissor 会和窗口坐标打架）。

### 5.4 样式

- 粗体/斜体/下划线：`Component` 的 `Style`（MC 字体自己会画粗体偏移、斜体剪切）。
- 阴影：`drawString(..., true)`；颜色自动取 `color * 0.25`。
- 描边：`drawInBatch8xOutline(seq, x, y, color, outlineColor, pose.last().pose(), buffers, light)`；只对小字号开，成本 ×9。
- 行内 `§`：v2 做，用小解析器把 `§0-9a-fk-or` 变成 `Component` 兄弟节点；v1 不允许输入 `§`（避免和颜色模型打架）。

### 5.5 输入控件

- 自建**多行输入框**（1.20.1 的 `EditBox` 只支持单行）：`StringBuilder` + 光标 + 选区 + 滚动 + `font.split` 换行显示。
- Enter 换行；**Ctrl+Enter 或“完成”按钮提交**；Esc 收起焦点（不关界面）。
- 粘贴：GLFW 剪贴板 → 去 `\r`、按 `\n` 分段、限制 512 字。
- IME：1.20.1 的输入框一般不在游戏内显示拼音组合串（只有系统候选窗），以实测为准；中文提交走 `charTyped`。这一点写进 M2 验收。
- ~~编辑器画布不显示光标（v1）；双击文本元素把焦点送到右侧输入框（v2 再做画布内光标）。~~ **v2 已实现**：双击文本 / 新建文本直接在画布上出光标，单击文本内定位（`SignTextCaret`），右侧多行框只做同步显示；文本支持 Shift 拖选、Ctrl+A/C/X/V 选区编辑。

### 5.6 可读性建议（写进编辑器提示）

- 1× 字 = 42 mm 字身，2 m 外约 33 屏幕像素高；3 m 外约 22 px，仍是下限。
- 深色底 + 白字 + 阴影/描边 > 纯文字；金属底上尤其。
- 一屏最多 3 行主信息；英文行和中文行分两个文本框，各自对齐更容易调。

### 5.7 已知限制

- 字号只能整数倍，1.5× 会让字形像素大小不均。
- 文本旋转 v1 只支持 0°（像素字体旋转会走样）；90°/任意角 v2。
- 字体由资源包决定：换字体包后度量会变，靠 shrink + overflow 兜底，不保证和作者机器 1:1。

---

## 6. 图形系统

### 6.1 v1（够做一块信息牌）

| 形状 | 实现 |
|---|---|
| 矩形 | `GuiGraphics.fill(x1,y1,x2,y2,argb)` |
| 圆角矩形 | 中间 3 个矩形 + 4 个角按半径逐行 `fill`（像素圆角，和 MC 风格一致，不做 AA） |
| 描边 | 4 条 `fill`（外框减内框） |
| 横线/竖线 | `fill` 退化矩形 |
| 图标/贴图 | `GuiGraphics.blit(ResourceLocation, ...)`，取 `sign_presets` 那批 PNG |

### 6.2 v2

- 椭圆/圆：逐行扫描 `fill`（≤64 行，烘焙一次，无所谓）。
- 箭头：矩形 + 三角扫描。
- 线路徽章：圆角矩形 + 内嵌文本（复用文本排版，居中对齐）——这是最值钱的复合元素。
- 分组、锁定、任意角度旋转。

### 6.3 颜色与层级

- 颜色统一 `#AARRGGBB`；取色器复用 `PsdLightColorScreen` 的 SV 方块 + 色相条 + 十六进制 + 常用色，做成弹出面板（v1 先做 16 色 + hex 输入）。
- 图层顺序 = `elements` 顺序；上移/下移就是数组交换。
- **z 序靠 `gg.flush()`**：`fill` 是即时画、文字是攒批，每次画完文字就 `flush()` 一次，顺序才和数组一致。烘焙和编辑器两边都走这个规则。

### 6.4 图像元素（引用 assets 贴图）

**能插什么**：任何 `assets/*/textures/**/*.png`——原版、mod、资源包都算。文档里只存 `ResourceLocation` + 源区域，**不写图片字节**：同步只有几十字节，也没有二次分发贴图的版权问题。

**怎么列**（贴图浏览器打开时扫一次，缓存到资源重载）：

```java
Map<ResourceLocation, Resource> all = Minecraft.getInstance().getResourceManager()
        .listResources("textures", p -> p.getPath().endsWith(".png"));
```

- 分组：`minecraft` 优先，其余按命名空间；再按 `textures/block|item|gui|entity|...` 分类。
- 搜索：path 子串 + `命名空间:` 前缀；几千条一次扫完，别在每帧里扫。
- 资源重载（`/f3+t`）清空重建。

**怎么画**（拉伸到元素框，用 11 参重载）：

```java
gg.blit(loc, x, y, w, h, u, v, sw, sh, texW, texH);   // u/v/sw/sh/texW/texH 都是贴图像素
```

- 整张：`u=v=0, sw=texW, sh=texH`；插入时用 `NativeImage.read` 量一次源尺寸，按比例给默认框（24×24 单位）。
- `tint`：`gg.setColor(r,g,b,a)` → `blit` → `gg.setColor(1,1,1,1)`；透明度走 tint 的 alpha。
- 别把像素图糊掉：贴图过滤由资源包/`.mcmeta` 决定（不一定是最近邻），6× 烘焙下把框的宽高吸到源像素的整数倍（16px 贴图 → 24/32 单位），插值就落在 texel 中心；不强制，自由拉伸也允许。
- 动图（`.mcmeta` 带 `animation`）：v1 只取第一帧，列表里标“动图”；逐帧播放在 v1.5 单独做一层 quad。

**找不到怎么办**（关键）：

- 服务端**验不了存在性**（它不知道客户端装了什么资源包），只校验 `ResourceLocation` 格式。
- 客户端在**插入时 / 资源重载后**各查一次 `getResource(loc).isEmpty()`，把 missing 标志缓存起来；不要每帧查（会走资源管理器）。失败画品红/黑格 + “?” 占位，编辑器标红“本机缺少此贴图”。
- 文档里的 id 不变：换回资源包就恢复；换包后清缓存重查。
- 这是“引用资源”的固有代价：别人的私有包贴图，你这边就是看不到。规划里不做“把图烘进文档”——会把 8 KiB 文档撑爆，也有版权问题。

**和物品图标的区别**：`textures/item/*.png` 是平面图，能直接插；但方块类物品的平面贴图 ≠ 物品图标（那是 3D 模型渲染）。要“真图标”得把 `ItemRenderer` 渲进一张小贴图，放 v2。

**编辑体验**：

- 工具栏“图片”按钮 → `TexturePickerScreen`：搜索框、命名空间/分类筛选、8×4 网格、翻页、双击插入。
- 命名空间下拉显示 mod 名（`FabricLoader.getModContainer(ns)`），`minecraft` 固定第一；分类按 `textures/` 下一级目录。
- 网格单元画缩略图 + path；缺图（理论上不会，浏览列表来自 resource manager）显示占位。
- 插入后 8 个手柄缩放；Shift 锁比例；属性面板可换图、填源区域、调 tint。
- 整幅背景也能用：`x=0, y=0, w=90, h=64` 的图片元素就是一张铺满的底图（比矩形+渐变省事，但要注意 45° 面上文字压图的可读性）。
- 内存：浏览会按需加载贴图（`TextureManager` 不主动卸载）；一页 32 张、多数 16×16，可接受；翻很多页内存会涨，v1.5 再做缩略图缓存/释放。

---

## 7. 编辑器

### 7.1 布局（`TrdmScreenBase` 960 × 540 设计坐标）

| 区域 | 内容 |
|---|---|
| 左侧栏 34 | 工具：选择 V / 文本 T / 矩形 R / 线 L / 图片 I |
| 画布 | 540 × 384 @ (57, 92)，6×；棋盘格表示透明；1 单位网格可开关 |
| 右侧 240 | “属性 / 图层”双页签；属性面板按元素类型切换 |
| 顶部 | 撤销 / 重做 / 网格 / 预览 / 取消 / 完成（84×24 按钮） |
| 底部 | 模板快捷条（v1 留空；M5 改为文件菜单导入/导出 JSON，模板作为示例文件） |

### 7.2 交互

- 点选 / Shift 加选（v1.5）/ 框选（v1.5）。
- 拖动移动（吸附 1 单位，Shift 锁轴；吸附开时另有元素/画布中线参考线）；空格 + 拖动平移画布。
- 组合 / 锁定 / 任意角度旋转（v2 已实现）；同组元素整组选中与移动。
- 8 个手柄缩放（最小 2×2 单位；Shift 等比）。
- Delete 删除；Ctrl+D 复制；Ctrl+C/V 复制粘贴（v1.5）。
- 双击文本 → 画布内原地编辑（单击定位光标；右侧内容框同步显示；Shift 扩选、Ctrl+A/C/X/V）。
- 文件菜单导入/导出 `trdm_signs/*.json`，导入列表按最近修改排序；内置模板以示例文件形式提供。
- 图片：工具 I → `TexturePickerScreen` → 双击插入；插入后和矩形一样拖动/缩放。
- 画布外点击 → 取消选择。

### 7.3 快捷键

| 键 | 动作 |
|---|---|
| V/T/R/L | 工具 |
| 方向键 | 微调 1 单位（Shift 5） |
| Ctrl+Z / Ctrl+Y | 撤销 / 重做 |
| Ctrl+D | 复制 |
| Delete | 删除 |
| Esc | 取消选择 / 关界面（有未保存改动时确认） |

### 7.4 撤销

- 快照式：每步存整份 JSON（≤8 KiB），栈深 50。
- 拖动/输入用“开始前快照”，松手/失焦才入栈，避免每帧一条。
- 撤销后重建本地 doc 并重绘；不触发烘焙（只在保存后烘）。

### 7.5 保存

- 打开时把服务端 doc 拷贝成本地副本；改动只改副本。
- “完成”：`TrdmControlClient.sendSignDocument(pos, rev, json)`；本地 BE 先写一份（当帧预览），服务端确认后 rev 更新。
- “取消”：丢弃副本，界面关闭，世界不动。
- 服务端 rev 不一致（别人改过）→ 拒绝并回包当前 doc，编辑器提示“已被其他人修改”。

### 7.6 预览

- 画布本身就是纹理 1:1（6×）。
- v2 加“斜视预览”小窗：把同一张画布按 45° 后仰纵向压 15%（站立视角）画一遍，检查远看效果。

---

## 8. 世界渲染

### 8.1 取 `dttt` 面

```java
List<RotElement> els = TrdmModel.loadRotated(MODEL);
RotElement dttt = els.stream().filter(e -> "dttt".equals(e.name())).findFirst().orElseThrow();
Vec3[] c = TrdmModel.faceCorners(dttt, Direction.WEST);   // 零厚度只有 EAST/WEST 有面积
for (int i = 0; i < 4; i++) c[i] = dttt.rotate(c[i]);     // 应用元素旋转
// TL, TR, BR, BL → 世界（按方块 FACING 映射），UV 0..1
```

- 法线 = `(TR-TL) × (BL-TL)` 归一化；若和旋转后的 WEST 法线反向就取反。
- 外表面沿法线再挪 `0.02 / 16` 格（沿用 `RenderTrdmPis` 的 `SURFACE_GAP`）。
- 背面暂不画（v1）；要做就镜像一份或复用同一张图。

### 8.2 外壳

- `TrdmModel.emitModel(pose, buffers, els, origin, xAxis, yAxis, zAxis, 8, 8, 8, 1/16, light, Set.of("dttt"))`，`RenderShape.INVISIBLE`。
- 贴图 `trdm:block/model_metal`；和现有 PIS 一样用 cutout 画。
- `getRenderBoundingBox` 必须覆盖到 y≈1.4（`new AABB(pos).inflate(0.2, 0.5, 0.2)`），否则牌顶会被裁。

### 8.3 烘焙（`WorldRenderEvents.END`，每次 ≤2 张）

```java
Minecraft mc = Minecraft.getInstance();
rt.setClearColor(0, 0, 0, 0);
rt.bindWrite(true);                    // 先绑 FBO，再 clear；顺序反了会清掉主画面
rt.clear(Minecraft.ON_OSX);

RenderSystem.backupProjectionMatrix();
RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, W, H, 0, 1000, 21000),
        VertexSorting.ORTHOGRAPHIC_Z);
mc.gameRenderer.lightTexture().turnOnLightLayer();   // 光照贴图绑到 unit 2

MultiBufferSource.BufferSource buffers =
        MultiBufferSource.immediate(Tesselator.getInstance().getBuilder());
GuiGraphics gg = new GuiGraphics(mc, buffers);
gg.pose().translate(0, 0, -2000);
SignCanvas.draw(gg, doc, 6);      // 90×64 → 540×384
gg.flush();

NativeImage image = new NativeImage(NativeImage.Format.RGBA, W, H, false);
GlStateManager._bindTexture(rt.getColorTextureId());
image.downloadTexture(0, true);   // 行翻转
unpremultiply(image);             // bg 透明时必做
DynamicTexture tex = new DynamicTexture(image);
mc.getTextureManager().register(location, tex);

rt.unbindWrite();
RenderSystem.restoreProjectionMatrix();
mc.getMainRenderTarget().bindWrite(true);
```

要点：
- 共用**一个** `TextureTarget(540, 384, true, Minecraft.ON_OSX)`，顺序烘焙，别每块牌一个 FBO。
- `downloadTexture` 下载的是**当前绑定**的贴图；先 `_bindTexture`。
- 透明背景时 FBO 里是预乘 alpha，回读后按 `a` 反算 RGB；不反算边缘会发黑。
- 光照贴图要显式绑（`turnOnLightLayer()`），否则文字 shader 可能采样到别的贴图。
- 光影（Iris）下 `getMainRenderTarget()` 不一定还是当前帧缓冲：先按上面的写法测；花屏就把烘焙挪到 GUI 阶段（有界面打开时）或 `RenderLevelStageEvent.AFTER_LEVEL`。

### 8.4 缓存与失效

- `Map<BlockPos, Entry>`：`ResourceLocation` + `rev` + `lastUse`。
- 失效条件：`rev` 变化 / 块实体卸载 / 资源重载（`/f3+t` 换字体包）。
- 资源重载监听：清空所有贴图并重新入队（文档不变，但字体度量可能变）。
- LRU：上限 64 张（≈52 MiB），超出释放最久未用的；距离 >48 格不烘焙、不画。

### 8.5 过滤、光照、发光

- `DynamicTexture` 默认线性过滤、无 mipmap；远处闪就手动 `glGenerateMipmap` + `GL_LINEAR_MIPMAP_LINEAR`（v1.5 再调）。
- 光照：`MoreRenderLayers.getLight(tex, false)` 走全亮（信息牌当灯箱），或 `entityTranslucent` 跟世界光照。
- **已实现（世界光照版）**：面板和外壳都用 BER 传进来的 `light`（= 方块位置的世界光照）当顶点 `uv2`，
  两边的明暗严格一致。面板**不要**再按 `SignSurface.centre()` 自己查一次亮度：那是方块内的
  局部坐标，当世界坐标用会查到世界原点附近的方块上，牌面会一直跟着那块地方的光照走
  （方块光偏暖、天光偏蓝，实机表现就是「旁边点着灯，牌面还是夜里那种蓝灰」）。
- “发光”做成方块属性/界面开关，复用 `RenderTrdmPis.MAX_LIGHT_GLOWING`。

### 8.6 边界情况

- 牌比方块高：包围盒 + `shouldRenderOffScreen`。
- 与背面金属板共面：`SURFACE_GAP`。
- 方块被活塞推动/破坏：BE 卸载时释放贴图。

---

## 9. 方块与资源

| 项 | 内容 |
|---|---|
| 方块 | `trdm:standing_info_board`，`FACING` 四向，`RenderShape.INVISIBLE`，`noOcclusion` |
| 碰撞箱 | 立杆 + 牌面（按实际模型收窄，别挡通道） |
| 物品 | `BlockItem` + 提示“刷子右键编辑” |
| 模型 | `assets/trdm/models/block/standing_info_board.json`（现有模型放进 assets，`dttt` 保留名字） |
| blockstate | 四向 y 旋转 |
| 战利品表 | 掉自身；**内容不随掉落保留**（同原版告示牌），靠模板/复制设计兜底 |
| 语言 | 中英两套：方块名、界面标签、工具提示 |
| 创造标签 | 跟随现有装饰方块分类 |

---

## 10. 网络与持久化

- **NBT**：`doc`（String）、`rev`（int）；`saveAdditional` / `load`；`getUpdateTag` = `saveWithoutMetadata`。
- **C2S** `trdm:standing_info_board`：`BlockPos` + `int rev` + `String json`（`writeUtf(json, 8192)`）。
- **服务端**：距离 ≤8 格、方块类型、8 KiB、`sanitize`、`rev` 比对 → `setDocument` + `markSynced`。
- **图像校验**：`src` 必须能被 `ResourceLocation.tryParse` 解析、path 以 `textures/` 开头、`.png` 结尾、**不含 `..`**（`ResourceLocation` 本身允许 `..`，别让文档能跳到 assets 目录外）；`u/v/sw/sh` 数值 clamp；**不校验贴图是否存在**（服务端没有客户端资源包）。
- **S2C**：走块实体数据包（现有 `ClientboundBlockEntityDataPacket` 模式），不另开大包。
- **失败**：非法包直接丢弃并记日志；rev 冲突回发最新 doc。
- **多人**：最后写入赢 + rev 冲突提示；不做实时协同。

---

## 11. 里程碑（粗估，单人）

| 阶段 | 内容 | 验收 | 估时 |
|---|---|---|---|
| **M0 技术验证** | FBO 烘焙：一段 MC 文字 + 一个色块 → 贴到 `dttt` | 游戏内看到中文；开关背包/F3/切维度不崩；烘焙 <5 ms；方向/透明正确 | 1–2 d |
| **M1 骨架** | 方块/模型/BE/BER/`SignSurface`/`SignDocument`/烘焙队列/调试命令 | `/trdm sign demo` 写入样例，牌子显示；重启/重连保留；他人可见 | 3–4 d |
| **M2 编辑器 MVP** | 画布 6×、选择/拖动/缩放、文本（多行/字号/颜色/对齐/阴影）、矩形/线、撤销、完成/取消 | 纯鼠标做 3 行双语牌；撤销 50 步；保存后重进一致 | 5–7 d |
| **M3 排版与图形** | shrink、行距、描边、圆角、智能参考线（已做）、对齐/分布、多选、复制粘贴、行级样式 | 5 分钟做出“线路导向”模板；对齐误差 ≤1 单位 | 4–5 d |
| **M4 图像资源** | `ImageElement` + 贴图浏览器（搜索/分组/网格）+ tint + 缺失占位 + 资源重载 | 插入原版/mod/资源包贴图；缺图不崩；换包后恢复或占位 | 3–4 d |
| **M5 模板** | 预设（站名牌/出口/公告）、复制设计到别的牌 | 放一块牌一键套模板 | 2–3 d |
| **M6 打磨** | 性能/内存/LRU/发光/i18n/文档/边界 | 50 块牌 60 fps；连续编辑 100 次内存稳定 | 3–4 d |

合计 **21–29 人日**。M0 是 go/no-go 闸门：不过就切回退方案（§13），别硬推。

---

## 12. 验收清单

**功能**
- [ ] 刷子右键打开；空手右键不打开
- [ ] 文本：多行、1–4×、颜色、三档对齐、阴影、shrink
- [ ] 图形：矩形（填充/描边/圆角）、横线/竖线
- [ ] 图像：插入原版 / mod / 资源包贴图，tint、缩放、换图
- [ ] 图层上移/下移；删除；撤销/重做
- [ ] 完成保存；取消不改；重进/重启保留
- [ ] 多人：A 保存，B 看到；rev 冲突有提示

**渲染**
- [ ] 中文/英文/数字/全角空格/`§`（v1 应被过滤）
- [ ] 缺图显示占位，不崩、不刷日志
- [ ] 图像放大不出现明显糊边（或接受线性过滤）
- [ ] 45° 面上无 z-fighting；背面不穿帮
- [ ] 资源包换字体后 `/f3+t` 重载不崩、内容自适应
- [ ] 发光模式与世界光照模式都正常

**性能**
- [ ] 50 块牌同屏 60 fps（渲染线程无烘焙抖动）
- [ ] 连续编辑 100 次，贴图数/内存稳定（LRU 生效）
- [ ] 烘焙队列单帧 ≤2 张，切世界不卡

**兼容**
- [ ] 与 Sodium/Iris 同开（至少不崩、贴图正常）
- [ ] 服务端独立运行（专用服务器无客户端代码）
- [ ] GUI 缩放 1–4 下编辑器布局不糊/不越界

---

## 13. 风险与回退

| 风险 | 影响 | 对策 |
|---|---|---|
| FBO 投影/状态污染 | 花屏、别的渲染错乱 | 只在 `WorldRenderEvents.END` 烘；`backup/restoreProjectionMatrix`；结束 `bindWrite` 回主目标 |
| 预乘 alpha | 透明边缘发黑 | 回读后反算；或默认不透明背景 |
| `GuiGraphics` 文字攒批 | 图层顺序错 | 每次文字后 `gg.flush()` |
| 字体被资源包换掉 | 排版溢出 | 运行时度量 + shrink + overflow 提示 |
| 他人缺贴图 | 看到占位 | 占位 + 编辑器警告；文档只存 id，换包可恢复 |
| 动图整张拉伸 | 变成长条 | 列表标“动图”，v1 只取第一帧；v1.5 再逐帧 |
| 浏览大量贴图 | VRAM 上涨 | 32/页分页；v1.5 做缩略图缓存/释放 |
| 贴图内存 | 大服内存涨 | LRU 64 + 距离裁剪 + 4× 降级选项 |
| 方块超出 1 格 | 牌顶被裁 | 扩 `getRenderBoundingBox` + `shouldRenderOffScreen` |
| IME 不显示组合串 | 中文输入体验差 | M2 实测；必要时给输入框加“候选提示”或建议玩家用系统输入 |
| 破坏丢内容 | 玩家白做 | 模板 + 复制设计；后续再做掉落物带 NBT |

**回退方案（M0 不过）**：文字改逐帧 `Font.drawInBatch` 几何，图形仍烘焙成贴图；接受“图形只能在文字下面”和图层次序限制，编辑器逻辑不变，只换 `SignCanvas` 的世界端实现。

---

## 14. 待拍板

1. **画布密度 188 单位/格**（1 单位 5.32 mm，≈10 汉字/行，画布 90×64）。密度是“字大 / 字多”的旋钮：降到 160 字更大但每行只有 ≈8.5 字（画布 77×55）；升到 224 每行 ≈12 字但字更小（画布 107×76）。定下后画布、字号档位、贴图尺寸一起锁。
2. **烘焙倍率 6×（540×384，810 KiB/块）**。内存紧就 4×（360×256，360 KiB），近距离会软。
3. **v1 范围**：文本 + 矩形 + 线 + 整张贴图（本文按这个排）；要不要把“线路徽章”和“图标”提前到 v1？它们最像真实信息牌，但会多 2–3 天。
4. **图像源区域**：`u/v/sw/sh` 字段 v1 就预留，但“框选源区域”的界面放 v1.5；如果第一版就要裁 GUI 精灵图（`widgets.png` 那类），M4 会多 1–2 天。

**明确不做（v1）**：本地图片文件上传/内嵌图片（只做 assets 资源引用）、自由曲线、富文本 run、多人实时协同、导出 PNG、任意角度旋转文本、AWT 字体。
