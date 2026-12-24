package codechicken.nei.api;

import java.util.List;

import net.minecraft.world.item.ItemStack;

/**
 * What NEI's crafting chain math says about a group of bookmarks when some items are already there
 * ({@link API#solveChain}). Every list and stack is a copy.
 *
 * @param steps      the recipes that still have to run, in crafting order: a recipe comes after the ones that make what it uses
 * @param missing    the ingredients still to get: no recipe of the group makes them and the stock does not cover them
 * @param usedStock  what the chain takes from the given stock and from the group's plain bookmarks
 * @param outputs    what the chain makes
 * @param remainders what its other recipes make beyond what the chain uses
 */
public record ChainPlan(List<BookmarkGroup.Step> steps, List<Amount> missing, List<Amount> usedStock, List<Amount> outputs,
        List<Amount> remainders) {

    /**
     * An item and how many of it, in millibuckets for a fluid. The stack's own count means nothing.
     */
    public record Amount(ItemStack stack, long amount) {}
}
