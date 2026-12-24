package codechicken.nei.api;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/**
 * Marks a mod draws on a recipe's ingredients while the mouse is on the recipe's "+", where NEI shows what the player has
 * and what is missing. Register with {@link API#addSlotMarks}. Called on the client thread, every frame, once for each
 * input slot, unless the player set "Item Overlay on ?-Hover" to Off.
 */
@FunctionalInterface
public interface SlotMarks {

    /** How the player wants the marks: the "Item Overlay on ?-Hover" option. */
    enum Style {
        /** A small icon in the slot. */
        ICON,
        /** The whole slot colored. */
        BACKGROUND
    }

    /**
     * An input slot of the recipe under the mouse.
     *
     * @param recipe      the recipe
     * @param input       which input it is, an index into {@link RecipeInfo#inputs()}
     * @param stack       what the slot shows now; don't change it. A fluid is the item NEI shows it with
     * @param x           left edge of the 16 x 16 item on the screen; in a larger slot, of its bottom right 16 x 16
     * @param y           top edge of the same square
     * @param style       icon or background
     * @param iconX       where NEI puts its own 8 x 8 icon, in the corner the player chose
     * @param iconY       the top edge of that icon
     * @param showPresent whether the player also wants marks on ingredients that are there, not only on missing ones
     */
    record Slot(RecipeInfo recipe, int input, ItemStack stack, int x, int y, Style style, int iconX, int iconY, boolean showPresent) {}

    /**
     * Draws this mod's mark on a slot, over its item.
     *
     * @return true when it drew one: NEI then leaves out its own mark there and asks no other mod
     */
    boolean draw(GuiGraphicsExtractor g, Slot slot);
}
