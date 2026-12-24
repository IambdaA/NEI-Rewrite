package codechicken.nei.unittest;

import java.util.List;

import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.ChainMath;
import codechicken.nei.bookmark.TreeGraph;
import codechicken.nei.bookmark.TreeLayout;
import codechicken.nei.bookmark.TreeMath;
import codechicken.nei.bookmark.TreeSlot;
import codechicken.nei.bookmark.TreeView;

/** The crafting tree of a chain: which box is a child of which, and what each box asks for. */
final class TreeMathTest {

    private TreeMathTest() {}

    static void run(Check c) {
        chainTree(c);
        plainItemsHaveNoTree(c);
        plainGroupItemsAreIgnored(c);
        inventoryCoversLog(c);
        largeSharedChainStaysSmall(c);
        mergedRunsMatchFullWalk(c);
        mergedTreeShowsEachRecipeOnce(c);
        mergedTreeMissingFollowsPrimary(c);
        pickOptionReplacesCraftedTag(c);
        pickOptionDropsOtherAcceptedItem(c);
        pickOptionKeepsWantedRecipe(c);
    }

    /** chest (1) <- 4 planks <- 1 log, the planks made by r_planks. */
    private static List<BookmarkGrid.Item> chain() {
        return List.of(
                ChainMathTest.made("chest", 1, 1, "r_chest"),
                ChainMathTest.used("planks", 4, 1, "r_chest"),
                ChainMathTest.made("planks", 4, 1, "r_planks"),
                ChainMathTest.used("log", 1, 1, "r_planks"));
    }

    private static TreeSlot slotOf(TreeMath m, BookmarkGrid.Item source) {
        for (TreeSlot s : m.items) if (s.ingrItem == source) return s;
        return null;
    }

    private static void chainTree(Check c) {
        final List<BookmarkGrid.Item> items = chain();
        final TreeMath m = TreeMath.of(items, List.of());
        c.isTrue("tree: the chain has outputs", m.hasOutputs());
        c.eq("tree: one root", 1, m.rootSlots.size());
        final TreeSlot root = m.rootSlots.get(0);
        c.eq("tree: the root makes the chest", "chest", root.itemId);
        c.eq("tree: the root is the chest's own recipe", "r_chest", root.recipeId());

        final TreeSlot planks = slotOf(m, items.get(1));
        final TreeSlot log = slotOf(m, items.get(3));
        c.eq("tree: the planks box is made by the planks recipe", "r_planks", planks.recipeId());
        c.eq("tree: the planks box is a child of the chest", root, m.parentOf.get(planks));
        c.eq("tree: the log box is a child of the planks box", planks, m.parentOf.get(log));
        c.eq("tree: the chest's children", List.of(planks), m.childrenOf.get(root));
        c.eq("tree: the planks box asks for 4", 4L, planks.requestedAmount);
        c.eq("tree: the log box has no recipe", null, log.recipeId());
        c.eq("tree: the log box is missing 1 log", 1L, log.producedAmount);
    }

    private static void plainItemsHaveNoTree(Check c) {
        final TreeMath m = TreeMath.of(List.of(new BookmarkGrid.Item("minecraft:iron_ingot", 3, 1)), List.of());
        c.isFalse("no recipes: no outputs", m.hasOutputs());
        c.eq("no recipes: no roots", 0, m.rootSlots.size());
    }

    /** A plain log in the group does not count: the tree starts with an empty pocket. */
    private static void plainGroupItemsAreIgnored(Check c) {
        final List<BookmarkGrid.Item> items = new java.util.ArrayList<>(chain());
        items.add(new BookmarkGrid.Item("log", 5, 1));
        final TreeMath m = TreeMath.of(items, List.of());
        c.eq("plain group log ignored: the log box is still missing 1", 1L, slotOf(m, items.get(3)).producedAmount);
    }

    /** The inventory (what the player has) covers the one log. */
    private static void inventoryCoversLog(Check c) {
        final List<BookmarkGrid.Item> items = chain();
        final TreeMath m = TreeMath.of(items, List.of(new BookmarkGrid.Item("log", 5, -1)));
        c.eq("inventory: the log box is not missing any", 0L, slotOf(m, items.get(3)).producedAmount);
    }

    // ---- large groups (the recipe tree of an ATM9 chain froze the game) ----

    /**
     * A chain like a modpack's end-game item: {@code levels} rows of {@code width} recipes, each using {@code fan} items
     * of the row below, so the recipes share ingredients and the paths from the top multiply by {@code fan} per row.
     */
    static List<BookmarkGrid.Item> layered(int levels, int width, int fan, int resultCount) {
        final java.util.Random random = new java.util.Random(1);
        final List<BookmarkGrid.Item> items = new java.util.ArrayList<>();
        for (int level = 0; level < levels; level++) {
            for (int i = 0; i < (level == 0 ? 1 : width); i++) {
                final String recipe = "r" + level + "_" + i;
                items.add(ChainMathTest.made("i" + level + "_" + i, level == 0 ? 1 : resultCount, level == 0 ? 1 : 0, recipe));
                final java.util.Set<Integer> picks = new java.util.LinkedHashSet<>();
                while (picks.size() < Math.min(fan, width)) picks.add(random.nextInt(width));
                for (int pick : picks) items.add(ChainMathTest.used("i" + (level + 1) + "_" + pick, 2, 0, recipe));
            }
        }
        return items;
    }

