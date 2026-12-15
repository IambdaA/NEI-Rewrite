package codechicken.nei.unittest;

import java.util.List;
import java.util.Map;
import java.util.Set;

import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.PullMath;

/** What to take out of a container for a bookmark group. */
final class PullMathTest {

    private PullMathTest() {}

    static void run(Check c) {
        noRecipes(c);
        chainTakesFromStorage(c);
        inventoryIsUsedFirst(c);
        inventoryCoversChain(c);
    }

    private static void noRecipes(Check c) {
        final List<BookmarkGrid.Item> items = List.of(
                new BookmarkGrid.Item("minecraft:iron_ingot", 10, 1),
                new BookmarkGrid.Item("minecraft:gold_ingot", 4, 1));

        c.eq("no recipes: the missing amount of each item",
                Map.of("minecraft:iron_ingot", 7L, "minecraft:gold_ingot", 4L),
                PullMath.compute(items, Set.of(), Map.of("minecraft:iron_ingot", 3L), Map.of()));
        c.eq("no recipes: an item the inventory has enough of is not pulled",
                Map.of("minecraft:iron_ingot", 10L),
                PullMath.compute(items, Set.of(), Map.of("minecraft:gold_ingot", 10L), Map.of()));
        c.eq("no recipes: storage is not counted", Map.of("minecraft:iron_ingot", 10L, "minecraft:gold_ingot", 4L),
                PullMath.compute(items, Set.of(), Map.of(), Map.of("minecraft:iron_ingot", 5L)));
    }

    /** chest (1) <- 4 planks <- 1 log. The chest needs 4 planks and the container has 10: 4 are pulled. */
    private static void chainTakesFromStorage(Check c) {
        final List<BookmarkGrid.Item> chain = chainItems();
        c.eq("chain: the planks the chain uses are pulled",
                Map.of("minecraft:oak_planks", 4L),
                PullMath.compute(chain, Set.of(), Map.of(), Map.of("minecraft:oak_planks", 10L)));
    }

    /** The inventory has 3 planks and the container 10: the chain takes the 3 first and 1 from the container. */
    private static void inventoryIsUsedFirst(Check c) {
        c.eq("inventory first: only what the inventory does not cover is pulled",
                Map.of("minecraft:oak_planks", 1L),
                PullMath.compute(chainItems(), Set.of(), Map.of("minecraft:oak_planks", 3L),
                        Map.of("minecraft:oak_planks", 10L)));
    }

    /** The inventory has 4 planks: the chain needs nothing from the container. */
    private static void inventoryCoversChain(Check c) {
        c.eq("inventory covers: nothing pulled", Map.of(),
                PullMath.compute(chainItems(), Set.of(), Map.of("minecraft:oak_planks", 4L),
                        Map.of("minecraft:oak_planks", 10L)));
    }

    private static List<BookmarkGrid.Item> chainItems() {
        final BookmarkGrid.Item chest = new BookmarkGrid.Item("minecraft:chest", 1, 1);
        chest.type = 1;
        chest.recipeId = "r_chest";
        final BookmarkGrid.Item planksIn = new BookmarkGrid.Item("minecraft:oak_planks", 4, 1);
        planksIn.type = 2;
        planksIn.recipeId = "r_chest";
        planksIn.factor = 4;
        final BookmarkGrid.Item planksOut = new BookmarkGrid.Item("minecraft:oak_planks", 4, 1);
        planksOut.type = 1;
        planksOut.recipeId = "r_planks";
        planksOut.factor = 4;
        final BookmarkGrid.Item logIn = new BookmarkGrid.Item("minecraft:oak_log", 1, 1);
        logIn.type = 2;
        logIn.recipeId = "r_planks";
        return List.of(chest, planksIn, planksOut, logIn);
    }
}
