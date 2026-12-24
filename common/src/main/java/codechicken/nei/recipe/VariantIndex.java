package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

    /**
     * Recipes paired with their monotonically increasing position in {@link #any}, so two lists (one variant's and the
     * plain-item list) merge back into exact add order in O(matches) without scanning unrelated variants.
     */
    private static final class Bucket<V> {
        final List<V> items = new ArrayList<>(4);
        int[] order = new int[4];

        void add(V view, int pos) {
            final int n = items.size();
            if (n == order.length) order = Arrays.copyOf(order, n << 1);
            items.add(view);
            order[n] = pos;
        }

        void removeIf(Predicate<V> drop) {
            int out = 0;
            for (int i = 0, n = items.size(); i < n; i++) {
                final V v = items.get(i);
                if (!drop.test(v)) {
                    if (out != i) {
                        items.set(out, v);
                        order[out] = order[i];
                    }
                    out++;
                }
            }
            while (items.size() > out) items.remove(items.size() - 1);
        }
    }

    /** Per-item variant buckets; only allocated for items that actually have variant recipes. */
    private static final class ByVariant<V> {
        final Bucket<V> plain = new Bucket<>();
        final Map<String, Bucket<V>> specific = new HashMap<>();
        int nextOrder;
    }

    private final Map<K, List<V>> any;
    private final Map<K, ByVariant<V>> byVariant;

    // the recipe being added and what it listed so far
    private V current;
    private final Set<K> currentPlain;
    private final Map<K, Set<String>> currentVariants;

    public VariantIndex() {
        this(false);
    }

    private VariantIndex(boolean identity) {
        if (identity) {
            this.any = new IdentityHashMap<>();
            this.byVariant = new IdentityHashMap<>();
            this.currentPlain = Collections.newSetFromMap(new IdentityHashMap<>());
            this.currentVariants = new IdentityHashMap<>();
        } else {
            this.any = new HashMap<>();
            this.byVariant = new HashMap<>();
            this.currentPlain = new HashSet<>();
            this.currentVariants = new HashMap<>();
        }
    }

    /** Creates an index keyed by object identity (ideal for registry singletons such as {@code Item}). */
    public static <K, V> VariantIndex<K, V> identity() {
        return new VariantIndex<>(true);
    }

    /** Records that {@code view} lists {@code key}, as {@code variant} ("" or null for the plain item). */
    public void add(K key, String variant, V view) {
        if (view != current) flush();
        current = view;
        final List<V> list = any.computeIfAbsent(key, k -> new ArrayList<>());
        // the same recipe is added once per matching slot; consecutive duplicates are the same view
        final boolean alreadyIn = !list.isEmpty() && list.get(list.size() - 1) == view;
        if (!alreadyIn) list.add(view);
        if (variant == null || variant.isEmpty()) {
            if ((!byVariant.isEmpty() && byVariant.containsKey(key))
                    || (!currentVariants.isEmpty() && currentVariants.containsKey(key))) {
                currentPlain.add(key);
            }
        } else {
            final Set<String> seen = currentVariants.get(key);
            if (seen == null) {
                // If this recipe already added the key without a variant entry, that earlier add was plain.
                if (alreadyIn) currentPlain.add(key);
                final Set<String> s = new HashSet<>(2);
                s.add(variant);
                currentVariants.put(key, s);
            } else {
                seen.add(variant);
            }
        }
    }

    private void flush() {
        if (current != null && (!currentVariants.isEmpty() || !currentPlain.isEmpty())) {
            // Keys where this recipe had variants: promote key to ByVariant if needed and record variant + plain slots.
            for (Map.Entry<K, Set<String>> e : currentVariants.entrySet()) {
                final K key = e.getKey();
                ByVariant<V> bv = byVariant.get(key);
                if (bv == null) {
                    bv = new ByVariant<>();
                    final List<V> list = any.get(key);
                    final int pos = list.size() - 1;
                    // All earlier recipes for this key had no variants (plain item only).
                    for (int i = 0; i < pos; i++) bv.plain.add(list.get(i), i);
                    bv.nextOrder = pos;
                    byVariant.put(key, bv);
                }
                final int ord = bv.nextOrder++;
                if (currentPlain.contains(key)) bv.plain.add(current, ord);
                for (String v : e.getValue()) {
                    bv.specific.computeIfAbsent(v, k -> new Bucket<>()).add(current, ord);
                }
            }
            // Keys where this recipe was plain-only, but earlier recipes already promoted the key to ByVariant.
            if (!currentPlain.isEmpty()) {
                for (K key : currentPlain) {
                    if (currentVariants.containsKey(key)) continue;
                    final ByVariant<V> bv = byVariant.get(key);
                    if (bv != null) bv.plain.add(current, bv.nextOrder++);
                }
                currentPlain.clear();
            }
            if (!currentVariants.isEmpty()) currentVariants.clear();
        }
        current = null;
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
        if (all.isEmpty() || variant == null || variant.isEmpty()) return all;
        final ByVariant<V> bv = byVariant.get(key);
        if (bv == null) return exact ? List.of() : all; // every recipe of the item lists only the plain item

        final Bucket<V> spec = bv.specific.get(variant);
        if (exact) return spec == null || spec.items.isEmpty() ? List.of() : spec.items;

        final Bucket<V> plain = bv.plain;
        if (spec == null || spec.items.isEmpty()) return plain.items.isEmpty() ? List.of() : plain.items;
        if (plain.items.isEmpty()) return spec.items;

        // Two-pointer merge by original add position (deduplicating recipes present in both buckets).
        final int sn = spec.items.size();
        final int pn = plain.items.size();
        final List<V> out = new ArrayList<>(sn + pn);
        int i = 0, j = 0;
        while (i < sn && j < pn) {
            final int so = spec.order[i];
            final int po = plain.order[j];
            if (so == po) {
                out.add(spec.items.get(i));
                i++;
                j++;
            } else if (so < po) {
                out.add(spec.items.get(i++));
            } else {
                out.add(plain.items.get(j++));
            }
        }
        while (i < sn) out.add(spec.items.get(i++));
        while (j < pn) out.add(plain.items.get(j++));
        return out;
    }

    /** True if {@link #get} would find something; no list is made. */
    public boolean has(K key, String variant) {
        return has(key, variant, false);
    }

    public boolean has(K key, String variant, boolean exact) {
        final List<V> all = any(key);
        if (all.isEmpty() || variant == null || variant.isEmpty()) return !all.isEmpty();
        final ByVariant<V> bv = byVariant.get(key);
        if (bv == null) return !exact;
        final Bucket<V> spec = bv.specific.get(variant);
        if (spec != null && !spec.items.isEmpty()) return true;
        return !exact && !bv.plain.items.isEmpty();
    }

    /** Drops the recipes that match (the build drops result-only views once JEI has the full ones). */
    public void removeIf(Predicate<V> drop) {
        flush();
        for (List<V> list : any.values()) list.removeIf(drop);
        for (ByVariant<V> bv : byVariant.values()) {
            bv.plain.removeIf(drop);
            for (Bucket<V> b : bv.specific.values()) b.removeIf(drop);
        }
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
