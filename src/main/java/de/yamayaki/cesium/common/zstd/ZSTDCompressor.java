package de.yamayaki.cesium.common.zstd;

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdCompressCtx;
import com.github.luben.zstd.ZstdDecompressCtx;
import com.github.luben.zstd.ZstdInputStreamNoFinalizer;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.api.ICompressor;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

public class ZSTDCompressor implements ICompressor {
    // ZSTD_CONTENTSIZE_UNKNOWN from zstd.h, returned by ZSTD_getFrameContentSize for frames whose header
    // does not store the decompressed size.
    private static final long CONTENT_SIZE_UNKNOWN = -1L;

    /** Magic number of a zstd data frame, little endian on disk (0xFD2FB528). */
    private static final int ZSTD_MAGIC = 0xFD2FB528;

    /** Magic number of a zstd skippable frame (0x184D2A50..0x184D2A5F, little endian on disk). */
    private static final int SKIPPABLE_MAGIC = 0x184D2A50;
    private static final int SKIPPABLE_MAGIC_MASK = 0xFFFFFFF0;

    /**
     * Upper bound for the declared decompressed size of one value. A chunk NBT payload is at most a few MB
     * (everything above 1 MiB already goes to an external .mcc file) and player data is far smaller, so 256 MiB
     * is generous by two orders of magnitude. Without a bound, a frame header that was damaged into declaring
     * a 2 GB content size made {@code new byte[size]} throw an OutOfMemoryError - an Error that bypassed the
     * corrupt-data quarantine entirely and killed the IO thread that loaded the chunk or logged the player in.
     */
    private static final long MAX_CONTENT_SIZE = 256L * 1024 * 1024;

    /**
     * Declared-size frames that contain compressed blocks are streamed above this size (R74): their output size
     * can only be lower-bound checked, so a tiny forged frame declaring a huge content size passed validation and
     * forced a matching heap allocation before zstd rejected the block. Real chunk/player values are far smaller.
     */
    private static final long STREAMING_ABOVE_BYTES = 8L * 1024 * 1024;

    private static final int compressionLevel = CesiumMod.config().compressionLevel();
    private static final boolean usesDictionary = CesiumMod.config().useDictionary();

    private final ZSTDDictionary dictionary = new ZSTDDictionary(compressionLevel);

    /**
     * Idle native contexts kept for reuse (R72). The contexts used to live in a ThreadLocal, which is fine for
     * the long-lived server and IO threads but not for the C2ME compatibility path: it runs every chunk read and
     * write on a fresh virtual thread, so each record built its own native contexts (three decompression contexts
     * per read, four contexts per write) that only a garbage collection ever released - native memory that grows
     * with the number of records loaded, not with the number of threads working. The compressor now lends a
     * context to one caller at a time and keeps at most {@link #MAX_IDLE_CONTEXTS} of them; a context that does
     * not fit is closed right away.
     */
    private static final int MAX_IDLE_CONTEXTS = Math.max(4, 2 * Runtime.getRuntime().availableProcessors());
    private final ArrayBlockingQueue<ZSTDContext> idleContexts = new ArrayBlockingQueue<>(MAX_IDLE_CONTEXTS);
    private static final AtomicLong CREATED_CONTEXTS = new AtomicLong();

    /** How many native contexts this class has built so far (diagnostics for the pool above). */
    public static long createdContexts() {
        return CREATED_CONTEXTS.get();
    }

    private ZSTDContext acquireContext() {
        final ZSTDContext idle = this.idleContexts.poll();

        if (idle != null) {
            return idle;
        }

        CREATED_CONTEXTS.incrementAndGet();

        return new ZSTDContext(usesDictionary, compressionLevel, dictionary);
    }

    private void releaseContext(final ZSTDContext context) {
        // R74: an ArrayBlockingQueue bounds the pool atomically. The old check-then-push on a
        // ConcurrentLinkedDeque (size() is a weakly consistent O(n) traversal) let a burst of releasing threads
        // all observe a size below the limit and push, retaining far more native contexts than
        // MAX_IDLE_CONTEXTS - the C2ME path releases from many virtual threads at once.
        if (!this.idleContexts.offer(context)) {
            context.close();
        }
    }

    private static long checkError(long rc) {
        if (Zstd.isError(rc)) {
            throw new IllegalStateException(Zstd.getErrorName(rc));
        }

        return rc;
    }

    @Override
    public byte @NotNull [] compress(final byte @NotNull [] input) {
        final byte[] dst = new byte[(int) Zstd.compressBound(input.length)];
        final ZSTDContext context = this.acquireContext();

        try {
            final int size = (int) checkError(context.compress().compress(dst, input));

            return Arrays.copyOfRange(dst, 0, size);
        } finally {
            this.releaseContext(context);
        }
    }

