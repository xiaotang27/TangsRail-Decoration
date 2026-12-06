package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard;
import top.xiaotang27.trdm.board.SignCanvas;
import top.xiaotang27.trdm.board.SignDocument;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 信息牌贴图烘焙器：把文档用 {@link SignCanvas} 画进一张离屏 FBO（540×384，6×），
 * 回读成 {@link NativeImage}，上传成 {@link DynamicTexture} 给 BER 用。
 *
 * <p>为什么用 FBO 而不是 AWT：MC 字体只有 GPU 字形图集，CPU 拿不到字形位图
 * （主规划 §0）。编辑器里直接用同一套 {@code GuiGraphics} 画，世界端才需要烘成贴图。
 *
 * <p>时序：BER 每帧调 {@link #textureFor}；内容变了就往 {@link #PENDING} 里放一份，
 * 由 {@code WorldRenderEvents.END} 调 {@link #bakePending()} 在渲染线程上烘（每帧最多 2 张，
 * 避免编辑时卡顿）。烘焙完成前 BER 继续用上一张。
 */
public final class SignTextureBaker {

    /** 烘焙倍率：画布 90×64 → 540×384（主规划 §2.2）。 */
    public static final int SCALE = 6;
    public static final int WIDTH = SignDocument.CANVAS_W * SCALE;
    public static final int HEIGHT = SignDocument.CANVAS_H * SCALE;

    /** 缓存上限；每张 540×384 RGBA 约 810 KiB。 */
    private static final int MAX_CACHE = 64;
    private static final int MAX_BAKES_PER_FRAME = 2;

    private record Entry(String key, ResourceLocation location) {
    }

    private record Request(String key, String json) {
    }

    /** 按位置缓存；key = rev + 文档哈希，方块被拆掉重放同一位置时不会串内容。 */
    private static final Map<BlockPos, Entry> CACHE = new LinkedHashMap<>();
    private static final Map<BlockPos, Request> PENDING = new LinkedHashMap<>();
    /** 烘失败的内容指纹：同一份内容不每帧重试刷日志，资源重载后清空。 */
    private static final Set<String> FAILED = new HashSet<>();
    private static TextureTarget target;
    private static int counter;

    private SignTextureBaker() {
    }

    /**
     * BER 每帧取贴图。返回 {@code null} 表示还没烘好（先不画面板，或继续用上一张）。
     * 内容变化会排队，同一帧重复调用不会重复排队。
     */
    public static ResourceLocation textureFor(final BlockPos pos,
                                              final BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard board) {
        final String key = board.getRev() + ":" + board.getContentHash();
        final Entry entry = CACHE.get(pos);
        if (entry != null && entry.key().equals(key)) {
            return entry.location();
        }
        if (FAILED.contains(key)) {
            return entry == null ? null : entry.location();
        }
        PENDING.put(pos, new Request(key, board.getDocumentJson()));
        return entry == null ? null : entry.location();
    }

    /** 渲染线程上处理烘焙队列（WorldRenderEvents.END）。 */
    public static void bakePending() {
        if (PENDING.isEmpty()) {
            return;
        }
        final Minecraft mc = Minecraft.getInstance();
        final Level level = mc.level;
        if (level == null) {
            PENDING.clear();
            return;
        }
        final List<BlockPos> positions = new ArrayList<>(PENDING.keySet());
        int baked = 0;
        for (final BlockPos pos : positions) {
            if (baked >= MAX_BAKES_PER_FRAME) {
                break;
            }
            final Request request = PENDING.remove(pos);
            if (request == null) {
                continue;
            }
            if (bake(pos, request, mc, level)) {
                baked++;
            }
        }
    }

    /**
     * 烘一张。返回 false 表示请求已过期（方块/内容变了）或被跳过，不算进每帧预算。
     */
    private static boolean bake(final BlockPos pos, final Request request, final Minecraft mc,
                                final Level level) {
        if (!(level.getBlockEntity(pos)
                instanceof BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard board)) {
            return false;
        }
        if (!(board.getRev() + ":" + board.getContentHash()).equals(request.key())) {
            return false;   // 烘焙期间内容又变了，等下一次请求
        }
        final SignDocument doc = SignDocument.parse(request.json());
        if (doc == null) {
            return false;
        }

        // 空文档 + 透明底：不烘，直接记一个空缓存项，免得每帧重复排队
        if (doc.bg == null && doc.isEmpty()) {
            final Entry old = CACHE.remove(pos);
            release(old);
            CACHE.put(pos, new Entry(request.key(), null));
            trim(mc);
            return false;
        }

        if (target == null) {
            target = new TextureTarget(WIDTH, HEIGHT, true, Minecraft.ON_OSX);
        }

        NativeImage image = null;
        boolean imageOwned = false;
        ResourceLocation id = null;
        RenderSystem.backupProjectionMatrix();
        try {
            target.setClearColor(0F, 0F, 0F, 0F);
            target.bindWrite(true);
            target.clear(Minecraft.ON_OSX);

            RenderSystem.setProjectionMatrix(
                    new Matrix4f().setOrtho(0F, WIDTH, HEIGHT, 0F, 1000F, 21000F),
                    VertexSorting.ORTHOGRAPHIC_Z);
            mc.gameRenderer.lightTexture().turnOnLightLayer();

            final MultiBufferSource.BufferSource buffers =
                    MultiBufferSource.immediate(Tesselator.getInstance().getBuilder());
            final GuiGraphics graphics = new GuiGraphics(mc, buffers);
            final PoseStack pose = graphics.pose();
            pose.translate(0F, 0F, -2000F);
            SignCanvas.draw(graphics, doc, SCALE, false);
            graphics.flush();
            buffers.endBatch();

            image = readback();
            imageOwned = true;
            if (doc.bg == null) {
                unpremultiply(image);
            }

            id = new ResourceLocation(Trdm.MOD_ID, "sign_dynamic/" + (counter++));
            final DynamicTexture texture = new DynamicTexture(image);
            imageOwned = false;
            mc.getTextureManager().register(id, texture);
            texture.upload();
        } catch (final Exception e) {
            FAILED.add(request.key());
            Trdm.LOGGER.error("[sign] 烘焙信息牌贴图失败 @ {}", pos, e);
            return false;
        } finally {
            if (imageOwned && image != null) {
                image.close();
            }
            RenderSystem.restoreProjectionMatrix();
            target.unbindWrite();
            mc.getMainRenderTarget().bindWrite(true);
            mc.gameRenderer.lightTexture().turnOffLightLayer();
        }

        FAILED.remove(request.key());
        final Entry old = CACHE.remove(pos);
        release(old);
        CACHE.put(pos, new Entry(request.key(), id));
        trim(mc);
        return true;
    }

    /** 资源重载 / 字体包变化后全部作废：旧贴图释放，下一次 BER 会重新排队。 */
    public static void invalidateAll() {
        for (final Entry entry : CACHE.values()) {
            release(entry);
        }
        CACHE.clear();
        PENDING.clear();
        FAILED.clear();
    }

    private static void release(final Entry entry) {
        if (entry != null && entry.location() != null) {
            Minecraft.getInstance().getTextureManager().release(entry.location());
        }
    }

    /** 超上限就淘汰最早插入的一批。 */
    private static void trim(final Minecraft mc) {
        final Iterator<Map.Entry<BlockPos, Entry>> iterator = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_CACHE && iterator.hasNext()) {
            final Entry entry = iterator.next().getValue();
            release(entry);
            iterator.remove();
        }
    }

    /**
     * 直接从当前 FBO 读像素（glReadPixels）。不用 {@link NativeImage#downloadTexture}：
     * 后者依赖“当前绑定的贴图 + 活动纹理单元”，在 tick 里和 GUI/光照贴图的状态混在一起容易读错，
     * 而 glReadPixels 只认当前绑定的 framebuffer，稳得多。
     */
    private static NativeImage readback() {
        final ByteBuffer buffer = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 4)
                .order(ByteOrder.nativeOrder());
        GlStateManager._readPixels(0, 0, WIDTH, HEIGHT, org.lwjgl.opengl.GL11.GL_RGBA,
                org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, buffer);
        final NativeImage image = new NativeImage(NativeImage.Format.RGBA, WIDTH, HEIGHT, false);
        for (int y = 0; y < HEIGHT; y++) {
            // glReadPixels 原点在左下，NativeImage 行 0 在顶部，翻一下
            final int row = (HEIGHT - 1 - y) * WIDTH * 4;
            for (int x = 0; x < WIDTH; x++) {
                final int offset = row + x * 4;
                final int r = buffer.get(offset) & 0xFF;
                final int g = buffer.get(offset + 1) & 0xFF;
                final int b = buffer.get(offset + 2) & 0xFF;
                final int a = buffer.get(offset + 3) & 0xFF;
                image.setPixelRGBA(x, y, a << 24 | b << 16 | g << 8 | r);
            }
        }
        return image;
    }

    // ===== 预乘 alpha 反算 =====

    /**
     * 透明底烘焙时 FBO 里是预乘 alpha，直接上传会让半透明边缘发黑。
     * 注意 {@link NativeImage#getPixelRGBA} 名义是 RGBA、实际按 ABGR 打包
     * （项目里 {@code SignBakeBench} 也在换 R/B）。
     */
    private static void unpremultiply(final NativeImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                final int value = image.getPixelRGBA(x, y);
                final int alpha = value >>> 24 & 0xFF;
                if (alpha == 0 || alpha == 0xFF) {
                    continue;
                }
                final int blue = value >>> 16 & 0xFF;
                final int green = value >>> 8 & 0xFF;
                final int red = value & 0xFF;
                final int scale = 255;
                final int r = Math.min(255, red * scale / alpha);
                final int g = Math.min(255, green * scale / alpha);
                final int b = Math.min(255, blue * scale / alpha);
                image.setPixelRGBA(x, y, alpha << 24 | b << 16 | g << 8 | r);
            }
        }
    }
}
