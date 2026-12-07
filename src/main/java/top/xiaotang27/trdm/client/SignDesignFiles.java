package top.xiaotang27.trdm.client;

import net.fabricmc.loader.api.FabricLoader;
import top.xiaotang27.trdm.board.SignDocument;
import top.xiaotang27.trdm.board.SignTemplates;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 信息牌设计文件的本地目录：{@code <gameDir>/trdm_signs/*.json}。
 * 首次访问会把内置模板写成三个示例文件，之后导入界面按修改时间列出最近编辑的文件。
 */
public final class SignDesignFiles {

    public static final String EXTENSION = ".json";
    private static final String[] SAMPLES = {"template_station.json", "template_exit.json", "template_notice.json"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private SignDesignFiles() {
    }

    public record Entry(Path path, String name, long modified, long size) {
        public String time() {
            return TIME.format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(modified),
                    java.time.ZoneId.systemDefault()));
        }
    }

    public static Path directory() {
        return FabricLoader.getInstance().getGameDir().resolve("trdm_signs");
    }

    public static void ensureSamples() {
        try {
            Files.createDirectories(directory());
            try (Stream<Path> stream = Files.list(directory())) {
                if (stream.anyMatch(path -> path.getFileName().toString().toLowerCase().endsWith(EXTENSION))) {
                    return;
                }
            }
            writeIfMissing(SAMPLES[0], SignTemplates.build(SignTemplates.Preset.STATION).toJsonString());
            writeIfMissing(SAMPLES[1], SignTemplates.build(SignTemplates.Preset.EXIT).toJsonString());
            writeIfMissing(SAMPLES[2], SignTemplates.build(SignTemplates.Preset.NOTICE).toJsonString());
        } catch (final IOException ignored) {
            // 目录不可写时导入界面显示空列表，不崩
        }
    }

    private static void writeIfMissing(final String name, final String json) throws IOException {
        final Path path = directory().resolve(name);
        if (!Files.exists(path)) {
            Files.writeString(path, json, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        }
    }

    /** 最近修改的设计文件，最多 80 个。 */
    public static List<Entry> recent() {
        ensureSamples();
        final List<Entry> result = new ArrayList<>();
        try (Stream<Path> stream = Files.list(directory())) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase().endsWith(EXTENSION))
                    .forEach(path -> {
                        try {
                            final String name = path.getFileName().toString();
                            result.add(new Entry(path, name.substring(0, name.length() - EXTENSION.length()),
                                    Files.getLastModifiedTime(path).toMillis(), Files.size(path)));
                        } catch (final IOException ignored) {
                        }
                    });
        } catch (final IOException ignored) {
            return result;
        }
        result.sort(Comparator.comparingLong(Entry::modified).reversed());
        return result.size() > 80 ? new ArrayList<>(result.subList(0, 80)) : result;
    }

    public static String read(final Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    public static Path write(final String rawName, final String json) throws IOException {
        Files.createDirectories(directory());
        final String name = sanitize(rawName);
        final Path path = directory().resolve(name).normalize();
        if (!path.getParent().equals(directory())) {
            throw new IOException("invalid file name");
        }
        Files.writeString(path, json, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING);
        return path;
    }

    public static String sanitize(final String raw) {
        String name = raw == null ? "" : raw.trim();
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (name.isEmpty()) {
            name = defaultName();
        }
        if (name.length() > 48) {
            name = name.substring(0, 48);
        }
        if (!name.toLowerCase().endsWith(EXTENSION)) {
            name = name + EXTENSION;
        }
        return name;
    }

    public static String defaultName() {
        return "design-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    }

    public static String stripExtension(final String name) {
        return name.toLowerCase().endsWith(EXTENSION)
                ? name.substring(0, name.length() - EXTENSION.length()) : name;
    }
}
