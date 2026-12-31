package de.yamayaki.cesium.maintenance;

import de.yamayaki.cesium.common.CesiumText;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public abstract class AbstractTask {
    protected static final Logger LOGGER = LoggerFactory.getLogger(AbstractTask.class);

    /**
     * How long {@link #cancelTask()} waits for the worker before giving up. A worker that is stuck (a hung disk
     * or a native call that never returns) must not block the caller - in particular the render thread on the
     * game-shutdown path - forever; the timeout is reported and the task keeps the world locked until it
     * really finishes.
     */
    private static final long CANCEL_JOIN_TIMEOUT_MILLIS = 30_000L;

    private final WorldInfo world;

    /**
     * The world this task works on. Exposed so a subclass can inspect the whole world before it
     * starts copying (the conversion task checks that the Cesium source is not an empty leftover
     * of a killed conversion - see {@code DatabaseConvert}).
     */
    protected @NotNull WorldInfo world() {
        return this.world;
    }
    private final String taskName;
    private final Thread worker;

    /**
     * One joiner thread per task instead of one per {@code cancelTaskAsync()} call: ESC, the Cancel button and
     * {@code removed()} can all request a cancel, and each used to spawn another thread that then blocked on
     * the same worker.
     */
    private final AtomicReference<Thread> canceller = new AtomicReference<>();

    // Read by the render thread for the "Level:" line, written by the worker - atomic so the name can not
    // tear or lag behind a stale memory image.
    private final AtomicInteger dimensionIndex = new AtomicInteger(-1);

    protected final AtomicBoolean running = new AtomicBoolean(true);
    protected final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    /**
     * The current status line, kept as a <em>supplier</em> rather than a ready-made component.
     * <p>
     * Building a {@link Component} pulls in {@code TranslatableContents} and {@code ExtraCodecs}, which need the
     * full Minecraft runtime (commons-lang3, authlib). A maintenance task is also constructed from headless
     * contexts - the {@code --cesiumConvertTo} path and the maintenance probes - where only the class library is
     * on the classpath, so an eagerly built component turned every status update into a {@code NoClassDefFound}
     * there. The supplier defers that work to the render thread, which is the only caller of
     * {@link #status()}.
     */
    protected final AtomicReference<Supplier<Component>> status = new AtomicReference<>();
    protected final AtomicInteger totalElements = new AtomicInteger(0);
    protected final AtomicInteger currentElement = new AtomicInteger(0);

    /**
     * Set when the worker aborted because something failed. Distinguishing "finished" from "failed" matters: the
     * progress screen used to treat {@code running() == false} as success, so any I/O error was reported to the user
     * as a completed conversion even though data was missing.
     */
    protected final AtomicReference<Throwable> failure = new AtomicReference<>();

    /**
     * Source records this task skipped because they could not be read (Anvil -> Cesium only).
     * <p>
     * A skip is not a failure - vanilla regenerates unreadable data too - but it does mean the conversion did not
     * move everything it was asked to. The count used to reach the log only, so the GUI showed a plain "finished"
     * and the CLI exited 0 even when records had been left behind. Exposed here so both can say so.
     */
    protected final AtomicInteger skippedRecords = new AtomicInteger(0);

    public AbstractTask(final String task, final WorldInfo levels) {
        this.status.set(() -> CesiumText.of("cesium.status.loading", "正在加载 ..."));
        this.world = levels;
        this.taskName = task;
        this.worker = this.createWorkerThread(task);
    }

    private @NotNull Thread createWorkerThread(final String task) {
        final Thread workerThread = new Thread(this::runTasks, "Cesium-Maintenance");
        workerThread.setDaemon(true);
        workerThread.setUncaughtExceptionHandler((thread, throwable) -> {
            LOGGER.error("Uncaught exception while {} world!", task, throwable);
            this.failure.compareAndSet(null, throwable);
            // A Throwable that escapes runTasks() still has to release the world: the registry entry would
            // otherwise block every later open of that world for the rest of the process.
            MaintenanceGuard.unregister(this);
            this.running.set(false);
        });

        return workerThread;
    }

    private void runTasks() {
        // Marks this thread as working for this task: a database the task opens itself must not be refused by
        // its own world guard. The token is explicit (not the thread identity) so an open handed to a helper
        // thread can be marked the same way instead of failing unpredictably.
        MaintenanceGuard.enterTaskThread(this);

        try {
            if (!this.cancelRequested.get()) {
                this.status.set(() -> CesiumText.of("cesium.status.player_data", "正在处理玩家数据 ..."));

                this.runOnPlayerData(this.world.root());
            }

            // Do not overwrite the "Cancelling task ..." text a cancel just wrote.
            if (!this.cancelRequested.get()) {
                this.status.set(() -> CesiumText.of("cesium.status.dimension_data", "正在处理维度数据 ..."));
            }

            for (final WorldInfo.DimensionInfo dimensionInfo : this.world.levels()) {
                // A cancel must not keep walking the remaining dimensions: every visit would open the storages
                // and enumerate all their keys for nothing.
                if (this.cancelRequested.get()) {
                    break;
                }

                this.dimensionIndex.incrementAndGet();
                this.runOnDimension(dimensionInfo.path());
            }
        } catch (final Throwable t) {
            // Unwrap CompletableFuture's CompletionException so the reported reason (and the GUI status line)
            // shows the actual failure instead of a "java.util.concurrent.CompletionException: ..." prefix.
            final Throwable cause = unwrap(t);

            LOGGER.error("Failed to process world data!", cause);
            this.failure.compareAndSet(null, cause);
            this.status.set(() -> CesiumText.of("cesium.status.failed", "失败：%s", describeFailure(t)));
        } finally {
            // Synchronize the running flag with requestCancel(): a Cancel/ESC that arrives after the worker
            // finished must not flip a successful task to "cancelled"/failed in the UI or overwrite its status.
            synchronized (this) {
                // Deregister before the "running" flag flips: a caller that waits on running() and then opens the
                // world must observe an empty registry, otherwise the guard below would fire for a finished task.
                MaintenanceGuard.unregister(this);
                MaintenanceGuard.exitTaskThread();
                this.running.set(false);
            }
        }
    }

    /**
     * Reports the cause a user can act on. {@code CompletableFuture.join()} throws {@link CompletionException},
     * and the conversion tasks add their own "could not copy ..." context around it, so the real disk/corruption
     * reason used to be hidden behind two wrapper messages in the status line. Walk the known wrappers, with a
     * depth guard against a self-referential cause chain.
     */
    private static Throwable unwrap(final Throwable throwable) {
        Throwable current = throwable;

        for (int depth = 0; depth < 32; depth++) {
            final Throwable cause = current.getCause();

            if (cause == null || cause == current || !isWrapper(current)) {
                break;
            }

            current = cause;
        }

        return current;
    }

    /**
     * Formats the failure for the status line: the unwrapped cause plus the context messages of the wrappers
     * that were stripped. {@code DatabaseCompact} names the database it failed on ("Failed to compact
     * chunks.db.") and the storage layer names the player key; the bare root cause (for example a
     * {@code DirectoryNotEmptyException} without any path) lost that information. The fixed "Could not copy
     * all ..." phrases stay out because the cause already names the failing file, matching the earlier display.
     */
    private static String describeFailure(final Throwable throwable) {
        final StringBuilder description = new StringBuilder();
        Throwable current = throwable;

        for (int depth = 0; depth < 32; depth++) {
            final Throwable cause = current.getCause();

            if (cause == null || cause == current || !isWrapper(current)) {
                break;
            }

            // CompletionException/ExecutionException messages just repeat the cause's toString().
            if (current instanceof RuntimeException
                    && !(current instanceof java.util.concurrent.CompletionException)
                    && !(current instanceof java.util.concurrent.ExecutionException)) {
                final String message = current.getMessage();

                if (message != null && !message.isBlank() && !message.startsWith("Could not copy all ")) {
                    description.append(message).append(": ");
                }
            }

            current = cause;
        }

        return description.append(current).toString();
    }

    private static boolean isWrapper(final Throwable throwable) {
        if (throwable instanceof java.util.concurrent.CompletionException
                || throwable instanceof java.util.concurrent.ExecutionException) {
            return true;
        }

        // The conversion tasks wrap the actual failure in a fixed "Could not copy all ..." message.
        if (throwable instanceof RuntimeException && throwable.getMessage() != null
                && throwable.getMessage().startsWith("Could not copy all ")) {
            return true;
        }

        // The storage implementations wrap I/O and corrupt-data failures in a RuntimeException (the concrete
        // cause is more useful than "Could not save player data for <uuid>").
        return throwable instanceof RuntimeException
                && (throwable.getCause() instanceof java.io.IOException
                || throwable.getCause() instanceof de.yamayaki.cesium.common.lmdb.CorruptDataException);
    }

    protected abstract void runOnPlayerData(final Path storagePath);

    protected abstract void runOnDimension(final Path storagePath);

    protected void start() {
        // Registered under the maintenance lock: the start and every world open are mutually exclusive, and a
        // second task for the same world (or a task while the world is open) is refused here, before the
        // worker launches.
        MaintenanceGuard.register(this, this.world.worldRoot(), () -> isWorldOpen(this.world.worldRoot()));

        try {
            this.worker.start();
        } catch (final Throwable t) {
            // A thread that never launched can never deregister itself in the worker's finally.
            MaintenanceGuard.unregister(this);

            throw t;
        }
    }

    private static boolean isWorldOpen(final Path worldRoot) {
        return de.yamayaki.cesium.CesiumMod.isAnyDatabaseOpenUnder(worldRoot);
    }

    Path worldRoot() {
        return this.world.worldRoot();
    }

    String taskName() {
        return this.taskName;
    }

    /**
     * Continue-check for the copy loops: bails out as soon as a cancel was requested, while {@link #running}
     * only flips to false once the worker actually finished draining its in-flight copies and closing the
     * storages. Callers that wait on {@code running()} therefore never race the shutdown sequence.
     */
    protected boolean shouldContinue() {
        return this.running.get() && !this.cancelRequested.get();
    }

    /**
     * Number of dimensions this world has. Tasks that work per dimension (instead of per record) use it to
     * report a meaningful progress value instead of the hard-coded 0 / 0.
     */
    protected int dimensionCount() {
        return this.world.levels().length;
    }

    public void cancelTask() {
        this.requestCancel();

        try {
            this.worker.join(CANCEL_JOIN_TIMEOUT_MILLIS);

            if (this.worker.isAlive()) {
                // The world stays locked (the guard only releases when the worker really finished), so say so
                // instead of leaving the user with a world that inexplicably refuses to open.
                LOGGER.error("A {} task did not stop within {} ms; the world stays locked until its worker finishes",
                        this.taskName, CANCEL_JOIN_TIMEOUT_MILLIS);
            }
        } catch (final InterruptedException e) {
            // Swallowing the interrupt used to lose the signal for later waits; restore it.
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Non-blocking variant of {@link #cancelTask()} for callers on the render thread: the join happens on a
     * helper thread so the GUI keeps ticking and can react the moment the worker is really done, instead of
     * freezing for as long as the current copy batch needs to drain.
     * <p>
     * Repeated calls reuse the existing joiner; spawning a new thread per click was pure churn, and they all
     * blocked on the same worker anyway.
     */
    public void cancelTaskAsync() {
        this.requestCancel();

        Thread existing = this.canceller.get();

        if (existing != null && existing.isAlive()) {
            return;
        }

        final Thread created = new Thread(this::cancelTask, "Cesium-Maintenance-Cancel");
        created.setDaemon(true);

        if (this.canceller.compareAndSet(existing, created)) {
            created.start();
        }
    }

    private void requestCancel() {
        synchronized (this) {
            if (!this.running.get()) {
                // The task already finished (possibly between the screen's running() check and this call): a late
                // cancel must not turn a successful task into a cancelled/failed outcome or replace its status.
                return;
            }

            if (this.cancelRequested.compareAndSet(false, true)) {
                // When the task already failed, its reason must stay on screen - do not replace it with the
                // cancel text.
                if (this.failure.get() == null) {
                    this.status.set(() -> CesiumText.of("cesium.status.cancel", "正在取消任务 ..."));
                }
            }
        }
    }

    public boolean running() {
        return this.running.get();
    }

    public boolean cancelled() {
        return this.cancelRequested.get();
    }

    /**
     * @return the throwable that aborted the task, or {@code null} if it ran to completion (or was cancelled).
     */
    public @Nullable Throwable failure() {
        return this.failure.get();
    }

    public boolean failed() {
        return this.failure.get() != null;
    }

    /**
     * @return how many source records this task skipped because they could not be read. A non-zero value does not
     *         mean the task failed (vanilla regenerates unreadable data as well), but it does mean the world was
     *         not converted completely.
     */
    public int skippedRecords() {
        return this.skippedRecords.get();
    }

    public String levelName() {
        final int index = this.dimensionIndex.get();

        return (index != -1)
                ? this.world.levels()[index].name()
                : "<unnamed>";
    }

    public Component status() {
        return this.status.get().get();
    }

    public int totalElements() {
        return this.totalElements.get();
    }

    public int currentElement() {
        return this.currentElement.get();
    }

    public double percentage() {
        return this.currentElement() / (double) Math.max(this.totalElements(), 1);
    }

    public Logger logger() {
        return LOGGER;
    }

    public enum Task {
        TO_ANVIL,
        TO_CESIUM,
        COMPACT
    }
}
