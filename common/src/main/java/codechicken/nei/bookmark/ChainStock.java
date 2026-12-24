package codechicken.nei.bookmark;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A crafting chain worked out with items that are already there, for {@code API.solveChain}. The stock joins the group as
 * plain items, which the chain uses up before it crafts, as the pull key does it ({@link PullMath}). Plain Java.
 */
public final class ChainStock {

    private ChainStock() {}

    /** Amounts by item id, and runs by recipe id in crafting order. */
    public record Result(Map<String, Long> runs, Map<String, Long> missing, Map<String, Long> used, Map<String, Long> outputs,
            Map<String, Long> remainders) {}

    /** The items a recipe of the group makes: a tool among them is counted in tools, any other in uses. */
    public static Set<String> made(List<BookmarkGrid.Item> items) {
        final Set<String> made = new HashSet<>();
        for (BookmarkGrid.Item i : items) if (i.recipeId != null && i.type == 1 && !i.chanced) made.add(i.id);
        return made;
    }

    /** @param stock item id to amount; for a tool the group does not make, the uses it has left */
    public static Result solve(List<BookmarkGrid.Item> items, Map<String, Long> stock) {
        final List<BookmarkGrid.Item> all = new ArrayList<>(items);
        for (Map.Entry<String, Long> e : stock.entrySet()) {
            if (e.getValue() > 0) all.add(new BookmarkGrid.Item(e.getKey(), (int) Math.min(e.getValue(), Integer.MAX_VALUE), -1));
        }
        final ChainMath math = ChainMath.of(all);
        final Set<String> made = made(items);

        final Map<String, Long> runs = new LinkedHashMap<>();
        for (String recipe : math.craftOrder()) {
            final long n = math.runs(recipe);
            if (n > 0) runs.put(recipe, n);
        }

        final Map<String, Long> missing = new LinkedHashMap<>();
        final Map<String, Long> used = new LinkedHashMap<>();
        final Map<String, Long> outputs = new LinkedHashMap<>();
        final Map<String, Long> remainders = new LinkedHashMap<>();
        final Set<BookmarkGrid.Item> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (BookmarkGrid.Item i : all) {
            final ChainMath.Calc c = math.calc.get(i);
            if (c == null || c.shiftAmount <= 0 || !seen.add(c.item)) continue; // a recipe held twice shares its numbers
            final Map<String, Long> to = c.type == ChainMath.Calc.RESULT ? outputs : c.type == ChainMath.Calc.REMAINDER ? remainders
                    : i.type == 2 && i.recipeId != null ? missing : used;
            to.merge(i.id, c.shiftAmount, Long::sum);
        }
        for (Map<String, Long> map : List.of(missing, used)) {
            map.replaceAll((id, n) -> {
                final long perTool = made.contains(id) ? 0 : ChainMath.usesPerTool.applyAsLong(id);
                return perTool > 0 ? ChainMath.tools(n, perTool) : n;
            });
        }
        return new Result(runs, missing, used, outputs, remainders);
    }
}
