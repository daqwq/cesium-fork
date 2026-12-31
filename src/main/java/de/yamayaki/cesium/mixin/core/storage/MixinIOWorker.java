package de.yamayaki.cesium.mixin.core.storage;

import de.yamayaki.cesium.accessor.C2MECompat;
import de.yamayaki.cesium.accessor.DatabaseActions;
import de.yamayaki.cesium.accessor.DatabaseSetter;
import de.yamayaki.cesium.accessor.IOWorkerDatabaseAccess;
import de.yamayaki.cesium.accessor.SpecificationSetter;
import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.lmdb.CorruptDataException;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StreamTagVisitor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.IOException;

@Mixin(IOWorker.class)
public abstract class MixinIOWorker implements DatabaseSetter, SpecificationSetter, DatabaseActions, IOWorkerDatabaseAccess {
    private static final Logger LOGGER = LoggerFactory.getLogger(MixinIOWorker.class);

    @Mutable @Shadow @Final private RegionFileStorage storage;

    @Unique private volatile LMDBInstance database;
    @Unique private volatile DatabaseSpec<ChunkPos, CompoundTag> databaseSpec;
    /** One warning per IOWorker for reads that arrive after the environment was dismantled. */
    @Unique private boolean cesium$loggedClosedRead;
    //? >= 1.21.1 {
    @Unique private net.minecraft.world.level.chunk.storage.RegionStorageInfo storageInfo;


    @org.spongepowered.asm.mixin.injection.Inject(method = "<init>", at = @At("TAIL"))
    public void storeStorageInfo(net.minecraft.world.level.chunk.storage.RegionStorageInfo regionStorageInfo, java.nio.file.Path path, boolean bl, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        this.storageInfo = regionStorageInfo;
    }

    /**
     * @author Yamayaki
     * @reason Return from field.
     */
    @org.spongepowered.asm.mixin.Overwrite
    public net.minecraft.world.level.chunk.storage.RegionStorageInfo storageInfo() {
        return this.storageInfo;
    }
    //?}

