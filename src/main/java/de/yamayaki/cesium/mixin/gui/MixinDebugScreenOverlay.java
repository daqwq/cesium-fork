package de.yamayaki.cesium.mixin.gui;

import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.accessor.DatabaseSource;
import de.yamayaki.cesium.common.lmdb.LMDBInstance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import de.yamayaki.cesium.common.CesiumText;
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
 * Appends the Cesium LMDB statistics to the left column of the F3 debug screen.
 * <p>
 * Since 1.21.9 the debug screen no longer builds a single system information list; {@code extractLines} is invoked
 * once per column instead ({@code true} = left column, {@code false} = right column), so the lines are appended to
 * the left column at the head of that method.
 */
@Mixin(DebugScreenOverlay.class)
public class MixinDebugScreenOverlay {
    /**
     * Since 26.3 the debug screen passes the GUI width into {@code extractLines}: the signature is now
     * {@code (GuiGraphicsExtractor, List, boolean, int)}. We ignore the width (we prepend at the top, so
     * horizontal placement is irrelevant) and keep the rest of the behaviour identical to 26.2.
     */
    @Inject(method = "extractLines", at = @At("HEAD"))
    private void cesium$addDebugInfo(final GuiGraphicsExtractor extractor, final List<String> lines, final boolean leftColumn, final int guiWidth, final CallbackInfo ci) {
        if (!leftColumn || !CesiumMod.config().showDebugInfo()) {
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

        // Prepend at the TOP of the left column (no leading blank line) instead of appending at the end:
        // on a 426x240 logical screen (GUI scale 3) the vanilla left column already reaches y~190, so
        // appending pushed these 5 lines to y=200..245 where they drew on top of the hearts / hotbar and
        // off the bottom edge (observed on the real client in R49). At the top they occupy y=2..38.
        final String title = CesiumText.of("cesium.debug.stats", "Cesium 等级统计").getString();

        lines.add(0, "ms_entries: " + stats.stream().mapToLong(stat -> stat.entries).sum());
        lines.add(0, "ms_leaf_pages: " + stats.stream().mapToLong(stat -> stat.leafPages).sum());
        lines.add(0, "ms_branch_pages: " + stats.stream().mapToLong(stat -> stat.branchPages).sum());
        lines.add(0, "ms_depth: " + stats.stream().mapToInt(stat -> stat.depth).max().orElse(0));
        lines.add(0, title);
    }
}
