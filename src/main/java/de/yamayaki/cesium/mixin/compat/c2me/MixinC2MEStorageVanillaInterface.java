package de.yamayaki.cesium.mixin.compat.c2me;

import de.yamayaki.cesium.MCHelper;
import de.yamayaki.cesium.accessor.C2MECompat;
import de.yamayaki.cesium.accessor.IOWorkerDatabaseAccess;
import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.lmdb.CorruptDataException;
import de.yamayaki.cesium.common.lmdb.KVDatabase;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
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
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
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
    @Unique private CompletableFuture<Void> cesium$writeTail;
    @Unique private boolean cesium$backendDetached;
    /**
     * Writes that were submitted but have not been staged into KVDatabase yet. Mirrors C2ME's per-worker
     * cache so a read issued right after a store sees that write instead of the previous committed value.
     * Entries are removed as soon as the write chain task stages the value; reads of staged values after
     * that are served from KVDatabase's pending map. Bounded by the number of in-flight writes only.
     */
    @Unique private ConcurrentHashMap<ChunkPos, CompletableFuture<Optional<CompoundTag>>> cesium$inflightWrites;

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
    private ConcurrentHashMap<ChunkPos, CompletableFuture<Optional<CompoundTag>>> cesium$inflight() {
        ConcurrentHashMap<ChunkPos, CompletableFuture<Optional<CompoundTag>>> map = this.cesium$inflightWrites;
        if (map == null) {
            synchronized (this) {
                map = this.cesium$inflightWrites;
                if (map == null) {
                    map = new ConcurrentHashMap<>();
                    this.cesium$inflightWrites = map;
                }
            }
        }
        return map;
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
     * C2ME's backend is a per-worker FIFO thread; use an ordered future chain so chunk writes for the same
     * worker are staged in submission order, while still keeping serialization/compression off the caller thread.
     */
    @Unique
    private CompletableFuture<Void> cesium$enqueueWrite(final Runnable task) {
        synchronized (this) {
            CompletableFuture<Void> previous = this.cesium$writeTail;
            if (previous == null) {
                previous = CompletableFuture.completedFuture(null);
            }
            final CompletableFuture<Void> next = previous.handle((v, t) -> null)
                    .thenRunAsync(task, Thread::startVirtualThread);
            this.cesium$writeTail = next.handle((v, t) -> null);
            return next;
        }
    }

    /**
     * Enqueue a write that first produces the tag (possibly by waiting on a raw-data future) and then stages it.
     * The returned read cache entry is visible immediately, so a read that races the write waits for this task
     * and observes the new value, just like C2ME's backend cache.
     */
    @Unique
    private CompletableFuture<Void> cesium$enqueueTrackedWrite(final ChunkPos pos, final Supplier<CompoundTag> producer) {
        final CompletableFuture<Optional<CompoundTag>> inflight = new CompletableFuture<>();
        this.cesium$inflight().put(pos, inflight);
        try {
            return this.cesium$enqueueWrite(() -> {
                try {
                    final CompoundTag tag = producer.get();
                    this.cesium$stageTag(pos, tag);
                    inflight.complete(Optional.ofNullable(tag));
                } catch (final Throwable t) {
                    inflight.completeExceptionally(t);
                    throw t;
                } finally {
                    this.cesium$inflight().remove(pos, inflight);
                }
            });
        } catch (final Throwable t) {
            this.cesium$inflight().remove(pos, inflight);
            inflight.completeExceptionally(t);
            throw t;
        }
    }

    @Unique
    private void cesium$stageTag(final ChunkPos pos, final CompoundTag tag) {
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
        if (database == null || spec == null) {
            return;
        }
        if (database.closed()) {
            CESIUM$LOGGER.error("Dropping a write for {} in '{}': the database is already closed", pos, spec.name());
            return;
        }
        database.getDatabase(spec).stageChange(pos, tag);
    }

    @Unique
    private CompoundTag cesium$parseRaw(final ChunkPos pos, final byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            return NbtIo.read(input, NbtAccounter.unlimitedHeap());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to decode raw chunk data at " + pos, e);
        }
    }

    @Unique
    private CompletableFuture<Optional<CompoundTag>> cesium$readVisible(final ChunkPos pos, final LMDBInstance database,
                                                                         final DatabaseSpec<ChunkPos, CompoundTag> spec,
                                                                         final CompletableFuture<Optional<CompoundTag>> result) {
        if (database.closed()) {
            this.cesium$logClosedRead(pos);
            result.complete(Optional.empty());
            return result;
        }
        CompletableFuture.runAsync(() -> {
            try {
                final KVDatabase<ChunkPos, CompoundTag> kv = database.getDatabase(spec);
                final KVDatabase.StagedValue<CompoundTag> staged = kv.getStagedValue(pos);
                if (staged.staged()) {
                    result.complete(Optional.ofNullable(staged.value()));
                } else {
                    result.complete(Optional.ofNullable(kv.getValue(pos)));
                }
            } catch (CorruptDataException e) {
                result.completeExceptionally(new IOException("Corrupt chunk data at " + pos, e));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        }, Thread::startVirtualThread);
        return result;
    }

    @Unique
    private CompletableFuture<Void> cesium$scanVisible(final ChunkPos pos, final StreamTagVisitor scanner,
                                                        final LMDBInstance database, final DatabaseSpec<ChunkPos, CompoundTag> spec,
                                                        final CompletableFuture<Void> result) {
        if (database.closed()) {
            this.cesium$logClosedRead(pos);
            result.complete(null);
            return result;
        }
        CompletableFuture.runAsync(() -> {
            try {
                final KVDatabase<ChunkPos, CompoundTag> kv = database.getDatabase(spec);
                if (!kv.scanStaged(pos, scanner)) {
                    kv.scan(pos, scanner);
                }
                result.complete(null);
            } catch (CorruptDataException e) {
                result.completeExceptionally(new IOException("Corrupt chunk data at " + pos, e));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        }, Thread::startVirtualThread);
        return result;
    }

    @Unique
    private void cesium$scanTag(final ChunkPos pos, final CompoundTag tag, final StreamTagVisitor scanner) {
        try {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                MCHelper.writeNbt(output, tag);
            }
            try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                MCHelper.parseNbt(input, scanner);
            }
        } catch (final Throwable t) {
            throw new CorruptDataException("Failed to scan staged chunk data at " + pos, t);
        }
    }

    @Inject(method = "store(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$storeTag(final ChunkPos pos, final CompoundTag tag, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueTrackedWrite(pos, () -> tag));
    }

    @Inject(method = "store(Lnet/minecraft/world/level/ChunkPos;Ljava/util/function/Supplier;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$storeSupplier(final ChunkPos pos, final Supplier<CompoundTag> supplier, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueTrackedWrite(pos, () -> supplier != null ? supplier.get() : null));
    }

    @Inject(method = "loadAsync(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$loadAsync(final ChunkPos pos, final CallbackInfoReturnable<CompletableFuture<Optional<CompoundTag>>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
        if (database.closed()) {
            this.cesium$logClosedRead(pos);
            final CompletableFuture<Optional<CompoundTag>> closed = new CompletableFuture<>();
            closed.complete(Optional.empty());
            cir.setReturnValue(closed);
            return;
        }
        final CompletableFuture<Optional<CompoundTag>> inflight = this.cesium$inflight().get(pos);
        if (inflight != null) {
            final CompletableFuture<Optional<CompoundTag>> result = new CompletableFuture<>();
            inflight.whenComplete((cached, throwable) -> {
                if (throwable != null) {
                    this.cesium$inflight().remove(pos, inflight);
                    this.cesium$readVisible(pos, database, spec, result);
                } else {
                    result.complete(cached);
                }
            });
            cir.setReturnValue(result);
            return;
        }
        cir.setReturnValue(this.cesium$readVisible(pos, database, spec, new CompletableFuture<>()));
    }

    @Inject(method = "scanChunk(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/StreamTagVisitor;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$scanChunk(final ChunkPos pos, final StreamTagVisitor scanner, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        if (scanner == null) {
            throw new NullPointerException("scanner");
        }
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
        if (database.closed()) {
            this.cesium$logClosedRead(pos);
            final CompletableFuture<Void> closed = new CompletableFuture<>();
            closed.complete(null);
            cir.setReturnValue(closed);
            return;
        }
        final CompletableFuture<Void> result = new CompletableFuture<>();
        final CompletableFuture<Optional<CompoundTag>> inflight = this.cesium$inflight().get(pos);
        if (inflight != null) {
            inflight.whenComplete((cached, throwable) -> {
                if (throwable != null) {
                    this.cesium$inflight().remove(pos, inflight);
                    this.cesium$scanVisible(pos, scanner, database, spec, result);
                } else {
                    CompletableFuture.runAsync(() -> {
                        try {
                            if (cached.isPresent()) {
                                this.cesium$scanTag(pos, cached.get(), scanner);
                            }
                            result.complete(null);
                        } catch (CorruptDataException e) {
                            result.completeExceptionally(new IOException("Corrupt chunk data at " + pos, e));
                        } catch (Throwable t) {
                            result.completeExceptionally(t);
                        }
                    }, Thread::startVirtualThread);
                }
            });
            cir.setReturnValue(result);
            return;
        }
        cir.setReturnValue(this.cesium$scanVisible(pos, scanner, database, spec, result));
    }

    @Inject(method = "setRawChunkData(Lnet/minecraft/world/level/ChunkPos;Ljava/util/concurrent/CompletableFuture;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$setRawChunkDataFuture(final ChunkPos pos, final CompletableFuture<byte[]> data, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueTrackedWrite(pos,
                () -> this.cesium$parseRaw(pos, data != null ? data.toCompletableFuture().join() : null)));
    }

    @Inject(method = "setRawChunkData(Lnet/minecraft/world/level/ChunkPos;[B)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$setRawChunkDataBytes(final ChunkPos pos, final byte[] data, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueTrackedWrite(pos, () -> this.cesium$parseRaw(pos, data)));
    }

    @Inject(method = "synchronize(Z)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$synchronize(final boolean sync, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueWrite(() -> {
            final LMDBInstance database = this.cesium$db();
            if (database != null && !database.closed()) {
                database.flushChanges();
            }
        }));
    }

    /**
     * C2MEStorageVanillaInterface.close() only closes its backend thread; unlike vanilla IOWorker.close() it
     * does not wait for queued writes. Drain our write chain and commit staged changes first, while the
     * ServerLevel database is still open (its close runs after the storage close returns).
     */
    @Inject(method = "close()V", at = @At("HEAD"), remap = false)
    private void cesium$close(final CallbackInfo ci) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        try {
            this.cesium$enqueueWrite(() -> {
                final LMDBInstance database = this.cesium$db();
                if (database != null && !database.closed()) {
                    database.flushChanges();
                }
            }).join();
        } catch (final Throwable t) {
            CESIUM$LOGGER.warn("Failed to flush Cesium changes while closing C2ME storage", t);
        }
    }

    @Override
    public void cesium$detachC2MEBackend() {
        if (this.cesium$backendDetached) {
            return;
        }
        this.cesium$backendDetached = true;
        try {
            final Field field = this.getClass().getDeclaredField("backend");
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
