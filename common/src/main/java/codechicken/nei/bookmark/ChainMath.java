package codechicken.nei.bookmark;

import java.util.AbstractMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How much of every recipe in a crafting chain group has to be made. Plain Java, no game classes.
 *
 * Ported from GTNH NEI's {@code RecipeChainMath} and {@code RecipeChainDetails} (the part used while no recipe of the
 * group is collapsed), with NEI's container items for tools that stay in the grid: a tool's uses add up over the whole
 * chain and it is made or taken once per {@link #usesPerTool} uses. Left out: buckets, chances and fluid cells.
 *
 * <pre>
 * Items of a group are
 *   - plain items (type 0): what the player already has, used up before anything is crafted,
 *   - recipe results (type 1) and recipe ingredients (type 2).
 * An ingredient is "supplied" by the result of another recipe in the group that makes it, or that makes another item
 * the slot accepts (its preferred item). The recipes nothing else needs are the output recipes; their multiplier is
 * what the player set. Everything below is
 * derived: how many times each sub recipe must run so the output recipes get what they need.
 * </pre>
 */
public class ChainMath {

    /** What the chain says about one bookmark item. */
    public static final class Calc {

        public static final int RESULT = 0;
        public static final int REMAINDER = 1;
        public static final int INGREDIENT = 2;

        public final BookmarkGrid.Item item;
        /** Multiplier to display: amount = factor * multiplier. */
        public long multiplier;
        /** How much of it still has to be made / gathered. */
        public long shiftAmount;
        public int type;
        /** The multiplier the player set (minus the automatic one for recipes in the middle of the chain). */
        public long realMultiplier;

        Calc(BookmarkGrid.Item item, long multiplier, long shiftAmount, int type) {
            this.item = item;
            this.multiplier = multiplier;
            this.shiftAmount = shiftAmount;
            this.type = type;
        }

        public long amount() {
            return item.chanced ? 0 : item.amountFor(multiplier);
        }
    }

    /** An item copy the math may change. Identity is what counts. */
    static final class Node {

        final BookmarkGrid.Item src;
        final String id;
        final Set<String> options;
        final String recipe;
        final int type;
        final long factor;
        /** A chanced result: no amount, never a producer (see {@link BookmarkGrid.Item#chanced}). */
        final boolean chanced;
        /** An ingredient a craft does not use up: needed once per recipe, not once per run (see {@link BookmarkGrid.Item#catalyst}). */
        final boolean catalyst;
        long multiplier;

        Node(BookmarkGrid.Item src, long multiplier) {
            this.src = src;
            this.id = src.id;
            this.options = src.optionSet();
            this.recipe = src.recipeId;
            this.type = src.type;
            this.factor = src.factor;
            this.chanced = src.chanced && src.type == 1;
            this.catalyst = src.catalyst && src.type == 2;
            this.multiplier = multiplier;
        }

        boolean emptyFactor() {
            return factor <= 0;
        }

        long amount() {
            return amount(multiplier);
        }

        long amount(long mult) {
            return chanced ? 0 : catalyst ? (mult > 0 ? factor : 0) : factor * mult;
        }

        long multiplierFromAmount(long amount) {
            return factor <= 0 ? 0 : (amount + factor - 1) / factor;
        }

        boolean containsItems(Node other) {
            for (String o : options) if (other.options.contains(o)) return true;
            return false;
        }
    }

    // ---- results ----

    public final Map<BookmarkGrid.Item, Calc> calc = new IdentityHashMap<>();
    public final Set<String> outputRecipes = new HashSet<>();
    public final Set<String> recipeInMiddle = new HashSet<>();

    /** Collapsed recipe to the recipes folded into it (itself included). Filled only when something is collapsed. */
    public final Map<String, Set<String>> relations = new LinkedHashMap<>();
    /**
     * What a collapsed recipe shows instead of its items and the folded recipes' items: results first, then
     * remainders, then raw ingredients, one entry per item. An entry's item is the recipe's own result when it has one
     * for that item, otherwise a stand-in that is not in the group's item list.
     */
    public final Map<String, List<Calc>> shadows = new LinkedHashMap<>();
    /** Items of the group that are not shown while their recipes are folded (identity set). */
    public final Set<BookmarkGrid.Item> hidden = Collections.newSetFromMap(new IdentityHashMap<>());

    /**
     * How many crafts one fresh tool does, by item id: 0 for an item that is used up (not a tool that stays in the grid),
     * {@link Long#MAX_VALUE} for one that never breaks. Set by the client; plain items everywhere by default.
     */
    public static volatile java.util.function.ToLongFunction<String> usesPerTool = id -> 0;

    // ---- working state ----

    /** Uses asked of each tool so far in this calculation (NEI's containerItemsCrafting, counted in uses). */
    protected final Map<String, Long> toolUses = new HashMap<>();
    /** The catalysts (recipe and item) already asked for in this walk. */
    private final Set<String> catalystTaken = new HashSet<>();

    protected final Map<String, Long> outputMultipliers = new HashMap<>();
    protected final List<Node> initialItems = new ArrayList<>();
    protected final List<Node> recipeIngredients = new ArrayList<>();
    protected final List<Node> recipeResults = new ArrayList<>();
    protected final Map<String, List<Node>> ingredientsByRecipe = new HashMap<>();
    protected final Map<String, List<Node>> resultsByRecipe = new HashMap<>();
    protected final Map<Node, Node> preferred = new IdentityHashMap<>();
    protected final Map<Node, Long> required = new IdentityHashMap<>();
    /** Item id to the positions in {@link #recipeResults} of the results that accept it, and each ingredient's matches. */
    private final Map<String, BitSet> resultsByOption = new HashMap<>();
    private final Map<Node, BitSet> resultMatches = new IdentityHashMap<>();

    /**
     * How many items {@link #refresh} may walk the NEI way before it switches to the merged walk. NEI walks every path
     * from an output down to the raw items, so a group whose recipes share ingredients (a modpack's end-game chain) walks
     * exponentially many items: millions, which froze the game. The merged walk visits each recipe once.
     */
    public static final int STEP_BUDGET = 20_000;

    /** The limit {@link #refresh} uses; tests lower it. */
    protected int stepBudget = STEP_BUDGET;
    /** True when the last {@link #refresh} used the merged walk (see {@link #STEP_BUDGET}). */
    protected boolean merged;
    private int steps;

    /** Thrown when the NEI walk passes {@link #stepBudget}. No stack trace: it is caught right away. */
    private static final class TooLarge extends RuntimeException {

        TooLarge() {
            super(null, null, false, false);
        }
    }

    private static final TooLarge TOO_LARGE = new TooLarge();

    protected ChainMath() {}

    /** True when the group was too large to walk every path and each recipe was worked out once instead. */
    public boolean isMerged() {
        return merged;
    }

    /** Calculates the chain of the given items (all the items of one group, in list order). */
    public static ChainMath of(List<BookmarkGrid.Item> items) {
        return of(items, Set.of());
    }

    /** @param collapsed recipes the player folded (NEI's {@code collapsedRecipes}); see {@link #shadows}. */
    public static ChainMath of(List<BookmarkGrid.Item> items, Set<String> collapsed) {
        // a recipe held twice (two groups merged) counts once: the later copies of its items share the first one's numbers
        final Map<String, BookmarkGrid.Item> first = new HashMap<>();
        final Map<BookmarkGrid.Item, BookmarkGrid.Item> copies = new java.util.IdentityHashMap<>();
        List<BookmarkGrid.Item> unique = items;
        for (BookmarkGrid.Item item : items) {
            if (item.recipeId == null || item.type == 0) continue;
            final BookmarkGrid.Item kept = first.putIfAbsent(item.type + "|" + item.recipeId + "|" + item.id, item);
            if (kept != null) copies.put(item, kept);
        }
        if (!copies.isEmpty()) {
            unique = new java.util.ArrayList<>(items);
            unique.removeIf(copies::containsKey);
        }
        final ChainMath m = new ChainMath();
        m.build(unique, collapsed);
        m.refresh();
        m.fill(unique);
        if (!collapsed.isEmpty()) m.collapse(unique, collapsed);
        for (Map.Entry<BookmarkGrid.Item, BookmarkGrid.Item> e : copies.entrySet()) {
            final Calc c = m.calc.get(e.getValue());
            if (c != null) m.calc.put(e.getKey(), c);
        }
        return m;
    }

    protected void build(List<BookmarkGrid.Item> items) {
        build(items, Set.of());
    }

    protected void build(List<BookmarkGrid.Item> items, Set<String> collapsed) {
        final Map<String, Long> multipliers = new HashMap<>();

        for (BookmarkGrid.Item item : items) {
            final long mult = item.factor <= 0 || item.chanced ? 0 : item.amount / item.factor;
            if (item.recipeId == null || item.type == 0) {
                initialItems.add(new Node(item, mult));
            } else if (item.type == 2) {
                recipeIngredients.add(new Node(item, 0));
            } else {
                recipeResults.add(new Node(item, 0));
                multipliers.merge(item.recipeId, mult, Math::max);
            }
        }

        rebuildRecipeIndex();

        for (Map.Entry<String, Long> entry : multipliers.entrySet()) {
            // a collapsed recipe is always an output recipe, so everything below it is worked out for it alone
            if (entry.getValue() > 1 || collapsed.contains(entry.getKey())) {
                collectPreferred(entry.getKey(), preferred, new HashSet<>());
                removeLoop(entry.getKey(), preferred);
                outputMultipliers.put(entry.getKey(), entry.getValue());
            }
        }

        while (true) {
            Overlay maxReference = null;
            String maxRecipe = null;
            long maxMultiplier = 0;
            int maxDepth = 0;
            final Set<String> middle = recipesOf(preferred);

            for (Map.Entry<String, Long> entry : multipliers.entrySet()) {
                final String recipeId = entry.getKey();
                if (!outputMultipliers.containsKey(recipeId) && !middle.contains(recipeId)) {
                    // NEI copies the whole map for every candidate: an overlay gives the same answers without the copy
                    final Overlay references = new Overlay(preferred);
                    collectPreferred(recipeId, references, new HashSet<>());
                    removeLoop(recipeId, references);
                    final int depth = maxDepth(recipeId, references, new HashMap<>());

                    if (maxDepth < depth || maxDepth == depth && entry.getValue() > maxMultiplier) {
                        maxMultiplier = entry.getValue();
                        maxReference = references;
                        maxRecipe = recipeId;
                        maxDepth = depth;
                    }
                }
            }

            if (maxReference == null || maxReference.isEmpty()) break;

            // the links the candidate's walk cut are only cut in its copy, as in NEI: just its new links are taken over
            preferred.putAll(maxReference.added);
            outputMultipliers.put(maxRecipe, multipliers.get(maxRecipe));
        }

        final Set<String> middle = recipesOf(preferred);
        for (Map.Entry<String, Long> entry : multipliers.entrySet()) {
            final String recipeId = entry.getKey();
            final boolean isOutput = outputMultipliers.containsKey(recipeId);
            final boolean inMiddle = middle.contains(recipeId);

            if (!isOutput && !inMiddle) {
                outputMultipliers.put(recipeId, entry.getValue());
            } else if (isOutput && inMiddle) {
                outputMultipliers.put(recipeId, Math.max(0, entry.getValue() - 1));
            }
        }
    }

    private static Set<String> recipesOf(Map<Node, Node> prefs) {
        final Set<String> out = new HashSet<>();
        for (Node n : prefs.values()) out.add(n.recipe);
        return out;
    }

    /**
     * A map that reads like a copy of {@code base} with some links added and some removed, without copying it. Only
     * what {@link #collectPreferred}, {@link #removeLoop} and {@link #maxDepth} use is backed by real work.
     */
    private static final class Overlay extends AbstractMap<Node, Node> {

        final Map<Node, Node> base;
        final Map<Node, Node> added = new IdentityHashMap<>();
        final Set<Node> removed = Collections.newSetFromMap(new IdentityHashMap<>());

        Overlay(Map<Node, Node> base) {
            this.base = base;
        }

        @Override
        public Node get(Object key) {
            if (added.containsKey(key)) return added.get(key);
            return removed.contains(key) ? null : base.get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            return added.containsKey(key) || !removed.contains(key) && base.containsKey(key);
        }

        @Override
        public Node put(Node key, Node value) {
            final Node old = get(key);
            added.put(key, value);
            removed.remove(key);
            return old;
        }

        @Override
        public Node remove(Object key) {
            final Node old = get(key);
            added.remove(key);
            if (base.containsKey(key)) removed.add((Node) key);
            return old;
        }

        @Override
        public boolean isEmpty() {
            return added.isEmpty() && removed.size() == base.size();
        }

        @Override
        public Set<Entry<Node, Node>> entrySet() {
            final Map<Node, Node> copy = new IdentityHashMap<>(base);
            for (Node n : removed) copy.remove(n);
            copy.putAll(added);
            return copy.entrySet();
        }
    }

    private void rebuildRecipeIndex() {
        ingredientsByRecipe.clear();
        resultsByRecipe.clear();
        for (Node n : recipeIngredients) ingredientsByRecipe.computeIfAbsent(n.recipe, k -> new ArrayList<>()).add(n);
        for (Node n : recipeResults) resultsByRecipe.computeIfAbsent(n.recipe, k -> new ArrayList<>()).add(n);

        resultsByOption.clear();
        resultMatches.clear();
        for (int i = 0; i < recipeResults.size(); i++) {
            for (String o : recipeResults.get(i).options) resultsByOption.computeIfAbsent(o, k -> new BitSet()).set(i);
        }
    }

    /**
     * The results that share an item with {@code ingr} ({@link Node#containsItems}), as positions in
     * {@link #recipeResults}, in list order. Looked up instead of testing every result: a large group has thousands.
     */
    private BitSet matchingResults(Node ingr) {
        return resultMatches.computeIfAbsent(ingr, k -> {
            final BitSet set = new BitSet();
            for (String o : k.options) {
                final BitSet hits = resultsByOption.get(o);
                if (hits != null) set.or(hits);
            }
            return set;
        });
    }

    private void collectPreferred(String recipeId, Map<Node, Node> prefs, Set<String> visited) {
        visited.add(recipeId);

        for (Node ingr : ingredientsByRecipe.getOrDefault(recipeId, Collections.emptyList())) {
            if (!ingr.emptyFactor() && !prefs.containsKey(ingr)) {
                // NEI: a result that is the shown item goes first; failing that, a result that is another item the slot
                // accepts (birch planks for a chest shown with oak planks). The largest wins, the first on a tie.
                Node same = null;
                Node other = null;

                final BitSet matches = matchingResults(ingr);
                for (int i = matches.nextSetBit(0); i >= 0; i = matches.nextSetBit(i + 1)) {
                    final Node item = recipeResults.get(i);
                    if (item.chanced || item.emptyFactor() || visited.contains(item.recipe)) continue;
                    if (item.id.equals(ingr.id)) {
                        if (same == null || item.amount(1) > same.amount(1)) same = item;
                    } else if (other == null || item.amount(1) > other.amount(1)) {
                        other = item;
                    }
                }

                final Node pref = same != null ? same : other;
                if (pref != null) {
                    prefs.put(ingr, pref);
                    collectPreferred(pref.recipe, prefs, visited);
                }
            }
        }

        visited.remove(recipeId);
    }

    /** How deep the recipes below {@code recipeId} go. Memoized: a recipe shared by many others is counted once. */
    private int maxDepth(String recipeId, Map<Node, Node> prefs, Map<String, Integer> memo) {
        final Integer known = memo.get(recipeId);
        if (known != null) return known;
        memo.put(recipeId, 0); // a loop left in prefs ends here instead of recursing forever

        int max = 0;
        // the links of this recipe are those of its ingredients (NEI scans every link for them)
        for (Node ingr : ingredientsByRecipe.getOrDefault(recipeId, Collections.emptyList())) {
            final Node pref = ingr.emptyFactor() ? null : prefs.get(ingr);
            if (pref != null) max = Math.max(max, maxDepth(pref.recipe, prefs, memo) + 1);
        }
        memo.put(recipeId, max);
        return max;
    }

    /** Drops every preferred link that leads back to a recipe on the way down from {@code recipeId}. */
    private void removeLoop(String recipeId, Map<Node, Node> prefs) {
        removeLoop(recipeId, prefs, new HashSet<>(), new HashSet<>());
    }

    /**
     * NEI walks every path here, which takes exponential time once recipes share ingredients. A recipe is walked once
     * instead, and that cuts the same links: when a recipe is done, nothing it still reaches is on the path (a link into
     * the path would have been cut), so everything it reaches is done too, and the path only ever holds recipes that are
     * not done yet. Walking a done recipe again could therefore never find a link into the path.
     */
    private void removeLoop(String recipeId, Map<Node, Node> prefs, Set<String> path, Set<String> done) {
        if (done.contains(recipeId)) return;
        path.add(recipeId);

        for (Node ingr : ingredientsByRecipe.getOrDefault(recipeId, Collections.emptyList())) {
            if (!ingr.emptyFactor() && prefs.containsKey(ingr)) {
                final Node pref = prefs.get(ingr);
                if (path.contains(pref.recipe)) prefs.remove(ingr);
                else removeLoop(pref.recipe, prefs, path, done);
            }
        }

        path.remove(recipeId);
        done.add(recipeId);
    }

    private List<String> processingOrder() {
        if (outputMultipliers.size() <= 1) return new ArrayList<>(outputMultipliers.keySet());

        final Map<String, Set<String>> dependents = new HashMap<>();
        final Map<String, Integer> inDegree = new HashMap<>();
        for (String r : outputMultipliers.keySet()) inDegree.put(r, 0);

        for (String r : outputMultipliers.keySet()) {
            final Set<String> deps = new HashSet<>();
            collectBoxDependencies(r, r, deps, new HashSet<>());
            dependents.put(r, deps);
            for (String d : deps) inDegree.merge(d, 1, Integer::sum);
        }

        final List<String> order = new ArrayList<>();
        final ArrayDeque<String> queue = new ArrayDeque<>();
        for (String r : outputMultipliers.keySet()) if (inDegree.get(r) == 0) queue.add(r);

        while (!queue.isEmpty()) {
            final String r = queue.poll();
            order.add(r);
            for (String d : dependents.getOrDefault(r, Collections.emptySet())) {
                if (inDegree.merge(d, -1, Integer::sum) == 0) queue.add(d);
            }
        }

        if (order.size() != outputMultipliers.size()) {
            for (String r : outputMultipliers.keySet()) if (!order.contains(r)) order.add(r);
        }
        return order;
    }

    private void collectBoxDependencies(String boxId, String current, Set<String> deps, Set<String> visited) {
        if (!visited.add(current)) return;

        for (Node ingr : ingredientsByRecipe.getOrDefault(current, Collections.emptyList())) {
            if (ingr.emptyFactor()) continue;
            final Node pref = preferred.get(ingr);
            if (pref == null) continue;

            if (outputMultipliers.containsKey(pref.recipe) && !pref.recipe.equals(boxId)) deps.add(pref.recipe);
            else collectBoxDependencies(boxId, pref.recipe, deps, visited);
        }
        // visited is kept: deps is the union of everything reached, so a recipe needs walking only once per box
    }

    protected boolean isForeignBoxBoundary(Node ingr) {
        final Node pref = preferred.get(ingr);
        return pref != null && ingr.type != 1 && outputMultipliers.containsKey(pref.recipe);
    }

    protected void refresh() {
        merged = false;
        try {
            walk();
        } catch (TooLarge e) {
            merged = true;
            walk();
        }
    }

    /** Counts one item of the NEI walk; past {@link #stepBudget} the walk is started again, merged. */
    protected void countStep() {
        if (!merged && ++steps > stepBudget) throw TOO_LARGE;
    }

    /** Called before each walk: subclasses clear what they recorded during the previous (abandoned) one. */
    protected void resetWalk() {}

    private void walk() {
        steps = 0;
        resetWalk();
        for (Node n : recipeIngredients) n.multiplier = 0;
        for (Node n : recipeResults) n.multiplier = 0;
        preferred.clear();
        required.clear();
        toolUses.clear();
        catalystTaken.clear();

        for (String recipeId : outputMultipliers.keySet()) {
            collectPreferred(recipeId, preferred, new HashSet<>());
            removeLoop(recipeId, preferred);
        }

        for (String recipeId : processingOrder()) {
            final long prefMultiplier = outputMultipliers.get(recipeId);

            for (Node pref : resultsByRecipe.getOrDefault(recipeId, Collections.emptyList())) {
                if (pref.emptyFactor() || pref.chanced) continue;

                preferred.put(pref, pref);
                if (merged) calculateMerged(pref, prefMultiplier);
                else calculateSuitableRecipe(pref, prefMultiplier, new ArrayList<>());
                preferred.remove(pref);
            }
        }

        for (Node pref : recipeResults) {
            if (!pref.chanced && !pref.emptyFactor() && outputMultipliers.containsKey(pref.recipe) && required.containsKey(pref)) {
                final long prefAmount = pref.amount(outputMultipliers.get(pref.recipe));
                required.put(pref, required.get(pref) - prefAmount);
            }
        }
    }

    protected void calculateSuitableRecipe(Node ingr, long ingrMultiplier, List<String> visited) {
        countStep();
        final Node pref = preferred.get(ingr);
        takeStep(ingr, pref, ingrMultiplier);

        if (pref != null && !isForeignBoxBoundary(ingr) && !visited.contains(pref.recipe)) {
            final long multiplier = moreRuns(pref);

            if (multiplier > 0) {
                addShift(pref.recipe, multiplier);
                visited.add(pref.recipe);
                prepareIngredients(pref.recipe, multiplier, visited);
                visited.remove(pref.recipe);
            }
        }
    }

    /** How many more times {@code pref}'s recipe has to run for what is now required of it. */
    private long moreRuns(Node pref) {
        return Math.max(0, pref.multiplierFromAmount(required.get(pref)) - pref.multiplier);
    }

    /** One item of the walk: the player's stock is used first, the rest is required of the recipe that makes it. */
    private void takeStep(Node ingr, Node pref, long ingrMultiplier) {
        long ingrAmount = ingr.amount(ingrMultiplier);
        // a catalyst is needed once for the recipe, however many ways the walk comes to it
        if (ingr.catalyst && ingrAmount > 0 && !catalystTaken.add(ingr.recipe + '\0' + ingr.id)) ingrAmount = 0;
        final long requested = ingrAmount;
        long inventoryAmount = 0;

        // a tool that stays in the grid and that a recipe of the chain makes: these uses join the ones already asked of
        // it, and the recipe makes only the tools the new total needs on top of the old one. (A tool nothing in the chain
        // makes stays in uses: the panel shows it as the durability it takes.)
        final long perTool = ingrAmount > 0 && pref != null && ingr.type != 1 ? usesPerTool.applyAsLong(pref.id) : 0;
        if (perTool > 0) {
            final long before = toolUses.getOrDefault(pref.id, 0L);
            final long after = before + ingrAmount;
            toolUses.put(pref.id, after);
            ingrAmount = tools(after, perTool) - tools(before, perTool);
        }

        // what the player already has (plain items of the group) is used up first
        if (ingrAmount > 0) {
            for (Node item : initialItems) {
                if (item.containsItems(ingr)) {
                    final long left = addRequired(item, ingrAmount, item.amount());
                    inventoryAmount += ingrAmount - left;
                    if ((ingrAmount = left) == 0) break;
                }
            }
        }

        final Node producer = pref != null ? pref : ingr;
        final long beforeShift = required.getOrDefault(producer, 0L);
        addRequired(producer, ingrAmount, Long.MAX_VALUE);

        calculationStepTrigger(ingr, pref, requested, 0, inventoryAmount, ingrAmount,
                required.getOrDefault(producer, 0L) - beforeShift);
    }

    // ---- the merged walk ----

    /**
     * The walk of {@link #calculateSuitableRecipe} for one output, with each recipe expanded once: the recipes below
     * {@code root} are taken in an order where every recipe comes after all the recipes that use it, so by the time a
     * recipe is reached everything it must make is known and its ingredients are asked for once, for all its runs. The
     * totals are those of the NEI walk (its runs add up the same way); only the per-path split is gone. A link back up
     * the chain (a loop) is not followed, as in NEI.
     */
    private void calculateMerged(Node root, long multiplier) {
        final Set<Node> loops = Collections.newSetFromMap(new IdentityHashMap<>());
        final List<String> order = mergedOrder(root.recipe, loops);
        final Map<String, Long> pending = new HashMap<>();

        takeStep(root, root, multiplier);
        final long rootRuns = moreRuns(root);
        if (rootRuns > 0) {
            addShift(root.recipe, rootRuns);
            pending.put(root.recipe, rootRuns);
        }

        for (String recipe : order) {
            final long runs = pending.getOrDefault(recipe, 0L);
            if (runs <= 0) continue;

            mergedExpand(recipe, true);
            for (Node item : ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList())) {
                if (item.emptyFactor()) continue;
                final Node pref = preferred.get(item);
                takeStep(item, pref, runs);

                if (pref != null && !isForeignBoxBoundary(item) && !loops.contains(item)) {
                    final long more = moreRuns(pref);
                    if (more > 0) {
                        addShift(pref.recipe, more);
                        pending.merge(pref.recipe, more, Long::sum);
                    }
                }
            }
            mergedExpand(recipe, false);
        }
    }

    /** Called around the ingredients of a recipe in the merged walk: {@code start} true before them, false after. */
    protected void mergedExpand(String recipe, boolean start) {}

    /** The recipes below {@code rootRecipe}, users before what they use; links that close a loop go into {@code loops}. */
    private List<String> mergedOrder(String rootRecipe, Set<Node> loops) {
        final List<String> post = new ArrayList<>();
        final Set<String> onPath = new HashSet<>();
        final Set<String> finished = new HashSet<>();
        // iterative depth-first search: deep chains must not overflow the stack
        final ArrayDeque<Object[]> stack = new ArrayDeque<>();
        stack.push(new Object[] { rootRecipe, 0 });
        onPath.add(rootRecipe);

        while (!stack.isEmpty()) {
            final Object[] top = stack.peek();
            final String recipe = (String) top[0];
            final List<Node> ingrs = ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList());
            int i = (Integer) top[1];

            String next = null;
            while (i < ingrs.size() && next == null) {
                final Node ingr = ingrs.get(i++);
                final Node pref = ingr.emptyFactor() ? null : preferred.get(ingr);
                if (pref == null || isForeignBoxBoundary(ingr)) continue;
                if (onPath.contains(pref.recipe)) loops.add(ingr);
                else if (!finished.contains(pref.recipe)) next = pref.recipe;
            }
            top[1] = i;

            if (next != null) {
                onPath.add(next);
                stack.push(new Object[] { next, 0 });
            } else {
                stack.pop();
                onPath.remove(recipe);
                finished.add(recipe);
                post.add(recipe);
            }
        }

        Collections.reverse(post);
        return post;
    }

    /** Tools needed for that many uses. */
    static long tools(long uses, long perTool) {
        return uses <= 0 ? 0 : perTool == Long.MAX_VALUE ? 1 : (uses + perTool - 1) / perTool;
    }

    /** NEI's {@code calculationStepTrigger}: called once for every item the calculation walks over. */
    protected void calculationStepTrigger(Node ingr, Node pref, long requested, long containerAmount,
            long inventoryAmount, long ingrAmount, long produced) {}

    protected void prepareIngredients(String recipeId, long multiplier, List<String> visited) {
        for (Node item : ingredientsByRecipe.getOrDefault(recipeId, Collections.emptyList())) {
            if (!item.emptyFactor()) calculateSuitableRecipe(item, multiplier, visited);
        }
    }

    /** Adds to what is required of {@code node}, up to {@code max}; returns what did not fit. */
    protected long addRequired(Node node, long amount, long max) {
        final long have = required.getOrDefault(node, 0L);
        final long add = Math.min(amount, max - have);
        required.put(node, have + add);
        return amount - add;
    }

    protected void addShift(String recipeId, long shift) {
        for (Node n : ingredientsByRecipe.getOrDefault(recipeId, Collections.emptyList())) n.multiplier += shift;
        for (Node n : resultsByRecipe.getOrDefault(recipeId, Collections.emptyList())) n.multiplier += shift;
    }

    // ---- what autocrafting needs ----

    /** How many times the recipe has to run (its results' multiplier, which already counts what the stock covers). */
    public long runs(String recipe) {
        long runs = 0;
        for (Node n : resultsByRecipe.getOrDefault(recipe, Collections.emptyList())) runs = Math.max(runs, n.multiplier);
        return runs;
    }

    /** The recipes in crafting order: a recipe comes after the recipes that make what it uses. */
    public List<String> craftOrder() {
        final List<String> out = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        for (String r : outputMultipliers.keySet().stream().sorted().toList()) order(r, seen, out);
        return out;
    }

    /** The recipe and every recipe below it (the ones that make what it uses, and so on). */
    public Set<String> dependencies(String recipe) {
        final Set<String> seen = new LinkedHashSet<>();
        order(recipe, seen, new ArrayList<>());
        return seen;
    }

    private void order(String recipe, Set<String> seen, List<String> out) {
        if (!seen.add(recipe)) return;
        for (Node ingr : ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList())) {
            final Node pref = ingr.emptyFactor() ? null : preferred.get(ingr);
            if (pref != null) order(pref.recipe, seen, out);
        }
        out.add(recipe);
    }

    // ---- RecipeChainDetails.refresh ----

    private void fill(List<BookmarkGrid.Item> items) {
        outputRecipes.addAll(outputMultipliers.keySet());
        for (Node p : preferred.values()) if (p != null && p.recipe != null) recipeInMiddle.add(p.recipe);

        for (Node n : initialItems) {
            calc.put(n.src, new Calc(n.src, n.multiplier, required.getOrDefault(n, 0L), Calc.INGREDIENT));
        }

        for (Node n : recipeResults) {
            final long amount = n.amount() - required.getOrDefault(n, 0L);
            final int type = outputMultipliers.containsKey(n.recipe) ? Calc.RESULT : Calc.REMAINDER;
            calc.put(n.src, new Calc(n.src, n.multiplier, amount, type));
        }

        for (Node n : recipeIngredients) {
            final Node pref = preferred.get(n);
            final long amount = pref != null && required.containsKey(pref) ? 0 : required.getOrDefault(n, n.amount());
            calc.put(n.src, new Calc(n.src, n.multiplier, amount, Calc.INGREDIENT));
        }

        for (BookmarkGrid.Item item : items) {
            final Calc c = calc.get(item);
            if (c == null) continue;
            final long real = item.factor <= 0 ? 0 : item.amount / item.factor;
            c.realMultiplier = item.recipeId != null && recipeInMiddle.contains(item.recipeId) ? Math.max(0, real - 1) : real;
        }
    }

    // ---- RecipeChainDetails.refresh, the collapsed-recipes branch ----

    private void collapse(List<BookmarkGrid.Item> items, Set<String> collapsedAll) {
        final Set<String> collapsed = new LinkedHashSet<>();
        for (String r : collapsedAll) if (resultsByRecipe.containsKey(r) || ingredientsByRecipe.containsKey(r)) collapsed.add(r);

        final Set<String> top = topLevelRecipes(collapsed);
        final Set<BookmarkGrid.Item> shown = Collections.newSetFromMap(new IdentityHashMap<>());

        for (String recipe : collapsed) {
            final Set<String> rels = relationsOf(recipe, top, new LinkedHashSet<>(List.of(recipe)));
            relations.put(recipe, rels);

            final List<Calc> entries = new ArrayList<>();
            final Map<String, Calc> byId = new LinkedHashMap<>();
            for (Calc c : collectItems(this, recipe, rels, top)) {
                final BookmarkGrid.Item it = c.item;
                final boolean own = it.type != 2 && recipe.equals(it.recipeId);
                if (it.type == 1 && !outputMultipliers.containsKey(it.recipeId)) c.type = Calc.REMAINDER;

                final Calc shown1;
                if (own) {
                    shown1 = c;
                    shown.add(it);
                    final long real = it.factor <= 0 ? 0 : it.amount / it.factor;
                    c.realMultiplier = recipeInMiddle.contains(recipe) ? Math.max(0, real - 1) : real;
                    calc.put(it, c);
                } else {
                    final BookmarkGrid.Item stand = new BookmarkGrid.Item(it.id, 0, it.groupId);
                    stand.type = it.type;
                    stand.recipeId = recipe;
                    stand.factor = it.factor;
                    stand.chanced = it.chanced;
                    stand.catalyst = it.catalyst;
                    stand.options = it.options;
                    shown1 = new Calc(stand, c.multiplier, c.shiftAmount, c.type);
                    calc.put(stand, shown1);
                }
                entries.add(shown1);
                byId.put(it.id, shown1);
            }

            // how many times each item's recipe really runs: a chain of just this recipe and what is folded into it
            final List<BookmarkGrid.Item> sub = new ArrayList<>();
            for (BookmarkGrid.Item item : items) {
                if (!rels.contains(item.recipeId)) continue;
                final BookmarkGrid.Item copy = new BookmarkGrid.Item(item.id, recipe.equals(item.recipeId) ? item.amount : 0,
                        item.groupId);
                copy.type = item.type;
                copy.recipeId = item.recipeId;
                copy.factor = item.factor;
                copy.chanced = item.chanced;
                copy.catalyst = item.catalyst;
                copy.options = item.options;
                sub.add(copy);
            }
            final ChainMath subMath = ChainMath.of(sub);
            for (Calc c : collectItems(subMath, recipe, rels, Set.of())) {
                final Calc target = byId.get(c.item.id);
                // the recipe's own results keep the multiplier worked out above
                if (target != null && !shown.contains(target.item)) {
                    target.realMultiplier = c.item.factor <= 0 ? 0 : (c.shiftAmount + c.item.factor - 1) / c.item.factor;
                }
            }

            // ItemSorter order: the item list is sorted by registry id here, so this is the same order
            entries.sort(Comparator.<Calc>comparingInt(c -> c.type).thenComparing(c -> c.item.id));
            shadows.put(recipe, entries);
        }

        for (Node n : recipeResults) hideUnlessShown(n, collapsed, top, shown);
        for (Node n : recipeIngredients) hideUnlessShown(n, collapsed, top, shown);
    }

    private void hideUnlessShown(Node n, Set<String> collapsed, Set<String> top, Set<BookmarkGrid.Item> shown) {
        if (!(top.contains(n.recipe) && !collapsed.contains(n.recipe)) && !shown.contains(n.src)) hidden.add(n.src);
    }

    /** The recipes that stay visible: outputs, and what is not made only for one collapsed recipe. */
    private Set<String> topLevelRecipes(Set<String> collapsed) {
        final Set<String> result = new HashSet<>(outputMultipliers.keySet());

        for (Node item : recipeResults) {
            if (result.contains(item.recipe)) continue;
            final Set<String> parents = parentsOf(item.recipe, new HashSet<>(), new HashSet<>(List.of(item.recipe)));
            if (parents.size() != 1 || parents.stream().noneMatch(collapsed::contains)) result.add(item.recipe);
        }
        return result;
    }

    /** The output recipes (or dead ends) that need {@code recipe}, through the recipes in between. */
    private Set<String> parentsOf(String recipe, Set<String> parents, Set<String> visited) {
        final Set<String> users = new HashSet<>();
        for (Map.Entry<Node, Node> e : preferred.entrySet()) {
            if (e.getValue() != null && recipe.equals(e.getValue().recipe)) users.add(e.getKey().recipe);
        }

        if (users.isEmpty()) {
            parents.add(recipe);
        } else {
            for (String user : users) {
                if (!visited.add(user)) continue;
                if (outputMultipliers.containsKey(user)) parents.add(user);
                else parentsOf(user, parents, visited);
            }
        }
        return parents;
    }

    private Set<String> relationsOf(String recipe, Set<String> top, Set<String> recipes) {
        for (Node item : recipeIngredients) {
            if (!item.recipe.equals(recipe)) continue;
            final Node pref = preferred.get(item);
            if (pref != null && !top.contains(pref.recipe) && recipes.add(pref.recipe)) relationsOf(pref.recipe, top, recipes);
        }
        return recipes;
    }

    /** NEI's {@code collectItems}: the results and raw ingredients of the recipes, merged per item. */
    private static List<Calc> collectItems(ChainMath m, String recipe, Set<String> rels, Set<String> top) {
        final Map<String, Calc> out = new LinkedHashMap<>();
        final Map<String, Long> multiplier = new HashMap<>();

        for (String rel : rels) {
            for (Node n : m.recipeResults) {
                if (!rel.equals(n.recipe)) continue;
                final long amount = n.amount() - m.required.getOrDefault(n, 0L);
                if (rel.equals(recipe)) {
                    multiplier.put(rel, n.multiplier);
                    append(out, n, Calc.RESULT, amount, n.amount());
                } else if (amount > 0) {
                    append(out, n, Calc.RESULT, amount, n.amount());
                }
            }

            for (Node n : m.recipeIngredients) {
                if (!rel.equals(n.recipe)) continue;
                final Node pref = m.preferred.get(n);
                final boolean supplied = m.required.containsKey(pref);
                final long amount = supplied ? 0 : m.required.getOrDefault(n, n.amount());
                final long ref = pref != null && !top.contains(pref.recipe) ? m.required.getOrDefault(pref, 0L) : 0;

                if (amount != 0 || n.amount() > ref && supplied || recipe.equals(n.recipe) && multiplier.getOrDefault(recipe, -1L) == 0) {
                    append(out, n, Calc.INGREDIENT, amount, n.amount() - ref);
                }
            }
        }
        return new ArrayList<>(out.values());
    }

    private static void append(Map<String, Calc> out, Node n, int type, long amount, long calculatedAmount) {
        final Calc c = out.computeIfAbsent(n.id, k -> new Calc(n.src, 0, 0, type));
        c.shiftAmount += amount;
        // the first item of that name decides the factor, as in NEI
        c.multiplier += c.item.factor <= 0 ? 0 : (calculatedAmount + c.item.factor - 1) / c.item.factor;
    }
}
