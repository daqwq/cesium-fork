package de.yamayaki.cesium.mixin.gui;

import com.llamalad7.mixinextras.sugar.Local;
import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.common.CesiumText;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.debug.DebugGroupContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.lmdbjava.Stat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Adds the Cesium LMDB statistics to the top of the left F3 debug column.
 * <p>
 * Since 26.4 the debug screen is entry/group based: {@code DebugScreenOverlay.extractRenderState} creates two
 * priority {@code DebugGroupContents} ({@code leftPriority} / {@code rightPriority}), lets every enabled
 * {@code DebugScreenEntry} add lines through a {@code DebugScreenDisplayer}, and then draws the (non-empty)
 * left priority contents at the very top of the left column before any other group. We inject right before the
 * overlay checks {@code DebugScreenEntryList.isOverlayVisible()} (after the entry loop, still inside
 * {@code extractRenderState}) and prepend the Cesium lines to {@code leftPriority.lines()}. The old
 * {@code extractLines} method that 26.2/26.3 hooked no longer exists in 26.4.
 */
@Mixin(DebugScreenOverlay.class)
public class MixinDebugScreenOverlay {
    @Inject(
            method = "extractRenderState",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntryList;isOverlayVisible()Z"
            )
    )
    private void cesium$addDebugInfo(final GuiGraphicsExtractor extractor, final CallbackInfo ci,
                                     final @Local(ordinal = 0) DebugGroupContents leftPriority) {
        if (!CesiumMod.config().showDebugInfo()) {
            return;
        }

        final Minecraft minecraft = Minecraft.getInstance();
        final MinecraftServer minecraftServer = minecraft.getSingleplayerServer();

        if (minecraftServer == null || minecraft.level == null) {
            return;
        }

        final ResourceKey<Level> playerLevel = minecraft.level.dimension();
        final ServerLevel serverLevel = minecraftServer.getLevel(playerLevel);

        if (serverLevel == null) {
            return;
        }

        final LMDBInstance database = ((DatabaseSource) serverLevel).cesium$getStorage();

        if (database == null) {
            return;
        }

        // The F3 overlay runs on the render thread while the world may be closing (leaving a singleplayer
        // world, or a server stop). A plain getStats() both blocks on the read lock for the whole teardown and
        // raises AlreadyClosedException once the environment is gone - on the render thread that is a crash
        // report, not just a missing line. The non-blocking variant skips a frame instead.
        final List<Stat> stats = database.tryGetStats();

        if (stats.isEmpty()) {
            return;
        }

        // Prepend to the priority group: it is drawn first, at the top of the left column, so these 5 lines
        // never collide with the hearts / hotbar on small screens (see R49).
        final List<String> lines = leftPriority.lines();
        final String title = CesiumText.of("cesium.debug.stats", "Cesium 等级统计").getString();

        lines.add(0, "ms_entries: " + stats.stream().mapToLong(stat -> stat.entries).sum());
        lines.add(0, "ms_leaf_pages: " + stats.stream().mapToLong(stat -> stat.leafPages).sum());
        lines.add(0, "ms_branch_pages: " + stats.stream().mapToLong(stat -> stat.branchPages).sum());
        lines.add(0, "ms_depth: " + stats.stream().mapToInt(stat -> stat.depth).max().orElse(0));
        lines.add(0, title);
    }
}
