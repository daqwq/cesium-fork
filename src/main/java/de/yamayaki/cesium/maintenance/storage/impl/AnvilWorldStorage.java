package de.yamayaki.cesium.maintenance.storage.impl;

import de.yamayaki.cesium.FileHelper;
import de.yamayaki.cesium.MCHelper;
import de.yamayaki.cesium.accessor.RawAccess;
import de.yamayaki.cesium.common.Throwables;
import de.yamayaki.cesium.maintenance.storage.IWorldStorage;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public class AnvilWorldStorage {
    private static final Pattern PATTERN_MCA = Pattern.compile("^r\\.(-?[0-9]+)\\.(-?[0-9]+)\\.mca$");
    private static final Pattern PATTERN_UID = Pattern.compile("^[0-9a-fA-F]{8}\\b-[0-9a-fA-F]{4}\\b-[0-9a-fA-F]{4}\\b-[0-9a-fA-F]{4}\\b-[0-9a-fA-F]{12}\\.(dat|json)$");
    // R80: writeAtomically creates a unique <uuid>.<kind>.<random>.tmp file so a pre-existing symlink at the old
    // fixed .tmp name cannot redirect the write; stale cleanup still removes both the legacy and unique names.
    private static final Pattern PATTERN_TEMP = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.(dat|json)(?:\\.[0-9]+)?\\.tmp$");

    private static final Logger LOGGER = LoggerFactory.getLogger(AnvilWorldStorage.class);

    public static class DimensionStorage implements IWorldStorage.IDimensionStorage {
        private final AnvilData chunkData;
        private final AnvilData poiData;
        private final AnvilData entityData;

        /**
         * Whether {@link #close()} removes the region files that end up provably empty. A conversion's
         * read-only Anvil source must not be modified as a side effect of being read (M3): the cleanup
         * exists for the Anvil side of a Cesium -> Anvil mirror, where deleted chunks leave empty regions
         * behind. On the Anvil -> Cesium direction the Anvil side is only enumerated, so the files it
         * leaves behind are the source's own business.
         */
        private final boolean cleanupEmptyRegions;

        public DimensionStorage(final Path basePath) {
            this(basePath, true);
        }

        public DimensionStorage(final Path basePath, final boolean cleanupEmptyRegions) {
            this.chunkData = AnvilData.open(basePath.resolve("region"));
            this.poiData = AnvilData.open(basePath.resolve("poi"));
            this.entityData = AnvilData.open(basePath.resolve("entities"));
            this.cleanupEmptyRegions = cleanupEmptyRegions;
        }

        @Override
        public @NotNull IAbstractData<ChunkPos, byte @Nullable []> chunk() {
            return this.chunkData;
        }

        @Override
        public @NotNull IAbstractData<ChunkPos, byte @Nullable []> poi() {
            return this.poiData;
        }

        @Override
        public @NotNull IAbstractData<ChunkPos, byte @Nullable []> entity() {
            return this.entityData;
        }

        @Override
        public @NotNull List<ChunkPos> getAllKeys() {
            // Union of every position that has data in ANY of the three region directories. Enumerating the
            // chunk directory alone silently skipped entries that exist only in entities/ or poi/ (a chunk can
            // have entity or POI data without block data, e.g. after the chunk itself was deleted).
            final Set<ChunkPos> positions = new LinkedHashSet<>();

            this.collectPositions(this.chunkData.path(), positions);
            this.collectPositions(this.poiData.path(), positions);
            this.collectPositions(this.entityData.path(), positions);

            return new ArrayList<>(positions);
        }

        /** R77: keys of one sub-store only (for per-kind MIRROR protection accounting in the export guard). */
        public @NotNull List<ChunkPos> getChunkKeys() {
            return this.collectKeys(this.chunkData.path());
        }

        public @NotNull List<ChunkPos> getPoiKeys() {
            return this.collectKeys(this.poiData.path());
        }

        public @NotNull List<ChunkPos> getEntityKeys() {
            return this.collectKeys(this.entityData.path());
        }

        private @NotNull List<ChunkPos> collectKeys(final Path directory) {
            final Set<ChunkPos> positions = new LinkedHashSet<>();
            this.collectPositions(directory, positions);
            return new ArrayList<>(positions);
        }

        private void collectPositions(final Path directory, final Set<ChunkPos> positions) {
            // The walk stream holds directory handles until it is closed; the converter used to leak them on
            // every run (and Windows then refuses to rename or delete the world folder).
            try (final Stream<Path> regionFiles = FileHelper.traverseFilesSafe(
                    () -> "Could not resolve regions from directory, aborting.",
                    directory,
                    new FileHelper.NoOpMapper(),
                    new FileHelper.FileExtensionRule(".mca")
            )) {
                regionFiles.forEach(regionFile -> {
                    final Matcher matcher = PATTERN_MCA.matcher(regionFile.getFileName().toString());

                    if (!matcher.matches()) {
                        return;
                    }

                    final int regionX = Integer.parseInt(matcher.group(1)) << 5;
                    final int regionZ = Integer.parseInt(matcher.group(2)) << 5;

                    for (final int slot : occupiedSlots(regionFile)) {
                        positions.add(new ChunkPos(regionX + (slot & 31), regionZ + (slot >> 5)));
                    }
                });
            }
        }

        /**
         * Reads the offset table of a region file and returns the indices of the slots that actually hold data.
         * <p>
         * Adding all 32x32 slots regardless of the header inflated an Anvil -> Cesium run (16,384 positions for a
         * 16-region overworld that held 8,100 chunks) and, because a position without data reads as {@code null},
         * made the converter delete Cesium records at positions that never existed on the Anvil side.
         */
        private static List<Integer> occupiedSlots(final Path regionFile) {
            final byte[] header = new byte[4096];
            final ByteBuffer writer = ByteBuffer.wrap(header);

            try (final FileChannel channel = FileChannel.open(regionFile, StandardOpenOption.READ)) {
                while (writer.hasRemaining() && channel.read(writer) > 0) {
                    // Keep reading; a truncated header simply leaves the missing tail zeroed.
                }
            } catch (final IOException e) {
                throw new RuntimeException("Could not read the region header of " + regionFile, e);
            }

            final ByteBuffer offsets = ByteBuffer.wrap(header);
            final List<Integer> slots = new ArrayList<>();

            for (int index = 0; index < 1024; index++) {
                if (offsets.getInt(index * 4) != 0) {
                    slots.add(index);
                }
            }

            return slots;
        }

        @Override
        public void flush() {
            try {
                this.chunkData.flush();
                this.poiData.flush();
                this.entityData.flush();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public void close() {
            // Close all three even when one of them fails, and report the failure: swallowing it let a
            // conversion report success while a region file had not been flushed to disk.
            IOException failure = null;

            try {
                this.chunkData.close();
            } catch (final IOException exception) {
                failure = exception;
            }

            try {
                this.poiData.close();
            } catch (final IOException exception) {
                failure = merge(failure, exception);
            }

            try {
                this.entityData.close();
            } catch (final IOException exception) {
                failure = merge(failure, exception);
            }

            if (failure != null) {
                LOGGER.error("[ANVIL] Failed to close chunk storage", failure);

                throw new RuntimeException("Failed to close the Anvil storage; the exported files may be incomplete", failure);
            }

            // A mirror conversion deletes chunks; the region files that end up holding nothing but a zeroed
            // offset table stay behind and are reported as corrupt regions by many third-party tools (this is
            // the same class of noise as the 0-byte .mca the null-write guard already avoids). The storages
            // are closed, so their handles cannot hold the files; anything with actual content stays.
            // Only the written side is cleaned (M3): the read-only Anvil source of an Anvil -> Cesium run
            // must not be modified as a side effect of being read.
            if (this.cleanupEmptyRegions) {
                deleteEmptyRegionFiles(this.chunkData.path());
                deleteEmptyRegionFiles(this.poiData.path());
                deleteEmptyRegionFiles(this.entityData.path());
            }
        }

        /**
         * Removes {@code r.x.z.mca} files that provably hold no chunk: zero bytes, or a 4096-byte header whose
         * offset table is entirely zero. Anything else (unreadable, truncated with content, larger) is kept.
         */
        private static void deleteEmptyRegionFiles(final Path directory) {
            if (!Files.isDirectory(directory)) {
                return;
            }

            try (final Stream<Path> regionFiles = Files.list(directory)) {
                final List<Path> empty = regionFiles
                        .filter(file -> PATTERN_MCA.matcher(file.getFileName().toString()).matches())
                        .filter(AnvilWorldStorage.DimensionStorage::isProvablyEmptyRegion)
                        .toList();

                for (final Path file : empty) {
                    try {
                        Files.deleteIfExists(file);
                        LOGGER.debug("[ANVIL] Removed empty region file {}", file);
                    } catch (final IOException e) {
                        // An undeletable empty file is cosmetic noise, not a conversion failure.
                        LOGGER.warn("[ANVIL] Could not remove empty region file {}", file, e);
                    }
                }
            } catch (final IOException | UncheckedIOException | DirectoryIteratorException e) {
                LOGGER.warn("[ANVIL] Could not scan {} for empty region files", directory, e);
            }
        }

        private static boolean isProvablyEmptyRegion(final Path file) {
            try {
                final long size = Files.size(file);

                if (size == 0) {
                    return true;
                }

                if (size < 4096) {
                    return false; // truncated with unknown content - keep it
                }

                try (final FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                    final ByteBuffer header = ByteBuffer.allocate(4096);

                    while (header.hasRemaining() && channel.read(header) > 0) {
                        // fill
                    }

                    if (header.hasRemaining()) {
                        return false;
                    }

                    header.flip();

                    while (header.hasRemaining()) {
                        if (header.get() != 0) {
                            return false;
                        }
                    }

                    return true;
                }
            } catch (final IOException e) {
                return false;
            }
        }

        private static IOException merge(final @Nullable IOException primary, final IOException next) {
            if (primary == null) {
                return next;
            }

            // Never let the bookkeeping (self-suppression, or an allocation failure inside addSuppressed) skip
            // the remaining closes: that would leave a third storage open on a failure path.
            Throwables.addSuppressedQuietly(primary, next);

            return primary;
        }

        @Override
        public String toString() {
            return "AnvilChunk";
        }
    }

    public static class PlayerStorage implements IWorldStorage.IPlayerStorage {
        private final NbtData playerData;
        private final JsonData statsData;
        private final JsonData advancementsData;

        public PlayerStorage(final Path basePath) {
            this(basePath, false);
        }

        /**
         * @param cleanupStaleTemps {@code true} only for the WRITTEN side of a Cesium -> Anvil export: a hard kill
         *                          during {@code writeAtomically} can leave {@code <uuid>.dat.tmp}/{@code .json.tmp}
         *                          files behind, which are removed here before the next export starts. The Anvil
         *                          source of an Anvil -> Cesium run must be left untouched (M3), so it does not
         *                          clean anything.
         */
        public PlayerStorage(final Path basePath, final boolean cleanupStaleTemps) {
            // Since 26.2 the player files live inside "players/" and are split into the sub directories
            // data/ (playerdata NBT), stats/ and advancements/ (both JSON).
            this.playerData = new NbtData(basePath.resolve("data"));
            this.statsData = new JsonData(basePath.resolve("stats"));
            this.advancementsData = new JsonData(basePath.resolve("advancements"));

            if (cleanupStaleTemps) {
                deleteStaleTempFiles(basePath);
            }
        }

        private static void deleteStaleTempFiles(final Path basePath) {
            for (final Path directory : new Path[]{
                    basePath.resolve("data"), basePath.resolve("stats"), basePath.resolve("advancements")}) {
                if (!Files.isDirectory(directory)) {
                    continue;
                }

                try (final Stream<Path> files = Files.list(directory)) {
                    for (final Path file : files
                            .filter(candidate -> PATTERN_TEMP.matcher(candidate.getFileName().toString()).matches())
                            .toList()) {
                        try {
                            Files.deleteIfExists(file);
                            LOGGER.warn("[ANVIL] Removed stale player temp file {}", file);
                        } catch (final IOException e) {
                            LOGGER.warn("[ANVIL] Could not remove stale player temp file {}", file, e);
                        }
                    }
                } catch (final IOException | UncheckedIOException | DirectoryIteratorException e) {
                    LOGGER.warn("[ANVIL] Could not scan {} for stale player temp files", directory, e);
                }
            }
        }

        @Override
        public @NotNull IAbstractData<UUID, CompoundTag> player() {
            return this.playerData;
        }

        @Override
        public @NotNull IAbstractData<UUID, String> advancements() {
            return this.advancementsData;
        }

        @Override
        public @NotNull IAbstractData<UUID, String> statistics() {
            return this.statsData;
        }

        @Override
        public @NotNull List<UUID> getAllKeys() {
            // Union over all three directories: a player can have statistics or advancements without a data
            // file (and the other way around). Enumerating only players/data made such players invisible to
            // the converter, so their statistics were never migrated.
            final Set<UUID> keys = new LinkedHashSet<>();

            this.collectPlayers(this.playerData.basePath(), ".dat", keys);
            this.collectPlayers(this.statsData.basePath(), ".json", keys);
            this.collectPlayers(this.advancementsData.basePath(), ".json", keys);

            return new ArrayList<>(keys);
        }

        /** R77: keys of one player sub-store only (for per-kind MIRROR protection accounting). */
        public @NotNull List<UUID> getPlayerKeys() {
            return this.collectKeys(this.playerData.basePath(), ".dat");
        }

        public @NotNull List<UUID> getAdvancementKeys() {
            return this.collectKeys(this.advancementsData.basePath(), ".json");
        }

        public @NotNull List<UUID> getStatisticsKeys() {
            return this.collectKeys(this.statsData.basePath(), ".json");
        }

        private @NotNull List<UUID> collectKeys(final Path directory, final String extension) {
            final Set<UUID> keys = new LinkedHashSet<>();
            this.collectPlayers(directory, extension, keys);
            return new ArrayList<>(keys);
        }

        private void collectPlayers(final Path directory, final String extension, final Set<UUID> keys) {
            try (final Stream<UUID> playerFiles = FileHelper.traverseFilesSafe(
                    () -> "Could not resolve players from directory, aborting.",
                    directory,
                    FileHelper.MAPPER_UUID,
                    new FileHelper.FileExtensionRule(extension),
                    new FileHelper.PatternRule(PATTERN_UID)
            )) {
                keys.addAll(playerFiles.toList());
            }
        }

        @Override
        public void flush() {
            // Not supported
        }

        @Override
        public void close() {
            // Not supported
        }

        @Override
        public String toString() {
            return "AnvilPlayer";
        }
    }

    /**
     * One Anvil sub-store (a {@code region/}, {@code poi/} or {@code entities/} directory).
     * <p>
     * R54: the existence/size probe of the region file ({@code Files.isRegularFile} + {@code Files.size}) is
     * done once per region file and cached, instead of on every record. A conversion asks EVERY key of the
     * union about all three sub-stores, so a 1M-chunk world did about 6M stat syscalls - measured at 59 us per
     * record out of 153 us total (39% of an Anvil -> Cesium conversion; see e2e/r54/R54ProfileProbe). The cache
     * is safe because an {@code AnvilData} instance is only ever used as the conversion SOURCE: nothing creates
     * or deletes region files there while the copy runs, and a file created through {@link #set} drops its
     * cached state first. Every storage instance has its own cache, and a fresh conversion constructs fresh
     * instances.
     */
    private static final class AnvilData implements IWorldStorage.IAbstractData<ChunkPos, byte @Nullable []> {
        /** Cache entry for a region file that does not exist: reads answer null, deletes are skipped. */
        private static final RegionState ABSENT = new RegionState(null, -1L, null);

        /**
         * The path, size and raw offset-table allocation bits seen when the region file was probed (R73).
         * {@code rawAllocatedSlots} comes from the raw 4096-byte header before vanilla's {@code RegionFile}
         * constructor zeroes the entries it rejects (sector overlapping the header, zero length, sector beyond
         * the end of the file); {@code null} for {@link #ABSENT}.
         */
        private record RegionState(Path file, long size, java.util.BitSet rawAllocatedSlots) {
            boolean rawAllocated(final ChunkPos key) {
                final int slot = (key.x() & 31) | ((key.z() & 31) << 5);

                return this.rawAllocatedSlots != null && this.rawAllocatedSlots.get(slot);
            }
        }

        private final Path path;
        private final RegionFileStorage regionStorage;
        private final java.util.concurrent.ConcurrentHashMap<Long, RegionState> regionFiles = new java.util.concurrent.ConcurrentHashMap<>();

        private AnvilData(final Path path, final RegionFileStorage regionStorage) {
            this.path = path;
            this.regionStorage = regionStorage;
        }

        public static AnvilData open(final Path regionStorage) {
            return new AnvilData(regionStorage, MCHelper.openRegionStorage(regionStorage));
        }

        /** The directory this sub-store lives in (formerly the record's {@code path()} accessor). */
        Path path() {
            return this.path;
        }

        @Override
        public void set(final @NotNull ChunkPos key, final byte @Nullable [] value) {
            try {
                // "No value" only means "make sure this entry is gone". Opening the region file just to clear a
                // position it does not contain created a 0-byte .mca, which many third-party tools report as a
                // corrupt region. The conversion passes null for every chunk that has no entity/POI data.
                if (value == null && this.regionState(key) == ABSENT) {
                    return;
                }

                ((RawAccess) (Object) this.regionStorage).cesium$putBytes(key, value);

                if (value != null) {
                    // putBytes may have just created the region file: forget the cached state so a later delete
                    // or size check in this region probes the real file instead of the remembered absence.
                    this.regionFiles.remove(regionKey(key));
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        private java.nio.file.Path regionFileOf(final ChunkPos key) {
            return this.path.resolve("r." + (key.x() >> 5) + "." + (key.z() >> 5) + ".mca");
        }

        private static long regionKey(final ChunkPos key) {
            return ((long) (key.x() >> 5) << 32) | ((key.z() >> 5) & 0xFFFFFFFFL);
        }

        private RegionState regionState(final ChunkPos key) {
            final long rk = regionKey(key);
            RegionState state = this.regionFiles.get(rk);

            if (state == null) {
                state = this.regionFiles.computeIfAbsent(rk, ignored -> this.probeRegion(key));
            }

            return state;
        }

        private RegionState probeRegion(final ChunkPos key) {
            final Path regionFile = this.regionFileOf(key);

            try {
                final BasicFileAttributes attributes;

                try {
                    attributes = Files.readAttributes(regionFile, BasicFileAttributes.class);
                } catch (final NoSuchFileException absent) {
                    return ABSENT;
                }

                if (!attributes.isRegularFile()) {
                    throw new IOException("Region path " + regionFile + " exists but is not a regular file");
                }

                final long size = Files.size(regionFile);

                return new RegionState(regionFile, size, readRawAllocatedSlots(regionFile, size));
            } catch (final IOException unreadable) {
                throw new RuntimeException(unreadable);
            }
        }

        /**
         * Reads the raw 4096-byte offset table of a region file (R73): every non-zero entry names a chunk the
         * file claims to allocate, including the invalid entries vanilla's RegionFile constructor drops from its
         * in-memory table.
         */
        private static java.util.BitSet readRawAllocatedSlots(final Path regionFile, final long size) throws IOException {
            final java.util.BitSet slots = new java.util.BitSet(1024);

            if (size < 4096L) {
                return slots;
            }

            final byte[] header = new byte[4096];

            try (final FileChannel channel = FileChannel.open(regionFile, StandardOpenOption.READ)) {
                final ByteBuffer buffer = ByteBuffer.wrap(header);

                while (buffer.hasRemaining() && channel.read(buffer) > 0) {
                    // A truncated header leaves the missing tail zeroed.
                }
            }

            final ByteBuffer offsets = ByteBuffer.wrap(header);

            for (int index = 0; index < 1024; index++) {
                if (offsets.getInt(index * 4) != 0) {
                    slots.set(index);
                }
            }

            return slots;
        }

        @Override
        public byte @Nullable [] get(final @NotNull ChunkPos key) {
            try {
                // Same guard as set(), for the same reason. RegionFileStorage.getRegionFile() - the entry point
                // both cesium$getBytes and cesium$putBytes go through - CREATES the .mca when it does not exist.
                // The converter asks every position of the region/poi/entities union about all three sub-stores,
                // so reading a position that only exists in entities/ used to create an empty region/r.X.Z.mca
                // (and vice versa) inside the user's original world. That breaks the documented invariant that a
                // read-only Anvil source is never modified (M3), and because the source side is opened with
                // cleanupEmptyRegions=false those empty files are never cleaned up afterwards either.
                final RegionState region = this.regionState(key);

                if (region == ABSENT) {
                    return null;
                }

                // RegionFile.close() runs padToFullSector(), which writes padding into a non-aligned .mca and
                // changes its size and mtime even on a read-only open. Never open a file whose size is not a
                // sector multiple on the Anvil source: report it as unreadable so the conversion skips it and
                // leaves the bytes untouched (and records it in the skipped-record manifest) - R46-09.
                final long size = region.size();

                if (size > 0L && (size % 4096L) != 0L) {
                    throw new IOException("Region file " + region.file() + " is truncated or not sector-aligned ("
                            + size + " bytes); refusing to open it because reading would pad and modify the source file");
                }

                final byte @Nullable [] value = ((RawAccess) (Object) this.regionStorage).cesium$getBytes(key);

                // R73: vanilla's RegionFile constructor drops header entries it rejects as invalid (sector
                // overlapping the header, zero length, sector beyond the end of the file) from its in-memory
                // table, so hasChunk/getChunkDataInputStream answer "absent" for them - exactly like for a really
                // unallocated slot. The raw header still names a chunk: report it as unreadable so the conversion
                // counts it as skipped, records it in the .skipped manifest and a later MIRROR export does not
                // erase the entry.
                if (value == null && region.rawAllocated(key)) {
                    final int slot = (key.x() & 31) | ((key.z() & 31) << 5);

                    throw new IOException("Chunk " + key + " is listed as allocated in the raw header of "
                            + region.file() + " (slot " + slot + ") but its offset entry is invalid (sector "
                            + "overlapping the header, zero length or beyond the end of the file)");
                }

                return value;
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        public void flush() throws IOException {
            this.regionStorage.flush();
        }

        public void close() throws IOException {
            this.regionStorage.close();
        }
    }

    /**
     * R80: resolves a leaf symbolic link chain to the path the player file really lives in. Writing through the
     * link path and replacing it with an atomic move replaces the link entry itself on POSIX (and reparse points
     * on Windows) and leaves the linked target stale. A dangling link resolves to its target path so the write
     * recreates the target and keeps the link; an unreadable link or a chain that does not resolve throws
     * instead of silently destroying the link.
     */
    private static Path resolveSymlinkTarget(final Path path) throws IOException {
        Path current = path;

        for (int depth = 0; depth < 8; depth++) {
            if (!Files.isSymbolicLink(current)) {
                return current;
            }

            final Path link = Files.readSymbolicLink(current);
            final Path parent = current.getParent();
            current = (parent == null ? link : parent.resolve(link)).normalize();
        }

        throw new IOException("Symbolic link chain did not resolve within 8 levels: " + path);
    }

    /**
     * Writes a file through a sibling temp file and an atomic move, so an interrupted conversion can not leave a
     * truncated player file behind (vanilla writes player data the same way). The temp file is removed on
     * failure; it is never read back by the converter.
     * <p>
     * R80: resolves a symbolic-link target first and creates a uniquely named temp file next to the real target,
     * so exporting a player file keeps its link intact and updates the linked file instead of replacing the link
     * entry with a local regular file (the same class of bug already fixed for config saves and compaction).
     */
    private static void writeAtomically(final Path target, final IOConsumer<Path> writer) throws IOException {
        final Path realTarget = resolveSymlinkTarget(target);
        final Path parent = realTarget.getParent();

        if (parent == null) {
            throw new IOException("Cannot write player data to a path without a parent directory: " + realTarget);
        }

        FileHelper.ensureDirectory(parent);

        final Path temp = Files.createTempFile(parent, realTarget.getFileName().toString() + ".", ".tmp");

        try {
            writer.accept(temp);

            // Force the temp file before the atomic move. Without this a power loss after the rename can expose
            // a zero-length/truncated exported player file - the only Anvil copy once Cesium is removed.
            try (final FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                channel.force(true);
            }

            try {
                Files.move(temp, realTarget, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final AtomicMoveNotSupportedException notAtomic) {
                Files.move(temp, realTarget, StandardCopyOption.REPLACE_EXISTING);
            }

            // Best-effort directory-entry durability (POSIX); Windows cannot open a directory channel.
            try (final FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ)) {
                directory.force(true);
            } catch (final IOException | RuntimeException ignored) {
                // The file contents themselves are already forced.
            }
        } catch (final IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temp);
            } catch (final IOException ignored) {
            }

            throw failure;
        }
    }

    @FunctionalInterface
    private interface IOConsumer<T> {
        void accept(T value) throws IOException;
    }

    private record NbtData(Path basePath) implements IWorldStorage.IAbstractData<UUID, CompoundTag> {
        @Override
        public void set(final @NotNull UUID key, final @Nullable CompoundTag value) {
            try {
                final Path savePath = this.savePath(key);

                if (value == null) {
                    Files.deleteIfExists(savePath);
                } else {
                    writeAtomically(savePath, temp -> MCHelper.writeCompressedNbt(temp, value));
                }
            } catch (IOException exception) {
                // Must not be swallowed: a failed write has to surface, otherwise the conversion reports success
                // while the player data is missing.
                throw new RuntimeException("Could not save player data for " + key, exception);
            }
        }

        @Override
        public @Nullable CompoundTag get(@NotNull UUID key) {
            try {
                final Path savePath = this.savePath(key);

                // A missing file genuinely means "this player has no data" and must stay distinguishable from a
                // failed read: `IPlayerStorage.copyTo` writes `get()`'s result straight back into the target, so
                // turning a read error into null would silently delete the record that is being copied.
                final BasicFileAttributes attributes;

                try {
                    attributes = Files.readAttributes(savePath, BasicFileAttributes.class);
                } catch (final NoSuchFileException absent) {
                    return null;
                }

                if (!attributes.isRegularFile()) {
                    throw new IOException("Player data path " + savePath + " exists but is not a regular file");
                }

                return MCHelper.readCompressedNbt(savePath);
            } catch (IOException exception) {
                throw new RuntimeException("Could not load player data for " + key, exception);
            }
        }

        private Path savePath(final @NotNull UUID key) {
            return this.basePath.resolve(key + ".dat");
        }
    }

    private record JsonData(Path basePath) implements IWorldStorage.IAbstractData<UUID, String> {
        @Override
        public void set(final @NotNull UUID key, final @Nullable String value) {
            try {
                final Path savePath = this.savePath(key);

                if (value == null) {
                    Files.deleteIfExists(savePath);
                } else {
                    // In 26.2 the statistics and advancements live in their own sub directories
                    // (players/stats, players/advancements) which a pure Cesium world never creates,
                    // so the parent directory has to be made before writing. The write itself is atomic,
                    // so an interrupted conversion does not leave a truncated JSON file.
                    writeAtomically(savePath, temp -> Files.writeString(temp, value, StandardCharsets.UTF_8));
                }
            } catch (final IOException i) {
                throw new RuntimeException("Could not write data", i);
            }
        }

        @Override
        public @Nullable String get(@NotNull UUID key) {
            try {
                final Path savePath = this.savePath(key);

                // A player can have playerdata without statistics/advancements (and the other way around),
                // so a missing file simply means "no data" instead of an error. Access/attribute failures are
                // NOT absence: they propagate to getRecordForCopy which records the key as skipped/protected.
                final BasicFileAttributes attributes;

                try {
                    attributes = Files.readAttributes(savePath, BasicFileAttributes.class);
                } catch (final NoSuchFileException absent) {
                    return null;
                }

                if (!attributes.isRegularFile()) {
                    throw new IOException("Player JSON path " + savePath + " exists but is not a regular file");
                }

                return Files.readString(savePath, StandardCharsets.UTF_8);
            } catch (final IOException i) {
                throw new RuntimeException("Could not read data", i);
            }
        }

        private Path savePath(final UUID key) {
            return this.basePath.resolve(key + ".json");
        }
    }
}