    /**
     * @author Yamayaki
     * @see IOWorker#loadAsync(ChunkPos)
     */
    @Redirect(
            method = "lambda$loadAsync$0",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/storage/RegionFileStorage;read(Lnet/minecraft/world/level/ChunkPos;)Lnet/minecraft/nbt/CompoundTag;"
            )
    )
    private CompoundTag cesium$read(RegionFileStorage instance, ChunkPos chunkPos) throws IOException {
        if (instance == null) {
            if (this.database == null || this.databaseSpec == null || this.database.closed()) {
                // A queued read can still run after an abnormal shutdown path closed the database (for example
                // when ServerLevel.close() throws before it drains this IOWorker). Asking the dismantled
                // environment would raise AlreadyClosedException on the IO thread; vanilla reads "no data".
                this.cesium$logClosedRead(chunkPos);

                return null;
            }

            try {
                return this.database
                        .getDatabase(this.databaseSpec)
                        .getValue(chunkPos);
            } catch (final CorruptDataException e) {
                // Vanilla treats an IOException out of a storage read as "unreadable, skip this entry"; every
                // other exception type ends up as a hard CompletionException elsewhere (a corrupt POI entry
                // would fail chunk generation instead of being skipped). Keep the vanilla category.
                throw new IOException("Corrupt chunk data at " + chunkPos, e);
            }
        } else {
            return instance.read(chunkPos);
        }
    }

    /**
     * @author Yamayaki
     * @see IOWorker#scanChunk(ChunkPos, StreamTagVisitor)
     */
    @Redirect(
            method = "lambda$scanChunk$0",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/storage/RegionFileStorage;scanChunk(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/StreamTagVisitor;)V"
            )
    )
    private void cesium$scanChunk(RegionFileStorage instance, ChunkPos chunkPos, StreamTagVisitor streamTagVisitor) throws IOException {
        if (instance == null) {
            if (this.database == null || this.databaseSpec == null || this.database.closed()) {
                this.cesium$logClosedRead(chunkPos);

                return;
            }

            try {
                this.database
                        .getDatabase(this.databaseSpec)
                        .scan(chunkPos, streamTagVisitor);
            } catch (final CorruptDataException e) {
                throw new IOException("Corrupt chunk data at " + chunkPos, e);
            }
        } else {
            instance.scanChunk(chunkPos, streamTagVisitor);
        }
    }

    /**
     * @author Yamayaki
     * @see IOWorker#synchronize(boolean)
     */
    @Redirect(
            method = "lambda$synchronize$4",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/storage/RegionFileStorage;flush()V"
            )
    )
    private void cesium$flush(RegionFileStorage instance) throws IOException {
        if (instance != null) {
            instance.flush();

            return;
        }

        // In Cesium mode there is no RegionFileStorage to flush, so synchronize(true) - i.e. /save-all, the
        // autosave and the save before a shutdown - used to be a no-op: the data was only staged in memory and
        // a process kill right after "Saved the game" lost it. Commit it now.
        if (this.database != null && !this.database.closed()) {
            this.database.flushChanges();
        }
    }

    @Redirect(
            method = "runStore",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/storage/RegionFileStorage;write(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)V"
            )
    )
    private void cesium$write(RegionFileStorage instance, ChunkPos chunkPos, CompoundTag compoundTag) throws IOException {
        if (SharedConstants.DEBUG_DONT_SAVE_WORLD) {
            // Vanilla RegionFileStorage.write starts with this check and discards every write in debug
            // "don't save world" mode; the LMDB redirect bypassed it and persisted chunk mutations anyway.
            return;
        }

        if (instance == null) {
            if (this.database == null || this.databaseSpec == null || this.database.closed()) {
                // A write after the database was closed can not be stored anywhere. Throwing lets runStore fail
                // the pending store future instead of reporting success for a write that was dropped.
                LOGGER.error("Dropping a write for {} in '{}': the database is already closed", chunkPos,
                        this.databaseSpec != null ? this.databaseSpec.name() : "?");

                throw new IOException("Database is closed; chunk write for " + chunkPos + " was not stored");
            }

            if (!this.database.getDatabase(this.databaseSpec).tryStageChange(chunkPos, compoundTag)) {
                // Sealed by close() between the closed check and staging: report the rejected write through
                // the store future (runStore logs and completes it exceptionally) instead of a false success.
                LOGGER.error("Dropping a write for {} in '{}': the database is shutting down", chunkPos,
                        this.databaseSpec.name());

                throw new IOException("Database is shutting down; chunk write for " + chunkPos + " was rejected");
            }
        } else {
            instance.write(chunkPos, compoundTag);
        }
    }

    @Redirect(method = "close", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/RegionFileStorage;close()V"))
    private void cesium$close(RegionFileStorage instance) throws IOException {
        if (instance != null) {
            instance.close();
        }
    }

    @Unique
    private void cesium$logClosedRead(final ChunkPos chunkPos) {
        if (!this.cesium$loggedClosedRead) {
            this.cesium$loggedClosedRead = true;
            LOGGER.warn("Reading {} from '{}' after the database was closed; treating it as empty", chunkPos,
                    this.databaseSpec != null ? this.databaseSpec.name() : "?");
        }
    }

    public void cesium$flush() {
        if (this.database != null) {
            this.database.flushChanges();
        }
    }

    public void cesium$close() {
        if (this.database != null) {
            this.database.close();
        }
    }

    @Override
    public void cesium$setStorage(LMDBInstance dbInstance) {
        this.database = dbInstance;

        final RegionFileStorage oldStorage = this.storage;

        if (oldStorage != null) {
            try {
                oldStorage.close();
            } catch (final IOException closeFailure) {
                LOGGER.warn("Failed to close the legacy RegionFileStorage while attaching Cesium; continuing with LMDB", closeFailure);
            } finally {
                // Must be cleared even when close() throws: a non-null storage makes every redirect take the
                // vanilla path and bypass the LMDB database (split-brain writes to stale Anvil files).
                this.storage = null;
            }
        }

        this.cesium$detachC2MEBackendIfReady();
    }

    /**
     * When C2ME's chunk-IO rewrite is active, its wrapper owns a private vanilla RegionFileStorage backend and
     * thread. Stop it only once both the database and the database spec are attached: before that point the
     * C2ME compatibility mixin deliberately falls through to the original implementation, which needs a live
     * backend instead of a closed one.
     */
    @Unique
    private void cesium$detachC2MEBackendIfReady() {
        if (this.database != null && this.databaseSpec != null && this instanceof C2MECompat compat) {
            compat.cesium$detachC2MEBackend();
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public void cesium$setSpec(DatabaseSpec<?, ?> databaseSpec) {
        this.databaseSpec = (DatabaseSpec<ChunkPos, CompoundTag>) databaseSpec;
        this.cesium$detachC2MEBackendIfReady();
    }

    @Override
    public LMDBInstance cesium$getStorage() {
        return this.database;
    }

    @Override
    public DatabaseSpec<?, ?> cesium$getSpec() {
        return this.databaseSpec;
    }
}
