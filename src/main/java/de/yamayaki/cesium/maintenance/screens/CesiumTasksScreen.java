package de.yamayaki.cesium.maintenance.screens;

import de.yamayaki.cesium.MCHelper;
import de.yamayaki.cesium.common.CesiumText;
import de.yamayaki.cesium.maintenance.AbstractTask;
import de.yamayaki.cesium.maintenance.WorldInfo;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.layouts.SpacerElement;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Unique;

public class CesiumTasksScreen extends Screen {
    private static final Logger LOGGER = LoggerFactory.getLogger(CesiumTasksScreen.class);

    private final LevelStorageSource.LevelStorageAccess levelAccess;
    private final BooleanConsumer callback;

    @Unique private Component cesium$errorComponent;

    public CesiumTasksScreen(final LevelStorageSource.LevelStorageAccess levelAccess, final BooleanConsumer callback) {
        super(CesiumText.of("cesium.tasks.title", "Cesium 维护"));

        this.levelAccess = levelAccess;
        this.callback = callback;
    }

    // 26.4: Screen.extractRenderState no longer takes (mouseX, mouseY, partialTick) - just the extractor.
    @Override
    public void extractRenderState(GuiGraphicsExtractor guiGraphics) {
        //? <= 1.20.1 {
        /*this.renderDirtBackground(guiGraphics);
        *///?} else {
        super.extractRenderState(guiGraphics);
        //?}

        // Since 26.2 text colours are ARGB, so a plain 0xFFFFFF would be fully transparent.
        guiGraphics.centeredText(this.font, this.title, this.width / 2, 15, net.minecraft.util.CommonColors.WHITE);

        if (this.cesium$errorComponent != null) {
            // Report world-info failures in place; only logging them used to leave the click with no visible
            // effect at all. ARGB red, clipped to the window like the other single-line texts.
            final java.util.List<net.minecraft.util.FormattedCharSequence> lines =
                    this.font.split(this.cesium$errorComponent, this.width - 40);

            if (!lines.isEmpty()) {
                guiGraphics.centeredText(this.font, lines.getFirst(), this.width / 2, 30, 0xFFFF5555);
            }
        }

        //? <= 1.20.1 {
        /*super.render(guiGraphics, i, j, f);
        *///?}
    }

    @Override
    protected void init() {
        //? >= 1.20.4 {
        var layout = LinearLayout.vertical().spacing(5);
        //?} else {
        /*var layout = new LinearLayout(this.width / 2 - 100, 38, this.width, 120, LinearLayout.Orientation.VERTICAL);
        *///?}

        layout.addChild(this.taskButton(CesiumText.of("cesium.tasks.anvil_to_cesium", "Anvil → Cesium"), AbstractTask.Task.TO_CESIUM));
        layout.addChild(this.taskButton(CesiumText.of("cesium.tasks.cesium_to_anvil", "Cesium → Anvil"), AbstractTask.Task.TO_ANVIL));

        if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
            layout.addChild(this.taskButton(CesiumText.of("cesium.tasks.compact", "压缩数据库"), AbstractTask.Task.COMPACT));
        }

        layout.addChild(new SpacerElement(200, 20));

        layout.addChild(Button.builder(CommonComponents.GUI_CANCEL, (buttonx) -> this.onClose()).width(200).build());

        layout.visitWidgets(this::addRenderableWidget);

        layout.arrangeElements();

        //? >= 1.20.4 {
        net.minecraft.client.gui.layouts.FrameLayout.centerInRectangle(layout, this.getRectangle());
        //?}
    }

    @Unique
    private Button taskButton(final Component text, final AbstractTask.Task task) {
        return Button.builder(
                text,
                action -> {
                    if (this.minecraft == null) {
                        return;
                    }

                    final WorldInfo worldInfo;

                    try {
                        worldInfo = MCHelper.createWorldInfo(this.minecraft, this.levelAccess);
                    } catch (final Throwable t) {
                        // A broken level.dat (or a failed datafix) used to propagate out of the button callback
                        // into the render loop and crash the whole client. Report it on screen instead.
                        LOGGER.error("Could not load world info for the Cesium maintenance screen", t);
                        this.cesium$errorComponent = CesiumText.of("cesium.tasks.error_world_info",
                                "加载世界信息失败：%s", t.getClass().getSimpleName());
                        return;
                    }

                    CesiumWorkScreen workScreen = null;

                    try {
                        // The constructor starts the task worker. If showing the screen then fails, the task must
                        // be cancelled instead of running invisibly in the background while the error line claims
                        // it did not start.
                        workScreen = new CesiumWorkScreen(task, worldInfo, this.callback);
                        this.minecraft.setScreenAndShow(workScreen);
                    } catch (final Throwable t) {
                        if (workScreen != null) {
                            workScreen.cesium$abortIfRunning();
                        }

                        // The task constructor registers it with the maintenance guard, which refuses a second
                        // task on the same world (or a task while the world is still open). Letting that escape
                        // the button callback would crash the client instead of explaining the refusal.
                        LOGGER.error("Could not start the Cesium maintenance task", t);
                        this.cesium$errorComponent = CesiumText.of("cesium.tasks.error_start",
                                "无法启动任务：%s", t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                    }
                }
        ).width(200).build();
    }

    @Override
    public void onClose() {
        this.callback.accept(false);
    }
}