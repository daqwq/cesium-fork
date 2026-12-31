package de.yamayaki.cesium.maintenance.screens;

import de.yamayaki.cesium.common.CesiumText;
import de.yamayaki.cesium.common.lmdb.CorruptDataException;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipException;
import org.lmdbjava.Env;
import de.yamayaki.cesium.maintenance.AbstractTask;
import de.yamayaki.cesium.maintenance.WorldInfo;
import de.yamayaki.cesium.maintenance.tasks.DatabaseCompact;
import de.yamayaki.cesium.maintenance.tasks.DatabaseConvert;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.CommonColors;
import org.spongepowered.asm.mixin.Unique;

public class CesiumWorkScreen extends Screen {
    private final BooleanConsumer callback;
    private final AbstractTask cesiumTask;

    @Unique private Button cesium$cancelButton;
    @Unique private Button cesium$backButton;
    @Unique private boolean cesium$finished;

    public CesiumWorkScreen(AbstractTask.Task task, WorldInfo worldInfo, BooleanConsumer callback) {
        super(CesiumText.of("cesium.work.title", "正在执行 Cesium 维护任务"));

        this.callback = callback;
        this.cesiumTask = switch (task) {
            case TO_ANVIL, TO_CESIUM -> new DatabaseConvert(task, worldInfo);
            case COMPACT -> new DatabaseCompact(worldInfo);
        };
    }

    @Override
    protected void init() {
        super.init();

        // Widgets are rebuilt on every resize: Screen.resize() -> repositionElements() -> rebuildWidgets()
        // clears the widget list and runs init() again. Creating the buttons only once (guarded by a null
        // check) left them unregistered after the first resize, so Cancel/Back disappeared while a long task
        // was still running. Recreate them here, exactly like vanilla screens do - and drop the previous
        // instances first, because a direct init() call (not routed through rebuildWidgets) would otherwise
        // register the same two buttons twice.
        if (this.cesium$cancelButton != null) {
            this.removeWidget(this.cesium$cancelButton);
        }

        if (this.cesium$backButton != null) {
            this.removeWidget(this.cesium$backButton);
        }

        this.cesium$cancelButton = Button.builder(CommonComponents.GUI_CANCEL, button -> this.cesium$requestCancel())
                .bounds(0, 0, 200, 20)
                .build();

        // Only shown when the user has to acknowledge something: a failure reason stays on screen until it is
        // acknowledged, and so does the "records were skipped" notice. CommonComponents.GUI_BACK is
        // vanilla-translated ("返回" on zh_cn).
        this.cesium$backButton = Button.builder(CommonComponents.GUI_BACK, button -> this.cesium$finish(
                        !this.cesiumTask.failed() && !this.cesiumTask.cancelled()))
                .bounds(0, 0, 200, 20)
                .build();
        this.cesium$backButton.setVisible(false);

        this.addRenderableWidget(this.cesium$cancelButton);
        this.addRenderableWidget(this.cesium$backButton);

        this.cesium$reposition();
        this.cesium$refreshButtonState();
    }

    @Override
    protected void repositionElements() {
        super.repositionElements();
        this.cesium$reposition();
        this.cesium$refreshButtonState();
    }

    /**
     * Keeps the buttons inside the screen even on very short windows (the original offset can overflow) and
     * re-applies the position after window resizes, which in 26.2 only run through repositionElements().
     */
    @Unique
    private void cesium$reposition() {
        if (this.cesium$cancelButton == null) {
            return;
        }

        final int buttonY = Math.max(0, Math.min(this.height / 4 + 150, this.height - 26));
        final int x = this.width / 2 - 100;

        this.cesium$cancelButton.setPosition(x, buttonY);
        this.cesium$backButton.setPosition(x, buttonY);
    }

    @Unique
    private void cesium$refreshButtonState() {
        if (this.cesium$cancelButton == null) {
            return;
        }

        // Like the skipped check below, the failure state only counts once the worker has really stopped. The
        // failure is recorded in the worker's catch block, a few instructions before `running` flips to false; a
        // resize (which rebuilds the buttons) in that window must not offer Back while the task is still running.
        final boolean failed = !this.cesiumTask.running() && this.cesiumTask.failed();
        final boolean hasSkippedRecords = !this.cesiumTask.running()
                && this.cesiumTask.skippedRecords() > 0
                && !this.cesiumTask.cancelled();
        final boolean needsAcknowledgement = failed || hasSkippedRecords;

        // A conversion that skipped unreadable records must not close on the same tick it finishes: the skip
        // line would be drawn after this method returned to the world list, so the user never saw it. Keep the
        // result on screen until Back, just like a failure.
        this.cesium$backButton.setVisible(needsAcknowledgement);
        this.cesium$cancelButton.setVisible(!needsAcknowledgement);
        // A cancel that was already requested must not be re-triggered by another click.
        this.cesium$cancelButton.active = this.cesiumTask.running() && !this.cesiumTask.cancelled();
    }

