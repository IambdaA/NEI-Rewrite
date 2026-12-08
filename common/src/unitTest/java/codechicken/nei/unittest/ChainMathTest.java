package codechicken.nei.unittest;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.ChainMath;

/**
 * The crafting chain maths on small hand-made groups. Items are built the way {@code BookmarkGrid.addRecipe} builds
 * them: a result has amount = count * multiplier and factor = count; the same for an ingredient.
 */
final class ChainMathTest {

    private ChainMathTest() {}

    static void run(Check c) {
        twoStepChain(c);
        doubledChain(c);
        leftoverPlanks(c);
        stockUsedFirst(c);
        stockCoversChain(c);
        toolStaysInGrid(c);
        toolMadeInChain(c);
        sameItemTwoRecipes(c);
        cycleTerminates(c);
        plainItemsOnly(c);
        chancedNeverProduces(c);
        chancedBookmarkAmounts(c);
        chemicalChain(c);
    }

    /** A plain group item (type 0): what the player already has. */
    static BookmarkGrid.Item plain(String id, int amount) {
        return new BookmarkGrid.Item(id, amount, 1);
    }

    /** A result of a recipe: count per run, multiplier runs. */
    static BookmarkGrid.Item made(String id, int count, int multiplier, String recipe) {
        return recipeItem(id, count, multiplier, recipe, 1);
    }

    /** An ingredient of a recipe: count per run, multiplier runs. */
    static BookmarkGrid.Item used(String id, int count, int multiplier, String recipe) {
        return recipeItem(id, count, multiplier, recipe, 2);
    }

    private static BookmarkGrid.Item recipeItem(String id, int count, int multiplier, String recipe, int type) {
        final BookmarkGrid.Item item = new BookmarkGrid.Item(id, count * multiplier, 1);
        item.type = type;
        item.recipeId = recipe;
        item.factor = count;
        return item;
    }

