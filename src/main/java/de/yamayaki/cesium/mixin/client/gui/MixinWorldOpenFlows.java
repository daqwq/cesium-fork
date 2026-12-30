package de.yamayaki.cesium.mixin.client.gui;

import de.yamayaki.cesium.CesiumMod;
import de.yamayaki.cesium.common.CesiumText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The integrated server builds its levels on its own thread. When the server-side open guard refuses an
 * unconverted Anvil world (or a compression-format mismatch), that refusal used to land on the server thread
 * after {@code doWorldLoad} had returned - vanilla turns a server-thread failure into a crash report and takes
 * the whole client down, where a dedicated server only logs it.
 * <p>
 * This mixin runs the same refusal *before* any server thread exists, on the client thread at the very front
 * of the open flow, and cancels it in favour of a recoverable {@link AlertScreen}: the session lock is
 * released, the user reads why the world can not open, and Back returns to the world list - from where the
 * documented remedy (a maintenance conversion) is one click away.
 */
@Mixin(WorldOpenFlows.class)
public abstract class MixinWorldOpenFlows {
    @Inject(
            method = "openWorldLoadLevelData",
            at = @At("HEAD"),
            cancellable = true
    )
    private void cesium$refuseUnconvertedWorld(
            final LevelStorageSource.LevelStorageAccess levelAccess,
            final Runnable onExit,
            final CallbackInfo ci
    ) {
        final Component refusal = CesiumMod.clientRefusalComponent(levelAccess);

        if (refusal == null) {
            return;
        }

        // The access already holds the world's session lock; releasing it lets the user run the documented
        // remedy (a maintenance conversion) without closing the game first.
        levelAccess.safeClose();

        final Minecraft minecraft = Minecraft.getInstance();
        // Vanilla's own error paths call onExit after safeClose (it restores the exact screen the open flow was
        // started from, with its list state and parent screen). Constructing a fresh parentless SelectWorldScreen
        // instead discarded the caller's screen and turned ESC from the world list into a trip to the title screen.
        final Runnable exit = onExit != null
                ? onExit
                : () -> minecraft.setScreenAndShow(new SelectWorldScreen(null));
        minecraft.setScreenAndShow(new AlertScreen(
                exit,
                CesiumText.of("cesium.refusal.title", "Cesium 无法打开此世界"),
                refusal));

        ci.cancel();
    }
}
