package de.yamayaki.cesium.maintenance.tasks;

import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.FileHelper;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.maintenance.AbstractTask;
import de.yamayaki.cesium.maintenance.WorldInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;

public class DatabaseCompact extends AbstractTask {
    public DatabaseCompact(final WorldInfo worldInfo) {
        super("Compact", worldInfo);
        this.start();
    }

    @Override
    protected void runOnPlayerData(final Path storagePath) {
        // Progress is initialised here: one unit for the player database plus one per dimension, so the screen
        // does not sit at a meaningless 0 / 0 while a potentially long copy runs. The player database used to be
        // left out entirely, so it grew the same way the chunk databases did.
        this.currentElement.set(0);
        this.totalElements.set(this.dimensionCount() + 1);

        this.compactDatabase(storagePath, "players");
    }

    @Override
    protected void runOnDimension(final Path storagePath) {
        // Progress counts units (player database + dimensions), so every unit the task loop visits has to
        // advance it - including the ones that are skipped (no Cesium database, or a cancel between two
        // units). Incrementing only inside the compaction block left a normal world at 1/3 even though the
        // task had finished.
        this.compactDatabase(storagePath, "chunks");
    }

    /**
     * Compacts one unit ({@code <dbBasePath>/<dbName>.db}) and advances the progress counter.
     * <p>
     * Every unit the task loop visits that ends normally advances the counter exactly once, whether it was
     * compacted or skipped (no database, wrong format, cancel). A unit that FAILS does not count as completed
     * (R46-18): the failure screen reports "halted (x / y)", and x is now the number of units that really
     * finished before the failure instead of including the one that broke.
     */
    private void compactDatabase(final Path dbBasePath, final String dbName) {
        this.compactUnit(dbBasePath, dbName);
        this.currentElement.incrementAndGet();
    }

    /** R76: fail closed when the database path exists only as a dangling symbolic link or behind one. */
    private static boolean danglingLinkEntry(final Path path) {
        try {
            return FileHelper.hasDanglingLinkEntry(path);
        } catch (final RuntimeException unreadable) {
            throw new IllegalStateException("Could not inspect " + path
                    + " for a dangling symbolic link while compacting.", unreadable);
        }
    }

