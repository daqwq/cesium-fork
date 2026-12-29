package de.yamayaki.cesium.mixin.core.players;

import com.llamalad7.mixinextras.sugar.Local;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.accessor.DatabaseSetter;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.spec.PlayerDatabaseSpecs;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.storage.PlayerDataStorage;
//? <= 1.20.6 {
/*import net.minecraft.world.entity.player.Player;
*///?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.File;

@Mixin(PlayerDataStorage.class)
public class MixinPlayerDataStorage implements DatabaseSetter {
    @Unique private LMDBInstance database;

    @Override
    public void cesium$setStorage(LMDBInstance storage) {
        this.database = storage;
    }

    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/io/File;mkdirs()Z"
            )
    )
    private boolean disableMkdirs(File file) {
        return true;
    }

    @Redirect(
            //? if >= 1.21.9 {
            method = "load(Lnet/minecraft/server/players/NameAndId;Ljava/lang/String;)Ljava/util/Optional;",
            //?} elif >= 1.20.6 {
            /*method = "load(Lnet/minecraft/world/entity/player/Player;Ljava/lang/String;)Ljava/util/Optional;",
            *///?} else {
            /*method = "load(Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/nbt/CompoundTag;",
            *///?}
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/io/File;exists()Z"
            )
    )
    public boolean redirectFileExists(File instance) {
        return true;
    }

    @Redirect(
            //? if >= 1.21.9 {
            method = "load(Lnet/minecraft/server/players/NameAndId;Ljava/lang/String;)Ljava/util/Optional;",
            //?} elif >= 1.20.6 {
            /*method = "load(Lnet/minecraft/world/entity/player/Player;Ljava/lang/String;)Ljava/util/Optional;",
            *///?} else {
            /*method = "load",
            *///?}
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/io/File;isFile()Z"
            )
    )
    public boolean redirectFileIsFile(File instance) {
        return true;
    }

    @Redirect(
            //? if >= 1.21.9 {
            method = "load(Lnet/minecraft/server/players/NameAndId;Ljava/lang/String;)Ljava/util/Optional;",
            //?} elif >= 1.20.6 {
            /*method = "load(Lnet/minecraft/world/entity/player/Player;Ljava/lang/String;)Ljava/util/Optional;",
            *///?} else {
            /*method = "load",
            *///?}
            at = @At(
                    value = "INVOKE",
                    //? >= 1.20.4 {
                    target = "Lnet/minecraft/nbt/NbtIo;readCompressed(Ljava/nio/file/Path;Lnet/minecraft/nbt/NbtAccounter;)Lnet/minecraft/nbt/CompoundTag;"
                    //?} else {
                    /*target = "Lnet/minecraft/nbt/NbtIo;readCompressed(Ljava/io/File;)Lnet/minecraft/nbt/CompoundTag;"
                    *///?}
            )
    )
    //? >= 1.20.4 {
    public CompoundTag redirectPlayerLoad(
            java.nio.file.Path path, net.minecraft.nbt.NbtAccounter nbtAccounter,
            //? if >= 1.21.9 {
            @Local(argsOnly = true) net.minecraft.server.players.NameAndId player
            //?} else {
            /*@Local(argsOnly = true) net.minecraft.world.entity.player.Player player
            *///?}
    ) {
    //?} else {
    /*public CompoundTag redirectPlayerLoad(File file, @Local(argsOnly = true) Player player) {
    *///?}
        // .dat_old is vanilla's own recovery path: it loads ".dat" first and only asks for ".dat_old" when that
        // came back empty. Both extensions arrive here because the compressed read is redirected, so answering the
        // database for ".dat_old" as well returns the same empty value twice and makes a perfectly good backup
        // unreachable whenever the database simply has no record for this player. Read the real file for the
        // backup suffix so vanilla's fallback still works.
        //? >= 1.20.4 {
        if (path != null && path.getFileName() != null
                && path.getFileName().toString().endsWith(".dat_old")) {
            if (!java.nio.file.Files.isRegularFile(path)) {
                // No backup on disk: behave exactly like vanilla's `exists()` check and report "nothing here".
                return null;
            }

            // A Cesium world stops writing .dat/.dat_old, so a backup that survives from before the conversion
            // is not "the previous save" any more - it can be arbitrarily old. Reading it whenever the database
            // has no record would resurrect that old position/inventory (and duplicate items the player has
            // since spent). The database file's modification time only moves forward with committed writes, so a
            // backup older than it predates the current database content and must not be used as a fallback.
            if (!isBackupNewerThanDatabase(path)) {
                return null;
            }

            try {
                return NbtIo.readCompressed(path, nbtAccounter);
            } catch (final java.io.IOException unreadable) {
                // A damaged backup is "no backup" for vanilla too; its own catch logs and returns empty.
                throw new RuntimeException("Could not read the player data backup at " + path, unreadable);
            }
        }
        //?}

        return this.database
                .getDatabase(PlayerDatabaseSpecs.PLAYER_DATA)
                .getValue(player/*? >= 1.21.9 {*/ .id() /*?} else {*/ /*.getUUID() *//*?}*/);
    }

    /**
     * Whether {@code <uuid>.dat_old} is newer than the player database, i.e. whether it can still describe a
     * state the database does not have. See the call site in {@link #redirectPlayerLoad}.
     * <p>
     * A missing database is not treated as stale: that is the normal pre-Cesium case, where vanilla's own
     * file-based fallback is the only data there is. Any I/O failure answers "not newer", because falling back
     * on an unverifiable file is exactly the resurrection this guard exists to prevent.
     */
    @Unique
    private static boolean isBackupNewerThanDatabase(final java.nio.file.Path backup) {
        try {
            final java.nio.file.Path dataDirectory = backup.getParent();
            final java.nio.file.Path playerRoot = dataDirectory == null ? null : dataDirectory.getParent();

            if (playerRoot == null) {
                return false;
            }

            java.nio.file.Path database = playerRoot.resolve(CesiumMod.dbFileName("players"));

            if (!java.nio.file.Files.isRegularFile(database)) {
                database = playerRoot.resolve(CesiumMod.otherDbFileName("players"));
            }

            if (!java.nio.file.Files.isRegularFile(database)) {
                // No player database at all. That is the normal pre-Cesium case only when the world has no
                // Cesium data either; if the dimensions are already converted, the missing player database means
                // the player record is gone while the backup predates the conversion - resurrecting it would hand
                // the player an old inventory and position.
                //
                // `playerRoot` is the players/ directory; the dimension databases live one level up in the world.
                return !CesiumMod.worldHasCesiumData(playerRoot.getParent());
            }

            return java.nio.file.Files.getLastModifiedTime(backup)
                    .compareTo(java.nio.file.Files.getLastModifiedTime(database)) > 0;
        } catch (final Throwable undecidable) {
            return false;
        }
    }

    //? >= 1.21.9 {
    /**
     * The redirect above returns {@code null} when the database has no entry for this player - which is the
     * normal case for a player that has never been saved. Vanilla wraps the result with {@code Optional.of(...)}, which
     * throws on {@code null}; that NPE is caught by the surrounding {@code catch (Exception)} and logged as
     * "Failed to load player data". It happens to end in {@code Optional.empty()}, but it floods the log for every
     * new player and hides genuine read errors behind the same message. Wrap with {@code ofNullable} instead.
     */
    @Redirect(
            method = "load(Lnet/minecraft/server/players/NameAndId;Ljava/lang/String;)Ljava/util/Optional;",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/Optional;of(Ljava/lang/Object;)Ljava/util/Optional;"
            )
    )
    private static java.util.Optional<CompoundTag> cesium$ofNullable(final Object value) {
        return java.util.Optional.ofNullable((CompoundTag) value);
    }
    //?}

    /**
     * NOTE for future MC versions: the temp path returned here is consumed by vanilla ONLY via the two
     * redirects below ({@code NbtIo.writeCompressed} and {@code Util.safeReplaceFile}); anything between
     * those calls in {@code PlayerDataStorage.save} only touches the target directory and the player id.
     * Returning {@code null} is therefore safe today, but if a future version ever dereferences the temp
     * path in any other way before the write, this redirect turns into a real NPE - re-check the bytecode
     * of {@code save} when upgrading.
     */
    /**
     * Vanilla copies the existing {@code .dat} aside when no player data could be loaded. In a Cesium world that
     * file is a stale leftover, and the backup only pollutes {@code players/data} with files Cesium never reads.
     */
    @Redirect(
            method = "backup",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/nio/file/Files;copy(Ljava/nio/file/Path;Ljava/nio/file/Path;[Ljava/nio/file/CopyOption;)Ljava/nio/file/Path;"
            )
    )
    private java.nio.file.Path cesium$skipBackupCopy(final java.nio.file.Path source, final java.nio.file.Path target, final java.nio.file.CopyOption[] options) {
        return target;
    }

    @Redirect(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    //? >= 1.20.4 {
                    target = "Ljava/nio/file/Files;createTempFile(Ljava/nio/file/Path;Ljava/lang/String;Ljava/lang/String;[Ljava/nio/file/attribute/FileAttribute;)Ljava/nio/file/Path;"
                    //?} else {
                    /*target = "Ljava/io/File;createTempFile(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;)Ljava/io/File;"
                    *///?}
            )
    )
    //? >= 1.20.4 {
    public java.nio.file.Path disableFileCreation(java.nio.file.Path path, String a, String b, java.nio.file.attribute.FileAttribute<?>[] fileAttributes) {
    //?} else {
    /*public File disableFileCreation(String se, String prefix, File suffix) {
    *///?}
        return null;
    }

    @Redirect(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    //? >= 1.20.4 {
                    target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V"
                    //?} else {
                    /*target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/io/File;)V"
                    *///?}
            )
    )
    //? >= 1.20.4 {
    public void redirectWrite(CompoundTag compoundTag, java.nio.file.Path path, @Local(argsOnly = true) net.minecraft.world.entity.player.Player player) {
    //?} else {
    /*public void redirectWrite(CompoundTag compoundTag, File file, @Local(argsOnly = true) Player player) {
    *///?}
        this.database
                .getDatabase(PlayerDatabaseSpecs.PLAYER_DATA)
                .stageChange(player.getUUID(), compoundTag);
    }

    @Redirect(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    //? >= 1.20.4 {
                    target = "Lnet/minecraft/util/Util;safeReplaceFile(Ljava/nio/file/Path;Ljava/nio/file/Path;Ljava/nio/file/Path;)V"
                    //?} else {
                    /*target = "Lnet/minecraft/Util;safeReplaceFile(Ljava/io/File;Ljava/io/File;Ljava/io/File;)V"
                    *///?}
            )
    )
    //? >=1.20.4 {
    public void disableFileMove(java.nio.file.Path path, java.nio.file.Path path2, java.nio.file.Path path3) {
    //?} else {
    /*public void disableFileMove(File file, File file2, File file3) {
    *///?}
        // Do nothing
    }
}
