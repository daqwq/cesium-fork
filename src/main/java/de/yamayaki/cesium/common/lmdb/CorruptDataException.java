package de.yamayaki.cesium.common.lmdb;

/**
 * Thrown when a stored value can not be decoded (corrupt zstd frame, truncated NBT, mismatched dictionary).
 * <p>
 * The distinction matters at the {@code IOWorker} boundary: vanilla 26.2 treats an {@code IOException} coming
 * out of a storage read as "this entry is unreadable, carry on without it", while any other exception is
 * wrapped in a {@code CompletionException} that {@code SectionStorage} rethrows to the caller - a corrupt POI
 * entry would then fail chunk generation instead of being skipped. {@code MixinIOWorker} therefore converts
 * this exception back to {@code IOException} before vanilla sees it.
 * <p>
 * The raw bytes are quarantined to disk (see {@code KVDatabase}) before this is thrown, because vanilla
 * regenerates a chunk it can not read and later overwrites the very row that held the original data.
 */
public class CorruptDataException extends RuntimeException {
    public CorruptDataException(final String message, final Throwable cause) {
        super(message, cause);
    }
}