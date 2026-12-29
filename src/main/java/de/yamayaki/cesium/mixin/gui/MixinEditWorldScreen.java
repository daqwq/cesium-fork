package de.yamayaki.cesium.mixin.gui;

import de.yamayaki.cesium.common.CesiumText;
import de.yamayaki.cesium.maintenance.screens.CesiumTasksScreen;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.EditWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EditWorldScreen.class)
public abstract class MixinEditWorldScreen extends Screen {
    @Shadow @Final private LevelStorageSource.LevelStorageAccess levelAccess;
    @Shadow @Final private BooleanConsumer callback;
    //? >= 1.20.4 {
    @Shadow @Final private net.minecraft.client.gui.layouts.LinearLayout layout;
    //?}

    @Unique private Button cesium$maintenanceButton;

    protected MixinEditWorldScreen(Component component) {
        super(component);
    }

    //? >= 1.20.4 {
    /**
     * Adds the "Cesium Maintenance" button once the vanilla screen finished laying itself out.
     * <p>
     * The button is <b>not</b> added to {@code this.layout}: the vanilla constructor already called
     * {@code layout.visitWidgets(this::addRenderableWidget)} and {@code init()} only re-arranges the existing
     * children, so a child appended afterwards would never be registered (invisible / not clickable) and would
     * only make the layout taller. Instead the button is registered as a stand-alone widget and positioned in the
     * empty spacer area right above the Save/Cancel row.
     * <p>
     * The injection sits on {@code repositionElements} rather than {@code init}: {@code Screen.resize} only calls
     * {@code repositionElements}, and {@code EditWorldScreen} overrides it without rebuilding the widget list, so
     * an {@code init}-only hook would leave the button at its old coordinates after the window is resized (making
     * it drift out of the screen or overlap the Save/Cancel row). {@code init()} itself calls
     * {@code repositionElements()}, so this hook also covers the initial layout; the widget is created exactly once
     * and only repositioned on later calls.
     */
    @Inject(method = "repositionElements", at = @At("TAIL"))
    public void cesium$positionMaintenanceButton(CallbackInfo ci) {
        if (this.cesium$maintenanceButton == null) {
            this.cesium$maintenanceButton = Button.builder(CesiumText.of("cesium.button.maintenance", "Cesium 维护"), buttonx -> {
                if (this.minecraft != null) {
                    this.minecraft.setScreenAndShow(new CesiumTasksScreen(this.levelAccess, this.callback));
                }
            }).width(200).build();
        }

        // R46G-04: a future vanilla version (or another mod) that clears/rebuilds the widget list between two
        // reposition calls would detach the cached button for good - it would silently vanish from the screen.
        // Re-register it whenever it is not one of the screen's children any more. The normal path (already a
        // child) only does one list lookup.
        if (!this.children().contains(this.cesium$maintenanceButton)) {
            this.addRenderableWidget(this.cesium$maintenanceButton);
        }

        // Find the lowest row of the vanilla layout (Save / Cancel) to keep the free space above it intact.
        final int[] lowestRow = {Integer.MIN_VALUE};
        this.layout.visitChildren(element -> lowestRow[0] = Math.max(lowestRow[0], element.getY()));

        final int y = (lowestRow[0] == Integer.MIN_VALUE)
                ? (this.height / 4 + 96 + 25)
                : (lowestRow[0] - 25);

        // Clamp so the button can never be pushed off a (very) small window.
        final int clampedY = Math.max(0, Math.min(y, this.height - 20));

        this.cesium$maintenanceButton.setPosition(this.layout.getX(), clampedY);
    }
    //?} else {
    /*// Half the width of the optimize world button ...
    @org.spongepowered.asm.mixin.injection.ModifyArg(
            method = "init",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/Button$Builder;bounds(IIII)Lnet/minecraft/client/gui/components/Button$Builder;",
                    shift = At.Shift.BY,
                    ordinal = 5
            ),
            index = 2
    )
    private int injected(int x) {
        return x / 2;
    }

    // ... and add our own button next to it.
    @Inject(method = "init", at = @At("RETURN"))
    public void reInit(CallbackInfo ci) {
        this.addRenderableWidget(Button.builder(CesiumText.of("cesium.button.maintenance", "Cesium 维护"), buttonx -> {
            assert this.minecraft != null;
            this.minecraft.setScreenAndShow(new CesiumTasksScreen(this.levelAccess, this.callback));
        }).bounds(this.width / 2, this.height / 4 + 96 + 5, 100, 20).build());
    }
    *///?}
}
