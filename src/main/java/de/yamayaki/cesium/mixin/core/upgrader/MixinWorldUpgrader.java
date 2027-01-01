package de.yamayaki.cesium.mixin.core.upgrader;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.FileHelper;
import de.yamayaki.cesium.accessor.DatabaseActions;
import de.yamayaki.cesium.accessor.DatabaseSetter;
import de.yamayaki.cesium.accessor.SpecificationSetter;
import de.yamayaki.cesium.accessor.UpgraderAccess;
import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.lmdb.SerializingCursor;
import de.yamayaki.cesium.common.spec.WorldDatabaseSpecs;
import de.yamayaki.cesium.common.Throwables;
import de.yamayaki.cesium.common.UpgradeFailureState;
import de.yamayaki.cesium.common.UpgraderLifecycle;
import net.minecraft.ReportedException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.worldupdate.UpgradeProgress;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletionException;

/**
 * Minecraft 26.2 replaced {@code WorldUpgrader.AbstractUpgrader} with the top level
 * {@code RegionStorageUpgrader} class. The Cesium hooks are now attached to that class:
 * the file list is replaced with the keys stored in the LMDB database and the database
 * is periodically flushed while upgrading.
 * <p>
 * Vanilla has three early exits that Cesium has to cover as well: an empty file list returns before close, an
 * exception in init or in the main loop skips close, and close failures are caught and logged after the status was
 * already set to FINISHED. The wrappers below make closing and failure reporting consistent across all of them.
 */
@Mixin(net.minecraft.util.worldupdate.RegionStorageUpgrader.class)
public abstract class MixinWorldUpgrader {
    @Shadow
    private SimpleRegionStorage storage;

    @Shadow
    @Final
    private UpgradeProgress upgradeProgress;

