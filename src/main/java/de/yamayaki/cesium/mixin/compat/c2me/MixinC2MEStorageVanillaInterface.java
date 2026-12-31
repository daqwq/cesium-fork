package de.yamayaki.cesium.mixin.compat.c2me;

import de.yamayaki.cesium.accessor.C2MECompat;
import de.yamayaki.cesium.accessor.IOWorkerDatabaseAccess;
import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.lmdb.CorruptDataException;
import de.yamayaki.cesium.common.lmdb.KVDatabase;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StreamTagVisitor;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * Optional C2ME integration. C2ME's chunk-IO rewrite replaces every SimpleRegionStorage's IOWorker with
 * C2MEStorageVanillaInterface, which normally talks to its own vanilla RegionFileStorage backend and
 * bypasses Cesium's LMDB-backed IOWorker hooks. When Cesium has attached its database/spec to this worker,
 * route the whole IOWorker contract through the same LMDB database as the vanilla IOWorker path, and stop
 * C2ME's idle vanilla RegionFileStorage backend so it never touches Anvil files.
 */
@Mixin(targets = "com.ishland.c2me.rewrites.chunkio.common.C2MEStorageVanillaInterface", remap = false)
public abstract class MixinC2MEStorageVanillaInterface implements C2MECompat {
    private static final Logger CESIUM$LOGGER = LoggerFactory.getLogger("Cesium/C2ME");

    @Unique private boolean cesium$loggedClosedRead;
    @Unique private volatile boolean cesium$closedFlag;
    @Unique private volatile boolean cesium$backendDetached;
    /** Guarded by synchronized(this): per-chunk FIFO tails so writes to different positions never block each other. */
    @Unique private Map<ChunkPos, CompletableFuture<Void>> cesium$keyTails;
    @Unique private CompletableFuture<Void> cesium$closeFuture;

    @Unique
    private IOWorkerDatabaseAccess cesium$access() {
        return (IOWorkerDatabaseAccess) (Object) this;
    }

    @Unique
    private LMDBInstance cesium$db() {
        return this.cesium$access().cesium$getStorage();
    }

    @Unique
    @SuppressWarnings("unchecked")
    private DatabaseSpec<ChunkPos, CompoundTag> cesium$spec() {
        return (DatabaseSpec<ChunkPos, CompoundTag>) (DatabaseSpec<?, ?>) this.cesium$access().cesium$getSpec();
    }

    @Unique
    private boolean cesium$hasStorage() {
        return this.cesium$db() != null && this.cesium$spec() != null;
    }

    @Unique
    private <T> CompletableFuture<T> cesium$failedFuture(final Throwable t) {
        final CompletableFuture<T> future = new CompletableFuture<>();
        future.completeExceptionally(t);
        return future;
    }

    @Unique
    private void cesium$logClosedRead(final ChunkPos chunkPos) {
        if (!this.cesium$loggedClosedRead) {
            this.cesium$loggedClosedRead = true;
            final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
            CESIUM$LOGGER.warn("Reading {} from '{}' after the database was closed; treating it as empty",
                    chunkPos, spec != null ? spec.name() : "?");
        }
    }

    /**
     * Per-position FIFO write chain (like C2ME's cache/writeBacklog keyed by ChunkPos). A slow or pending raw
     * serialization future only delays later writes to the SAME position, never unrelated chunks on this worker.
     */
    @Unique
    private CompletableFuture<Void> cesium$enqueueKeyWrite(final ChunkPos pos, final Supplier<CompletableFuture<CompoundTag>> producer) {
        final Map<ChunkPos, CompletableFuture<Void>> map;
        final CompletableFuture<Void> tail;

        synchronized (this) {
            if (this.cesium$closedFlag) {
                return this.cesium$failedFuture(new RejectedExecutionException("C2ME storage worker is closing/closed"));
            }

            if (this.cesium$keyTails == null) {
                this.cesium$keyTails = new HashMap<>();
            }

            map = this.cesium$keyTails;
            final CompletableFuture<Void> previous = map.get(pos);
            final CompletableFuture<Void> barrier = previous == null
                    ? CompletableFuture.completedFuture(null)
                    : previous.handle((v, t) -> null);
            final CompletableFuture<CompoundTag> valueStage = barrier.thenComposeAsync(ignored -> {
                final CompletableFuture<CompoundTag> produced = producer.get();
                return produced != null ? produced : CompletableFuture.completedFuture(null);
            }, Thread::startVirtualThread);

            tail = valueStage.thenApply(value -> (Void) null);
            map.put(pos, tail);
        }

        tail.whenComplete((v, t) -> {
            synchronized (this) {
                map.remove(pos, tail);
            }
        });

        return tail;
    }

