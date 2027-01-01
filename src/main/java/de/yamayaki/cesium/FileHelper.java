package de.yamayaki.cesium;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public class FileHelper {
    private static final Logger LOGGER = LoggerFactory.getLogger(FileHelper.class);

    public static final PathMapper<UUID> MAPPER_UUID = new UUIDMapper();
    public static final PathMapper<Path> MAPPER_PASSTHROUGH = new NoOpMapper();

    public static void ensureDirectory(final Path path) throws IOException{
        if (!Files.isDirectory(path)) {
            Files.createDirectories(path);
        }
    }

    public static void ensureFile(final Path path) throws IOException {
        ensureDirectory(path.getParent());

        // Files.createFile throws when the file already exists, but callers only want to make sure that the
        // file is present before writing to it (overwriting an existing player file must stay possible).
        if (!Files.isRegularFile(path)) {
            Files.createFile(path);
        }
    }

    public static void atomicReplace(final Path source, final Path target) throws IOException {
        if (!Files.isRegularFile(source)) {
            throw new IOException("Source file at " + source + " does not exist!");
        }

        if (!Files.isRegularFile(target)) {
            throw new IOException("Target file at " + target + " does not exist!");
        }

        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (final AtomicMoveNotSupportedException atomicException) {
            // L8: writeAtomically falls back to a non-atomic replace on filesystems that refuse
            // ATOMIC_MOVE; do the same here so a Compact on such a volume still completes instead of
            // failing outright. The window is small (one move) and the file is a compacted copy of data
            // that still exists in the source database until the replace succeeds.
            LOGGER.warn("Atomic move is not supported for {} -> {}; falling back to a non-atomic replace",
                    source, target);
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static <T> Stream<T> traverseFilesSafe(final @NotNull Supplier<String> onError, final @NotNull Path searchPath, final @NotNull PathMapper<T> pathMapper, final @NotNull Rule... rules) {
        try {
            return traverseFiles(searchPath, pathMapper, rules);
        } catch (final IOException i) {
            throw new RuntimeException(onError.get(), i);
        }
    }

    @SuppressWarnings("resource")
    public static <T> Stream<T> traverseFiles(final @NotNull Path searchPath, final @NotNull PathMapper<T> pathMapper, final @NotNull Rule... rules) throws IOException {
        final BasicFileAttributes attributes;

        try {
            attributes = Files.readAttributes(searchPath, BasicFileAttributes.class);
        } catch (final NoSuchFileException absent) {
            return Stream.empty();
        }

        // R73: Files.isDirectory swallows attribute-read failures and answers false, so an existing but
        // unreadable source/target directory looked exactly like an absent one: getAllKeys() enumerated no
        // records for it, nothing was counted as skipped and the conversion completed "successfully" without
        // them (a later MIRROR export then removed the remaining Anvil copies). Only genuine absence may mean
        // "empty"; other inspection failures propagate (traverseFilesSafe turns them into its onError message).
        if (!attributes.isDirectory()) {
            return Stream.empty();
        }

        return Files.walk(searchPath, 1)
                // Only regular files are data candidates; directories are containers and the Cesium
                // databases themselves are not part of the Anvil layout that is being enumerated.
                // Files.isRegularFile silently returns false on access/attribute errors, which dropped an
                // existing-but-unreadable record from the conversion source without recording a skipped key;
                // isRegularFileStrict distinguishes genuine absence from inspection failures.
                .filter(FileHelper::isRegularFileStrict)
                .filter(path -> !path.getFileName().toString().endsWith(".db"))
                .filter(path -> __matchesAllOf(path, rules))
                .map(pathMapper::mapTo);
    }

    /**
     * Strict replacement for {@code Files.isRegularFile}: only {@code NoSuchFileException} means "not a
     * regular file"; access-control and attribute-read failures propagate so callers fail closed instead of
     * silently treating an unreadable player/region file as absent.
     */
    public static boolean isRegularFileStrict(final @NotNull Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class).isRegularFile();
        } catch (final NoSuchFileException absent) {
            return false;
        } catch (final IOException unreadable) {
            throw new UncheckedIOException("Could not inspect file attributes of " + path, unreadable);
        }
    }

    /**
     * Strict existence check for safety guards: only {@code NoSuchFileException} means "absent". A transient
     * attribute-read failure propagates as {@code UncheckedIOException} so callers fail closed instead of
     * treating a conversion marker or an other-format database as missing.
     */
    public static boolean existsStrict(final @NotNull Path path) {
        try {
            Files.readAttributes(path, BasicFileAttributes.class);
            return true;
        } catch (final NoSuchFileException absent) {
            return false;
        } catch (final IOException unreadable) {
            throw new UncheckedIOException("Could not inspect path " + path, unreadable);
        }
    }

    private static boolean __matchesAllOf(final @NotNull Path path, final @NotNull Rule... rules) {
        final String pathString = path.getFileName().toString();

        for (final Rule rule : rules) {
            if (!rule.matches(pathString)) {
                LOGGER.warn("Found non complying file in directory, ignoring ({}). (Failed {})", pathString, rule.name());
                return false;
            }
        }

        return true;
    }

    public interface PathMapper<T> {
        @NotNull T mapTo(final @NotNull Path path);
    }

    public static class NoOpMapper implements PathMapper<Path> {
        @Override
        @NotNull
        public Path mapTo(final @NotNull Path path) {
            return path;
        }
    }

    public static class UUIDMapper implements PathMapper<UUID> {
        @Override
        @NotNull
        public UUID mapTo(final @NotNull Path path) {
            String pathString = path.getFileName().toString();

            if (pathString.contains(".")) {
                pathString = pathString.substring(0, pathString.lastIndexOf('.'));
            }

            return UUID.fromString(pathString);
        }
    }

    public interface Rule {
        boolean matches(final @NotNull String pathString);

        String name();
    }

    public record Or(Rule a, Rule b) implements Rule {
        @Override
        public boolean matches(final @NotNull String pathString) {
            return this.a.matches(pathString) || this.b.matches(pathString);
        }

        @Override
        public String name() {
            return this.a.name() + " or " + this.b.name();
        }
    }

    public record FileExtensionRule(String endsWith) implements Rule {
        @Override
        public boolean matches(final @NotNull String pathString) {
            return pathString.endsWith(this.endsWith);
        }

        @Override
        public String name() {
            return "file extension " + this.endsWith;
        }
    }

    public record PatternRule(Pattern pattern) implements Rule {
        @Override
        public boolean matches(final @NotNull String pathString) {
            return this.pattern.matcher(pathString).matches();
        }

        @Override
        public String name() {
            return "pattern " + this.pattern.pattern();
        }
    }
}
