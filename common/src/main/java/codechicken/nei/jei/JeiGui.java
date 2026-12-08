package codechicken.nei.jei;

import codechicken.nei.NotEnoughItems;

/**
 * Turns JEI's item list and bookmark panels off, so they do not sit on top of NEI's (NEI is the GUI, JEI only supplies the
 * recipes). Where the running JEI has {@code IJeiFeatures.disableJeiGui} (JEI 30, and later 15.x and 19.x releases that
 * got it too), JEI's GUI is not built at all ({@link #disable}). For older JEI the same switch Ctrl+O flips is flipped
 * here, by name: a JEI that looks different only costs a log line. NEI's background start for an installed JEI 15.59
 * skips JEI's GUI plugin itself (InstalledJeiStarter).
 * shortcut: with a JEI that still builds its GUI, JEI's own recipe keys (R / U over an item) are not switched off;
 * rebind them in the controls if both open.
 */
final class JeiGui {

    private JeiGui() {
    }

    /**
     * In configureJei: turns JEI's own GUI off when this JEI can (its item list, bookmarks, recipe screen and their key
     * bindings). Building it cost about 6 s of the game thread in All the Mods 9 Expert, all for panels NEI hides.
     */
    static void disable(Object features) {
        try {
            features.getClass().getMethod("disableJeiGui").invoke(features);
            NotEnoughItems.LOGGER.info("NEI turned JEI's own GUI off: NEI shows the item list, bookmarks and recipes");
        } catch (NoSuchMethodException e) {
            // an older JEI: its panels are hidden once it runs
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.warn("NEI could not turn JEI's own GUI off ({}); its panels are hidden instead", e.toString());
        }
    }

    /**
     * JEI draws its config, bookmark and history buttons whenever it has a valid screen, whatever the toggle says. A
     * screen handler that reports the whole screen as the GUI leaves JEI no room for any of it, so nothing is drawn.
     * JEI's own handler for container screens is registered by its own plugin, in an order we do not control, so the
     * handler map of its screen helper is changed once JEI is running.
     */
    @SuppressWarnings("unchecked")
    static void hide(Object screenHelper) {
        hide();
        try {
            final var field = screenHelper.getClass().getDeclaredField("guiScreenHandlers");
            field.setAccessible(true);
            final java.util.Map<Class<?>, Object> handlers = (java.util.Map<Class<?>, Object>) field.get(screenHelper);
            final mezz.jei.api.gui.handlers.IScreenHandler<net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>> whole = screen ->
                    screen.width <= 0 || screen.height <= 0 ? null
                            : new WholeScreen(screen.getClass(), screen.width, screen.height);
            handlers.put(net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class, whole);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.warn("NEI could not take JEI's buttons off the screen ({}); they may show behind NEI's", e.toString());
        }
    }

    /** A GUI as big as the screen: no room beside it for JEI's panels and buttons. */
    private record WholeScreen(Class<? extends net.minecraft.client.gui.screens.Screen> screenClass, int screenWidth, int screenHeight)
            implements mezz.jei.api.gui.handlers.IGuiProperties {

        @Override
        public Class<? extends net.minecraft.client.gui.screens.Screen> getScreenClass() {
            return screenClass;
        }

        @Override
        public int getGuiLeft() {
            return 0;
        }

        @Override
        public int getGuiTop() {
            return 0;
        }

        @Override
        public int getGuiXSize() {
            return screenWidth;
        }

        @Override
        public int getGuiYSize() {
            return screenHeight;
        }

        @Override
        public int getScreenWidth() {
            return screenWidth;
        }

        @Override
        public int getScreenHeight() {
            return screenHeight;
        }
    }

    private static void hide() {
        try {
            final Class<?> internal = Class.forName("mezz.jei.common.Internal");
            final Object state = internal.getMethod("getClientToggleState").invoke(null);
            final Class<?> api = Class.forName("mezz.jei.common.config.IClientToggleState");
            try {
                api.getMethod("setOverlayEnabled", boolean.class).invoke(state, false);
            } catch (NoSuchMethodException e) {
                // older JEIs (15.59 among them) only have the toggle
                if ((Boolean) api.getMethod("isOverlayEnabled").invoke(state)) {
                    api.getMethod("toggleOverlayEnabled").invoke(state);
                }
            }
            api.getMethod("setBookmarkEnabled", boolean.class).invoke(state, false);
            NotEnoughItems.LOGGER.info("NEI turned JEI's item list and bookmark panels off");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.warn("NEI could not turn JEI's panels off ({}); press Ctrl+O to hide JEI's item list", e.toString());
        }
    }
}