    @Unique
    private void cesium$requestCancel() {
        if (this.cesium$cancelButton != null) {
            this.cesium$cancelButton.active = false;
        }

        // The join itself happens on a helper thread (a blocking join used to freeze the whole UI for as long
        // as the current copy batch needed to drain); tick() returns to the world list once the worker is
        // really finished.
        this.cesiumTask.cancelTaskAsync();
    }

    @Override
    public void tick() {
        if (this.cesiumTask.running()) {
            return;
        }

        if (this.cesiumTask.failed() || (this.cesiumTask.skippedRecords() > 0 && !this.cesiumTask.cancelled())) {
            // Report the real outcome: a failure must neither be passed off as a success nor flash by for a
            // single frame. Switching back to the world list immediately made a failed conversion look exactly
            // like a cancel, so the half-converted world was one click away from being started. Skipped records
            // are not a hard failure, but they also need an explicit acknowledgement before leaving this screen.
            this.cesium$refreshButtonState();
            return;
        }

        // Success or a user-requested cancel returns to the world list.
        this.cesium$finish(!this.cesiumTask.cancelled());
    }

    /**
     * Reports the task outcome through the screen callback, exactly once.
     */
    @Unique
    private void cesium$finish(final boolean result) {
        if (!this.cesium$finished) {
            this.cesium$finished = true;
            this.callback.accept(result);
        }
    }

    @Override
    public void onClose() {
        // ESC while the task is still writing must behave like Cancel instead of dropping the user back into
        // the world list with the worker still running: the world could be re-opened immediately afterwards,
        // and with MDB_NOLOCK there is no cross-writer protection between the worker and the server.
        if (this.cesiumTask.running()) {
            this.cesium$requestCancel();
            return;
        }

        // Closing a task that already finished must report its actual result; a plain false turned a successful
        // conversion that completed before the next tick() into a reported failure/cancel. A failure or a
        // conversion that skipped records must stay on screen until Back, exactly like the tick() path: ESC used
        // to bypass the skipped-record acknowledgement and close the screen with a success result.
        if (this.cesiumTask.failed() || (this.cesiumTask.skippedRecords() > 0 && !this.cesiumTask.cancelled())) {
            this.cesium$refreshButtonState();
            return;
        }

        this.cesium$finish(!this.cesiumTask.cancelled());
    }

    @Override
    public void removed() {
        // Safety net for paths that bypass onClose (the game shutting down, a parent screen replacing us): a
        // still-running worker must not survive the screen. In the normal flow the task already finished, so
        // this returns immediately.
        //
        // Cancelling asynchronously on purpose: removed() runs on the render thread, and a blocking join here
        // froze the whole client (including the game shutdown path) until the current copy batch had drained,
        // which on a large database can take seconds. The cancel helper waits for the worker off-thread.
        //
        // The worker is a daemon, so on the game-shutdown path the JVM may well end it mid-batch - it does NOT
        // guarantee that the current batch finishes. That is safe by design rather than by luck: every
        // conversion commit is atomic, an interrupted Anvil -> Cesium conversion leaves its .converting marker
        // (the next start refuses the world and a further conversion resumes it), an interrupted Cesium ->
        // Anvil mirror is simply re-run, and a compaction that is cut short only leaves a .copy file that the
        // next run removes before it copies again.
        if (this.cesiumTask.running()) {
            this.cesiumTask.cancelTaskAsync();
        }
    }

    /** Used by CesiumTasksScreen when showing this screen failed after the task had already started. */
    void cesium$abortIfRunning() {
        if (this.cesiumTask.running()) {
            this.cesiumTask.cancelTaskAsync();
        }
    }

