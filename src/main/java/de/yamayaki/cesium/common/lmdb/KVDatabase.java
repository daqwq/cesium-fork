package de.yamayaki.cesium.common.lmdb;

import de.yamayaki.cesium.api.ISerializer.KeySerializer;
import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.api.ICompressor;
import de.yamayaki.cesium.api.IScannable;
import de.yamayaki.cesium.api.ISerializer;
import de.yamayaki.cesium.common.DefaultCompressors;
import de.yamayaki.cesium.common.DefaultSerializers;
import de.yamayaki.cesium.common.Throwables;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lmdbjava.Cursor;
import org.lmdbjava.Dbi;
import org.lmdbjava.DbiFlags;
import org.lmdbjava.Env;
import org.lmdbjava.Stat;
import org.lmdbjava.Txn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class KVDatabase<K, V> {
    private static final Logger LOGGER = LoggerFactory.getLogger(KVDatabase.class);

    /**
     * Result of a pending-write lookup. {@code staged} distinguishes "the key has a pending change" from
     * "there is no pending change"; a staged deletion has {@code staged == true} and a {@code null} value.
     */
    public record StagedValue<V>(boolean staged, V value) {
    }

    private final Object2ReferenceMap<K, byte[]> pending = new Object2ReferenceOpenHashMap<>();
    private final Object2ReferenceMap<K, byte[]> snapshot = new Object2ReferenceOpenHashMap<>();

    /**
     * Set by {@link LMDBInstance#close()} before its final commit. From then on no change may be staged any
     * more: the final commit takes its snapshot right after, and nothing flushes afterwards, so a value that
     * landed in {@code pending} later would be lost without a trace.
     */
    private boolean sealing = false;

    /**
     * Set while the staged values are being written to disk. The values that are on their way
     * are not in {@code pending} any more and the committed value is still the old one, so the
     * write-skip check can not tell what the key will hold and must not skip anything.
     */
    private boolean committing = false;

    private final LMDBInstance storage;

    private final Env<byte[]> env;
    private final Dbi<byte[]> dbi;

    private final KeySerializer<K> keySerializer;
    private final ISerializer<V> valueSerializer;

    private final ICompressor compressor;

    private final String specName;

    public KVDatabase(final LMDBInstance storage, final DatabaseSpec<K, V> spec, final boolean isUncompressed) {
        this(storage, spec, isUncompressed, true);
    }

    /**
     * @param create when {@code true}, create the named sub-database if missing (targets / normal world opens);
     *               when {@code false} (read-only conversion source), never create a missing sub-database - open
     *               with a read-only Dbi handle and let {@code MDB_NOTFOUND} surface so the conversion can refuse
     *               instead of inventing an empty bucket that MIRROR would mirror as deletions (R46-10).
     */
    public KVDatabase(final LMDBInstance storage, final DatabaseSpec<K, V> spec, final boolean isUncompressed, final boolean create) {
        this.storage = storage;
        this.specName = spec.name();

        this.env = this.storage.env;

        Dbi<byte[]> openedDbi;
        try {
            openedDbi = create
                    ? this.env.openDbi(spec.name(), DbiFlags.MDB_CREATE)
                    : this.env.openDbi(spec.name());
        } catch (final org.lmdbjava.LmdbException failure) {
            if (!(failure instanceof Dbi.KeyNotFoundException)) {
                // Any other LMDB failure while opening the sub-database (invalid file, version mismatch, too many
                // databases, a damaged page) is NOT a missing sub-database. It used to be reported as one (R72),
                // which sent the user after a restore or a re-conversion for what is an unreadable file; such a
                // failure now propagates with the library's own description.
                throw failure;
            }

            // MDB_NOTFOUND without MDB_CREATE: the named sub-database does not exist in the source file.
            throw new IllegalStateException("The Cesium database " + this.storage.databasePath()
                    + " is missing its required named sub-database '" + spec.name() + "' (LMDB " + failure.getMessage()
                    + "). Refusing to treat a missing sub-database as an empty one, because a Cesium -> Anvil (MIRROR) "
                    + "export would then delete every Anvil record in that bucket. Restore the database from a backup "
                    + "or convert again from the Anvil source.", failure);
        }

        this.dbi = openedDbi;

        // Everything below can throw, and the Dbi handle is already allocated: an abandoned handle keeps the
        // database open inside the environment, and nothing holds a reference to this half-built object to close
        // it later (LMDBInstance only records KVDatabases whose constructor returned). Close it here so a bad
        // spec leaks nothing.
        try {
            final ISerializer<K> keySerializer = DefaultSerializers.getSerializer(spec.key());

            if(!(keySerializer instanceof KeySerializer<K> kSerializer)) {
                throw new IllegalArgumentException("Invalid KeySerializer for type: " + spec.key().getName());
            }

            this.keySerializer = kSerializer;

            this.valueSerializer = DefaultSerializers.getSerializer(spec.value());

            this.compressor = isUncompressed ? DefaultCompressors.NONE : DefaultCompressors.ZSTD;
        } catch (final Throwable failure) {
            try {
                this.dbi.close();
            } catch (final Throwable closeFailure) {
                Throwables.addSuppressedQuietly(failure, closeFailure);
            }

            throw failure;
        }
    }

    /**
     * Reads the current logical value: a staged (or in-flight commit snapshot) change wins over the committed
     * row, so reads after a {@code store} do not roll back while the async LMDB commit is still pending.
     */
    public V getValue(K key) {
        final StagedValue<V> staged = this.getStagedValue(key);

        if (staged.staged()) {
            return staged.value();
        }

        byte[] buf = this.getValueRaw(key);

        if (buf == null) {
            return null;
        }

        try {
            return this.valueSerializer.deserialize(buf);
        } catch (final Throwable unreadable) {
            // L14: Throwable, not Exception - a corrupt value whose declared sizes are huge allocates
            // gigabytes (OutOfMemoryError) or nests deeply (StackOverflowError). Both must be reported as
            // unreadable, not escape to the caller's thread.
            this.quarantine(key, buf, unreadable);

            throw new CorruptDataException("Failed to deserialize value for key " + key + " in '" + this.specName + "'", unreadable);
        }
    }

    /**
     * Returns the value of a key that is staged but not committed yet, so an IOWorker can serve a
     * read-after-write before the next flush. A value in the commit snapshot also counts as visible while the
     * commit is in flight: it has left {@code pending} but the committed row still holds the previous value.
     */
    public StagedValue<V> getStagedValue(final K key) {
        if (this.storage.closed()) {
            // After close() the committed read already answers null; do not keep serving uncommitted pending
            // values (for example restored by a failed final commit's rollback) from a dismantled environment.
            return new StagedValue<>(false, null);
        }

        final byte[] compressed;

        synchronized (this.pending) {
            if (this.pending.containsKey(key)) {
                compressed = this.pending.get(key);
            } else if (this.committing && this.snapshot.containsKey(key)) {
                compressed = this.snapshot.get(key);
            } else {
                return new StagedValue<>(false, null);
            }
        }

        if (compressed == null) {
            return new StagedValue<>(true, null);
        }

        try {
            return new StagedValue<>(true, this.valueSerializer.deserialize(this.compressor.decompress(compressed)));
        } catch (final Throwable unreadable) {
            throw new CorruptDataException("Failed to decode staged value for key " + key + " in '" + this.specName + "'", unreadable);
        }
    }

    /**
     * Streaming-scan the staged value of {@code key} if there is one. Returns {@code false} when the key has no
     * pending change (the caller should fall back to the committed value); returns {@code true} when the scan was
     * handled, including a staged deletion (nothing to scan).
     */
    @SuppressWarnings("unchecked")
    public <T> boolean scanStaged(final K key, final T scanner) {
        if (!(this.valueSerializer instanceof IScannable<?>)) {
            throw new IllegalStateException("Value type of '" + this.specName + "' is not scannable: " + this.valueSerializer.getClass().getName());
        }

        if (this.storage.closed()) {
            return false;
        }

        final byte[] compressed;

        synchronized (this.pending) {
            if (this.pending.containsKey(key)) {
                compressed = this.pending.get(key);
            } else if (this.committing && this.snapshot.containsKey(key)) {
                compressed = this.snapshot.get(key);
            } else {
                return false;
            }
        }

        if (compressed == null) {
            return true;
        }

        final byte[] bytes;

        try {
            bytes = this.compressor.decompress(compressed);
        } catch (final Throwable unreadable) {
            throw new CorruptDataException("Failed to decode staged value for key " + key + " in '" + this.specName + "'", unreadable);
        }

        try {
            ((IScannable<T>) this.valueSerializer).scan(bytes, scanner);
        } catch (final Throwable ex) {
            throw new CorruptDataException("Failed to scan staged value for key " + key + " in '" + this.specName + "'", ex);
        }

        return true;
    }

    /**
     * Keeps the raw bytes of an undecodable value on disk before the error is reported.
     * <p>
     * Vanilla regenerates a chunk it can not read and then saves the new one over the same key, so without a
     * copy the original data would be gone for good. The files land in {@code <database>.corrupt/} next to the
     * database, one file per failed read.
     */
    private void quarantine(final K key, final byte @Nullable [] raw, final Throwable cause) {
        if (raw == null) {
            return;
        }

        try {
            final Path databasePath = this.storage.databasePath();
            final Path directory = databasePath.resolveSibling(databasePath.getFileName() + ".corrupt");

            Files.createDirectories(directory);

            // The name is derived from the key AND the payload: a corrupt entry that is read again (chunk
            // regeneration queries it repeatedly) then maps to the same file instead of adding one more copy
            // per read, which used to grow the directory without any bound.
            final Path target = directory.resolve(this.specName + "-" + toHex(this.keySerializer.serialize(key)) + "-" + digestHex(raw) + ".bin");

            // R76: write the quarantine copy through a unique temp file, force it to disk and atomically move it
            // into the content-derived target name. Plain Files.write(CREATE_NEW) is not atomic: a crash or short
            // write could leave a partial file at that name, and every later read kept the truncated copy because
            // CREATE_NEW saw the name was taken. Re-running the read now replaces any existing copy with the
            // complete bytes atomically (same key + same payload digest means the same bytes).
            final Path temp = Files.createTempFile(directory, target.getFileName().toString() + ".", ".tmp");

            try {
                try (final FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING)) {
                    final ByteBuffer buffer = ByteBuffer.wrap(raw);

                    while (buffer.hasRemaining()) {
                        channel.write(buffer);
                    }

                    channel.force(true);
                }

                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (final AtomicMoveNotSupportedException notAtomic) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }

                try (final FileChannel directoryChannel = FileChannel.open(directory, StandardOpenOption.READ)) {
                    directoryChannel.force(true);
                } catch (final IOException | RuntimeException ignored) {
                    // Best effort: Windows cannot open a directory channel; the quarantine bytes are forced.
                }
            } finally {
                try {
                    Files.deleteIfExists(temp);
                } catch (final IOException ignored) {
                    // Best effort cleanup; the target copy is already durable.
                }
            }

            LOGGER.error("Unreadable value for key {} in '{}'; the raw bytes were kept at {}", key, this.specName, target, cause);
        } catch (final Throwable t) {
            // Quarantining must never mask the original problem.
            LOGGER.error("Unreadable value for key {} in '{}' and it could not be set aside", key, this.specName, cause);
            LOGGER.warn("Could not write the quarantine copy", t);
        }
    }

    private static String toHex(final byte[] bytes) {
        final StringBuilder builder = new StringBuilder(bytes.length * 2);

        for (final byte b : bytes) {
            builder.append(Character.forDigit((b >> 4) & 0xF, 16));
            builder.append(Character.forDigit(b & 0xF, 16));
        }

        return builder.toString();
    }

    /** Short content hash for quarantine file names; 16 hex chars are plenty to separate distinct payloads. */
    private static String digestHex(final byte[] bytes) {
        final byte[] digest;

        try {
            digest = MessageDigest.getInstance("SHA-256")
                    .digest(bytes);
        } catch (final NoSuchAlgorithmException e) {
            // SHA-256 is mandatory for every Java platform; this is unreachable in practice.
            return "h" + Integer.toHexString(Arrays.hashCode(bytes));
        }

        final StringBuilder builder = new StringBuilder(16);

        for (int i = 0; i < 8; i++) {
            builder.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
            builder.append(Character.forDigit(digest[i] & 0xF, 16));
        }

        return builder.toString();
    }

    public byte[] getValueRaw(final K key) {
        ReentrantReadWriteLock lock = this.storage.getLock();
        byte[] buf;

        lock.readLock()
                .lock();

        // The read transaction is scoped to the get: with PROXY_BA, `dbi.get` copies the value out of the
        // memory map into a heap byte[], so nothing that is used after this block still references the txn.
        // Leaving the txn open used to rely on lmdbjava/LMDB internals to never fill up the reader table.
        try {
            // Checked inside the lock: a close claims the instance before it takes the write lock, so a caller
            // that passed its own `closed()` check can still arrive here after the teardown finished. Opening a
            // read transaction on a closed environment raises AlreadyClosedException on an IO thread; vanilla
            // semantics for a read of a shutting-down store is "no data".
            if (this.storage.closed()) {
                return null;
            }

            try (final Txn<byte[]> txn = this.env.txnRead()) {
                buf = this.dbi.get(txn, this.keySerializer.serialize(key));
            } catch (final org.lmdbjava.LmdbException unreadable) {
                // R72: a damaged page (or any other LMDB-level read failure) used to escape as a raw
                // LmdbException, which the IO worker treats as a hard failure instead of the "unreadable, skip"
                // category every other damaged record gets. There are no raw bytes to quarantine here; the record
                // is reported as corrupt like the others.
                LOGGER.error("LMDB could not read the value for key {} in '{}': {}", key, this.specName, unreadable.getMessage());

                throw new CorruptDataException("LMDB could not read the value for key " + key + " in '"
                        + this.specName + "' (" + unreadable.getMessage() + ")", unreadable);
            }
        } finally {
            lock.readLock()
                    .unlock();
        }

        if (buf == null) {
            return null;
        }

        try {
            return this.compressor.decompress(buf);
        } catch (final OutOfMemoryError oom) {
            // A frame that survived the structural checks can still ask for more memory than the heap has (the
            // size cap only bounds it, it does not guarantee it fits). An Error used to escape the quarantine
            // and the CorruptDataException contract, so a damaged value killed the IO thread that read the
            // chunk or the login instead of being reported as unreadable. Treat it like every other unreadable
            // value: keep the bytes, report a corrupt record, and let the caller skip it.
            this.quarantine(key, buf, oom);

            throw new CorruptDataException("Ran out of memory while decompressing the value for key " + key
                    + " in '" + this.specName + "' (" + buf.length + " stored bytes)", oom);
        } catch (final Throwable unreadable) {
            // L14: Throwable, not Exception - a corrupt frame that survives the structural checks can still
            // allocate more than the heap has (OutOfMemoryError) or nest deeper than the stack allows
            // (StackOverflowError). Both must be reported as an unreadable value, not escape to the IO thread.
            this.quarantine(key, buf, unreadable);

            throw new CorruptDataException("Failed to decompress value for key " + key + " in '" + this.specName + "'", unreadable);
        }
    }

    //idea by https://github.com/mo0dss/radon-fabric
    @SuppressWarnings("unchecked")
    public <T> void scan(K key, T scanner) {
        if (!(this.valueSerializer instanceof IScannable<?>)) {
            // Silently returning would make structure generation decide "no data" for a value type that simply
            // has no streaming parse path. Fail loudly instead; the call sites only register scannable types.
            throw new IllegalStateException("Value type of '" + this.specName + "' is not scannable: " + this.valueSerializer.getClass().getName());
        }

        if (this.scanStaged(key, scanner)) {
            return;
        }

        byte[] bytes = this.getValueRaw(key);

        if (bytes == null) {
            return;
        }

        try {
            ((IScannable<T>) this.valueSerializer).scan(bytes, scanner);
        } catch (final Throwable ex) {
            // L14: catch Throwable, not just Exception. A corrupt NBT whose declared sizes are huge makes
            // the parser allocate gigabytes (OutOfMemoryError) or nest deeply (StackOverflowError) - both
            // are Errors, and letting them escape here would kill the IO thread instead of being reported
            // as an unreadable value (the quarantine below keeps the raw bytes either way).
            this.quarantine(key, bytes, ex);

            throw new CorruptDataException("Failed to scan value for key " + key + " in '" + this.specName + "'", ex);
        }
    }

    public void stageChange(K key, V value) {
        this.tryStageChange(key, value);
    }

    /**
     * Stages a change unless staging has been sealed (or the environment closed). Returns {@code false} only when
     * the write was rejected by shutdown, letting callers that report write completion to fail the future instead
     * of silently claiming success. Identical-value no-op writes count as accepted.
     */
    public boolean tryStageChange(K key, V value) {
        try {
            byte[] data = null;

            if (value != null) {
                data = this.valueSerializer.serialize(value);

                // World entry re-saves every loaded persistent chunk and every autosave re-saves every
                // loaded chunk (plus player/advancement/stats records), even when nothing changed.
                // Re-serialization is deterministic - the stored bytes are exactly what this serializer
                // produces - so an identical value means the write would re-compress the same payload
                // and commit a copy-on-write rewrite of data that is already stored: zstd CPU and LMDB
                // churn for a no-op. Skip it; a changed value, a new key and a deletion fall through.
                if (this.isCurrentValueIdentical(key, data)) {
                    return true;
                }
            }

            return this.stageChangeRawInternal(key, data);
        } catch (IOException e) {
            throw new RuntimeException("Couldn't serialize value", e);
        }
    }

    /**
     * Whether {@code uncompressed} is byte-for-byte the value this key currently holds, so that
     * writing it would change nothing.
     * <p>
     * The value in effect is not always the committed one. A change that was staged but not
     * committed yet is what the next commit will write, and this check has to compare against
     * that value: comparing only against the committed one made a write that reverts a key to
     * its committed value look like a no-op, so the change that was already staged was
     * committed instead and the revert was lost. A staged delete counts as "the key holds
     * nothing", so writing a value over it is a real change.
     * <p>
     * While a commit is in flight the staged values are on their way to disk and the committed
     * value is not yet up to date, so nothing can be compared reliably. The write is then always
     * performed; that window is short and it costs one redundant compression.
     * <p>
     * Best effort by contract: any failure to read the current value - a damaged record, or the
     * environment being torn down mid-check - answers "different" so the write always proceeds.
     * Overwriting a corrupt value must stay possible (the failed read quarantines the old bytes),
     * and a write that races a close is still rejected by the sealing check in stageChangeRaw.
     */
    private boolean isCurrentValueIdentical(final K key, final byte[] uncompressed) {
        final boolean staged;
        final byte[] stagedCompressed;

        synchronized (this.pending) {
            staged = this.pending.containsKey(key);
            stagedCompressed = staged ? this.pending.get(key) : null;

            if (!staged && this.committing) {
                // The values that are on their way to disk are not visible in `pending` any more, and
                // the committed value is still the old one: the key may be about to change, so this
                // write must not be skipped.
                return false;
            }
        }

        if (staged) {
            if (stagedCompressed == null) {
                // A delete is staged: the key will be gone, so writing a value is a real change.
                return false;
            }

            try {
                // The staged value is what the next commit will write, so it is the one to compare
                // against. Reading it back is much cheaper than the compression the write would cost.
                return Arrays.equals(uncompressed, this.compressor.decompress(stagedCompressed));
            } catch (final Throwable unreadable) {
                return false;
            }
        }

        try {
            return Arrays.equals(uncompressed, this.getValueRaw(key));
        } catch (final Throwable unreadable) {
            return false;
        }
    }

    public void stageChangeRaw(final K key, final byte[] value) {
        this.stageChangeRawInternal(key, value);
    }

    /**
     * Raw form of {@link #tryStageChange}: {@code false} only when the write was rejected by shutdown, so a
     * caller that reports write completion can fail instead of silently claiming success.
     */
    public boolean tryStageChangeRaw(final K key, final byte[] value) {
        return this.stageChangeRawInternal(key, value);
    }

    /** Name of the stored specification, for diagnostics. */
    public String specName() {
        return this.specName;
    }

    private boolean stageChangeRawInternal(final K key, final byte[] value) {
        byte[] data = null;

        if (value != null) {
            data = this.compressor.compress(value);
        }

        boolean accepted;

        synchronized (this.pending) {
            accepted = !this.sealing && !this.storage.closed();

            if (accepted) {
                this.pending.put(key, data);

                // Registered inside the monitor: close() seals staging under the same monitor, so it can never
                // see a value in `pending` that the generation counter does not cover yet (that used to let
                // the final commit return early and drop the write without any report).
                this.storage.stagedChanges.incrementAndGet();
            }
        }

        if (!accepted) {
            // The environment is being torn down. This is the narrow window in which a write that already
            // passed its own `closed()` check can still arrive; say so instead of losing it silently.
            LOGGER.error("Rejecting a change for '{}' because the database is shutting down; this write is lost", this.specName);
        }

        return accepted;
    }

    /**
     * Forbids any further staging. Called from {@link LMDBInstance#close()} while it holds the instance write
     * lock and just before the final commit.
     */
    void sealStaging() {
        synchronized (this.pending) {
            this.sealing = true;
        }
    }

    /**
     * Enumerates the keys of this database.
     * <p>
     * Contract (L2): the returned cursor holds this database's read lock - and the read transaction it was
     * opened on - until it is closed. It MUST be closed (try-with-resources); a leaked cursor never
     * releases the lock, and {@code close()} of the database then blocks on that lock forever. Every
     * caller in this mod uses try-with-resources; a future caller must do the same.
     */
    public SerializingCursor<K> getIterator() {
        // The cursor keeps a read transaction (and its view of the memory map) alive until it is closed, so it
        // must also hold the read lock for that whole time: otherwise a concurrent close() can dismantle the
        // environment under an iteration that is still running.
        final ReentrantReadWriteLock lock = this.storage.getLock();
        lock.readLock()
                .lock();

        // Same rule as getValueRaw(): a read that arrives after the teardown is "no data", not an exception.
        // Checked inside the lock so it can not race close(). Enumeration callers (conversion, key listing)
        // have no entries to work with on a closed database.
        if (this.storage.closed()) {
            lock.readLock()
                    .unlock();

            return SerializingCursor.empty();
        }

        Txn<byte[]> txn = null;
        Cursor<byte[]> cursor = null;

        try {
            txn = this.env.txnRead();
            cursor = this.dbi.openCursor(txn);

            return new SerializingCursor<>(txn, cursor, this.keySerializer, lock.readLock());
        } catch (final Throwable t) {
            // Creating the cursor (or its first page lookup in the SerializingCursor constructor) can fail on a
            // damaged database. Everything created up to that point still has to be closed: an abandoned read
            // transaction keeps a reader slot and the old snapshot alive, and the released lock would then let
            // close()/setMapSize run over it.
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (final Throwable ignored) {
                }
            }

            if (txn != null) {
                try {
                    txn.close();
                } catch (final Throwable ignored) {
                }
            }

            lock.readLock()
                    .unlock();

            throw t;
        }
    }

    public Stat getStats() {
        // L6: a read on a closed environment raises AlreadyClosedException. The F3 path uses tryGetStats()
        // (which never blocks and checks closed under the lock); this variant is for callers that already
        // hold the read lock, but check anyway so a misuse fails here instead of inside the JNI call.
        if (this.storage.closed()) {
            throw new IllegalStateException("Statistics were requested for a closed database: " + this.specName);
        }

        try (final Txn<byte[]> txn = this.env.txnRead()) {
            return this.dbi.stat(txn);
        }
    }

    /**
     * Statistics for a caller that must never see an exception - the F3 debug overlay.
     * <p>
     * {@link LMDBInstance#close()} claims the instance (sets its {@code closed} flag) BEFORE it takes the write
     * lock, so a reader that already holds the read lock can observe {@code closed() == true} while the
     * environment is still perfectly readable. {@link #getStats()} turns that into an
     * {@code IllegalStateException}, which on the render thread is a crash report rather than a missing debug
     * line. Answer "no statistics" instead; the overlay simply skips the frame.
     *
     * @return the statistics, or {@code null} when they can not be read right now
     */
    public @Nullable Stat tryGetStats() {
        if (this.storage.closed()) {
            return null;
        }

        try {
            if (this.storage.closed()) {
                return null;
            }

            try (final Txn<byte[]> txn = this.env.txnRead()) {
                return this.dbi.stat(txn);
            }
        } catch (final Throwable unavailable) {
            // A teardown that raced this read must not escape to the caller.
            return null;
        }
    }

    void prepareCommit() {
        synchronized (this.pending) {
            // The staged values leave `pending` here and are written to disk by addChanges(). Until
            // the commit finished, the key's value in effect is neither the committed one nor a
            // staged one, so the write-skip check must not skip anything (see `committing`).
            this.committing = true;
            this.snapshot.putAll(this.pending);
            this.pending.clear();
        }
    }

    void addChanges(Txn<byte[]> txn) {
        for (Object2ReferenceMap.Entry<K, byte[]> entry : this.snapshot.object2ReferenceEntrySet()) {
            this.dbiPutDelete(txn, entry.getKey(), entry.getValue());
        }
    }

    void cleanupCommit() {
        synchronized (this.pending) {
            this.snapshot.clear();
            // The committed value is up to date again, so the write-skip check can compare against it.
            this.committing = false;
        }
    }

    /**
     * Puts a batch whose commit failed back where it came from.
     * <p>
     * {@code prepareCommit} moves the staged values into {@code snapshot}. When the commit then gave up (the
     * map-size growth limit, a native failure) the batch stayed in {@code snapshot} with {@code committing} stuck
     * at {@code true}: the write-skip optimisation was disabled for the rest of the session, and the next
     * successful commit silently wrote a batch the caller had already been told had failed. Staging the values
     * again keeps the retry semantics ("the changes stay staged and will be retried") without that surprise.
     */
    void rollbackCommit() {
        synchronized (this.pending) {
            for (final Object2ReferenceMap.Entry<K, byte[]> entry : this.snapshot.object2ReferenceEntrySet()) {
                // A value staged after prepareCommit is newer than the one in the failed batch.
                this.pending.putIfAbsent(entry.getKey(), entry.getValue());
            }

            this.snapshot.clear();
            this.committing = false;
        }
    }

    private void dbiPutDelete(final Txn<byte[]> txn, final K key, final byte @Nullable [] value) {
        final byte[] serializedKey = this.keySerializer.serialize(key);

        if (value == null) {
            this.dbi.delete(txn, serializedKey);
        } else {
            this.dbi.put(txn, serializedKey, value);
        }
    }

    public void close() {
        this.dbi.close();
    }
}
