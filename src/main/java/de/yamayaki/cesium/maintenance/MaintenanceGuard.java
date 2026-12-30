package de.yamayaki.cesium.maintenance;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Mutually excludes "a maintenance task is running on a world" and "the world's database is open".
 * <p>
 * Both directions used to be checked separately and without a shared lock, so an open that passed its check
 * could still receive a database a task was about to close (and a task could start while the world was open).
 * Every check now happens under one lock, and a task marks its own worker thread with a token so its own opens
 * stay allowed while opens from every other thread are refused.
 */
public final class MaintenanceGuard {
    /**
     * Guards {@link #TASKS} and every open/start decision. Open operations hold it for their whole duration;
     * opens are rare (once per world load), so serialising them costs nothing measurable and makes the two
     * directions atomic with respect to each other.
     */
    private static final Object LOCK = new Object();

    /** Tasks whose worker is running. Only touched under {@link #LOCK}. */
    private static final Set<AbstractTask> TASKS = new LinkedHashSet<>();

    /** Marks the task whose worker thread is executing an open, so that open is not refused by its own task. */
    private static final ThreadLocal<AbstractTask> OWNER = new ThreadLocal<>();

    private MaintenanceGuard() {
    }

    public static void enterTaskThread(final @NotNull AbstractTask task) {
        OWNER.set(task);
    }

    public static void exitTaskThread() {
        OWNER.remove();
    }

    /**
     * Registers a task as the owner of {@code worldRoot}.
     *
     * @param worldInUse queried under the lock; {@code true} refuses the start because the world's database is
     *                   currently open (a task must not begin while a server or another open is using it)
     * @throws IllegalStateException if another task already covers the same world, or the world is open
     */
    public static void register(final @NotNull AbstractTask task, final @NotNull Path worldRoot, final @NotNull BooleanSupplier worldInUse) {
        synchronized (LOCK) {
            for (final AbstractTask other : TASKS) {
                if (overlaps(other.worldRoot(), worldRoot)) {
                    throw new IllegalStateException("Another Cesium maintenance task (" + other.taskName()
                            + ") is already running on this world; wait for it to finish before starting a new one.");
                }
            }

            if (worldInUse.getAsBoolean()) {
                throw new IllegalStateException("The world at " + worldRoot + " is currently open; close it before "
                        + "starting a Cesium maintenance task.");
            }

            TASKS.add(task);
        }
    }

    public static void unregister(final @NotNull AbstractTask task) {
        synchronized (LOCK) {
            TASKS.remove(task);
        }
    }

    /**
     * Whether a maintenance task is currently registered for {@code worldRoot} or any path under it.
     * <p>
     * Read-only query for the client pre-check: a task that has registered but not (yet) opened a database is
     * invisible on disk, so the disk-only refusal would let an open through and the {@link #withOpenGuard}
     * check would then reject it on the integrated-server thread - a crash report instead of a recoverable
     * refusal screen. Path matching uses the same {@link #covers} normalisation as every other decision here.
     */
    public static boolean isTaskRunningUnder(final @Nullable Path worldRoot) {
        if (worldRoot == null) {
            return false;
        }

        synchronized (LOCK) {
            for (final AbstractTask task : TASKS) {
                if (covers(worldRoot, task.worldRoot())) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Runs a database open under the maintenance lock. The check and the actual open (including the wait for a
     * concurrent teardown) happen in the same critical section as {@link #register}, so neither side can slip
     * into the other's window.
     */
    public static <T> T withOpenGuard(final @NotNull Path dbBasePath, final @NotNull Supplier<T> open) {
        synchronized (LOCK) {
            checkOpenAllowedLocked(dbBasePath);

            return open.get();
        }
    }

    private static void checkOpenAllowedLocked(final Path dbBasePath) {
        final AbstractTask owner = OWNER.get();

        for (final AbstractTask task : TASKS) {
            if (task == owner) {
                continue;
            }

            if (covers(task.worldRoot(), dbBasePath)) {
                throw new IllegalStateException("A Cesium maintenance task (" + task.taskName() + ") is still "
                        + "running on this world; the world cannot be opened until it has finished. Cancel the "
                        + "task and wait for it to complete first.");
            }
        }
    }

    private static boolean overlaps(final Path first, final Path second) {
        return covers(first, second) || covers(second, first);
    }

    /**
     * Whether {@code child} lies inside {@code root}.
     * <p>
     * Both sides are canonicalised first, and that is not cosmetic: {@code Path.startsWith} compares <em>path
     * elements</em>, so a root that still carries a trailing {@code "."} element (which is exactly what
     * {@code LevelResource.ROOT} produces - its id is the literal {@code "."}) matches nothing at all, and the
     * guard silently degrades into a no-op. Normalizing here keeps the guard correct even if a future caller
     * passes an un-normalized path again.
     * <p>
     * Canonicalisation also resolves symlinks/junctions and 8.3 short names via {@code toRealPath} where the
     * path exists (R46-06): an open through one alias and a task through another used to look like two
     * different worlds to this guard, letting a task close the database the alias-opened world is still
     * reading and writing.
     */
    private static boolean covers(final Path root, final Path child) {
        if (root == null || child == null) {
            return false;
        }

        return canonical(child).startsWith(canonical(root));
    }

    /**
     * The canonical identity of a path for guard comparisons: absolute, normalized, and resolved through
     * links/junctions/8.3 aliases even when the leaf does not exist yet. For a not-yet-created path we resolve
     * the deepest existing ancestor and append the missing components, so a first open and a later open (or an
     * open through a symlinked parent and a task through the real path) always produce the same key.
     */
    public static Path canonical(final Path path) {
        final Path absolute = path.toAbsolutePath().normalize();

        try {
            return absolute.toRealPath();
        } catch (final java.io.IOException unresolved) {
            // Resolve the nearest existing ancestor and re-attach the missing suffix.
        }

        final java.util.List<Path> missing = new java.util.ArrayList<>();
        Path existing = absolute;

        while (existing != null) {
            try {
                Path base = existing.toRealPath();

                for (int i = missing.size() - 1; i >= 0; i--) {
                    base = base.resolve(missing.get(i));
                }

                return base.normalize();
            } catch (final java.io.IOException notExistingYet) {
                Path name = existing.getFileName();

                if (name != null) {
                    missing.add(name);
                }

                existing = existing.getParent();
            }
        }

        return absolute;
    }
}
