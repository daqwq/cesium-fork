package de.yamayaki.cesium.accessor;

import net.minecraft.util.worldupdate.UpgradeProgress;

/**
 * Exposes the parts of {@code RegionStorageUpgrader} that Cesium's {@code @Redirect} on
 * {@code getFilesToProcess} has to replace.
 * <p>
 * Replacing that method drops vanilla's own progress accounting, and {@code upgrade()} divides by
 * {@code getTotalFileFixStats().totalOperations()} - a zero divisor turns the whole progress display into
 * NaN. The redirect therefore has to restore the two counters vanilla would have added, and to do that it
 * needs the (private) {@code upgradeProgress} handle.
 */
public interface UpgraderAccess {
    UpgradeProgress cesium$upgradeProgress();

    boolean cesium$recreateRegionFiles();

    /**
     * Closes this upgrader (draining its storage and closing its database) when a sibling dimension in the same
     * upgrade run failed before or during upgrade. Implemented by the RegionStorageUpgrader mixin.
     */
    void cesium$closeForFailure() throws Exception;
}