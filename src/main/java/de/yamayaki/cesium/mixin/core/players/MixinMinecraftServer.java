package de.yamayaki.cesium.mixin.core.players;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.accessor.PlayerDatabaseHolder;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(MinecraftServer.class)
public class MixinMinecraftServer implements PlayerDatabaseHolder {
    private static final Logger LOGGER = LoggerFactory.getLogger(MixinMinecraftServer.class);

    @Shadow
    private PlayerList playerList;

    /**
     * The player database opened by the most recent {@code PlayerList} construction (R73). It stays here until
     * {@code stopServer} so a failed {@code DedicatedPlayerList} constructor - whose list is never installed as
     * the server's playerList - still has its LMDB environment closed.
     */
    @Unique
    private LMDBInstance pendingPlayerDatabase = null;

    @Override
    public void cesium$setPendingPlayerDatabase(final LMDBInstance database) {
        this.pendingPlayerDatabase = database;
    }

    /**
     * Closes the player database when {@code stopServer} returns, whether normally or through an exception.
     * <p>
     * Every player save path (player data, statistics, advancements) stages into this database. Closing right
     * after the player-disconnect call ({@code removeAll()} in 26.1-26.3, {@code removeAllForShutdown()} in 26.4)
     * missed two cases: a disconnect path that stages its save slightly later, and any failure before or inside
     * that call, which skipped the injection completely and left the environment mapped with its staged writes
     * uncommitted. Wrapping the whole method closes the database in a finally after every save triggered by the
     * shutdown sequence has run; closing again is a no-op (LMDBInstance.close is idempotent).
     */
    @WrapMethod(method = "stopServer")
    private void cesium$closePlayerStorage(final Operation<Void> original) {
        try {
            original.call();
        } finally {
            final PlayerList list = this.playerList;
            LMDBInstance storage = null;

            if (list != null) {
                storage = ((DatabaseSource) list).cesium$getStorage();
            }

            if (storage == null) {
                // R73: the list was never installed on the server - DedicatedPlayerList's constructor failed
                // after PlayerList.<init> had already opened the database (for example a malformed
                // banned-players.json: StoredUserList.load throws an unchecked Gson exception that
                // loadUserBanList does not catch). Close it through the holder MixinPlayerList registered it in.
                storage = this.pendingPlayerDatabase;
            }

            this.pendingPlayerDatabase = null;

            if (storage != null) {
                storage.close();

                if (storage.closeFlushFailed()) {
                    // The shutdown saves could not be committed. Nothing can be done about it at this point,
                    // but the loss must not stay invisible.
                    LOGGER.error("Player data staged while disconnecting could not be committed; the last player saves of this session are lost");
                }
            }
        }
    }
}