    @Override
    public byte @NotNull [] decompress(final byte @NotNull [] input) {
        // A skippable frame carries no data at all: getFrameContentSize() reports 0 and zstd "successfully"
        // decompresses it to zero bytes. Accepting that turned a damaged value into an empty one (for the
        // String columns an empty statistics/advancements record) instead of reporting it as corrupt, so
        // the bytes were never quarantined. Cesium never writes skippable frames.
        if (isSkippableFrame(input)) {
            throw new IllegalStateException("Refusing to decompress a skippable zstd frame; it carries no value data");
        }

        // zstd accepts one frame at a time, but a valid first frame followed by a skippable (or empty) frame is
        // silently decoded as just the first frame. Cesium values are exactly one frame; anything after it is a
        // malformed value, so reject trailing bytes instead of quietly returning a truncated-looking record.
        final FrameInfo frame = singleFrameEnd(input);

        if (frame.end() != input.length) {
            throw new IllegalStateException("zstd value has " + (input.length - frame.end()) + " trailing byte(s) after its frame");
        }

        final long frameSize = Zstd.getFrameContentSize(input);

        // `getFrameContentSize` reports problems through sentinel values that `Zstd.isError` does not flag
        // (zstd.h: ZSTD_CONTENTSIZE_UNKNOWN is 0ULL - 1, ZSTD_CONTENTSIZE_ERROR is 0ULL - 2; the zstd-jni
        // javadoc claiming "0 if unknown" is out of date, its own code tests for -1). Feeding them into
        // `new byte[(int) size]` used to end in a NegativeArraySizeException, which says nothing about the
        // frame being malformed. A 0 on the other hand is a genuine empty value.
        if (frameSize < CONTENT_SIZE_UNKNOWN || frameSize > Integer.MAX_VALUE) {
            throw new IllegalStateException("Invalid zstd frame content size " + frameSize + " for a " + input.length + " byte payload");
        }

        // The frame header we walked and the value zstd reports have to agree; a disagreement means one of them
        // read a different header, and allocating a buffer of the larger size is never useful.
        if (frame.declaredContentSize() != frameSize) {
            throw new IllegalStateException("zstd frame header declares " + frame.declaredContentSize()
                    + " bytes but zstd reports " + frameSize);
        }

        validateContentSize(input, frame, frameSize);

        final long dictId = Zstd.getDictIdFromFrame(input);

        if (frameSize == CONTENT_SIZE_UNKNOWN) {
            return this.decompressWithoutFrameSize(input, dictId);
        }

        if (frame.hasCompressedBlock() && frameSize > STREAMING_ABOVE_BYTES) {
            // R74: see STREAMING_ABOVE_BYTES - stream large compressed-block frames instead of pre-allocating
            // the declared size before zstd has produced a single byte.
            return this.decompressWithDeclaredSize(input, dictId, frameSize);
        }

        final byte[] dst = new byte[(int) frameSize];
        final ZSTDContext context = this.acquireContext();

        try {
            // The one-shot API returns the number of bytes actually written. A short write leaves the rest of the
            // buffer zero-filled; refusing to return it keeps a partially decoded value from being treated as data.
            final long written = checkError(context.decompress(dictId).decompress(dst, input));

            if (written != frameSize) {
                throw new IllegalStateException("zstd frame declares " + frameSize + " bytes but only " + written + " were decompressed");
            }

            return dst;
        } finally {
            this.releaseContext(context);
        }
    }

    private static boolean isSkippableFrame(final byte @NotNull [] input) {
        if (input.length < 4) {
            return false;
        }

        final int magic = readIntLE(input, 0);

        return (magic & SKIPPABLE_MAGIC_MASK) == SKIPPABLE_MAGIC;
    }

    /**
     * What the frame header of one zstd frame says: where the frame ends, the declared decompressed size (-1
     * when the header does not carry it), how many bytes are provably produced by raw/RLE blocks, and whether
     * any compressed block exists (its output size is only known after decoding).
     */
    private record FrameInfo(int end, long declaredContentSize, long knownDecompressedBytes, boolean hasCompressedBlock) {
    }