    /**
     * Runs {@link ChainMath#of} on another thread so a loop shows up as a failed check, not a hung build.
     *
     * @return the chain, or null when it failed or did not finish in time
     */
    static ChainMath chainWithin(Check c, String name, List<BookmarkGrid.Item> items) {
        final AtomicReference<ChainMath> result = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
        final Thread worker = new Thread(() -> {
            try {
                result.set(ChainMath.of(items));
            } catch (Throwable t) {
                error.set(t);
            }
        }, "chainmath-test");
        worker.setDaemon(true);
        worker.start();
        try {
            worker.join(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (worker.isAlive()) {
            c.failWith(name, "still running after 10 s (a loop)");
            return null;
        }
        if (error.get() != null) {
            c.failWith(name, "threw " + error.get());
            return null;
        }
        return result.get();
    }

    /** chest (1 per run) <- 4 planks <- 1 log, the planks made by r_planks. Chest multiplier 1. */
    private static void twoStepChain(Check c) {
        final BookmarkGrid.Item chest = made("chest", 1, 1, "r_chest");
        final BookmarkGrid.Item planksIn = used("planks", 4, 1, "r_chest");
        final BookmarkGrid.Item planksOut = made("planks", 4, 1, "r_planks");
        final BookmarkGrid.Item logIn = used("log", 1, 1, "r_planks");
        final ChainMath m = ChainMath.of(List.of(chest, planksIn, planksOut, logIn));

        c.eq("two-step: only the chest recipe is an output", Set.of("r_chest"), m.outputRecipes);
        c.eq("two-step: planks recipe comes before the chest", List.of("r_planks", "r_chest"), m.craftOrder());
        c.eq("two-step: planks recipe runs once", 1L, m.runs("r_planks"));
        c.eq("two-step: chest recipe runs once", 1L, m.runs("r_chest"));
        c.eq("two-step: chest total", 1L, m.calc.get(chest).amount());
        c.eq("two-step: chest still to make", 1L, m.calc.get(chest).shiftAmount);
        c.eq("two-step: planks made are all used by the chest", 0L, m.calc.get(planksOut).shiftAmount);
        c.eq("two-step: planks ingredient is supplied by the planks recipe", 0L, m.calc.get(planksIn).shiftAmount);
        c.eq("two-step: log still to gather", 1L, m.calc.get(logIn).shiftAmount);
        c.eq("two-step: player set 1 chest", 1L, m.calc.get(chest).realMultiplier);
        c.eq("two-step: planks recipe in the middle, player set 0", 0L, m.calc.get(planksOut).realMultiplier);
    }

    /**
     * Chest x2: the chest recipe's items carry the multiplier (as shiftRecipeAmount sets them), the planks recipe keeps
     * its own items at 1, so everything below doubles and the planks recipe runs twice.
     */
    private static void doubledChain(Check c) {
        final BookmarkGrid.Item chest = made("chest", 1, 2, "r_chest");
        final BookmarkGrid.Item planksIn = used("planks", 4, 2, "r_chest");
        final BookmarkGrid.Item planksOut = made("planks", 4, 1, "r_planks");
        final BookmarkGrid.Item logIn = used("log", 1, 1, "r_planks");
        final ChainMath m = ChainMath.of(List.of(chest, planksIn, planksOut, logIn));

        c.eq("doubled: output recipe is the chest only", Set.of("r_chest"), m.outputRecipes);
        c.eq("doubled: planks recipe runs twice", 2L, m.runs("r_planks"));
        c.eq("doubled: chest total is 2", 2L, m.calc.get(chest).amount());
        c.eq("doubled: log to gather is 2", 2L, m.calc.get(logIn).shiftAmount);
        c.eq("doubled: planks made are all used", 0L, m.calc.get(planksOut).shiftAmount);
        c.eq("doubled: player set 2 chests", 2L, m.calc.get(chest).realMultiplier);
    }

    /** The chest needs only 3 planks, so the planks recipe's 4 leave 1 over as a remainder. */
    private static void leftoverPlanks(Check c) {
        final BookmarkGrid.Item chest = made("chest", 1, 1, "r_chest");
        final BookmarkGrid.Item planksIn = used("planks", 3, 1, "r_chest");
        final BookmarkGrid.Item planksOut = made("planks", 4, 1, "r_planks");
        final BookmarkGrid.Item logIn = used("log", 1, 1, "r_planks");
        final ChainMath m = ChainMath.of(List.of(chest, planksIn, planksOut, logIn));

        c.eq("leftover: the planks left over", 1L, m.calc.get(planksOut).shiftAmount);
        c.eq("leftover: the planks left over are a remainder", ChainMath.Calc.REMAINDER, m.calc.get(planksOut).type);
        c.eq("leftover: planks recipe still runs once", 1L, m.runs("r_planks"));
        c.eq("leftover: log still to gather", 1L, m.calc.get(logIn).shiftAmount);
    }

    /** 2 planks in the group are used up before any planks are made: the recipe makes the other 2 and 2 are left over. */
    private static void stockUsedFirst(Check c) {
        final BookmarkGrid.Item stock = plain("planks", 2);
        final BookmarkGrid.Item chest = made("chest", 1, 1, "r_chest");
        final BookmarkGrid.Item planksIn = used("planks", 4, 1, "r_chest");
        final BookmarkGrid.Item planksOut = made("planks", 4, 1, "r_planks");
        final BookmarkGrid.Item logIn = used("log", 1, 1, "r_planks");
        final ChainMath m = ChainMath.of(List.of(stock, chest, planksIn, planksOut, logIn));

        c.eq("stock used first: stock used up", 2L, m.calc.get(stock).shiftAmount);
        c.eq("stock used first: planks recipe runs once for the rest", 1L, m.runs("r_planks"));
        c.eq("stock used first: log to gather", 1L, m.calc.get(logIn).shiftAmount);
        c.eq("stock used first: 2 planks left over", 2L, m.calc.get(planksOut).shiftAmount);
    }

    /** 10 planks in the group cover the 4 the chest needs: no planks recipe run, no log needed. */
    private static void stockCoversChain(Check c) {
        final BookmarkGrid.Item stock = plain("planks", 10);
        final BookmarkGrid.Item chest = made("chest", 1, 1, "r_chest");
        final BookmarkGrid.Item planksIn = used("planks", 4, 1, "r_chest");
        final BookmarkGrid.Item planksOut = made("planks", 4, 1, "r_planks");
        final BookmarkGrid.Item logIn = used("log", 1, 1, "r_planks");
        final ChainMath m = ChainMath.of(List.of(stock, chest, planksIn, planksOut, logIn));

        c.eq("stock covers: 4 planks used from the stock", 4L, m.calc.get(stock).shiftAmount);
        c.eq("stock covers: planks recipe does not run", 0L, m.runs("r_planks"));
        c.eq("stock covers: no log needed", 0L, m.calc.get(logIn).shiftAmount);
    }

    /**
     * Plates x4, each plate takes one use of a hammer that the chain crafts (NEI's container items): a hammer lasts 3
     * uses, so the hammer recipe runs twice, not four times; a second recipe using the same hammer adds its uses; an
     * unbreakable hammer is made once.
     */
    private static void toolMadeInChain(Check c) {
        final java.util.function.ToLongFunction<String> old = ChainMath.usesPerTool;
        try {
            ChainMath.usesPerTool = id -> id.equals("hammer") ? 3 : 0;
            final BookmarkGrid.Item plate = made("plate", 1, 4, "r_plate");
            final BookmarkGrid.Item hammerIn = used("hammer", 1, 4, "r_plate");
            final BookmarkGrid.Item ingot = used("ingot", 2, 4, "r_plate");
            final BookmarkGrid.Item hammerOut = made("hammer", 1, 1, "r_hammer");
            final BookmarkGrid.Item stick = used("stick", 2, 1, "r_hammer");
            ChainMath m = ChainMath.of(List.of(plate, hammerIn, ingot, hammerOut, stick));
            c.eq("tool in chain: 4 uses of a 3-use hammer make 2 hammers", 2L, m.runs("r_hammer"));
            c.eq("tool in chain: sticks for 2 hammers", 4L, m.calc.get(stick).shiftAmount);
            c.eq("tool in chain: plates still made 4 times", 4L, m.runs("r_plate"));

            final BookmarkGrid.Item rod = made("rod", 1, 2, "r_rod");
            final BookmarkGrid.Item hammerIn2 = used("hammer", 1, 2, "r_rod");
            m = ChainMath.of(List.of(plate, hammerIn, ingot, rod, hammerIn2, hammerOut, stick));
            c.eq("tool in chain: 4 + 2 uses share hammers (2, not 3)", 2L, m.runs("r_hammer"));

            ChainMath.usesPerTool = id -> id.equals("hammer") ? Long.MAX_VALUE : 0;
            m = ChainMath.of(List.of(plate, hammerIn, ingot, hammerOut, stick));
            c.eq("tool in chain: an unbreakable hammer is made once", 1L, m.runs("r_hammer"));
        } finally {
            ChainMath.usesPerTool = old;
        }
    }

    /** A factor 0 ingredient (a tool that stays in the grid) is never used up, so it adds nothing to the chain. */
    private static void toolStaysInGrid(Check c) {
        final BookmarkGrid.Item chest = made("chest", 1, 1, "r_chest");
        final BookmarkGrid.Item hammer = used("hammer", 0, 1, "r_chest");
        final BookmarkGrid.Item planksIn = used("planks", 4, 1, "r_chest");
        final BookmarkGrid.Item planksOut = made("planks", 4, 1, "r_planks");
        final BookmarkGrid.Item logIn = used("log", 1, 1, "r_planks");
        final ChainMath m = ChainMath.of(List.of(chest, hammer, planksIn, planksOut, logIn));

        c.eq("tool: nothing to gather for the tool", 0L, m.calc.get(hammer).shiftAmount);
        c.eq("tool: its total is 0", 0L, m.calc.get(hammer).amount());
        c.eq("tool: chest still made once", 1L, m.calc.get(chest).shiftAmount);
        c.eq("tool: log still gathered once", 1L, m.calc.get(logIn).shiftAmount);
        c.eq("tool: the tool is not in the recipes needed", Set.of("r_planks", "r_chest"),
                m.dependencies("r_chest"));
    }

    /** Two recipes make planks (4 and 2). The chest takes planks from the bigger one; the other stays an output recipe. */
    private static void sameItemTwoRecipes(Check c) {
        final BookmarkGrid.Item chest = made("chest", 1, 1, "r_chest");
        final BookmarkGrid.Item planksIn = used("planks", 4, 1, "r_chest");
        final BookmarkGrid.Item bigOut = made("planks", 4, 1, "r_big");
        final BookmarkGrid.Item bigIn = used("log", 1, 1, "r_big");
        final BookmarkGrid.Item smallOut = made("planks", 2, 1, "r_small");
        final BookmarkGrid.Item smallIn = used("log", 1, 1, "r_small");
        final ChainMath m = ChainMath.of(List.of(chest, planksIn, bigOut, bigIn, smallOut, smallIn));

        c.eq("two recipes: the bigger recipe supplies the chest", 0L, m.calc.get(planksIn).shiftAmount);
        c.eq("two recipes: the bigger recipe runs once", 1L, m.runs("r_big"));
        c.eq("two recipes: the smaller recipe is needed by nothing, so it is an output", Set.of("r_chest", "r_small"),
                m.outputRecipes);
        c.eq("two recipes: the smaller recipe runs once for its own output", 1L, m.runs("r_small"));
        c.eq("two recipes: the chest's log comes from the big recipe", 1L, m.calc.get(bigIn).shiftAmount);
    }

    /** wool <-> dye: each recipe needs the other. The chain must still finish. */
    private static void cycleTerminates(Check c) {
        final List<BookmarkGrid.Item> items = List.of(
                made("wool", 1, 1, "r_wool"), used("dye", 1, 1, "r_wool"),
                made("dye", 1, 1, "r_dye"), used("wool", 1, 1, "r_dye"),
                made("chest", 1, 1, "r_chest"), used("wool", 2, 1, "r_chest"));
        final ChainMath m = chainWithin(c, "cycle: chain finishes", items);
        if (m != null) {
            c.isTrue("cycle: the chest recipe is an output", m.outputRecipes.contains("r_chest"));
            c.isTrue("cycle: every item has a calculation", items.stream().allMatch(i -> m.calc.get(i) != null));
        }
    }

    /** Only plain items: no recipe, so each keeps its amount and is not a recipe output. */
    private static void plainItemsOnly(Check c) {
        final BookmarkGrid.Item iron = plain("iron", 5);
        final ChainMath m = ChainMath.of(List.of(iron));
        c.isTrue("plain only: no output recipe", m.outputRecipes.isEmpty());
        c.eq("plain only: amount kept", 5L, m.calc.get(iron).amount());
        c.eq("plain only: nothing to gather", 0L, m.calc.get(iron).shiftAmount);
    }

    /** A chanced result of a recipe: a flag only. It never supplies another recipe, has no amount, and leaves nothing over. */
    private static void chancedNeverProduces(Check c) {
        final BookmarkGrid.Item crushed = made("crushed", 1, 1, "r_grind");
        final BookmarkGrid.Item dustOut = made("dust", 1, 1, "r_grind");
        dustOut.chanced = true;
        dustOut.amount = 0;
        final BookmarkGrid.Item dustIn = used("dust", 2, 1, "r_chest");
        final BookmarkGrid.Item chest = made("chest", 1, 1, "r_chest");
        final List<BookmarkGrid.Item> items = List.of(crushed, dustOut, chest, dustIn);
        final ChainMath m = chainWithin(c, "chanced: chain finishes", items);
        if (m == null) return;
        c.eq("chanced: the chest recipe is an output", Set.of("r_chest", "r_grind"), m.outputRecipes);
        c.isTrue("chanced: the grinding recipe makes nothing for the chest", !m.recipeInMiddle.contains("r_grind"));
        c.eq("chanced: the dust the chest needs has no producer", 2L, m.calc.get(dustIn).shiftAmount);
        c.eq("chanced: the chanced result has no amount", 0L, m.calc.get(dustOut).amount());
        c.eq("chanced: the chanced result is no leftover", 0L, m.calc.get(dustOut).shiftAmount);
    }

    /** addRecipe plans a chanced result at 0, and the wheel over a recipe leaves it at 0. */
    private static void chancedBookmarkAmounts(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        grid.addRecipe("r_grind", List.of(new BookmarkGrid.RecipeItem("crushed", 1), new BookmarkGrid.RecipeItem("dust", 2, null, true)),
                List.of(new BookmarkGrid.RecipeItem("ore", 1)), 3, 0);
        final BookmarkGrid.Item dust = grid.items.stream().filter(i -> i.id.equals("dust")).findFirst().orElseThrow();
        final BookmarkGrid.Item crushed = grid.items.stream().filter(i -> i.id.equals("crushed")).findFirst().orElseThrow();
        c.isTrue("chanced bookmark: flagged", dust.chanced && !crushed.chanced);
        c.eq("chanced bookmark: planned amount is 0 at multiplier 3", 0, dust.amount);
        c.eq("chanced bookmark: certain result is planned", 3, crushed.amount);
        grid.shiftRecipeAmount(0, "r_grind", 1);
        c.eq("chanced bookmark: still 0 after the wheel", 0, dust.amount);
        c.eq("chanced bookmark: the certain result follows the wheel", 4, crushed.amount);
    }

    /** A JEI ingredient that is no item (a chemical) counts in millibuckets, as a fluid: its amount is the count. */
    private static void chemicalChain(Check c) {
        final String gas = codechicken.nei.item.IngredientIds.carrierId(
                codechicken.nei.item.IngredientIds.makeId("mekanism:chemical", "mekanism:hydrogen"));
        final BookmarkGrid.Item out = made("plate", 1, 2, "r_press");
        final BookmarkGrid.Item gasIn = used(gas, 250, 2, "r_press");
        final BookmarkGrid.Item gasOut = made(gas, 1000, 1, "r_electrolysis");
        final BookmarkGrid.Item water = used("water", 2000, 1, "r_electrolysis");
        final ChainMath m = chainWithin(c, "chemical: chain finishes", List.of(out, gasIn, gasOut, water));
        if (m == null) return;
        c.eq("chemical: electrolysis comes first", List.of("r_electrolysis", "r_press"), m.craftOrder());
        c.eq("chemical: the press needs 500 mB", 500L, m.calc.get(gasIn).amount());
        c.eq("chemical: one run of electrolysis covers it", 1L, m.runs("r_electrolysis"));
        c.eq("chemical: 500 mB are left over", 500L, m.calc.get(gasOut).shiftAmount);
        c.eq("chemical: the water to gather", 2000L, m.calc.get(water).shiftAmount);
    }
}
