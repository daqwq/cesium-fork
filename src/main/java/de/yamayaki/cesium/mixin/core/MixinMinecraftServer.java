package de.yamayaki.cesium.mixin.core;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.common.ServerLevelLifecycle;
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
     * databases were opened, vanilla never closes the half-constructed levels (they are not in levels yet),
     * leaving their LMDB environments mapped and maintenance blocked until process exit.
     */
    @WrapMethod(method = "createLevels")
    private void cesium$wrapCreateLevels(final Operation<Void> original) {
        ServerLevelLifecycle.begin();

        try {
            original.call();
            ServerLevelLifecycle.finishSuccess();
        } catch (final Throwable failure) {
            final Throwable cleanupFailure = ServerLevelLifecycle.closeOnFailure();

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
        }
    }
}
