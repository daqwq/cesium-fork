package de.yamayaki.cesium.mixin.compat.c2me;

import de.yamayaki.cesium.accessor.C2MECompat;
import de.yamayaki.cesium.accessor.IOWorkerDatabaseAccess;
import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.lmdb.CorruptDataException;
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
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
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
    private void cesium$stageRaw(final ChunkPos pos, final byte[] bytes) {
        if (bytes == null) {
            this.cesium$stageTag(pos, null);
            return;
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            final CompoundTag tag = NbtIo.read(input, NbtAccounter.unlimitedHeap());
            this.cesium$stageTag(pos, tag);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to decode raw chunk data at " + pos, e);
        }
    }

    @Inject(method = "store(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$storeTag(final ChunkPos pos, final CompoundTag tag, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueWrite(() -> this.cesium$stageTag(pos, tag)));
    }

    @Inject(method = "store(Lnet/minecraft/world/level/ChunkPos;Ljava/util/function/Supplier;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$storeSupplier(final ChunkPos pos, final Supplier<CompoundTag> supplier, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueWrite(() -> {
            final CompoundTag tag = supplier != null ? supplier.get() : null;
            this.cesium$stageTag(pos, tag);
        }));
    }

    @Inject(method = "loadAsync(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$loadAsync(final ChunkPos pos, final CallbackInfoReturnable<CompletableFuture<Optional<CompoundTag>>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
        final CompletableFuture<Optional<CompoundTag>> result = new CompletableFuture<>();
        if (database.closed()) {
            this.cesium$logClosedRead(pos);
            result.complete(Optional.empty());
            cir.setReturnValue(result);
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                result.complete(Optional.ofNullable(database.getDatabase(spec).getValue(pos)));
            } catch (CorruptDataException e) {
                result.completeExceptionally(new IOException("Corrupt chunk data at " + pos, e));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        }, Thread::startVirtualThread);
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
        final LMDBInstance database = this.cesium$db();
        final DatabaseSpec<ChunkPos, CompoundTag> spec = this.cesium$spec();
        final CompletableFuture<Void> result = new CompletableFuture<>();
        if (database.closed()) {
            this.cesium$logClosedRead(pos);
            result.complete(null);
            cir.setReturnValue(result);
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                database.getDatabase(spec).scan(pos, scanner);
                result.complete(null);
            } catch (CorruptDataException e) {
                result.completeExceptionally(new IOException("Corrupt chunk data at " + pos, e));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        }, Thread::startVirtualThread);
        cir.setReturnValue(result);
    }

    @Inject(method = "setRawChunkData(Lnet/minecraft/world/level/ChunkPos;Ljava/util/concurrent/CompletableFuture;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$setRawChunkDataFuture(final ChunkPos pos, final CompletableFuture<byte[]> data, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueWrite(() -> {
            final byte[] bytes = data != null ? data.toCompletableFuture().join() : null;
            this.cesium$stageRaw(pos, bytes);
        }));
    }

    @Inject(method = "setRawChunkData(Lnet/minecraft/world/level/ChunkPos;[B)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), cancellable = true, remap = false)
    private void cesium$setRawChunkDataBytes(final ChunkPos pos, final byte[] data, final CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (!this.cesium$hasStorage()) {
            return;
        }
        cir.setReturnValue(this.cesium$enqueueWrite(() -> this.cesium$stageRaw(pos, data)));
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
