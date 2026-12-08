package codechicken.nei.client;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/**
 * NEI's recipe transfer rects ({@code TemplateRecipeHandler.RecipeTransferRect}): areas of a container screen, such as a
 * machine's progress arrow, that show the machine's recipes when clicked (or when the recipe key is pressed over them), and
 * say so in a tooltip. Mods register them with JEI as recipe click areas; the JEI plugin reads them through
 * {@link #setProvider}.
 */
public final class ClickAreas {

    private ClickAreas() {}

    /** One area under the mouse: where it is (screen coordinates) and what clicking it does. */
    public record Area(int x, int y, int w, int h, Runnable click) {}

    /** Finds the area under the mouse on a container screen, or returns null. */
    public interface Provider {
        Area at(AbstractContainerScreen<?> screen, double mouseX, double mouseY);
    }

    private static volatile Provider provider = (screen, mx, my) -> null;
    private static boolean warned;

    /** Source of the click areas that mods register with JEI; set when JEI's runtime is available. */
    public static void setProvider(Provider source) {
        provider = source;
    }

    public static void clearProvider() {
        provider = (screen, mx, my) -> null;
    }

    /** The container's left edge on screen: JEI's click areas are relative to it (1.20.1 keeps {@code leftPos} protected). */
    public static int originX(AbstractContainerScreen<?> screen) {
        return Frame.left(screen);
    }

    /** The container's top edge on screen (see {@link #originX}). */
    public static int originY(AbstractContainerScreen<?> screen) {
        return Frame.top(screen);
    }

    /** The area under the mouse, or null. A faulty handler of some mod counts as no area. */
    static Area at(AbstractContainerScreen<?> screen, double mx, double my) {
        try {
            return provider.at(screen, mx, my);
        } catch (RuntimeException | LinkageError e) {
            if (!warned) {
                warned = true;
                codechicken.nei.NotEnoughItems.LOGGER.warn("NEI could not read the recipe click areas of other mods: {}",
                        e.toString());
            }
            return null;
        }
    }

    /** Clicks the area under the mouse (NEI: left click or the recipe key shows the recipes). Returns true if there was one. */
    static boolean click(AbstractContainerScreen<?> screen, double mx, double my) {
        final Area area = at(screen, mx, my);
        if (area == null) return false;
        try {
            area.click().run();
        } catch (RuntimeException | LinkageError e) {
            codechicken.nei.NotEnoughItems.LOGGER.warn("A recipe click area failed: {}", e.toString());
        }
        return true;
    }
}
