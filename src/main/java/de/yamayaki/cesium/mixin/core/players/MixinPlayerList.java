package de.yamayaki.cesium.mixin.core.players;

import com.llamalad7.mixinextras.sugar.Local;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.accessor.DatabaseSetter;
import de.yamayaki.cesium.accessor.PlayerDatabaseHolder;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.accessor.PlayerStatsAccess;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
//? >= 1.21.9 {
import net.minecraft.server.notifications.NotificationService;
//?}
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.UUID;

@Mixin(PlayerList.class)
public class MixinPlayerList implements DatabaseSource {
    @Shadow
    @Final
    private PlayerDataStorage playerIo;

    @Unique
    private LMDBInstance database;

    @Inject(method = "<init>", at = @At("RETURN"))
    //? < 1.21.9 {
    /*private void initCesiumPlayers(MinecraftServer minecraftServer, LayeredRegistryAccess<?> layeredRegistryAccess, PlayerDataStorage playerDataStorage, int i, CallbackInfo ci) {
    *///?} else {
    private void initCesiumPlayers(MinecraftServer minecraftServer, LayeredRegistryAccess<?> layeredRegistryAccess, PlayerDataStorage playerDataStorage, NotificationService notificationService, CallbackInfo ci) {
    //?}
        final Path path = minecraftServer.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR).getParent();

        this.database = CesiumMod.openPlayerDB(path);

        ((DatabaseSetter) this.playerIo)
                .cesium$setStorage(this.database);

        if (minecraftServer instanceof PlayerDatabaseHolder holder) {
            // R73: the server keeps a reference until stopServer so the database is closed even when this list
            // (for example DedicatedPlayerList, which loads its ban lists after super(...) returned) never gets
            // installed through setPlayerList.
            holder.cesium$setPendingPlayerDatabase(this.database);
        }
    }

    @Inject(
            method = "getPlayerAdvancements",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                    shift = At.Shift.BEFORE
            )
    )
    private void setAdvancementsStorage(ServerPlayer serverPlayer, CallbackInfoReturnable<PlayerAdvancements> cir, @Local PlayerAdvancements playerAdvancements) {
        ((DatabaseSetter) playerAdvancements).cesium$setStorage(this.database);
    }

    @Redirect(
            method = "getPlayerStats",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"
            )
    )
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object setStatsStorage(java.util.Map instance, Object key, java.util.function.Function function) {
        final Object serverStatsCounter = instance.computeIfAbsent(key, function);

        if (serverStatsCounter instanceof PlayerStatsAccess playerStats && key instanceof UUID playerUuid) {
            playerStats.cesium$setStorage(this.database, playerUuid);
        } else {
            ((DatabaseSetter) serverStatsCounter).cesium$setStorage(this.database);
        }

        return serverStatsCounter;
    }

    @Override
    public LMDBInstance cesium$getStorage() {
        return this.database;
    }
}