    /** Per-run failure state, so a later storage can not overwrite FAILED with UPGRADING/FINISHED. */
    @Unique
    private static final Set<UpgradeProgress> FAILED = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<UpgradeProgress, Boolean>()));

    @Unique
    private LMDBInstance cesium$database;

    @Unique
    private boolean cesium$closed;

    @Unique
    private long cesium$chunkCount = 0;

    @Unique
    private void cesium$markFailed() {
        UpgradeFailureState.markFailed();

        if (this.upgradeProgress != null) {
            FAILED.add(this.upgradeProgress);

            try {
                this.upgradeProgress.setStatus(UpgradeProgress.Status.FAILED);
            } catch (final Throwable ignored) {
                // Reporting the failure must never replace the failure itself.
            }
        }
    }

    /** A previous storage failed: stop this run instead of letting vanilla overwrite the failure status. */
    @Unique
    private void cesium$checkNotFailed() {
        if (this.upgradeProgress != null && FAILED.contains(this.upgradeProgress)) {
            throw new IllegalStateException("The world upgrade has already failed; refusing to continue with "
                    + "another storage type. The previous failure is preserved instead of being reported as success.");
        }
    }

    /**
     * Refuse before createStorage constructs a RecreatingSimpleRegionStorage. The redirect below runs after that
     * construction, so refusing there still leaked its write worker and temporary region directory even after the
     * database-open check had been moved forward.
     */
    @Inject(method = "init", at = @At("HEAD"))
    private void cesium$refuseRecreateRegionFiles(final ResourceKey<Level> dimension,
                                                  final LevelStorageSource.LevelStorageAccess levelAccess,
                                                  final CallbackInfo ci) {
        this.cesium$checkNotFailed();

        if (!(this instanceof UpgraderAccess access) || !access.cesium$recreateRegionFiles()) {
            return;
        }

        // Only a dimension that actually stores its data in Cesium is upgraded by this mod. A vanilla Anvil
        // world (or an unconverted dimension of a mixed world) keeps vanilla's --recreateRegionFiles support,
        // and the mixin must not refuse an operation it does not touch.
        if (!cesium$hasCesiumDatabase(levelAccess.getDimensionPath(dimension))) {
            return;
        }

        this.cesium$markFailed();

        throw new IllegalStateException("--recreateRegionFiles is not supported on a Cesium world: the "
                + "upgraded data would be written to a temporary region directory and then discarded. "
                + "Nothing was changed. Run --forceUpgrade without --recreateRegionFiles instead.");
    }

    /**
     * Whether this dimension already has a Cesium database (configured or the other compression format, including
     * an unfinished conversion marked by {@code .converting}). A dimension without one is a vanilla Anvil store
     * that this mixin must leave to the original vanilla upgrader.
     */
    @Unique
    private static boolean cesium$hasCesiumDatabase(final Path dimensionPath) {
        if (dimensionPath == null) {
            return false;
        }

        for (final String dbName : new String[]{CesiumMod.dbFileName("chunks"), CesiumMod.otherDbFileName("chunks")}) {
            final Path dbFile = dimensionPath.resolve(dbName);

            if (FileHelper.existsStrict(dbFile)
                    || FileHelper.existsStrict(dbFile.resolveSibling(dbFile.getFileName() + ".converting"))) {
                return true;
            }
        }

        return false;
    }

    /** Closes anything init managed to create before failing, including a partially-created storage worker. */
    @WrapMethod(method = "init")
    private void cesium$wrapInit(final ResourceKey<Level> dimension,
                                 final LevelStorageSource.LevelStorageAccess levelAccess,
                                 final Operation<Void> original) {
        // Track from before init() runs: if init fails after creating the storage, or a sibling upgrader later
        // fails, WorldUpgrader.work's wrapper closes everything still tracked on this thread.
        UpgraderLifecycle.register((UpgraderAccess) (Object) this);

        try {
            original.call(dimension, levelAccess);
        } catch (final Throwable failure) {
            this.cesium$markFailed();
            this.cesium$closeAfterFailure(failure);

            throw cesium$rethrow(failure);
        }
    }

    /**
     * Always closes the Cesium database on the way out. This covers the vanilla empty-list early return and every
     * exception in the loop, not only the normal close call. The second close after the normal path is suppressed
     * by cesium$closed.
     */
    @WrapMethod(method = "upgrade")
    private void cesium$wrapUpgrade(final Operation<Void> original) {
        Throwable failure = null;

        try {
            this.cesium$checkNotFailed();
            original.call();
        } catch (final Throwable t) {
            failure = t;
            this.cesium$markFailed();

            throw cesium$rethrow(t);
        } finally {
            if (!this.cesium$closed && this.storage != null) {
                try {
                    this.cesiumClose(this.storage);
                } catch (final Throwable closeFailure) {
                    if (failure != null) {
                        Throwables.addSuppressedQuietly(failure, closeFailure);
                    } else {
                        throw cesium$rethrow(closeFailure);
                    }
                }
            }
        }
    }

    @Unique
    private void cesium$closeAfterFailure(final Throwable failure) {
        if (this.cesium$closed) {
            return;
        }

        if (this.storage == null) {
            this.cesium$closed = true;
            UpgraderLifecycle.unregister((UpgraderAccess) (Object) this);

            return;
        }

        try {
            this.cesiumClose(this.storage);
        } catch (final Throwable closeFailure) {
            Throwables.addSuppressedQuietly(failure, closeFailure);
        }
    }

    /**
     * Closes this upgrader when a sibling dimension in the same {@code upgradeLevels} run failed before or during
     * its own {@code upgrade()}. Driven by {@link UpgraderLifecycle} from the WorldUpgrader work wrapper.
     */
    public void cesium$closeForFailure() throws Exception {
        if (this.cesium$closed) {
            return;
        }

        if (this.storage == null) {
            this.cesium$closed = true;
            UpgraderLifecycle.unregister((UpgraderAccess) (Object) this);

            return;
        }

        this.cesiumClose(this.storage);
    }

    @Unique
    private static RuntimeException cesium$rethrow(final Throwable failure) {
        if (failure instanceof RuntimeException runtimeFailure) {
            return runtimeFailure;
        }

        if (failure instanceof Error error) {
            throw error;
        }

        return new RuntimeException(failure);
    }

    /**
     * @author Yamayaki
     * @reason Supply the chunk list from the Cesium database instead of the region files.
     */
    @WrapOperation(
            method = "init",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/worldupdate/RegionStorageUpgrader;getFilesToProcess(Lnet/minecraft/world/level/chunk/storage/RegionStorageInfo;Ljava/nio/file/Path;)Ljava/util/List;"
            )
    )
    private List<net.minecraft.util.worldupdate.FileToUpgrade> cesiumGetChunks(
            net.minecraft.util.worldupdate.RegionStorageUpgrader instance,
            RegionStorageInfo regionStorageInfo,
            Path path,
            Operation<List<net.minecraft.util.worldupdate.FileToUpgrade>> original
    ) {
        final Path dimensionPath = path == null ? null : path.getParent();

        // A vanilla Anvil world (or an unconverted dimension) has no Cesium database: leave the whole upgrade to
        // vanilla. Unconditionally opening the Cesium database here made openWorldDB refuse an unconverted Anvil
        // dimension (ANVIL_UNCONVERTED) - or, for a dimension without Anvil files, created an empty chunks.db -
        // so optimizing a vanilla world was broken merely by installing Cesium.
        if (!cesium$hasCesiumDatabase(dimensionPath)) {
            this.cesium$database = null;

            return original.call(instance, regionStorageInfo, path);
        }

        final DatabaseSpec<ChunkPos, CompoundTag> databaseSpec = switch (regionStorageInfo.type()) {
            case "entities" -> WorldDatabaseSpecs.ENTITY;
            case "poi" -> WorldDatabaseSpecs.POI;
            case "chunk" -> WorldDatabaseSpecs.CHUNK_DATA;
            default -> throw new IllegalStateException("Unexpected value: " + regionStorageInfo.type());
        };

        final LMDBInstance dbInstance = CesiumMod.openWorldDB(dimensionPath);
        this.cesium$database = dbInstance;

        ((DatabaseSetter) this.storage).cesium$setStorage(dbInstance);
        ((SpecificationSetter) this.storage).cesium$setSpec(databaseSpec);

        final List<ChunkPos> allChunks = new ArrayList<>();

        try (final SerializingCursor<ChunkPos> crs = dbInstance.getDatabase(databaseSpec).getIterator()) {
            while (crs.hasNext()) {
                allChunks.add(crs.next());
            }
        } catch (final Throwable t) {
            throw new RuntimeException("Could not iterate on cursor.", t);
        }

        // R74: one FileToUpgrade per chunk. Vanilla RegionStorageUpgrader.upgrade() stops calling
        // processOnePosition for the REST of a FileToUpgrade's chunks as soon as one call returns false - and
        // tryProcessOnePosition returns false for any chunk that needs no fix (a current DataVersion chunk).
        // Grouping a whole region into one entry therefore upgraded a mixed-version region only up to its first
        // up-to-date chunk; one entry per chunk lets every chunk start with its own flag.
        final List<net.minecraft.util.worldupdate.FileToUpgrade> upgraded = allChunks.stream()
                .map(chunkPos -> new net.minecraft.util.worldupdate.FileToUpgrade(null, List.of(chunkPos)))
                .toList();

        // Restore the accounting vanilla's getFilesToProcess performs and this redirect replaced. upgrade()
        // divides by getTotalFileFixStats().totalOperations(); leaving it at zero made every progress value
        // NaN/Infinity ("Optimizing world" showed a broken bar and 0 total chunks).
        if (instance instanceof UpgraderAccess access) {
            final UpgradeProgress progress = access.cesium$upgradeProgress();

            if (progress != null) {
                progress.addTotalFileFixOperations(upgraded.size());
                progress.addTotalChunks(countChunks(upgraded));
            }
        }

        return upgraded;
    }

    /** Sum of {@code chunksToUpgrade().size()} - what vanilla passes to {@code addTotalChunks}. */
    @Unique
    private static int countChunks(final List<net.minecraft.util.worldupdate.FileToUpgrade> files) {
        int total = 0;

        for (final net.minecraft.util.worldupdate.FileToUpgrade file : files) {
            total += file.chunksToUpgrade().size();
        }

        return total;
    }

    @Inject(
            method = "upgrade",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/worldupdate/RegionStorageUpgrader;processOnePosition(Lnet/minecraft/world/level/chunk/storage/SimpleRegionStorage;Lnet/minecraft/world/level/ChunkPos;)Z"
            )
    )
    private void cesiumFlush(CallbackInfo ci) {
        // A vanilla Anvil dimension upgraded through the original file list has no Cesium database attached;
        // flushing the worker's null database would NPE on the first chunk (this included).
        if (this.cesium$database != null && this.cesium$chunkCount % 1024 == 0
                && this.storage instanceof DatabaseActions databaseActions) {
            databaseActions.cesium$flush();
        }

        this.cesium$chunkCount++;
    }

    /**
     * Vanilla deliberately skips an unreadable Anvil chunk: {@code processOnePosition} catches the read failure
     * (logged as "Error upgrading chunk"), increments the skipped counter and keeps going. Reusing that policy for
     * a Cesium database would turn corrupt LMDB/zstd data into a "successful" upgrade and then boot the server, so
     * only the Cesium path is fail-closed here. The wrapper targets the read itself ({@code tryProcessOnePosition})
     * because the skip happens inside {@code processOnePosition}; an {@code IllegalStateException} is not one of the
     * exception types that method catches, so it propagates out of the upgrader. Anvil storage (no database
     * attached) keeps the original skip-and-log behaviour.
     */
    @WrapOperation(
            method = "processOnePosition",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/worldupdate/RegionStorageUpgrader;tryProcessOnePosition(Lnet/minecraft/world/level/chunk/storage/SimpleRegionStorage;Lnet/minecraft/world/level/ChunkPos;)Z"
            )
    )
    private boolean cesium$failOnReadError(
            final net.minecraft.util.worldupdate.RegionStorageUpgrader instance,
            final SimpleRegionStorage storage, final ChunkPos chunkPos, final Operation<Boolean> original
    ) {
        try {
            return original.call(instance, storage, chunkPos);
        } catch (final ReportedException | CompletionException failure) {
            if (this.cesium$database != null && failure.getCause() instanceof IOException) {
                throw new IllegalStateException("Could not read the Cesium record at " + chunkPos
                        + "; aborting the upgrade instead of skipping corrupt data and reporting success.", failure);
            }

            throw failure;
        }
    }

    @Redirect(
            method = "upgrade",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/storage/SimpleRegionStorage;close()V"
            )
    )
    public void cesiumClose(SimpleRegionStorage instance) throws Exception {
        if (this.cesium$closed) {
            return;
        }

        this.cesium$closed = true;
        UpgraderLifecycle.unregister((UpgraderAccess) (Object) this);

        // Drain first, close the database second. SimpleRegionStorage.close() is what runs
        // IOWorker.close() -> waitForShutdown(), i.e. it writes out every entry that is still queued - and
        // those writes are staged into the database. Closing the database before that drain (the original
        // order) made the last queued chunk/poi/entity write land on a closed instance, where stageChange
        // silently filled `pending` that nothing ever flushed.
        Throwable failure = null;

        try {
            instance.close();
        } catch (final Throwable t) {
            failure = t;
        }

        // ...and the database has to be closed even when the drain failed, otherwise the environment stays
        // memory-mapped (Windows then refuses to reopen or move the world folder).
        if (instance instanceof DatabaseActions databaseActions && this.cesium$database != null) {
            try {
                databaseActions.cesium$close();
            } catch (final Throwable closeFailure) {
                if (failure == null) {
                    failure = closeFailure;
                } else {
                    Throwables.addSuppressedQuietly(failure, closeFailure);
                }
            }
        }

        // A failed final commit is reported through a flag, not an exception. Treat it as a real upgrade failure;
        // otherwise vanilla's "Error upgrading chunk" catch would leave the run looking successful with lost data.
        // Likewise, LMDBInstance.close() swallows an env.close() failure (the file stays mapped); without checking
        // teardownComplete the upgrade reported FINISHED and the world then could not be opened until a restart.
        if (this.cesium$database != null) {
            if (this.cesium$database.closeFlushFailed()) {
                final IllegalStateException commitFailure =
                        new IllegalStateException("The final Cesium commit failed while closing the upgraded storage");

                if (failure == null) {
                    failure = commitFailure;
                } else {
                    Throwables.addSuppressedQuietly(failure, commitFailure);
                }
            }

            if (!this.cesium$database.teardownComplete()) {
                final IllegalStateException teardownFailure = new IllegalStateException(
                        "The Cesium database environment did not close cleanly (its file may still be mapped) after upgrading");

                if (failure == null) {
                    failure = teardownFailure;
                } else {
                    Throwables.addSuppressedQuietly(failure, teardownFailure);
                }
            }
        }

        if (failure != null) {
            this.cesium$markFailed();

            throw cesium$rethrow(failure);
        }
    }

    /**
     * The entries we hand to the upgrader carry {@code file() == null} (there is no region file behind an LMDB
     * key). Vanilla calls {@code onFileFinished(file())} after finishing an entry, which dereferences the file as
     * soon as {@code recreateRegionFiles} is set - a null dereference. That flag is refused before init now, but
     * keep this guard so a synthetic entry can never turn into a bare NPE if a future vanilla path calls it.
     */
    @WrapOperation(
            method = "upgrade",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/worldupdate/RegionStorageUpgrader;onFileFinished(Lnet/minecraft/world/level/chunk/storage/RegionFile;)V"
            )
    )
    private void cesium$skipOnFileFinished(
            final net.minecraft.util.worldupdate.RegionStorageUpgrader instance,
            final net.minecraft.world.level.chunk.storage.RegionFile file,
            final Operation<Void> original
    ) {
        if (file == null) {
            return;
        }

        original.call(instance, file);
    }

    /**
     * The recreate-region-files failure path logs which region file a chunk failed to upgrade on and
     * dereferences {@code file()} for it. Our synthesized entries have {@code file() == null}, so a datafix
     * failure in that mode would turn an already failing upgrade into a bare NullPointerException (the log
     * call sits outside the method's exception handling) instead of a diagnostic. Report "null" as the file
     * name and let the upgrader carry on with the next entry.
     */
    @WrapOperation(
            method = "upgrade",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/storage/RegionFile;getPath()Ljava/nio/file/Path;"
            )
    )
    private Path cesium$nullSafeRegionFilePath(
            final net.minecraft.world.level.chunk.storage.RegionFile file,
            final Operation<Path> original
    ) {
        return file == null ? null : original.call(file);
    }
}
