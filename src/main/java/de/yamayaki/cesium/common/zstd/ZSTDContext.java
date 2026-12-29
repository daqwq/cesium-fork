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
 * Per-thread native zstd contexts owned by {@link ZSTDCompressor}. Package-private on purpose: every instance
 * belongs to exactly one thread (it lives in the compressor's {@code ThreadLocal}), and the cleaner below
 * relies on that thread-confinement - a shared instance would let the cleaner close a context another thread
 * is currently using.
 */
class ZSTDContext {
    /**
     * Native zstd contexts own memory outside the Java heap and are only released by {@code close()}; the
     * zstd-jni context classes have no finalizer. A {@code ZSTDContext} is stored in
     * {@link ZSTDCompressor}'s {@link ThreadLocal}, i.e. one instance belongs to exactly one thread: a
     * long-lived server or IO thread keeps its contexts on purpose, but a short-lived thread (a maintenance
     * worker, a replaced executor thread) would leave its native contexts allocated for the rest of the
     * process. The cleaner runs once the owning thread's ThreadLocal value becomes unreachable, which happens
     * when that thread dies; it never runs for a live thread, so no context is closed while in use.
     */
    private static final Cleaner CLEANER = Cleaner.create();

    private final State state = new State();
    private final Cleaner.Cleanable cleanable;

    private final ThreadLocal<ZstdCompressCtx> compressCtx = ThreadLocal.withInitial(this::compressCtx);
    private final ThreadLocal<Long2ObjectMap<ZstdDecompressCtx>> decompressCtx = ThreadLocal.withInitial(this::decompressCtx);

    private final boolean usesDictionary;
    private final int compressionLevel;
    private final ZSTDDictionary dictionary;

    public ZSTDContext(final boolean usesDictionary, final int compressionLevel, final ZSTDDictionary dictionary) {
        this.usesDictionary = usesDictionary;
        this.compressionLevel = compressionLevel;
        this.dictionary = dictionary;

        // The registration itself must not keep `this` reachable: `state` holds only the native contexts, and
        // `this` holds `state`, so the Cleaner's phantom reference is the only link the other way around.
        this.cleanable = CLEANER.register(this, this.state);
    }

    private ZstdCompressCtx compressCtx() {
        final ZstdCompressCtx ctx = new ZstdCompressCtx();
        ctx.setLevel(this.compressionLevel);

        if (this.usesDictionary) {
            ctx.loadDict(this.dictionary.compressDictionary());
        }

        this.state.add(ctx);

        return ctx;
    }

    private Long2ObjectMap<ZstdDecompressCtx> decompressCtx() {
        final Long2ObjectMap<ZstdDecompressCtx> map = new Long2ObjectArrayMap<>();

        for (final long dictId : this.dictionary.dictionaries()) {
            final ZstdDecompressCtx ctx = new ZstdDecompressCtx();
            ctx.loadDict(this.dictionary.decompressDictionary(dictId));

            this.state.add(ctx);
            map.put(dictId, ctx);
        }

        final ZstdDecompressCtx plain = new ZstdDecompressCtx();
        this.state.add(plain);
        map.put(0, plain);

        return map;
    }

    public ZstdCompressCtx compress() {
        // The dictionary can be released while this thread still holds a warmed context that loaded it. The
        // native context then points at freed memory, and the next compress() is a use-after-free inside the JNI
        // layer (observed as EXCEPTION_ACCESS_VIOLATION in libzstd-jni) - not a Java exception that could be
        // caught. Checking on every call is what makes the "released" guard real; checking only when the context
        // is first created left every already-warmed thread unprotected.
        this.requireDictionary();

        return this.compressCtx.get();
    }

    public @NotNull ZstdDecompressCtx decompress(final long dictId) {
        this.requireDictionary();

        final Long2ObjectMap<ZstdDecompressCtx> map = this.decompressCtx.get();
        final ZstdDecompressCtx ctx = map.get(dictId);

        if (ctx == null) {
            throw new RuntimeException("Could not find context for dictionary with id " + dictId);
        }

        return ctx;
    }

    /** Refuses to touch native contexts whose dictionary was released. See {@link #compress()}. */
    private void requireDictionary() {
        if (this.usesDictionary && this.dictionary.released()) {
            throw new IllegalStateException("The zstd dictionaries of this compressor were already released; "
                    + "no further compression or decompression is possible");
        }
    }

    /**
     * Holds the native contexts so the cleaner can reach them without referencing the {@code ZSTDContext}
     * itself. Only the owning thread adds entries while it is alive, and the cleaner only runs after the owner
     * released the context; the methods are still synchronized so that a future change of the ownership model
     * cannot reintroduce lost updates or a close racing a live use.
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
