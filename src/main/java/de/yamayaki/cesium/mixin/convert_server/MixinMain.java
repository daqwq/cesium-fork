package de.yamayaki.cesium.mixin.convert_server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.datafixers.DataFixer;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.MCHelper;
import de.yamayaki.cesium.maintenance.AbstractTask;
import de.yamayaki.cesium.maintenance.WorldInfo;
import de.yamayaki.cesium.maintenance.tasks.DatabaseConvert;
import de.yamayaki.cesium.common.UpgradeFailureState;
import joptsimple.OptionParser;
import joptsimple.OptionSet;
import joptsimple.OptionSpec;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.Main;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

@Mixin(Main.class)
public class MixinMain {
    @Unique private static final Logger LOGGER = LoggerFactory.getLogger(MixinMain.class);

    @Unique private static OptionSpec<String> cesium$convertOption;

    @Inject(
            method = "main",
            at = @At(
                    value = "INVOKE_ASSIGN",
                    target = "Ljoptsimple/OptionParser;accepts(Ljava/lang/String;)Ljoptsimple/OptionSpecBuilder;",
                    ordinal = 0
            ),
            remap = false
    )
    private static void addConvertOption(
            final String[] strings, final CallbackInfo ci, final @Local(ordinal = 0) OptionParser optionParser
    ) {
        cesium$convertOption = optionParser.accepts("cesiumConvertTo").withRequiredArg();
    }

    /**
     * Runs everything that has to happen to the world before the server opens it, in a fixed order: an explicit
     * {@code --cesiumConvertTo}, otherwise {@code auto_convert}, and then the open-guard pre-check. The three
     * steps used to be three separate injectors at this same injection point, which left their order to
     * Mixin's tie-breaking - and the pre-check must never run before a conversion that makes the world
     * openable (R52).
     */
    @Inject(
            method = "main",
            at = @At(
                    value = "INVOKE_ASSIGN",
                    target = "Lnet/minecraft/core/LayeredRegistryAccess;compositeAccess()Lnet/minecraft/core/RegistryAccess$Frozen;"
            )
    )
    private static void doConvert(
            final String[] strings, final CallbackInfo ci, final @Local OptionSet optionSet,
            final @Local LevelStorageSource.LevelStorageAccess levelAccess, final @Local RegistryAccess.Frozen registryAccess
    ) {
        // --recreateRegionFiles cannot run on a Cesium world. Refuse BEFORE any planned conversion: otherwise
        // default auto_convert (or --cesiumConvertTo cesium) converted the Anvil world first and only then the
        // upgrader refused with "Nothing was changed" although the world had already been rewritten. R73: also
        // refuse when the world already is a Cesium world - an explicit --cesiumConvertTo anvil runs a TO_ANVIL
        // export that keeps the Cesium database, so the post-check still saw a Cesium world and refused only
        // after the Anvil files had been modified.
        if (cesium$recreateRegionFilesRequested(optionSet)
                && (cesium$willConvertToCesium(optionSet, levelAccess, registryAccess)
                        || CesiumMod.isCesiumWorld(levelAccess))) {
            cesium$refuseRecreateRegionFilesOnCesium();
        }

        if (optionSet.has(cesium$convertOption)) {
            cesium$runCliConversion(optionSet, levelAccess, registryAccess);
        } else {
            cesium$runAutoConvert(levelAccess, registryAccess);
        }

        // Also refuse an already-Cesium world when no conversion ran (or an explicit TO_ANVIL conversion did
        // not apply) before vanilla Main.forceUpgrade gets a chance to run.
        cesium$refuseRecreateRegionFilesIfCesium(optionSet, levelAccess);
        cesium$refuseUnopenableWorld(levelAccess, registryAccess);
    }

    @Unique
    private static boolean cesium$recreateRegionFilesRequested(final OptionSet optionSet) {
        return optionSet != null && optionSet.has("recreateRegionFiles");
    }

    @Unique
    private static void cesium$refuseRecreateRegionFilesOnCesium() {
        LOGGER.error("Refusing to start: --recreateRegionFiles is not supported on a Cesium world. The upgraded "
                + "data would be written to a temporary region directory and then discarded, so the world would "
                + "keep its old data while the command reported success. Run --forceUpgrade without "
                + "--recreateRegionFiles instead.");

        throw cesium$exitAfterRefusal("Refusing to start: --recreateRegionFiles is not supported on a Cesium world.");
    }

