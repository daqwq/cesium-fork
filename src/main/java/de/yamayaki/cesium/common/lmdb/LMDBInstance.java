package de.yamayaki.cesium.common.lmdb;

import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.Throwables;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import org.lmdbjava.ByteArrayProxy;
import org.lmdbjava.CopyFlags;
import org.lmdbjava.Env;
import org.lmdbjava.EnvFlags;
import org.lmdbjava.LmdbException;
import org.lmdbjava.Stat;
import org.lmdbjava.Txn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class LMDBInstance {
    private static final Logger LOGGER = LoggerFactory.getLogger(LMDBInstance.class);
    private static final int MAX_COMMIT_ATTEMPTS = 3;

    /**
     * Upper bound for {@code MapFullException}-driven map growth inside one commit. Once the map has grown by
     * this many steps the snapshot simply does not fit (or the disk is full), and retrying forever would keep
     * the write lock - blocking every reader and {@code /save-all} - without ever succeeding.
     */
    private static final int MAX_MAP_GROW_ATTEMPTS = 64;

    private final Reference2ObjectMap<DatabaseSpec<?, ?>, KVDatabase<?, ?>> databases = new Reference2ObjectOpenHashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    protected final Env<byte[]> env;
    protected final long resizeStep;

    /** The file behind {@link #env}; used to keep quarantine copies of unreadable values next to it. */
    private final Path databasePath;

    protected final boolean logsMapGrows;

    /**
     * Number of {@code stageChange} calls ever made, and the high-water mark that is known to be committed.
     * <p>
     * A plain {@code boolean dirty} flag is not enough: {@code stageChange} runs on the IO worker threads while
     * {@code flushChanges} runs on the server thread. A change staged while a commit is in flight lands in
     * {@code pending} <em>after</em> the snapshot was taken, so it is not part of that commit - but the flush used
     * to clear the flag afterwards, hiding it from every later flush and from the final {@code close()}. Counting
     * instead of toggling keeps such a change visible: {@code stagedChanges} moves past {@code committedChanges}
     * again as soon as the new write is registered.
     */
    protected final AtomicLong stagedChanges = new AtomicLong();

    protected final AtomicLong committedChanges = new AtomicLong();

    /**
     * Progress heartbeat for {@link #commitHeartbeat()}, advanced at the START of every commit attempt.
     * <p>
     * {@code committedChanges} only moves AFTER a commit succeeds, so a single large commit - exactly the case
     * where a slow disk makes close() take a long time - leaves it frozen for the whole flush. A waiter that
     * watched only that counter would mistake a healthy, still-running commit for a deadlocked teardown.
     * Advancing this counter before the native commit gives the waiter a real liveness signal.
     */
    private final AtomicLong commitHeartbeat = new AtomicLong();

    /** Wall-clock start of the currently running native/teardown step (commit, map grow, env.close), or 0 when none is running. */
    private final AtomicLong nativeStepStartMillis = new AtomicLong(0);
    /** Guarded by nativeStepLock: number of active native steps / teardowns across all threads. */
    private final Object nativeStepLock = new Object();
    private int nativeStepDepth = 0;

    /** Set once {@link #close()} claimed the teardown, so a second close becomes a no-op. */
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * True only after the native environment was actually closed. {@link #closed()} reports true as soon as the
     * teardown was claimed, so a half-closed instance can never be handed out again; this flag lets the caller
     * tell "closed cleanly" from "closed after a failure", which matters because the latter may leave the file
     * mapped.
     */
    private volatile boolean teardownComplete = false;

    /**
     * True when the final commit inside {@link #close()} failed. The environment is still torn down (otherwise
     * the file would stay mapped), but data was lost - conversion tasks must not report success in that case.
     */
    private volatile boolean closeFlushFailed = false;

    public LMDBInstance(final Path databasePath, final DatabaseSpec<?, ?>[] databases, final boolean logMapGrows, final boolean isUncompressed) {
        this(databasePath, databases, logMapGrows, isUncompressed, false);
    }

    /**
     * @param readOnly open the LMDB environment {@code MDB_RDONLY}, never create sub-databases and never change
     *                 mapSize - used when Cesium is the SOURCE of a conversion so merely reading it cannot modify it.
     *                 Only brand-new database files (created by this open or still empty) get their initial
     *                 mapSize pre-sized to {@code resizeStep}: an existing file (for example right after Compact)
     *                 keeps its compacted map size and grows on demand via {@link #growMap()} instead of ballooning
     *                 back to the old size on first open (R46-05).
     */
    public LMDBInstance(final Path databasePath, final DatabaseSpec<?, ?>[] databases, final boolean logMapGrows, final boolean isUncompressed, final boolean readOnly) {
        this.databasePath = databasePath;

        // L4: lmdbjava refuses setMaxDbs(0). Every caller passes a non-empty spec array today, but a
        // future caller with an empty one would fail inside the native open with a confusing error.
        if (databases == null || databases.length == 0) {
            throw new IllegalArgumentException("At least one database spec is required to open " + databasePath);
        }

        // R73: Files.exists answers false on an attribute-read failure, so an existing (for example just
        // compacted) database could be taken for a brand-new file and its map size silently grown back to the
        // initial size. Only NoSuchFileException means "new"; other inspection failures keep the current size.
        boolean freshFile;

        try {
            freshFile = Files.readAttributes(databasePath, java.nio.file.attribute.BasicFileAttributes.class).size() == 0L;
        } catch (final java.nio.file.NoSuchFileException absent) {
            freshFile = true;
        } catch (final java.io.IOException unreadable) {
            freshFile = false;
        }

        final Env.Builder<byte[]> opened = Env.create(ByteArrayProxy.PROXY_BA)
                .setMaxDbs(databases.length);
        this.env = readOnly
                ? opened.open(databasePath.toFile(), EnvFlags.MDB_NOLOCK, EnvFlags.MDB_NOSUBDIR, EnvFlags.MDB_RDONLY_ENV)
                : opened.open(databasePath.toFile(), EnvFlags.MDB_NOLOCK, EnvFlags.MDB_NOSUBDIR);

        this.resizeStep = Arrays.stream(databases).mapToLong(DatabaseSpec::initialSize).sum();

        try {
            if (!readOnly && freshFile && this.env.info().mapSize < this.resizeStep) {
                this.env.setMapSize(this.resizeStep);
            }

            for (final DatabaseSpec<?, ?> spec : databases) {
                this.databases.put(spec, new KVDatabase<>(this, spec, isUncompressed, !readOnly));
            }
        } catch (final Throwable failure) {
            // The environment is already open, which means the database file is memory-mapped. Letting the
            // exception escape without closing it leaves that mapping behind, and the instance never reaches
            // OPEN_DATABASES (the caller adds it only after this constructor returns), so nothing can ever
            // clean it up: every later open of the file then fails with ERROR_USER_MAPPED_FILE (1224) on
            // Windows. KVDatabase's constructor can throw here - it opens the Dbi first and validates the
            // serializers afterwards.
            this.teardownAfterFailedConstruction(failure);

            throw failure;
        }

        this.logsMapGrows = logMapGrows;
    }

    /**
     * Releases everything this instance opened before its construction failed. The instance is never published,
     * so no other thread can be using it; the goal is purely to drop the memory mapping and the Dbi handles.
     */
    private void teardownAfterFailedConstruction(final Throwable primary) {
        // Claim the instance first, so a close() racing this (impossible today, but cheap to keep correct) is
        // a no-op instead of a second teardown.
        this.closed.set(true);

        for (final KVDatabase<?, ?> database : this.databases.values()) {
            try {
                database.close();
            } catch (final Throwable closeFailure) {
                Throwables.addSuppressedQuietly(primary, closeFailure);
            }
        }

        this.databases.clear();

        try {
            this.env.close();
            this.teardownComplete = true;
        } catch (final Throwable closeFailure) {
            Throwables.addSuppressedQuietly(primary, closeFailure);

            LOGGER.error("Failed to close the LMDB environment of {} after a failed construction; its file stays "
                    + "mapped until the process exits", this.databasePath, closeFailure);
        }
    }

    @SuppressWarnings("unchecked")
    public <K, V> KVDatabase<K, V> getDatabase(DatabaseSpec<K, V> spec) {
        final KVDatabase<?, ?> database = this.databases.get(spec);

        if (database == null) {
            throw new NullPointerException("No database is registered for spec " + spec);
        }

        return (KVDatabase<K, V>) database;
    }

    public void flushChanges() {
        // A flush that arrives after (or races) the close of this instance must not turn into three doomed
        // commit attempts - the environment can not accept them any more. Without pending changes this is
        // simply a harmless repeat (every instance flushes one last time before its own close), so it stays
        // quiet; only a genuine loss is worth reporting.
        if (this.closed.get() || this.env.isClosed()) {
            this.reportUncommitted();

            return;
        }

        this.flushChangesInternal();
    }

    private void reportUncommitted() {
        final long uncommitted = this.stagedChanges.get() - this.committedChanges.get();

        if (uncommitted != 0) {
            LOGGER.warn("Ignoring flush request on a closed LMDB environment ({} change(s) will stay uncommitted)", uncommitted);
        }
    }

    /**
     * The actual commit. Deliberately independent of the {@code closed} flag: {@link #close()} still has to run
     * one final flush after claiming the teardown.
     */
    private void flushChangesInternal() {
        this.lock.writeLock()
                .lock();
        // The liveness marker covers the WHOLE commit (prepareCommit pooling every database's pending map,
        // prepareTransaction's txnWrite/addChanges serialisation, txn.commit and map growth). Setting it only
        // around the native commit left prepareCommit/addChanges unmarked; a large batch that took longer than
        // CLOSE_WAIT_MILLIS with a frozen heartbeat made waitForTeardown declare a healthy close stuck.
        this.enterNativeStep();

        try {
            if (this.env.isClosed()) {
                this.reportUncommitted();

                return;
            }

            // Read the target generation inside the lock so that a change staged concurrently cannot be mistaken
            // for one that is already part of this commit.
            final long targetGeneration = this.stagedChanges.get();

            if (targetGeneration == this.committedChanges.get()) {
                return;
            }

            int growAttempts = 0;

            try {
                for (final KVDatabase<?, ?> txn : this.databases.values()) {
                    txn.prepareCommit();
                }

                for (int attempts = 1; attempts < MAX_COMMIT_ATTEMPTS + 1; attempts++) {
                    // Signal liveness before the (potentially long) native commit. A waiter on close() must see
                    // progress even while one big commit is in flight - committedChanges does not move until it ends.
                    this.commitHeartbeat.incrementAndGet();

                    try (final Txn<?> txn = this.prepareTransaction()) {
                        txn.commit();
                        break;
                    } catch (final LmdbException l) {
                        if (l instanceof Env.MapFullException) {
                            if (++growAttempts > MAX_MAP_GROW_ATTEMPTS) {
                                throw new RuntimeException("Could not commit transactions: the LMDB map is still too small after " + MAX_MAP_GROW_ATTEMPTS + " growth steps", l);
                            }

                            this.growMap();
                            attempts--;
                            continue;
                        }

                        if (attempts == MAX_COMMIT_ATTEMPTS) {
                            // R74: keep the LMDB failure as the cause; callers only saw a causeless "Could not
                            // commit transactions!" and lost the OS/LMDB reason. The final attempt also no longer
                            // logs a misleading "trying again (3/3)".
                            throw new RuntimeException("Could not commit transactions!", l);
                        }

                        LOGGER.info("Commit of transaction failed; trying again ({}/{}): {}", attempts, MAX_COMMIT_ATTEMPTS, l.getMessage());
                    }
                }
            } catch (final Throwable commitFailure) {
                // The batch did not reach the disk. Put it back so it stays pending (and retryable) instead of
                // sitting in `snapshot` with `committing` stuck: that state disabled the write-skip optimisation
                // for the rest of the session and let a later commit write a batch the caller had been told failed.
                for (final KVDatabase<?, ?> txn : this.databases.values()) {
                    try {
                        txn.rollbackCommit();
                    } catch (final Throwable rollbackFailure) {
                        Throwables.addSuppressedQuietly(commitFailure, rollbackFailure);
                    }
                }

                throw commitFailure;
            }

            for (final KVDatabase<?, ?> txn : this.databases.values()) {
                txn.cleanupCommit();
            }

            // Only advance to the generation that this commit actually covered. Anything staged meanwhile keeps
            // the instance dirty, so the next flush (or the one in close()) still picks it up.
            this.committedChanges.set(targetGeneration);
        } finally {
            this.exitNativeStep();
            this.lock.writeLock()
                    .unlock();
        }
    }

    private Txn<?> prepareTransaction() throws LmdbException {
        final Txn<byte[]> txn = this.env.txnWrite();

        try {
            for (final KVDatabase<?, ?> dbi : this.databases.values()) {
                dbi.addChanges(txn);
            }
        } catch (final Throwable t) {
            // `addChanges` serialises keys, so it can fail with a RuntimeException (or an Error), not only with
            // LmdbException. Such an exception used to escape with the native write transaction still open:
            // LMDB admits a single writer, so every later commit would block or fail until the process restarted.
            // Close it for every throwable and rethrow the original, preserving the type the caller handles.
            try {
                txn.abort();
            } catch (final Throwable abortFailure) {
                Throwables.addSuppressedQuietly(t, abortFailure);
            }

            try {
                txn.close();
            } catch (final Throwable closeFailure) {
                Throwables.addSuppressedQuietly(t, closeFailure);
            }

            if (t instanceof LmdbException lmdbFailure) {
                throw lmdbFailure;
            }

            if (t instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }

            if (t instanceof Error error) {
                throw error;
            }

            throw new RuntimeException(t);
        }

        return txn;
    }

    private void growMap() {
        final long oldSize = this.env.info().mapSize;
        // Geometric growth (at least +25% of current map, and never a tiny fixed step below 4 MiB) avoids
        // hitting the 64-step budget on a post-compact database whose initial map size is small (player DBs
        // previously got at most 64 * 384 KiB = 24 MiB of growth per commit).
        final long quarter = oldSize / 4L;
        final long step = Math.max(this.resizeStep, Math.max(quarter, 4L * 1024L * 1024L));
        final long newSize = (oldSize > Long.MAX_VALUE - step) ? Long.MAX_VALUE : (oldSize + step);

        this.env.setMapSize(newSize);

        if (this.logsMapGrows) {
            LOGGER.info("Grew map size from {} to {} MB", (oldSize / 1024 / 1024), (newSize / 1024 / 1024));
        }
    }

    public void copyTo(final Path path) {
        this.lock.writeLock()
                .lock();
        this.enterNativeStep();

        try {
            // A compact copy only contains committed data. Flushing first keeps staged changes from being
            // committed to the original right after the copy - they would then be overwritten by the
            // atomic replace and lost.
            this.flushChangesInternal();

            this.env.copy(path.toFile(), CopyFlags.MDB_CP_COMPACT);

            // Staging does not take the write lock, so a change may have arrived while the copy was running.
            // It is in neither the copy nor the original snapshot; fail instead of letting the caller replace
            // the original with a copy that is missing it.
            if (this.stagedChanges.get() != this.committedChanges.get()) {
                throw new IllegalStateException("Changes were staged while the database was being copied");
            }
        } finally {
            this.exitNativeStep();
            this.lock.writeLock()
                    .unlock();
        }
    }

    public List<Stat> getStats() {
        this.lock.readLock()
                .lock();

        try {
            return this.databases.values().stream()
                    .map(KVDatabase::getStats)
                    .toList();
        } finally {
            this.lock.readLock()
                    .unlock();
        }
    }

    /**
     * Variant of {@link #getStats()} for the F3 overlay: never blocks the caller and never throws.
     * <p>
     * The render thread used to wait on the read lock, so a commit (or a whole {@link #close()}) froze the
     * client for its full duration. A debug overlay can simply skip a frame instead.
     * <p>
     * The closed check can NOT rely on the one below alone: {@link #close()} claims the instance
     * ({@code closed.compareAndSet}) <em>before</em> it takes the write lock, so a reader that already holds the
     * read lock can see {@code closed() == true} even though nothing has been dismantled yet. Calling
     * {@code KVDatabase.getStats()} in that window raised an {@code IllegalStateException} straight into the
     * render thread, which the client turns into a crash report. {@code KVDatabase.tryGetStats()} answers
     * "unavailable" for exactly this case, and its results are filtered so a partially torn-down instance still
     * yields whatever it could read.
     */
    public List<Stat> tryGetStats() {
        if (!this.lock.readLock()
                .tryLock()) {
            return List.of();
        }

        try {
            if (this.closed.get() || this.env.isClosed()) {
                return List.of();
            }

            final java.util.List<Stat> stats = new java.util.ArrayList<>(this.databases.size());

            for (final KVDatabase<?, ?> database : this.databases.values()) {
                final Stat stat = database.tryGetStats();

                if (stat != null) {
                    stats.add(stat);
                }
            }

            return List.copyOf(stats);
        } catch (final Throwable unavailable) {
            // Nothing on this path may reach the render thread as an exception.
            return List.of();
        } finally {
            this.lock.readLock()
                    .unlock();
        }
    }

    public ReentrantReadWriteLock getLock() {
        return this.lock;
    }

    public Path databasePath() {
        return this.databasePath;
    }

    public boolean closed() {
        // True as soon as the teardown was claimed, not only once the native environment is gone: an instance
        // that is half closed must never be handed out to a new user.
        return this.closed.get() || this.env.isClosed();
    }

    /**
     * @return whether the native environment was really closed. {@code false} on a {@link #closed()} instance
     * means the teardown failed, i.e. the database file may still be mapped.
     */
    public boolean teardownComplete() {
        return this.teardownComplete;
    }

    /**
     * @return whether the final commit in {@link #close()} failed. Callers that were holding staged writes must
     * treat this as a failure of their whole operation instead of reporting success.
     */
    public boolean closeFlushFailed() {
        return this.closeFlushFailed;
    }

    /**
     * A liveness counter for {@code CesiumMod.waitForTeardown}, advanced at the START of each commit attempt.
     * <p>
     * This is deliberately NOT {@link #committedChanges}: that counter only moves when a commit FINISHES, so a
     * single large commit on a slow disk - exactly the case a fixed timeout would kill - leaves it frozen for the
     * whole flush. The heartbeat advances before the native call, so a waiter can tell "still committing" from
     * "genuinely stuck".
     */
    public long commitHeartbeat() {
        return this.commitHeartbeat.get();
    }

    /** Non-zero while a native step (commit / map grow / lock wait / env.close) is executing. */
    public long nativeStepStartMillis() {
        return this.nativeStepStartMillis.get();
    }

    /**
     * Marks a native step / teardown as active. Depth-counted so a flush running concurrently with (or inside)
     * close() can never clear the closer's marker by resetting the shared value to 0 in its own finally.
     */
    private void enterNativeStep() {
        synchronized (this.nativeStepLock) {
            if (this.nativeStepDepth++ == 0) {
                this.nativeStepStartMillis.set(System.currentTimeMillis());
            }
        }
    }

    private void exitNativeStep() {
        synchronized (this.nativeStepLock) {
            if (--this.nativeStepDepth == 0) {
                this.nativeStepStartMillis.set(0L);
            }
        }
    }

    public void close() {
        // Environments are shared per database file (see CesiumMod.openDB), so more than one holder may try
        // to close the same instance; only the first close flushes and dismantles it.
        if (!this.closed.compareAndSet(false, true)) {
            return;
        }

        // The whole teardown runs under the write lock: a flush or a read transaction that already passed its
        // own "is it closed?" check must not touch the native environment while it is being dismantled
        // (lmdbjava turns that into AlreadyClosedException, and it used to be a plain race). Keep the liveness
        // marker active for the entire teardown (lock wait, final flush, env.close), and let nested/other native
        // steps share it by depth instead of overwriting it.
        this.enterNativeStep();

        try {
            this.lock.writeLock()
                    .lock();
        } catch (final Throwable lockFailure) {
            this.exitNativeStep();
            throw lockFailure;
        }

        try {
            // Stop accepting new staged changes before the final commit. stageChange does not take the write
            // lock, so without this seal a write could land after prepareCommit() had drained `pending` - no
            // later flush exists to pick it up, and it would be lost without any report.
            for (final KVDatabase<?, ?> database : this.databases.values()) {
                database.sealStaging();
            }

            // One last flush so staged writes are not lost. A failure here is reported but must NOT skip the
            // teardown below: leaving the environment open keeps the database file memory-mapped, and every
            // later open of that file then fails with ERROR_USER_MAPPED_FILE (1224) on Windows.
            try {
                this.flushChangesInternal();
            } catch (final Throwable t) {
                this.closeFlushFailed = true;
                LOGGER.error("Final flush of the LMDB environment failed; {} change(s) are lost", this.stagedChanges.get() - this.committedChanges.get(), t);
            }

            // Sealing makes this impossible - but if a future change breaks that invariant, report it instead
            // of closing the environment over uncommitted data.
            if (!this.closeFlushFailed && this.stagedChanges.get() != this.committedChanges.get()) {
                this.closeFlushFailed = true;
                LOGGER.error("{} change(s) were not committed while closing the LMDB environment", this.stagedChanges.get() - this.committedChanges.get());
            }

            // L3 (documented, not changed): a database handle that fails to close is logged and the
            // environment is still closed. Closing the environment is what actually releases the memory
            // mapping, which is the failure that matters (Windows then refuses to reopen or move the
            // world folder); an unclosed DBI handle alone leaves no mapped file behind.
            for (final KVDatabase<?, ?> database : this.databases.values()) {
                try {
                    database.close();
                } catch (final Throwable t) {
                    LOGGER.warn("Failed to close a database handle while shutting down the environment", t);
                }
            }

            try {
                this.env.close();
                this.teardownComplete = true;
            } catch (final Throwable t) {
                LOGGER.error("Failed to close the LMDB environment; its file stays mapped until the process exits", t);
            }
        } finally {
            this.lock.writeLock()
                    .unlock();
            this.exitNativeStep();
        }
    }
}
