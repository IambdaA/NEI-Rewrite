package codechicken.nei.client;

import codechicken.nei.NotEnoughItems;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

/**
 * The ghost targets of other mods' screens: the filter and recipe slots that take an item without moving it (JEI's ghost
 * ingredient handlers). A dragged stack ({@link ItemDrag}) goes to the target under the mouse first, as in NEI. The JEI
 * bridge ({@code jei.GhostDrops}) sets the handler while JEI runs; without JEI there is none and nothing takes the stack.
 */
public final class GhostTargets {

    /** Gives a dragged stack to the ghost target under the point; true if one took it. */
    public interface Handler {

        boolean drop(Screen screen, double mx, double my, ItemStack stack);
    }

    private static final Handler NONE = (screen, mx, my, stack) -> false;

    private static volatile Handler handler = NONE;
    private static boolean warned;

    private GhostTargets() {}

    /** Set when JEI's runtime is available. */
    public static void setHandler(Handler source) {
        handler = source;
    }

    public static void clearHandler() {
        handler = NONE;
    }

    /** True if a ghost target under the point took the stack. */
    static boolean drop(Screen screen, double mx, double my, ItemStack stack) {
        try {
            return handler.drop(screen, mx, my, stack);
        } catch (RuntimeException | LinkageError e) {
            // a faulty handler of some mod must not break the drag
            if (!warned) {
                warned = true;
                NotEnoughItems.LOGGER.warn("NEI could not give a dragged stack to a ghost target: {}", e.toString());
            }
            return false;
        }
    }
}
