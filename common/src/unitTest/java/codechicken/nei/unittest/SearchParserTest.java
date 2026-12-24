package codechicken.nei.unittest;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import codechicken.nei.api.ItemFilter;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.search.SearchIndex;
import codechicken.nei.search.SearchParser;
import codechicken.nei.search.SearchParser.Settings;

/**
 * The item search syntax, through {@link SearchParser#parse(String, Settings)} (the settings are passed in, so the
 * config is not read). Four items are searched: their fields are set by reflection, because the real constructor needs
 * an {@code ItemStack}. The tooltip and tags are set too: their methods return the cached value when it is there.
 *
 * Not tested: the subset search ({@code %} with its subset tree, it reads the game's registries), the colours through
 * {@code colors(String)} (it reads the config), {@code escapedText}, and the old-format prefix redefinitions beyond
 * {@code %} and {@code @}.
 */
final class SearchParserTest {

    private static final int ALWAYS = SearchParser.ALWAYS;
    private static final int PREFIX = SearchParser.PREFIX;
    private static final int NEVER = SearchParser.NEVER;

    /** Pattern modes: Plain, Extended, Regex, Extended+. Space modes: AND, Space, AND-X. */
    private static final int PLAIN = 0;
    private static final int EXTENDED = 1;
    private static final int REGEX = 2;
    private static final int EXPRESSION = 3;
    private static final int SPACE_AS_TEXT = 1;

    /** The searched items, in the order the expected lists use. */
    private static final Map<String, ItemEntry> ITEMS = new LinkedHashMap<>();

    static {
        ITEMS.put("iron", entry("minecraft:iron_ingot", "iron ingot", "minecraft", "iron ingot\nmaterial\n",
                List.of("c:ingots", "c:ingots/iron"), List.of()));
        ITEMS.put("stone", entry("minecraft:stone", "stone", "minecraft", "stone\n",
                List.of("minecraft:base_stone_overworld"), List.of()));
        ITEMS.put("osmium", entry("mekanism:ingot_osmium", "osmium ingot", "mekanism", "osmium ingot\nuncommon\n",
                List.of("c:ingots"), List.of()));
        ITEMS.put("diamond", entry("minecraft:diamond", "diamond", "minecraft", "diamond\nrare\n",
                List.of("c:gems/diamond"), List.of("gem")));
    }

    /** The default settings for these tests: prefixes on for mod, tooltip, id and tag; subset off (no game). */
    private static final Settings BASE = settings(PLAIN, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false);

    private SearchParserTest() {}

    static void run(Check c) {
        emptyAndNames(c);
        prefixes(c);
        negation(c);
        quotes(c);
        orAndAnd(c);
        modes(c);
        expression(c);
        colours(c);
        formulas(c);
        indexedEquivalence(c);
    }

