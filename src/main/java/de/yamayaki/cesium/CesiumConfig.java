package de.yamayaki.cesium;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;

public class CesiumConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(CesiumConfig.class);

    // Not final on purpose: Gson writes these fields directly, and a JSON object that is explicitly null
    // (`"log_map_grows": null`) replaces the whole Option with null. normalize() puts a fresh Option back.
    // Comments are written into the config file verbatim and are user-facing; they ship in Chinese because
    // this port targets Chinese-language servers (values, never comments, are what the mod reads back).
    private Option<Boolean> log_map_grows = new Option<>(false, "数据库扩容时输出日志。");
    private Option<Boolean> show_debug_info = new Option<>(false, "在调试屏幕（F3）上显示 Cesium 统计信息。");
    private Option<Integer> zstd_compression_level = new Option<>(8, "zstd 压缩级别（1-22）。级别越低速度越快，但压缩率也越低。");
    private Option<Boolean> zstd_use_dictionary = new Option<>(true, "使用内置训练字典可以显著提升压缩率。");
    private Option<Boolean> disable_compression = new Option<>(false, "危险！强制关闭所有压缩。关闭后使用另一种数据库文件（*.uncompressed.db），压缩与非压缩世界不能共存，切换后需要重新导入世界。");
    private Option<Boolean> force_save_after_tick = new Option<>(false, "危险！强制每个服务器 tick 后保存全部玩家与区块数据。此选项会明显降低服务器性能。");
    private Option<Boolean> auto_convert = new Option<>(true, "专用服务器启动时自动把仍是原版 Anvil 格式的世界转换为 Cesium（不再拒绝启动）。只自动 Anvil → Cesium 一个方向，且每个世界只完整转换一次；已完成转换的部分不会被重复导入（游戏内删除的记录不会从旧的 Anvil 快照恢复），重复启动仅继续中断、为空或仍为原版的数据。设为 false 则恢复拒绝启动并提示手动转换。");

    public boolean logMapGrows() {
        return this.log_map_grows.value;
    }

    public boolean showDebugInfo() {
        return this.show_debug_info.value;
    }

    public int compressionLevel() {
        return this.zstd_compression_level.value;
    }

    public boolean useDictionary() {
        return this.zstd_use_dictionary.value;
    }

    public boolean isUncompressed() {
        return this.disable_compression.value;
    }

    public boolean saveAfterTick() {
        return this.force_save_after_tick.value;
    }

    public boolean autoConvert() {
        return this.auto_convert.value;
    }

    /**
     * Repairs a config that was loaded from disk: Gson leaves a field at {@code null} when the JSON contains
     * an explicit {@code "value": null} - the file is still valid JSON, so the parse-error fallback never
     * triggers, and every getter would then unbox a {@code null}. Out-of-range numbers are clamped to their
     * documented defaults as well, so a hand-edited config can not make every write path throw.
     */
    private void normalize() {
        // A JSON object that is null for a whole option replaces the Option itself with null - the file is still
        // valid JSON, so the parse-error fallback never triggers, and the value-level checks below would NPE.
        // Put a fresh default Option back first.
        this.log_map_grows = orNew(this.log_map_grows, false, "数据库扩容时输出日志。");
        this.show_debug_info = orNew(this.show_debug_info, false, "在调试屏幕（F3）上显示 Cesium 统计信息。");
        this.zstd_use_dictionary = orNew(this.zstd_use_dictionary, true, "使用内置训练字典可以显著提升压缩率。");
        this.disable_compression = orNew(this.disable_compression, false, "危险！强制关闭所有压缩。关闭后使用另一种数据库文件（*.uncompressed.db），压缩与非压缩世界不能共存，切换后需要重新导入世界。");
        this.force_save_after_tick = orNew(this.force_save_after_tick, false, "危险！强制每个服务器 tick 后保存全部玩家与区块数据。此选项会明显降低服务器性能。");
        this.auto_convert = orNew(this.auto_convert, true, "专用服务器启动时自动把仍是原版 Anvil 格式的世界转换为 Cesium（不再拒绝启动）。只自动 Anvil → Cesium 一个方向，且每个世界只完整转换一次；已完成转换的部分不会被重复导入（游戏内删除的记录不会从旧的 Anvil 快照恢复），重复启动仅继续中断、为空或仍为原版的数据。设为 false 则恢复拒绝启动并提示手动转换。");
        this.zstd_compression_level = orNew(this.zstd_compression_level, 8, "zstd 压缩级别（1-22）。级别越低速度越快，但压缩率也越低。");

        this.log_map_grows.value = orDefault(this.log_map_grows.value, false);
        this.show_debug_info.value = orDefault(this.show_debug_info.value, false);
        this.zstd_use_dictionary.value = orDefault(this.zstd_use_dictionary.value, true);
        this.disable_compression.value = orDefault(this.disable_compression.value, false);
        this.force_save_after_tick.value = orDefault(this.force_save_after_tick.value, false);
        this.auto_convert.value = orDefault(this.auto_convert.value, true);

        Integer compressionLevel = orDefault(this.zstd_compression_level.value, 8);

        if (compressionLevel < 1 || compressionLevel > 22) {
            LOGGER.warn("zstd_compression_level {} is outside the supported range 1-22, falling back to 8.", compressionLevel);
            compressionLevel = 8;
        }

        this.zstd_compression_level.value = compressionLevel;

        // The comment is a final field, so Gson fills it in only when the JSON actually carries a "comment" key.
        // A hand-written config that omits it (the natural thing to write: just `{"value": true}`) left the
        // field null, which the next rewrite persisted as `"comment": null` - and orNew() above only restores a
        // whole Option, never the comment of an Option that survived. Restore the shipped text here so the
        // documentation in the file can not be destroyed by editing it.
        orComment(this.log_map_grows, "数据库扩容时输出日志。");
        orComment(this.show_debug_info, "在调试屏幕（F3）上显示 Cesium 统计信息。");
        orComment(this.zstd_use_dictionary, "使用内置训练字典可以显著提升压缩率。");
        orComment(this.disable_compression, "危险！强制关闭所有压缩。关闭后使用另一种数据库文件（*.uncompressed.db），压缩与非压缩世界不能共存，切换后需要重新导入世界。");
        orComment(this.force_save_after_tick, "危险！强制每个服务器 tick 后保存全部玩家与区块数据。此选项会明显降低服务器性能。");
        orComment(this.auto_convert, "专用服务器启动时自动把仍是原版 Anvil 格式的世界转换为 Cesium（不再拒绝启动）。只自动 Anvil → Cesium 一个方向，且每个世界只完整转换一次；已完成转换的部分不会被重复导入（游戏内删除的记录不会从旧的 Anvil 快照恢复），重复启动仅继续中断、为空或仍为原版的数据。设为 false 则恢复拒绝启动并提示手动转换。");
        orComment(this.zstd_compression_level, "zstd 压缩级别（1-22）。级别越低速度越快，但压缩率也越低。");
    }

    /**
     * Restores a missing comment on an Option that survived loading. See the call site in {@link #normalize()}.
     * <p>
     * {@code comment} is final, so this goes through a small helper rather than an assignment: the field is
     * written once by Gson (or by the constructor) and this only fills the hole Gson leaves when the key is
     * absent. Reflection is deliberately avoided - the field is set through the constructor's own path.
     */
    private static <T> void orComment(final Option<T> option, final String comment) {
        if (option != null) {
            option.restoreCommentIfMissing(comment);
        }
    }

    private static <T> Option<T> orNew(final Option<T> option, final T fallback, final String comment) {
        return option != null ? option : new Option<>(fallback, comment);
    }

    private static <T> T orDefault(final T value, final T fallback) {
        return value != null ? value : fallback;
    }

    @SuppressWarnings({"unused", "FieldMayBeFinal", "FieldCanBeLocal"})
    private static class Option<T> {
        private T value;

        /**
         * Not final: Gson leaves the field at {@code null} when the JSON omits the key, and the next rewrite
         * then persisted that null - permanently erasing the shipped documentation from a hand-edited config.
         * {@link CesiumConfig#normalize()} puts the original text back.
         */
        private String comment;

        public Option(T value, String comment) {
            this.value = value;
            this.comment = comment;
        }

        void restoreCommentIfMissing(final String fallback) {
            if (this.comment == null || this.comment.isBlank()) {
                this.comment = fallback;
            }
        }
    }

    public static class Loader {
        private final Path configPath;
        private final Gson gson;

        public Loader(@NotNull final Path configPath) {
            this.configPath = configPath;
            this.gson = new GsonBuilder()
                    .serializeNulls()
                    .setPrettyPrinting()
                    .setLenient()
                    .create();
        }

        public CesiumConfig get() {
            try {
                return this.loadConfig();
            } catch (final IOException i) {
                throw new RuntimeException("Failed to initialize Cesium config.", i);
            }
        }

        private CesiumConfig loadConfig() throws IOException {
            CesiumConfig config = null;
            // Follow a chain of symbolic links to the file the config really lives in: treating a linked
            // config as missing (the old NOFOLLOW_LINKS check) and then moving the defaults onto the link
            // silently replaced the link itself, so the linked config stopped being used. Reading, writing
            // and quarantining all act on the resolved file and leave the link intact.
            final Path configFile = this.resolveConfigTarget();
            boolean writeBack = true;

            boolean unreadable = false;
            String rawConfig = null;

            // Load from disk or create new default instance. Do not use Files.isRegularFile here: it silently
            // returns false on access/attribute errors, which skipped the unreadable guard below and rewrote the
            // existing config with defaults. Distinguish only genuine absence (NoSuchFileException) from other
            // inspection failures; an existing non-regular path is also left untouched.
            boolean configPresent = false;

            try {
                final BasicFileAttributes attributes = Files.readAttributes(configFile, BasicFileAttributes.class);
                configPresent = true;

                if (!attributes.isRegularFile()) {
                    LOGGER.warn("The Cesium config path {} exists but is not a regular file; using defaults in memory "
                            + "and leaving it untouched so the user's settings are not overwritten", configFile);
                    unreadable = true;
                }
            } catch (final NoSuchFileException absent) {
                configPresent = false;
            } catch (final IOException attributeFailure) {
                LOGGER.warn("Could not inspect the Cesium config at {}; using defaults in memory and leaving the file "
                        + "untouched so the user's settings are not overwritten", configFile, attributeFailure);
                configPresent = false;
                unreadable = true;
            }

            if (configPresent && !unreadable) {
                try {
                    // Read the whole file first: a mid-read I/O failure then reaches the IOException handler below
                    // instead of being wrapped by Gson into a JsonIOException (a JsonParseException subclass)
                    // that was mistaken for malformed JSON and moved the user's file aside.
                    rawConfig = Files.readString(configFile, StandardCharsets.UTF_8);
                } catch (final IOException readFailure) {
                    // A locked/unreadable existing file (Windows sharing violation, permissions, disk error) used
                    // to abort mod initialisation. Use the defaults in memory and leave the file untouched: writing
                    // the defaults over it could destroy the only copy of the user's settings.
                    LOGGER.warn("Could not read the Cesium config at {}; using defaults in memory and leaving the file "
                            + "untouched so the user's settings are not overwritten", configFile, readFailure);
                    unreadable = true;
                }

                if (!unreadable) {
                    try {
                        config = this.gson.fromJson(rawConfig, CesiumConfig.class);

                        if (config == null) {
                            // An empty or truncated file parses to null without raising: without treating it as
                            // broken, every setting (notably disable_compression) was silently reset to its default.
                            writeBack = this.quarantineBrokenConfig(configFile,
                                    new JsonParseException("the file is empty or contains only null"));
                        }
                    } catch (final RuntimeException parseException) {
                        // A malformed config used to abort mod initialisation with an uncaught JsonSyntaxException,
                        // which crashed the game/server on every start with no way out but deleting the file by hand.
                        // A NumberFormatException from a non-int or out-of-range number is not wrapped by Gson and
                        // used to escape this handler, so catch every parse-time RuntimeException and quarantine the
                        // broken file instead of failing startup.
                        final JsonParseException reported = parseException instanceof JsonParseException jsonParseException
                                ? jsonParseException
                                : new JsonParseException("Could not parse the Cesium config: " + parseException, parseException);
                        writeBack = this.quarantineBrokenConfig(configFile, reported);
                    }
                }
            }

            if (config == null) {
                config = new CesiumConfig();
            } else {
                config.normalize();
            }

            if (unreadable || !writeBack) {
                // The broken or unreadable file could not be moved aside. Leave it untouched instead of overwriting
                // the only copy of the user's settings; the in-memory defaults keep the game running.
                return config;
            }

            // Save to disk and/ or add missing fields. A config that can not be written back (read-only
            // directory, full disk) still leaves perfectly usable in-memory values, so it must not abort mod
            // initialisation - degrade to a warning instead. Creating the directory counts as well.
            final Path parent = configFile.getParent();

            try {
                final String serialized = this.gson.toJson(config, CesiumConfig.class);

                // The loader used to rewrite the file on every start even when nothing changed. Skip the replace
                // when the text already matches; this also avoids the power-loss window of a needless rename.
                if (rawConfig != null && rawConfig.equals(serialized)) {
                    return config;
                }

                if (parent != null && !Files.isDirectory(parent)) {
                    Files.createDirectories(parent);
                }

                // Write next to the config and move it into place: an interruption during this rewrite used to
                // leave a truncated (or empty) file behind, which the next start then silently replaced with the
                // defaults - making the world fail its compression-format guard for no visible reason.
                //
                // The temp name is unique per writer. A fixed "<config>.tmp" made two concurrent loads (two
                // threads, or the client and the server in the same process) write and move the same file: one of
                // them failed with NoSuchFileException after the other had already moved it away.
                final Path temp = Files.createTempFile(parent != null ? parent : Path.of("."),
                        configFile.getFileName() + ".", ".tmp");

                try {
                    // Force the temp file before the atomic move: without fsync a power loss after the rename can
                    // expose a zero-length or truncated config, which the next start quarantines and replaces by
                    // defaults (resetting disable_compression and locking an uncompressed world out).
                    try (final FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE,
                            StandardOpenOption.TRUNCATE_EXISTING)) {
                        final ByteBuffer buffer = StandardCharsets.UTF_8.encode(serialized);

                        while (buffer.hasRemaining()) {
                            channel.write(buffer);
                        }

                        channel.force(true);
                    }

                    try {
                        Files.move(temp, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (final AtomicMoveNotSupportedException notAtomic) {
                        Files.move(temp, configFile, StandardCopyOption.REPLACE_EXISTING);
                    }

                    if (parent != null) {
                        // Best-effort directory-entry durability (POSIX); Windows cannot open a directory channel.
                        try (final FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ)) {
                            directory.force(true);
                        } catch (final IOException | RuntimeException ignored) {
                            // The file contents themselves are already forced.
                        }
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
            } catch (final IOException writeException) {
                LOGGER.warn("Could not write the Cesium config to {}; continuing with the in-memory values.", configFile, writeException);
            }

            return config;
        }

        /**
         * Resolves a chain of symbolic links (relative targets against the link's own directory) to the path
         * the config actually lives in. A broken link resolves to the path it points at, so the first default
         * config is created at the target instead of replacing the link.
         */
        private Path resolveConfigTarget() {
            Path current = this.configPath;

            for (int depth = 0; depth < 8; depth++) {
                if (!Files.isSymbolicLink(current)) {
                    return current;
                }

                try {
                    final Path link = Files.readSymbolicLink(current);
                    final Path parent = current.getParent();
                    current = (parent == null ? link : parent.resolve(link)).normalize();
                } catch (final IOException unreadableLink) {
                    LOGGER.warn("Could not resolve the config link {}; using it as is", current, unreadableLink);
                    return current;
                }
            }

            LOGGER.warn("The config link {} did not resolve within 8 levels; using the last path as is", this.configPath);
            return current;
        }

        /**
         * Moves a broken config to the first free {@code <name>.broken[.N]} name. A fixed abort name could be
         * blocked by an existing file or directory; the old fallback then deleted the broken config while the
         * log still claimed it had been kept. Now nothing is removed: if no backup can be written the broken
         * file stays where it is and {@code false} tells the caller not to overwrite it either.
         */
        private boolean quarantineBrokenConfig(final Path brokenConfig, final JsonParseException parseException) {
            LOGGER.error("Cesium config at {} is not valid JSON, falling back to defaults", brokenConfig, parseException);

            try {
                final Path backup = this.moveToFreeBackup(brokenConfig);
                LOGGER.error("The broken config was kept as {}", backup.getFileName());
                return true;
            } catch (final IOException moveException) {
                LOGGER.error("Could not move the broken config {} to a backup; the file is left untouched and the "
                        + "defaults are only used in memory. Fix or remove it, then restart to persist the config.",
                        brokenConfig, moveException);
                return false;
            }
        }

        private Path moveToFreeBackup(final Path brokenConfig) throws IOException {
            final String fileName = brokenConfig.getFileName().toString();

            for (int attempt = 0; attempt < 32; attempt++) {
                final Path backup = brokenConfig.resolveSibling(
                        attempt == 0 ? fileName + ".broken" : fileName + ".broken." + attempt);

                if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }

                try {
                    Files.move(brokenConfig, backup);
                    return backup;
                } catch (final FileAlreadyExistsException collision) {
                    // Another writer took that name between the check and the move; try the next one.
                }
            }

            // Extremely many existing backups: fall back to a timestamped name, still without replacing anything.
            final Path backup = brokenConfig.resolveSibling(fileName + ".broken." + System.currentTimeMillis());
            Files.move(brokenConfig, backup);
            return backup;
        }
    }
}
