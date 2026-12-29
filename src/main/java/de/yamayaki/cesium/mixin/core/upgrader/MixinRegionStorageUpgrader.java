package de.yamayaki.cesium.mixin.core.upgrader;

import de.yamayaki.cesium.accessor.UpgraderAccess;
import net.minecraft.util.worldupdate.RegionStorageUpgrader;
import net.minecraft.util.worldupdate.UpgradeProgress;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Gives {@link MixinWorldUpgrader} access to the two {@code RegionStorageUpgrader} members its
 * {@code @Redirect} has to replace: the progress handle (so vanilla's per-file counters can be restored after
 * the redirect dropped them) and the {@code recreateRegionFiles} flag (so the no-op case can be reported
 * instead of silently discarding the upgrade).
 */
@Mixin(RegionStorageUpgrader.class)
public abstract class MixinRegionStorageUpgrader implements UpgraderAccess {
    @Shadow @Final private UpgradeProgress upgradeProgress;

    @Shadow @Final private boolean recreateRegionFiles;

    @Override
    public UpgradeProgress cesium$upgradeProgress() {
        return this.upgradeProgress;
    }

    @Override
    public boolean cesium$recreateRegionFiles() {
        return this.recreateRegionFiles;
    }
}