    // 26.4: Screen.extractRenderState no longer takes (mouseX, mouseY, partialTick) - just the extractor.
    @Override
    public void extractRenderState(GuiGraphicsExtractor guiGraphics) {
        //? <= 1.20.1 {
        /*this.renderDirtBackground(guiGraphics);
         *///?} else {
        super.extractRenderState(guiGraphics);
        //?}

        final int textColor = CommonColors.WHITE;
        final int textOffset = 14;

        final int offsetX = this.width / 2;
        final int startX = offsetX - 150;
        final int endX = offsetX + 150;

        // Terminal result kept on screen until Back: a failure or a conversion that skipped records.
        final boolean stopped = !this.cesiumTask.running();
        final boolean failed = stopped && this.cesiumTask.failed();
        final int skipped = this.cesiumTask.skippedRecords();
        final boolean skippedNotice = stopped && skipped > 0 && !this.cesiumTask.cancelled();
        final boolean terminalNotice = failed || skippedNotice;

        final Component shownTitle = failed
                ? CesiumText.of("cesium.work.title_failed", "Cesium 维护任务失败")
                : skippedNotice
                        ? CesiumText.of("cesium.work.title_skipped", "Cesium 维护任务已完成，但有记录被跳过")
                        : this.title;
        guiGraphics.centeredText(this.font, shownTitle, offsetX, 20, textColor);

        // The terminal screen keeps an outcome progress line and drops the level line (stale after a stop, and
        // "<unnamed>" when the player phase failed). The running screen keeps both lines unchanged.
        final Component progressLine = failed
                ? CesiumText.of("cesium.work.progress_failed", "进度：已中止（%s / %s）",
                        this.cesiumTask.currentElement(), this.cesiumTask.totalElements())
                : skippedNotice
                        ? CesiumText.of("cesium.work.progress_skipped", "进度：已处理（%s / %s）",
                                this.cesiumTask.currentElement(), this.cesiumTask.totalElements())
                        : CesiumText.of("cesium.work.progress", "进度：%s / %s",
                                this.cesiumTask.currentElement(), this.cesiumTask.totalElements());

        final String levelName = this.cesiumTask.levelName();
        final Component[] drawables = terminalNotice
                ? new Component[]{progressLine}
                : new Component[]{
                        CesiumText.of("cesium.work.level", "当前层级：%s",
                                "<unnamed>".equals(levelName)
                                        ? CesiumText.of("cesium.work.level_players", "玩家数据")
                                        : levelName),
                        progressLine
                };

        for (int index = 0; index < drawables.length; index++) {
            guiGraphics.text(this.font, drawables[index], startX, 40 + ((index + 1) * textOffset), textColor);
        }

        final int statusOffset = 40 + ((drawables.length + 2) * textOffset);

        // A failure is translated here, in the display layer, into an actionable summary plus the original
        // technical detail. AbstractTask.failure() and the log keep the raw Throwable untouched.
        final List<Component> statusParts = failed
                ? this.cesium$failureParts()
                : List.of(terminalNotice
                        ? CesiumText.of("cesium.status.finished_skipped", "任务已结束：部分源记录无法读取。")
                        : this.cesiumTask.status());
        final List<net.minecraft.util.FormattedCharSequence> statusLines = new ArrayList<>();
        final int statusWidth = endX - startX;

        for (final Component part : statusParts) {
            statusLines.addAll(this.font.split(part, statusWidth));
        }

        // The terminal screen draws no progress bar below the status block: six wrapped lines plus the skipped
        // line end at y=175 on a 426x240 logical screen, 35 px above the Back button at y=210. The running screen
        // still draws the bar below its status block, so fewer status lines are allowed there.
        final int maxStatusLines = terminalNotice ? 6 : 4;
        int drawnStatusLines = 0;

        for (final net.minecraft.util.FormattedCharSequence line : statusLines) {
            if (drawnStatusLines >= maxStatusLines) {
                break;
            }

            guiGraphics.centeredText(this.font, line, offsetX, statusOffset + (drawnStatusLines * textOffset), textColor);
            drawnStatusLines++;
        }

        if (skippedNotice) {
            guiGraphics.centeredText(this.font,
                    CesiumText.of("cesium.work.skipped", "已跳过 %s 条无法读取的记录（源文件已保留）", skipped),
                    offsetX,
                    statusOffset + (Math.max(drawnStatusLines, 1) * textOffset),
                    textColor);
            drawnStatusLines++;
        }

        // Never draw the full green bar on a stop screen: it described the last completed phase, not the
        // outcome. Running and cancelling keep the bar exactly as before.
        if (!terminalNotice) {
            final int progressOffset = statusOffset + (Math.max(drawnStatusLines, 1) * textOffset);
            final int barEnd = (int) Math.floor(this.cesiumTask.percentage() * (endX - startX));

            guiGraphics.fill(startX - 1, progressOffset - 1, endX + 1, progressOffset + textOffset + 1, -16777216);
            guiGraphics.fill(startX, progressOffset, startX + barEnd, progressOffset + textOffset, -13408734);
        }

        //? <= 1.20.1 {
        /*super.render(guiGraphics, i, j, f);
         *///?}
    }

