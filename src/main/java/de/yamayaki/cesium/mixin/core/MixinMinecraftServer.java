package de.yamayaki.cesium.mixin.core;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.common.ServerLevelLifecycle;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.Throwables;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer {
    private static final Logger LOGGER = LoggerFactory.getLogger(MixinMinecraftServer.class);

    @Shadow private PlayerList playerList;
    @Shadow @Final private Map<ResourceKey<Level>, ServerLevel> levels;
    @Shadow public abstract PlayerList getPlayerList();

    @Unique private ExecutorService saveExecutor = null;
    @Unique private CompletableFuture<Void> saveFuture = null;

    @Inject(method = "<init>", at = @At("RETURN"))
    public void startExecutor(final CallbackInfo ci) {
        if (this.saveExecutor != null) {
            throw new IllegalStateException("Save Executor already set!");
        }

        this.saveExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "Cesium-Async-Save");
            // Daemon so an exception that aborts stopServer before its TAIL cannot keep the JVM alive forever.
            thread.setDaemon(true);
            return thread;
        });
    }

    @Inject(method = "tickServer", at = @At("RETURN"))
    public void cesium$saveData(final BooleanSupplier booleanSupplier, final CallbackInfo ci) {
        if (this.saveExecutor == null || (this.saveFuture != null && !this.saveFuture.isDone())) {
            return;
        }

        if (CesiumMod.config().saveAfterTick()) {
            this.cesium$autosaveData();
        }

        this.saveFuture = CompletableFuture.runAsync(() -> {
            ((DatabaseSource) this.playerList).cesium$getStorage().flushChanges();
            for (final ServerLevel level : this.levels.values()) {
                ((DatabaseSource) level).cesium$getStorage().flushChanges();
            }
        }, this.saveExecutor).whenComplete((ignored, throwable) -> {
            // Without this the future swallowed a failed commit completely: it only surfaced at shutdown, when
            // the final flush failed too. The staged changes are retried on the next tick either way.
            if (throwable != null) {
                LOGGER.error("A periodic Cesium flush failed; its changes stay staged and will be retried", throwable);
            }
        });
    }

    /**
     * Tracks databases opened while ServerLevel constructors run. If createLevels fails after one or more
     * databases were opened, the databases of half-constructed levels (not in levels yet) are closed here;
     * databases of levels vanilla already installed in {@code levels} before the failure stay open and are closed
     * by the level / stopServer as usual (R73).
     */
    @WrapMethod(method = "createLevels")
    private void cesium$wrapCreateLevels(final Operation<Void> original) {
        ServerLevelLifecycle.begin();

        try {
            original.call();
            ServerLevelLifecycle.finishSuccess();
        } catch (final Throwable failure) {
            final Throwable cleanupFailure = ServerLevelLifecycle.closeOnFailure(this.levels::containsValue);

            if (cleanupFailure != null) {
                Throwables.addSuppressedQuietly(failure, cleanupFailure);
            }

            throw cesium$rethrow(failure);
        }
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

    @Unique
    private void cesium$autosaveData() {
        // Save player data
        this.getPlayerList().saveAll();

        // Save chunk data
        for (final ServerLevel serverLevel : this.levels.values()) {
            serverLevel.save(null, false, false);
        }
    }

    /**
     * Joins the (possibly still running) flush of the last tick BEFORE vanilla starts tearing storages down:
     * the player database is closed in the middle of stopServer (removeAll) and every level database is closed
     * when its ServerLevel closes. Waiting until TAIL used to leave a window in which the async task flushed
     * into an already closed environment.
     * <p>
     * Wrapping the whole method (instead of HEAD/TAIL injections) also guarantees the save executor is shut
     * down when stopServer throws before its TAIL: a TAIL injection does not run on an exceptional return,
     * leaving one daemon Cesium-Async-Save thread per stopped integrated/dedicated server until the JVM exits.
     */
    @WrapMethod(method = "stopServer")
    private void cesium$wrapStopServer(final Operation<Void> original) {
        if (this.saveFuture != null) {
            try {
                this.saveFuture.join();
            } catch (final Throwable t) {
                // A failed periodic flush must not abort the whole shutdown sequence: every database still
                // gets its own final flush in close(), which is where a genuine commit problem resurfaces.
                LOGGER.warn("The periodic save task failed during server stop", t);
            }
        }

        this.saveFuture = null;

        try {
            original.call();
        } finally {
            this.saveFuture = null;

            if (this.saveExecutor != null) {
                this.saveExecutor.shutdown();
                this.saveExecutor = null;
            }

            // R73: also close level databases when stopServer threw before (or inside) its own level-close loop.
            this.cesium$closeRemainingLevelDatabases();
        }
    }

    /**
     * Closes every level database that is still open after {@code stopServer} returned or threw (R73). Normally
     * each {@code ServerLevel.close()} closes its own database, but when stopServer throws earlier (a failed
     * save/synchronize join, a RuntimeException inside the close loop) the remaining levels keep their LMDB
     * environments mapped, their staged writes uncommitted and maintenance tasks refused for the world. Closing
     * an already closed instance is a no-op, so this also runs harmlessly after a normal stop.
     */
    @Unique
    private void cesium$closeRemainingLevelDatabases() {
        if (this.levels == null) {
            return;
        }

        for (final ServerLevel level : this.levels.values()) {
            try {
                final LMDBInstance storage = ((DatabaseSource) level).cesium$getStorage();

                if (storage == null) {
                    continue;
                }

                if (storage.closed()) {
                    // Its ServerLevel.close() already ran (normal stop) or closed the database in its finally.
                    continue;
                }

                // R74: stopServer threw before reaching its level-close loop. Closing the database directly here
                // would seal its staging while this level's IOWorkers (ChunkMap / EntityStorage / PoiManager)
                // still hold queued writes. ServerLevel.close() drains those workers first and its finally
                // (MixinServerLevel.cesium$closeDatabase) closes the database. The direct close below stays as a
                // fallback for when level.close() itself failed.
                try {
                    level.close();
                } catch (final Throwable closeFailure) {
                    LOGGER.error("Could not close level {} cleanly during the failed server stop; closing its database directly",
                            level.dimension(), closeFailure);
                }

                if (!storage.closed()) {
                    storage.close();
                }

                if (storage.closeFlushFailed()) {
                    LOGGER.error("Closing the database of level {} during server stop could not commit staged changes",
                            level.dimension());
                }

                if (!storage.teardownComplete()) {
                    LOGGER.error("Closing the database of level {} during server stop left its environment mapped",
                            level.dimension());
                }
            } catch (final Throwable closeFailure) {
                LOGGER.error("Could not close the database of level {} during server stop", level.dimension(), closeFailure);
            }
        }
    }
}
