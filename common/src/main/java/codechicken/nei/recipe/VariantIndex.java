package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Recipes by item, and by variant where an item has real subtypes (a potion's contents, a tipped arrow's effect, an NTM
 * fluid icon's fluid). The variant is whatever JEI's subtype interpreter says tells two stacks of the item apart; ""
 * for a plain stack or an item without an interpreter, so damage, a name or enchantments on a tool never count.
 * <p>
 * A lookup of a variant finds the recipes that list that variant, and every recipe that lists the plain item in the same
 * place (a plain slot accepts every variant). A lookup without a variant finds every recipe of the item, as before this
 * index knew about variants. Plain Java (no game classes), so the unit tests can build one.
 * <p>
 * Built by one thread: all {@link #add} calls of one recipe come together, then {@link #finish} once. Read-only after.
 */
public final class VariantIndex<K, V> {

    private final Map<K, List<V>> any = new HashMap<>();
    /**
     * For an item that some recipe lists as variants: that recipe -> the variants it lists (by identity), with "" in the
     * set when the recipe lists the plain item too. A recipe missing here lists only the plain item.
     */
    private final Map<K, Map<V, Set<String>>> variants = new HashMap<>();

    // the recipe being added and what it listed so far
    private V current;
    private final List<K> currentPlain = new ArrayList<>();
    private final Map<K, Set<String>> currentVariants = new HashMap<>();

    /** Records that {@code view} lists {@code key}, as {@code variant} ("" or null for the plain item). */
    public void add(K key, String variant, V view) {
        if (view != current) flush();
        current = view;
        final List<V> list = any.computeIfAbsent(key, k -> new ArrayList<>());
        // the same recipe is added once per matching slot; consecutive duplicates are the same view
        if (list.isEmpty() || list.get(list.size() - 1) != view) list.add(view);
        if (variant == null || variant.isEmpty()) {
            if (currentPlain.isEmpty() || currentPlain.get(currentPlain.size() - 1) != key) currentPlain.add(key);
        } else {
            currentVariants.computeIfAbsent(key, k -> new HashSet<>()).add(variant);
        }
    }

    private void flush() {
        if (current != null && !currentVariants.isEmpty()) {
            for (Map.Entry<K, Set<String>> e : currentVariants.entrySet()) {
                // a plain slot too: the recipe matches every variant, except in an exact lookup
                if (currentPlain.contains(e.getKey())) e.getValue().add("");
                variants.computeIfAbsent(e.getKey(), k -> new IdentityHashMap<>()).put(current, e.getValue());
            }
        }
        current = null;
        currentPlain.clear();
        currentVariants.clear();
    }

    /** Ends the build: call once after the last {@link #add}. */
    public VariantIndex<K, V> finish() {
        flush();
        return this;
    }

    /** Every recipe that lists the item, in any variant. */
    public List<V> any(K key) {
        return any.getOrDefault(key, List.of());
    }

    /**
     * The recipes of one variant: those that list it, and those that list the plain item. With no variant ("" or null)
     * the same as {@link #any}.
     */
    public List<V> get(K key, String variant) {
        return get(key, variant, false);
    }

    /**
     * Like {@link #get(Object, String)}; {@code exact} leaves out the recipes that list only the plain item. For a stack
     * whose item merely carries something else (NEI's glass bottle carrying a bee or a chemical), the plain item is
     * another thing, not "any variant".
     */
    public List<V> get(K key, String variant, boolean exact) {
        final List<V> all = any(key);
        if (variant == null || variant.isEmpty()) return all;
        final Map<V, Set<String>> listedBy = variants.get(key);
        if (listedBy == null) return exact ? List.of() : all; // every recipe of the item lists only the plain item
        final List<V> out = new ArrayList<>();
        for (V v : all) if (matches(listedBy.get(v), variant, exact)) out.add(v);
        return out;
    }

    /** True if {@link #get} would find something; no list is made. */
    public boolean has(K key, String variant) {
        return has(key, variant, false);
    }

    public boolean has(K key, String variant, boolean exact) {
        final List<V> all = any(key);
        if (all.isEmpty() || variant == null || variant.isEmpty()) return !all.isEmpty();
        final Map<V, Set<String>> listedBy = variants.get(key);
        if (listedBy == null) return !exact;
        for (V v : all) if (matches(listedBy.get(v), variant, exact)) return true;
        return false;
    }

    private static boolean matches(Set<String> listed, String variant, boolean exact) {
        if (listed == null) return !exact; // only the plain item
        return listed.contains(variant) || !exact && listed.contains("");
    }

    /** Drops the recipes that match (the build drops result-only views once JEI has the full ones). */
    public void removeIf(Predicate<V> drop) {
        flush();
        for (List<V> list : any.values()) list.removeIf(drop);
        for (Map<V, Set<String>> m : variants.values()) m.keySet().removeIf(drop);
    }

    public Set<K> keys() {
        return any.keySet();
    }

    public Iterable<List<V>> lists() {
        return any.values();
    }

    /**
     * The variant to key a stack by: its subtype, or "" for an item in {@code shared}, whose variants all share one list
     * of recipes although JEI tells them apart (see {@link RecipeIndex#variantOf}).
     */
    public static <K> String variant(K item, String subtype, Set<K> shared) {
        return subtype == null || shared.contains(item) ? "" : subtype;
    }

    public static <K, V> VariantIndex<K, V> empty() {
        return new VariantIndex<>();
    }
}
