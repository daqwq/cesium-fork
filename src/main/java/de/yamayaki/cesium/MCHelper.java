package de.yamayaki.cesium;

import de.yamayaki.cesium.maintenance.WorldInfo;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StreamTagVisitor;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.jetbrains.annotations.NotNull;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Executor;

public class MCHelper {
    public static void writeNbt(final @NotNull DataOutput output, final @NotNull CompoundTag input) throws IOException {
        NbtIo.write(input, output);
    }

    public static CompoundTag readNbt(final @NotNull DataInput input) throws IOException {
        return NbtIo.read(input);
    }

    public static void parseNbt(final @NotNull DataInput input, final @NotNull StreamTagVisitor scanner) throws IOException {
        NbtIo.parse(input, scanner/*? >= 1.20.4 {*/, net.minecraft.nbt.NbtAccounter.unlimitedHeap() /*?}*/);
    }

    public static void writeCompressedNbt(final @NotNull Path path, final @NotNull CompoundTag compoundTag) throws IOException {
        NbtIo.writeCompressed(compoundTag, path/*? <= 1.20.1 {*/ /*.toFile() *//*?}*/);
    }

    public static CompoundTag readCompressedNbt(final @NotNull Path path) throws IOException {
        return NbtIo.readCompressed(path/*? <= 1.20.1 {*/ /*.toFile() *//*?}*/ /*? >= 1.20.4 {*/, net.minecraft.nbt.NbtAccounter.unlimitedHeap() /*?}*/);
    }

    /*
     * See vanilla code net.minecraft.client.gui.screens.worldselection.OptimizeWorldScreen.create(...);
     */
    public static WorldInfo createWorldInfo(final @NotNull Minecraft minecraft, final @NotNull LevelStorageSource.LevelStorageAccess levelAccess) {
        final WorldOpenFlows openFlow = minecraft.createWorldOpenFlows();
        final PackRepository packRepo = ServerPacksSource.createPackRepository(levelAccess);

        try (final WorldStem stem = openFlow.loadWorldStem(levelAccess, levelAccess.getUnfixedDataTagWithFallback(), false, packRepo)) {
            return createWorldInfo(stem.registries().compositeAccess(), levelAccess);
        } catch (final Throwable t) {
            throw new RuntimeException("Failed to load world stem, can not access registry!", t);
        }
    }

    public static WorldInfo createWorldInfo(final @NotNull RegistryAccess registryAccess, final @NotNull LevelStorageSource.LevelStorageAccess levelAccess) {
        final WorldInfo.DimensionInfo[] dimensions = registryAccess
                //? if >= 1.21.2 {
                .lookupOrThrow(Registries.LEVEL_STEM)
                //?} else {
                /*.registryOrThrow(Registries.LEVEL_STEM)
                 *///?}
                .registryKeySet()
                .stream().map(Registries::levelStemToLevel)
                .map(level ->
                        new WorldInfo.DimensionInfo(levelAccess.getDimensionPath(level), level.identifier().toString())
                )
                .toArray(WorldInfo.DimensionInfo[]::new);

        // Since 26.2 the player related directories are no longer located in the world root but below
        // "players/" (players/data, players/stats and players/advancements), and the dimensions moved into
        // "dimensions/<namespace>/<path>".  Deriving the player root from the vanilla level resource keeps
        // the maintenance tasks in sync with what PlayerList/PlayerDataStorage actually use.
        final Path playerRoot = levelAccess.getLevelPath(LevelResource.PLAYER_DATA_DIR).getParent();

        // Carried explicitly rather than inferred from the player root's name: a world directory that happens to
        // be called "players" would otherwise make the maintenance guard refuse every world next to it.
        //
        // normalize() is load-bearing, not cosmetic. LevelResource.ROOT's id is the literal "." (verified in the
        // 26.2 bytecode: `ldc "String ."` before `putstatic ROOT`), and LevelDirectory.resourcePath() is
        // `path.resolve(r.id())`, so this returns "<world>/." - a path whose last element is ".". Every guard
        // below compares with Path.startsWith, which matches PATH ELEMENTS and not string prefixes, so
        // "<world>/players".startsWith("<world>/.") is false and both directions of the maintenance guard
        // (open while a task runs, task while the world is open) silently became no-ops.
        final Path worldRoot = levelAccess.getLevelPath(LevelResource.ROOT)
                .normalize();

        return new WorldInfo(playerRoot, worldRoot, dimensions);
    }

    public static RegionFileStorage openRegionStorage(final Path path) {
        /*? >=1.20.6 {*/
        var regionInfo = new net.minecraft.world.level.chunk.storage.RegionStorageInfo("cesium", null, path.getParent().getFileName().toString());
        /*?}*/
        
        return new RegionFileStorage(/*? >=1.20.6 {*/regionInfo, /*?}*/path, false);
    }

    public static Executor executorPool() {
        return Util.backgroundExecutor();
    }
}
