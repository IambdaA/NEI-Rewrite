package codechicken.nei.client;

import java.util.List;

import codechicken.nei.item.IngredientCarrier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Draws and describes {@link IngredientCarrier} stacks through the renderer JEI has for the ingredient's type. The JEI bridge
 * installs it; without it (no JEI, or the type unknown) the carrier is drawn as its glass bottle.
 */
public final class CarrierRenderer {

    /** What JEI's renderer does for an ingredient id; both methods answer false / null when they cannot. */
    public interface Impl {

        boolean draw(GuiGraphicsExtractor g, String ingredientId, int x, int y);

        List<Component> tooltip(String ingredientId, long millibuckets);
    }

    private static volatile Impl impl;

    private CarrierRenderer() {}

    public static void set(Impl i) {
        impl = i;
    }

    /** Draws a carrier where an item would be; false when it could not be drawn (the caller draws the bottle). */
    static boolean draw(GuiGraphicsExtractor g, ItemStack stack, int x, int y) {
        final Impl i = impl;
        final String id = IngredientCarrier.ingredientIdOf(stack);
        if (i == null || id == null) return false;
        try {
            return i.draw(g, id, x, y);
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** JEI's tooltip lines for the carrier, or null when JEI cannot say. */
    static List<Component> tooltip(ItemStack stack) {
        final Impl i = impl;
        final String id = IngredientCarrier.ingredientIdOf(stack);
        if (i == null || id == null) return null;
        try {
            final List<Component> lines = i.tooltip(id, Math.max(1, stack.getCount()));
            return lines == null || lines.isEmpty() ? null : lines;
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }
}
