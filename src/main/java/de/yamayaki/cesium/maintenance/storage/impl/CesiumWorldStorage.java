package de.yamayaki.cesium.maintenance.storage.impl;

import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.common.lmdb.KVDatabase;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.lmdb.SerializingCursor;
import de.yamayaki.cesium.common.spec.PlayerDatabaseSpecs;
import de.yamayaki.cesium.common.spec.WorldDatabaseSpecs;
import de.yamayaki.cesium.maintenance.storage.IWorldStorage;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class CesiumWorldStorage {

    public static class DimensionStorage implements IWorldStorage.IDimensionStorage {
        private final LMDBInstance database;

        private final CesiumBytesData<ChunkPos> chunkData;
        private final CesiumBytesData<ChunkPos> poiData;
        private final CesiumBytesData<ChunkPos> entityData;

        /** Convenience for callers that prepare a target database; the real converter passes the flag explicitly. */
        public DimensionStorage(final Path basePath) {
            this(basePath, false);
        }

        /**
         * @param source {@code true} when this storage is the source of the conversion (Cesium -> Anvil) and the
         *               database therefore must already exist; {@code false} for the target of Anvil -> Cesium,
         *               which is allowed to create the database in the configured format.
         */
        public DimensionStorage(final Path basePath, final boolean source) {
            // A conversion target is supposed to be created in the format selected right now, so the "other
            // compression format already exists" guard must not block it (it still protects the normal world-open
            // path in MixinServerLevel). A source, on the other hand, must never be created empty - that would
            // make the conversion enumerate nothing and report success.
            this.database = source
                    ? CesiumMod.openWorldDBForConversionSource(basePath)
                    : CesiumMod.openWorldDBForConversion(basePath);

            this.chunkData = new CesiumBytesData<>(this.database.getDatabase(WorldDatabaseSpecs.CHUNK_DATA));
            this.poiData = new CesiumBytesData<>(this.database.getDatabase(WorldDatabaseSpecs.POI));
            this.entityData = new CesiumBytesData<>(this.database.getDatabase(WorldDatabaseSpecs.ENTITY));
        }

        @Override
        public @NotNull IAbstractData<ChunkPos, byte @Nullable []> chunk() {
            return this.chunkData;
        }

        @Override
        public @NotNull IAbstractData<ChunkPos, byte @Nullable []> poi() {
            return this.poiData;
        }

        @Override
        public @NotNull IAbstractData<ChunkPos, byte @Nullable []> entity() {
            return this.entityData;
        }

        @Override
        public @NotNull List<ChunkPos> getAllKeys() {
            // Union over all three databases: a position can hold entity or POI data without holding block
            // data (the chunk entry is deleted independently), and enumerating only the chunk database made
            // those entries invisible to the converter.
            final java.util.Set<ChunkPos> positions = new java.util.LinkedHashSet<>();

            this.collectKeys(this.chunkData, positions);
            this.collectKeys(this.poiData, positions);
            this.collectKeys(this.entityData, positions);

            return new ArrayList<>(positions);
        }

        private void collectKeys(final CesiumBytesData<ChunkPos> data, final java.util.Set<ChunkPos> positions) {
            try (final SerializingCursor<ChunkPos> crs = data.database().getIterator()) {
                while (crs.hasNext()) {
                    positions.add(crs.next());
                }
            } catch (final Throwable t) {
                throw new RuntimeException("Could not iterate on cursor.", t);
            }
        }

        @Override
        public void flush() {
            this.database.flushChanges();
        }

        @Override
        public void close() {
            this.database.close();

            // close() tears the environment down even if its final commit failed (otherwise the file would stay
            // mapped). For a conversion target that means the last batch of copied data is gone, so the task
            // must fail instead of reporting success.
            if (this.database.closeFlushFailed()) {
                throw new RuntimeException("Could not commit all staged changes while closing the Cesium database");
            }

            if (!this.database.teardownComplete()) {
                throw new RuntimeException("The Cesium database environment did not close cleanly (its file may still be mapped)");
            }
        }

        @Override
        public String toString() {
            return "LmdbChunk";
        }
    }

    public static class PlayerStorage implements IWorldStorage.IPlayerStorage {
        private final LMDBInstance database;

        private final CesiumData<UUID, CompoundTag> playerData;
        private final CesiumData<UUID, String> statsData;
        private final CesiumData<UUID, String> advancementsData;

        /** Convenience for callers that prepare a target database; the real converter passes the flag explicitly. */
        public PlayerStorage(final Path basePath) {
            this(basePath, false);
        }

        /** @param source see {@link DimensionStorage#DimensionStorage(Path, boolean)} */
        public PlayerStorage(final Path basePath, final boolean source) {
            // See DimensionStorage: a conversion target may legitimately be created in the other format, but a
            // source database has to exist.
            this.database = source
                    ? CesiumMod.openPlayerDBForConversionSource(basePath)
                    : CesiumMod.openPlayerDBForConversion(basePath);

            this.playerData = new CesiumData<>(this.database.getDatabase(PlayerDatabaseSpecs.PLAYER_DATA));
            this.statsData = new CesiumData<>(this.database.getDatabase(PlayerDatabaseSpecs.STATISTICS));
            this.advancementsData = new CesiumData<>(this.database.getDatabase(PlayerDatabaseSpecs.ADVANCEMENTS));
        }

        @Override
        public @NotNull IAbstractData<UUID, CompoundTag> player() {
            return this.playerData;
        }

        @Override
        public @NotNull IAbstractData<UUID, String> advancements() {
            return this.advancementsData;
        }

        @Override
        public @NotNull IAbstractData<UUID, String> statistics() {
            return this.statsData;
        }

        @Override
        public @NotNull List<UUID> getAllKeys() {
            // Union over all three databases - see the Anvil side: a player can have statistics without a data
            // record, and enumerating only player_data dropped those entries from a conversion.
            final java.util.Set<UUID> keys = new java.util.LinkedHashSet<>();

            this.collectPlayers(this.playerData, keys);
            this.collectPlayers(this.statsData, keys);
            this.collectPlayers(this.advancementsData, keys);

            return new ArrayList<>(keys);
        }

        private void collectPlayers(final CesiumData<UUID, ?> data, final java.util.Set<UUID> keys) {
            try (final SerializingCursor<UUID> crs = data.database().getIterator()) {
                while (crs.hasNext()) {
                    keys.add(crs.next());
                }
            } catch (final Throwable t) {
                throw new RuntimeException("Could not iterate on cursor.", t);
            }
        }

        @Override
        public String toString() {
            return "LmdbPlayer";
        }

        @Override
        public void flush() {
            // Kept consistent with DimensionStorage: a flush failure must propagate so the maintenance task
            // reports it instead of silently claiming success. (The commit path throws a RuntimeException of
            // its own after exhausting its retries, so this catch never even saw the interesting failures.)
            this.database.flushChanges();
        }

        @Override
        public void close() {
            this.database.close();

            if (this.database.closeFlushFailed()) {
                throw new RuntimeException("Could not commit all staged changes while closing the Cesium player database");
            }

            if (!this.database.teardownComplete()) {
                throw new RuntimeException("The Cesium player database environment did not close cleanly (its file may still be mapped)");
            }
        }
    }

    private record CesiumBytesData<K>(KVDatabase<K, ?> database) implements IWorldStorage.IAbstractData<K, byte[]> {
        @Override
        public void set(final @NotNull K key, final byte @Nullable [] value) {
            if (!this.database.tryStageChangeRaw(key, value)) {
                // R72: a write the target rejected (its staging is sealed or the environment closed) used to be
                // dropped with only a log line while the conversion counted the record as copied.
                throw new IllegalStateException("The Cesium database rejected the write for " + key + " in '"
                        + this.database.specName() + "' because it is shutting down; the record was not stored");
            }
        }

        @Override
        public byte @Nullable [] get(final @NotNull K key) {
            return this.database.getValueRaw(key);
        }
    }

    private record CesiumData<K, V>(KVDatabase<K, V> database) implements IWorldStorage.IAbstractData<K, V> {
        @Override
        public void set(final @NotNull K key, final @Nullable V value) {
            if (!this.database.tryStageChange(key, value)) {
                // See CesiumBytesData.set (R72).
                throw new IllegalStateException("The Cesium database rejected the write for " + key + " in '"
                        + this.database.specName() + "' because it is shutting down; the record was not stored");
            }
        }

        @Override
        public @Nullable V get(final @NotNull K key) {
            return this.database.getValue(key);
        }
    }
}
