package de.yamayaki.cesium.mixin.core.chunks;

import com.mojang.datafixers.DataFixer;
import de.yamayaki.cesium.accessor.DatabaseSetter;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.accessor.SpecificationSetter;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.spec.WorldDatabaseSpecs;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
//? < 1.21.9 {
/*import net.minecraft.server.level.progress.ChunkProgressListener;
*///?}
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.entity.ChunkStatusUpdateListener;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.Executor;

@Mixin(ChunkMap.class)
public class MixinChunkMap {
    @Shadow
    @Final
    private PoiManager poiManager;

    // 26.3 note: the @Inject handler must mirror the target constructor parameter list exactly. 26.3 removed the
    // `Supplier<SavedDataStorage>` parameter that sat between ChunkStatusUpdateListener and TicketStorage in 26.2;
    // leaving it in the handler fails Mixin apply with "Invalid descriptor" at world load.
    @Inject(method = "<init>", at = @At("RETURN"))
    private void setCesiumDB(ServerLevel serverLevel, LevelStorageSource.LevelStorageAccess levelStorageAccess, DataFixer dataFixer, StructureTemplateManager structureTemplateManager, Executor executor, BlockableEventLoop blockableEventLoop, LightChunkGetter lightChunkGetter, ChunkGenerator chunkGenerator, /*? < 1.21.9 {*/ /*ChunkProgressListener chunkProgressListener, *//*?}*/ ChunkStatusUpdateListener chunkStatusUpdateListener, /*? if >= 1.21.5 {*/net.minecraft.world.level.TicketStorage ticketStorage, /*?}*/ int i, boolean bl, CallbackInfo ci) {
        LMDBInstance database = ((DatabaseSource) serverLevel).cesium$getStorage();

        ((DatabaseSetter) this.poiManager)
                .cesium$setStorage(database);

        ((DatabaseSetter) this)
                .cesium$setStorage(database);

        // Since 26.2, ChunkMap itself extends SimpleRegionStorage; register the chunk database specification
        ((SpecificationSetter) this)
                .cesium$setSpec(WorldDatabaseSpecs.CHUNK_DATA);
    }
}