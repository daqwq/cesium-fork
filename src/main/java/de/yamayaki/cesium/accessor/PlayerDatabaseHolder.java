package de.yamayaki.cesium.accessor;

import de.yamayaki.cesium.common.lmdb.LMDBInstance;

/**
 * Implemented by the server mixin to hold a player database that was opened while a {@code PlayerList} was
 * being constructed (R73).
 * <p>
 * {@code DedicatedPlayerList} opens its database in {@code PlayerList.<init>} but can still fail afterwards
 * (for example on a malformed {@code banned-players.json}: {@code StoredUserList.load} throws an unchecked
 * Gson exception that {@code loadUserBanList} does not catch). The server never receives the list through
 * {@code setPlayerList}, so the shutdown path had no reference to close that environment.
 */
public interface PlayerDatabaseHolder {
    void cesium$setPendingPlayerDatabase(final LMDBInstance database);
}
