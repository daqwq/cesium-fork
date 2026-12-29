package de.yamayaki.cesium.mixin.core.upgrader;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import de.yamayaki.cesium.common.UpgradeFailureState;
import net.minecraft.util.worldupdate.WorldUpgrader;
import org.spongepowered.asm.mixin.Mixin;

/** Covers failures outside the three region-storage loops (for example SavedDataStorage.saveAndJoin). */
@Mixin(WorldUpgrader.class)
public abstract class MixinWorldUpgraderWork {
    @WrapMethod(method = "work")
    private void cesium$reportWorkFailure(final Operation<Void> original) {
        try {
            original.call();
        } catch (final Throwable failure) {
            // Vanilla's uncaught-exception handler marks only its own UpgradeProgress. The CLI must see the same
            // failure or Main.forceUpgrade returns after isFinished() and boots a partially upgraded world.
            UpgradeFailureState.markFailed();

            if (failure instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }

            if (failure instanceof Error error) {
                throw error;
            }

            throw new RuntimeException(failure);
        }
    }
}
