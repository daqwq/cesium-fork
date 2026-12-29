package de.yamayaki.cesium.mixin.core.players;

import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public class MixinMinecraftServer {
    private static final Logger LOGGER = LoggerFactory.getLogger(MixinMinecraftServer.class);

    @Shadow
    private PlayerList playerList;

    /**
     * Closes the player database only AFTER {@code removeAllForShutdown()} returned.
     * <p>
     * Since 26.4 the call in {@code stopServer} is {@code PlayerList.removeAllForShutdown()} (renamed from
     * {@code removeAll()}); the old target name made Mixin fail to locate the injection point. It disconnects
     * every player, and the disconnect path runs
     * {@code PlayerList.remove -> save(player)}, which saves player data, statistics and advancements - all
     * three land in this database. Closing before the call (the default {@code shift = BEFORE}) therefore
     * dropped every write made by the disconnect path, silently: {@code stageChange} on a closed instance
     * only fills {@code pending}, and no flush follows (the tick executor is already joined and nothing else
     * touches the instance). The disconnect saves are staged synchronously inside the call, so
     * closing right after it flushes them via {@code close()}'s final commit.
     */
    @Inject(
            method = "stopServer",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/players/PlayerList;removeAllForShutdown()V",
                    shift = At.Shift.AFTER
            )
    )
    private void postSaveAllPlayerList(CallbackInfo ci) {
        final LMDBInstance storage = ((DatabaseSource) this.playerList).cesium$getStorage();

        storage.close();

        if (storage.closeFlushFailed()) {
            // The disconnect saves made by removeAllForShutdown() could not be committed. Nothing can be done about it at
            // this point, but the loss must not stay invisible.
            LOGGER.error("Player data staged while disconnecting could not be committed; the last player saves of this session are lost");
        }
    }
}
