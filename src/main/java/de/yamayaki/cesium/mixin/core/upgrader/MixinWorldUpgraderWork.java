package de.yamayaki.cesium.mixin.core.upgrader;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import de.yamayaki.cesium.common.Throwables;
import de.yamayaki.cesium.common.UpgradeFailureState;
import de.yamayaki.cesium.common.UpgraderLifecycle;
import net.minecraft.util.worldupdate.WorldUpgrader;
import org.spongepowered.asm.mixin.Mixin;

/** Covers failures outside the three region-storage loops (for example SavedDataStorage.saveAndJoin). */
@Mixin(WorldUpgrader.class)
public abstract class MixinWorldUpgraderWork {
    @WrapMethod(method = "work")
    private void cesium$reportWorkFailure(final Operation<Void> original) {
        Throwable failure = null;

        try {
            original.call();
        } catch (final Throwable f) {
            // Vanilla's uncaught-exception handler marks only its own UpgradeProgress. The CLI must see the same
            // failure or Main.forceUpgrade returns after isFinished() and boots a partially upgraded world.
            failure = f;
            UpgradeFailureState.markFailed();
        }

        // upgradeLevels initializes every dimension's RegionStorageUpgrader up front and only calls upgrade() on
        // the list afterwards. If a later init, a builder step or one upgrade throws, vanilla never closes the
        // other already-initialized upgraders; close them here (same World Upgrader thread as init/upgrade) so no
        // LMDB environment or IOWorker stays mapped/locked after a failed run.
        final Throwable cleanupFailure = UpgraderLifecycle.closeAll();

        if (failure != null) {
            if (cleanupFailure != null) {
                Throwables.addSuppressedQuietly(failure, cleanupFailure);
            }

            if (failure instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }

            if (failure instanceof Error error) {
                throw error;
            }

            throw new RuntimeException(failure);
        }

        if (cleanupFailure != null) {
            UpgradeFailureState.markFailed();

            if (cleanupFailure instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }

            if (cleanupFailure instanceof Error error) {
                throw error;
            }

            throw new RuntimeException(cleanupFailure);
        }
    }
}
