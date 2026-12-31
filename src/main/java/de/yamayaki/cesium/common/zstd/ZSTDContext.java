package de.yamayaki.cesium.common.zstd;

import com.github.luben.zstd.ZstdCompressCtx;
import com.github.luben.zstd.ZstdDecompressCtx;
import it.unimi.dsi.fastutil.longs.Long2ObjectArrayMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import org.jetbrains.annotations.NotNull;

import java.lang.ref.Cleaner;
import java.util.ArrayList;
import java.util.List;

/**
 * Native zstd contexts owned by {@link ZSTDCompressor}. Package-private on purpose: the compressor lends one
 * context to one caller at a time ({@code acquireContext}/{@code releaseContext}), so a native handle is never
 * used from two threads at once, and a context the compressor drops is closed through {@link #close()}.
 * <p>
 * Up to R72 the contexts lived in thread locals - fine for the long-lived server and IO threads, but the C2ME
 * compatibility path runs every record on a new virtual thread, and each of those built (and, until a garbage
 * collection, kept) its own contexts. Lending them from a small pool bounds the native memory no matter how
 * many threads come and go. The native contexts are created on first use of each kind, so a read never pays
 * for a compression context and a frame without a dictionary never pays for a dictionary context.
 */
class ZSTDContext implements AutoCloseable {
    /**
     * Native zstd contexts own memory outside the Java heap and are only released by {@code close()}; the
     * zstd-jni context classes have no finalizer. Every context is registered in {@link #state} the moment it
     * is created, so both {@link #close()} (a dropped pooled context) and the {@link Cleaner} (this object became
     * unreachable, e.g. with its compressor) release all of them. {@code state} never references this object.
     */
    private static final Cleaner CLEANER = Cleaner.create();

    private final State state = new State();
    private final Cleaner.Cleanable cleanable;

    /** Created on the first compression; guarded by this context's monitor. */
    private ZstdCompressCtx compressCtx;

    /** Decompression context per dictionary id (0 = frames without a dictionary), created on first use. */
    private Long2ObjectMap<ZstdDecompressCtx> decompressCtx;

    private final boolean usesDictionary;
    private final int compressionLevel;
    private final ZSTDDictionary dictionary;

    ZSTDContext(final boolean usesDictionary, final int compressionLevel, final ZSTDDictionary dictionary) {
        this.usesDictionary = usesDictionary;
        this.compressionLevel = compressionLevel;
        this.dictionary = dictionary;

        // The registration itself must not keep `this` reachable: `state` holds only the native contexts, and
        // `this` holds `state`, so the Cleaner's phantom reference is the only link the other way around.
        this.cleanable = CLEANER.register(this, this.state);
    }

    /**
     * Only called by the thread this context is lent to; the monitor serialises the lazy creation with
     * {@link #close()}, which another thread may request when the pool is full.
     */
    synchronized ZstdCompressCtx compress() {
        // The dictionary can be released while a context still holds one that loaded it. The native context then
        // points at freed memory, and the next compress() is a use-after-free inside the JNI layer (observed as
        // EXCEPTION_ACCESS_VIOLATION in libzstd-jni) - not a Java exception that could be caught. Checking on every
        // call is what makes the "released" guard real.
        this.requireDictionary();

        if (this.compressCtx == null) {
            final ZstdCompressCtx ctx = new ZstdCompressCtx();

            // Registered before anything is configured: a failing setLevel/loadDict must not leak the context.
            this.state.add(ctx);

            ctx.setLevel(this.compressionLevel);

            // R72: every stored frame carries its XXH64 content checksum. LMDB pages have no checksum of their own,
            // so a flipped bit inside a compressed block used to decode into different, valid NBT without any
            // sign; the decoder now rejects such a frame. Frames written before R72 carry no checksum and keep
            // decompressing unchanged (the checksum flag is part of each frame header).
            ctx.setChecksum(true);

            if (this.usesDictionary) {
                ctx.loadDict(this.dictionary.compressDictionary());
            }

            this.compressCtx = ctx;
        }

        return this.compressCtx;
    }

    /** See {@link #compress()}: only the borrowing thread calls this. */
    synchronized @NotNull ZstdDecompressCtx decompress(final long dictId) {
        this.requireDictionary();

        if (this.decompressCtx == null) {
            this.decompressCtx = new Long2ObjectArrayMap<>();
        }

        ZstdDecompressCtx ctx = this.decompressCtx.get(dictId);

        if (ctx == null) {
            if (dictId != 0 && !isKnownDictionary(this.dictionary.dictionaries(), dictId)) {
                throw new RuntimeException("Could not find context for dictionary with id " + dictId);
            }

            ctx = new ZstdDecompressCtx();
            this.state.add(ctx);

            if (dictId != 0) {
                ctx.loadDict(this.dictionary.decompressDictionary(dictId));
            }

            this.decompressCtx.put(dictId, ctx);
        }

        return ctx;
    }

    private static boolean isKnownDictionary(final long[] ids, final long id) {
        for (final long known : ids) {
            if (known == id) {
                return true;
            }
        }

        return false;
    }

    /** Refuses to touch native contexts whose dictionary was released. See {@link #compress()}. */
    private void requireDictionary() {
        if (this.usesDictionary && this.dictionary.released()) {
            throw new IllegalStateException("The zstd dictionaries of this compressor were already released; "
                    + "no further compression or decompression is possible");
        }
    }

    /**
     * Closes every native context now. The compressor calls it for a pooled context it does not keep; that
     * context is never lent out again. Idempotent: the cleaner may already have run.
     */
    @Override
    public void close() {
        this.cleanable.clean();
    }

    /**
     * Holds the native contexts so the cleaner can reach them without referencing the {@code ZSTDContext}
     * itself. A context is added right after it was created and only while this object is alive; close() (from
     * the borrowing thread or the cleaner thread) is the only other accessor, hence the synchronization.
     */
    private static final class State implements Runnable {
        private final List<AutoCloseable> contexts = new ArrayList<>();

        synchronized void add(final AutoCloseable context) {
            this.contexts.add(context);
        }

        @Override
        public synchronized void run() {
            for (final AutoCloseable context : this.contexts) {
                try {
                    context.close();
                } catch (final Throwable ignored) {
                    // Nothing useful can be reported from the cleaner thread; the OS reclaims at exit anyway.
                }
            }

            this.contexts.clear();
        }
    }
}
