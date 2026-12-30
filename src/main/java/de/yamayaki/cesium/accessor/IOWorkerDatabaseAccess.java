package de.yamayaki.cesium.accessor;

import de.yamayaki.cesium.common.DatabaseSpec;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;

/**
 * Read-only view of the database attached to an IOWorker, used by the optional C2ME compatibility
 * layer. Values are only valid once Cesium has called {@code cesium$setStorage}/{@code cesium$setSpec}.
 */
public interface IOWorkerDatabaseAccess {
    LMDBInstance cesium$getStorage();

    DatabaseSpec<?, ?> cesium$getSpec();
}