    @Unique
    private static void cesium$refuseRecreateRegionFilesIfCesium(
            final OptionSet optionSet, final LevelStorageSource.LevelStorageAccess levelAccess
    ) {
        if (!cesium$recreateRegionFilesRequested(optionSet) || levelAccess == null) {
            return;
        }

        if (!CesiumMod.isCesiumWorld(levelAccess)) {
            return;
        }

        cesium$refuseRecreateRegionFilesOnCesium();
    }

    /**
     * Whether a conversion to Cesium is about to run for this startup. Used only to refuse --recreateRegionFiles
     * before an automatic/explicit conversion can modify the world; errors are left for runAutoConvert to report.
     */
    @Unique
    private static boolean cesium$willConvertToCesium(
            final OptionSet optionSet, final LevelStorageSource.LevelStorageAccess levelAccess,
            final RegistryAccess.Frozen registryAccess
    ) {
        if (optionSet.has(cesium$convertOption)) {
            return "cesium".equals(optionSet.valueOf(cesium$convertOption).trim().toLowerCase(Locale.ROOT));
        }

        final boolean enabled;

        try {
            enabled = CesiumMod.config().autoConvert();
        } catch (final Throwable configProblem) {
            return false;
        }

        if (!enabled || levelAccess == null || registryAccess == null) {
            return false;
        }

        try {
            final WorldInfo worldInfo = MCHelper.createWorldInfo(registryAccess, levelAccess);
            final List<java.nio.file.Path> dimensionPaths = Arrays.stream(worldInfo.levels())
                    .map(WorldInfo.DimensionInfo::path)
                    .collect(Collectors.toList());

            return CesiumMod.worldNeedsConversion(worldInfo.root(), dimensionPaths);
        } catch (final Throwable undecidable) {
            return false; // runAutoConvert / the open guard will report the actual problem
        }
    }

    /**
     * Exits with status 1 and, if an embedding suppresses System.exit (or a security manager ignores it), throws
     * so the caller can never fall through into starting a server on a refused/unconverted world.
     */
    @Unique
    private static IllegalStateException cesium$exitAfterRefusal(final String reason) {
        System.exit(1);
        return new IllegalStateException(reason);
    }

    @Unique
    private static void cesium$runCliConversion(
            final OptionSet optionSet, final LevelStorageSource.LevelStorageAccess levelAccess,
            final RegistryAccess.Frozen registryAccess
    ) {
        // The documented values are lowercase, but the UI spells them "Cesium"/"Anvil" - accept any casing and
        // surrounding whitespace instead of failing a conversion on a cosmetic difference.
        final String argument = optionSet.valueOf(cesium$convertOption)
                .trim()
                .toLowerCase(Locale.ROOT);

        final AbstractTask.Task task = switch (argument) {
            case "cesium" -> AbstractTask.Task.TO_CESIUM;
            case "anvil" -> AbstractTask.Task.TO_ANVIL;
            default -> {
                // A wrong argument value used to escape as a raw IllegalStateException stack trace; report it
                // like the other CLI-level errors and bail out with a non-zero status instead.
                LOGGER.error("--cesiumConvertTo expects 'cesium' or 'anvil', but got '{}'", argument);
                throw cesium$exitAfterRefusal("--cesiumConvertTo expects 'cesium' or 'anvil', but got '" + argument + "'");
            }
        };

        doWorldConversion(task, levelAccess, registryAccess);
    }

