package top.xiaotang27.trdm.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import top.xiaotang27.trdm.fare.FareConfig;
import top.xiaotang27.trdm.fare.FareDefaults;
import top.xiaotang27.trdm.fare.FareJson;
import top.xiaotang27.trdm.ticket.TrdmClock;

import java.nio.file.Files;
import java.nio.file.Path;

/** 服务端权威票务配置，存于 {@code <world>/data/trdm_fares.json}；存档中尚无该文件时，尝试迁移旧的 config/trdm-fares.json。 */
public final class ServerFareConfig {

    private static FareConfig config;
    private static Path path;

    private ServerFareConfig() {
    }

    public static synchronized void load(MinecraftServer server) {
        path = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("trdm_fares.json");
        FareConfig loaded = null;
        try {
            loaded = FareJson.tryLoad(path);
        } catch (Exception ignored) {
        }
        if (loaded == null && !Files.exists(path)) {
            final Path legacy = FabricLoader.getInstance().getConfigDir().resolve("trdm-fares.json");
            if (Files.exists(legacy)) {
                try {
                    loaded = FareJson.tryLoad(legacy);
                } catch (Exception ignored) {
                }
            }
        }
        if (loaded == null) {
            loaded = FareDefaults.config();
        }
        config = loaded;
        TrdmClock.setBasis(config.timeBasis);
        save();
    }

    public static synchronized FareConfig config() {
        if (config == null) {
            config = FareDefaults.config();
            TrdmClock.setBasis(config.timeBasis);
        }
        return config;
    }

    /** 用客户端提交的配置覆盖并落盘；权限校验由调用方负责。 */
    public static synchronized void replace(FareConfig incoming) {
        config().copyFrom(incoming);
        config().revision++;
        TrdmClock.setBasis(config().timeBasis);
        save();
    }

    public static synchronized void save() {
        if (path == null) {
            return;
        }
        try {
            FareJson.save(path, config());
        } catch (Exception ignored) {
        }
    }

    public static synchronized void reset() {
        config = null;
        path = null;
    }

    public static synchronized Path path() {
        return path;
    }
}
