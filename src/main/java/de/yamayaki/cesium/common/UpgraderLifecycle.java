package de.yamayaki.cesium.common;

import de.yamayaki.cesium.accessor.UpgraderAccess;

import java.util.ArrayList;
import java.util.List;

/**
 * Tracks every RegionStorageUpgrader initialized on the current World Upgrader thread.
 * <p>
 * {@code WorldUpgrader.upgradeLevels} initializes every dimension's upgrader in a loop before running
 * {@code upgrade()} on any of them. If a later init, a builder step or one upgrade throws, vanilla never closes
 * the other already-initialized upgraders: their LMDB environments stay mapped and registered in
 * {@code OPEN_DATABASES}, the maintenance guard keeps refusing tasks for the world, and IOWorker threads leak.
 * The wrapper around {@code WorldUpgrader.work} calls {@link #closeAll()} on the way out, on both the normal and
 * the exceptional path, so every upgrader initialized on this thread is closed exactly once.
 */
public final class UpgraderLifecycle {
    private static final ThreadLocal<List<UpgraderAccess>> ACTIVE = ThreadLocal.withInitial(ArrayList::new);

    private UpgraderLifecycle() {
    }

    /** Registers an upgrader right before its {@code init()} runs (idempotent per instance). */
    public static void register(final UpgraderAccess upgrader) {
        if (upgrader == null) {
            return;
        }

        final List<UpgraderAccess> active = ACTIVE.get();

        for (final UpgraderAccess existing : active) {
            if (existing == upgrader) {
                return;
            }
        }

        active.add(upgrader);
    }

    /** Removes an upgrader once its storage/database has been closed. */
    public static void unregister(final UpgraderAccess upgrader) {
        if (upgrader == null) {
            return;
        }

        final List<UpgraderAccess> active = ACTIVE.get();
        active.removeIf(existing -> existing == upgrader);

        if (active.isEmpty()) {
            ACTIVE.remove();
        }
    }

    /**
     * Closes every still-tracked upgrader in reverse registration order and clears the tracker. Never throws:
     * returns the first cleanup failure (with later failures added as suppressed), or {@code null} if all closed.
     */
    public static Throwable closeAll() {
        final List<UpgraderAccess> active = ACTIVE.get();

        if (active.isEmpty()) {
            ACTIVE.remove();

            return null;
        }

        final List<UpgraderAccess> snapshot = new ArrayList<>(active);
        active.clear();
        ACTIVE.remove();

        Throwable failure = null;

        for (int index = snapshot.size() - 1; index >= 0; index--) {
            final UpgraderAccess upgrader = snapshot.get(index);

            try {
                upgrader.cesium$closeForFailure();
            } catch (final Throwable closeFailure) {
                if (failure == null) {
                    failure = closeFailure;
                } else {
                    Throwables.addSuppressedQuietly(failure, closeFailure);
                }
            }
        }

        return failure;
    }
}
