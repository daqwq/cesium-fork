package de.yamayaki.cesium.maintenance.tasks;

import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.FileHelper;
import de.yamayaki.cesium.MCHelper;
import de.yamayaki.cesium.common.Throwables;
import de.yamayaki.cesium.maintenance.AbstractTask;
import de.yamayaki.cesium.maintenance.WorldInfo;
import de.yamayaki.cesium.maintenance.storage.IWorldStorage;
import de.yamayaki.cesium.maintenance.storage.IWorldStorage.IDimensionStorage;
import de.yamayaki.cesium.maintenance.storage.IWorldStorage.IPlayerStorage;
import de.yamayaki.cesium.maintenance.storage.impl.AnvilWorldStorage;
import de.yamayaki.cesium.maintenance.storage.impl.CesiumWorldStorage;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public class DatabaseConvert extends AbstractTask {
    /**
     * How many records are staged between {@code target.flush()} calls during a copy.
     * <p>
     * The batch used to be one flush per {@code taskCount} (CPU count) records, so a 1M-chunk world did
     * ~62,500 durable commits: an LMDB commit (fsync) per batch, or - when the target is Anvil - a
     * {@code RegionFileStorage.flush()} that calls {@code FileChannel.force(true)} on every cached region
     * file. On a spinning disk (fsync measured ~30 ms) that is ~4 ms/record for EITHER direction: 20,000
     * records took ~90 s, extrapolating to hours for a real 1M-chunk world (R50). Flushing every 16,384
     * records keeps the staged set small (tens of MB, freed by each commit) while cutting the number of
     * durable commits by ~1,000x. A kill loses at most the current batch, which FILL_MISSING / MIRROR
     * re-copies on the next run (the .converting marker still protects the target).
     */
    private static final int FLUSH_BATCH_RECORDS = 16_384;

    private final Task task;
    private final IWorldStorage.ConversionContext conversionContext = new IWorldStorage.ConversionContext();

    public DatabaseConvert(final Task task, final WorldInfo worldInfo) {
        super("Convert", worldInfo);
        this.task = task;

        if (task == Task.TO_CESIUM) {
            LOGGER.info("Anvil -> Cesium completes what is missing: an interrupted or empty database is filled from the "
                    + "Anvil files, a database whose conversion already finished is left untouched except for the "
                    + "records listed in its skipped-record manifest (records removed in game would otherwise come "
                    + "back from the stale Anvil snapshot). Delete a Cesium database file first if it should be "
                    + "re-imported from Anvil.");
        }

        this.start();
    }

    @Override
    protected void runOnPlayerData(final Path storagePath) {
        IWorldStorage.enterContext(this.conversionContext);

        try {
            this.runOnPlayerDataWithContext(storagePath);
        } finally {
            IWorldStorage.exitContext();
        }
    }

    private void runOnPlayerDataWithContext(final Path storagePath) {
        // The H1 guard runs first: it must see the whole world (every dimension plus the player
        // database) before a single record is copied or deleted.
        this.guardAgainstEmptyCesiumSource(this.dimensionPaths(), storagePath);

        final long skippedBefore = this.conversionContext.skippedRecords();
        final Path dbFile = storagePath.resolve(CesiumMod.dbFileName("players"));
        final Path markerFile = dbFile.resolveSibling(dbFile.getFileName() + ".converting");
        final boolean markerExistedBefore = FileHelper.existsStrict(markerFile);
        final boolean databaseExistedBefore = FileHelper.existsStrict(dbFile);

        // R72: the player side holds nothing on either side - not an export (the guard above skipped it too).
        if (this.task == Task.TO_ANVIL && CesiumMod.hasNothingToExport(storagePath, "players")) {
            LOGGER.info("Skipping the player data of {}: there is no Cesium database and no vanilla data to export", storagePath);

            return;
        }

        // R72: a database whose conversion already finished is not filled from the Anvil snapshot again; only
        // the records of its skipped-record manifest are retried (see skippedRecordsToRetry).
        final boolean finishedBefore = this.task == Task.TO_CESIUM && CesiumMod.isFinishedConversion(storagePath, "players");
        final Map<String, Set<Object>> retriedRecords = finishedBefore ? this.skippedRecordsToRetry(dbFile, "player data") : null;

        if (finishedBefore && retriedRecords == null) {
            // R76: do not reset the progress counters here. A trailing already-finished unit used to zero the
            // counts of everything processed earlier, so the final screen/CLI reported 0 / 0 for a run that had
            // copied records; an untouched task still reads 0 / 0 because copyAllElements sets them.
            return;
        }

        if (this.task == Task.TO_CESIUM && !finishedBefore) {
            // Created before opening the target database, so a kill before the first commit can not look like a
            // finished conversion on the next boot. markConversionFinished runs only after this phase closed.
            // R73: a retry of an already finished conversion writes no marker: the database is complete and must
            // stay openable even when the retry is cancelled or fails, and a leftover marker would make the next
            // run take the full FILL_MISSING path (re-importing records deleted in game from the stale snapshot).
            CesiumMod.markConversionStarted(dbFile);
        }

        IWorldStorage.clearSkippedByKind();
        this.prepareMirrorProtection(dbFile);
        IWorldStorage.setFillRestriction(finishedBefore ? retriedRecords : null);
        boolean completed = false;
        boolean completedCleanly = false;
        boolean targetOpened = false;
        RuntimeException phaseFailure = null;

        try (
                final IPlayerStorage _old = this.pStorage(storagePath, true);
                final IPlayerStorage _new = this.pStorage(storagePath, false)
        ) {
            targetOpened = true;
            completed = copyAllElements(_old, _new) && !this.failed();
        } catch (final Throwable t) {
            phaseFailure = new RuntimeException("Could not copy all player data.", t);
        } finally {
            Throwable cleanupFailure = null;
            // R73: a failure after the copy body returned (for example the final flush on close) sets
            // phaseFailure in the catch before this block runs; the manifest must then be merged (completed =
            // false) instead of being replaced as if the run had finished - it still protects the records that
            // were not committed.
            completedCleanly = completed && phaseFailure == null;

            // Only a phase that opened its target could have copied or skipped records. Skipping the manifest for
            // an early failure (M1 guard, target open error) keeps a damaged manifest or unwritable directory from
            // replacing the real failure and lets removeOrphanMarkerIfUnwritten clean the marker we just created.
            if (targetOpened) {
                try {
                    this.persistSkippedManifest(dbFile, completedCleanly);
                } catch (final Throwable t) {
                    cleanupFailure = t;
                }
            }

            try {
                removeOrphanMarkerIfUnwritten(markerFile, markerExistedBefore, targetOpened, databaseExistedBefore,
                        completedCleanly, dbFile);
            } catch (final Throwable t) {
                if (cleanupFailure == null) {
                    cleanupFailure = t;
                } else {
                    Throwables.addSuppressedQuietly(cleanupFailure, t);
                }
            }

            IWorldStorage.clearMirrorProtected();
            IWorldStorage.clearFillRestriction();
            IWorldStorage.clearSkippedByKind();
            this.reportSkippedRecords(skippedBefore, "player");

            if (cleanupFailure != null) {
                if (phaseFailure != null) {
                    Throwables.addSuppressedQuietly(phaseFailure, cleanupFailure);
                } else {
                    phaseFailure = cleanupFailure instanceof RuntimeException runtimeFailure
                            ? runtimeFailure
                            : new RuntimeException("Could not finish the player conversion phase cleanup.", cleanupFailure);
                }
            }
        }

        if (phaseFailure != null) {
            throw phaseFailure;
        }

        if (this.task == Task.TO_CESIUM && !finishedBefore) {
            this.finishConversion(dbFile, completedCleanly);
        }
    }

    /**
     * Reports a Cesium conversion phase as complete only when it really ran to the end.
     * <p>
     * A cancel stops {@code copyAllElements} by leaving its dispatch loop, without throwing. Removing the marker
     * there made a half-copied database look like a finished conversion - the exact failure the marker exists to
     * prevent. The marker therefore stays until a phase completes without a cancel or a failure.
     * <p>
     * R75: the decision is based on the {@code completedCleanly} snapshot of the phase (copy body returned and the
     * target close plus manifest cleanup did not fail). Re-reading {@link #cancelled()} here left the marker behind
     * when a Cancel arrived while the target database was being closed (its final commit) or while the manifest
     * was persisted: the database was complete and committed, yet every later open refused it as IN_PROGRESS and
     * resuming it took the full FILL_MISSING path instead of the manifest-only retry, re-importing records deleted
     * in game from the stale Anvil snapshot.
     */
    private void finishConversion(final Path dbFile, final boolean completedCleanly) {
        if (this.task != Task.TO_CESIUM) {
            return;
        }

        if (!completedCleanly || this.failed() || !this.running.get()) {
            return;
        }

        CesiumMod.markConversionFinished(dbFile);
    }

    private List<Path> dimensionPaths() {
        final List<Path> paths = new ArrayList<>(this.world().levels().length);

        for (final WorldInfo.DimensionInfo dimension : this.world().levels()) {
            paths.add(dimension.path());
        }

        return paths;
    }

    @Override
    protected void runOnDimension(final Path storagePath) {
        IWorldStorage.enterContext(this.conversionContext);

        try {
            this.runOnDimensionWithContext(storagePath);
        } finally {
            IWorldStorage.exitContext();
        }
    }

    private void runOnDimensionWithContext(final Path storagePath) {
        final long skippedBefore = this.conversionContext.skippedRecords();
        final Path dbFile = storagePath.resolve(CesiumMod.dbFileName("chunks"));
        final Path markerFile = dbFile.resolveSibling(dbFile.getFileName() + ".converting");
        // Snapshot BEFORE markConversionStarted writes a fresh marker, otherwise a marker we just created
        // looks pre-existing and would never be cleaned up if target opening fails.
        final boolean markerExistedBefore = FileHelper.existsStrict(markerFile);
        final boolean databaseExistedBefore = FileHelper.existsStrict(dbFile);

        // R72: a registered dimension that was never generated (or whose folder was removed) holds nothing on
        // either side; opening it as a conversion source used to fail the whole export.
        if (this.task == Task.TO_ANVIL && CesiumMod.hasNothingToExport(storagePath, "chunks")) {
            LOGGER.info("Skipping {}: there is no Cesium database and no vanilla data to export", storagePath);
            // R76: keep the last processed counters (see the finishedBefore branch).
            return;
        }

        // R72: see the player phase - a finished conversion is only retried for its skipped-record manifest.
        final boolean finishedBefore = this.task == Task.TO_CESIUM && CesiumMod.isFinishedConversion(storagePath, "chunks");
        final Map<String, Set<Object>> retriedRecords = finishedBefore ? this.skippedRecordsToRetry(dbFile, "level data") : null;

        if (finishedBefore && retriedRecords == null) {
            // R76: do not reset the progress counters here. A trailing already-finished unit used to zero the
            // counts of everything processed earlier, so the final screen/CLI reported 0 / 0 for a run that had
            // copied records; an untouched task still reads 0 / 0 because copyAllElements sets them.
            return;
        }

        if (this.task == Task.TO_CESIUM && !finishedBefore) {
            // R73: see the player phase - retrying an already finished conversion writes no marker.
            CesiumMod.markConversionStarted(dbFile);
        }

        IWorldStorage.clearSkippedByKind();
        this.prepareMirrorProtection(dbFile);
        IWorldStorage.setFillRestriction(finishedBefore ? retriedRecords : null);
        boolean completed = false;
        boolean completedCleanly = false;
        boolean targetOpened = false;
        RuntimeException phaseFailure = null;

        try (
                final IDimensionStorage _old = this.cStorage(storagePath, true);
                final IDimensionStorage _new = this.cStorage(storagePath, false)
        ) {
            targetOpened = true;
            completed = copyAllElements(_old, _new) && !this.failed();
        } catch (final Throwable t) {
            phaseFailure = new RuntimeException("Could not copy all level data.", t);
        } finally {
            Throwable cleanupFailure = null;
            // R73: a failure after the copy body returned (for example the final flush on close) sets
            // phaseFailure in the catch before this block runs; the manifest must then be merged (completed =
            // false) instead of being replaced as if the run had finished - it still protects the records that
            // were not committed.
            completedCleanly = completed && phaseFailure == null;

            if (targetOpened) {
                try {
                    this.persistSkippedManifest(dbFile, completedCleanly);
                } catch (final Throwable t) {
                    cleanupFailure = t;
                }
            }

            try {
                removeOrphanMarkerIfUnwritten(markerFile, markerExistedBefore, targetOpened, databaseExistedBefore,
                        completedCleanly, dbFile);
            } catch (final Throwable t) {
                if (cleanupFailure == null) {
                    cleanupFailure = t;
                } else {
                    Throwables.addSuppressedQuietly(cleanupFailure, t);
                }
            }

            IWorldStorage.clearMirrorProtected();
            IWorldStorage.clearFillRestriction();
            IWorldStorage.clearSkippedByKind();
            this.reportSkippedRecords(skippedBefore, "level");

            if (cleanupFailure != null) {
                if (phaseFailure != null) {
                    Throwables.addSuppressedQuietly(phaseFailure, cleanupFailure);
                } else {
                    phaseFailure = cleanupFailure instanceof RuntimeException runtimeFailure
                            ? runtimeFailure
                            : new RuntimeException("Could not finish the level conversion phase cleanup.", cleanupFailure);
                }
            }
        }

        if (phaseFailure != null) {
            throw phaseFailure;
        }

        if (this.task == Task.TO_CESIUM && !finishedBefore) {
            // finishConversion leaves the marker in place after a cancel: the database holds only part of the
            // records and must be resumed, not treated as converted. R73: a retry of a finished conversion has
            // no marker to remove.
            this.finishConversion(dbFile, completedCleanly);
        }
    }

    /**
     * H1 guard: refuses a Cesium -&gt; Anvil conversion whose whole Cesium world is empty while
     * the Anvil side still holds data.
     * <p>
     * That state is reachable when an Anvil -&gt; Cesium conversion is killed after its target
     * database was opened but before the first commit: LMDB leaves a valid but EMPTY database
     * behind. A later Cesium -&gt; Anvil run would take that empty file for a legitimate source -
     * MIRROR enumerates zero source keys and deletes every target record, wiping the Anvil side,
     * which is the only other copy of the data.
     * <p>
     * The check is per WORLD, not per dimension or per player: a world may legitimately have an
     * empty dimension (or an empty player set) next to a populated one. Only when EVERY
     * dimension and the player database are empty at the same time is the source a leftover of a
     * killed conversion rather than a world that simply has no data here.
     */
    private void guardAgainstEmptyCesiumSource(final List<Path> dimensionPaths, final Path playerRoot) {
        if (this.task != Task.TO_ANVIL) {
            return;
        }

        // An interrupted Anvil -> Cesium run leaves a .converting marker next to the database it was writing.
        // Its records are only a subset of the Anvil originals; mirroring that subset would delete every
        // not-yet-converted record from the Anvil side (which is not in any .skipped protection list).
        final List<Path> sourceDatabases = new ArrayList<>();
        sourceDatabases.add(playerRoot.resolve(CesiumMod.dbFileName("players")));

        for (final Path dimensionPath : dimensionPaths) {
            sourceDatabases.add(dimensionPath.resolve(CesiumMod.dbFileName("chunks")));
        }

        for (final Path sourceDb : sourceDatabases) {
            final Path marker = sourceDb.resolveSibling(sourceDb.getFileName() + ".converting");

            if (FileHelper.existsStrict(marker)) {
                throw new IllegalStateException("Refusing Cesium -> Anvil export: the Cesium source database "
                        + sourceDb + " still has its incomplete-conversion marker (" + marker.getFileName()
                        + "). Exporting it would mirror an incomplete source and could delete Anvil records "
                        + "that were never imported. Run 'Anvil -> Cesium' again to finish converting first, "
                        + "or restore a complete Cesium backup.");
            }
        }

        long sourceRecords = 0;
        long targetRecords = 0;

        // Every counting failure below REFUSES the conversion instead of returning quietly.
        //
        // This guard protects a DELETING operation: TO_ANVIL is MIRROR, so a record the source does not have is
        // removed from the Anvil side. "Could not count" is therefore not a reason to continue - it is exactly
        // the state in which the guard can not prove that deleting is safe. Returning quietly used to let a
        // missing dimension database (openWorldDBForConversionSource throws for it) skip the guard entirely and
        // still run the player phase, which deleted the Anvil-side .dat/stats/advancements before the dimension
        // phase failed. Failing closed costs a conversion run; failing open costs the only other copy of the data.
        // R72: units that hold nothing on either side are not part of the export at all; see
        // CesiumMod.hasNothingToExport. Vanilla data without a database stays a counting failure on purpose.
        if (!CesiumMod.hasNothingToExport(playerRoot, "players")) {
            try (final IPlayerStorage players = this.pStorage(playerRoot, true)) {
                sourceRecords += players.getAllKeys().size();
            } catch (final Exception e) {
                throw this.guardCountingFailed("the Cesium player database", e);
            }
        }

        for (final Path dimensionPath : dimensionPaths) {
            if (CesiumMod.hasNothingToExport(dimensionPath, "chunks")) {
                continue;
            }

            try (final IDimensionStorage dimension = this.cStorage(dimensionPath, true)) {
                sourceRecords += dimension.getAllKeys().size();
            } catch (final Exception e) {
                throw this.guardCountingFailed("the Cesium database of " + dimensionPath, e);
            }
        }

        if (sourceRecords != 0) {
            return;
        }

        // The source is empty. Refuse only if the Anvil side would actually lose something. Open the Anvil player
        // side without the stale-temp cleanup: this pass only counts and must not modify anything before the copy
        // phase runs (same invariant as the dimension side below).
        if (!CesiumMod.hasNothingToExport(playerRoot, "players")) {
            final Map<String, Set<Object>> protectedByKind = this.mirrorProtectedByKind(
                    playerRoot.resolve(CesiumMod.dbFileName("players")), "the Anvil player data");

            try (final IPlayerStorage players = new AnvilWorldStorage.PlayerStorage(playerRoot, false)) {
                if (!(players instanceof AnvilWorldStorage.PlayerStorage anvilPlayers)) {
                    throw new IllegalStateException("Unexpected Anvil player storage implementation "
                            + players.getClass().getName());
                }

                targetRecords += countUnprotected(anvilPlayers.getPlayerKeys(), protectedByKind.get(IWorldStorage.KIND_PLAYER))
                        + countUnprotected(anvilPlayers.getAdvancementKeys(), protectedByKind.get(IWorldStorage.KIND_ADVANCEMENTS))
                        + countUnprotected(anvilPlayers.getStatisticsKeys(), protectedByKind.get(IWorldStorage.KIND_STATISTICS));
            } catch (final Exception e) {
                throw this.guardCountingFailed("the Anvil player data", e);
            }
        }

        for (final Path dimensionPath : dimensionPaths) {
            if (CesiumMod.hasNothingToExport(dimensionPath, "chunks")) {
                continue;
            }

            final Map<String, Set<Object>> protectedByKind = this.mirrorProtectedByKind(
                    dimensionPath.resolve(CesiumMod.dbFileName("chunks")), "the Anvil data of " + dimensionPath);

            // The target side is only COUNTED here - it must not be written to or cleaned up
            // before the copy phase runs. Opening it with cleanup enabled would delete the
            // empty region files the copy is about to fill.
            try (final IDimensionStorage dimension = this.cStorage(dimensionPath, false, false)) {
                if (!(dimension instanceof AnvilWorldStorage.DimensionStorage anvilDimension)) {
                    throw new IllegalStateException("Unexpected Anvil dimension storage implementation "
                            + dimension.getClass().getName());
                }

                targetRecords += countUnprotected(anvilDimension.getChunkKeys(), protectedByKind.get(IWorldStorage.KIND_CHUNK))
                        + countUnprotected(anvilDimension.getPoiKeys(), protectedByKind.get(IWorldStorage.KIND_POI))
                        + countUnprotected(anvilDimension.getEntityKeys(), protectedByKind.get(IWorldStorage.KIND_ENTITY));
            } catch (final Exception e) {
                throw this.guardCountingFailed("the Anvil data of " + dimensionPath, e);
            }
        }

        if (targetRecords == 0) {
            return;
        }

        throw new IllegalStateException(
                "The Cesium source database of this world is empty while the Anvil side still holds "
                        + targetRecords + " record(s). Refusing to delete them: the Cesium database was probably "
                        + "left empty by a killed conversion. Delete the empty Cesium database first, or "
                        + "restore it from a backup.");
    }

    /**
     * Refuses a MIRROR conversion whose safety could not be verified. See {@link #guardAgainstEmptyCesiumSource}:
     * the direction deletes records, so an unreadable record count must abort rather than fall through to the
     * copy phase.
     */
    private IllegalStateException guardCountingFailed(final String what, final Exception cause) {
        return new IllegalStateException("Could not count the records of " + what + " while checking whether this "
                + "Cesium -> Anvil conversion is safe to run. Refusing to continue: this direction deletes Anvil "
                + "records that the Cesium source does not have, and the check could not be completed. Fix the "
                + "reported problem (a missing or unreadable database) and run the conversion again.", cause);
    }

    /**
     * Reports how many unreadable source records this phase skipped (Anvil -> Cesium only; the mirror
     * direction never skips). The source files stay untouched, so the numbers are recoverable later and the
     * affected records simply start fresh - the same thing vanilla does when it can not read them.
     * <p>
     * The count is accumulated on the task as well, so the GUI status line and the CLI summary can report it.
     * Logging it alone meant a conversion that left records behind still presented itself as a clean success.
     */
    private void reportSkippedRecords(final long before, final String kind) {
        final long skipped = this.conversionContext.skippedRecords() - before;

        if (skipped <= 0) {
            return;
        }

        this.skippedRecords.addAndGet((int) Math.min(skipped, Integer.MAX_VALUE));

        LOGGER.warn("Skipped {} unreadable {} record(s); their source data was left untouched and the "
                + "affected records start fresh in the converted world", skipped, kind);

        // Deliberately does NOT touch `status`. This runs in the per-phase `finally`, so writing the status here
        // replaced the "Cancelling task ..." text a cancel had just written, and it also claimed "finished" while
        // the remaining dimensions were still copying. The accumulated count is exposed through
        // AbstractTask.skippedRecords() instead, and the screen/CLI present it once the task really ended.
    }

    // ---- Skipped-record manifest (R46-01) --------------------------------------------------------------
    //
    // Anvil -> Cesium skips an unreadable source record and leaves its Anvil file untouched. The Cesium
    // database then has no record for that key, so a later Cesium -> Anvil MIRROR - whose rule is "a record
    // the source does not have is removed from the target" - used to delete the very file the conversion
    // promised to keep. The skipped keys are therefore persisted next to the database file as a small text
    // manifest (`<db>.skipped`), one `<kind>\t<key>` per line, and the MIRROR copy keeps the Anvil-side
    // record for those keys instead of deleting it. The manifest is replaced after every completed
    // Anvil -> Cesium run with that run's skipped set (fewer entries, or no file at all, once the user
    // repairs the files).

    /**
     * Removes a .converting marker that THIS run created when target opening failed before the target was ever
     * opened for writing (for example the M1 format-mismatch guard refusing, even if a healthy database file
     * already existed and was left untouched). A marker that existed before this run, or any marker for a target
     * that was opened (partial copy), is always kept (R46-11).
     */
    private void removeOrphanMarkerIfUnwritten(final Path markerFile, final boolean markerExistedBefore,
                                               final boolean targetOpened, final boolean databaseExistedBefore,
                                               final boolean completed, final Path dbFile) {
        if (this.task != Task.TO_CESIUM || completed || markerExistedBefore) {
            return;
        }

        // A target that was opened may already have received copied records: keep the marker so the partial
        // database stays protected until the conversion is resumed (even when the file existed before this run -
        // resuming into a previous database is a normal FILL_MISSING case).
        if (targetOpened) {
            return;
        }

        // The target was never opened. If this run did not create the database file either (it did not exist
        // before and still does not exist), the freshly created marker is an orphan. A pre-existing database that
        // was never opened or modified is also untouched, so the marker must not lock it out.
        if (!databaseExistedBefore && FileHelper.existsStrict(dbFile)) {
            return;
        }

        try {
            if (Files.deleteIfExists(markerFile)) {
                LOGGER.warn("Removed the orphaned conversion marker {} because the target database was never created", markerFile);
            }
        } catch (final IOException e) {
            LOGGER.warn("Could not remove the orphaned conversion marker {}", markerFile, e);
        }
    }

    private static Path skippedManifest(final Path dbFile) {
        return dbFile.resolveSibling(dbFile.getFileName().toString() + ".skipped");
    }

    /**
     * R76: the keys protected by this unit's skipped-record manifest, used by the empty-source export guard.
     * An all-skipped conversion leaves an EMPTY database whose manifest already protects every Anvil record;
     * counting those protected keys as data that would be deleted refused a safe no-op export with a circular
     * "delete the empty database first" message. A damaged manifest still fails closed through the caller.
     */
    private Map<String, Set<Object>> mirrorProtectedByKind(final Path dbFile, final String unit) {
        try {
            return readSkippedManifest(skippedManifest(dbFile));
        } catch (final Exception failure) {
            throw this.guardCountingFailed(unit + " skipped-record manifest", failure);
        }
    }

    /** R77: count target records whose (kind, key) is not protected by the same-kind manifest entries. */
    private static long countUnprotected(final Collection<?> keys, final Set<Object> protectedKeys) {
        if (protectedKeys == null || protectedKeys.isEmpty()) {
            return keys.size();
        }

        long count = 0;

        for (final Object key : keys) {
            if (!protectedKeys.contains(key)) {
                count++;
            }
        }

        return count;
    }

    private void prepareMirrorProtection(final Path dbFile) {
        if (this.task != Task.TO_ANVIL) {
            IWorldStorage.setMirrorProtected(Map.of());
            return;
        }

        final Path manifest = skippedManifest(dbFile);
        final Map<String, Set<Object>> protectedKeys = readSkippedManifest(manifest);

        if (!protectedKeys.isEmpty()) {
            LOGGER.info("Keeping Anvil records listed in the skipped-record manifest {}: {} key(s)",
                    manifest, protectedKeys.values().stream().mapToInt(Set::size).sum());
        }

        IWorldStorage.setMirrorProtected(protectedKeys);
    }

    /**
     * R72: the records an already finished conversion may still be filled with - those of its skipped-record
     * manifest (their Anvil files may have been repaired since). Returns {@code null} when there is nothing to
     * retry, in which case the unit is skipped entirely: an empty manifest, or one that cannot be read (the
     * database is kept as it is; a later export reports the damaged manifest with its own refusal).
     */
    private Map<String, Set<Object>> skippedRecordsToRetry(final Path dbFile, final String unit) {
        final Map<String, Set<Object>> retry;

        try {
            retry = readSkippedManifest(skippedManifest(dbFile));
        } catch (final IllegalStateException unreadable) {
            LOGGER.warn("The skipped-record manifest of {} could not be read; the already converted {} is kept as it "
                    + "is and no skipped record is retried: {}", dbFile.getFileName(), unit, unreadable.getMessage());

            return null;
        }

        if (retry.isEmpty()) {
            LOGGER.info("The {} is already converted; keeping the Cesium database as it is (delete {} to re-import it "
                    + "from Anvil)", unit, dbFile.getFileName());

            return null;
        }

        LOGGER.info("The {} was already converted; retrying only the {} record(s) listed in {}", unit,
                retry.values().stream().mapToInt(Set::size).sum(), skippedManifest(dbFile).getFileName());

        return retry;
    }

    private void persistSkippedManifest(final Path dbFile, final boolean completed) {
        final Map<String, Set<Object>> newlySkipped = IWorldStorage.drainSkippedByKind();

        if (this.task != Task.TO_CESIUM) {
            return;
        }

        final Path manifest = skippedManifest(dbFile);
        final Map<String, Set<Object>> merged = new LinkedHashMap<>();

        if (!completed) {
            // A cancelled or failed run saw only part of the world: keep the entries from earlier runs too.
            // A damaged existing manifest fails the conversion (readSkippedManifest throws) instead of being
            // replaced by a partial list that would silently drop protection entries.
            merged.putAll(readSkippedManifest(manifest));
        }

        for (final Map.Entry<String, Set<Object>> entry : newlySkipped.entrySet()) {
            merged.computeIfAbsent(entry.getKey(), k -> new LinkedHashSet<>()).addAll(entry.getValue());
        }

        try {
            writeSkippedManifest(manifest, merged);
        } catch (final IOException | RuntimeException failure) {
            LOGGER.error("Could not update the skipped-record manifest {}; refusing to report the conversion as "
                    + "finished without it (a later Cesium -> Anvil export could delete unreadable Anvil records "
                    + "that this conversion skipped)", manifest, failure);
            throw new IllegalStateException("Could not update the skipped-record manifest " + manifest
                    + "; the conversion was not fully recorded", failure);
        }
    }

    private static IllegalStateException skippedManifestFailure(final Path manifest, final Throwable cause) {
        LOGGER.error("Could not read the skipped-record manifest {}; refusing to continue because a MIRROR "
                + "export could delete the Anvil records it protects", manifest, cause);

        return new IllegalStateException("Could not read the skipped-record manifest " + manifest
                + "; refusing to continue without its protection list", cause);
    }

    private static Map<String, Set<Object>> readSkippedManifest(final Path manifest) {
        final Map<String, Set<Object>> out = new LinkedHashMap<>();
        final BasicFileAttributes attributes;

        try {
            // Files.isRegularFile silently answers false on AccessDeniedException or a dangling link, which made
            // an existing-but-unreadable/non-regular manifest look like "no manifest": MIRROR then ran with an
            // empty protection set and deleted the Anvil records the manifest protected. Distinguish absence
            // with an attribute lookup that throws access errors and treat every other existing path as corrupt.
            attributes = Files.readAttributes(manifest, BasicFileAttributes.class);
        } catch (final NoSuchFileException absent) {
            try {
                Files.readAttributes(manifest, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (final NoSuchFileException reallyAbsent) {
                return out;
            } catch (final Exception unreadable) {
                throw skippedManifestFailure(manifest, unreadable);
            }

            throw skippedManifestFailure(manifest, new IOException("the path is a dangling symbolic link"));
        } catch (final Exception unreadable) {
            throw skippedManifestFailure(manifest, unreadable);
        }

        if (!attributes.isRegularFile()) {
            throw skippedManifestFailure(manifest, new IOException("the path exists but is not a regular file"));
        }

        try {
            final List<String> lines = Files.readAllLines(manifest, StandardCharsets.UTF_8);

            if (lines.isEmpty() || lines.stream().allMatch(String::isBlank)) {
                throw new IOException("the skipped-record manifest is empty or blank (truncated write?)");
            }

            for (final String raw : lines) {
                final String line = raw.trim();

                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }

                final int tab = line.indexOf('\t');

                if (tab < 0) {
                    continue;
                }

                final String kind = line.substring(0, tab);
                final String encoded = line.substring(tab + 1);
                final Object key;

                try {
                    if (isDimensionKind(kind)) {
                        final int comma = encoded.indexOf(',');

                        if (comma < 0) {
                            throw new IllegalArgumentException("missing comma");
                        }

                        key = new ChunkPos(Integer.parseInt(encoded.substring(0, comma)),
                                Integer.parseInt(encoded.substring(comma + 1)));
                    } else if (isPlayerKind(kind)) {
                        key = UUID.fromString(encoded);
                    } else {
                        continue;
                    }
                } catch (final RuntimeException malformed) {
                    LOGGER.warn("Ignoring malformed entry in skipped-record manifest {}: {}", manifest, line);
                    continue;
                }

                out.computeIfAbsent(kind, k -> new LinkedHashSet<>()).add(key);
            }
        } catch (final Exception e) {
            // Fail closed: returning an empty list here let a MIRROR export delete exactly the unreadable Anvil
            // records the manifest exists to protect (the malformed single line case above stays tolerated).
            throw skippedManifestFailure(manifest, e);
        }

        return out;
    }

    private static void writeSkippedManifest(final Path manifest, final Map<String, Set<Object>> entries) throws IOException {
        if (entries.isEmpty()) {
            // R75: removing the manifest changes a directory entry just like creating it; force the parent
            // directory (best effort) so a power loss cannot resurrect a stale manifest whose old entries would
            // keep retrying/protecting records that no longer belong to a skipped conversion.
            if (Files.deleteIfExists(manifest)) {
                final Path parent = manifest.getParent();

                if (parent != null) {
                    try (final FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ)) {
                        directory.force(true);
                    } catch (final IOException | RuntimeException ignored) {
                        // Best effort: Windows cannot open a directory channel; the manifest is already deleted.
                    }
                }
            }

            return;
        }

        final List<String> lines = new ArrayList<>();

        for (final Map.Entry<String, Set<Object>> entry : entries.entrySet()) {
            for (final Object key : entry.getValue()) {
                final String encoded = key instanceof ChunkPos pos ? pos.x() + "," + pos.z() : key.toString();
                lines.add(entry.getKey() + "\t" + encoded);
            }
        }

        Collections.sort(lines);

        // Write through a sibling temp file and an atomic replace: an interrupted in-place write would leave a
        // truncated manifest whose missing keys no longer protect their Anvil records from a later MIRROR export.
        final Path temp = manifest.resolveSibling(manifest.getFileName() + ".tmp");

        try {
            // Force the temp file before the atomic move. Without fsync a power loss after the rename can leave
            // the manifest absent (or empty); a missing manifest is deliberately read as "no protected records",
            // so that window would let a later MIRROR export delete the very Anvil records this file protects.
            final byte[] payload = (String.join(System.lineSeparator(), lines) + System.lineSeparator())
                    .getBytes(StandardCharsets.UTF_8);

            try (final FileChannel channel = FileChannel.open(temp, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                final ByteBuffer buffer = ByteBuffer.wrap(payload);

                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }

                channel.force(true);
            }

            try {
                Files.move(temp, manifest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final AtomicMoveNotSupportedException notAtomic) {
                Files.move(temp, manifest, StandardCopyOption.REPLACE_EXISTING);
            }

            final Path parent = manifest.getParent();

            if (parent != null) {
                // Best-effort directory-entry durability (POSIX); Windows cannot open a directory channel.
                try (final FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ)) {
                    directory.force(true);
                } catch (final IOException | RuntimeException ignored) {
                    // The manifest contents themselves are already forced.
                }
            }
        } catch (final IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temp);
            } catch (final IOException ignored) {
            }

            throw failure;
        }
    }

    private static boolean isDimensionKind(final String kind) {
        return IWorldStorage.KIND_CHUNK.equals(kind) || IWorldStorage.KIND_ENTITY.equals(kind) || IWorldStorage.KIND_POI.equals(kind);
    }

    private static boolean isPlayerKind(final String kind) {
        return IWorldStorage.KIND_PLAYER.equals(kind) || IWorldStorage.KIND_ADVANCEMENTS.equals(kind) || IWorldStorage.KIND_STATISTICS.equals(kind);
    }
    private <Type> boolean copyAllElements(final IWorldStorage<Type> source, final IWorldStorage<Type> target) {
        final Iterator<Type> iterator;
        final int elementCount;

        {
            final List<Type> elements;

            if (this.copyMode() == IWorldStorage.CopyMode.MIRROR) {
                // MIRROR promises that a record the source does not have is removed from the target. Enumerating
                // only the source can never produce such a key: a chunk/player that exists solely in the Anvil
                // target was never visited, so it survived the export and a later Anvil -> Cesium run imported
                // it again (deleted chunks and players "came back"). Walk both sides; copyTo() turns the missing
                // source value into a delete on the target.
                final Set<Type> keys = new LinkedHashSet<>(source.getAllKeys());
                keys.addAll(target.getAllKeys());
                elements = new ArrayList<>(keys);
            } else {
                // FILL_MISSING only ever adds, so keys that exist only on the target are irrelevant. For an already
                // finished conversion only the keys of its skipped-record manifest are retried, so the Anvil side
                // is not even read for the others (R72; copyRecord checks the per-record kind as well).
                final List<Type> sourceKeys = source.getAllKeys();
                final Set<Object> retried = IWorldStorage.fillRestrictedKeys();

                elements = retried.isEmpty() ? sourceKeys
                        : sourceKeys.stream().filter(key -> retried.contains(key)).toList();
            }

            iterator = elements.iterator();
            elementCount = elements.size();

            // Reset the completed counter *before* the total. The other order lets the render thread observe
            // "old completed / new total" for one frame (e.g. 8100 / 1764), which draws the progress bar past
            // the right edge of the screen at every stage change.
            // R78: a finished-conversion retry whose restricted keys match no source key of this unit has
            // elementCount == 0. Keep the progress accumulated by the earlier units instead of wiping the whole
            // conversion to 0 / 0; only an untouched phase (total still 0) starts at 0 / 0.
            if (elementCount > 0 || this.totalElements.get() == 0) {
                this.currentElement.set(0);
                this.totalElements.set(elementCount);
            }
        }

        final int taskCount = Runtime.getRuntime().availableProcessors();
        final List<CompletableFuture<Void>> copyTasks = new ArrayList<>(taskCount);

        try {
            int dispatched = 0;
            int lastFlushAt = 0;

            while (this.shouldContinue() && iterator.hasNext()) {
                copyTasks.add(this.copyBetween(iterator.next(), source, target));

                if ((++dispatched % taskCount) == 0) {
                    CompletableFuture.allOf(copyTasks.toArray(CompletableFuture[]::new)).join();
                    copyTasks.clear();

                    // R50: flush once per FLUSH_BATCH_RECORDS, not once per taskCount records. Flushing
                    // after every ~16 records turned a 1M-chunk conversion into ~62,500 durable commits:
                    // each one is an LMDB commit (fsync) or an Anvil RegionFileStorage.flush() that forces
                    // every cached region file. Measured at ~4 ms/record on a spinning disk (20,000 records
                    // = ~90 s for each direction), extrapolating to hours for a real world. Staged records
                    // stay in memory between flushes (bounded by the batch) and are committed by the final
                    // flush in the storage close() as well, so a kill loses at most one batch - which the
                    // next FILL_MISSING / MIRROR run re-copies.
                    //
                    // R67: the threshold is checked at the batch boundary with a separate counter. Testing
                    // `dispatched % 16384 == 0` inside this `dispatched % taskCount == 0` branch only fired when
                    // dispatched was a multiple of both values; a CPU count with an odd factor (6, 10, 12, 24)
                    // flushed only every lcm(16384, taskCount) records instead of at the documented batch.
                    if (dispatched - lastFlushAt >= FLUSH_BATCH_RECORDS) {
                        target.flush();
                        lastFlushAt = dispatched;
                    }
                }
            }

            CompletableFuture.allOf(copyTasks.toArray(CompletableFuture[]::new)).join();

            // R76: report whether every element was dispatched and every copy completed. A cancel arriving while
            // the final join drains the last batch does not make this phase incomplete: all records were copied
            // and the close below commits them. The old caller-side !cancelled() check then kept the .converting
            // marker on a complete database, so the next open refused it and a resume re-imported deleted records.
            return dispatched == elementCount;
        } finally {
            // When a copy failed (or the task was cancelled) the exception above propagates while up to
            // taskCount-1 copies of the last batch are still running. The caller closes both storages in its
            // try-with-resources, so they have to be waited out first - otherwise the stragglers write into
            // closed databases. The drain is silent: the primary failure is already recorded on the task and
            // straggler errors would only mask it.
            try {
                CompletableFuture.allOf(copyTasks.toArray(CompletableFuture[]::new)).join();
            } catch (final Throwable t) {
                LOGGER.debug("Suppressed failure while draining in-flight copy tasks", t);
            }
        }
    }

    private <Type> CompletableFuture<Void> copyBetween(final Type key, final IWorldStorage<Type> source, final IWorldStorage<Type> target) {
        final IWorldStorage.ConversionContext context = this.conversionContext;

        return CompletableFuture.runAsync(() -> {
            // The copy worker threads come from the shared background executor: install this task's context so
            // skipped-record counting and mirror protection stay task-local even with concurrent conversions.
            IWorldStorage.enterContext(context);

            try {
                LOGGER.debug("Copying {} from {} to {}", key, source, target);
                source.copyTo(key, target, this.copyMode());
            } finally {
                IWorldStorage.exitContext();
            }
        }, MCHelper.executorPool())
                // The progress bar counts completed copies, not dispatches; the counter is also what the
                // percentage display is built on. A failure is rethrown by `whenComplete`, so the batch join
                // still sees it.
                // R75: count only successful copies. whenComplete runs for a failed future too, so the failed
                // record used to be added to the progress counter (the terminal failure screen then showed one
                // more processed record than were actually copied; DatabaseCompact never counts a failed unit).
                .whenComplete((value, throwable) -> {
                    if (throwable == null) {
                        this.currentElement.incrementAndGet();
                    }
                });
        // NOTE: no `exceptionally` here on purpose. Swallowing the failure made a broken copy invisible: the progress
        // counter still reached 100%, the GUI reported success and the CLI kept going, even though data was missing.
        // Letting it propagate aborts the task and surfaces the error instead.
    }

    /**
     * The rule for this conversion direction. See {@link IWorldStorage.CopyMode}: the Cesium database is the
     * live store, the Anvil files are a frozen snapshot, so only Cesium -> Anvil may remove records.
     */
    private IWorldStorage.CopyMode copyMode() {
        return this.task == Task.TO_ANVIL ? IWorldStorage.CopyMode.MIRROR : IWorldStorage.CopyMode.FILL_MISSING;
    }

    /**
     * @param cleanupEmptyRegions whether closing this storage may delete the Anvil region files
     *                             that provably hold no chunk. Only the WRITTEN side may do that;
     *                             the read-only source must be left exactly as it was found.
     */
    private @NotNull IWorldStorage.IDimensionStorage cStorage(final Path path, final boolean old, final boolean cleanupEmptyRegions) {
        if (!old) {
            return this.task == Task.TO_ANVIL
                    ? new AnvilWorldStorage.DimensionStorage(path, cleanupEmptyRegions)
                    : new CesiumWorldStorage.DimensionStorage(path, false);
        }

        // `old` is the source of this conversion. Cesium is the source for TO_ANVIL, and it must not be opened
        // in "create it if missing" mode: that turned a format mismatch into an empty source database and a
        // conversion that reported success without exporting a single record.
        //
        // The Anvil source is also opened read-only in spirit: M3 - its empty region files must not be
        // deleted as a side effect of being read, so the cleanup is skipped for the source side.
        return this.task == Task.TO_ANVIL
                ? new CesiumWorldStorage.DimensionStorage(path, true)
                : new AnvilWorldStorage.DimensionStorage(path, false);
    }

    private @NotNull IWorldStorage.IDimensionStorage cStorage(final Path path, final boolean old) {
        if (!old) {
            return this.task == Task.TO_ANVIL
                    ? new AnvilWorldStorage.DimensionStorage(path)
                    : new CesiumWorldStorage.DimensionStorage(path, false);
        }

        // `old` is the source of this conversion. Cesium is the source for TO_ANVIL, and it must not be opened
        // in "create it if missing" mode: that turned a format mismatch into an empty source database and a
        // conversion that reported success without exporting a single record.
        //
        // The Anvil source is also opened read-only in spirit: M3 - its empty region files must not be
        // deleted as a side effect of being read, so the cleanup is skipped for the source side.
        return this.task == Task.TO_ANVIL
                ? new CesiumWorldStorage.DimensionStorage(path, true)
                : new AnvilWorldStorage.DimensionStorage(path, false);
    }

    private @NotNull IPlayerStorage pStorage(final Path path, final boolean old) {
        if (!old) {
            return this.task == Task.TO_ANVIL
                    // The Anvil side is the written side of a mirror export; clean tmp files left by a killed
                    // earlier export before starting. The Anvil source of Anvil -> Cesium is never cleaned.
                    ? new AnvilWorldStorage.PlayerStorage(path, true)
                    : new CesiumWorldStorage.PlayerStorage(path, false);
        }

        return this.task == Task.TO_ANVIL
                ? new CesiumWorldStorage.PlayerStorage(path, true)
                : new AnvilWorldStorage.PlayerStorage(path);
    }
}
