package codechicken.nei.unittest;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.ChainMath;
import codechicken.nei.bookmark.TreeMath;

/**
 * Chain maths on random recipe layers, checked against rules that must hold for any chain instead of against a
 * hand-worked number: amounts are never negative, the merged tree walk runs every recipe as often as the walk of
 * every path, and asking for k times as much makes every recipe run at least as often and at most k times as often
 * (exactly k times when every recipe makes one item per run, because nothing rounds).
 */
final class ChainPropertyTest {

    private ChainPropertyTest() {}

    private static final int CHAINS = 150;

    static void run(Check c) {
        amountsAreNeverNegative(c);
        mergedWalkRunsLikeFullWalk(c);
        scalingTheRequest(c);
        scalingWithOneItemPerRun(c);
    }

    /** One random chain: levels of recipes, each recipe using a few items of the next level. Level 0 is the request. */
    private static List<BookmarkGrid.Item> chain(Random random, long request, boolean oneItemPerRun) {
        final int levels = 2 + random.nextInt(4);
        final int width = 1 + random.nextInt(4);
        final List<BookmarkGrid.Item> items = new ArrayList<>();
        for (int level = 0; level < levels; level++) {
            for (int i = 0; i < (level == 0 ? 1 : width); i++) {
                final String recipe = "r" + level + "_" + i;
                final int made = oneItemPerRun ? 1 : 1 + random.nextInt(4);
                items.add(ChainMathTest.made("i" + level + "_" + i, made, level == 0 ? (int) request : 0, recipe));
                final Set<Integer> picks = new java.util.LinkedHashSet<>();
                final int fan = 1 + random.nextInt(Math.min(3, width));
                while (picks.size() < fan) picks.add(random.nextInt(width));
                for (int pick : picks) {
                    items.add(ChainMathTest.used("i" + (level + 1) + "_" + pick, 1 + random.nextInt(4), 0, recipe));
                }
            }
        }
        return items;
    }

    private static List<String> recipesOf(List<BookmarkGrid.Item> items) {
        final List<String> recipes = new ArrayList<>();
        for (BookmarkGrid.Item item : items) {
            if (item.type == 1 && !recipes.contains(item.recipeId)) recipes.add(item.recipeId);
        }
        return recipes;
    }

    private static void amountsAreNeverNegative(Check c) {
        int bad = 0;
        String first = null;
        for (int seed = 1; seed <= CHAINS; seed++) {
            final Random random = new Random(seed);
            final List<BookmarkGrid.Item> items = chain(random, 1 + random.nextInt(20), false);
            final ChainMath m = ChainMath.of(items);
            boolean negative = false;
            for (ChainMath.Calc calc : m.calc.values()) {
                if (calc.amount() < 0 || calc.shiftAmount < 0 || calc.multiplier < 0) negative = true;
            }
            for (String recipe : recipesOf(items)) if (m.runs(recipe) < 0) negative = true;
            if (negative) {
                bad++;
                if (first == null) first = "seed " + seed;
            }
        }
        c.isTrue("random chains: no negative amount, shift or run count (first bad: " + first + ", " + bad + " bad)", bad == 0);
    }

    private static void mergedWalkRunsLikeFullWalk(Check c) {
        int bad = 0;
        int compared = 0;
        String first = null;
        for (int seed = 1; seed <= CHAINS; seed++) {
            final Random random = new Random(seed);
            final List<BookmarkGrid.Item> items = chain(random, 1 + random.nextInt(20), false);
            final TreeMath full = TreeMath.of(items, List.of());
            if (full.isMerged()) continue;
            final TreeMath merged = TreeMath.withBudget(items, List.of(), Set.of(), 0);
            compared++;
            for (String recipe : recipesOf(items)) {
                if (full.runs(recipe) != merged.runs(recipe)) {
                    bad++;
                    if (first == null) first = "seed " + seed + " recipe " + recipe;
                    break;
                }
            }
        }
        c.isTrue("random chains: the merged walk needs " + compared + " chains to compare, got few", compared > 100);
        c.isTrue("random chains: merged and full walk run each recipe equally often (first bad: " + first + ", " + bad
                + " bad)", bad == 0);
    }

    /** The same chain asked for 1 and for k: runs go up with k and never by more than k times. */
    private static void scalingTheRequest(Check c) {
        int bad = 0;
        String first = null;
        for (int seed = 1; seed <= CHAINS; seed++) {
            final int k = 2 + new Random(seed * 31L).nextInt(5);
            final ChainMath one = ChainMath.of(chain(new Random(seed), 1, false));
            final List<BookmarkGrid.Item> scaledItems = chain(new Random(seed), k, false);
            final ChainMath scaled = ChainMath.of(scaledItems);
            for (String recipe : recipesOf(scaledItems)) {
                final long a = one.runs(recipe);
                final long b = scaled.runs(recipe);
                if (b < a || b > a * k) {
                    bad++;
                    if (first == null) first = "seed " + seed + " k " + k + " " + recipe + ": " + a + " -> " + b;
                    break;
                }
            }
        }
        c.isTrue("random chains: asking for k times as much runs each recipe between 1 and k times as often (first bad: "
                + first + ", " + bad + " bad)", bad == 0);
    }

    private static void scalingWithOneItemPerRun(Check c) {
        int bad = 0;
        String first = null;
        for (int seed = 1; seed <= CHAINS; seed++) {
            final int k = 2 + new Random(seed * 17L).nextInt(5);
            final ChainMath one = ChainMath.of(chain(new Random(seed), 1, true));
            final List<BookmarkGrid.Item> scaledItems = chain(new Random(seed), k, true);
            final ChainMath scaled = ChainMath.of(scaledItems);
            for (String recipe : recipesOf(scaledItems)) {
                if (scaled.runs(recipe) != one.runs(recipe) * k) {
                    bad++;
                    if (first == null) first = "seed " + seed + " k " + k + " " + recipe;
                    break;
                }
            }
        }
        c.isTrue("random chains, one item per run: k times the request runs every recipe exactly k times as often (first bad: "
                + first + ", " + bad + " bad)", bad == 0);
    }
}