    /**
     * Walks the frame header and block headers and describes the first zstd frame.
     * <p>
     * RFC 8878 layout: magic (4), frame header descriptor (1), optional window descriptor, optional dictionary
     * id (0/1/2/4), optional frame content size (0/1/2/4/8), then blocks of a 3-byte header plus payload, and an
     * optional 4-byte checksum. The walk is also the cheap structural guard against forged headers: it knows
     * the exact output size of raw and RLE blocks, which is enough to reject a frame whose declared content
     * size can not match its blocks without trusting the (untrusted) size field.
     */
    private static FrameInfo singleFrameEnd(final byte @NotNull [] input) {
        if (input.length < 5) {
            throw new IllegalStateException("Truncated zstd frame: " + input.length + " byte(s)");
        }

        if (readIntLE(input, 0) != ZSTD_MAGIC) {
            throw new IllegalStateException("Not a zstd frame (bad magic)");
        }

        final int descriptor = input[4] & 0xFF;

        if ((descriptor & 0x08) != 0) {
            // Bit 3 is reserved and must be zero (RFC 8878, 3.1.1.1.1). Bit 4 (0x10) is *unused*:
            // a compliant decoder "shall not interpret" it, so a frame that has it set is valid and
            // zstd decodes it. Rejecting it as well refused frames the reference decoder accepts.
            throw new IllegalStateException("Invalid zstd frame header descriptor 0x" + Integer.toHexString(descriptor));
        }

        final boolean singleSegment = (descriptor & 0x20) != 0;
        final int contentSizeFlag = descriptor >>> 6;
        final int dictionaryIdFlag = descriptor & 0x03;

        int offset = 5;

        if (!singleSegment) {
            // The Window_Descriptor is NOT just a byte to skip: it is the only field in a zstd frame that lets a
            // few bytes of input demand a large NATIVE allocation. The decoder sizes its window buffer from it,
            // and that allocation happens before a single output byte is produced - so the MAX_CONTENT_SIZE
            // check (which bounds the *output*) can not catch it. A 10-byte frame with window byte 0x88 asks for
            // a 128 MiB window; several of those in flight exhaust native memory. Parse it and bound it here.
            requireAvailable(input, offset, 1, "window descriptor");

            final int windowDescriptor = input[offset] & 0xFF;

            offset += 1;

            validateWindowSize(windowDescriptor, input.length);
        }

        offset += switch (dictionaryIdFlag) {
            case 0 -> 0;
            case 1 -> 1;
            case 2 -> 2;
            default -> 4;
        };

        final int contentSizeLength = switch (contentSizeFlag) {
            case 0 -> singleSegment ? 1 : 0;
            case 1 -> 2;
            case 2 -> 4;
            default -> 8;
        };

        requireAvailable(input, offset, contentSizeLength, "frame content size");

        // RFC 8878, 3.1.1.1.4: a 2-byte content size field stores `size - 256`; the 1-byte field only exists
        // for single-segment frames and stores the exact value, and 4/8 bytes are exact as well.
        final long declaredContentSize = contentSizeLength == 0
                ? CONTENT_SIZE_UNKNOWN
                : readUnsignedLE(input, offset, contentSizeLength) + (contentSizeLength == 2 ? 256L : 0L);

        if (contentSizeLength == 8 && declaredContentSize < 0L) {
            // An 8-byte content size with the top bit set is at least 2^63 bytes (over 256 MiB by a huge margin).
            // readUnsignedLE returns it as a negative long, which would collide with the CONTENT_SIZE_UNKNOWN
            // sentinel (-1) for the all-0xFF field and route the frame to the streaming path; reject it instead.
            throw new IllegalStateException("zstd frame declares an out-of-range content size");
        }

        offset += contentSizeLength;
        requireAvailable(input, offset, 0, "frame header");

        long knownDecompressed = 0L;
        boolean hasCompressedBlock = false;

        while (true) {
            requireAvailable(input, offset, 3, "block header");

            final int blockHeader = (input[offset] & 0xFF)
                    | ((input[offset + 1] & 0xFF) << 8)
                    | ((input[offset + 2] & 0xFF) << 16);

            offset += 3;

            final boolean lastBlock = (blockHeader & 0x01) != 0;
            final int blockType = (blockHeader >>> 1) & 0x03;
            final int blockSize = blockHeader >>> 3;

            if (blockType == 3) {
                throw new IllegalStateException("Invalid zstd block type");
            }

            // A raw block stores `blockSize` bytes, a compressed block stores `blockSize` bytes, and an RLE
            // block stores a single byte regardless of the decompressed size. Add in a long so a corrupt header
            // can not wrap the offset negative.
            final long nextOffset = (long) offset + ((blockType == 1) ? 1 : blockSize);

            if (nextOffset > input.length) {
                throw new IllegalStateException("Truncated zstd value: block needs " + nextOffset + " byte(s), payload has " + input.length);
            }

            if (blockType == 2) {
                // A compressed block stores `blockSize` bytes but its decompressed size is only known after
                // decoding, so it contributes nothing to the exact lower bound.
                hasCompressedBlock = true;
            } else {
                // Raw block: blockSize bytes are produced verbatim. RLE block: blockSize is the decompressed
                // size while only one byte is stored.
                knownDecompressed += blockSize;
            }

            offset = (int) nextOffset;

            if (lastBlock) {
                break;
            }
        }

        if ((descriptor & 0x04) != 0) {
            requireAvailable(input, offset, 4, "content checksum");
            offset += 4;
        }

        return new FrameInfo(offset, declaredContentSize, knownDecompressed, hasCompressedBlock);
    }

