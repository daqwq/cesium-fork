package de.yamayaki.cesium.common;

import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Tracks LMDB databases opened while {@code MinecraftServer.createLevels} constructs its ServerLevel instances.
 * <p>
 * A ServerLevel opens its world database early in its constructor. If a later constructor step throws, vanilla
 * never calls {@code ServerLevel.close()} and never inserts the half-constructed level into {@code levels}, so
 * the environment stayed mapped in {@code OPEN_DATABASES} and maintenance tasks were refused for that world
 * until process exit. The wrapper around {@code createLevels} begins tracking, drops it on normal return (the
 * levels keep ownership of their databases), and closes the databases opened during an exceptional return.
 * <p>
 * R73: vanilla inserts the overworld into {@code levels} before {@code setInitialSpawn} and before the other
 * dimensions are constructed. A failure after that point used to close the database of an already installed,
 * still running level as well - its later save/close then wrote into a closed environment and aborted the
 * shutdown. {@link #closeOnFailure(Predicate)} therefore takes the installed levels as a predicate and leaves
 * their databases open (the level / {@code stopServer} owns them); only databases of levels that never reached
 * {@code levels} are closed here.
 */
public final class ServerLevelLifecycle {
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerLevelLifecycle.class);
    private static final ThreadLocal<List<Registered>> ACTIVE = new ThreadLocal<>();

    private record Registered(Object owner, LMDBInstance database) {
    }

    private ServerLevelLifecycle() {
    }

    public static void begin() {
        ACTIVE.set(new ArrayList<>());
    }

    /** Records a database opened for {@code owner} (the ServerLevel under construction, or a test stand-in). */
    public static void register(final Object owner, final LMDBInstance database) {
        final List<Registered> active = ACTIVE.get();

        if (active == null || database == null) {
            return;
        }

        for (final Registered existing : active) {
            if (existing.database() == database) {
                return;
            }
        }

        active.add(new Registered(owner, database));
    }

    /** Backward-compatible form of {@link #register(Object, LMDBInstance)} for callers without an owner. */
    public static void register(final LMDBInstance database) {
        register(null, database);
    }

    /** Normal completion: levels own their databases now, just drop the tracking list. */
    public static void finishSuccess() {
        ACTIVE.remove();
    }

    /**
     * Exceptional completion: closes every database opened during this {@code createLevels} call in reverse
     * order, except the databases of levels the predicate reports as already installed in the server's level
     * list (R73: those levels are live and {@code stopServer} saves and closes them). Never throws; returns the
     * first cleanup failure so the caller can attach it to the primary failure.
     */
    public static Throwable closeOnFailure(final Predicate<Object> installed) {
        final List<Registered> active = ACTIVE.get();
        ACTIVE.remove();

        if (active == null || active.isEmpty()) {
            return null;
        }

        Throwable failure = null;

        for (int index = active.size() - 1; index >= 0; index--) {
            final Registered registered = active.get(index);

            if (installed != null && installed.test(registered.owner())) {
                LOGGER.warn("Keeping {} open after a failed ServerLevel construction: its level is already installed "
                        + "in the server's level list and is closed by the server shutdown", registered.database().databasePath());
                continue;
            }

            final LMDBInstance database = registered.database();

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

    /** Closes every tracked database (no owner counts as installed). */
    public static Throwable closeOnFailure() {
        return closeOnFailure(owner -> false);
    }
}
