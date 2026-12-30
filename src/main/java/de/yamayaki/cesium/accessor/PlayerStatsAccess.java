package de.yamayaki.cesium.accessor;

import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Implemented by Cesium's statistics counter mixin. PlayerList knows the player's real UUID (it is the key of
 * the stats map); passing it here avoids deriving the UUID from the vanilla statistics file name, which can be
 * a legacy {@code <playerName>.json} path when the vanilla migration failed.
 */
public interface PlayerStatsAccess {
    void cesium$setStorage(final LMDBInstance storage, final @Nullable UUID playerUuid);
}