    private void compactUnit(final Path dbBasePath, final String dbName) {
        if (!this.shouldContinue()) {
            // A cancel between units must not compact (and replace) any further database.
            return;
        }

        final Path source = dbBasePath.resolve(CesiumMod.dbFileName(dbName));
        final BasicFileAttributes sourceAttributes;

        try {
            sourceAttributes = Files.readAttributes(source, BasicFileAttributes.class);
        } catch (final NoSuchFileException absent) {
            if (danglingLinkEntry(source)) {
                throw new IllegalStateException("Cannot compact " + source
                        + ": the configured Cesium database path exists as a dangling symbolic link or lies behind one.");
            }

            final Path otherFormat = dbBasePath.resolve(CesiumMod.otherDbFileName(dbName));
            final BasicFileAttributes otherAttributes;

            try {
                otherAttributes = Files.readAttributes(otherFormat, BasicFileAttributes.class);
            } catch (final NoSuchFileException alsoAbsent) {
                if (danglingLinkEntry(otherFormat)) {
                    throw new IllegalStateException("Cannot compact " + dbBasePath + ": " + otherFormat
                            + " exists as a dangling symbolic link or lies behind one.");
                }

                LOGGER.warn("Skipping compaction of {}, no Cesium database present.", dbBasePath.getFileName());
                return;
            } catch (final IOException unreadable) {
                throw new IllegalStateException("Could not inspect the alternate-format database " + otherFormat
                        + " while compacting " + dbBasePath + ".", unreadable);
            }

            if (otherAttributes.isRegularFile()) {
                // Skipping was presented as a successful compaction even though the original file was not
                // touched. A format mismatch is an error the user must resolve, not a successful no-op.
                throw new IllegalStateException("Cannot compact " + dbBasePath + ": " + otherFormat.getFileName()
                        + " exists but the configured format selects " + source.getFileName()
                        + ". Restore 'disable_compression' or convert the world first.");
            }

            throw new IllegalStateException("Cannot compact " + dbBasePath + ": " + otherFormat
                    + " exists but is not a regular file; refusing to treat the world as having no database.");
        } catch (final IOException unreadable) {
            throw new IllegalStateException("Could not inspect the Cesium database " + source
                    + " while compacting " + dbBasePath + ".", unreadable);
        }

        if (!sourceAttributes.isRegularFile()) {
            throw new IllegalStateException("Cannot compact " + source + ": the path exists but is not a regular file.");
        }

        // R76: compact the real file behind a symbolic-link database path. The LMDB open and mdb_env_copy follow
        // the link to its target, but Files.move over the link path replaces the symlink entry itself on POSIX
        // and leaves the real database (on the other disk the user linked it to) stale. Resolve the link and
        // keep the .copy next to the real file so the atomic replace replaces the real database and the link
        // stays valid.
        final Path realSource;

        try {
            realSource = source.toRealPath();
        } catch (final IOException unresolved) {
            throw new IllegalStateException("Cannot resolve the real path of the Cesium database " + source
                    + " while compacting " + dbBasePath + ".", unresolved);
        }

        // R77: never let the temporary copy path denote the real database itself. A symlink such as
        // chunks.db -> chunks.copy makes the obvious sibling name equal realSource; deleting it before the copy
        // would unlink (POSIX) or fail and then delete (Windows) the only real database. Pick a sibling candidate
        // that is neither the same path nor an alias (existing hardlink/symlink) of the real file.
        Path target = realSource.resolveSibling(dbName + ".copy");

        try {
            for (int suffix = 1; target.equals(realSource)
                    || (Files.exists(target) && Files.isSameFile(target, realSource)); suffix++) {
                target = realSource.resolveSibling(dbName + ".copy." + suffix);
            }
        } catch (final IOException failure) {
            throw new IllegalStateException("Could not choose a temporary compaction copy path next to " + realSource
                    + " while compacting " + dbBasePath + ".", failure);
        }

        // R46-06: compact through an EXCLUSIVE instance that is not published in the shared OPEN_DATABASES
        // table. The task may only run while the world is provably closed (MaintenanceGuard refuses a task
        // over any open database), so this is the sole holder - and closing it can never tear an environment
        // out from under a world opened from another path spelling.
        final LMDBInstance lmdb = dbName.equals("chunks")
                ? CesiumMod.openWorldDBExclusive(dbBasePath)
                : CesiumMod.openPlayerDBExclusive(dbBasePath);

        try {
            // mdb_env_copy refuses to write into an existing path. A previous run that crashed between the copy and
            // the atomic replace would leave "<name>.copy" behind and make every later attempt fail with
            // InvalidCopyDestination, so clear it first.
            Files.deleteIfExists(target);

            lmdb.copyTo(target);

            // R72: mdb_env_copy2 writes the copy without fsync, and the atomic replace below can reach the disk
            // before the copy's data does. A power loss right after a compaction then replaced a good database
            // with a zero-filled or partial copy. Force the copy before it replaces anything.
            try (final java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(target, StandardOpenOption.WRITE)) {
                channel.force(true);
            }

            lmdb.close();

            if (lmdb.closeFlushFailed()) {
                // The copy succeeded, but staged changes could not be committed - do not replace the original
                // with a database that is missing them.
                throw new IllegalStateException("Could not commit staged changes before compacting " + source.getFileName());
            }

            if (!lmdb.teardownComplete()) {
                // The environment did not close cleanly; its file may still be mapped. Replacing the original
                // while the old mapping exists is unsafe on Windows (and leaves a stale mapping on POSIX).
                throw new IllegalStateException("The Cesium database environment did not close cleanly while compacting "
                        + source.getFileName());
            }

            FileHelper.atomicReplace(target, realSource);
        } catch (final Throwable t) {
            throw new RuntimeException("Failed to compact " + source.getFileName() + ".", t);
        } finally {
            if (!lmdb.closed()) {
                try {
                    lmdb.close();
                } catch (final Throwable closeException) {
                    // A failing close here must not mask the original error that is already propagating.
                    LOGGER.warn("Failed to close the Cesium database after compaction", closeException);
                }
            }

            // Never leave a stale copy behind, it would break the next run.
            try {
                Files.deleteIfExists(target);
            } catch (final IOException deleteException) {
                LOGGER.warn("Could not remove the temporary compaction copy {}", target, deleteException);
            }
        }
    }
}
