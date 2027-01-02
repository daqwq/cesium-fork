package de.yamayaki.cesium;

import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.spec.PlayerDatabaseSpecs;
import de.yamayaki.cesium.common.spec.WorldDatabaseSpecs;
import de.yamayaki.cesium.maintenance.MaintenanceGuard;
import de.yamayaki.cesium.maintenance.storage.IWorldStorage;
import org.lmdbjava.ByteArrayProxy;
import org.lmdbjava.Dbi;
import org.lmdbjava.Env;
import org.lmdbjava.EnvFlags;
import org.lmdbjava.Txn;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import de.yamayaki.cesium.common.CesiumText;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CesiumMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger(CesiumMod.class);

    private static final DatabaseSpec<?, ?>[] worldSpecs = new DatabaseSpec[]{
            WorldDatabaseSpecs.CHUNK_DATA,
            WorldDatabaseSpecs.POI,
            WorldDatabaseSpecs.ENTITY
    };
    private static final DatabaseSpec<?, ?>[] playerSpecs = new DatabaseSpec[]{
            PlayerDatabaseSpecs.PLAYER_DATA,
            PlayerDatabaseSpecs.ADVANCEMENTS,
            PlayerDatabaseSpecs.STATISTICS
    };

    /**
     * One live environment per database file. An LMDB environment keeps its file memory-mapped, so a second
     * open on a mapped file fails with ERROR_USER_MAPPED_FILE (1224) on Windows. That is exactly what the
     * world upgrader used to do: chunks, poi and entity data all live in the same chunks.db, but every
     * storage kind opens (and only conditionally closes) its own environment - the second kind could not
     * even initialise. Reusing the live environment per file removes the second open entirely, and a
     * leaked environment is simply picked up (and later closed) by the next consumer of that file.
     */
    private static final Map<Path, LMDBInstance> OPEN_DATABASES = new ConcurrentHashMap<>();

    /**
     * Per-file lock for the open/close handshake. A striped array instead of a map so it never grows.
     * <p>
     * {@code ConcurrentHashMap.compute} used to serialise this, but its lock covers a whole hash bin: sleeping
     * up to five seconds inside the remapping function blocked unrelated database files that happened to hash
     * to the same bin, and the native open ran under that lock as well.
     */
    private static final int OPEN_LOCK_COUNT = 64;
    private static final Object[] OPEN_LOCKS = new Object[OPEN_LOCK_COUNT];

    static {
        for (int index = 0; index < OPEN_LOCKS.length; index++) {
            OPEN_LOCKS[index] = new Object();
        }
    }

    /**
     * How long {@link #openDB} tolerates a close of the same file making NO progress before treating it as stuck.
     * A close normally takes milliseconds, but its final commit on a large or slow disk can take seconds - and
     * wrongly declaring the file "still mapped" makes the world impossible to open until a restart. This is a
     * stall window, not an absolute deadline: as long as the teardown keeps committing, the wait continues.
     */
    private static final long CLOSE_WAIT_MILLIS = 15000L;

    /**
     * Absolute ceiling for waiting on a teardown that keeps reporting progress. A close that has been committing
     * for this long is not going to finish inside any reasonable user-visible pause; giving up produces a clear
     * "did not shut down cleanly" message instead of a hung world-open.
     */
    private static final long CLOSE_WAIT_HARD_MILLIS = 180000L;

    private static CesiumConfig cesiumConfig;

    @Override
    public void onInitialize() {
        var configPath = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("cesium.json");

        cesiumConfig = new CesiumConfig.Loader(configPath).get();

        if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
            MixinEnvironment.getCurrentEnvironment().audit();
        }
    }

    /**
     * How a database may be opened.
     */
    private enum OpenMode {
        /** Normal world open: the other compression format must not be silently shadowed. */
        NORMAL,
        /** Target of a conversion: the database is allowed to be created in the configured format. */
        CONVERSION_TARGET,
        /** Source of a conversion: the database has to exist already, creating an empty one is never correct. */
        CONVERSION_SOURCE
    }

    public static @NotNull LMDBInstance openWorldDB(@NotNull final Path dimensionPath) {
        return openDB(dimensionPath, "chunks", worldSpecs, OpenMode.NORMAL);
    }

    public static @NotNull LMDBInstance openPlayerDB(@NotNull final Path worldPath) {
        return openDB(worldPath, "players", playerSpecs, OpenMode.NORMAL);
    }

    /**
     * Opens the chunk database for a conversion task.
     * <p>
     * A conversion writes the format the user selected right now, and its target database by definition does
     * not exist yet - which is exactly the situation the compression guard rejects for a running world. Without
     * this flag the guard also blocked its own documented remedy ("re-import the database"): switching
     * {@code disable_compression} and converting back could never create the new-format file, because the
     * old-format one was still there.
     */
    public static @NotNull LMDBInstance openWorldDBForConversion(@NotNull final Path dimensionPath) {
        return openDB(dimensionPath, "chunks", worldSpecs, OpenMode.CONVERSION_TARGET);
    }

    public static @NotNull LMDBInstance openPlayerDBForConversion(@NotNull final Path worldPath) {
        return openDB(worldPath, "players", playerSpecs, OpenMode.CONVERSION_TARGET);
    }

    /**
     * Opens the chunk database a conversion reads from.
     * <p>
     * Unlike a conversion target, a source must already exist. Without this check a Cesium -> Anvil run on a
     * world whose database sits in the other compression format (or that was never converted at all) created a
     * fresh empty database, enumerated zero records and reported a successful conversion - leaving an empty file
     * behind that later makes the normal-open guard believe the world is in the configured format.
     */
    public static @NotNull LMDBInstance openWorldDBForConversionSource(@NotNull final Path dimensionPath) {
        return openDB(dimensionPath, "chunks", worldSpecs, OpenMode.CONVERSION_SOURCE);
    }

    public static @NotNull LMDBInstance openPlayerDBForConversionSource(@NotNull final Path worldPath) {
        return openDB(worldPath, "players", playerSpecs, OpenMode.CONVERSION_SOURCE);
    }

    /**
     * Opens a database EXCLUSIVELY for an operation that replaces the file underneath it (compaction), without
     * publishing it in {@link #OPEN_DATABASES} (R46-06).
     * <p>
     * The normal {@link #openDB} reuses one live environment per file, so a task that received a cached instance
     * and closed it after its compact copy would tear the environment out from under any other live holder. A
     * maintenance task may only start while the world is provably closed ({@link MaintenanceGuard} refuses a task
     * over any open database), so this exclusive open is the sole holder by construction - and because it is not
     * in the shared table, a world opened from another path spelling can never be handed a handle this task
     * closes. The caller owns the lifecycle: use it, then {@link LMDBInstance#close()} it.
     * <p>
     * The same format guards as a normal open still apply (a database in the other compression format is refused);
     * creating the database is allowed, matching the normal open's fresh-world behaviour.
     */
    public static @NotNull LMDBInstance openWorldDBExclusive(@NotNull final Path dimensionPath) {
        return openDBExclusive(dimensionPath, "chunks", worldSpecs);
    }

    public static @NotNull LMDBInstance openPlayerDBExclusive(@NotNull final Path worldPath) {
        return openDBExclusive(worldPath, "players", playerSpecs);
    }

    private static @NotNull LMDBInstance openDBExclusive(@NotNull final Path dbBasePath, @NotNull final String dbName, @NotNull final DatabaseSpec<?, ?>[] dbSpecs) {
        final Path absBase = MaintenanceGuard.canonical(dbBasePath);

        return MaintenanceGuard.withOpenGuard(absBase, () -> {
            final Path dbFile = absBase.resolve(dbFileName(dbName));

            // The exclusive open is not registered in OPEN_DATABASES and does not wait for a teardown. Refuse if
            // another live holder (or a teardown that has not finished mapping removal) still owns this file:
            // opening a second MDB_NOLOCK environment on the same file then would race its final commit/mapping.
            final LMDBInstance live = OPEN_DATABASES.get(dbFile);

            if (live != null && !live.teardownComplete()) {
                throw new IllegalStateException("The Cesium database " + dbFile
                        + " is still open or being torn down; close it before compacting.");
            }

            // Same format guard as the normal open: refuse to compact against a database of the other compression
            // format. (The compaction task additionally pre-checks the file name itself before ever calling this.)
            final String refusal = normalOpenRefusal(absBase, dbName);

            if (refusal != null) {
                throw new IllegalStateException(refusal);
            }

            // R79: a dangling database link is not an absent path that may be initialized behind the link:
            // LMDB follows it and would create a new empty target (and its mapping) on POSIX, while the old
            // .converted/.skipped metadata stays next to the link. Fail closed before opening the environment.
            refuseDanglingDatabasePath(dbFile, "open or create a database through it");

            try {
                FileHelper.ensureDirectory(absBase);
            } catch (final IOException i) {
                throw new RuntimeException("Could not open database", i);
            }

            return new LMDBInstance(dbFile, dbSpecs, config().logMapGrows(), cesiumConfig.isUncompressed(), false);
        });
    }

    private static @NotNull LMDBInstance openDB(@NotNull final Path dbBasePath, @NotNull final String dbName, @NotNull final DatabaseSpec<?, ?>[] dbSpecs, @NotNull final OpenMode mode) {
        final Path absBase = MaintenanceGuard.canonical(dbBasePath);
        final Path dbFile = absBase.resolve(dbFileName(dbName));

        // An earlier open may still be tearing the same file down, and that teardown can take a while on a slow
        // disk. The wait happens HERE, outside every lock, and is retried if a teardown starts in the window
        // between the wait and the guarded open. Neither the maintenance guard's global lock nor the per-file lock
        // may ever be held while sleeping: openDBLocked used to wait inside both, so one world's stuck teardown
        // froze a maintenance-task start on every other world too - on the render thread.
        final long deadline = System.currentTimeMillis() + CLOSE_WAIT_HARD_MILLIS;

        while (true) {
            final LMDBInstance pending = OPEN_DATABASES.get(dbFile);

            if (pending != null && pending.closed() && !pending.teardownComplete()
                    && !waitForTeardown(pending, dbFile, deadline)) {
                throw teardownFailed(dbFile);
            }

            try {
                // Every open runs under the maintenance guard: a maintenance task that is still running holds
                // this world's databases open (and after an asynchronous cancel its canceller thread may still be
                // draining the worker). Refusing to open is the only safe answer - sharing an environment the
                // task is about to close leaves the server reading and writing a closed environment. The check
                // and the open form one critical section, so a task can neither start between them nor slip in
                // mid-open. Only the owning task's worker is allowed through (see MaintenanceGuard's token).
                return MaintenanceGuard.withOpenGuard(absBase, () -> openDBLocked(absBase, dbName, dbSpecs, mode));
            } catch (final TeardownInProgress retry) {
                // A close started between the wait above and the guarded open, so the wait has to happen again -
                // still outside the locks. The absolute deadline keeps this bounded.
                if (System.currentTimeMillis() >= deadline) {
                    throw teardownFailed(dbFile);
                }
            }
        }
    }

    /**
     * Control-flow signal: the instance the caller wanted is still being torn down, so the wait has to be redone
     * outside the locks. Never escapes {@link #openDB}.
     */
    private static final class TeardownInProgress extends RuntimeException {
        private TeardownInProgress() {
            // No stack trace: this is a retry signal on a hot path, not an error.
            super(null, null, false, false);
        }
    }

    private static IllegalStateException teardownFailed(final Path dbFile) {
        return new IllegalStateException("The LMDB environment for " + dbFile + " did not shut down cleanly "
                + "(its file is probably still mapped); restart the game before opening this world again.");
    }

    /**
     * Opens (or reuses) the database for one world. Callers must hold the maintenance guard (see
     * {@link #openDB}); this method only serialises per file.
     * <p>
     * Contract for the cached instance returned here: it stays open until some caller closes it or the
     * process ends. The check {@code !existing.closed()} and the return happen under the per-file lock,
     * so they are atomic - but the lock is released as soon as this method returns, and another thread
     * may close the instance in that window. A caller that can race with a concurrent close (a
     * maintenance task draining while the server opens the same world) must recheck
     * {@code instance.closed()} after receiving it, or tolerate an {@code AlreadyClosedException}.
     * In the normal single-world lifecycle the server thread serialises opens and closes, so the race
     * is unreachable today (M2 - documented rather than fixed, because any fix would either hold the
     * lock across the caller's whole use or hand out a lease, both of which are bigger changes than
     * the risk warrants).
     */
    private static @NotNull LMDBInstance openDBLocked(@NotNull final Path dbBasePath, @NotNull final String dbName, @NotNull final DatabaseSpec<?, ?>[] dbSpecs, @NotNull final OpenMode mode) {
        final Path absBase = MaintenanceGuard.canonical(dbBasePath);
        final Path dbFile = absBase.resolve(dbFileName(dbName));

        // Per-file serialisation. Holding this across the teardown wait only blocks other users of the same
        // file (which could not be opened anyway while it is still mapped), never unrelated databases.
        synchronized (openLock(dbFile)) {
            final LMDBInstance existing = OPEN_DATABASES.get(dbFile);

            if (existing != null) {
                if (!existing.closed()) {
                    return existing;
                }

                // A close is still running. Never wait here: this method runs inside the maintenance guard's
                // global lock and the per-file lock, and sleeping under them would freeze unrelated worlds (and
                // the render thread) for the whole teardown. Signal the caller to wait again outside them.
                if (!existing.teardownComplete()) {
                    throw new TeardownInProgress();
                }

                // Fully closed: forget it instead of keeping a dead instance in the table forever.
                OPEN_DATABASES.remove(dbFile, existing);
            }

            // Reading from a conversion source must never create anything: an empty source database enumerates
            // zero records, so the conversion would "succeed" while exporting nothing (and the new empty file
            // would later hide the real database from the normal-open guard).
            if (mode == OpenMode.CONVERSION_SOURCE && !FileHelper.existsStrict(dbFile)) {
                final Path otherFile = dbBasePath.resolve(otherDbFileName(dbName));

                if (FileHelper.existsStrict(otherFile)) {
                    throw new IllegalStateException(formatMismatchMessage(dbFile, otherFile));
                }

                throw new IllegalStateException("There is no Cesium database at " + dbFile
                        + " to read from; the world has not been converted to Cesium yet.");
            }

            // M1 guard: a conversion target is written in the format the config selects right now. If a
            // database of the other format is still present, silently creating the new one would leave the
            // old Cesium data (including the play progress made since the conversion) disconnected: the
            // world would keep running on the new database, which only holds the stale Anvil snapshot.
            // Refuse and tell the user to delete the old database first.
            if (mode == OpenMode.CONVERSION_TARGET) {
                final Path otherFile = dbBasePath.resolve(otherDbFileName(dbName));

                if (FileHelper.existsStrict(otherFile)) {
                    throw new IllegalStateException("Found " + otherFile.getFileName()
                            + " but the current config selects " + dbFile.getFileName()
                            + ". A conversion would create the new format next to the old one and silently "
                            + "disconnect the data in the old database. Delete " + otherFile.getFileName()
                            + " first (the old Cesium data is no longer read once the new database exists), "
                            + "or restore 'disable_compression' in cesium.json to convert into the existing format.");
                }
            }

            try {
                FileHelper.ensureDirectory(dbBasePath);
            } catch (final IOException i) {
                throw new RuntimeException("Could not open database", i);
            }

            // A world written in one compression mode is stored under a different file name than the other mode.
            // Silently creating the other (empty) file makes the world look freshly generated - every chunk,
            // entity, POI and player entry appears to be gone while the real database sits right next to it.
            if (mode == OpenMode.NORMAL) {
                final String refusal = normalOpenRefusal(dbBasePath, dbName);

                if (refusal != null) {
                    throw new IllegalStateException(refusal);
                }
            }

            // R79: refuse to open/create through a dangling link before touching any conversion metadata.
            // LMDB treats the unresolved path as a fresh file and can create its target; the stale marker/
            // manifest next to the link would then be inherited by that brand-new empty database.
            refuseDanglingDatabasePath(dbFile, "open or create a database through it");

            // R77: a brand-new database must not inherit conversion metadata left over from a deleted
            // predecessor. A stale .converted marker would mark the new empty file as a completed conversion
            // (hiding Anvil data restored later), and a stale .skipped manifest would likewise exempt it from the
            // empty-leftover guard. Only metadata is cleared here; a .converting marker of an in-progress
            // conversion is left untouched.
            // R80: a conversion target keeps its existing .skipped manifest: it lists unreadable Anvil records
            // a failed or cancelled re-import must still protect, and persistSkippedManifest(completed=false)
            // merges it. Deleting it here before opening the new target lost those protections when the run did
            // not finish; a completed run replaces the manifest anyway. Only the stale .converted marker of a
            // deleted predecessor is cleared for targets.
            if (mode != OpenMode.CONVERSION_SOURCE && databaseFileMissingOrEmpty(dbFile)) {
                clearStaleConversionMetadata(dbFile, mode == OpenMode.CONVERSION_TARGET);
            }

            // A conversion SOURCE is opened strictly read-only (MDB_RDONLY, no MDB_CREATE, no mapSize change) so
            // counting or exporting from it can never create missing buckets or write into the source file.
            final boolean readOnlySource = mode == OpenMode.CONVERSION_SOURCE;
            final LMDBInstance created = new LMDBInstance(dbFile, dbSpecs, config().logMapGrows(), cesiumConfig.isUncompressed(), readOnlySource);

            OPEN_DATABASES.put(dbFile, created);

            return created;
        }
    }

    /**
     * Why a *normal* (non-conversion) open of {@code dbBasePath} must be refused, or {@code null} when the
     * open can proceed.
     * <p>
     * Two refusals exist, both for the same reason: opening would silently produce an empty database while the
     * real data sits right next to it.
     * <ol>
     * <li>a database in the other compression format exists (the configured one was renamed by a config
     * toggle), and</li>
     * <li>the world has never been converted at all - its data is still in vanilla Anvil files, so creating an
     * empty database would regenerate the world from the seed and hide every built chunk and player record.</li>
     * </ol>
     * Shared by the server open path ({@code openDBLocked}) and the client pre-check so both use one message.
     */
    public static @Nullable String normalOpenRefusal(final Path dbBasePath, final String dbName) {
        final Refusal refusal = openRefusal(dbBasePath, dbName);

        if (refusal == null) {
            return null;
        }

        final Path dbFile = refusal.dbFile();

        return switch (refusal.kind()) {
            case IN_PROGRESS -> "The conversion of " + dbFile.getFileName() + " did not complete (its marker is still "
                    + "present). Opening the partial database would expose an empty or incomplete world. Run "
                    + "'Anvil -> Cesium' again to resume it, or delete the incomplete database and marker first.";
            case EMPTY_LEFTOVER -> "The Cesium database at " + dbFile + " contains no committed records while the "
                    + "vanilla Anvil data still exists. This is the remains of an interrupted conversion. Run "
                    + "'Anvil -> Cesium' again to resume it (existing records are preserved), or delete the empty "
                    + "database first.";
            case INVALID_DATABASE -> "The Cesium database path " + dbFile + " is a dangling symbolic link, a "
                    + "directory or another non-regular entry, not a usable database file. Opening it would fail "
                    + "or create a new database behind the link. Restore the link target, or move/delete the entry "
                    + "after backing up the world first.";
            case MISMATCH -> formatMismatchMessage(dbFile, refusal.otherFile());
            case ANVIL_UNCONVERTED -> "The world at " + dbBasePath + " is still in vanilla Anvil format (its Cesium "
                    + "database does not exist yet). Opening it now would start from an empty database and hide the "
                    + "existing data. Convert the world first - world list, Edit, Cesium Maintenance, 'Anvil -> "
                    + "Cesium' - or run the server with --cesiumConvertTo cesium.";
        };
    }

    /** Why an open must be refused, in a form both the server message and the client screen can render. */
    private enum RefusalKind {
        IN_PROGRESS,
        EMPTY_LEFTOVER,
        INVALID_DATABASE,
        MISMATCH,
        ANVIL_UNCONVERTED
    }

    private record Refusal(RefusalKind kind, Path dbFile, Path otherFile) {
    }

    /**
     * The single source of truth for "may this database be opened normally?".
     * <p>
     * The client pre-check used to re-implement only half of these checks, so a conversion cancelled in the GUI
     * left a marked, partially filled database that the client happily opened - and the server thread then failed
     * with a crash report instead of the recoverable screen this check exists for. Both callers now share one
     * decision and only differ in how they phrase it.
     */
    private static @Nullable Refusal openRefusal(final Path dbBasePath, final String dbName) {
        final Path dbFile = dbBasePath.resolve(dbFileName(dbName));

        // R80: a dangling database link, a directory or another non-regular entry at the database path is
        // unusable. openDBLocked/openDBExclusive refuse it as a backstop, but this shared decision is what the
        // client screen, the dedicated-server pre-check and auto-convert consult; leaving it out let them allow
        // opening a world whose server open then threw and crashed instead of showing the recoverable refusal.
        if (databasePathIsDangling(dbFile) || databasePathIsNonRegular(dbFile)) {
            return new Refusal(RefusalKind.INVALID_DATABASE, dbFile, null);
        }

        if (FileHelper.existsStrict(conversionMarker(dbFile))) {
            if (hasCompletedConversionMarker(dbFile)) {
                // R77: markConversionFinished writes and fsyncs .converted BEFORE removing .converting, and
                // markConversionStarted deletes the old .converted before creating a new .converting marker. Both
                // markers together therefore mean a finished conversion crashed while removing .converting.
                // Treat the database as finished and drop the stale in-progress marker; refusing here would send
                // the user into a full FILL_MISSING resume that resurrects records deleted in game.
                clearStaleInProgressMarker(dbFile);
                LOGGER.warn("Found {} next to the conversion-finished marker {}; treating the conversion as finished",
                        conversionMarker(dbFile).getFileName(), conversionFinishedMarker(dbFile).getFileName());
            } else {
                return new Refusal(RefusalKind.IN_PROGRESS, dbFile, null);
            }
        }

        if (FileHelper.existsStrict(dbFile)) {
            // Older releases did not leave a marker. A first conversion killed before its initial commit still
            // produced a perfectly valid empty LMDB file; existence alone therefore is not proof of conversion.
            // Inspect only when vanilla data is still next to it, and never on every healthy open unnecessarily.
            if (hasVanillaAnvilData(dbBasePath, dbName) && databaseHasNoCommittedRecord(dbFile)) {
                // R76: a conversion that finished leaves the .converted marker. The database can legitimately be
                // EMPTY later when every record was deleted in game; that must be neither refused as an
                // interrupted leftover nor re-converted from the stale Anvil snapshot.
                if (hasCompletedConversionMarker(dbFile)) {
                    return null;
                }

                // A completed conversion that skipped every record (all source files unreadable) also leaves an
                // empty database and no marker, but writes a non-empty skipped-record manifest. The manifest is
                // the proof that conversion finished and the Anvil source was intentionally preserved; refusing
                // here locked such dimensions out with no way forward. Check it before the player-only exemption.
                // R78: a non-empty manifest is only proof of a completed conversion when a real, non-empty
                // database stands next to it. A zero-length database (or a dangling database link) still
                // leaves the world masked by an empty database created on open, so keep the refusal.
                if (databaseFileIsRegularNonEmpty(dbFile) && hasCompletedSkippedManifest(dbFile)) {
                    return null;
                }

                // An empty PLAYER database is only suspicious when the world was not converted either. A
                // conversion skips a player whose .dat cannot be read, so an empty players.db next to leftover
                // .dat files is a legitimate outcome; refusing it left the user with no way forward (running the
                // conversion again skips the same file, deleting the database falls back to "not converted").
                // R79: this exemption is for a real, empty LMDB player database left behind by a conversion
                // that skipped an unreadable player, not for a zero-length file or a dangling link. Those are
                // not converted databases: opening them would initialize a brand-new empty players.db and hide
                // the vanilla players still waiting to be converted. Require the same regular non-empty file
                // proof as the skipped-manifest exemption above.
                if (databaseFileIsRegularNonEmpty(dbFile)
                        && "players".equals(dbName)
                        && worldHasCesiumData(dbBasePath.getParent())) {
                    return null;
                }

                // A dimension whose region, POI and entity folders hold nothing but empty .mca shells (a zeroed
                // offset table or a 0-byte file - what vanilla leaves behind when it clears a chunk and what
                // chunk-deleting tools produce) converts to an empty database without a single skipped record,
                // so no manifest can prove anything. That is a finished conversion of an empty dimension, not an
                // interrupted one: re-running copied nothing again and deleting the database fell through to
                // ANVIL_UNCONVERTED, which left the world unopenable for good (R72).
                if ("chunks".equals(dbName) && !hasVanillaChunkRecords(dbBasePath)) {
                    LOGGER.info("The Cesium database at {} holds no records while the Anvil data next to it consists "
                            + "of empty region files only; treating the dimension as converted and empty", dbFile);

                    return null;
                }

                return new Refusal(RefusalKind.EMPTY_LEFTOVER, dbFile, null);
            }

            return null;
        }

        final Path otherFile = dbBasePath.resolve(otherDbFileName(dbName));

        if (FileHelper.existsStrict(otherFile)) {
            return new Refusal(RefusalKind.MISMATCH, dbFile, otherFile);
        }

        if (hasVanillaAnvilData(dbBasePath, dbName)) {
            return new Refusal(RefusalKind.ANVIL_UNCONVERTED, dbFile, null);
        }

        return null;
    }

    /**
     * Whether a non-empty, readable skipped-record manifest exists next to dbFile. Its presence without the
     * .converting marker (the marker is checked earlier) proves a conversion finished while retaining Anvil
     * source data it could not read; an empty database in that state is legitimate and safe to open (vanilla
     * regenerates unreadable records). Inspection failures keep the conservative EMPTY_LEFTOVER refusal.
     */
    private static boolean hasCompletedSkippedManifest(final Path dbFile) {
        final Path manifest = dbFile.resolveSibling(dbFile.getFileName() + ".skipped");

        try {
            final BasicFileAttributes attributes = Files.readAttributes(manifest, BasicFileAttributes.class);

            if (!attributes.isRegularFile() || attributes.size() == 0L) {
                return false;
            }

            // R74: only a line of the real skipped-record format (kind<TAB>key, known kind, parsable key - the
            // grammar DatabaseConvert.readSkippedManifest accepts) proves that a conversion finished. Any
            // arbitrary text file named <db>.skipped used to exempt an EMPTY_LEFTOVER database and opened a
            // world with real Anvil data behind an empty Cesium database.
            for (final String line : Files.readAllLines(manifest, StandardCharsets.UTF_8)) {
                final String trimmed = line.trim();

                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }

                if (isSkippedManifestEntry(trimmed)) {
                    return true;
                }
            }

            return false;
        } catch (final NoSuchFileException absent) {
            return false;
        } catch (final IOException | RuntimeException unreadable) {
            LOGGER.warn("Could not inspect the skipped-record manifest {}; keeping the EMPTY_LEFTOVER refusal",
                    manifest, unreadable);

            return false;
        }
    }

    /**
     * Whether {@code line} is one well-formed {@code kind<TAB>key} entry of a skipped-record manifest (R74):
     * a dimension/player kind and a key that parses as {@code x,z} or a UUID, exactly as DatabaseConvert
     * reads the manifest.
     */
    private static boolean isSkippedManifestEntry(final String line) {
        final int tab = line.indexOf('\t');

        if (tab < 0) {
            return false;
        }

        final String kind = line.substring(0, tab);
        final String encoded = line.substring(tab + 1);

        try {
            if (IWorldStorage.KIND_CHUNK.equals(kind) || IWorldStorage.KIND_ENTITY.equals(kind)
                    || IWorldStorage.KIND_POI.equals(kind)) {
                final int comma = encoded.indexOf(',');

                if (comma < 0) {
                    return false;
                }

                Integer.parseInt(encoded.substring(0, comma));
                Integer.parseInt(encoded.substring(comma + 1));

                return true;
            }

            if (IWorldStorage.KIND_PLAYER.equals(kind) || IWorldStorage.KIND_ADVANCEMENTS.equals(kind)
                    || IWorldStorage.KIND_STATISTICS.equals(kind)) {
                UUID.fromString(encoded);

                return true;
            }
        } catch (final RuntimeException malformed) {
            return false;
        }

        return false;
    }

    /**
     * Client-side world-open pre-check. The integrated server constructs its levels on its own thread, and a
     * failure there ends in a crash report and the whole client exiting - the same refusal that is a graceful
     * log line on a dedicated server. The open flow calls this before it starts any server thread and shows the
     * refusal as a screen instead (see MixinWorldOpenFlows).
     * <p>
     * Returns a translatable {@link Component} (localised through the language files) instead of the English
     * {@link #normalOpenRefusal} string, which stays reserved for server logs and exception messages.
     *
     * @return the refusal message, or {@code null} when the world may be opened
     */
    public static @Nullable Component clientRefusalComponent(final LevelStorageSource.LevelStorageAccess levelAccess) {
        try {
            // A maintenance task that has registered but not opened its database yet leaves no trace on disk,
            // so the disk checks below would let the open through and withOpenGuard would then reject it on the
            // integrated-server thread - a crash report instead of this screen. Check the live task registry
            // FIRST (R46C-03); withOpenGuard stays the final backstop.
            final Path worldRoot = levelAccess.getLevelPath(LevelResource.ROOT);

            if (MaintenanceGuard.isTaskRunningUnder(worldRoot)) {
                return CesiumText.of("cesium.refusal.task_running",
                        "该世界正在执行 Cesium 维护任务（转换或压缩）。任务结束前无法进入世界：请等待任务完成，或在维护界面取消任务后再进入。");
            }

            // Check every dimension the SERVER will open a database for, not just the overworld. A world where
            // only some dimensions were converted would otherwise pass this pre-check and fail later on the
            // integrated-server thread - a crash report, not the recoverable AlertScreen this screen exists for.
            //
            // The list is the vanilla trio plus every dimension directory on disk that still looks unconverted
            // (see dimensionStoragePaths). It deliberately does not load the world stem: that is a full datapack
            // reload and this method runs on the render thread.
            for (final Path dimensionPath : dimensionStoragePaths(levelAccess)) {
                final Component dimensionRefusal = refusalComponent(dimensionPath, "chunks");

                if (dimensionRefusal != null) {
                    // R46C-04: a directory outside the vanilla trio may be the leftover of a dimension whose
                    // datapack or mod was removed. The server never opens such a directory and the maintenance
                    // conversion only processes REGISTERED dimensions, so the regular "convert it first" advice
                    // would send the user in a circle: the conversion skips the folder and the world stays
                    // refused. Those directories get a message that also explains the removal way out.
                    if (isVanillaDimension(levelAccess, dimensionPath)) {
                        return dimensionRefusal;
                    }

                    // R80: a dangling/non-regular chunks.db needs its concrete path/link guidance, not the
                    // generic "not converted / datapack removed" text that suggests deleting the whole directory.
                    final Refusal dimensionRefusalRecord = openRefusal(dimensionPath, "chunks");

                    if (dimensionRefusalRecord != null && dimensionRefusalRecord.kind() == RefusalKind.INVALID_DATABASE) {
                        return dimensionRefusal;
                    }

                    return customDimensionRefusal(levelAccess, dimensionPath);
                }
            }

            final Path playerRoot = levelAccess.getLevelPath(LevelResource.PLAYER_DATA_DIR).getParent();

            return refusalComponent(playerRoot, "players");
        } catch (final UncheckedIOException unreadable) {
            // R74: openRefusal fails closed on unreadable paths/database files (FileHelper.existsStrict and
            // committedRecordsState throw), but this blanket handler used to turn every such throw into "no
            // refusal" - the world was then opened and the integrated server hit the same error on its own
            // thread (crash report) instead of this recoverable screen.
            LOGGER.warn("Could not inspect the world data for the Cesium open guard; refusing to open it", unreadable);

            return CesiumText.of("cesium.refusal.unreadable",
                    "无法检查世界数据：%s。请检查世界目录的访问权限，或关闭占用该目录的其他程序后重试。",
                    String.valueOf(unreadable.getMessage()));
        } catch (final IllegalStateException undecidable) {
            LOGGER.warn("Could not inspect the world database for the Cesium open guard; refusing to open it", undecidable);

            return CesiumText.of("cesium.refusal.unreadable",
                    "无法检查世界数据：%s。请检查世界目录的访问权限，或关闭占用该目录的其他程序后重试。",
                    String.valueOf(undecidable.getMessage()));
        } catch (final Throwable t) {
            // A pre-check that can not decide must never break world opening itself; the per-database guards
            // still apply when the storages open.
            LOGGER.warn("Could not pre-check the world for the Cesium open guard; continuing", t);

            return null;
        }
    }

    /** Whether {@code dimensionPath} is the storage directory of one of the three vanilla dimensions. */
    private static boolean isVanillaDimension(final LevelStorageSource.LevelStorageAccess levelAccess, final Path dimensionPath) {
        final Path canonical = MaintenanceGuard.canonical(dimensionPath);

        return canonical.equals(MaintenanceGuard.canonical(levelAccess.getDimensionPath(Level.OVERWORLD)))
                || canonical.equals(MaintenanceGuard.canonical(levelAccess.getDimensionPath(Level.NETHER)))
                || canonical.equals(MaintenanceGuard.canonical(levelAccess.getDimensionPath(Level.END)));
    }

    /**
     * Refusal text for a dimension directory outside the vanilla trio (see {@link #clientRefusalComponent}).
     * <p>
     * The directory is shown relative to the world folder: the full absolute path used by the vanilla-dimension
     * messages is long enough to push the AlertScreen past the Back button on a 426x240 logical screen.
     */
    private static Component customDimensionRefusal(final LevelStorageSource.LevelStorageAccess levelAccess, final Path dimensionPath) {
        final Path worldRoot = MaintenanceGuard.canonical(levelAccess.getLevelPath(LevelResource.ROOT));
        Path shown = MaintenanceGuard.canonical(dimensionPath);

        if (shown.startsWith(worldRoot)) {
            shown = worldRoot.relativize(shown);
        }

        return CesiumText.of("cesium.refusal.custom_dimension",
                "维度目录 %s 的数据还不能以 Cesium 打开（尚未转换、转换被中断，或压缩格式与当前配置不一致）。"
                        + "如果这个维度仍在使用，请到 世界列表 → 编辑 → Cesium 维护 执行“Anvil → Cesium”；"
                        + "如果它所属的数据包或模组已经被移除，维护转换不会处理这个目录："
                        + "请先备份，再删除该目录（连同其中的 .converting 标记文件）后重新进入世界。",
                shown.toString());
    }

    /**
     * The storage directory of every dimension the client pre-check must inspect: the vanilla trio plus every
     * dimension directory on disk that still looks unconverted.
     * <p>
     * The level-stem registry would be the cleanest authority, but reading it means a full world-stem load
     * (datapacks, registries), and this runs on the RENDER THREAD at the head of the open flow - a large modpack
     * would freeze the game behind a progress bar that does not move. Scanning directories costs one list per
     * level.
     * <p>
     * The scan is filtered to the dimensions the server would refuse to open. It must use the SAME decision as
     * {@link #normalOpenRefusal} (via {@link #openRefusal}); filtering on "no database at all" used to drop every
     * dimension that already had a {@code chunks.db}, including the interrupted ones the client guard exists to
     * catch. With that filter, a cancelled conversion left a marked / empty / format-mismatched database that
     * the server refused but the client opened - and the failure landed on the integrated-server thread as a
     * crash report instead of the recoverable refusal screen.
     * <p>
     * A healthy converted dimension (no Anvil data left next to a populated database) produces no refusal and
     * is skipped here as well, so a stray directory still can not make a healthy world unopenable.
     */
    private static List<Path> dimensionStoragePaths(final LevelStorageSource.LevelStorageAccess levelAccess) {
        final List<Path> paths = new java.util.ArrayList<>();

        for (final Path dimensionPath : allDimensionStoragePaths(levelAccess)) {
            if (!paths.contains(dimensionPath) && openRefusal(dimensionPath, "chunks") != null) {
                paths.add(dimensionPath);
            }
        }

        return paths;
    }

    /**
     * Every directory on disk that is a dimension storage directory: the vanilla trio, plus each directory under
     * {@code dimensions/<namespace>/} that contains dimension data.
     * <p>
     * A dimension's Identifier path may contain {@code '/'} (vanilla builds its folder with
     * {@code Identifier.resolveAgainst}, which resolves the whole path string at once), so a dimension can live at
     * {@code dimensions/<ns>/a/b}. The walk therefore descends until it finds a directory that actually holds
     * {@code region/}, {@code poi/}, {@code entities/} or a Cesium database, and treats that as a dimension - a
     * fixed two-level scan silently missed nested dimensions.
     */
    private static List<Path> allDimensionStoragePaths(final LevelStorageSource.LevelStorageAccess levelAccess) {
        final List<Path> paths = new java.util.ArrayList<>();

        // The vanilla trio always counts, even if their directory does not exist yet.
        paths.add(levelAccess.getDimensionPath(Level.OVERWORLD));
        paths.add(levelAccess.getDimensionPath(Level.NETHER));
        paths.add(levelAccess.getDimensionPath(Level.END));

        final Path dimensionsRoot = levelAccess.getLevelPath(LevelResource.ROOT)
                .normalize()
                .resolve("dimensions");

        // R74: isDirectoryOrUnreadable - only genuine absence is "no custom dimensions"; an unreadable root
        // must not silently drop every custom dimension from the pre-check / isCesiumWorld.
        if (!isDirectoryOrUnreadable(dimensionsRoot)) {
            return paths;
        }

        try (final var namespaces = Files.list(dimensionsRoot)) {
            final java.util.Set<Path> visited = new java.util.HashSet<>();

            for (final Path namespace : namespaces.filter(CesiumMod::isDirectoryOrUnreadable).toList()) {
                collectDimensionDirectories(namespace, paths, 0, visited);
            }
        } catch (final IOException | UncheckedIOException | DirectoryIteratorException e) {
            LOGGER.warn("Could not enumerate the dimension directories under {}; the pre-check covers the "
                    + "vanilla dimensions only", dimensionsRoot, e);
        }

        return paths;
    }

    /**
     * Depth guard for {@link #collectDimensionDirectories}. Not a fixed two-level guess: an Identifier path may
     * contain any number of {@code /} segments, so only a genuinely unreachable depth is cut off.
     */
    private static final int MAX_DIMENSION_DEPTH = 64;

    /** Convenience overload for callers (and tests) that only need one walk. */
    private static void collectDimensionDirectories(final Path directory, final List<Path> out, final int depth) {
        collectDimensionDirectories(directory, out, depth, new java.util.HashSet<>());
    }

    /**
     * Walks down from {@code directory} until it finds dimension data, collecting each such directory and not
     * descending below it. See {@link #allDimensionStoragePaths}.
     * <p>
     * Visited directories are tracked by their real path: a directory junction or symlink can point back up the
     * tree, and following it used to recurse until the depth limit, adding the same dimension again and again
     * (and, for an unrelated link, scanning outside {@code dimensions/}).
     */
    private static void collectDimensionDirectories(final Path directory, final List<Path> out, final int depth,
                                                    final java.util.Set<Path> visited) {
        if (depth > MAX_DIMENSION_DEPTH) {
            return;
        }

        Path identity;

        try {
            identity = directory.toRealPath();
        } catch (final IOException unresolved) {
            identity = directory.toAbsolutePath().normalize();
        }

        if (!visited.add(identity)) {
            return; // Already walked (a link or junction pointed back into the tree).
        }

        if (looksLikeDimensionStorage(directory)) {
            out.add(directory);
            // Do NOT return here: a nested dimension (Identifier path "a/b") can live below a directory "a"
            // that itself looks like a dimension (R46C-01). Descend into non-storage children below.
        }

        try (final var children = Files.list(directory)) {
            for (final Path child : children.filter(CesiumMod::isDirectoryOrUnreadable).toList()) {
                if (DIMENSION_DATA_SUBDIRS.contains(String.valueOf(child.getFileName()))) {
                    continue;
                }

                collectDimensionDirectories(child, out, depth + 1, visited);
            }
        } catch (final IOException | UncheckedIOException | DirectoryIteratorException unreadable) {
            LOGGER.warn("Could not list {} while looking for dimension data; skipping it", directory, unreadable);
        }
    }

    /** Vanilla storage sub-folders inside a dimension directory - not nested dimensions themselves. */
    private static final java.util.Set<String> DIMENSION_DATA_SUBDIRS = java.util.Set.of("region", "poi", "entities");

    /** Whether this directory holds any of the things a dimension storage directory contains. */
    private static boolean looksLikeDimensionStorage(final Path directory) {
        if (isDirectoryOrUnreadable(directory.resolve("region"))
                || isDirectoryOrUnreadable(directory.resolve("poi"))
                || isDirectoryOrUnreadable(directory.resolve("entities"))) {
            return true;
        }

        if (existsOrUnreadable(directory.resolve("chunks.db"))
                || existsOrUnreadable(directory.resolve("chunks.uncompressed.db"))) {
            return true;
        }

        // A killed conversion between writing the marker and creating the database can leave only a marker
        // behind. The server openRefusal refuses such a directory as IN_PROGRESS, so the pre-check must find it too (R46C-02).
        // R73: attribute-read failures count as "looks like dimension storage" (fail-closed). Files.exists and
        // Files.isDirectory answered false for an unreadable path, so the client pre-check silently skipped the
        // dimension and the integrated server failed with a crash report instead of the recoverable screen.
        return existsOrUnreadable(directory.resolve("chunks.db.converting"))
                || existsOrUnreadable(directory.resolve("chunks.uncompressed.db.converting"));
    }

    /** R73: like {@code Files.isDirectory}, but an unreadable path counts as a directory (only absence is false). */
    private static boolean isDirectoryOrUnreadable(final Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class).isDirectory();
        } catch (final NoSuchFileException absent) {
            try {
                if (FileHelper.hasDanglingLinkEntry(path)) {
                    LOGGER.warn("{} exists as a dangling symbolic link; assuming it is a directory", path);

                    return true;
                }
            } catch (final UncheckedIOException unreadable) {
                LOGGER.warn("Could not inspect {} for a dangling symbolic link; assuming it is a directory", path, unreadable);

                return true;
            }

            return false;
        } catch (final IOException unreadable) {
            LOGGER.warn("Could not inspect {} while looking for dimension data; assuming it is a directory", path, unreadable);

            return true;
        }
    }

    /** R73: like {@code Files.exists}, but an unreadable path counts as existing (only absence is false). */
    private static boolean existsOrUnreadable(final Path path) {
        try {
            return FileHelper.existsStrict(path);
        } catch (final UncheckedIOException unreadable) {
            LOGGER.warn("Could not inspect {} while looking for dimension data; assuming it exists", path, unreadable);

            return true;
        }
    }

    /**
     * Whether this world already stores (or stored) its data in Cesium, in either compression format.
     * <p>
     * Used by the dedicated-server CLI guard so a flag that can not work on a Cesium world is refused before the
     * server starts instead of silently doing nothing.
     */
    public static boolean isCesiumWorld(final LevelStorageSource.LevelStorageAccess levelAccess) {
        try {
            for (final Path dimensionPath : allDimensionStoragePaths(levelAccess)) {
                if (FileHelper.existsStrict(dimensionPath.resolve(dbFileName("chunks")))
                        || FileHelper.existsStrict(dimensionPath.resolve(otherDbFileName("chunks")))) {
                    return true;
                }
            }

            final Path playerRoot = levelAccess.getLevelPath(LevelResource.PLAYER_DATA_DIR).getParent();

            return FileHelper.existsStrict(playerRoot.resolve(dbFileName("players")))
                    || FileHelper.existsStrict(playerRoot.resolve(otherDbFileName("players")));
        } catch (final UncheckedIOException unreadable) {
            // R73: attribute-read failures used to answer false ("not a Cesium world") because Files.exists
            // swallows them; fail closed like the other guards and assume the world does use Cesium.
            LOGGER.warn("Could not decide whether the world already uses Cesium; assuming it does", unreadable);

            return true;
        } catch (final Throwable undecidable) {
            LOGGER.warn("Could not decide whether the world already uses Cesium; assuming it does not", undecidable);

            return false;
        }
    }

    /**
     * Whether this directory looks like a dimension that has never been converted: it still holds vanilla
     * Anvil region files and it has no Cesium database in either compression format.
     */
    private static boolean isUnconvertedDimension(final Path dimensionPath) {
        if (Files.exists(dimensionPath.resolve(dbFileName("chunks")))
                || Files.exists(dimensionPath.resolve(otherDbFileName("chunks")))) {
            return false;
        }

        return hasVanillaAnvilData(dimensionPath, "chunks");
    }

    /**
     * The client-facing variant of {@link #normalOpenRefusal}: the same decision, phrased as a translatable
     * component so the refusal screen follows the player's game language.
     * <p>
     * It shares {@link #openRefusal} with the server guard instead of re-implementing the checks. Duplicating them
     * meant the client missed the "conversion was interrupted" and "database is empty" states, opened a world the
     * server refuses, and turned a recoverable refusal into a crash report on the integrated-server thread.
     */
    private static @Nullable Component refusalComponent(final Path dbBasePath, final String dbName) {
        final Refusal refusal = openRefusal(dbBasePath, dbName);

        if (refusal == null) {
            return null;
        }

        final Path dbFile = refusal.dbFile();

        return switch (refusal.kind()) {
            case IN_PROGRESS -> CesiumText.of("cesium.refusal.incomplete",
                    "%s 的转换没有完成（仍存在 .converting 标记）。现在打开会看到空世界或缺少数据的存档。请通过 Cesium 维护界面重新执行“Anvil → Cesium”继续转换，或在确认不需要数据后删除该数据库与标记文件。若刚才并非主动取消、而是任务失败，且重新转换仍失败，则这个数据库文件可能已损坏：请先删除损坏的数据库文件（保留 Anvil 源文件）后再试。",
                    dbFile.getFileName().toString());
            case EMPTY_LEFTOVER -> CesiumText.of("cesium.refusal.empty_leftover",
                    "%s 存在但没有任何已提交的记录，而原版 Anvil 数据仍在。这通常是上一次转换被中断留下的空库。请重新执行“Anvil → Cesium”继续转换（已有记录会保留），或先删除这个空数据库。",
                    dbFile.getFileName().toString());
            case INVALID_DATABASE -> CesiumText.of("cesium.refusal.invalid_database",
                    "%s 不是可用的 Cesium 数据库文件（可能是悬空符号链接、目录或其他非普通文件）。现在打开会失败，或沿链接在目标位置新建空数据库。请恢复符号链接的目标，或在备份世界后移动/删除该条目再重试。",
                    dbFile.getFileName().toString());
            case MISMATCH -> CesiumText.of("cesium.refusal.mismatch",
                    "发现 %s，但当前配置选择的是 %s。拒绝创建空世界：请在 cesium.json 中恢复 disable_compression 设置，或通过 Cesium 维护界面重新导入该世界（转换会按配置写入对应格式）。",
                    refusal.otherFile().getFileName().toString(), dbFile.getFileName().toString());
            case ANVIL_UNCONVERTED -> CesiumText.of("cesium.refusal.anvil_format",
                    "位于 %s 的世界仍是原版 Anvil 格式（它的 Cesium 数据库还不存在）。现在打开会从空数据库开始，已有的数据将不可见。请先转换：世界列表 → 编辑 → Cesium 维护 → “Anvil → Cesium”；或在服务端启动参数加 --cesiumConvertTo cesium。",
                    dbBasePath.toString());
        };
    }

    /**
     * Whether any part of the world is still unconverted vanilla Anvil data - exactly the situation
     * {@link #normalOpenRefusal} refuses for, phrased as a question so callers can act on it (the dedicated
     * server's {@code auto_convert} runs the conversion instead of refusing).
     * <p>
     * A compression-format mismatch is deliberately NOT conversion-needing: that state means the config was
     * toggled or a wrong file is present, and "fixing" it automatically would mean re-importing or destroying
     * one of the two databases. The open guard keeps refusing that with its own message.
     *
     * @param playerRoot     the world's player directory ({@code players/})
     * @param dimensionPaths the storage directories of every dimension ({@code dimensions/<ns>/<path>/})
     * @return {@code true} when at least one database is missing while its vanilla Anvil counterpart still holds data
     */
    public static boolean worldNeedsConversion(final @NotNull Path playerRoot, final @NotNull List<Path> dimensionPaths) {
        if (needsFreshDatabase(playerRoot, "players")) {
            return true;
        }

        for (final Path dimensionPath : dimensionPaths) {
            if (needsFreshDatabase(dimensionPath, "chunks")) {
                return true;
            }
        }

        return false;
    }

    private static boolean needsFreshDatabase(final Path dbBasePath, final String dbName) {
        // R72: one decision for "does this database still need converting" - exactly the states the open guard
        // refuses because the data is not (completely) in Cesium yet: an interrupted conversion, an empty
        // leftover, and vanilla Anvil data without any database. A database the guard accepts is complete, also
        // when it is empty because every record was skipped or because it is the player database of a converted
        // world. Deciding differently re-ran the whole Anvil -> Cesium conversion at EVERY server start of such a
        // world (re-reading the entire Anvil snapshot each time). A compression-format mismatch is still not
        // conversion-needing: the open guard refuses it with its own message, and "fixing" it automatically
        // would mean re-importing or destroying one of the two databases.
        final Refusal refusal = openRefusal(dbBasePath, dbName);

        return refusal != null && refusal.kind() != RefusalKind.MISMATCH
                && refusal.kind() != RefusalKind.INVALID_DATABASE;
    }

    /**
     * Whether an Anvil -&gt; Cesium run must leave the records of this database alone (R72).
     * <p>
     * True when the database file exists without an incomplete-conversion marker and holds committed records
     * (or there is no vanilla data left next to it to import from). Such a database is what the world has been
     * running on since its conversion finished: a record that is missing from it now was removed in game - an
     * entity or POI record is deleted when its chunk section empties - and not "never converted". The old
     * FILL_MISSING re-run imported those records again from the Anvil snapshot, so deleted mobs and items came
     * back on every re-run. Only the records of the skipped-record manifest are retried for such a database.
     * <p>
     * An empty database next to vanilla data is the interrupted or fully skipped case: nothing could have been
     * removed from it in game, so it is not "finished" and is completed by a full FILL_MISSING run. A database
     * that cannot be inspected is not "finished" either, so the conversion opens it and reports the real error.
     */
    public static boolean isFinishedConversion(final @NotNull Path dbBasePath, final @NotNull String dbName) {
        final Path dbFile = dbBasePath.resolve(dbFileName(dbName));

        final boolean inProgressMarker = FileHelper.existsStrict(conversionMarker(dbFile));

        if (inProgressMarker) {
            if (!hasCompletedConversionMarker(dbFile)) {
                return false;
            }

            // R77: both markers present means the conversion finished and crashed while clearing .converting
            // (see openRefusal); drop the stale marker and treat the database as finished.
            clearStaleInProgressMarker(dbFile);
        }

        if (!FileHelper.existsStrict(dbFile)) {
            return false;
        }

        // R80: a dangling link, directory or zero-length file is not a finished database even when no vanilla
        // data remains; reporting it finished made conversion skip an unusable database and report success.
        if (!databaseFileIsRegularNonEmpty(dbFile)) {
            return false;
        }

        if (!hasVanillaAnvilData(dbBasePath, dbName)) {
            return true;
        }

        final RecordState state = committedRecordsState(dbFile);

        if (state == RecordState.PRESENT) {
            return true;
        }

        // R76: an empty database is finished when its conversion wrote the completion marker (for example all
        // records were later removed in game). Older worlds without the marker keep the conservative false.
        return state == RecordState.EMPTY && hasCompletedConversionMarker(dbFile);
    }

    /**
     * Whether a Cesium -&gt; Anvil export may skip this database entirely (R72/R73): there is no database in
     * either compression format, no conversion marker and nothing on the vanilla side worth exporting either.
     * <p>
     * A dimension that is registered but was never generated (a new datapack or mod dimension before the first
     * start) or whose folder was removed holds nothing on both sides. Opening it as a conversion source used to
     * fail the whole export ("There is no Cesium database at ..."), although there was nothing to export.
     * Vanilla data without a database is NOT "nothing to export": it is an unconverted unit whose export would
     * delete that data, so it keeps failing closed. R73: a leftover {@code .skipped} manifest next to a missing
     * database does not make the unit exportable (the records it protects live in the Anvil files, if anywhere),
     * and for dimensions "vanilla data" means allocated chunks ({@link #hasVanillaChunkRecords}), not empty
     * {@code .mca} shells - both used to abort an export of a world that held nothing to export there.
     */
    public static boolean hasNothingToExport(final @NotNull Path dbBasePath, final @NotNull String dbName) {
        for (final String name : new String[]{dbFileName(dbName), otherDbFileName(dbName)}) {
            final Path base = dbBasePath.resolve(name);

            // R74: only database files make a unit exportable here. A .converting marker of the OTHER compression
            // format (a conversion interrupted before any database was created, followed by a config switch) used
            // to make the configured-format marker check in the export guard miss and the source open fail with a
            // misleading counting error. The guard checks the configured format's own marker up front; a marker
            // alone is nothing to export.
            if (FileHelper.existsStrict(base)) {
                return false;
            }
        }

        if ("chunks".equals(dbName)) {
            return !hasVanillaChunkRecords(dbBasePath);
        }

        return !hasVanillaAnvilData(dbBasePath, dbName);
    }

    /**
     * Whether vanilla data still exists next to a database that is about to be created fresh: chunk databases
     * look for a non-empty Anvil {@code region} directory, the player database for vanilla {@code players/data}
     * files. Used by the normal-open guard so an unconverted world is refused instead of silently starting empty.
     */
    private static boolean hasVanillaAnvilData(final Path dbBasePath, final String dbName) {
        // Every sub-store can hold vanilla data on its own: a dimension can have entities/ or poi/ region files
        // while region/ is absent or empty, and a player can have statistics/advancements JSON without a
        // data/<uuid>.dat. Looking only at region/*.mca or data/*.dat let the normal-open guard treat such a
        // world as fresh and create an empty Cesium database that hides the remaining vanilla records.
        if ("chunks".equals(dbName)) {
            return hasFileWithExtension(dbBasePath.resolve("region"), ".mca")
                    || hasFileWithExtension(dbBasePath.resolve("poi"), ".mca")
                    || hasFileWithExtension(dbBasePath.resolve("entities"), ".mca");
        }

        return hasFileWithExtension(dbBasePath.resolve("data"), ".dat")
                || hasFileWithExtension(dbBasePath.resolve("stats"), ".json")
                || hasFileWithExtension(dbBasePath.resolve("advancements"), ".json");
    }

    private static boolean hasFileWithExtension(final Path directory, final String extension) {
        final BasicFileAttributes attributes;

        try {
            attributes = Files.readAttributes(directory, BasicFileAttributes.class);
        } catch (final NoSuchFileException absent) {
            try {
                if (FileHelper.hasDanglingLinkEntry(directory)) {
                    LOGGER.warn("{} exists as a dangling symbolic link; assuming it may contain vanilla data", directory);

                    return true;
                }
            } catch (final UncheckedIOException unreadable) {
                LOGGER.warn("Could not inspect {} for a dangling symbolic link; assuming it may contain vanilla data",
                        directory, unreadable);

                return true;
            }

            return false;
        } catch (final IOException unreadable) {
            // An existing but unreadable vanilla-data directory must not be mistaken for a fresh world: creating
            // an empty Cesium database there hides all real Anvil data. Assume vanilla data may exist so the open
            // guard refuses (or auto_convert attempts a conversion, which will fail without pretending success).
            LOGGER.warn("Could not inspect {} for vanilla data; assuming it may contain vanilla data so the world is "
                    + "not opened as a fresh database", directory, unreadable);

            return true;
        }

        if (!attributes.isDirectory()) {
            return false;
        }

        try (final var files = Files.list(directory)) {
            return files.anyMatch(file -> file.getFileName().toString().endsWith(extension));
        } catch (final IOException | UncheckedIOException | DirectoryIteratorException e) {
            LOGGER.warn("Could not list {} for vanilla data; assuming it may contain vanilla data so the world is "
                    + "not opened as a fresh database", directory, e);

            return true;
        }
    }

    /**
     * Whether the region, POI or entity folder of a dimension holds at least one allocated chunk (R72). The
     * existence of {@code .mca} files alone says nothing: vanilla creates an empty file for every region it
     * clears a chunk in, and chunk-deleting tools leave zeroed files behind.
     * <p>
     * Only read when the database next to these files is empty - the rare state that has to be classified. A
     * header that cannot be read counts as data, which keeps the EMPTY_LEFTOVER refusal on the safe side.
     */
    private static boolean hasVanillaChunkRecords(final Path dbBasePath) {
        for (final String directoryName : new String[]{"region", "poi", "entities"}) {
            final Path directory = dbBasePath.resolve(directoryName);

            try (final var files = Files.list(directory)) {
                for (final Path file : files.filter(file -> file.getFileName().toString().endsWith(".mca")).toList()) {
                    if (regionFileHoldsChunks(file)) {
                        return true;
                    }
                }
            } catch (final NoSuchFileException absent) {
                try {
                    if (FileHelper.hasDanglingLinkEntry(directory)) {
                        LOGGER.warn("{} exists as a dangling symbolic link; assuming it holds allocated chunks", directory);

                        return true;
                    }
                } catch (final UncheckedIOException unreadable) {
                    LOGGER.warn("Could not inspect {} for a dangling symbolic link; assuming it holds data", directory, unreadable);

                    return true;
                }

                continue;
            } catch (final IOException | UncheckedIOException | DirectoryIteratorException unreadable) {
                LOGGER.warn("Could not inspect {} for allocated chunks; assuming it holds data", directory, unreadable);

                return true;
            }
        }

        return false;
    }

    /** Reads the 4096-byte offset table of a region file: any non-zero entry is an allocated chunk. */
    private static boolean regionFileHoldsChunks(final Path file) {
        try {
            if (Files.size(file) == 0L) {
                return false;
            }

            final byte[] header = new byte[4096];

            try (final FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                final ByteBuffer buffer = ByteBuffer.wrap(header);

                while (buffer.hasRemaining() && channel.read(buffer) > 0) {
                    // Keep reading; a truncated header leaves the missing tail zeroed.
                }
            }

            for (final byte entry : header) {
                if (entry != 0) {
                    return true;
                }
            }

            return false;
        } catch (final IOException unreadable) {
            LOGGER.warn("Could not read the header of {}; assuming it holds data", file, unreadable);

            return true;
        }
    }

    private static Object openLock(final Path dbFile) {
        return OPEN_LOCKS[Math.floorMod(dbFile.hashCode(), OPEN_LOCK_COUNT)];
    }

    /**
     * Whether any live database belongs to the given world. Called by the maintenance guard while it holds its
     * lock, so a task cannot start on top of an open world.
     * <p>
     * {@code worldRoot} is normalized before the comparison. {@code LevelResource.ROOT}'s id is the literal
     * {@code "."}, so {@code getLevelPath(ROOT)} yields {@code "<world>/."}; {@code Path.startsWith} compares
     * path elements, so that root would match no database path at all and this method would answer "nothing is
     * open" forever - turning the whole guard into a no-op while a server writes to the same file.
     */
    public static boolean isAnyDatabaseOpenUnder(final Path worldRoot) {
        if (worldRoot == null) {
            return false;
        }

        final Path root = MaintenanceGuard.canonical(worldRoot);

        for (final Map.Entry<Path, LMDBInstance> entry : OPEN_DATABASES.entrySet()) {
            final LMDBInstance instance = entry.getValue();

            // A half-closed instance (teardown claimed, final commit / env.close still running, or teardown
            // failed) still owns the file: its native environment may still be mapped and committing. Treat it as
            // open until teardownComplete() proves the mapping is gone; otherwise a maintenance task could open a
            // second MDB_NOLOCK environment on the same file while the first one is still flushing.
            if (!instance.teardownComplete() && MaintenanceGuard.canonical(entry.getKey()).startsWith(root)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Waits for an in-progress teardown to finish, without holding any lock.
     *
     * @return {@code true} when the teardown completed, {@code false} when it will not finish (final commit
     *         already failed, no progress for {@link #CLOSE_WAIT_MILLIS}, or {@code deadline} reached)
     */
    private static boolean waitForTeardown(final LMDBInstance existing, final Path dbFile, final long deadline) {
        final long start = System.currentTimeMillis();
        boolean warned = false;

        // The soft deadline is not a give-up point. A close whose final commit is flushing a large world on a
        // slow disk can easily outlast it, and declaring "did not shut down cleanly" then locks the world out
        // until the game is restarted - for a teardown that was in fact still progressing. So: keep waiting as
        // long as new commit attempts keep starting (the heartbeat advances at the START of each attempt, so a
        // single long commit is covered too), and give up only after CLOSE_WAIT_MILLIS with no heartbeat at all,
        // or when the absolute ceiling is reached.
        long lastHeartbeat = existing.commitHeartbeat();
        long lastProgress = System.currentTimeMillis();

        while (!existing.teardownComplete()) {
            final long now = System.currentTimeMillis();

            if (existing.closeFlushFailed()) {
                // The final commit already failed; waiting longer can not help.
                return false;
            }

            // The absolute ceiling is checked UNCONDITIONALLY, before the progress branch. It used to sit in the
            // `else if`, so a teardown that kept retrying commits (the MapFull growth loop can run 64 rounds of
            // setMapSize, each of which can block for a long time on a big map) reported progress forever and the
            // "3 minute ceiling" never fired.
            if (now > deadline) {
                LOGGER.warn("The teardown of {} is still running after {} ms; giving up on waiting for it",
                        dbFile.getFileName(), now - start);

                return false;
            }

            final long heartbeat = existing.commitHeartbeat();

            if (heartbeat != lastHeartbeat) {
                // A new commit attempt started - the teardown is alive, even if one commit takes a long time.
                lastHeartbeat = heartbeat;
                lastProgress = now;

                if (!warned) {
                    LOGGER.info("Still committing {} while closing the LMDB environment; waiting", dbFile.getFileName());
                }
            } else if (existing.nativeStepStartMillis() != 0L) {
                // A native step (commit attempt body, map grow, lock wait, env.close) is currently executing.
                // The commit heartbeat only advances BEFORE txn.commit(), so one slow commit on a big disk
                // must not trip the 15 s soft-stall window; only the absolute deadline (180 s) bounds it.
                lastProgress = now;
            } else if (now - lastProgress > CLOSE_WAIT_MILLIS) {
                // No progress for the whole window: this teardown is genuinely stuck.
                LOGGER.warn("The final commit of {} made no progress for {} ms; giving up on waiting for it",
                        dbFile.getFileName(), now - lastProgress);

                return false;
            }

            if (!warned && (now - start) > 1000L) {
                warned = true;
                LOGGER.warn("Waiting for the final commit of {} before reopening it", dbFile.getFileName());
            }

            try {
                Thread.sleep(10L);
            } catch (final InterruptedException i) {
                Thread.currentThread()
                        .interrupt();

                return existing.teardownComplete();
            }
        }

        return true;
    }

    public static CesiumConfig config() {
        if (cesiumConfig == null) {
            throw new RuntimeException("Config is not yet available, did you do something silly?");
        }

        return cesiumConfig;
    }

    public static String dbFileName(final String baseName) {
        return baseName + (config().isUncompressed() ? ".uncompressed.db" : ".db");
    }

    /**
     * Marks a Cesium conversion target as "in progress". The file is removed only after that database has been
     * copied and committed successfully; a conversion that dies (kill, power loss, cancel before the last unit)
     * therefore leaves a marker behind and every later open refuses instead of starting on a partial world.
     * <p>
     * The marker sits next to the database file so a per-dimension failure only blocks that dimension, and the
     * auto-convert path can resume the same conversion (FILL_MISSING) after the user fixes the problem.
     */
    public static void markConversionStarted(final @NotNull Path dbFile) {
        // R79: a conversion must not start (and erase the previous .converted/.skipped proof) on a conversion
        // target that cannot be opened because it is a dangling link; the target will still fail later, and
        // losing the marker made the next run re-import records deleted in game from the stale Anvil snapshot.
        refuseDanglingDatabasePath(dbFile, "start a conversion that could not open its target");
        // R77: the earlier conversion-finished marker is cleared only AFTER the protective .converting marker is
        // durable (see the second try block below). Deleting it first meant a failed marker write erased the
        // proof of a finished empty database. Retries of a finished database (finishedBefore) never call
        // markConversionStarted, so they keep their proof.
        final Path finishedMarker = conversionFinishedMarker(dbFile);
        final Path marker = conversionMarker(dbFile);
        final boolean markerExistedBefore = FileHelper.existsStrict(marker);

        try {
            // The dimension directory may not exist yet: a datapack dimension that has never been generated has
            // no folder at all, and the conversion itself creates it only when the target database is opened.
            // Writing the marker used to fail with NoSuchFileException there and abort the whole conversion, so
            // create the directory first - the marker has to exist before anything is written.
            final Path parent = marker.getParent();

            if (parent != null) {
                Files.createDirectories(parent);
            }

            // The marker is the only proof that a target database is a partial conversion. LMDB commits are
            // fsync-durable, so the marker must reach stable storage before the first commit too: a plain write
            // can still sit in the OS cache when the process is killed or the machine loses power, which would
            // leave committed-but-incomplete records looking like a finished conversion.
            final byte[] payload = "conversion in progress\n".getBytes(StandardCharsets.UTF_8);

            try (final FileChannel channel = FileChannel.open(marker,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                final ByteBuffer buffer = ByteBuffer.wrap(payload);

                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }

                channel.force(true);
            }

            if (parent != null) {
                // Best effort directory-entry durability (POSIX); Windows cannot open a directory channel.
                try (final FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ)) {
                    directory.force(true);
                } catch (final IOException | RuntimeException ignored) {
                    // The file contents themselves are already forced; a leftover marker is fail-safe anyway.
                    // Some filesystems throw NonWritableChannelException (a RuntimeException) for force(true) on a
                    // read-only channel, which must not abort a conversion whose marker is already durable.
                }
            }
        } catch (final IOException failure) {
            // The marker may already exist as a zero-length file when write/force failed. If this attempt created
            // it, leaving it behind would lock the world as IN_PROGRESS even though the target was never opened;
            // remove only a freshly created marker, never a pre-existing conversion marker.
            if (!markerExistedBefore) {
                try {
                    Files.deleteIfExists(marker);
                } catch (final IOException cleanupFailure) {
                    try {
                        failure.addSuppressed(cleanupFailure);
                    } catch (final Throwable ignored) {
                        // Reporting the original marker failure must never fail on bookkeeping.
                    }
                }
            }

            throw new RuntimeException("Could not create the conversion marker " + marker
                    + "; refusing to convert without it (the open guard could not prove the result is complete)",
                    failure);
        }

        try {
            // R77: invalidate the earlier conversion-finished marker only now that the new in-progress marker is
            // durable. If clearing it fails, remove a marker this attempt created again so the previous state
            // (the finished proof) stays untouched.
            if (Files.deleteIfExists(finishedMarker)) {
                forceParentDirectory(finishedMarker);
            }
        } catch (final IOException failure) {
            if (!markerExistedBefore) {
                try {
                    Files.deleteIfExists(marker);
                } catch (final IOException cleanupFailure) {
                    try {
                        failure.addSuppressed(cleanupFailure);
                    } catch (final Throwable ignored) {
                        // Reporting the original marker failure must never fail on bookkeeping.
                    }
                }
            }

            throw new RuntimeException("Could not clear the previous conversion-finished marker " + finishedMarker
                    + "; refusing to convert without a clean state", failure);
        }
    }

    /**
     * Removes the marker created by {@link #markConversionStarted(Path)} after a successful conversion.
     * <p>
     * A cancelled conversion must NOT call this: it leaves the database partially filled, which is exactly the
     * state the marker exists to flag. The caller therefore only reports success for phases that ran to
     * completion; see {@code DatabaseConvert}.
     */
    public static void markConversionFinished(final @NotNull Path dbFile) {
        final Path marker = conversionMarker(dbFile);
        final Path finishedMarker = conversionFinishedMarker(dbFile);

        try {
            // R76: persist the completion proof before removing the protective marker. A finished conversion
            // whose records are later all deleted in game leaves an EMPTY Cesium database next to the preserved
            // Anvil snapshot; without this marker the open guard refused it as EMPTY_LEFTOVER and the advised
            // re-conversion ran a full FILL_MISSING that re-imported everything deleted in game. The marker is
            // only written here and removed by markConversionStarted, so an interrupted conversion cannot carry it.
            final byte[] payload = "conversion finished\n".getBytes(StandardCharsets.UTF_8);

            try (final FileChannel channel = FileChannel.open(finishedMarker,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                final ByteBuffer buffer = ByteBuffer.wrap(payload);

                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }

                channel.force(true);
            }

            // Make the completion proof durable before the protective marker disappears (fail-safe order).
            forceParentDirectory(finishedMarker);

            if (Files.deleteIfExists(marker)) {
                // R75: make the removal itself durable (best-effort directory fsync, like markConversionStarted
                // and the other atomic replacements). Without it a power loss right after a completed conversion
                // can bring the marker back: the world is then refused as IN_PROGRESS and the next resume takes
                // the full FILL_MISSING path, re-importing records deleted in game from the stale Anvil snapshot.
                forceParentDirectory(marker);
            }
        } catch (final IOException failure) {
            // The database writes did finish, but the conversion as a whole is not complete while its protective
            // marker remains. Reporting success here made the GUI/CLI claim that a still-refused world was ready.
            throw new IllegalStateException("Could not mark the conversion as finished for " + dbFile
                    + " after the data was converted. The world remains protected and will not open until its "
                    + ".converting marker is removed; run the conversion again after fixing the filesystem problem.", failure);
        }
    }

    private static Path conversionMarker(final Path dbFile) {
        return dbFile.resolveSibling(dbFile.getFileName() + ".converting");
    }

    private static Path conversionFinishedMarker(final Path dbFile) {
        return dbFile.resolveSibling(dbFile.getFileName() + ".converted");
    }

    /**
     * R76: whether the database carries the completion marker written by {@link #markConversionFinished} and is a
     * non-empty LMDB file. Zero-length databases stay on the conservative EMPTY_LEFTOVER path (R73) so a truncated
     * file can never be excused by a leftover marker.
     */
    private static boolean hasCompletedConversionMarker(final Path dbFile) {
        final Path finishedMarker = conversionFinishedMarker(dbFile);
        final BasicFileAttributes markerAttributes;

        try {
            markerAttributes = Files.readAttributes(finishedMarker, BasicFileAttributes.class);
        } catch (final NoSuchFileException absent) {
            return false;
        } catch (final IOException unreadable) {
            LOGGER.warn("Could not inspect {} while checking the conversion-finished marker; keeping the conservative "
                    + "empty-database refusal", finishedMarker, unreadable);

            return false;
        }

        // R77: only a regular non-empty marker proves a completed conversion; a directory, a zero-length file or
        // a dangling link (which the following lookup rejects as absent) is not proof.
        if (!markerAttributes.isRegularFile() || markerAttributes.size() == 0L) {
            return false;
        }

        // R78: a regular file with committed bytes is required; a directory or other non-regular entry next to
        // the marker must not be excused by it.
        return databaseFileIsRegularNonEmpty(dbFile);
    }

    /** R77: whether opening this path would create a brand-new LMDB environment (absent or zero-length file). */
    private static boolean databaseFileMissingOrEmpty(final @NotNull Path dbFile) {
        final BasicFileAttributes attributes;

        try {
            attributes = Files.readAttributes(dbFile, BasicFileAttributes.class);
        } catch (final NoSuchFileException absent) {
            // R78: a dangling link is an existing entry that failed to resolve, not an absent database;
            // reporting it missing made openDBLocked delete the valid conversion metadata next to it.
            try {
                return !FileHelper.hasDanglingLinkEntry(dbFile);
            } catch (final UncheckedIOException unreadable) {
                return false;
            }
        } catch (final IOException unreadable) {
            return false;
        }

        // R79: only a real zero-length regular file will be initialized as a fresh LMDB environment. Other
        // existing entries (a directory, junction or special file) make the open fail; reporting them "empty"
        // made openDBLocked delete their conversion metadata before that failure.
        return attributes.isRegularFile() && attributes.size() == 0L;
    }

    /**
     * R79: whether dbFile cannot be resolved because it is, or lies behind, a dangling symbolic link/junction.
     * A dangling link is an existing entry whose target is missing: LMDB would otherwise treat the path as a
     * brand-new file and (where the target's parent exists) initialize the target through the link, leaving
     * stale conversion metadata next to the link to be inherited by the new empty database. Attribute
     * inspection failures that are not a plain NoSuchFile are left to the subsequent open to report.
     */
    private static boolean databasePathIsDangling(final @NotNull Path dbFile) {
        try {
            Files.readAttributes(dbFile, BasicFileAttributes.class);

            return false;
        } catch (final NoSuchFileException absent) {
            try {
                return FileHelper.hasDanglingLinkEntry(dbFile);
            } catch (final UncheckedIOException unreadable) {
                // Fail closed: an unresolvable entry that cannot even be inspected must not be initialized.
                return true;
            }
        } catch (final IOException unreadable) {
            return false;
        }
    }

    /** R80: whether dbFile exists but is not a regular file (directory, special entry or link to one). */
    private static boolean databasePathIsNonRegular(final @NotNull Path dbFile) {
        try {
            return !Files.readAttributes(dbFile, BasicFileAttributes.class).isRegularFile();
        } catch (final NoSuchFileException absent) {
            return false;
        } catch (final IOException unreadable) {
            return false;
        }
    }

    /** R79: fail closed before opening or starting a conversion through a dangling database link. */
    private static void refuseDanglingDatabasePath(final @NotNull Path dbFile, final @NotNull String action) {
        if (databasePathIsDangling(dbFile)) {
            throw new IllegalStateException("The Cesium database path " + dbFile
                    + " is a dangling symbolic link or lies behind one; refusing to " + action
                    + ". Restore the link target or remove the link first.");
        }
    }

    /**
     * R78: whether dbFile is a real, regular, non-empty database file. Zero-length files, directories and
     * dangling symbolic links are not: opening them creates a brand-new LMDB environment, so conversion
     * metadata belonging to a previous database must never excuse such a path as a completed conversion.
     */
    private static boolean databaseFileIsRegularNonEmpty(final @NotNull Path dbFile) {
        try {
            final BasicFileAttributes attributes = Files.readAttributes(dbFile, BasicFileAttributes.class);

            return attributes.isRegularFile() && attributes.size() > 0L;
        } catch (final NoSuchFileException absent) {
            return false;
        } catch (final IOException unreadable) {
            LOGGER.warn("Could not inspect {} while checking whether the database holds data; keeping the "
                    + "conservative empty-database refusal", dbFile, unreadable);

            return false;
        }
    }

    /**
     * R77/R80: drop stale .converted/.skipped metadata that belonged to a database file that no longer exists.
     * For a conversion target the .skipped manifest is preserved ({@code preserveSkippedManifest}) so a failed
     * run keeps protecting unreadable Anvil records.
     */
    private static void clearStaleConversionMetadata(final @NotNull Path dbFile, final boolean preserveSkippedManifest) {
        final Path finishedMarker = conversionFinishedMarker(dbFile);
        final Path manifest = dbFile.resolveSibling(dbFile.getFileName() + ".skipped");

        try {
            boolean removed = Files.deleteIfExists(finishedMarker);

            if (!preserveSkippedManifest) {
                removed |= Files.deleteIfExists(manifest);
            }

            if (removed) {
                forceParentDirectory(finishedMarker);
            }
        } catch (final IOException failure) {
            throw new RuntimeException("Could not clear stale conversion metadata next to the new database " + dbFile
                    + "; refusing to create it with inherited markers", failure);
        }
    }

    /** R77: remove the stale in-progress marker of a conversion that already wrote its finished marker. */
    private static void clearStaleInProgressMarker(final @NotNull Path dbFile) {
        final Path marker = conversionMarker(dbFile);

        try {
            if (Files.deleteIfExists(marker)) {
                forceParentDirectory(marker);
            }
        } catch (final IOException failure) {
            LOGGER.warn("Could not remove the stale in-progress marker {} of a finished conversion", marker, failure);
        }
    }

    /** Best-effort directory-entry durability (POSIX); Windows cannot open a directory channel. */
    private static void forceParentDirectory(final @NotNull Path file) {
        final Path parent = file.getParent();

        if (parent == null) {
            return;
        }

        try (final FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ)) {
            directory.force(true);
        } catch (final IOException | RuntimeException ignored) {
            // The file contents themselves are already forced.
        }
    }

    /**
     * Whether {@code dbFile} contains no committed record. Used by the normal-open guard against older worlds
     * that have no conversion marker yet: a killed first conversion can leave a valid but completely empty LMDB
     * file behind, and "the file exists" alone used to make that world look converted.
     * <p>
     * Read-only and harmless on an in-use database, but this must not be the primary way to verify a
     * conversion; use {@link #markConversionStarted(Path)} for that. This answers {@code false} (treat as having
     * data / non-empty) on any inspection failure so a damaged-but-populated database can not be mistaken for
     * empty and refused as an interrupted conversion.
     */
    private static boolean databaseHasNoCommittedRecord(final Path dbFile) {
        return committedRecordsState(dbFile) == RecordState.EMPTY;
    }

    /** Outcome of inspecting a database file for committed records; see {@link #committedRecordsState}. */
    private enum RecordState {
        EMPTY,
        PRESENT,
        UNREADABLE
    }

    /**
     * Inspects {@code dbFile} read-only: {@link RecordState#EMPTY} when no named sub-database holds a record (or
     * the file is zero bytes long, R73: it holds no record and the read-only open would fail on it),
     * {@link RecordState#PRESENT} when one does, {@link RecordState#UNREADABLE} when the file could not be
     * inspected at all. The open guard treats UNREADABLE as "not empty", so a damaged-but-populated database is
     * never refused as an interrupted conversion; the conversion task uses it (R72) to tell a finished
     * conversion from a file it must open and report.
     */
    private static RecordState committedRecordsState(final Path dbFile) {
        // R73: a zero-length file is not a valid LMDB environment. The read-only inspection below fails on it
        // and reported UNREADABLE ("has data"), so the open guard accepted a world whose database file was empty
        // while LMDBInstance treats the same zero-size file as a fresh database it initializes. The Anvil data
        // next to it was then hidden behind a brand-new empty Cesium database. An empty file holds no record.
        try {
            if (Files.size(dbFile) == 0L) {
                return RecordState.EMPTY;
            }
        } catch (final NoSuchFileException absent) {
            return RecordState.EMPTY;
        } catch (final IOException unreadable) {
            LOGGER.debug("Could not measure {} while checking for committed data; assuming it is not empty", dbFile, unreadable);

            return RecordState.UNREADABLE;
        }

        Env<byte[]> env = null;

        try {
            env = Env.create(ByteArrayProxy.PROXY_BA)
                    .setMaxDbs(1)
                    .open(dbFile.toFile(), EnvFlags.MDB_NOLOCK, EnvFlags.MDB_NOSUBDIR, EnvFlags.MDB_RDONLY_ENV);

            final var names = env.getDbiNames();

            if (names.isEmpty()) {
                return RecordState.EMPTY;
            }

            for (final byte[] name : names) {
                Txn<byte[]> txn = null;
                Dbi<byte[]> dbi = null;

                try {
                    dbi = env.openDbi(name);
                    txn = env.txnRead();

                    if (dbi.stat(txn).entries > 0) {
                        return RecordState.PRESENT;
                    }
                } finally {
                    if (txn != null) {
                        txn.abort();
                    }

                    if (dbi != null) {
                        dbi.close();
                    }
                }
            }

            return RecordState.EMPTY;
        } catch (final Throwable unreadable) {
            LOGGER.debug("Could not inspect {} for committed data; assuming it is not empty", dbFile, unreadable);

            return RecordState.UNREADABLE;
        } finally {
            if (env != null) {
                try {
                    env.close();
                } catch (final Throwable closeFailure) {
                    // Unlike LMDBInstance.close() this inspection env has no retry/teardown tracking. Continuing
                    // after env.close() failed leaves the file memory-mapped on Windows, so the subsequent real
                    // open fails with ERROR_USER_MAPPED_FILE; surface a clear refusal/retry message instead.
                    LOGGER.error("Could not close the read-only inspection environment of {}; its file may stay mapped",
                            dbFile, closeFailure);
                    throw new IllegalStateException("Could not close the read-only inspection of " + dbFile
                            + " after checking whether it is empty; refusing to open it while its mapping may still be active. "
                            + "Restart the game/server and try again.", closeFailure);
                }
            }
        }
    }

    /**
     * Whether this world root already contains a Cesium chunk database, i.e. the world really was converted.
     * <p>
     * Used to decide that a missing or empty <em>player</em> database is not an interrupted conversion: the
     * conversion clearly ran, it just had no player record to carry over. Without this, a single unreadable
     * {@code .dat} (which a conversion skips) left the world permanently unopenable.
     */
    public static boolean worldHasCesiumData(final @Nullable Path worldRoot) {
        if (worldRoot == null) {
            return false;
        }

        final Path dimensions = worldRoot.resolve("dimensions");
        final BasicFileAttributes attributes;

        try {
            attributes = Files.readAttributes(dimensions, BasicFileAttributes.class);
        } catch (final NoSuchFileException absent) {
            try {
                if (FileHelper.hasDanglingLinkEntry(dimensions)) {
                    LOGGER.warn("{} exists as a dangling symbolic link; assuming the world was converted", dimensions);

                    return true;
                }
            } catch (final UncheckedIOException unreadable) {
                LOGGER.warn("Could not inspect {} for a dangling symbolic link; assuming the world was converted",
                        dimensions, unreadable);

                return true;
            }

            return false;
        } catch (final IOException unreadable) {
            // Cannot inspect the dimensions folder: assume the world was converted so an empty player database
            // keeps its exemption and a stale .dat_old backup is never resurrected on an undecidable state.
            LOGGER.warn("Could not inspect {} for Cesium dimensions; assuming the world was converted", dimensions, unreadable);

            return true;
        }

        if (!attributes.isDirectory()) {
            return false;
        }

        // R75: follow symbolic links. Files.walk without FOLLOW_LINKS reads a symlinked dimensions root or
        // namespace/dimension directory with NOFOLLOW, yields only the link itself and never descends, so a
        // converted world whose dimension data lives behind a symlink looked unconverted to this check (an empty
        // players.db + leftover .dat files was refused as EMPTY_LEFTOVER; a stale .dat_old backup could be
        // accepted). A symlink loop raises FileSystemLoopException/UncheckedIOException, which the catch below
        // turns into "assume converted" - the conservative answer for both call sites.
        try (final var files = Files.walk(dimensions, MAX_DIMENSION_DEPTH, FileVisitOption.FOLLOW_LINKS)) {
            final boolean converted = files
                    .filter(FileHelper::isRegularFileStrict)
                    .anyMatch(file -> {
                        final String name = file.getFileName().toString();

                        if (!(name.equals(dbFileName("chunks")) || name.equals(otherDbFileName("chunks")))) {
                            return false;
                        }

                        // A database that still carries its incomplete-conversion marker is not proof of a
                        // completed conversion: treating it as one let an empty players.db bypass the
                        // EMPTY_LEFTOVER refusal while the chunk database was still half converted.
                        return !FileHelper.existsStrict(file.resolveSibling(name + ".converting"));
                    });

            if (converted) {
                return true;
            }
        } catch (final IOException | UncheckedIOException | DirectoryIteratorException unreadable) {
            LOGGER.warn("Could not look for dimension databases under {}; assuming the world was converted",
                    dimensions, unreadable);

            return true;
        }

        return false;
    }

    /**
     * Name of the same database in the other compression format. Used by the guards that must not silently
     * shadow an existing database of the other format.
     */
    public static String otherDbFileName(final String baseName) {
        return baseName + (config().isUncompressed() ? ".db" : ".uncompressed.db");
    }

    private static String formatMismatchMessage(final Path dbFile, final Path otherFile) {
        return "Found " + otherFile.getFileName() + " but the current config selects "
                + dbFile.getFileName() + ". Refusing to create an empty world: restore 'disable_compression' in "
                + "cesium.json, or re-import the world from the Cesium Maintenance screen (a conversion writes "
                + "the format selected in the config).";
    }
}
