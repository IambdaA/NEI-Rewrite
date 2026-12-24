package codechicken.nei.api;

import java.util.List;

import net.minecraft.world.item.ItemStack;

/**
 * One group of bookmarks on one page, as {@link API#getBookmarkGroups()} reads it. Read-only: every list and stack is a copy.
 * Bookmarks that belong to no group form the group with id 0.
 *
 * @param page          the bookmark page, counted from 0
 * @param id            the group's number on its page; 0 for the bookmarks outside any group
 * @param name          reserved: NEI's bookmark groups have no names yet, so this is always ""
 * @param craftingChain whether the group is a crafting chain (its recipes are worked out together)
 * @param todoList      whether the group is shown as a todo list
 * @param items         the bookmarks in the order the panel keeps them; items of mods that are not installed are left out
 * @param steps         for a crafting chain, how many times each of its recipes runs; empty for other groups
 * @param collapsed     for a crafting chain, the recipes the player folded into one row; empty for other groups
 */
public record BookmarkGroup(int page, int id, String name, boolean craftingChain, boolean todoList, List<Item> items,
        List<Step> steps, List<RecipeId> collapsed) {

    /** A group with nothing folded. */
    public BookmarkGroup(int page, int id, String name, boolean craftingChain, boolean todoList, List<Item> items, List<Step> steps) {
        this(page, id, name, craftingChain, todoList, items, steps, List.of());
    }

    /** What a bookmark is: a plain item, a result of a bookmarked recipe, or an ingredient of one. */
    public enum Role {
        PLAIN, RESULT, INGREDIENT
    }

    /**
     * One bookmark.
     *
     * @param stack  the item, with its own data when the bookmark kept some
     * @param amount the amount shown on the bookmark
     * @param role   plain item, recipe result or recipe ingredient
     * @param recipe the recipe this bookmark remembers, or null for a plain item
     * @param factor       how many one run of the recipe makes or uses; 1 for a plain item
     * @param chanced      for a result: it drops only sometimes, so the chain never counts on it (the chance itself is in
     *                     {@link RecipeInfo#outputFacts()})
     * @param consumed     for an ingredient: false when a craft does not use it up
     * @param alternatives every item the ingredient's slot accepts, {@code stack}'s own included; only {@code stack} when it
     *                     takes nothing else
     */
    public record Item(ItemStack stack, long amount, Role role, RecipeId recipe, long factor, boolean chanced, boolean consumed,
            List<ItemStack> alternatives) {

        /** A bookmark with nothing more known about it. */
        public Item(ItemStack stack, long amount, Role role, RecipeId recipe) {
            this(stack, amount, role, recipe, 1, false, true, List.of(stack));
        }
    }

    /**
     * One recipe of a crafting chain.
     *
     * @param recipe the recipe
     * @param runs   how many times the chain makes it, as NEI worked it out
     */
    public record Step(RecipeId recipe, long runs) {}
}