    /**
     * The {@code auto_convert} config option, honoured at the same point as {@code --cesiumConvertTo}: a
     * dedicated server whose world is still vanilla Anvil converts it instead of having the open guard refuse
     * the whole startup. Only the Anvil -> Cesium direction is automatic (a conversion that could delete
     * Cesium data is never implicit), and an explicit {@code --cesiumConvertTo} on the command line always
     * wins - the option then only documents what is happening anyway.
     * <p>
     * Failing the conversion still exits non-zero: starting a server on a half-converted world is exactly the
     * situation the guard refuses, and the CLI-level error message is the one users already know.
     */
    @Unique
    private static void cesium$runAutoConvert(
            final LevelStorageSource.LevelStorageAccess levelAccess, final RegistryAccess.Frozen registryAccess
    ) {
        final boolean enabled;

        try {
            enabled = CesiumMod.config().autoConvert();
        } catch (final Throwable configProblem) {
            // onInitialize normally runs before Main.main; if it somehow did not, say so instead of crashing
            // the launch with a bare "Config is not yet available".
            LOGGER.warn("Could not read the Cesium config; auto_convert was not applied", configProblem);

            return;
        }

        if (!enabled) {
            return;
        }

        final WorldInfo worldInfo;

        try {
            worldInfo = MCHelper.createWorldInfo(registryAccess, levelAccess);
        } catch (final Throwable failure) {
            // Without this the exception escaped into Main.main's catch-all, which logs and returns normally
            // (exit status 0) even though the server never started and auto_convert did not run.
            LOGGER.error("Could not inspect the world for auto_convert; refusing to start the server on an "
                    + "unknown world state. Fix the reported problem (for example level.dat/datapack) and retry.", failure);
            throw cesium$exitAfterRefusal("Could not inspect the world for auto_convert; refusing to start the server on an unknown world state.");
        }

        final List<java.nio.file.Path> dimensionPaths = Arrays.stream(worldInfo.levels())
                .map(WorldInfo.DimensionInfo::path)
                .collect(Collectors.toList());

        final boolean needsConversion;

        try {
            needsConversion = CesiumMod.worldNeedsConversion(worldInfo.root(), dimensionPaths);
        } catch (final Throwable failure) {
            // Without this, an inspection failure escaped into Main.main's catch-all and exited 0 (like the
            // createWorldInfo failure handled above), even though auto_convert could not decide what to do.
            LOGGER.error("Could not inspect whether the world needs auto_convert; refusing to start on an "
                    + "unknown world state. Fix the reported problem and retry.", failure);
            throw cesium$exitAfterRefusal("Could not inspect whether the world needs auto_convert; refusing to start on an unknown world state.");
        }

        if (!needsConversion) {
            return; // Fully converted (or brand new): nothing to do, the normal open path takes over.
        }

        LOGGER.info("auto_convert is enabled and part of the world is still in vanilla Anvil format - converting it "
                + "to Cesium before the server starts (already converted parts are kept as they are; only "
                + "interrupted, empty or still vanilla data is filled)");

        doWorldConversion(AbstractTask.Task.TO_CESIUM, levelAccess, registryAccess);
    }

    /**
     * Refuses a world the server's own open guard would refuse later, before any level is constructed.
     * <p>
     * Without this check the refusal surfaced as an {@code IllegalStateException} out of
     * {@code ServerLevel}'s constructor: vanilla logged it as "Encountered an unexpected exception" with a
     * full stack trace, wrote a crash report and exited with status 0 (vanilla's behaviour for any failed
     * init, it never calls {@code System.exit}). For a server owner or a hosting panel that is a start-up
     * failure reported as a clean stop (R52). An unconverted world with {@code auto_convert} disabled is an
     * expected, recoverable state, so it is reported like the CLI-level errors: one clear message, exit 1.
     * <p>
     * The decision reuses {@link CesiumMod#normalOpenRefusal} - the exact rule the levels and the player list
     * apply when they open their databases - for the registered dimensions only, so it can never refuse a
     * world the server would have started. {@link #doConvert} calls it last, after an explicit
     * {@code --cesiumConvertTo} or {@code auto_convert} had their chance to make the world openable.
     */
    @Unique
    private static void cesium$refuseUnopenableWorld(
            final LevelStorageSource.LevelStorageAccess levelAccess, final RegistryAccess.Frozen registryAccess
    ) {
        final String refusal;

        try {
            refusal = cesium$firstOpenRefusal(levelAccess, registryAccess);
        } catch (final UncheckedIOException unreadable) {
            // R75: the open guard fails closed on unreadable paths/database files (FileHelper.existsStrict), just
            // like the client pre-check. Treating that as "continue" started the server anyway, and the same
            // error resurfaced on the server thread as a crash report with exit status 0 instead of a clear
            // refusal with exit status 1.
            LOGGER.error("Could not inspect the world data for the Cesium open guard; refusing to start the server", unreadable);
            throw cesium$exitAfterRefusal("Could not inspect the world data for the Cesium open guard; refusing to start the server: "
                    + unreadable.getMessage());
        } catch (final IllegalStateException undecidable) {
            LOGGER.error("Could not inspect the world database for the Cesium open guard; refusing to start the server", undecidable);
            throw cesium$exitAfterRefusal("Could not inspect the world database for the Cesium open guard; refusing to start the server: "
                    + undecidable.getMessage());
        } catch (final Throwable undecidable) {
            // Keep the old fallback for unrelated throwables (for example a malformed level stem): a pre-check
            // that can not decide must not block the start-up itself; the per-database guards still apply.
            LOGGER.warn("Could not pre-check the world for the Cesium open guard; continuing", undecidable);
            return;
        }

        if (refusal == null) {
            return;
        }

        LOGGER.error("Refusing to start the server: {}", refusal);
        LOGGER.error("To convert a vanilla Anvil world automatically on the next start, set \"auto_convert\" to "
                + "true in config/cesium.json; or run the server with --cesiumConvertTo cesium: it converts the "
                + "world during startup and then starts the server normally.");
        throw cesium$exitAfterRefusal("Refusing to start the server: " + refusal);
    }