    /**
     * Bounds the window a frame asks the decoder to allocate.
     * <p>
     * RFC 8878, 3.1.1.1.2: {@code Exponent = byte >> 3}, {@code Mantissa = byte & 7},
     * {@code windowBase = 1 << (10 + Exponent)}, {@code windowAdd = (windowBase / 8) * Mantissa},
     * {@code Window_Size = windowBase + windowAdd}.
     * <p>
     * This is a native-memory bound, not an output bound. {@code validateContentSize} already caps the
     * decompressed size at {@link #MAX_CONTENT_SIZE}, but the decoder allocates its window from this field
     * before producing any output, so a tiny hostile frame could otherwise reserve up to 3.75 TiB (window byte
     * 0xFF) - in practice zstd's own ZSTD_WINDOWLOG_LIMIT_DEFAULT clamps it to 128 MiB, which several concurrent
     * streams are still enough to exhaust. A legitimate Cesium value is at most a few MiB and is written with a
     * single-segment frame (no window descriptor at all), so this limit never rejects real data.
     */
    private static void validateWindowSize(final int windowDescriptor, final int payloadLength) {
        final int exponent = windowDescriptor >>> 3;
        final int mantissa = windowDescriptor & 0x07;

        // 10 + exponent can reach 41, so the shift must be done in a long: 1L << 41 is fine, 1 << 41 is not.
        final long windowBase = 1L << (10 + exponent);
        final long windowSize = windowBase + (windowBase / 8) * mantissa;

        if (windowSize > MAX_CONTENT_SIZE) {
            throw new IllegalStateException("zstd frame requests a " + windowSize + " byte window (descriptor 0x"
                    + Integer.toHexString(windowDescriptor) + "), which exceeds the " + MAX_CONTENT_SIZE
                    + " byte limit for a single value (" + payloadLength + " byte payload)");
        }
    }

    /**
     * Rejects a header whose declared size can not be produced by its own blocks.
     * <p>
     * This is what keeps a damaged header from requesting a huge buffer: a frame of one 1-byte raw block that
     * declares a 2 GB content size is not decodable, no matter what the size field says. Frames that contain
     * compressed blocks only have a lower bound (raw/RLE bytes are exact, compressed output is not), so there
     * only the absolute cap applies.
     */
    private static void validateContentSize(final byte[] input, final FrameInfo frame, final long frameSize) {
        if (frameSize > MAX_CONTENT_SIZE) {
            throw new IllegalStateException("zstd frame declares " + frameSize + " bytes, which exceeds the "
                    + MAX_CONTENT_SIZE + " byte limit for a single value");
        }

        if (frame.knownDecompressedBytes() > MAX_CONTENT_SIZE) {
            throw new IllegalStateException("zstd frame blocks account for " + frame.knownDecompressedBytes()
                    + " bytes, which exceeds the " + MAX_CONTENT_SIZE + " byte limit for a single value");
        }

        if (frameSize < 0) {
            // No declared size: the streaming path has nothing to cross-check against, the cap above is all.
            return;
        }

        if (!frame.hasCompressedBlock()) {
            if (frame.knownDecompressedBytes() != frameSize) {
                throw new IllegalStateException("zstd frame declares " + frameSize + " bytes but its raw/RLE blocks "
                        + "produce " + frame.knownDecompressedBytes() + " (" + input.length + " byte payload)");
            }

            return;
        }

        if (frame.knownDecompressedBytes() > frameSize) {
            throw new IllegalStateException("zstd frame declares " + frameSize + " bytes but its raw/RLE blocks alone "
                    + "already produce " + frame.knownDecompressedBytes());
        }
    }

    private static long readUnsignedLE(final byte[] input, final int offset, final int length) {
        long value = 0L;

        for (int index = 0; index < length; index++) {
            value |= (long) (input[offset + index] & 0xFF) << (8 * index);
        }

        return value;
    }

