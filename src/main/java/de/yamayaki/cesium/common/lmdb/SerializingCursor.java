package de.yamayaki.cesium.common.lmdb;

import de.yamayaki.cesium.api.ISerializer.KeySerializer;
import de.yamayaki.cesium.common.Throwables;
import org.lmdbjava.Cursor;
import org.lmdbjava.Txn;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.locks.Lock;

/**
 * Wraps an LMDB cursor together with the read transaction it was opened on: the transaction is only valid for
 * as long as the cursor is iterating, so closing the cursor alone used to leak the (read) transaction.
 * <p>
 * It also holds the database's read lock for the same period - an iteration must keep the environment from
 * being dismantled by a concurrent close - and releases it in {@link #close()}.
 */
public class SerializingCursor<K> implements Iterator<K>, AutoCloseable {
    private final Txn<byte[]> txn;
    private final Cursor<byte[]> cursor;
    private final KeySerializer<K> serializer;
    private final Lock readLock;
    /** ReentrantReadWriteLock read locks can only be released by the thread that acquired them. */
    private final Thread ownerThread;

    private boolean hasNext;
    private boolean closed;

    private SerializingCursor() {
        // Empty cursor returned when the database is already closed; see KVDatabase.getIterator().
        this.txn = null;
        this.cursor = null;
        this.serializer = null;
        this.readLock = null;
        this.ownerThread = null;
        this.hasNext = false;
    }

    public SerializingCursor(final Txn<byte[]> txn, final Cursor<byte[]> cursor, final KeySerializer<K> serializer, final Lock readLock) {
        this.txn = txn;
        this.cursor = cursor;
        this.serializer = serializer;
        this.readLock = readLock;
        this.ownerThread = Thread.currentThread();

        try {
            this.hasNext = this.cursor.first();
        } catch (final RuntimeException unreadable) {
            // R75: positioning a cursor on a damaged page raises an LMDB-level exception; report it through the
            // corrupt-data path (getIterator closes the cursor/txn/read lock and rethrows this).
            throw new CorruptDataException("LMDB could not position a stored key cursor (" + unreadable.getMessage() + ")", unreadable);
        }
    }

    /** An exhausted cursor that holds no transaction and releases no lock. */
    public static <K> SerializingCursor<K> empty() {
        return new SerializingCursor<>();
    }

    @Override
    public boolean hasNext() {
        return this.hasNext;
    }

    @Override
    public K next() {
        // Iterator contract: next() on an exhausted cursor throws NoSuchElementException. It used to call
        // cursor.key() anyway, which either returned an arbitrary stale key or failed inside LMDB's JNI code.
        if (!this.hasNext) {
            throw new NoSuchElementException("No more keys in this cursor");
        }

        final byte[] rawKey;

        try {
            rawKey = this.cursor.key();
        } catch (final RuntimeException unreadable) {
            // R75: a damaged page/record can make LMDB itself fail while reading the key; classify it as corrupt
            // data like KVDatabase.getValueRaw does instead of escaping as a raw LmdbException that callers only
            // wrap into a generic "Could not iterate on cursor.".
            throw new CorruptDataException("LMDB could not read a stored key (" + unreadable.getMessage() + ")", unreadable);
        }

        final K key;

        try {
            if (rawKey == null) {
                // An existing cursor position must have a key; fail as corrupt data instead of NPE-ing inside
                // the error-message path below when rawKey.length is evaluated.
                throw new IllegalArgumentException("the cursor returned no key");
            }

            key = this.serializer.deserialize(rawKey);
        } catch (final RuntimeException malformedKey) {
            // R74: a corrupt key (for example a shortened record from a damaged LMDB page) used to surface as
            // a raw ArrayIndexOutOfBoundsException; report it as corrupt data with the raw key length.
            throw new CorruptDataException("A stored key could not be decoded ("
                    + (rawKey == null ? 0 : rawKey.length) + " byte(s): " + malformedKey.getMessage() + ")", malformedKey);
        }

        try {
            this.hasNext = this.cursor.next();
        } catch (final RuntimeException unreadable) {
            // R75: advancing to the next entry can hit the same damaged pages; classify it as corrupt data.
            throw new CorruptDataException("LMDB could not advance a stored key cursor (" + unreadable.getMessage() + ")", unreadable);
        }

        return key;
    }

    @Override
    public void close() throws Exception {
        if (!this.closed && this.ownerThread != null && Thread.currentThread() != this.ownerThread) {
            // Fail before closing the cursor/txn or setting closed=true: otherwise the non-owner unlock would
            // throw IllegalMonitorStateException while the real owner could never release its read lock again.
            throw new IllegalStateException("SerializingCursor is thread-confined: close it on the thread that opened it");
        }

        // Idempotent: a second close must not unlock a read lock this thread no longer holds (that used to end
        // in IllegalMonitorStateException and could mask the real failure in a finally block).
        if (this.closed || this.cursor == null) {
            this.closed = true;

            return;
        }

        this.closed = true;

        // L1: a cursor close failure must not be swallowed by the transaction close that follows it -
        // attach it as a suppressed exception so the caller sees both.
        //
        // The two closes are deliberately TWO sequential try blocks rather than one nested try/finally with a
        // shared catch. The previous version had the closing brace of the catch in the wrong place, which moved
        // `throw cursorFailure` outside its guard: a failing cursor.close() with a successful txn.close()
        // returned normally (the failure vanished), and a successful cursor.close() with a failing txn.close()
        // executed `throw cursorFailure` with a null, replacing the real exception with a NullPointerException.
        //
        // Both closes are also caught as Throwable, and the unlock sits in ONE outer finally. Catching only
        // Exception skipped the transaction close AND the unlock when a native close raised an Error
        // (UnsatisfiedLinkError from the JNI layer, OutOfMemoryError): the read lock would then be held for the
        // rest of the process, and LMDBInstance.close() blocks on that lock forever - the world never closes.
        try {
            Throwable cursorFailure = null;

            try {
                this.cursor.close();
            } catch (final Throwable unreadable) {
                cursorFailure = unreadable;
            }

            try {
                this.txn.close();
            } catch (final Throwable transactionFailure) {
                if (cursorFailure != null) {
                    Throwables.addSuppressedQuietly(transactionFailure, cursorFailure);
                }

                throw rethrow(transactionFailure);
            }

            // Only reached when the transaction closed cleanly: report a cursor failure that has no other carrier.
            if (cursorFailure != null) {
                throw rethrow(cursorFailure);
            }
        } finally {
            this.readLock.unlock();
        }
    }

    /**
     * Rethrows a captured {@link Throwable} while keeping this method's {@code throws Exception} contract.
     * <p>
     * {@code close()} may have caught an {@link Error} (a native close failure), which must not be wrapped into
     * a checked exception - it has to reach the caller as-is.
     */
    private static Exception rethrow(final Throwable failure) {
        if (failure instanceof Error error) {
            throw error;
        }

        if (failure instanceof Exception exception) {
            return exception;
        }

        return new RuntimeException(failure);
    }
}