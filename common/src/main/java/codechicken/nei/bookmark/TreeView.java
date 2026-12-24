package codechicken.nei.bookmark;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Everything the crafting tree window shows for one bookmark group, without any drawing: the maths, the boxes, their
 * places, the camera and the edits the window can make. Plain Java. Ported from the logic of GTNH NEI's
 * {@code GuiCraftingTree}.
 *
 * The caller saves the bookmarks after anything that returns true / changes the grid.
 */
public final class TreeView {

    public final BookmarkGrid grid;
    public final int groupId;
    public final TreeState state;
    public final TreeGraph graph = new TreeGraph();
    public final TreeLayout layout = new TreeLayout();
    public TreeMath math;

    private List<BookmarkGrid.Item> inventory = new ArrayList<>();

    public TreeView(BookmarkGrid grid, int groupId) {
        this.grid = grid;
        this.groupId = groupId;
        this.state = TreeState.of(grid.group(groupId));
    }

    public TreeCamera camera() {
        return state.camera;
    }

    /** False once the group has lost all its items (the window closes then). */
    public boolean groupExists() {
        return grid.groups.containsKey(groupId) && !grid.groupItems(groupId).isEmpty();
    }

    /** The player's inventory as plain items (amount = how many), used while "use inventory snapshot" is on. */
    public void setInventory(List<BookmarkGrid.Item> items) {
        inventory = new ArrayList<>(items);
    }

    /** NEI's {@code rebuildTree}. The viewport must be set on the camera before the first call. */
    public void rebuild(TreeSlot anchor) {
        final List<BookmarkGrid.Item> chainItems = grid.group(groupId).crafting ? grid.groupItems(groupId)
                : Collections.emptyList();

        final Set<String> collapsedRecipes = grid.group(groupId).collapsedRecipes;
        math = TreeMath.of(chainItems, state.useInventorySnapshot ? inventory : Collections.emptyList(), collapsedRecipes);
        layout.collapsedRecipes = collapsedRecipes;
        graph.rebuild(math);

        if (!state.initialized) {
            updateCollapsedItems();
        } else {
            layout.recalculate(graph, state.collapsedItems, anchor, state.camera);
        }

        if (!state.initialized) {
            state.initialized = true;
            layout.fitToView(graph, state.camera);
        }
    }

    public boolean isEmpty() {
        return math == null || !math.hasOutputs();
    }

    /** NEI's {@code updateCollapsedItems}: applies the collapse mode of the toolbar button. */
    public void updateCollapsedItems() {
        state.collapsedItems.clear();

        for (TreeSlot node : graph.childrenOf.keySet()) {
            if (graph.roots.contains(node)) continue;

            final boolean collapse = switch (state.collapseMode) {
                case EXPANDED -> false;
                case SMART -> !graph.childrenNeedCraftingCache.contains(node);
                case ALL -> true;
            };

            if (collapse) state.collapsedItems.add(node.ingrItem);
        }

        layout.recalculate(graph, state.collapsedItems, null, state.camera);
    }

    /** The arrow under a box: hides / shows what is below it. */
    public void toggleCollapsed(TreeSlot node) {
        if (!state.collapsedItems.remove(node.ingrItem)) state.collapsedItems.add(node.ingrItem);
        layout.recalculate(graph, state.collapsedItems, node, state.camera);
    }

    public boolean isCollapsed(TreeSlot node) {
        return state.collapsedItems.contains(node.ingrItem);
    }

    /** Ctrl + wheel over a root: how many times its recipe is made. {@code shift} is +-1 times the step. */
    public void shiftRoot(TreeSlot root, long shift) {
        final String recipeId = root.ingrItem.recipeId;
        if (recipeId == null) return;
        grid.shiftRecipeAmount(groupId, recipeId, shift);
        rebuild(null);
    }

    /**
     * The red cross on a box's badge: removes the recipe that makes it and every recipe below it nothing else needs.
     */
    public void removeRecipeOf(TreeSlot node) {
        if (node.prefItem == null) return;
        final String recipeId = node.prefItem.recipeId;

        grid.removeSlot(node.prefItem, false);

        if (!grid.existsRecipe(recipeId, groupId)) {
            for (String unused : graph.collectUnusedRecipes(node)) grid.removeRecipe(unused, groupId);
        }

        if (groupExists()) rebuild(null);
    }

