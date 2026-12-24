package codechicken.nei.unittest;

import java.util.List;
import java.util.Set;

import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.ChainMath;

/** Inputs a craft does not use up: the chain asks for them once, not once per run. */
final class FactsTest {

    private FactsTest() {}

    static void run(Check c) {
        catalystCountedOnce(c);
        catalystAmountsInBookmarks(c);
        catalystSharedByTwoPaths(c);
        catalystMadeInChain(c);
    }

    private static BookmarkGrid.Item catalyst(String id, int count, int multiplier, String recipe) {
        final BookmarkGrid.Item item = ChainMathTest.used(id, count, 1, recipe);
        item.catalyst = true;
        item.amount = multiplier > 0 ? count : 0;
        return item;
    }

    /** A circuit that stays in the machine: ten crafts need one circuit and ten plates. */
    private static void catalystCountedOnce(Check c) {
        final BookmarkGrid.Item out = ChainMathTest.made("board", 1, 10, "r_board");
        final BookmarkGrid.Item plate = ChainMathTest.used("plate", 2, 10, "r_board");
        final BookmarkGrid.Item circuit = catalyst("circuit", 1, 10, "r_board");
        final ChainMath m = ChainMathTest.chainWithin(c, "catalyst: chain finishes", List.of(out, plate, circuit));
        if (m == null) return;
        c.eq("catalyst: ten crafts use twenty plates", 20L, m.calc.get(plate).shiftAmount);
        c.eq("catalyst: and one circuit", 1L, m.calc.get(circuit).shiftAmount);
        c.eq("catalyst: the circuit shows its factor, not ten", 1L, m.calc.get(circuit).amount());
    }

    /** addRecipe plans a catalyst at its count whatever the multiplier, and the wheel leaves it there. */
    private static void catalystAmountsInBookmarks(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        grid.addRecipe("r_board", List.of(new BookmarkGrid.RecipeItem("board", 1)),
                List.of(new BookmarkGrid.RecipeItem("plate", 2), new BookmarkGrid.RecipeItem("circuit", 1, null, false, true)), 3, 0);
        final BookmarkGrid.Item circuit = grid.items.stream().filter(i -> i.id.equals("circuit")).findFirst().orElseThrow();
        final BookmarkGrid.Item plate = grid.items.stream().filter(i -> i.id.equals("plate")).findFirst().orElseThrow();
        c.isTrue("catalyst bookmark: flagged", circuit.catalyst && !plate.catalyst);
        c.eq("catalyst bookmark: one circuit at multiplier 3", 1, circuit.amount);
        c.eq("catalyst bookmark: six plates at multiplier 3", 6, plate.amount);
        grid.shiftRecipeAmount(0, "r_board", 1);
        c.eq("catalyst bookmark: one circuit after the wheel", 1, circuit.amount);
        c.eq("catalyst bookmark: eight plates after the wheel", 8, plate.amount);
        final BookmarkGrid.Item board = grid.items.stream().filter(i -> i.id.equals("board")).findFirst().orElseThrow();
        c.eq("catalyst bookmark: the result follows the wheel", 4, board.amount);
    }

    /** One recipe reached from two outputs asks for its catalyst once. */
    private static void catalystSharedByTwoPaths(Check c) {
        final BookmarkGrid.Item a = ChainMathTest.made("a", 1, 3, "r_a");
        final BookmarkGrid.Item aUsesPart = ChainMathTest.used("part", 1, 3, "r_a");
        final BookmarkGrid.Item b = ChainMathTest.made("b", 1, 3, "r_b");
        final BookmarkGrid.Item bUsesPart = ChainMathTest.used("part", 2, 3, "r_b");
        final BookmarkGrid.Item partOut = ChainMathTest.made("part", 1, 0, "r_part");
        final BookmarkGrid.Item ore = ChainMathTest.used("ore", 1, 0, "r_part");
        final BookmarkGrid.Item mold = catalyst("mold", 1, 0, "r_part");
        final ChainMath m = ChainMathTest.chainWithin(c, "catalyst paths: chain finishes",
                List.of(a, aUsesPart, b, bUsesPart, partOut, ore, mold));
        if (m == null) return;
        c.eq("catalyst paths: nine parts, nine ore", 9L, m.calc.get(ore).shiftAmount);
        c.eq("catalyst paths: one mold", 1L, m.calc.get(mold).shiftAmount);
    }

    /** A catalyst that another recipe of the chain makes is made once. */
    private static void catalystMadeInChain(Check c) {
        final BookmarkGrid.Item out = ChainMathTest.made("board", 1, 5, "r_board");
        final BookmarkGrid.Item circuit = catalyst("circuit", 1, 5, "r_board");
        final BookmarkGrid.Item circuitOut = ChainMathTest.made("circuit", 1, 0, "r_circuit");
        final BookmarkGrid.Item wire = ChainMathTest.used("wire", 4, 0, "r_circuit");
        final ChainMath m = ChainMathTest.chainWithin(c, "catalyst made: chain finishes", List.of(out, circuit, circuitOut, wire));
        if (m == null) return;
        c.isTrue("catalyst made: the circuit recipe is in the middle", m.recipeInMiddle.contains("r_circuit"));
        c.eq("catalyst made: four wire for the one circuit", 4L, m.calc.get(wire).shiftAmount);
        c.eq("catalyst made: outputs", Set.of("r_board"), m.outputRecipes);
    }
}
