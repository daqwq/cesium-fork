package de.yamayaki.cesium.mixin.core.players;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.mojang.datafixers.DataFixer;
import de.yamayaki.cesium.accessor.DatabaseSetter;
import de.yamayaki.cesium.accessor.PlayerStatsAccess;
import de.yamayaki.cesium.common.lmdb.CorruptDataException;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.spec.PlayerDatabaseSpecs;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.StatsCounter;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.BufferedWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.UUID;

@Mixin(ServerStatsCounter.class)
public abstract class MixinServerStatsCounter extends StatsCounter implements DatabaseSetter, PlayerStatsAccess {
    @Shadow
    @Final
    private static Logger LOGGER;

    @Shadow
    @Final
    private Path file;

    @Shadow
    public abstract void parse(DataFixer dataFixer, JsonElement json);

    @Unique
    private LMDBInstance database;

    @Unique
    private UUID cesium$playerUuid;

    @Unique
    private DataFixer cesium$fixerUpper;

    /**
     * Set before the first load. {@code PlayerList.getPlayerStats} runs every call through
     * {@code Map.computeIfAbsent} (the redirect sees both the create and the lookup path), and a respawn or a
     * dimension change constructs a new {@code ServerPlayer}, which asks for the statistics again. Reading the
     * last committed JSON on those calls overwrote every statistic gained since the previous save with the stale
     * value from the database; load once, when the counter is created.
     */
    @Unique
    private boolean cesium$loaded;

    @Inject(
            method = "<init>",
            at = @At("TAIL")
    )
    private void captureFixerUpper(MinecraftServer minecraftServer, Path path, CallbackInfo ci) {
        this.cesium$fixerUpper = minecraftServer.getFixerUpper();
    }

    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/nio/file/Files;isRegularFile(Ljava/nio/file/Path;[Ljava/nio/file/LinkOption;)Z"
            )
    )
    private static boolean killInitialLoad(Path path, LinkOption[] linkOptions) {
        return false;
    }

    @Unique
    private @Nullable UUID getUuid() {
        final String name = this.file.getFileName().toString().replace(".json", "");

        try {
            return UUID.fromString(name);
        } catch (final IllegalArgumentException e) {
            // Legacy worlds can still have a statistics file named after the player instead of the UUID.
            // Vanilla migrates those, but if the migration failed this used to throw during player join.
            LOGGER.warn("Statistics file name is not a player UUID, ignoring it: {}", name);

            return null;
        }
    }

    @Override
    public void cesium$setStorage(LMDBInstance storage) {
        this.cesium$setStorage(storage, this.getUuid());
    }

    /**
     * The player UUID comes from PlayerList's stats map key (the {@code computeIfAbsent} redirect has it). Parsing
     * it from {@code this.file} is only a fallback: vanilla's locateStatsFile falls back to
     * {@code players/stats/<playerName>.json} when migrating a legacy file fails, and the old code then returned
     * null and silently never loaded or saved that player's statistics.
     */
    @Override
    public void cesium$setStorage(final LMDBInstance storage, final @Nullable UUID playerUuid) {
        this.database = storage;

        if (this.cesium$loaded) {
            // Respawning / changing dimensions calls getPlayerStats() again for the same counter. Re-reading the
            // database here would undo every statistic that has not been saved yet.
            return;
        }

        final UUID uuid = playerUuid != null ? playerUuid : this.getUuid();

        if (uuid == null) {
            // Do not mark loaded yet: a later call with the real UUID may still load the record.
            return;
        }

        this.cesium$playerUuid = uuid;
        this.cesium$loaded = true;

        final String json;

        try {
            json = this.database
                    .getDatabase(PlayerDatabaseSpecs.STATISTICS)
                    .getValue(uuid);
        } catch (final CorruptDataException e) {
            // KVDatabase already kept the raw bytes. Vanilla treats an unreadable statistics file as "no
            // statistics"; failing the player's login instead would lock them out of the server permanently.
            LOGGER.error("Couldn't read statistics for player {}; starting with empty statistics", uuid, e);

            return;
        }

        if (json == null) {
            return;
        }

        try {
            this.parse(this.cesium$fixerUpper, net.minecraft.util.StrictJsonParser.parse(new StringReader(json)));
        } catch (JsonParseException var5) {
            LOGGER.error("Couldn't parse statistics for player {}", uuid, var5);
        } catch (Exception var4) {
            LOGGER.error("Couldn't read statistics for player {}", uuid, var4);
        }
    }

    @Unique
    private @Nullable UUID cesium$resolvedUuid() {
        return this.cesium$playerUuid != null ? this.cesium$playerUuid : this.getUuid();
    }

    /**
     * Vanilla creates {@code players/stats} before writing the JSON, which Cesium never writes - a pure Cesium
     * world ended up with an empty directory that later looks like an Anvil world.
     */
    @Redirect(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/FileUtil;createDirectoriesSafe(Ljava/nio/file/Path;)V"
            )
    )
    private void cesium$skipDirectoryCreation(final Path path) {
        // No file system access in Cesium mode.
    }

    @Redirect(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/nio/file/Files;newBufferedWriter(Ljava/nio/file/Path;Ljava/nio/charset/Charset;[Ljava/nio/file/OpenOption;)Ljava/io/BufferedWriter;"
            )
    )
    private BufferedWriter cesium$replaceFileWriter(Path path, Charset charset, OpenOption[] openOptions) {
        // Write into a throwaway buffer instead of the file system
        return new BufferedWriter(new StringWriter());
    }

    @Redirect(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/google/gson/Gson;toJson(Lcom/google/gson/JsonElement;Lcom/google/gson/stream/JsonWriter;)V",
                    remap = false
            )
    )
    public void redirectWrite(com.google.gson.Gson gson, JsonElement jsonElement, com.google.gson.stream.JsonWriter jsonWriter) {
        final UUID uuid = this.cesium$resolvedUuid();

        if (uuid == null) {
            return;
        }

        this.database
                .getDatabase(PlayerDatabaseSpecs.STATISTICS)
                .stageChange(uuid, gson.toJson(jsonElement));
    }
}