    @Unique
    private List<Component> cesium$failureParts() {
        final Throwable failure = this.cesiumTask.failure();

        if (failure == null) {
            return List.of(this.cesiumTask.status());
        }

        final String rawStatus = this.cesiumTask.status().getString();
        final FailureKind kind = FailureKind.classify(failure, rawStatus);
        final List<Component> parts = new ArrayList<>(3);

        switch (kind) {
            case DB_INVALID -> {
                parts.add(CesiumText.of("cesium.failure.db_invalid.summary", "数据库文件已损坏，或不是有效的 Cesium 数据库。"));
                parts.add(CesiumText.of("cesium.failure.db_invalid.guidance", "处置：若这是 Anvil → Cesium 的重新导入，先删除损坏的目标数据库文件（保留 Anvil 源文件）再重试；若损坏的是 Cesium 源数据库，请从备份恢复，不要删除它。"));
            }
            case CORRUPT_RECORD -> {
                parts.add(CesiumText.of("cesium.failure.corrupt_record.summary", "Cesium 数据库中有记录无法解压或解析，内容可能已损坏。"));
                parts.add(CesiumText.of("cesium.failure.corrupt_record.guidance", "处置：请从备份恢复该数据库；若只是个别区块或玩家记录，联机时原版会把它当坏数据重新生成，原始字节可在数据库旁的 .corrupt 目录中查看。"));
            }
            case TRUNCATED -> {
                parts.add(CesiumText.of("cesium.failure.truncated.summary", "压缩数据流不完整：某个玩家文件或数据库记录被截断（EOF/ZIP 错误）。"));
                parts.add(CesiumText.of("cesium.failure.truncated.guidance", "处置：从备份恢复对应的玩家文件（.dat / stats / advancements）或数据库；源文件不会被自动删除。"));
            }
            case DIRECTORY_NOT_EMPTY -> {
                parts.add(CesiumText.of("cesium.failure.directory_not_empty.summary", "目标路径是一个非空目录，无法删除或替换。"));
                parts.add(CesiumText.of("cesium.failure.directory_not_empty.guidance", "处置：查看下方错误信息中的路径（常见为 .copy 目录或与玩家文件同名的目录），确认无用后改名移走或清空它，再重试；不要删除数据库和 Anvil 源文件。"));
            }
            case INVALID_COPY_DESTINATION -> {
                parts.add(CesiumText.of("cesium.failure.invalid_copy_destination.summary", "压缩副本无法写入目标位置（.copy 路径不可用或已存在）。"));
                parts.add(CesiumText.of("cesium.failure.invalid_copy_destination.guidance", "处置：关闭占用该数据库的程序，删除或改名残留的 .copy 文件/目录后，再执行一次压缩。"));
            }
            case COMPACT_FORMAT -> {
                parts.add(CesiumText.of("cesium.failure.compact_format.summary", "无法压缩：当前配置的数据库格式与现有文件不一致。"));
                parts.add(CesiumText.of("cesium.failure.compact_format.guidance", "处置：在 cesium.json 中恢复 disable_compression 使之与现有文件匹配，或先用 Cesium 维护把世界转换成当前配置的格式，再压缩。"));
            }
            case DELETE_GUARD -> {
                parts.add(CesiumText.of("cesium.failure.delete_guard.summary", "已阻止删除 Anvil 数据：Cesium 源数据库是空的，而 Anvil 侧仍有记录。"));
                parts.add(CesiumText.of("cesium.failure.delete_guard.guidance", "处置：先删除空的 Cesium 数据库，或从备份恢复它，再重试 Cesium → Anvil；不要手动删除 Anvil 数据。"));
            }
            case COUNT_GUARD -> {
                parts.add(CesiumText.of("cesium.failure.count_guard.summary", "无法确认转换是否安全：检查空源保护时读取记录数失败，已中止 Cesium → Anvil。"));
                parts.add(CesiumText.of("cesium.failure.count_guard.guidance", "处置：按下方错误修复缺失或不可读的数据库（或从备份恢复），再重试；此方向会删除 Anvil 中 Cesium 源没有的记录，所以检查失败时不会继续。"));
            }
            case IO_ERROR -> {
                parts.add(CesiumText.of("cesium.failure.io_error.summary", "读写磁盘失败：无法读取或写入游戏数据文件。"));
                parts.add(CesiumText.of("cesium.failure.io_error.guidance", "处置：确认磁盘空间充足、游戏目录可写、文件未被其他程序占用后重试；若涉及某个具体文件已损坏，请从备份恢复它。"));
            }
            case UNKNOWN -> {
                // Unknown failure: keep the existing raw line rather than inventing advice.
                return List.of(this.cesiumTask.status());
            }
        }

        parts.add(CesiumText.of("cesium.work.failed_detail", "原始错误：%s", this.cesium$failureDetail(failure, rawStatus)));
        return parts;
    }

