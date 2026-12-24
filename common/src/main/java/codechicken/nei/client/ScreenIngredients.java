package codechicken.nei.client;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

/**
 * NEI's {@code IContainerObjectHandler.getStackUnderMouse}: the item or fluid a screen of another mod shows under the mouse
 * without a container slot. Mods tell JEI ({@code getClickableIngredientUnderMouse}); the JEI plugin reads it through
 * {@link #setProvider}. NEI's recipe, usage and bookmark keys take it when nothing else is under the mouse.
 */
public final class ScreenIngredients {

    private ScreenIngredients() {}

    /** Finds what the screen shows at this point (screen coordinates): its display stack, or empty. */
    public interface Provider {
        ItemStack at(Screen screen, double mouseX, double mouseY);
    }

    private static final Provider NONE = (screen, mx, my) -> ItemStack.EMPTY;
    private static volatile Provider provider = NONE;
    private static boolean warned;

    public static void setProvider(Provider source) {
        provider = source;
    }

    public static void clearProvider() {
        provider = NONE;
    }

    /** The screen's own ingredient at this point, or empty. A faulty handler of some mod counts as nothing there. */
    static ItemStack at(Screen screen, double mx, double my) {
        try {
            final ItemStack stack = provider.at(screen, mx, my);
            return stack == null ? ItemStack.EMPTY : stack;
        } catch (RuntimeException | LinkageError e) {
            if (!warned) {
                warned = true;
                codechicken.nei.NotEnoughItems.LOGGER.warn("NEI could not read the ingredients other mods' screens show: {}", e.toString());
            }
            return ItemStack.EMPTY;
        }
    }
}
