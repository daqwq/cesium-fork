package de.yamayaki.cesium.mixin.core.chunks;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.common.ServerLevelLifecycle;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
//? < 1.21.9 {
/*import net.minecraft.server.level.progress.ChunkProgressListener;
 *///?}
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.ServerLevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executor;

@Mixin(ServerLevel.class)
public class MixinServerLevel implements DatabaseSource {
    @Unique
    private LMDBInstance database;

    @Inject(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/MinecraftServer;getFixerUpper()Lcom/mojang/datafixers/DataFixer;",
                    shift = At.Shift.AFTER
            )
    )
    // 26.4 note: the ServerLevel constructor dropped the trailing `long`/`boolean` pair of 26.2/26.3; its
    // signature is now (MinecraftServer, Executor, LevelStorageAccess, ServerLevelData, ResourceKey, LevelStem,
    // List<CustomSpawner>, boolean). Keep the @Inject handler in exact parameter order or Mixin fails to apply.
    public void initCesiumChunkStorage(MinecraftServer minecraftServer, Executor executor, LevelStorageSource.LevelStorageAccess levelStorageAccess, ServerLevelData serverLevelData, ResourceKey resourceKey, LevelStem levelStem, /*? < 1.21.9 {*/ /*ChunkProgressListener chunkProgressListener, *//*?*/ List list, boolean bl, CallbackInfo ci) {
        final LMDBInstance opened = CesiumMod.openWorldDB(levelStorageAccess.getDimensionPath(resourceKey));
        this.database = opened;
        // Tracked by the createLevels wrapper: if this constructor throws later, vanilla never calls close().
        ServerLevelLifecycle.register(this, opened);
    }

    /**
     * Closes the database even when {@code super.close()} throws.
     * <p>
     * A {@code @Inject(at = RETURN)} does not run on an exceptional exit, and {@code stopServer} only logs an
     * exception thrown by a level's close. The result was a database that never committed its last changes and
     * whose file stayed memory-mapped. {@code @WrapMethod} puts the close into {@code finally}.
     */
    @WrapMethod(method = "close")
    private void cesium$closeDatabase(final Operation<Void> original) throws IOException {
        try {
            original.call();
        } finally {
            if (this.database != null) {
                this.database.close();
            }
        }
    }

    @Override
    public LMDBInstance cesium$getStorage() {
        return this.database;
    }
}