    /** 3^11 paths: the walk of every path made over a million boxes and froze the game for minutes. */
    private static void largeSharedChainStaysSmall(Check c) {
        final List<BookmarkGrid.Item> items = layered(12, 4, 3, 1);
        final long start = System.nanoTime();
        final TreeMath m = TreeMath.of(items, List.of());
        final TreeGraph graph = new TreeGraph();
        graph.rebuild(m);
        final TreeLayout layout = new TreeLayout();
        layout.recalculate(graph, java.util.Set.of(), null, null);
        final long millis = (System.nanoTime() - start) / 1_000_000;

        c.isTrue("large chain: merged tree", m.isMerged());
        c.isTrue("large chain: at most a few hundred boxes (was 1,062,881), got " + m.items.size(), m.items.size() < 1000);
        c.isTrue("large chain: tree built in under 2 s, took " + millis + " ms", millis < 2000);
        c.isTrue("large chain: the panel's maths are merged too", ChainMath.of(items).isMerged());
    }

    /** Without the player's stock, the merged walk makes every recipe run exactly as often as the walk of every path. */
    private static void mergedRunsMatchFullWalk(Check c) {
        for (int resultCount : new int[] { 1, 4, 9 }) {
            final List<BookmarkGrid.Item> items = layered(6, 4, 3, resultCount);
            final TreeMath full = TreeMath.of(items, List.of());
            final TreeMath merged = TreeMath.withBudget(items, List.of(), java.util.Set.of(), 0);
            c.isFalse("runs x" + resultCount + ": the small chain walks every path", full.isMerged());
            c.isTrue("runs x" + resultCount + ": budget 0 merges", merged.isMerged());

            boolean same = true;
            for (BookmarkGrid.Item item : items) {
                if (item.type == 1 && full.runs(item.recipeId) != merged.runs(item.recipeId)) same = false;
            }
            c.isTrue("runs x" + resultCount + ": every recipe runs as often in both walks", same);
            c.eq("runs x" + resultCount + ": same root amount", full.rootSlots.get(0).requestedAmount,
                    merged.rootSlots.get(0).requestedAmount);
        }
    }

    /** In the merged tree each recipe's ingredients hang under one box; its other boxes point there. */
    private static void mergedTreeShowsEachRecipeOnce(Check c) {
        final TreeMath m = TreeMath.withBudget(layered(6, 4, 3, 4), List.of(), java.util.Set.of(), 0);
        final java.util.Map<String, TreeSlot> expanded = new java.util.HashMap<>();
        boolean once = true;
        boolean linked = true;
        for (TreeSlot slot : m.childrenOf.keySet()) {
            if (slot.prefItem != null && expanded.put(slot.prefItem.recipeId, slot) != null) once = false;
        }
        for (TreeSlot slot : m.items) {
            if (slot.prefItem == null || m.childrenOf.containsKey(slot)) continue;
            final TreeSlot at = slot.primary;
            if (at == null || at != expanded.get(slot.prefItem.recipeId)) linked = false;
        }
        c.isTrue("merged tree: each recipe's ingredients shown under one box", once);
        c.isTrue("merged tree: every other box of a recipe points at that box", linked);
        c.eq("merged tree: as many roots as the full tree", TreeMath.of(layered(6, 4, 3, 4), List.of()).rootSlots.size(),
                m.rootSlots.size());
        boolean parents = true;
        for (TreeSlot slot : m.items) if (!m.rootSlots.contains(slot) && m.parentOf.get(slot) == null) parents = false;
        c.isTrue("merged tree: every box but the roots has a parent", parents);
    }

    /** A box that points elsewhere shows "missing" only when the box it points at is missing something. */
    private static void mergedTreeMissingFollowsPrimary(Check c) {
        final TreeMath m = TreeMath.withBudget(layered(5, 3, 2, 1), List.of(), java.util.Set.of(), 0);
        final TreeGraph graph = new TreeGraph();
        graph.rebuild(m);
        boolean same = true;
        for (TreeSlot slot : m.items) {
            if (slot.primary != null && graph.subtreeMissingCache.contains(slot) != graph.subtreeMissingCache.contains(slot.primary)) {
                same = false;
            }
        }
        c.isTrue("merged tree: a pointing box is missing what its target is missing", same);
    }

