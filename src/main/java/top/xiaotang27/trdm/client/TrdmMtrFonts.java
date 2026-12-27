package top.xiaotang27.trdm.client;

import mtr.client.ClientCache;
import mtr.client.ClientData;
import net.minecraft.client.Minecraft;
import top.xiaotang27.trdm.TrdmConfig;
import top.xiaotang27.trdm.mixin.ClientCacheFontAccessor;
import top.xiaotang27.trdm.render.TrdmHeaderTextures;

import java.awt.Font;

/**
 * 让 MTR 原版牌面使用 TRDM 字体（TRDM 自有牌面走 {@link TrdmHeaderTextures}，不受影响）。
 * MTR 无换字体接口，经 mixin {@code ClientCacheFontAccessor} 替换 {@link ClientCache} 缓存的 {@code font}/{@code fontCjk}；
 * 先 {@link ClientCache#resetFonts()} 清空缓存并重排动态牌面重绘，再填字体，否则会被懒加载回自带字体；关闭开关时只 reset，会还原 Noto。
 */
public final class TrdmMtrFonts {

    private static boolean pendingSync;
    /** 已成功同步过（MTR 缓存懒加载，初始化时可能未就绪）。 */
    private static boolean everSynced;

    private TrdmMtrFonts() {
    }

    /** 资源重载监听调用：延后到下一 tick，等 MTR 自己的重载监听先跑完。 */
    public static void requestSync() {
        pendingSync = true;
    }

    public static void tick() {
        final boolean reloaded = pendingSync;
        pendingSync = false;
        if (!reloaded && everSynced) {
            return;
        }
        if (ClientData.DATA_CACHE == null) {
            // MTR 还没初始化，下一 tick 再来
            return;
        }
        everSynced = true;
        sync();
    }

    public static void sync() {
        final Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        try {
            final ClientCache cache = ClientData.DATA_CACHE;
            if (cache == null) {
                return;
            }
            // 先清空 MTR 字体缓存并排队重绘全部动态牌面
            cache.resetFonts();
            if (!TrdmConfig.useTrdmFont()) {
                return;
            }
            final Font latin = TrdmHeaderTextures.trdmLatinFont();
            final Font cjk = TrdmHeaderTextures.trdmCjkFont();
            if (latin == null || cjk == null) {
                return;
            }
            final ClientCacheFontAccessor accessor = (ClientCacheFontAccessor) (Object) cache;
            accessor.trdm$setFont(latin);
            accessor.trdm$setFontCjk(cjk);
        } catch (Throwable ignored) {
        }
    }
}
