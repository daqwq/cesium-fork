package de.yamayaki.cesium.maintenance.storage;

import de.yamayaki.cesium.common.lmdb.CorruptDataException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public interface IWorldStorage<Type> extends ICopyable<Type>, AutoCloseable {
    Logger LOGGER = LoggerFactory.getLogger(IWorldStorage.class);

    /**
     * Source records skipped during the current conversion because they could not be read at all.
     * <p>
     * A process-wide counter: conversion tasks run one at a time (the maintenance guard guarantees
     * that), so no reset is needed between tasks - each task reads the delta from the value it saw
     * when it started (see {@code reportSkippedRecords}). The counter only ever grows within a
     * process; a restart starts it again from zero, which is fine because the numbers are reported
     * per phase, not accumulated across runs.
     */
    AtomicLong SKIPPED_SOURCE_RECORDS = new AtomicLong();

    // Sub-store kinds used to qualify skipped records: a chunk record and a POI record for the same chunk
    // position are different records, and an unreadable .dat says nothing about that player's statistics.
    String KIND_CHUNK = "chunk";
    String KIND_ENTITY = "entity";
    String KIND_POI = "poi";
    String KIND_PLAYER = "player";
    String KIND_ADVANCEMENTS = "advancements";
    String KIND_STATISTICS = "statistics";

    /**
     * Records skipped by the current Anvil -> Cesium run, grouped by the sub-store they were read from.
     * <p>
     * DatabaseConvert persists this next to each database as its skipped-record manifest. A later
     * Cesium -> Anvil MIRROR reads that manifest into {@link #MIRROR_PROTECTED} so the "source has no
     * record, therefore delete the Anvil copy" rule does not destroy the unreadable file the conversion
     * promised to leave untouched.
     */
    Map<String, Set<Object>> SKIPPED_BY_KIND = new ConcurrentHashMap<>();

    /**
     * Keys from the persisted skipped-record manifest of the database currently being exported.
     * Set by DatabaseConvert before a MIRROR copy and cleared afterwards; empty outside a conversion.
     */
    AtomicReference<Map<String, Set<Object>>> MIRROR_PROTECTED = new AtomicReference<>(Map.of());

    /**
     * Per-task conversion state. {@link #SKIPPED_BY_KIND} and {@link #MIRROR_PROTECTED} used to be shared by
     * every conversion in the process, which is fine for the single GUI/CLI task but corrupts two worlds that
     * the maintenance guard allows to convert concurrently: one task could drain the other's skipped keys into
     * its own manifest, or apply its MIRROR protection list to the other world's copy. DatabaseConvert installs
     * one context on its worker thread and on every copy worker thread, so each task sees only its own state.
     */
    final class ConversionContext {
        private final AtomicLong skippedSourceRecords = new AtomicLong();
        private final Map<String, Set<Object>> skippedByKind = new ConcurrentHashMap<>();
        private final AtomicReference<Map<String, Set<Object>>> mirrorProtected = new AtomicReference<>(Map.of());

        /**
         * R72: for a unit whose conversion already finished, the (kind, key) records that a FILL_MISSING copy may
         * still write - those of its skipped-record manifest. {@code null} means no restriction. A record that is
         * absent from a finished database was removed in game; filling it from the Anvil snapshot brought it back.
         */
        private final AtomicReference<Map<String, Set<Object>>> fillRestriction = new AtomicReference<>();

        public long skippedRecords() {
            return this.skippedSourceRecords.get();
        }

        public void recordSkipped(final String kind, final Object key) {
            this.skippedSourceRecords.incrementAndGet();
            this.skippedByKind.computeIfAbsent(kind, k -> ConcurrentHashMap.newKeySet()).add(key);
        }

        public void clearSkippedByKind() {
            this.skippedByKind.clear();
        }

        public Map<String, Set<Object>> drainSkippedByKind() {
            final Map<String, Set<Object>> snapshot = new LinkedHashMap<>();

            for (final String kind : new ArrayList<>(this.skippedByKind.keySet())) {
                final Set<Object> removed = this.skippedByKind.remove(kind);

                if (removed != null && !removed.isEmpty()) {
                    snapshot.put(kind, new LinkedHashSet<>(removed));
                }
            }

            return snapshot;
        }

        public void setMirrorProtected(final Map<String, Set<Object>> protectedKeys) {
            this.mirrorProtected.set(protectedKeys == null ? Map.of() : protectedKeys);
        }

        public void clearMirrorProtected() {
            this.mirrorProtected.set(Map.of());
        }

        public boolean isMirrorProtected(final String kind, final Object key) {
            final Map<String, Set<Object>> protectedKeys = this.mirrorProtected.get();

            if (protectedKeys.isEmpty()) {
                return false;
            }

            final Set<Object> keys = protectedKeys.get(kind);
            return keys != null && keys.contains(key);
        }

        /** Keys (per sub-store kind) the current unit's FILL_MISSING copy may still write; {@code null} = all. */
        public void setFillRestriction(final Map<String, Set<Object>> keys) {
            this.fillRestriction.set(keys);
        }

        public boolean isFillAllowed(final String kind, final Object key) {
            final Map<String, Set<Object>> keys = this.fillRestriction.get();

            if (keys == null) {
                return true;
            }

            final Set<Object> perKind = keys.get(kind);
            return perKind != null && perKind.contains(key);
        }

        /** Every key the restriction names, over all kinds; empty when nothing is restricted. */
        public Set<Object> fillRestrictedKeys() {
            final Map<String, Set<Object>> keys = this.fillRestriction.get();

            if (keys == null) {
                return Set.of();
            }

            final Set<Object> all = new LinkedHashSet<>();

            for (final Set<Object> perKind : keys.values()) {
                all.addAll(perKind);
            }

            return all;
        }
    }

    /** The conversion context active on this thread, or {@code null} outside a conversion worker. */
    ThreadLocal<ConversionContext> CURRENT_CONTEXT = new ThreadLocal<>();

    static void enterContext(final ConversionContext context) {
        if (context == null) {
            CURRENT_CONTEXT.remove();
        } else {
            CURRENT_CONTEXT.set(context);
        }
    }

    static void exitContext() {
        CURRENT_CONTEXT.remove();
    }

    private static ConversionContext currentContext() {
        return CURRENT_CONTEXT.get();
    }

    static void clearSkippedByKind() {
        final ConversionContext context = currentContext();

        if (context != null) {
            context.clearSkippedByKind();
            return;
        }

        SKIPPED_BY_KIND.clear();
    }

    /** Snapshot and clear the keys skipped since the last call, grouped by sub-store kind. */
    static Map<String, Set<Object>> drainSkippedByKind() {
        final ConversionContext context = currentContext();

        if (context != null) {
            return context.drainSkippedByKind();
        }

        final Map<String, Set<Object>> snapshot = new LinkedHashMap<>();

        for (final String kind : new ArrayList<>(SKIPPED_BY_KIND.keySet())) {
            final Set<Object> removed = SKIPPED_BY_KIND.remove(kind);

            if (removed != null && !removed.isEmpty()) {
                snapshot.put(kind, new LinkedHashSet<>(removed));
            }
        }

        return snapshot;
    }

    static void setMirrorProtected(final Map<String, Set<Object>> protectedKeys) {
        final ConversionContext context = currentContext();

        if (context != null) {
            context.setMirrorProtected(protectedKeys);
            return;
        }

        MIRROR_PROTECTED.set(protectedKeys == null ? Map.of() : protectedKeys);
    }

    static void clearMirrorProtected() {
        final ConversionContext context = currentContext();

        if (context != null) {
            context.clearMirrorProtected();
            return;
        }

        MIRROR_PROTECTED.set(Map.of());
    }

    private static boolean isMirrorProtected(final String kind, final Object key) {
        final ConversionContext context = currentContext();

        if (context != null) {
            return context.isMirrorProtected(kind, key);
        }

        final Map<String, Set<Object>> protectedKeys = MIRROR_PROTECTED.get();

        if (protectedKeys.isEmpty()) {
            return false;
        }

        final Set<Object> keys = protectedKeys.get(kind);
        return keys != null && keys.contains(key);
    }

    /** Restricts FILL_MISSING copies of the current unit to the listed (kind, key) records; {@code null} lifts it. */
    static void setFillRestriction(final Map<String, Set<Object>> keys) {
        final ConversionContext context = currentContext();

        if (context != null) {
            context.setFillRestriction(keys);
        }
    }

    static void clearFillRestriction() {
        setFillRestriction(null);
    }

    private static boolean isFillAllowed(final String kind, final Object key) {
        final ConversionContext context = currentContext();

        return context == null || context.isFillAllowed(kind, key);
    }

    /** Keys the current unit's FILL_MISSING copy is restricted to; empty when it is not restricted. */
    static Set<Object> fillRestrictedKeys() {
        final ConversionContext context = currentContext();

        return context == null ? Set.of() : context.fillRestrictedKeys();
    }

    /**
     * Reads one source record for a copy, converting hard read failures into "no record" where that is safe.
     * <p>
     * A real 500 MB server world failed its Anvil -> Cesium conversion at 73% because one player file had been
     * truncated by a killed process: the unreadable record aborted everything, leaving the world stuck
     * half-converted. Vanilla itself treats unreadable data as "regenerate it" - a player with a broken .dat
     * simply starts fresh on next login. The Anvil -> Cesium direction therefore skips an unreadable record
     * with a loud warning and a count, leaving the source file untouched for later recovery.
     * <p>
     * Cesium -> Anvil (MIRROR) must NOT do this: the Cesium database is the live store, and treating an
     * unreadable record as absent would DELETE the Anvil-side copy - destroying the only other copy of that
     * data. That direction keeps the old abort behaviour (the raw bytes are already quarantined by the
     * database layer).
     */
    private static <KeyType, ValueType> ValueType getRecordForCopy(
            final @NotNull IAbstractData<KeyType, ValueType> from,
            final @NotNull KeyType key,
            final @NotNull CopyMode mode,
            final @NotNull String kind
    ) {
        try {
            return from.get(key);
        } catch (final Throwable unreadable) {
            if (mode == CopyMode.MIRROR) {
                throw unreadable;
            }

            // Only a data problem may be downgraded to "skip this record". An Error is not a damaged record: an
            // OutOfMemoryError or a ClassCastException raised by a broken serializer means the whole run is no
            // longer trustworthy, and reporting "conversion finished, N records skipped" for it hid that.
            if (unreadable instanceof Error error) {
                throw error;
            }

            if (!(unreadable instanceof Exception)) {
                throw new RuntimeException(unreadable);
            }

            final ConversionContext context = currentContext();

            if (context != null) {
                context.recordSkipped(kind, key);
            } else {
                SKIPPED_SOURCE_RECORDS.incrementAndGet();
                SKIPPED_BY_KIND.computeIfAbsent(kind, k -> ConcurrentHashMap.newKeySet()).add(key);
            }

            LOGGER.warn("Skipping an unreadable record for {} in the conversion source; its file was left "
                    + "untouched and the record will start fresh in the converted world", key, unreadable);

            return null;
        }
    }

    /**
     * Reads one target record for a {@link CopyMode#FILL_MISSING} decision. A damaged record that already
     * lives in the Cesium target can not answer "present or missing"; treating it as missing lets the Anvil
     * snapshot repair it instead of aborting a re-run. Its raw bytes were quarantined by the read itself.
     */
    private static <KeyType, ValueType> ValueType getTargetRecordForFill(
            final @NotNull IAbstractData<KeyType, ValueType> to,
            final @NotNull KeyType key
    ) {
        try {
            return to.get(key);
        } catch (final CorruptDataException unreadable) {
            // Only a damaged record may be downgraded to "missing" (so the Anvil snapshot can repair it).
            // An unexpected RuntimeException (closed environment, broken implementation, bug) is not a damaged
            // record: treating it as missing silently overwrote the target with stale data and let a broken
            // conversion report success instead of aborting.
            LOGGER.warn("The conversion target record for {} is unreadable and will be filled from the source", key, unreadable);
            return null;
        }
    }
    /**
     * How a record is transferred into the target store. The two conversion directions need different rules,
     * because "the source does not have this record" means two different things.
     */
    enum CopyMode {
        /**
         * The source is authoritative: a record it does not have is removed from the target.
         * <p>
         * Correct for Cesium -> Anvil: the Cesium database is the live store, while the Anvil files are
         * leftovers from before the conversion, so a player record that no longer exists in Cesium must not
         * survive as a stale file (a later Anvil -> Cesium run would import it again).
         */
        MIRROR,

        /**
         * The target is authoritative: an existing target record is never replaced or removed.
         * <p>
         * Correct for Anvil -> Cesium: once the world runs on Cesium, the Anvil files are a frozen snapshot of
         * the moment the conversion happened. Re-running the conversion (the documented remedy after a cancel)
         * over a world that has been played since must not roll newer chunks, entities, POIs or player data
         * back to that snapshot - and the Anvil side enumerates positions that have no data at all, which used
         * to delete Cesium records created after the first conversion.
         * <p>
         * R72: "missing" alone can not tell "never converted" from "removed in game". A database whose conversion
         * already finished (see {@code CesiumMod.isFinishedConversion}) is therefore only filled with the records
         * of its skipped-record manifest; interrupted, empty and fresh databases are filled completely.
         */
        FILL_MISSING
    }

    interface IDimensionStorage extends IWorldStorage<ChunkPos> {
        @NotNull IAbstractData<ChunkPos, byte @Nullable []> chunk();

        @NotNull IAbstractData<ChunkPos, byte @Nullable []> poi();

        @NotNull IAbstractData<ChunkPos, byte @Nullable []> entity();

        @Override
        default void copyTo(final @NotNull ChunkPos key, final @NotNull ICopyable<ChunkPos> target) {
            this.copyTo(key, target, CopyMode.MIRROR);
        }

        @Override
        default void copyTo(final @NotNull ChunkPos key, final @NotNull ICopyable<ChunkPos> target, final @NotNull CopyMode mode) {
            if (!(target instanceof IWorldStorage.IDimensionStorage to)) {
                throw new UnsupportedOperationException("Can only copy from and to chunk storage!");
            }

            copyRecord(this.chunk(), to.chunk(), key, mode, KIND_CHUNK);
            copyRecord(this.entity(), to.entity(), key, mode, KIND_ENTITY);
            copyRecord(this.poi(), to.poi(), key, mode, KIND_POI);
        }

        private static <T> void copyRecord(final @NotNull IAbstractData<ChunkPos, T> from, final @NotNull IAbstractData<ChunkPos, T> to, final @NotNull ChunkPos key, final @NotNull CopyMode mode, final @NotNull String kind) {
            if (mode == CopyMode.FILL_MISSING && !isFillAllowed(kind, key)) {
                // R72: the unit is an already finished conversion and this record is not in its skipped manifest -
                // it is absent because it was removed in game, not because it was never converted.
                return;
            }

            final T value = getRecordForCopy(from, key, mode, kind);

            if (mode == CopyMode.FILL_MISSING) {
                if (value != null && getTargetRecordForFill(to, key) == null) {
                    to.set(key, value);
                }

                return;
            }

            // A record unreadable during Anvil -> Cesium was deliberately left in its Anvil file. Cesium has no
            // value for it, so the MIRROR delete must not remove that only remaining copy (R46-01).
            if (value == null && isMirrorProtected(kind, key)) {
                return;
            }

            to.set(key, value);
        }
    }

    interface IPlayerStorage extends IWorldStorage<UUID> {
        @NotNull IAbstractData<UUID, CompoundTag> player();

        @NotNull IAbstractData<UUID, String> advancements();

        @NotNull IAbstractData<UUID, String> statistics();

        @Override
        default void copyTo(final @NotNull UUID key, final @NotNull ICopyable<UUID> target) {
            this.copyTo(key, target, CopyMode.MIRROR);
        }

        @Override
        default void copyTo(final @NotNull UUID key, final @NotNull ICopyable<UUID> target, final @NotNull CopyMode mode) {
            if (!(target instanceof IPlayerStorage to)) {
                throw new UnsupportedOperationException("Can only copy from and to player storage!");
            }

            copyRecord(this.player(), to.player(), key, mode, KIND_PLAYER);
            copyRecord(this.advancements(), to.advancements(), key, mode, KIND_ADVANCEMENTS);
            copyRecord(this.statistics(), to.statistics(), key, mode, KIND_STATISTICS);
        }

        /**
         * Copies one record according to the direction's rule.
         * <p>
         * For Cesium -> Anvil the source is authoritative, so a missing record deletes the target's copy.
         * For Anvil -> Cesium "the source has nothing" used to mean the same thing, which wiped newer Cesium
         * statistics on a re-run: the Anvil file is a stale leftover, and losing data is worse than keeping a
         * record the source no longer has. That direction only fills gaps instead.
         */
        private static <T> void copyRecord(final @NotNull IAbstractData<UUID, T> from, final @NotNull IAbstractData<UUID, T> to, final @NotNull UUID key, final @NotNull CopyMode mode, final @NotNull String kind) {
            if (mode == CopyMode.FILL_MISSING && !isFillAllowed(kind, key)) {
                // R72: the unit is an already finished conversion and this record is not in its skipped manifest -
                // it is absent because it was removed in game, not because it was never converted.
                return;
            }

            final T value = getRecordForCopy(from, key, mode, kind);

            if (mode == CopyMode.FILL_MISSING) {
                if (value != null && getTargetRecordForFill(to, key) == null) {
                    to.set(key, value);
                }

                return;
            }

            // See the dimension copyRecord above: an unreadable player record skipped at conversion time must
            // survive a later Cesium -> Anvil export (R46-01).
            if (value == null && isMirrorProtected(kind, key)) {
                return;
            }

            to.set(key, value);
        }
    }

    interface IAbstractData<KeyType, ValueType> {
        void set(final @NotNull KeyType key, final @Nullable ValueType value);

        @Nullable ValueType get(final @NotNull KeyType key);
    }

    /**
     * Copies one record to {@code target}. {@link #copyTo(Object, ICopyable)} is the mirror form; conversion
     * tasks pick the rule that matches their direction.
     */
    void copyTo(final @NotNull Type key, final @NotNull ICopyable<Type> target, final @NotNull CopyMode mode);

    @NotNull List<Type> getAllKeys();

    void flush();
}