    /** Proves SearchIndex candidate pruning matches brute-force filtering identically across all modes and edge cases. */
    private static void indexedEquivalence(Check c) {
        final List<ItemEntry> corpus = new ArrayList<>(ITEMS.values());
        corpus.add(entry("gtceu:steel_plate", "steel plate", "gtceu", "steel plate\nfe\nhard metal\n",
                List.of("c:plates", "c:plates/steel"), List.of("sheet")));
        corpus.add(entry("create:brass_casing", "brass casing", "create", "brass casing\ndecorative block\n",
                List.of("create:casings", "c:storage_blocks"), List.of()));
        corpus.add(entry("mod:cafe_mug", "caf\u00e9 mug", "mod", "caf\u00e9 mug\nhot drink\n",
                List.of("mod:drinks"), List.of("coffee")));
        corpus.add(entry("ae2:fluix_crystal", "fluix crystal", "ae2", "fluix crystal\ncharged quartz\n",
                List.of("c:gems", "ae2:all_fluix"), List.of()));
        // Add 200 synthetic items so CSR trigram tables grow and exercise galloping intersection
        final String[] mats = { "iron", "copper", "tin", "gold", "silver", "lead", "nickel", "zinc", "titanium", "tungsten" };
        final String[] shapes = { "ingot", "plate", "dust", "gear", "rod", "wire", "bolt", "screw", "ring", "foil",
                "block", "nugget", "ore", "crushed", "purified", "pipe", "cable", "rotor", "turbine", "casing" };
        final String[] mods = { "minecraft", "gtceu", "mekanism", "create", "ae2" };
        for (int i = 0; i < 200; i++) {
            final String mat = mats[i % mats.length];
            final String shape = shapes[(i / mats.length) % shapes.length];
            final String mod = mods[i % mods.length];
            corpus.add(entry(mod + ":" + mat + "_" + shape, mat + " " + shape, mod,
                    mat + " " + shape + "\ntier " + (i % 5) + "\nmaterial " + mat + "\n",
                    List.of("c:" + shapes[(i / mats.length) % shapes.length] + "s", "c:" + mat),
                    i % 17 == 0 ? List.of("special_" + mat) : List.of()));
        }

        final SearchIndex index = new SearchIndex(corpus);
        index.warmTooltips();
        final SearchParser parser = new SearchParser();

        final Settings[] allSettings = {
            settings(PLAIN, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false),
            settings(EXTENDED, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false),
            settings(REGEX, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false),
            settings(EXPRESSION, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false),
            settings(PLAIN, SPACE_AS_TEXT, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false),
            settings(REGEX, 2, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false),
            settings(REGEX, 0, ALWAYS, ALWAYS, ALWAYS, ALWAYS, NEVER, false),
            settings(REGEX, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, true)
        };

        final String[] queries = {
            "", "iron", "iron ingot", "iron plate | copper gear", "@minecraft", "@gtceu plate",
            "@mekanism|@create", "#material", "#tier #iron", "#rare", "$c:ingots", "$c:plates",
            "&minecraft:iron", "&gtceu:steel_plate", "iron.*ingot", "^st.ne$", "iron?", "cop+er",
            "i[rx]on", "(iron|gold) ingot", "iron[", "caf\u00e9", "coffee", "special_gold",
            "iron*ingot", "r/^d/", "ingot -@minecraft", "-iron -copper", "{iron | diamond} @minecraft",
            "-{iron | osmium}", "\"iron ingot\"", "%minecraft", "@gtceu $c:ingots #tier",
            "a", "ir", "xyz_no_match", "@no_such_mod", "$no_such_tag", "#no_such_tip"
        };

        int checked = 0;
        int mismatches = 0;
        for (Settings st : allSettings) {
            for (String q : queries) {
                final SearchParser.Plan plan = parser.plan(q, st);
                final ItemFilter filter = plan.filter();
                final List<ItemEntry> brute = new ArrayList<>();
                for (ItemEntry e : corpus) if (filter.matches(e)) brute.add(e);

                final int[] cands = index.candidates(plan.expr());
                final List<ItemEntry> fast = new ArrayList<>();
                if (cands != null) {
                    for (int doc : cands) {
                        final ItemEntry e = corpus.get(doc);
                        if (filter.matches(e)) fast.add(e);
                    }
                } else {
                    for (ItemEntry e : corpus) if (filter.matches(e)) fast.add(e);
                }
                if (!brute.equals(fast)) {
                    mismatches++;
                    c.failWith("identical results for q='" + q + "' mode=" + st.pattern() + "/" + st.space(),
                            "brute=" + brute.size() + " fast=" + fast.size());
                }
                checked++;
            }
        }
        c.eq("SearchIndex matches brute-force across all " + checked + " mode/query pairs", 0, mismatches);

        // Verify pruning actually narrows candidates on the core queries
        final Settings regex = allSettings[2];
        c.isTrue("index prunes name search", index.candidates(parser.plan("iron", regex).expr()).length < corpus.size() / 4);
        c.isTrue("index prunes tooltip search", index.candidates(parser.plan("#rare", regex).expr()).length < 10);
        c.isTrue("index prunes mod search", index.candidates(parser.plan("@create", regex).expr()).length < corpus.size() / 3);
        c.isTrue("index prunes tag search", index.candidates(parser.plan("$c:gems/diamond", regex).expr()).length == 1);
        c.isTrue("index prunes regex search with required literals",
                index.candidates(parser.plan("iron.*ingot", regex).expr()).length < 10);

        // Verify unready tooltips safely fall back (no false negatives)
        final ItemEntry unready = entry("test:late", "late item", "test", null, List.of(), List.of());
        final SearchIndex partial = new SearchIndex(List.of(ITEMS.get("diamond"), unready));
        c.isTrue("unready tooltip index falls back to null candidates",
                partial.candidates(parser.plan("#rare", regex).expr()) == null);
    }

