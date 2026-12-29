package de.yamayaki.cesium.common;

import java.util.concurrent.atomic.AtomicBoolean;

/** Process-level signal that the current forced world upgrade failed. Consumed by the dedicated-server CLI. */
public final class UpgradeFailureState {
    private static final AtomicBoolean FAILED = new AtomicBoolean(false);

    private UpgradeFailureState() {
    }

    /** Start an independent CLI upgrade attempt; a stale embedded-run failure must not fail this run. */
    public static void begin() {
        FAILED.set(false);
    }

    public static void markFailed() {
        FAILED.set(true);
    }

    public static boolean consume() {
        return FAILED.getAndSet(false);
    }
}