    @Unique
    private void cesium$stageTagChecked(final ChunkPos pos, final CompoundTag tag) {
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();

        if (database == null || spec == null || database.closed()) {
            throw new IllegalStateException("Database is closed; write for " + pos + " was not stored");
        }

        final KVDatabase<ChunkPos, CompoundTag> kv = database.getDatabase(spec);

        if (!kv.tryStageChange(pos, tag)) {
            throw new IllegalStateException("Database is shutting down; write for " + pos + " in '" + spec.name() + "' was rejected");
        }
    }

    @Unique
    private CompoundTag cesium$parseRaw(final ChunkPos pos, final byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            final CompoundTag tag = NbtIo.read(input, NbtAccounter.unlimitedHeap());

            if (input.available() != 0) {
                throw new IOException("Raw chunk data at " + pos + " has " + input.available()
                        + " trailing byte(s) after its NBT tag; refusing to accept a truncated value");
            }

            return tag;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to decode raw chunk data at " + pos, e);
        }
    }

    @Unique
    private void cesium$chainAfterKey(final ChunkPos pos, final Runnable task, final CompletableFuture<?> result) {
        final CompletableFuture<Void> tail;

        synchronized (this) {
            tail = this.cesium$keyTails != null ? this.cesium$keyTails.get(pos) : null;
        }

        final CompletableFuture<Void> barrier = tail == null
                ? CompletableFuture.completedFuture(null)
                : tail.handle((v, t) -> null);

        try {
            // thenRunAsync catches executor failures into the returned (previously discarded) stage; without
            // observing that stage a rejected Thread.startVirtualThread left `result` incomplete forever.
            barrier.thenRunAsync(task, Thread::startVirtualThread)
                    .whenComplete((ignored, failure) -> {
                        if (failure != null) {
                            result.completeExceptionally(failure);
                        }
                    });
        } catch (final Throwable t) {
            result.completeExceptionally(t);
        }
    }

    @Unique
    private void cesium$readVisible(final ChunkPos pos, final LMDBInstance database,
                                    final DatabaseSpec<ChunkPos, CompoundTag> spec,
                                    final CompletableFuture<Optional<CompoundTag>> result) {
        try {
            if (database.closed()) {
                this.cesium$logClosedRead(pos);
                result.complete(Optional.empty());
                return;
            }

            result.complete(Optional.ofNullable(database.getDatabase(spec).getValue(pos)));
        } catch (CorruptDataException e) {
            result.completeExceptionally(new IOException("Corrupt chunk data at " + pos, e));
        } catch (Throwable t) {
            result.completeExceptionally(t);
        }
    }

    @Unique
    private void cesium$scanVisible(final ChunkPos pos, final StreamTagVisitor scanner,
                                    final LMDBInstance database, final DatabaseSpec<ChunkPos, CompoundTag> spec,
                                    final CompletableFuture<Void> result) {
        try {
            if (database.closed()) {
                this.cesium$logClosedRead(pos);
                result.complete(null);
                return;
            }

            database.getDatabase(spec).scan(pos, scanner);
            result.complete(null);
        } catch (CorruptDataException e) {
            result.completeExceptionally(new IOException("Corrupt chunk data at " + pos, e));
        } catch (Throwable t) {
            result.completeExceptionally(t);
        }
    }

    @Inject(method = "store(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$storeTag(final ChunkPos pos, final CompoundTag tag, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        if (SharedConstants.DEBUG_DONT_SAVE_WORLD) {
            cir.setReturnValue(CompletableFuture.completedFuture(null));
            return;
        }
        cir.setReturnValue(this.cesium$enqueueKeyWrite(pos, () -> {
            this.cesium$stageTagChecked(pos, tag);
            return CompletableFuture.completedFuture(tag);
        }));
    }

    @Inject(method = "store(Lnet/minecraft/world/level/ChunkPos;Ljava/util/function/Supplier;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$storeSupplier(final ChunkPos pos, final Supplier<CompoundTag> supplier, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        if (SharedConstants.DEBUG_DONT_SAVE_WORLD) {
            cir.setReturnValue(CompletableFuture.completedFuture(null));
            return;
        }
        cir.setReturnValue(this.cesium$enqueueKeyWrite(pos, () -> {
            final CompoundTag resolved = supplier != null ? supplier.get() : null;
            this.cesium$stageTagChecked(pos, resolved);
            return CompletableFuture.completedFuture(resolved);
        }));
    }

    @Inject(method = "loadAsync(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$loadAsync(final ChunkPos pos, final CallbackInfoReturnable<CompletableFuture<Optional<CompoundTag>>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        if (this.cesium$closedFlag) {
            cir.setReturnValue(this.cesium$failedFuture(new CancellationException("Storage worker is closed")));
            return;
        }
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
        final CompletableFuture<Optional<CompoundTag>> result = new CompletableFuture<>();
        this.cesium$chainAfterKey(pos, () -> this.cesium$readVisible(pos, database, spec, result), result);
        cir.setReturnValue(result);
    }

    @Inject(method = "scanChunk(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/StreamTagVisitor;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$scanChunk(final ChunkPos pos, final StreamTagVisitor scanner, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        if (scanner == null) {
            throw new NullPointerException("scanner");
        }
        if (this.cesium$closedFlag) {
            cir.setReturnValue(this.cesium$failedFuture(new CancellationException("Storage worker is closed")));
            return;
        }
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
        final CompletableFuture<Void> result = new CompletableFuture<>();
        this.cesium$chainAfterKey(pos, () -> this.cesium$scanVisible(pos, scanner, database, spec, result), result);
        cir.setReturnValue(result);
    }

    @Inject(method = "setRawChunkData(Lnet/minecraft/world/level/ChunkPos;Ljava/util/concurrent/CompletableFuture;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$setRawChunkDataFuture(final ChunkPos pos, final CompletableFuture<byte[]> data, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        if (SharedConstants.DEBUG_DONT_SAVE_WORLD) {
            cir.setReturnValue(CompletableFuture.completedFuture(null));
            return;
        }
        cir.setReturnValue(this.cesium$enqueueKeyWrite(pos, () -> {
            if (data == null) {
                this.cesium$stageTagChecked(pos, null);
                return CompletableFuture.completedFuture(null);
            }
            // Non-blocking composition: never .join() a serializer future on a chain/worker thread.
            return data.toCompletableFuture().thenApplyAsync(bytes -> {
                final CompoundTag tag = this.cesium$parseRaw(pos, bytes);
                this.cesium$stageTagChecked(pos, tag);
                return tag;
            }, Thread::startVirtualThread);
        }));
    }

    @Inject(method = "setRawChunkData(Lnet/minecraft/world/level/ChunkPos;[B)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$setRawChunkDataBytes(final ChunkPos pos, final byte[] data, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        if (SharedConstants.DEBUG_DONT_SAVE_WORLD) {
            cir.setReturnValue(CompletableFuture.completedFuture(null));
            return;
        }
        cir.setReturnValue(this.cesium$enqueueKeyWrite(pos, () -> {
            final CompoundTag tag = this.cesium$parseRaw(pos, data);
            this.cesium$stageTagChecked(pos, tag);
            return CompletableFuture.completedFuture(tag);
        }));
    }

    @Inject(method = "synchronize(Z)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$synchronize(final boolean sync, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        final List<CompletableFuture<Void>> snapshot;
        synchronized (this) {
            final LMDBInstance database = this.cesium$db();
            if (this.cesium$closedFlag) {
                cir.setReturnValue(this.cesium$failedFuture(new RejectedExecutionException("Storage worker is closed")));
                return;
            }

            if (database == null || database.closed()) {
                // R72: the database can already be closed while the vanilla IOWorker contract is still in use -
                // after a failed createLevels the shutdown path saves every level that was constructed, and
                // Cesium has just closed those databases. The vanilla path (MixinIOWorker.cesium$flush) has
                // nothing to flush and returns normally; a failed future here threw out of stopServer and
                // skipped the rest of its cleanup (level close, session lock release).
                cir.setReturnValue(CompletableFuture.completedFuture(null));
                return;
            }

            snapshot = this.cesium$keyTails == null
                    ? List.of()
                    : new ArrayList<>(this.cesium$keyTails.values());
        }

        try {
            final CompletableFuture<Void> writes = CompletableFuture.allOf(snapshot.toArray(CompletableFuture[]::new));

            cir.setReturnValue(writes
                    .handle((v, t) -> null)
                    .thenRunAsync(() -> {
                        final LMDBInstance database = this.cesium$db();

                        if (database != null && !database.closed()) {
                            database.flushChanges();
                        }
                        // A database closed while the accepted writes were draining has nothing left to flush
                        // (R72); a failed write still surfaces through the `writes` stage below.
                    }, Thread::startVirtualThread)
                    // Flush what is still valid, then surface a failed write like vanilla's synchronize does;
                    // the old unconditional .handle(...) turned every failed accepted write into a clean success.
                    .thenCompose(ignored -> writes.thenApply(x -> (Void) null)));
        } catch (final Throwable t) {
            cir.setReturnValue(this.cesium$failedFuture(t));
        }
    }

    /**
     * Seal the worker against new writes first, then drain all per-key chains accepted before close and flush
     * while the ServerLevel database is still open. Concurrent/late stores receive an exceptional future instead
     * of being silently dropped after a successful-looking store.
     */
    @Inject(method = "close()V", at = @At("HEAD"), remap = false)
    private void cesium$close(final CallbackInfo ci) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        final List<CompletableFuture<Void>> snapshot;
        final CompletableFuture<Void> drainFuture;
        final boolean runDrain;

        synchronized (this) {
            if (this.cesium$closeFuture == null) {
                this.cesium$closedFlag = true;
                this.cesium$closeFuture = new CompletableFuture<>();
                drainFuture = this.cesium$closeFuture;
                snapshot = this.cesium$keyTails == null ? List.of() : new ArrayList<>(this.cesium$keyTails.values());
                runDrain = true;
            } else {
                drainFuture = this.cesium$closeFuture;
                snapshot = null;
                runDrain = false;
            }
        }

        if (runDrain) {
            try {
                if (!snapshot.isEmpty()) {
                    final CompletableFuture<Void> writes = CompletableFuture.allOf(snapshot.toArray(CompletableFuture[]::new));

                    writes.handle((v, t) -> {
                        if (t != null) {
                            CESIUM$LOGGER.warn("A Cesium write in this C2ME worker failed before close; draining the rest and flushing what was accepted", t);
                        }

                        return null;
                    }).join();
                }

                final LMDBInstance database = this.cesium$db();
                if (database != null && !database.closed()) {
                    database.flushChanges();
                }

                drainFuture.complete(null);
            } catch (final Throwable t) {
                drainFuture.completeExceptionally(t);
                CESIUM$LOGGER.warn("Failed to drain/flush Cesium changes while closing C2ME storage", t);
            }
        } else {
            try {
                drainFuture.join();
            } catch (final Throwable ignored) {
                // The owner close already logged the failure.
            }
        }
    }

    @Override
    public void cesium$detachC2MEBackend() {
        if (this.cesium$backendDetached) {
            return;
        }
        this.cesium$backendDetached = true;
        try {
            Field field = null;

            for (Class<?> type = this.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    field = type.getDeclaredField("backend");
                    break;
                } catch (NoSuchFieldException notHere) {
                    // Walk up the hierarchy in case another mod subclasses the C2ME worker.
                }
            }

            if (field == null) {
                throw new NoSuchFieldException("backend");
            }

            field.setAccessible(true);
            final Object backend = field.get(this);
            if (backend == null) {
                return;
            }
            final Method close = backend.getClass().getMethod("close");
            final Object result = close.invoke(backend);
            if (result instanceof CompletableFuture<?> future) {
                future.join();
            }
        } catch (Throwable t) {
            CESIUM$LOGGER.warn("Failed to stop C2ME chunk-IO backend after Cesium took over; the idle backend is harmless", t);
        }
    }
}