    /** {@code =}: the chemical formula lines of the tooltip, searched only after the prefix. */
    private static void formulas(Check c) {
        final ItemEntry hematite = entry("gtceu:hematite_dust", "hematite dust", "gtceu", "hematite dust\nfe2o3\n", List.of(), List.of());
        try {
            set(hematite, "formula", "fe2o3\n");
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
        final ItemFilter eq = new SearchParser().parse("=fe2o", BASE);
        c.isTrue("= finds a formula line", eq.matches(hematite));
        c.isFalse("= skips an item without a formula", eq.matches(ITEMS.get("iron")));
        c.isFalse("the formula is not searched without the prefix", new SearchParser().parse("fe2o3", BASE).matches(hematite));
        c.isTrue("= can be negated", new SearchParser().parse("-=fe2o", BASE).matches(ITEMS.get("iron")));
        c.isTrue("= in Extended+", new SearchParser().parse("=fe2o3", settings(EXPRESSION, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false)).matches(hematite));
    }

    private static Settings settings(int pattern, int space, int mod, int tooltip, int id, int tag, int subset,
            boolean old) {
        return new Settings(pattern, space, new int[] { mod, tooltip, id, tag, subset }, old);
    }

    /** An item for the search: fields set by reflection (the constructor needs a game ItemStack). */
    private static ItemEntry entry(String registryId, String name, String modId, String tooltip, List<String> tags,
            List<String> aliases) {
        try {
            final Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            final sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
            final ItemEntry e = (ItemEntry) unsafe.allocateInstance(ItemEntry.class);
            set(e, "registryId", registryId);
            set(e, "name", name);
            set(e, "modId", modId);
            set(e, "modName", modId);
            set(e, "aliases", aliases);
            set(e, "tooltip", tooltip);
            set(e, "tags", tags);
            set(e, "formula", "");
            return e;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void set(Object target, String field, Object value) throws ReflectiveOperationException {
        final Field f = target.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    /** The keys of the searched items that the search matches, in {@link #ITEMS} order. */
    private static List<String> hits(String text, Settings st) {
        final ItemFilter filter = new SearchParser().parse(text, st);
        final List<String> out = new ArrayList<>();
        for (Map.Entry<String, ItemEntry> e : ITEMS.entrySet()) {
            if (filter.matches(e.getValue())) out.add(e.getKey());
        }
        return out;
    }

    private static List<String> hits(String text) {
        return hits(text, BASE);
    }

    private static void emptyAndNames(Check c) {
        c.eq("empty search: everything", List.of("iron", "stone", "osmium", "diamond"), hits(""));
        c.eq("blank search: everything", List.of("iron", "stone", "osmium", "diamond"), hits("   "));
        c.eq("name: one word", List.of("iron"), hits("iron"));
        c.eq("name: case does not matter", List.of("iron"), hits("IRON"));
        c.eq("name: two words are both needed", List.of("iron"), hits("iron ingot"));
        c.eq("name: one word in several names", List.of("iron", "osmium"), hits("ingot"));
        c.eq("name: no match", List.of(), hits("nothing-here"));
        c.eq("name: an alias is searched too", List.of("diamond"), hits("gem"));
        c.eq("name: a bare prefix matches nothing", List.of(), hits("@"));
    }

    private static void prefixes(Check c) {
        c.eq("@ mod: the mod name", List.of("iron", "stone", "diamond"), hits("@minecraft"));
        c.eq("@ mod: another mod", List.of("osmium"), hits("@mekanism"));
        c.eq("@ mod combined with a name", List.of("iron", "diamond"), hits("@minecraft -stone"));
        c.eq("# tooltip: the text of the tooltip", List.of("diamond"), hits("#rare"));
        c.eq("# tooltip: with a name word that is not in the name", List.of(), hits("#diamond ingot"));
        c.eq("$ tag: the whole tag id", List.of("iron"), hits("$c:ingots/iron"));
        c.eq("$ tag: part of a tag id", List.of("iron", "osmium"), hits("$ingots"));
        c.eq("& id: the registry id", List.of("iron"), hits("&iron_ingot"));
        c.eq("& id: a namespace", List.of("iron", "stone", "diamond"), hits("&minecraft:"));
    }

    private static void negation(Check c) {
        c.eq("- not: removes the matches", List.of("stone", "diamond"), hits("-ingot"));
        c.eq("! not: the same as -", List.of("stone", "diamond"), hits("!ingot"));
        c.eq("not of a word that is in the same item", List.of(), hits("iron -iron"));
        c.eq("not of a prefixed word", List.of("osmium"), hits("ingot -@minecraft"));
    }

    private static void quotes(Check c) {
        c.eq("quotes: the space is part of the text", List.of("iron"), hits("\"iron ingot\""));
        c.eq("quotes: the words in another order do not match", List.of(), hits("\"ingot iron\""));
        c.eq("quotes: after a prefix", List.of("diamond"), hits("#\"rare\""));
    }

    private static void orAndAnd(Check c) {
        c.eq("| or: either side", List.of("iron", "osmium"), hits("iron | osmium"));
        c.eq("| or: no spaces", List.of("iron", "osmium"), hits("iron|osmium"));
        c.eq("space: and of the two words", List.of("iron"), hits("iron ingot"));
        c.eq("| binds looser than a space", List.of("iron", "stone"), hits("iron ingot | stone"));
    }

    private static void modes(Check c) {
        final Settings mod = settings(PLAIN, 0, ALWAYS, PREFIX, PREFIX, PREFIX, NEVER, false);
        c.eq("mod ALWAYS: a word without prefix searches mods", List.of("osmium"), hits("mekanism", mod));
        c.eq("mod PREFIX: a word without prefix ignores mods", List.of(), hits("mekanism"));
        c.eq("mod NEVER: @ is plain text", List.of(), hits("@minecraft", settings(PLAIN, 0, NEVER, PREFIX, PREFIX,
                PREFIX, NEVER, false)));

        final Settings tooltip = settings(PLAIN, 0, PREFIX, ALWAYS, PREFIX, PREFIX, NEVER, false);
        c.eq("tooltip ALWAYS: a word without prefix searches tooltips", List.of("diamond"), hits("rare", tooltip));
        c.eq("tooltip PREFIX: a word without prefix does not", List.of(), hits("rare"));

        final Settings tag = settings(PLAIN, 0, PREFIX, PREFIX, PREFIX, ALWAYS, NEVER, false);
        c.eq("tag ALWAYS: a tag part without prefix", List.of("iron"), hits("ingots/iron", tag));
        c.eq("tag PREFIX: the same without prefix", List.of(), hits("ingots/iron"));

        final Settings old = settings(PLAIN, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, true);
        c.eq("old format: % searches mod names", List.of("iron", "stone", "diamond"), hits("%minecraft", old));
        c.eq("old format: @ is the subset prefix (off here), so plain text", List.of(), hits("@minecraft", old));

        c.eq("subset NEVER: % is plain text", List.of(), hits("%minecraft"));

        final Settings space = settings(PLAIN, SPACE_AS_TEXT, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false);
        c.eq("space mode: the text 'iron ingot' as written", List.of("iron"), hits("iron ingot", space));
        c.eq("space mode: the words in another order do not match", List.of(), hits("ingot iron", space));
        c.eq("AND mode: the same words in another order match", List.of("iron"), hits("ingot iron"));

        final Settings extended = settings(EXTENDED, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false);
        c.eq("extended: * matches anything", List.of("iron"), hits("iron*ingot", extended));
        c.eq("extended: ? matches one character", List.of("stone"), hits("st?ne", extended));
        c.eq("extended: r/regex/", List.of("diamond"), hits("r/^d/", extended));
        c.eq("extended: a plain word", List.of("stone"), hits("stone", extended));

        final Settings regex = settings(REGEX, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false);
        c.eq("regex: anchors", List.of("stone"), hits("^st.ne$", regex));
        c.eq("regex: the same words with anchors", List.of("iron"), hits("^iron ingot$", regex));
    }

    private static void expression(Check c) {
        final Settings ex = settings(EXPRESSION, 0, PREFIX, PREFIX, PREFIX, PREFIX, NEVER, false);
        c.eq("expr: or", List.of("iron", "osmium"), hits("iron | osmium", ex));
        c.eq("expr: not", List.of("stone", "diamond"), hits("-ingot", ex));
        c.eq("expr: group with or", List.of("iron", "diamond"), hits("{iron | diamond}", ex));
        c.eq("expr: not of a group", List.of("stone", "diamond"), hits("-{iron | osmium}", ex));
        c.eq("expr: quotes", List.of("iron"), hits("\"iron ingot\"", ex));
        c.eq("expr: regex token", List.of("diamond"), hits("r/^d/", ex));
        c.eq("expr: prefixed token", List.of("osmium"), hits("@mekanism", ex));
        c.eq("expr: tooltip prefix", List.of("diamond"), hits("#rare", ex));
        c.eq("expr: space is and", List.of("iron", "diamond"), hits("@minecraft -stone", ex));
        // recipe clauses (< > ^) are not ported yet: change this check when they are
        c.eq("expr: a recipe clause makes it match nothing", List.of(), hits("<iron", ex));
        c.eq("expr: escaped text", List.of("iron"), hits("iron\\ ingot", ex));
    }

    /** colors(String) reads the config, so the private colouring helpers are called with explicit settings. */
    private static void colours(Check c) {
        final Settings all = settings(PLAIN, 0, PREFIX, PREFIX, PREFIX, PREFIX, PREFIX, false);
        final int lightPurple = 0xFF55FF;
        final int yellow = 0xFFFF55;
        final int gold = 0xFFAA00;
        final int blue = 0x5555FF;
        final int gray = 0xAAAAAA;
        final int aqua = 0x55FFFF;
        final int darkPurple = 0xAA00AA;
        final int green = 0x55FF55;

        final int[] mod = classicColours("@mod", all);
        c.eq("colour: @ is the mod colour", lightPurple, mod[0]);
        c.eq("colour: the mod text takes the prefix colour", lightPurple, mod[3]);
        c.eq("colour: plain text", -1, classicColours("iron", all)[0]);
        c.eq("colour: # is yellow", yellow, classicColours("#rare", all)[0]);
        c.eq("colour: # text is yellow too", yellow, classicColours("#rare", all)[4]);
        c.eq("colour: & is gold", gold, classicColours("&id", all)[0]);
        c.eq("colour: $ is aqua", aqua, classicColours("$tag", all)[0]);
        c.eq("colour: % is dark purple", darkPurple, classicColours("%sub", all)[0]);
        c.eq("colour: - is blue", blue, classicColours("-iron", all)[0]);
        c.eq("colour: text after - is plain", -1, classicColours("-iron", all)[1]);
        c.eq("colour: quotes are gold at the start", gold, classicColours("\"iron\"", all)[0]);
        c.eq("colour: quotes are gold at the end", gold, classicColours("\"iron\"", all)[5]);
        c.eq("colour: | is gray", gray, classicColours("iron|osmium", all)[4]);

        final int[] ex = expressionColours("{iron}", all);
        c.eq("colour expr: { is gray", gray, ex[0]);
        c.eq("colour expr: } is gray", gray, ex[5]);
        c.eq("colour expr: text in a group is plain", -1, ex[1]);
        c.eq("colour expr: @ is the mod colour", lightPurple, expressionColours("@mod iron", all)[0]);
        c.eq("colour expr: the word after @ takes its colour", lightPurple, expressionColours("@mod iron", all)[2]);
        c.eq("colour expr: text after the word is plain", -1, expressionColours("@mod iron", all)[5]);
        c.eq("colour expr: regex delimiters are aqua", aqua, expressionColours("r/ab/", all)[0]);
        c.eq("colour expr: regex content is plain", -1, expressionColours("r/ab/", all)[2]);
        c.eq("colour expr: quotes are gold", gold, expressionColours("\"x\"", all)[0]);
        c.eq("colour expr: <& is green", green, expressionColours("<&", all)[0]);
        c.eq("colour expr: - is blue", blue, expressionColours("-iron", all)[0]);
    }

    private static int[] classicColours(String text, Settings st) {
        return colouring("colorClassic", text, st);
    }

    private static int[] expressionColours(String text, Settings st) {
        return colouring("colorExpression", text, st);
    }

    private static int[] colouring(String method, String text, Settings st) {
        try {
            final Method m = SearchParser.class.getDeclaredMethod(method, String.class, Settings.class, int[].class);
            m.setAccessible(true);
            final int[] colors = new int[text.length()];
            Arrays.fill(colors, -1);
            m.invoke(null, text, st, colors);
            return colors;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