    /**
     * NEI's {@code addRecipe}: the recipe picked in the recipe window becomes the one for {@code replace} (or just joins
     * the group when no box was chosen). The recipes only the old one needed are dropped.
     */
    public boolean addRecipe(BookmarkGrid.RecipeSpec spec, TreeSlot replace) {
        boolean changed = false;

        if (replace != null && replace.prefItem != null) {
            final Set<String> unused = graph.collectUnusedRecipes(replace);
            unused.remove(spec.recipeId());
            for (String id : unused) changed |= grid.removeRecipe(id, groupId);
        }

        if (!grid.existsRecipe(spec.recipeId(), groupId)) {
            grid.addRecipe(spec.recipeId(), spec.results(), spec.ingredients(), 1, groupId);
            changed = true;
        }

        if (changed && groupExists()) rebuild(null);
        return changed;
    }

    /**
     * Switches every slot of {@code slot}'s tag in this group to {@code id}, drops any sub-recipes that only supplied the
     * replaced tag variant, keeps folded boxes folded, and rebuilds the tree.
     */
    public boolean pickOption(BookmarkGrid.Item slot, String id) {
        if (slot == null || id == null || slot.options == null || !slot.options.contains(id)) return false;
        final Set<String> tag = slot.optionSet();
        // the tree's own maths never says what is an output, so ask the chain: a recipe the player wants more of stays
        final Set<String> oldOutputs = ChainMath.of(grid.groupItems(groupId)).outputRecipes;
        final Set<String> subtrees = new java.util.HashSet<>();
        for (TreeSlot node : graph.items) {
            if (node.prefItem != null && node.ingrItem != null && node.ingrItem.options != null
                    && !node.prefItem.id.equals(id) && node.ingrItem.optionSet().equals(tag)) {
                collectPrefSubtree(node.prefItem.recipeId, subtrees);
            }
        }

        final java.util.Map<BookmarkGrid.Item, BookmarkGrid.Item> replaced = grid.pickOption(groupId, slot, id);
        // the slots may show the picked item already, while the box shows another one of the tag that a recipe makes
        if (replaced.isEmpty() && subtrees.isEmpty()) return false;
        // a box the player folded stays folded: the folded set holds the slots themselves
        for (var e : replaced.entrySet()) {
            if (state.collapsedItems.remove(e.getKey())) state.collapsedItems.add(e.getValue());
        }

        if (!subtrees.isEmpty()) {
            final Set<String> collapsedRecipes = grid.group(groupId).collapsedRecipes;
            boolean pruned;
            do {
                pruned = false;
                // any result of the tag can supply these slots, so ask what is needed if they took the picked item only
                final ChainMath after = ChainMath.of(narrowed(grid.groupItems(groupId), tag), collapsedRecipes);
                for (String recipeId : new ArrayList<>(subtrees)) {
                    if (oldOutputs.contains(recipeId) || after.recipeInMiddle.contains(recipeId)) continue;
                    if (grid.removeRecipe(recipeId, groupId)) pruned = true;
                    subtrees.remove(recipeId);
                }
            } while (pruned);
        }

        rebuild(null);
        return true;
    }

    /** Copies of {@code items} in which the slots of {@code tag} accept only the item they show. */
    private static List<BookmarkGrid.Item> narrowed(List<BookmarkGrid.Item> items, Set<String> tag) {
        final List<BookmarkGrid.Item> out = new ArrayList<>(items.size());
        for (BookmarkGrid.Item it : items) {
            if (it.options == null || !it.optionSet().equals(tag)) {
                out.add(it);
                continue;
            }
            final BookmarkGrid.Item copy = new BookmarkGrid.Item(it.id, it.amount, it.groupId);
            copy.type = it.type;
            copy.recipeId = it.recipeId;
            copy.factor = it.factor;
            copy.chanced = it.chanced;
            copy.catalyst = it.catalyst;
            out.add(copy);
        }
        return out;
    }

    private void collectPrefSubtree(String recipeId, Set<String> out) {
        if (recipeId == null || !out.add(recipeId)) return;
        for (TreeSlot item : graph.items) {
            if (item.prefItem != null && item.ingrItem != null && recipeId.equals(item.ingrItem.recipeId)) {
                collectPrefSubtree(item.prefItem.recipeId, out);
            }
        }
    }
}
