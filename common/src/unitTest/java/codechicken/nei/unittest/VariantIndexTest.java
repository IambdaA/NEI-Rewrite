package codechicken.nei.unittest;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import codechicken.nei.recipe.VariantIndex;

/**
 * The recipe index keyed by variant: only what a subtype interpreter reads makes a variant, a plain slot matches every
 * variant, and an item without an interpreter is looked up as before. A fake index: stacks are an item name and its
 * components, recipes are lists of stacks.
 */
final class VariantIndexTest {

    private VariantIndexTest() {}

    private record Stack(String item, Map<String, String> components) {

        static Stack of(String item, String... kv) {
            final java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
            for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
            return new Stack(item, m);
        }
    }

    /** A recipe: its name and the stacks of its slots (each slot a list of options). */
    private record Recipe(String name, List<List<Stack>> slots) {

        @Override
        public String toString() {
            return name;
        }
    }

    /** What JEI's interpreters would say: only potions and tipped arrows have one, reading their contents. */
    private static final Function<Stack, String> SUBTYPES = s -> switch (s.item()) {
        case "potion", "tipped_arrow" -> s.components().getOrDefault("contents", "");
        default -> "";
    };

    private static VariantIndex<String, Recipe> build(Function<Stack, String> subtypes, Recipe... recipes) {
        final VariantIndex<String, Recipe> index = new VariantIndex<>();
        for (Recipe r : recipes) {
            for (List<Stack> slot : r.slots()) for (Stack s : slot) index.add(s.item(), subtypes.apply(s), r);
        }
        return index.finish();
    }

    private static List<List<Stack>> slots(Stack... one) {
        final java.util.List<List<Stack>> out = new java.util.ArrayList<>();
        for (Stack s : one) out.add(List.of(s));
        return out;
    }

