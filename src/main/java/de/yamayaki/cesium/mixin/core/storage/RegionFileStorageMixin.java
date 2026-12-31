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
    @Shadow
    private RegionFile getRegionFile(ChunkPos chunkPos) throws IOException {
        throw new AssertionError("Shadow method");
    }

    @Override
    public synchronized byte[] cesium$getBytes(final ChunkPos chunkPos) throws IOException {
        final RegionFile regionFile = this.getRegionFile(chunkPos);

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
        final RegionFile regionFile = this.getRegionFile(chunkPos);

        if (bytes == null) {
            regionFile.clear(chunkPos);
        } else {
            try (final DataOutputStream dos = regionFile.getChunkDataOutputStream(chunkPos)) {
                dos.write(bytes);
            }
        }
    }
}
