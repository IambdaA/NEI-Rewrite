package codechicken.nei.unittest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import codechicken.nei.ApiEvents;
import codechicken.nei.api.BookmarkGroupId;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.ChainStock;
import codechicken.nei.recipe.TabOrder;

/** What API.setRecipeTabs, solveChain and onTreeChanged work out without the game. */
final class ModCallsTest {

    private ModCallsTest() {}

    static void run(Check c) {
        tabs(c);
        chainWithStock(c);
        treeListener(c);
    }

    private static void tabs(Check c) {
        final List<String> tabs = List.of("a", "b", "c", "d");
        c.eq("tabs: nothing set", tabs, TabOrder.arrange(tabs, t -> t, List.of(), Set.of()));
        c.eq("tabs: named ones first", List.of("d", "b", "a", "c"), TabOrder.arrange(tabs, t -> t, List.of("d", "x", "b"), Set.of()));
        c.eq("tabs: hidden ones go", List.of("a", "c", "d"), TabOrder.arrange(tabs, t -> t, List.of(), Set.of("b")));
        c.eq("tabs: hidden wins over named", List.of("c", "a", "d"), TabOrder.arrange(tabs, t -> t, List.of("b", "c"), Set.of("b")));
        c.eq("tabs: same id keeps its order", List.of("b1", "b2", "a1"),
                TabOrder.arrange(List.of("a1", "b1", "b2"), t -> t.substring(0, 1), List.of("b"), Set.of()));
    }

    private static void chainWithStock(Check c) {
        // a chest from 8 planks, planks from logs (4 each)
        final List<BookmarkGrid.Item> items = List.of(ChainMathTest.made("chest", 1, 1, "chest"), ChainMathTest.used("planks", 8, 1, "chest"),
                ChainMathTest.made("planks", 4, 1, "planks"), ChainMathTest.used("log", 1, 1, "planks"));

        ChainStock.Result r = ChainStock.solve(items, Map.of());
        c.eq("chain, no stock: runs in crafting order", List.of("planks", "chest"), new ArrayList<>(r.runs().keySet()));
        c.eq("chain, no stock: planks run twice", 2L, r.runs().get("planks"));
        c.eq("chain, no stock: two logs missing", Map.of("log", 2L), r.missing());
        c.eq("chain, no stock: makes a chest", Map.of("chest", 1L), r.outputs());
        c.eq("chain, no stock: nothing used", Map.of(), r.used());

        r = ChainStock.solve(items, Map.of("log", 64L));
        c.eq("chain, logs there: nothing missing", Map.of(), r.missing());
        c.eq("chain, logs there: two used", Map.of("log", 2L), r.used());

        r = ChainStock.solve(items, Map.of("planks", 8L));
        c.eq("chain, planks there: only the chest runs", Map.of("chest", 1L), r.runs());
        c.eq("chain, planks there: no log needed", Map.of(), r.missing());
        c.eq("chain, planks there: eight used", Map.of("planks", 8L), r.used());

        r = ChainStock.solve(items, Map.of("planks", 5L));
        c.eq("chain, some planks: one run", 1L, r.runs().get("planks"));
        c.eq("chain, some planks: one left over", Map.of("planks", 1L), r.remainders());
        c.eq("chain: the group itself is untouched", 4, items.size());
    }

    private static void treeListener(Check c) {
        ApiEvents.reset();
        final List<Object> seen = new ArrayList<>();
        final List<Optional<BookmarkGroupId>> open = new ArrayList<>(List.of(Optional.empty()));
        final Runnable stop = ApiEvents.onTree(seen::add, () -> open.get(0));
        ApiEvents.treeTick(() -> open.get(0));
        c.eq("tree listener: nothing at first", 0, seen.size());
        open.set(0, Optional.of(new BookmarkGroupId(0, 3)));
        ApiEvents.treeTick(() -> open.get(0));
        ApiEvents.treeTick(() -> open.get(0));
        open.set(0, Optional.empty());
        ApiEvents.treeTick(() -> open.get(0));
        c.eq("tree listener: open and close, once each", List.of(Optional.of(new BookmarkGroupId(0, 3)), Optional.empty()), seen);
        stop.run();
        open.set(0, Optional.of(new BookmarkGroupId(1, 1)));
        ApiEvents.treeTick(() -> open.get(0));
        c.eq("tree listener: removed", 2, seen.size());
        ApiEvents.reset();
    }
}
