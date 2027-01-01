package de.yamayaki.cesium.common.zstd;

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdDictCompress;
import com.github.luben.zstd.ZstdDictDecompress;
import de.yamayaki.cesium.CesiumMod;
import it.unimi.dsi.fastutil.longs.Long2ObjectArrayMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.Cleaner;

/**
 * Holds the native zstd dictionaries for both compression and decompression.
 * <p>
 * The process-wide singleton ({@code DefaultCompressors.ZSTD}) keeps its dictionaries for the whole process:
 * Fabric has no mod unload event, so that is the intended lifetime. Instances created elsewhere (tests,
 * tools, a future per-world compressor) must not depend on the OS to reclaim the native memory, so the
 * dictionaries are also released by a {@link Cleaner} once the instance becomes unreachable - and
 * {@link #close()} releases them immediately.
 */
public class ZSTDDictionary implements AutoCloseable {
    private static final String[] DICTIONARIES = new String[]{
            "1",
            "2"
    };

    private static final Cleaner CLEANER = Cleaner.create();

    private final long dictionaryToUse;
    private final State state = new State();
    private final Cleaner.Cleanable cleanable;

    public ZSTDDictionary(final int compressionLevel) {
        // Registered before loading: a partially loaded dictionary that makes the constructor throw must not
        // leak the native objects it already created.
        this.cleanable = CLEANER.register(this, this.state);

        this.dictionaryToUse = this.loadDictionaries(compressionLevel);
    }

    private long loadDictionaries(final int compressionLevel) {
        long dictionaryId = -1;

        for (final String dictionary : DICTIONARIES) {
            dictionaryId = this.loadDictionary(dictionary, compressionLevel);
        }

        return dictionaryId;
    }

    private long loadDictionary(final String name, final int compressionLevel) {
        try {
            final byte[] dictionary = this.loadFromResources(name);
            final long dictionaryId = Zstd.getDictIdFromDict(dictionary);

            final ZstdDictCompress dictCompress = new ZstdDictCompress(dictionary, compressionLevel);
            final ZstdDictDecompress dictDecompress;

            try {
                dictDecompress = new ZstdDictDecompress(dictionary);
            } catch (final Throwable secondFailure) {
                // R73: the compression dictionary was already allocated and is not registered anywhere yet; a
                // failing second native allocation must not leak it.
                closeQuietly(dictCompress, secondFailure);
                throw secondFailure;
            }

            try {
                this.state.add(dictionaryId, dictCompress, dictDecompress);
            } catch (final Throwable registrationFailure) {
                closeQuietly(dictDecompress, registrationFailure);
                closeQuietly(dictCompress, registrationFailure);
                throw registrationFailure;
            }

            return dictionaryId;
        } catch (final Throwable t) {
            throw new RuntimeException("Could not load dictionaries", t);
        }
    }

    private static void closeQuietly(final AutoCloseable resource, final Throwable primary) {
        try {
            resource.close();
        } catch (final Throwable closeFailure) {
            primary.addSuppressed(closeFailure);
        }
    }

    private byte[] loadFromResources(final String name) throws IOException {
        try (final InputStream inputStream = CesiumMod.class.getResourceAsStream("/cesium/dictionaries/" + name + ".zstd.dict")) {
            if (inputStream == null) {
                throw new IOException("Dictionary file not available: " + name);
            }

            return inputStream.readAllBytes();
        }
    }

    public long[] dictionaries() {
        return this.state.dictionaryIds();
    }

    /**
     * Whether {@link #close()} already released the native dictionaries. Callers that hold a warmed
     * {@code ZstdCompressCtx}/{@code ZstdDecompressCtx} must check this before every use: those contexts keep a
     * pointer to the freed dictionary, and using one after the release crashes the JVM inside the JNI layer.
     */
    public boolean released() {
        return this.state.released();
    }

    public ZstdDictCompress compressDictionary() {
        final ZstdDictCompress dictionary = this.state.compressDictionary(this.dictionaryToUse);

        if (dictionary == null) {
            throw new IllegalStateException("The compression dictionary of this ZSTDDictionary was already released");
        }

        return dictionary;
    }

    public ZstdDictDecompress decompressDictionary(final long id) {
        final ZstdDictDecompress dictionary = this.state.decompressDictionary(id);

        if (dictionary == null) {
            // Two different situations reach this point and they need different messages: an id that was never
            // loaded, and an instance whose close() already ran. Handing back the native object after close()
            // would be a use-after-free - the ZstdDictDecompress has been released, and the zstd-jni context
            // that loaded it keeps pointing at freed memory.
            throw new IllegalStateException(this.state.released()
                    ? "The dictionaries of this ZSTDDictionary were already released; id " + id + " is no longer usable"
                    : "Could not find dictionary with id " + id);
        }

        return dictionary;
    }

    /**
     * Releases the native dictionaries now. Idempotent: the cleaner may already have run, and a second call
     * after {@link #cleanable} was consumed is a no-op.
     */
    @Override
    public void close() {
        this.cleanable.clean();
    }

    /**
     * Holds the native dictionaries so the cleaner does not need a reference to the dictionary object itself.
     */
    private static final class State implements Runnable {
        private final Long2ObjectMap<ZstdDictCompress> compressMap = new Long2ObjectArrayMap<>();
        private final Long2ObjectMap<ZstdDictDecompress> decompressMap = new Long2ObjectArrayMap<>();

        /**
         * Set by {@link #run()}. Once the native objects are released, a lookup must not hand one back: the
         * zstd-jni contexts that loaded a dictionary keep pointing at its memory, so returning the (already
         * closed) {@code ZstdDictDecompress} turns a late call into a use-after-free instead of a clear error.
         */
        private boolean released = false;

        synchronized void add(final long id, final ZstdDictCompress compress, final ZstdDictDecompress decompress) {
            this.compressMap.put(id, compress);
            this.decompressMap.put(id, decompress);
        }

        // Accessors synchronised on the same monitor: close()/the cleaner clears both maps, and an unsynchronised
        // read could observe a half-cleared map or a ConcurrentModificationException from toLongArray().

        synchronized long[] dictionaryIds() {
            return this.compressMap.keySet().toLongArray();
        }

        synchronized ZstdDictCompress compressDictionary(final long id) {
            return this.released ? null : this.compressMap.get(id);
        }

        synchronized ZstdDictDecompress decompressDictionary(final long id) {
            return this.released ? null : this.decompressMap.get(id);
        }

        synchronized boolean released() {
            return this.released;
        }

        @Override
        public synchronized void run() {
            this.released = true;

            for (final ZstdDictCompress value : this.compressMap.values()) {
                try {
                    value.close();
                } catch (final Throwable ignored) {
                    // Nothing useful can be reported from the cleaner thread.
                }
            }

            this.compressMap.clear();

            for (final ZstdDictDecompress value : this.decompressMap.values()) {
                try {
                    value.close();
                } catch (final Throwable ignored) {
                }
            }

            this.decompressMap.clear();
        }
    }
}