    static void run(Check c) {
        final Recipe bookshelf = new Recipe("enchanted book use", slots(Stack.of("enchanted_book"), Stack.of("paper")));
        final Recipe pickRepair = new Recipe("pickaxe repair", slots(Stack.of("iron_pickaxe"), Stack.of("iron_ingot")));
        final Recipe nameTag = new Recipe("sign use", slots(Stack.of("oak_sign"), Stack.of("stick")));
        final Recipe swift = new Recipe("swiftness brew", slots(Stack.of("potion", "contents", "awkward"),
                Stack.of("sugar"), Stack.of("potion", "contents", "swiftness")));
        final Recipe fire = new Recipe("fire resistance brew", slots(Stack.of("potion", "contents", "awkward"),
                Stack.of("magma_cream"), Stack.of("potion", "contents", "fire_resistance")));
        final Recipe anyPotion = new Recipe("any potion to arrows", slots(Stack.of("potion"), Stack.of("arrow"),
                Stack.of("tipped_arrow")));
        final Recipe swiftArrow = new Recipe("swiftness arrow", slots(Stack.of("potion", "contents", "swiftness"),
                Stack.of("arrow"), Stack.of("tipped_arrow", "contents", "swiftness")));
        final VariantIndex<String, Recipe> index = build(SUBTYPES, bookshelf, pickRepair, nameTag, swift, fire, anyPotion,
                swiftArrow);

        // stacks that differ from the plain item only by what no interpreter reads
        final Stack book = Stack.of("enchanted_book", "stored_enchantments", "sharpness 5");
        final Stack damaged = Stack.of("iron_pickaxe", "damage", "120");
        final Stack renamed = Stack.of("oak_sign", "custom_name", "Shop");
        c.eq("an enchanted book finds the plain book's recipes", List.of(bookshelf),
                index.get(book.item(), SUBTYPES.apply(book)));
        c.eq("a damaged tool finds the plain tool's recipes", List.of(pickRepair),
                index.get(damaged.item(), SUBTYPES.apply(damaged)));
        c.eq("a renamed item finds the plain item's recipes", List.of(nameTag),
                index.get(renamed.item(), SUBTYPES.apply(renamed)));

        // two potions with different contents
        final Stack swiftness = Stack.of("potion", "contents", "swiftness");
        final Stack fireRes = Stack.of("potion", "contents", "fire_resistance", "custom_name", "Lava drink");
        c.eq("swiftness: its own recipes and the plain-potion slot", List.of(swift, anyPotion, swiftArrow),
                index.get("potion", SUBTYPES.apply(swiftness)));
        c.eq("fire resistance: its own recipe and the plain-potion slot, a name changes nothing", List.of(fire, anyPotion),
                index.get("potion", SUBTYPES.apply(fireRes)));
        c.isTrue("has: swiftness", index.has("potion", "swiftness"));

        // a plain-item slot matches every variant, even one no recipe names
        c.eq("a potion no recipe names finds only the plain-potion slot", List.of(anyPotion), index.get("potion", "luck"));
        c.eq("a plain potion lookup finds every potion recipe", List.of(swift, fire, anyPotion, swiftArrow),
                index.get("potion", ""));
        c.eq("tipped arrow of swiftness", List.of(anyPotion, swiftArrow), index.get("tipped_arrow", "swiftness"));
        c.eq("tipped arrow of slowness: only the plain slot", List.of(anyPotion), index.get("tipped_arrow", "slowness"));

        // a variant with no recipe and no plain slot: nothing, so a click opens nothing
        final VariantIndex<String, Recipe> noPlain = build(SUBTYPES, swift, fire);
        c.eq("a variant without recipes finds nothing", List.of(), noPlain.get("potion", "luck"));
        c.isFalse("has: a variant without recipes", noPlain.has("potion", "luck"));
        c.isFalse("has: an item without recipes", noPlain.has("stone", ""));

        // without any interpreter (no JEI) every lookup is by item, as before
        final VariantIndex<String, Recipe> byItem = build(s -> "", bookshelf, swift, fire, anyPotion, swiftArrow);
        c.eq("no interpreter: the item's recipes whatever the stack", byItem.any("potion"), byItem.get("potion", ""));
        c.eq("no interpreter: same as any()", List.of(swift, fire, anyPotion, swiftArrow), byItem.get("potion", ""));
        c.eq("any() lists every variant", List.of(swift, fire, anyPotion, swiftArrow), index.any("potion"));

        // a recipe with the plain potion and a variant in different slots matches every variant
        final Recipe mixed = new Recipe("mixed", slots(Stack.of("potion"), Stack.of("potion", "contents", "swiftness")));
        final VariantIndex<String, Recipe> mixedIndex = build(SUBTYPES, mixed, fire);
        c.eq("a recipe with a plain slot of the item matches other variants", List.of(mixed),
                mixedIndex.get("potion", "luck"));

        // a slot cycling through variants lists each of them
        final Recipe cycling = new Recipe("cycling", List.of(List.of(Stack.of("potion", "contents", "swiftness"),
                Stack.of("potion", "contents", "leaping")), List.of(Stack.of("glass_bottle"))));
        final VariantIndex<String, Recipe> cycle = build(SUBTYPES, cycling, fire);
        c.eq("cycling slot: leaping", List.of(cycling), cycle.get("potion", "leaping"));
        c.eq("cycling slot: not fire resistance", List.of(fire), cycle.get("potion", "fire_resistance"));

        // enchanted books share one list (as in GTNH NEI), even with an interpreter that tells them apart
        final Function<Stack, String> withBooks = s -> s.item().equals("enchanted_book")
                ? s.components().getOrDefault("stored_enchantments", "") : SUBTYPES.apply(s);
        final java.util.Set<String> shared = java.util.Set.of("enchanted_book");
        final Function<Stack, String> keyed = s -> VariantIndex.variant(s.item(), withBooks.apply(s), shared);
        final Recipe makesMending = new Recipe("makes a mending book", slots(Stack.of("book"),
                Stack.of("enchanted_book", "stored_enchantments", "mending")));
        final VariantIndex<String, Recipe> books = build(keyed, makesMending, swift);
        final Stack sharpness = Stack.of("enchanted_book", "stored_enchantments", "sharpness 5");
        final Stack unbreaking = Stack.of("enchanted_book", "stored_enchantments", "unbreaking 3");
        c.eq("a sharpness book finds the recipe of a mending book", List.of(makesMending),
                books.get("enchanted_book", keyed.apply(sharpness)));
        c.eq("an unbreaking book finds the recipe of a mending book", List.of(makesMending),
                books.get("enchanted_book", keyed.apply(unbreaking)));
        c.eq("shared items don't change potions", List.of(swift), books.get("potion", keyed.apply(swiftness)));
        final VariantIndex<String, Recipe> unshared = build(withBooks, makesMending);
        c.eq("without the shared list a sharpness book would find nothing", List.of(),
                unshared.get("enchanted_book", withBooks.apply(sharpness)));

        // removeIf drops a recipe from both kinds of lookup
        final VariantIndex<String, Recipe> dropped = build(SUBTYPES, swift, fire, anyPotion);
        dropped.removeIf(r -> r == swift);
        c.eq("removeIf: swiftness keeps only the plain slot", List.of(anyPotion), dropped.get("potion", "swiftness"));
        c.eq("removeIf: any()", List.of(fire, anyPotion), dropped.any("potion"));

        // exact lookups: NEI's glass bottle carrying a bee. A plain bottle is another thing, not "any bee".
        final Recipe bottling = new Recipe("plain bottle", slots(Stack.of("glass_bottle")));
        final Recipe hive = new Recipe("diamond bee hive", slots(Stack.of("glass_bottle", "bee", "diamond")));
        final Recipe both = new Recipe("bottle and diamond bee", slots(Stack.of("glass_bottle"), Stack.of("glass_bottle", "bee", "diamond")));
        final Recipe gold = new Recipe("gold bee hive", slots(Stack.of("glass_bottle", "bee", "gold")));
        final Function<Stack, String> bees = s -> s.components().getOrDefault("bee", "");
        final VariantIndex<String, Recipe> carried = build(bees, bottling, hive, both, gold);
        c.eq("exact: the diamond bee's recipes only", List.of(hive, both), carried.get("glass_bottle", "diamond", true));
        c.eq("not exact: plain bottle slots match too", List.of(bottling, hive, both), carried.get("glass_bottle", "diamond", false));
        c.eq("exact: a bee no recipe lists finds nothing", List.of(), carried.get("glass_bottle", "iron", true));
        c.isTrue("exact: has() agrees for a listed bee", carried.has("glass_bottle", "gold", true));
        c.isTrue("exact: has() agrees for an unlisted bee", !carried.has("glass_bottle", "iron", true));
        final VariantIndex<String, Recipe> plainOnly = build(bees, bottling);
        c.eq("exact: an item listed only plain finds nothing", List.of(), plainOnly.get("glass_bottle", "diamond", true));
        c.isTrue("exact: has() is false there", !plainOnly.has("glass_bottle", "diamond", true));
        c.eq("a plain lookup still finds every recipe", List.of(bottling, hive, both, gold), carried.get("glass_bottle", "", true));

        // removeIf followed by more add() calls (RecipeIndex drops result-only vanilla views, then appends JEI views)
        final Recipe r1 = new Recipe("p1", slots(Stack.of("potion")));
        final Recipe r2 = new Recipe("s1", slots(Stack.of("potion", "contents", "swiftness")));
        final Recipe r3 = new Recipe("b1", slots(Stack.of("potion"), Stack.of("potion", "contents", "swiftness")));
        final Recipe r4 = new Recipe("f1", slots(Stack.of("potion", "contents", "fire_resistance")));
        final Recipe r5 = new Recipe("p2", slots(Stack.of("potion")));
        final Recipe r6 = new Recipe("s2", slots(Stack.of("potion", "contents", "swiftness")));
        final Recipe r7 = new Recipe("p3", slots(Stack.of("potion")));
        final Recipe r8 = new Recipe("b2", slots(Stack.of("potion"), Stack.of("potion", "contents", "swiftness")));
        final VariantIndex<String, Recipe> phased = new VariantIndex<>();
        for (Recipe r : List.of(r1, r2, r3, r4)) {
            for (List<Stack> slot : r.slots()) for (Stack s : slot) phased.add(s.item(), SUBTYPES.apply(s), r);
        }
        phased.removeIf(r -> r == r1 || r == r2); // drops earlier entries before external recipes arrive
        for (Recipe r : List.of(r5, r6, r7, r8)) {
            for (List<Stack> slot : r.slots()) for (Stack s : slot) phased.add(s.item(), SUBTYPES.apply(s), r);
        }
        phased.finish();
        c.eq("phased removeIf+add: swiftness non-exact keeps exact add order",
                List.of(r3, r5, r6, r7, r8), phased.get("potion", "swiftness", false));
        c.eq("phased removeIf+add: swiftness exact keeps exact add order",
                List.of(r3, r6, r8), phased.get("potion", "swiftness", true));
        c.eq("phased removeIf+add: fire_resistance non-exact keeps exact add order",
                List.of(r3, r4, r5, r7, r8), phased.get("potion", "fire_resistance", false));
        c.eq("phased removeIf+add: luck non-exact finds only plain slots in add order",
                List.of(r3, r5, r7, r8), phased.get("potion", "luck", false));
        c.eq("phased removeIf+add: any() keeps exact add order",
                List.of(r3, r4, r5, r6, r7, r8), phased.any("potion"));

        // plain-only before removeIf, promoted to variant after removeIf
        final VariantIndex<String, Recipe> latePromote = new VariantIndex<>();
        for (Recipe r : List.of(r1, r5)) {
            for (List<Stack> slot : r.slots()) for (Stack s : slot) latePromote.add(s.item(), SUBTYPES.apply(s), r);
        }
        latePromote.removeIf(r -> r == r1);
        for (Recipe r : List.of(r6, r7)) {
            for (List<Stack> slot : r.slots()) for (Stack s : slot) latePromote.add(s.item(), SUBTYPES.apply(s), r);
        }
        latePromote.finish();
        c.eq("late promote after removeIf: swiftness", List.of(r5, r6, r7), latePromote.get("potion", "swiftness", false));
        c.eq("late promote after removeIf: exact", List.of(r6), latePromote.get("potion", "swiftness", true));

        // variant first then plain in the same recipe, AND two variants without plain in the same recipe
        final Recipe vThenP = new Recipe("v-then-p", slots(Stack.of("potion", "contents", "swiftness"), Stack.of("potion")));
        final Recipe twoV = new Recipe("two-v", slots(Stack.of("potion", "contents", "swiftness"), Stack.of("potion", "contents", "leaping")));
        final VariantIndex<String, Recipe> orderings = build(SUBTYPES, vThenP, twoV);
        c.eq("variant-then-plain matches other variant via plain slot", List.of(vThenP), orderings.get("potion", "luck", false));
        c.eq("two variants without plain do not match unrelated variant", List.of(vThenP), orderings.get("potion", "fire_resistance", false));
        c.eq("two variants match both specific variants", List.of(vThenP, twoV), orderings.get("potion", "swiftness", true));
        c.eq("second specific variant matches only twoV in exact", List.of(twoV), orderings.get("potion", "leaping", true));

        // identity-keyed VariantIndex distinguishes two equal-but-distinct key objects
        final String keyA = new String("potion");
        final String keyB = new String("potion");
        final VariantIndex<String, Recipe> idIdx = VariantIndex.identity();
        idIdx.add(keyA, "swiftness", swift);
        idIdx.add(keyB, "fire_resistance", fire);
        idIdx.finish();
        c.eq("identity index: keyA has only swift", List.of(swift), idIdx.get(keyA, "swiftness", true));
        c.eq("identity index: keyA has no fire", List.of(), idIdx.get(keyA, "fire_resistance", true));
        c.eq("identity index: keyB has only fire", List.of(fire), idIdx.get(keyB, "fire_resistance", true));
        c.eq("identity index: keyB has no swift", List.of(), idIdx.get(keyB, "swiftness", true));
    }
}