    private static void requireAvailable(final byte[] input, final int offset, final int needed, final String what) {
        if (offset < 0 || (long) offset + needed > input.length) {
            throw new IllegalStateException("Truncated zstd value: " + what + " needs " + ((long) offset + needed) + " byte(s), payload has " + input.length);
        }
    }

    private static int readIntLE(final byte[] input, final int offset) {
        return (input[offset] & 0xFF)
                | ((input[offset + 1] & 0xFF) << 8)
                | ((input[offset + 2] & 0xFF) << 16)
                | ((input[offset + 3] & 0xFF) << 24);
    }

    /**
     * Frames without a content size in their header can not use the one-shot context API, which requires an
     * exactly sized destination buffer. Cesium itself always writes the content size, so this path only
     * matters for foreign or historic frames - decompress them through the streaming API instead of failing.
     * <p>
     * The read is capped at {@link #MAX_CONTENT_SIZE}: a frame without a declared size can expand arbitrarily
     * (a few hundred bytes of RLE blocks decode to hundreds of megabytes), and {@code readAllBytes()} used to
     * grow without any bound until the heap died.
     */
    private byte @NotNull [] decompressWithoutFrameSize(final byte @NotNull [] input, final long dictId) {
        try (
                final ByteArrayInputStream source = new ByteArrayInputStream(input);
                final ZstdInputStreamNoFinalizer stream = new ZstdInputStreamNoFinalizer(source)
        ) {
            if (dictId != 0) {
                stream.setDict(this.dictionary.decompressDictionary(dictId));
            }

            // Grows on demand instead of pre-allocating the cap: most frames on this path are small.
            byte[] output = new byte[64 * 1024];
            int written = 0;

            while (true) {
                if (written == output.length) {
                    if (output.length == MAX_CONTENT_SIZE) {
                        // Exactly at the cap: read one extra byte to distinguish "exactly the maximum" from an
                        // oversized frame without ever allocating MAX+1 or copying the whole 256 MiB buffer again.
                        final int extra = stream.read();

                        if (extra >= 0) {
                            throw new IllegalStateException("zstd frame without a content size expands beyond the "
                                    + MAX_CONTENT_SIZE + " byte limit for a single value");
                        }

                        break;
                    }

                    output = Arrays.copyOf(output, (int) Math.min((long) output.length * 2, MAX_CONTENT_SIZE));
                }

                final int read = stream.read(output, written, output.length - written);

                if (read < 0) {
                    break;
                }

                written += read;

                if (written > MAX_CONTENT_SIZE) {
                    throw new IllegalStateException("zstd frame without a content size expands beyond the "
                            + MAX_CONTENT_SIZE + " byte limit for a single value");
                }
            }

            return written == output.length ? output : Arrays.copyOf(output, written);
        } catch (final IOException e) {
            throw new RuntimeException("Failed to decompress a zstd frame without content size", e);
        }
    }

    /**
     * Streaming decode of a frame that declares {@code expectedSize} bytes and contains compressed blocks
     * (R74). Mirrors {@link #decompressWithoutFrameSize} but grows the buffer only up to the declared size and
     * verifies the exact length afterwards; it never pre-allocates {@code expectedSize} up front, so a forged
     * frame fails after a small allocation instead of allocating up to 256 MiB.
     */
    private byte @NotNull [] decompressWithDeclaredSize(final byte @NotNull [] input, final long dictId, final long expectedSize) {
        try (
                final ByteArrayInputStream source = new ByteArrayInputStream(input);
                final ZstdInputStreamNoFinalizer stream = new ZstdInputStreamNoFinalizer(source)
        ) {
            if (dictId != 0) {
                stream.setDict(this.dictionary.decompressDictionary(dictId));
            }

            final int cap = (int) expectedSize;
            byte[] output = new byte[(int) Math.min(64L * 1024, Math.max(1L, expectedSize))];
            int written = 0;

            while (true) {
                if (written == output.length) {
                    if (output.length >= cap) {
                        final int extra = stream.read();

                        if (extra >= 0) {
                            throw new IllegalStateException("zstd frame declares " + expectedSize
                                    + " bytes but the stream produced more");
                        }

                        break;
                    }

                    output = Arrays.copyOf(output, (int) Math.min((long) output.length * 2, cap));
                }

                final int read = stream.read(output, written, output.length - written);

                if (read < 0) {
                    break;
                }

                written += read;
            }

            if (written != cap) {
                throw new IllegalStateException("zstd frame declares " + expectedSize + " bytes but streaming decode produced " + written);
            }

            return written == output.length ? output : Arrays.copyOf(output, written);
        } catch (final IOException e) {
            throw new RuntimeException("Failed to stream-decompress a zstd frame with a declared content size", e);
        }
    }
}
