package codechicken.nei.client;

import java.util.function.Function;

import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Where everything sits on a recipe NEI draws itself (crafting, furnaces, stonecutter, smithing), for the recipe window, the
 * recipe tooltip and {@code API.createRecipeDrawing}. Measured from the top left of GTNH's 166 x 65 recipe
 * ({@code ShapedRecipeHandler}, {@code FurnaceRecipeHandler} and the part of the vanilla screen their
 * {@code drawBackground} shows).
 */
final class RecipeGrid {

    static final int WIDTH = 166;
    static final int HEIGHT = 65;
    /** Center row of the arrow. */
    private static final int ARROW_Y = 31;

    private RecipeGrid() {}

    /** Only the furnace types have a line of text (time and experience). */
    private static boolean cooking(RecipeView view) {
        return !view.info().isEmpty();
    }

    /** NEI's cells for a shapeless recipe's ingredients (ShapelessRecipeHandler.stackorder), as {column, row}. */
    static final int[][] SHAPELESS_ORDER = { { 0, 0 }, { 1, 0 }, { 0, 1 }, { 1, 1 }, { 0, 2 }, { 1, 2 }, { 2, 0 }, { 2, 1 }, { 2, 2 } };

    /**
     * The place in {@link #SHAPELESS_ORDER} of a shapeless recipe's ingredient, or -1. Only the drawn cell moves: the slot
     * keeps its own column and row, which saved bookmarks are keyed by.
     */
    private static int shapeless(RecipeView view, SlotView slot) {
        if (view.crafting() != RecipeView.Crafting.SHAPELESS || slot.output()) return -1;
        final int i = slot.gy() * 3 + slot.gx();
        return i >= 0 && i < SHAPELESS_ORDER.length ? i : -1;
    }

    /** Left edge of a slot's 18 x 18 frame; the item is 1 px further in. */
    static int slotX(RecipeView view, SlotView slot) {
        final int shift = !cooking(view) ? 0 : slot.output() ? -8 : 8;
        final int i = shapeless(view, slot);
        final int gx = i < 0 ? slot.gx() : SHAPELESS_ORDER[i][0];
        return (slot.output() ? 118 + (gx - 5) * 18 : 24 + gx * 18) + shift;
    }

    static int slotY(RecipeView view, SlotView slot) {
        final int i = shapeless(view, slot);
        return 5 + (i < 0 ? slot.gy() : SHAPELESS_ORDER[i][1]) * 18;
    }

    /** The empty crafting grid (NEI shows all nine slots), the arrow, and a furnace's flame and text. {@code cook} is 0-1. */
    static void drawBase(GuiGraphicsExtractor g, Font font, RecipeView view, int x, int y, float cook) {
        if (view.crafting() != RecipeView.Crafting.NONE) {
            for (int c = 0; c < 9; c++) Draw.slot(g, x + 24 + c % 3 * 18, y + 5 + c / 3 * 18, 18);
        }
        if (!cooking(view)) {
            Draw.arrow(g, x + 85, y + ARROW_Y);
            return;
        }
        Draw.progressArrow(g, x + 75, y + ARROW_Y, cook);
        boolean fuel = false;
        for (SlotView s : view.slots()) fuel |= !s.output() && !s.indexed();
        if (fuel) Draw.flame(g, x + 51, y + 25, cook);
        g.text(font, Component.literal(view.info()), x + 75, y + 51, 0xFF404040, false);
    }

    /** A slot's frame (the result has the big one, as in NEI) and its item. */
    static void drawSlot(GuiGraphicsExtractor g, SlotView slot, ItemStack stack, int sx, int sy) {
        if (slot.output()) Draw.slot(g, sx - 4, sy - 4, 26);
        else Draw.slot(g, sx, sy, 18);
        Draw.stack(g, stack, sx + 1, sy + 1);
    }

    /** The result's count. */
    static void drawCount(GuiGraphicsExtractor g, Font font, SlotView slot, ItemStack stack, int sx, int sy) {
        if (slot.output() && stack.getCount() > 1) g.itemDecorations(font, stack, sx + 1, sy + 1);
    }

    /** The whole recipe with its top left corner at (x, y), with nothing that reacts to the mouse. */
    static void draw(GuiGraphicsExtractor g, Font font, RecipeView view, int x, int y, float cook, Function<SlotView, ItemStack> shown) {
        drawBase(g, font, view, x, y, cook);
        for (SlotView slot : view.slots()) {
            final int sx = x + slotX(view, slot);
            final int sy = y + slotY(view, slot);
            final ItemStack stack = shown.apply(slot);
            drawSlot(g, slot, stack, sx, sy);
            drawCount(g, font, slot, stack, sx, sy);
        }
    }
}
