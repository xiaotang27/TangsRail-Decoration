package top.xiaotang27.trdm.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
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
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30C;
import top.xiaotang27.trdm.Trdm;
import top.xiaotang27.trdm.block.BlockTrdmStandingInfoBoard;
import top.xiaotang27.trdm.board.SignCanvas;
import top.xiaotang27.trdm.board.SignDocument;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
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

    /** 缓存上限（按内容去重后）；每张 540×384 RGBA 约 810 KiB。 */
    private static final int MAX_CACHE = 64;
    /** 一帧最多花多少纳秒烘图；超了就留到下一帧，避免一次更新多块牌时卡顿。 */
    private static final long BAKE_BUDGET_NS = 8_000_000L;
    /** 只给玩家附近的牌排烘焙队列；远处的等走近再烘。 */
    private static final double BAKE_DISTANCE_SQ = 128D * 128D;

    private record Entry(ResourceLocation location) {
    }

    private record Request(String key, BlockPos pos, String json) {
    }

    /**
     * 按**内容指纹**缓存：同一个模板放的 50 块牌只占一张贴图。
     * accessOrder = true，BER 每次取用会把条目移到队尾，LRU 淘汰最久没用的。
     */
    private static final Map<String, Entry> CACHE = new LinkedHashMap<>(MAX_CACHE, 0.75F, true);
    private static final Map<String, Request> PENDING = new LinkedHashMap<>();
    /** 烘失败的内容指纹：同一份内容不每帧重试刷日志，资源重载后清空。 */
    private static final Set<String> FAILED = new HashSet<>();
    private static TextureTarget target;
    private static int counter;
    /** 复用回读缓冲，避免每次烘图都分配 830 KiB。 */
    private static ByteBuffer readbackBuffer;
    /** 最近一次烘图耗时（含回读/上传），给调试命令看。 */
    private static long lastBakeNanos;
    private static long totalBakes;

    private SignTextureBaker() {
    }

    /**
     * BER 每帧取贴图。返回 {@code null} 表示还没烘好（先不画面板，或继续用上一张）。
     * 内容变化会排队，同一帧重复调用不会重复排队。
     */
    public static ResourceLocation textureFor(final BlockPos pos,
                                              final BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard board) {
        final String key = board.getContentKey();
        final Entry entry = CACHE.get(key);
        if (entry != null) {
            return entry.location();
        }
        if (FAILED.contains(key)) {
            return null;
        }
        // 远处的牌先不烘；走近后 BER 再次调用时会重新排队
        if (!withinBakeRange(pos)) {
            return null;
        }
        PENDING.put(key, new Request(key, pos, board.getDocumentJson()));
        return null;
    }

    /** 渲染线程上处理烘焙队列（WorldRenderEvents.END），按每帧时间预算而不是固定张数。 */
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
        final List<String> keys = new ArrayList<>(PENDING.keySet());
        final long start = System.nanoTime();
        int processed = 0;
        for (final String key : keys) {
            if (processed > 0 && System.nanoTime() - start > BAKE_BUDGET_NS) {
                break;
            }
            final Request request = PENDING.remove(key);
            if (request == null) {
                continue;
            }
            bake(request, mc, level);
            processed++;
        }
    }

    /** 给 /trdm signstats 用的简短统计。 */
    public static String stats() {
        return "cache=" + CACHE.size() + "/" + MAX_CACHE
                + " pending=" + PENDING.size()
                + " failed=" + FAILED.size()
                + " bakes=" + totalBakes
                + " last=" + String.format(java.util.Locale.ROOT, "%.1f", lastBakeNanos / 1_000_000D) + "ms";
    }

    private static boolean withinBakeRange(final BlockPos pos) {
        final Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        return mc.player.distanceToSqr(Vec3.atCenterOf(pos)) <= BAKE_DISTANCE_SQ;
    }

    /**
     * 烘一张。请求按内容指纹去重；代表方块被拆掉或内容又变了就跳过，
     * 下一帧别的同内容牌会重新排队。
     */
    private static void bake(final Request request, final Minecraft mc, final Level level) {
        if (!(level.getBlockEntity(request.pos())
                instanceof BlockTrdmStandingInfoBoard.TileEntityTrdmStandingInfoBoard board)) {
            return;
        }
        if (!board.getContentKey().equals(request.key())) {
            return;
        }
        final SignDocument doc = SignDocument.parse(request.json());
        if (doc == null) {
            return;
        }

        // 空文档 + 透明底：不烘，直接记一个空缓存项，免得每帧重复排队
        if (doc.bg == null && doc.isEmpty()) {
            final Entry old = CACHE.remove(request.key());
            release(old);
            CACHE.put(request.key(), new Entry(null));
            trim(mc);
            return;
        }

        if (target == null) {
            target = new TextureTarget(WIDTH, HEIGHT, true, Minecraft.ON_OSX);
        }

        final long bakeStart = System.nanoTime();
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

            image = readback(doc.bg == null);
            imageOwned = true;

            id = new ResourceLocation(Trdm.MOD_ID, "sign_dynamic/" + (counter++));
            final BakedTexture texture = new BakedTexture(image);
            imageOwned = false;
            mc.getTextureManager().register(id, texture);
            uploadMipmapped(texture);
            // 上传完就把 NativeImage 释放掉：DynamicTexture 默认会一直持有这份 810 KiB，
            // 64 张就是 50 MB 的 CPU 内存；贴图本身已经进 GPU，不再需要。
            texture.releasePixels();
        } catch (final Exception e) {
            FAILED.add(request.key());
            Trdm.LOGGER.error("[sign] 烘焙信息牌贴图失败 @ {}", request.pos(), e);
            return;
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
        final Entry old = CACHE.remove(request.key());
        release(old);
        CACHE.put(request.key(), new Entry(id));
        trim(mc);
        lastBakeNanos = System.nanoTime() - bakeStart;
        totalBakes++;
    }

    /**
     * 上传后释放 NativeImage 的 DynamicTexture：像素已在 GPU，CPU 侧不再保留副本。
     * 因为 DynamicTexture.close() 在 pixels 为 null 时不会 releaseId，这里补一个 close 覆写。
     */
    private static final class BakedTexture extends DynamicTexture {
        private BakedTexture(final NativeImage image) {
            super(image);
        }

        private void releasePixels() {
            setPixels(null);
        }

        @Override
        public void close() {
            releaseId();
        }
    }

    /**
     * 上传 + 生成 3 级 mipmap：牌子在远处会被压到很小，没有 mipmap 会闪烁、
     * 也更容易把 810 KiB 的贴图反复换进缓存。级别只到 1/8，显存增加约 14%。
     */
    private static void uploadMipmapped(final DynamicTexture texture) {
        final int id = texture.getId();
        // 先按 3 级 mipmap 重新分配存储，再上传 level 0
        TextureUtil.prepareImage(id, 3, WIDTH, HEIGHT);
        texture.upload();
        GlStateManager._bindTexture(id);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, 0x813D, 3); // GL_TEXTURE_MAX_LEVEL
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                GL11.GL_LINEAR_MIPMAP_LINEAR);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL30C.glGenerateMipmap(GL11.GL_TEXTURE_2D);
    }

    /** 资源重载 / 字体包变化后全部作废：旧贴图释放，下一次 BER 会重新排队。 */
    public static void invalidateAll() {
        for (final Entry entry : CACHE.values()) {
            release(entry);
        }
        CACHE.clear();
        PENDING.clear();
        FAILED.clear();
        totalBakes = 0;
        lastBakeNanos = 0;
    }

    private static void release(final Entry entry) {
        if (entry != null && entry.location() != null) {
            Minecraft.getInstance().getTextureManager().release(entry.location());
        }
    }

    /** 超上限就淘汰最早插入的一批。 */
    private static void trim(final Minecraft mc) {
        final Iterator<Map.Entry<String, Entry>> iterator = CACHE.entrySet().iterator();
        while (CACHE.size() > MAX_CACHE && iterator.hasNext()) {
            final Entry entry = iterator.next().getValue();
            release(entry);
            iterator.remove();
        }
    }

    /**
     * 直接从当前 FBO 读像素（glReadPixels），一次读成 IntBuffer，省掉逐字节 get 和第二次
     * unpremultiply 遍历。RGBA 在内存里是小端，int 正好是 NativeImage 的 ABGR 打包。
     */
    private static NativeImage readback(final boolean unpremultiply) {
        if (readbackBuffer == null) {
            readbackBuffer = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 4).order(ByteOrder.nativeOrder());
        }
        readbackBuffer.clear();
        GlStateManager._readPixels(0, 0, WIDTH, HEIGHT, org.lwjgl.opengl.GL11.GL_RGBA,
                org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, readbackBuffer);
        final IntBuffer ints = readbackBuffer.asIntBuffer();
        final NativeImage image = new NativeImage(NativeImage.Format.RGBA, WIDTH, HEIGHT, false);
        for (int y = 0; y < HEIGHT; y++) {
            // glReadPixels 原点在左下，NativeImage 行 0 在顶部，翻一下
            final int sourceRow = (HEIGHT - 1 - y) * WIDTH;
            for (int x = 0; x < WIDTH; x++) {
                int value = ints.get(sourceRow + x);
                if (unpremultiply) {
                    final int alpha = value >>> 24 & 0xFF;
                    if (alpha != 0 && alpha != 0xFF) {
                        final int red = value & 0xFF;
                        final int green = value >>> 8 & 0xFF;
                        final int blue = value >>> 16 & 0xFF;
                        value = alpha << 24
                                | Math.min(255, blue * 255 / alpha) << 16
                                | Math.min(255, green * 255 / alpha) << 8
                                | Math.min(255, red * 255 / alpha);
                    }
                }
                image.setPixelRGBA(x, y, value);
            }
        }
        return image;
    }

}