    @Unique
    private String cesium$failureDetail(final Throwable failure, final String rawStatus) {
        final String failedPrefix = CesiumText.of("cesium.status.failed", "失败：%s", "").getString();
        final String base = rawStatus.startsWith(failedPrefix)
                ? rawStatus.substring(failedPrefix.length())
                : failure.toString();
        final StringBuilder detail = new StringBuilder(base);
        Throwable current = failure;

        // AbstractTask.describeFailure() only walks the wrappers it recognises. DatabaseCompact wraps
        // Env$FileInvalidException / InvalidCopyDestination (LmdbException, not IOException) in a RuntimeException,
        // so the status text stops at "Failed to compact chunks.db.". Append the causes it did not print.
        for (int depth = 0; depth < 8 && current != null; depth++) {
            final String text = current.toString();

            if (!base.contains(text) && detail.indexOf(text) < 0) {
                detail.append(" <- ").append(text);
            }

            final Throwable cause = current.getCause();

            if (cause == current) {
                break;
            }

            current = cause;
        }

        return detail.toString();
    }

    private enum FailureKind {
        DB_INVALID, CORRUPT_RECORD, TRUNCATED, DIRECTORY_NOT_EMPTY, INVALID_COPY_DESTINATION,
        COMPACT_FORMAT, DELETE_GUARD, COUNT_GUARD, IO_ERROR, UNKNOWN;

        static FailureKind classify(final Throwable failure, final String rawStatus) {
            // Order matters: a CorruptDataException wrapping an EOFException is corrupt data, and the status
            // text keeps that context even when failure() was unwrapped to the EOF cause.
            if (rawStatus.contains("not a valid LMDB file") || chainHas(failure, Env.FileInvalidException.class)) {
                return DB_INVALID;
            }

            if (rawStatus.contains("Failed to deserialize value for key")
                    || rawStatus.contains("Failed to decompress value for key")
                    || rawStatus.contains("Failed to scan value for key")
                    || chainHas(failure, CorruptDataException.class)) {
                return CORRUPT_RECORD;
            }

            if (rawStatus.contains("Cannot compact ")) {
                return COMPACT_FORMAT;
            }

            if (rawStatus.contains("Refusing to delete them")) {
                return DELETE_GUARD;
            }

            if (rawStatus.contains("Refusing to continue")) {
                return COUNT_GUARD;
            }

            if (chainHas(failure, DirectoryNotEmptyException.class)) {
                return DIRECTORY_NOT_EMPTY;
            }

            if (chainHas(failure, Env.InvalidCopyDestination.class) || rawStatus.contains("InvalidCopyDestination")) {
                return INVALID_COPY_DESTINATION;
            }

            if (rawStatus.contains("Failed to compact ")) {
                return IO_ERROR;
            }

            if (chainHas(failure, EOFException.class) || chainHas(failure, ZipException.class)
                    || rawStatus.contains("EOFException") || rawStatus.contains("ZipException")) {
                return TRUNCATED;
            }

            if (chainHas(failure, IOException.class) || rawStatus.contains("IOException")) {
                return IO_ERROR;
            }

            return UNKNOWN;
        }

        private static boolean chainHas(final Throwable failure, final Class<?> type) {
            Throwable current = failure;

            for (int depth = 0; depth < 32 && current != null; depth++) {
                if (type.isInstance(current)) {
                    return true;
                }

                final Throwable cause = current.getCause();

                if (cause == current) {
                    break;
                }

                current = cause;
            }

            return false;
        }
    }
}
