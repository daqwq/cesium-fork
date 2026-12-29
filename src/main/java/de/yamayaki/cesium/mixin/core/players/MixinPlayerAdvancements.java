package de.yamayaki.cesium.mixin.core.players;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import de.yamayaki.cesium.accessor.DatabaseSetter;
import de.yamayaki.cesium.common.lmdb.CorruptDataException;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import de.yamayaki.cesium.common.spec.PlayerDatabaseSpecs;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;

@Mixin(PlayerAdvancements.class)
public abstract class MixinPlayerAdvancements implements DatabaseSetter {
    @Shadow
    private ServerPlayer player;

    @Shadow
    private void load(ServerAdvancementManager serverAdvancementManager) {
        throw new AssertionError("Shadow method");
    }

    @Shadow
    @Final
    private PlayerList playerList;

    @Unique
    private LMDBInstance database;

    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/PlayerAdvancements;load(Lnet/minecraft/server/ServerAdvancementManager;)V"
            )
    )
    private void killInitialLoad(PlayerAdvancements playerAdvancementTracker, ServerAdvancementManager advancementLoader) {
        // Do not load advancements before storage is set
    }

    @Override
    public void cesium$setStorage(LMDBInstance storage) {
        this.database = storage;

        MinecraftServer server = this.playerList.getServer();
        this.load(server.getAdvancements());
    }

    @Redirect(
            method = "load",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/nio/file/Files;isRegularFile(Ljava/nio/file/Path;[Ljava/nio/file/LinkOption;)Z"
            )
    )
    private boolean redirectFileExists(Path provider, LinkOption[] ioe) {
        try {
            return this.database
                    .getDatabase(PlayerDatabaseSpecs.ADVANCEMENTS)
                    .getValue(this.player.getUUID()) != null;
        } catch (final CorruptDataException e) {
            // This call site sits outside the try/catch of PlayerAdvancements.load, so letting the exception
            // escape would fail the player's login. Vanilla treats an unreadable advancements file as "no
            // advancements"; the raw bytes are already in the quarantine directory and the error is logged.
            return false;
        }
    }

    @Redirect(
            method = "load",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/nio/file/Files;newBufferedReader(Ljava/nio/file/Path;Ljava/nio/charset/Charset;)Ljava/io/BufferedReader;"
            )
    )
    private BufferedReader redirectBufferedReaderInstantiation(Path path, Charset cs) {
        String advancements;

        try {
            advancements = this.database
                    .getDatabase(PlayerDatabaseSpecs.ADVANCEMENTS)
                    .getValue(this.player.getUUID());
        } catch (final CorruptDataException e) {
            advancements = null;
        }

        // `load` already decided that a record exists; a null here can only mean it disappeared in between.
        // Hand back an empty document instead of building a StringReader around null.
        return new BufferedReader(new StringReader(advancements != null ? advancements : "{}"));
    }

    @Redirect(method = "save", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/FileUtil;createDirectoriesSafe(Ljava/nio/file/Path;)V"))
    private void disableFileCreation(Path path) {
        // Do nothing
    }

    @Redirect(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/nio/file/Files;newBufferedWriter(Ljava/nio/file/Path;Ljava/nio/charset/Charset;[Ljava/nio/file/OpenOption;)Ljava/io/BufferedWriter;"
            )
    )
    private BufferedWriter replaceFileBufferedWriter(Path path, Charset cs, OpenOption[] options, @Share("stringWriter") LocalRef<StringWriter> localWriter) {
        final StringWriter stringWriter = new StringWriter();
        localWriter.set(stringWriter);

        return new BufferedWriter(stringWriter);
    }

    @Inject(
            method = "save",
            at = @At(
                    value = "INVOKE",
                    //? >= 1.20.6 {
                    target = "Lcom/google/gson/Gson;toJson(Lcom/google/gson/JsonElement;Lcom/google/gson/stream/JsonWriter;)V",
                    //?} else {
                    /*target = "Lcom/google/gson/Gson;toJson(Lcom/google/gson/JsonElement;Ljava/lang/Appendable;)V",
                    *///?}
                    shift = At.Shift.AFTER,
                    remap = false
            )
    )
    private void flushAndSaveStringWriterContent(CallbackInfo ci, @Local Writer writer, @Share("stringWriter") LocalRef<StringWriter> localWriter) {
        try {
            writer.flush();
        } catch (Exception e) {
            throw new RuntimeException("Failed to write advancements to buffer");
        }

        this.database
                .getDatabase(PlayerDatabaseSpecs.ADVANCEMENTS)
                .stageChange(this.player.getUUID(), localWriter.get().toString());
    }
}