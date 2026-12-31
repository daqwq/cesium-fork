package de.yamayaki.cesium.mixin.core.storage;

import de.yamayaki.cesium.accessor.RawAccess;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

@Mixin(RegionFileStorage.class)
public abstract class RegionFileStorageMixin implements RawAccess {
    /**
     * Since 26.3 {@code getRegionFile} takes a {@code createIfMissing} flag:
     * {@code (ChunkPos, boolean)}. Passing {@code false} returns {@code null} when the region file does not exist
     * (and caches that absence, without creating anything on disk); {@code true} always opens or creates the file.
     * The {@code @Shadow} descriptor must match the 26.3 target exactly, or Mixin's shadow lookup fails at runtime.
     */
    @Shadow
    private RegionFile getRegionFile(ChunkPos chunkPos, boolean createIfMissing) throws IOException {
        throw new AssertionError("Shadow method");
    }

    @Override
    public synchronized byte[] cesium$getBytes(final ChunkPos chunkPos) throws IOException {
        final RegionFile regionFile = this.getRegionFile(chunkPos, false);

        if (regionFile == null) {
            return null;
        }

        try (final DataInputStream dos = regionFile.getChunkDataInputStream(chunkPos)) {
            if (dos == null) {
                // Vanilla answers null for "no chunk here" AND for an allocated chunk it cannot read (truncated
                // header or sector, missing stream, unknown compression, missing external chunk file). The second
                // case is real data: returning null made the conversion treat the chunk as absent - not counted,
                // not listed in the skipped manifest - and a later Cesium -> Anvil export cleared the only
                // remaining copy (R72). The read error makes Anvil -> Cesium skip, count and protect the record.
                if (regionFile.hasChunk(chunkPos)) {
                    throw new IOException("Chunk " + chunkPos + " is allocated in its region file but could not be read"
                            + " (truncated sector, unknown compression or missing external chunk file)");
                }

                return null;
            }

            return dos.readAllBytes();
        }
    }

    @Override
    public synchronized void cesium$putBytes(final ChunkPos chunkPos, byte[] bytes) throws IOException {
        if (bytes == null) {
            // Never create a region file just to clear a chunk it does not contain. 26.2 relied on the caller's
            // existence check for this; 26.3 exposes the flag directly, so use it here as a second layer.
            final RegionFile regionFile = this.getRegionFile(chunkPos, false);

            if (regionFile != null) {
                regionFile.clear(chunkPos);
            }
        } else {
            final RegionFile regionFile = this.getRegionFile(chunkPos, true);

            try (final DataOutputStream dos = regionFile.getChunkDataOutputStream(chunkPos)) {
                dos.write(bytes);
            }
        }
    }
}