    /** Switching a crafted tag slot replaces its displayed item and prunes unused sub-recipes of the old option. */
    private static void pickOptionReplacesCraftedTag(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        final int groupId = grid.addGroup(List.of(
                new BookmarkGrid.RecipeSpec("r_cutter",
                        List.of(new BookmarkGrid.RecipeItem("gtceu:lv_cutter", 1)),
                        List.of(new BookmarkGrid.RecipeItem("gtceu:basic_electronic_circuit", 2,
                                List.of("gtceu:basic_electronic_circuit", "gtceu:basic_integrated_circuit",
                                        "gtceu:microchip_processor")))),
                new BookmarkGrid.RecipeSpec("r_circuit",
                        List.of(new BookmarkGrid.RecipeItem("gtceu:basic_electronic_circuit", 1)),
                        List.of(new BookmarkGrid.RecipeItem("gtceu:vacuum_tube", 2))),
                new BookmarkGrid.RecipeSpec("r_tube",
                        List.of(new BookmarkGrid.RecipeItem("gtceu:vacuum_tube", 2)),
                        List.of(new BookmarkGrid.RecipeItem("gtceu:glass_tube", 1)))),
                false, true);

        final TreeView view = new TreeView(grid, groupId);
        view.rebuild(null);
        TreeSlot circuitNode = null;
        for (TreeSlot node : view.graph.items) {
            if ("gtceu:basic_electronic_circuit".equals(node.itemId)) circuitNode = node;
        }
        c.isTrue("pickOption test: found crafted LV circuit node", circuitNode != null && circuitNode.prefItem != null);
        if (circuitNode == null) return;

        c.isTrue("pickOption test: switches to microchip_processor", view.pickOption(circuitNode.ingrItem, "gtceu:microchip_processor"));
        boolean hasMicrochip = false;
        boolean hasOldCircuit = false;
        for (TreeSlot node : view.graph.items) {
            if ("gtceu:microchip_processor".equals(node.itemId)) hasMicrochip = true;
            if ("gtceu:basic_electronic_circuit".equals(node.itemId)) hasOldCircuit = true;
        }
        c.isTrue("pickOption test: tree now shows microchip_processor", hasMicrochip);
        c.isTrue("pickOption test: unused old LV circuit subtree is removed", !hasOldCircuit && !grid.existsRecipe("r_circuit", groupId)
                && !grid.existsRecipe("r_tube", groupId));
        c.eq("pickOption test: only root cutter recipe remains", 1, view.graph.roots.size());
    }

    /** A box made by another accepted item's recipe: picking the slot's own item drops that recipe. */
    private static void pickOptionDropsOtherAcceptedItem(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        final int groupId = grid.addGroup(List.of(
                new BookmarkGrid.RecipeSpec("r_chest", List.of(new BookmarkGrid.RecipeItem("chest", 1)),
                        List.of(new BookmarkGrid.RecipeItem("planks_oak", 8, List.of("planks_oak", "planks_birch")))),
                new BookmarkGrid.RecipeSpec("r_birch", List.of(new BookmarkGrid.RecipeItem("planks_birch", 4)),
                        List.of(new BookmarkGrid.RecipeItem("log_birch", 1)))),
                false, true);

        final TreeView view = new TreeView(grid, groupId);
        view.rebuild(null);
        TreeSlot planks = null;
        for (TreeSlot node : view.graph.items) if ("planks_birch".equals(node.itemId)) planks = node;
        c.isTrue("accepted item: the box shows what the recipe makes", planks != null && planks.prefItem != null);
        if (planks == null) return;

        c.isTrue("accepted item: picking the slot's own item changes the tree",
                view.pickOption(planks.ingrItem, "planks_oak"));
        c.isTrue("accepted item: the other item's recipe is gone", !grid.existsRecipe("r_birch", groupId));
    }

    /** A recipe the player asked more of stays when the slot it also supplied takes another item. */
    private static void pickOptionKeepsWantedRecipe(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        final int groupId = grid.addGroup(List.of(
                new BookmarkGrid.RecipeSpec("r_chest", List.of(new BookmarkGrid.RecipeItem("chest", 1)),
                        List.of(new BookmarkGrid.RecipeItem("planks_oak", 8, List.of("planks_oak", "planks_birch")))),
                new BookmarkGrid.RecipeSpec("r_birch", List.of(new BookmarkGrid.RecipeItem("planks_birch", 4)),
                        List.of(new BookmarkGrid.RecipeItem("log_birch", 1)))),
                false, true);
        grid.shiftRecipeAmount(groupId, "r_birch", 15);

        final TreeView view = new TreeView(grid, groupId);
        view.rebuild(null);
        TreeSlot planks = null;
        for (TreeSlot node : view.graph.items) {
            if ("planks_birch".equals(node.itemId) && "r_chest".equals(node.ingrItem.recipeId)) planks = node;
        }
        c.isTrue("wanted recipe: the chest's box is made by it", planks != null);
        if (planks == null) return;

        view.pickOption(planks.ingrItem, "planks_oak");
        c.isTrue("wanted recipe: 64 birch planks stay bookmarked", grid.existsRecipe("r_birch", groupId));
    }
}
