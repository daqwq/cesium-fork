package de.yamayaki.cesium.common;

import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Tracks LMDB databases opened while {@code MinecraftServer.createLevels} constructs its ServerLevel instances.
 * <p>
 * A ServerLevel opens its world database early in its constructor. If a later constructor step throws, vanilla
 * never calls {@code ServerLevel.close()} and never inserts the half-constructed level into {@code levels}, so
 * the environment stayed mapped in {@code OPEN_DATABASES} and maintenance tasks were refused for that world
 * until process exit. The wrapper around {@code createLevels} begins tracking, drops it on normal return (the
 * levels keep ownership of their databases), and closes every database opened during an exceptional return.
 */
public final class ServerLevelLifecycle {
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerLevelLifecycle.class);
    private static final ThreadLocal<List<LMDBInstance>> ACTIVE = new ThreadLocal<>();

    private ServerLevelLifecycle() {
    }

    public static void begin() {
        ACTIVE.set(new ArrayList<>());
    }

    public static void register(final LMDBInstance database) {
        final List<LMDBInstance> active = ACTIVE.get();

        if (active == null || database == null) {
            return;
        }

        for (final LMDBInstance existing : active) {
            if (existing == database) {
                return;
            }
        }

        active.add(database);
    }

    /** Normal completion: levels own their databases now, just drop the tracking list. */
    public static void finishSuccess() {
        ACTIVE.remove();
    }

    /**
     * Exceptional completion: closes every database opened during this {@code createLevels} call in reverse
     * order. Never throws; returns the first cleanup failure so the caller can attach it to the primary failure.
     */
    public static Throwable closeOnFailure() {
        final List<LMDBInstance> active = ACTIVE.get();
        ACTIVE.remove();

        if (active == null || active.isEmpty()) {
            return null;
        }

        Throwable failure = null;

        for (int index = active.size() - 1; index >= 0; index--) {
            final LMDBInstance database = active.get(index);

            try {
                database.close();

                if (database.closeFlushFailed()) {
                    LOGGER.error("Closing {} after a failed ServerLevel construction could not commit staged changes",
                            database.databasePath());
                }

                if (!database.teardownComplete()) {
                    LOGGER.error("Closing {} after a failed ServerLevel construction left its environment mapped",
                            database.databasePath());
                }
            } catch (final Throwable closeFailure) {
                if (failure == null) {
                    failure = closeFailure;
                } else {
                    Throwables.addSuppressedQuietly(failure, closeFailure);
                }

                LOGGER.error("Could not close {} after a failed ServerLevel construction",
                        database.databasePath(), closeFailure);
            }
        }

        return failure;
    }
}
