package de.yamayaki.cesium.common;

/**
 * Small helpers for error bookkeeping on failure paths, where throwing would be worse than losing a detail.
 */
public final class Throwables {
    private Throwables() {
    }

    /**
     * Records {@code suppressed} on {@code target} without ever letting the bookkeeping fail the cleanup.
     * <p>
     * {@code addSuppressed} throws {@link IllegalArgumentException} for self-suppression and can throw
     * {@link OutOfMemoryError} when it cannot allocate the suppressed array. Both used to skip whatever the
     * caller did next - closing a transaction, closing the remaining storages - so a failed cleanup could
     * turn a reported failure into an unreported leak or an extra exception.
     */
    public static void addSuppressedQuietly(final Throwable target, final Throwable suppressed) {
        if (target == null || suppressed == null || target == suppressed) {
            return;
        }

        try {
            target.addSuppressed(suppressed);
        } catch (final Throwable ignored) {
            // Reporting a secondary failure must never replace the primary one.
        }
    }
}