    /** The first reason the server's open guard would refuse this world, or {@code null} when it may start. */
    @Unique
    private static String cesium$firstOpenRefusal(
            final LevelStorageSource.LevelStorageAccess levelAccess, final RegistryAccess.Frozen registryAccess
    ) {
        final WorldInfo worldInfo = MCHelper.createWorldInfo(registryAccess, levelAccess);

        for (final WorldInfo.DimensionInfo dimension : worldInfo.levels()) {
            final String refusal = CesiumMod.normalOpenRefusal(dimension.path(), "chunks");

            if (refusal != null) {
                return refusal;
            }
        }

        return CesiumMod.normalOpenRefusal(worldInfo.root(), "players");
    }

    // R71: the --recreateRegionFiles refusal is folded into doConvert (fixed order) instead of being a second
    // injector at the same compositeAccess injection point. That made auto_convert/--cesiumConvertTo cesium run
    // before the refusal and modify a pure Anvil world only to fail with "Nothing was changed".
    // JOptSimple's has(String) resolves abbreviations and single-dash long options, so optionSet.has is used.

    /**
     * {@code LevelStorageSource.validateAndCreateAccess} acquires {@code session.lock} and opens the world
     * directory. When it fails (for example a world directory that is not writable) {@code Main.main}'s
     * catch-all only logs "Failed to start the minecraft server" and returns normally, so a
     * {@code --forceUpgrade} run whose upgrade never even started exited with status 0. Wrap the call and
     * report a non-zero status for that case; ordinary starts keep vanilla's behaviour.
     */
    @WrapOperation(
            method = "main",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/storage/LevelStorageSource;validateAndCreateAccess(Ljava/lang/String;)Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;"
            )
    )
    private static LevelStorageSource.LevelStorageAccess cesium$forceUpgradeEntry(
            final LevelStorageSource levelStorageSource, final String levelName,
            final Operation<LevelStorageSource.LevelStorageAccess> original, final @Local OptionSet optionSet
    ) {
        Throwable failure = null;

        try {
            return original.call(levelStorageSource, levelName);
        } catch (final Throwable t) {
            failure = t;
        }

        if (optionSet == null || (!optionSet.has("forceUpgrade") && !optionSet.has("recreateRegionFiles"))) {
            // Same exception Main.main would have caught: keep its existing logging and exit status.
            if (failure instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }

            if (failure instanceof Error error) {
                throw error;
            }

            throw new RuntimeException(failure);
        }

        LOGGER.error("The world could not be opened for the requested upgrade (--forceUpgrade/--recreateRegionFiles), "
                + "so the upgrade did not run; refusing to report success. See the preceding error for the cause "
                + "(for example an unwritable world directory, a locked session.lock or unreadable files).", failure);

        System.exit(1);
        throw new RuntimeException(failure); // Unreachable after a normal System.exit.
    }

    /**
     * Main.forceUpgrade only waits for isFinished(); it does not distinguish FINISHED from FAILED and then starts
     * the server anyway. The upgrader records Cesium failures separately, including a final LMDB commit that
     * returned normally but could not flush. Refuse to boot in that case instead of claiming a successful upgrade.
     */
    @WrapOperation(
            method = "main",
            at = @At(
                    value = "INVOKE",
                    // 26.4: Main.forceUpgrade's 5th parameter changed from RegistryAccess to HolderLookup.Provider.
                    target = "Lnet/minecraft/server/Main;forceUpgrade(Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;Lcom/mojang/datafixers/DataFixer;ZLjava/util/function/BooleanSupplier;Lnet/minecraft/core/HolderLookup$Provider;Z)V"
            )
    )
    private static void cesium$forceUpgrade(
            final LevelStorageSource.LevelStorageAccess levelAccess, final DataFixer dataFixer,
            final boolean eraseCache, final BooleanSupplier keepRunning, final HolderLookup.Provider registryAccess,
            final boolean recreateRegionFiles, final Operation<Void> original
    ) {
        // BEFORE the constructor/thread inside forceUpgrade can report anything. This also isolates repeated runs
        // in an embedded JVM; an ordinary CLI process still gets exactly the same begin -> consume lifecycle.
        UpgradeFailureState.begin();
        Throwable failure = null;

        try {
            original.call(levelAccess, dataFixer, eraseCache, keepRunning, registryAccess, recreateRegionFiles);
        } catch (final Throwable t) {
            // An AFTER injection is skipped when the constructor or close throws. Main.main catches that exception
            // and returns normally (exit 0), so handle the complete call here rather than only its normal return.
            failure = t;
            UpgradeFailureState.markFailed();
            LOGGER.error("The world upgrade failed before it could finish", t);
        }

        if (UpgradeFailureState.consume()) {
            LOGGER.error("The world upgrade failed; refusing to start the server on an incompletely upgraded world. "
                    + "See the preceding Cesium/WorldUpgrader error for the cause. No success is reported.");

            System.exit(1);
            throw new IllegalStateException("The world upgrade failed; refusing to start the server on an incompletely upgraded world");
        }

        if (failure != null) {
            // Unreachable after a normal System.exit, but preserve the original failure if an embedding suppresses it.
            if (failure instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }

            if (failure instanceof Error error) {
                throw error;
            }

            throw new RuntimeException(failure);
        }
    }

    @Unique
    private static void doWorldConversion(
            final AbstractTask.Task task,
            final LevelStorageSource.LevelStorageAccess levelAccess,
            final RegistryAccess registryAccess
    ) {
        final DatabaseConvert converter;

        try {
            converter = new DatabaseConvert(task, MCHelper.createWorldInfo(registryAccess, levelAccess));
        } catch (final Throwable t) {
            // The maintenance guard refuses a second task on the same world (and a task while the world is
            // open). Report that as a one-line CLI error instead of a stack trace.
            LOGGER.error("Could not start the world conversion: {}", t.getMessage());

            throw cesium$exitAfterRefusal("Could not start the world conversion: " + t.getMessage());
        }

        final Logger logger = converter.logger();

        logger.info("Starting world conversion ...");
        boolean interrupted = false;

        while (converter.running()) {
            final double percentage = Math.floor(converter.percentage() * 100);

            final int total = converter.totalElements();
            final int current = converter.currentElement();

            logger.info("{}% completed ({} / {} elements) ...", percentage, current, total);

            try { Thread.sleep(200L); } catch (final InterruptedException ignored) {
                // Remember the request instead of re-setting the flag immediately: a re-set flag makes every
                // following sleep throw at once (a hot busy-loop for the rest of the conversion). Restore it once
                // after the loop so later code still sees the shutdown request.
                interrupted = true;
            }
        }

        if (interrupted) {
            Thread.currentThread().interrupt();
        }

        // A failed conversion must not look like a finished one. Continuing here would start the server on a
        // half-converted world, so bail out with a non-zero status instead.
        if (converter.failed()) {
            logger.error("World conversion FAILED, the world was left partially converted!", converter.failure());

            throw cesium$exitAfterRefusal("World conversion FAILED, the world was left partially converted!");
        }

        // A skip is not a failure (vanilla regenerates unreadable data too), but the run did not move everything
        // it was asked to - say so instead of printing a plain success line.
        final int skipped = converter.skippedRecords();

        if (skipped > 0) {
            logger.warn("World conversion finished, but {} unreadable source record(s) were skipped. Their source "
                    + "data was left untouched and those records start fresh in the converted world.", skipped);
        } else {
            logger.info("World conversion finished successfully.");
        }
    }
}
