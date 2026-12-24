package codechicken.nei.api;

import java.util.Objects;

import net.minecraft.world.item.ItemStack;

/**
 * What the mouse is over in NEI's screens, as {@link API#getHovered()} returns it. A snapshot: the stack is a copy, so
 * keep it as long as you like.
 *
 * @param stack the item under the mouse, never null; empty when {@code where} is {@link Where#NONE}
 * @param where which of NEI's parts shows it
 */
public record Hovered(ItemStack stack, Where where) {

    /** Nothing of NEI's under the mouse. The container's own slots are not NEI's and count as this too. */
    public static final Hovered NONE = new Hovered(ItemStack.EMPTY, Where.NONE);

    /** The part of NEI that shows the item. */
    public enum Where {
        NONE, ITEM_PANEL, BOOKMARKS, HISTORY, CRAFTABLES, RECIPE_WINDOW, CRAFTING_TREE
    }

    public Hovered {
        Objects.requireNonNull(where, "where");
        stack = stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    public boolean isEmpty() {
        return stack.isEmpty();
    }

    /** Same part of NEI and same item with the same data (the count is ignored). */
    public boolean sameAs(Hovered other) {
        if (other == null || where != other.where) return false;
        if (stack.isEmpty() || other.stack.isEmpty()) return stack.isEmpty() == other.stack.isEmpty();
        return ItemStack.isSameItemSameComponents(stack, other.stack);
    }
}
