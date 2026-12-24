package codechicken.nei.unittest;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import codechicken.nei.ApiEvents;
import codechicken.nei.api.ItemFilter;
import codechicken.nei.api.RecipeId;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.search.SearchParser;
import codechicken.nei.search.SearchParser.Settings;

/**
 * The parts of the public API that run without the game: recipe ids, search providers in the parser, and the change
 * events. The screens, recipe window and bookmarks need a game and are checked by smoketest section 68.
 */
final class ApiTest {

    private ApiTest() {}

    static void run(Check c) {
        recipeIds(c);
        searchProviders(c);
        events(c);
    }

    private static void recipeIds(Check c) {
        final RecipeId id = new RecipeId("minecraft:stick", "1a2b_c");
        c.eq("id text", "minecraft:stick|1a2b_c", id.asString());
        c.eq("id round trip", id, RecipeId.parse(id.asString()));
        c.eq("id round trip with no result", new RecipeId("", "ff_1"), RecipeId.parse(new RecipeId("", "ff_1").asString()));
        c.eq("id of a fluid display item", new RecipeId("fluid:minecraft:water", "9_2"),
                RecipeId.parse("fluid:minecraft:water|9_2"));
        c.eq("null item is no result", "", new RecipeId(null, "k").item());
        c.isTrue("text without a bar is no id", RecipeId.parse("nothing") == null);
        c.isTrue("text with an empty key is no id", RecipeId.parse("minecraft:stick|") == null);
        c.isTrue("null is no id", RecipeId.parse(null) == null);
        c.isTrue("a key with a space is no id", RecipeId.parse("a|b c") == null);
        boolean threw = false;
        try {
            new RecipeId("x", "");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        c.isTrue("an empty key is refused", threw);
    }

    private static final Settings PLAIN = new Settings(0, 0, new int[] { SearchParser.PREFIX, SearchParser.PREFIX,
            SearchParser.PREFIX, SearchParser.PREFIX, SearchParser.NEVER }, false);
    private static final Settings EXPRESSION = new Settings(3, 0, new int[] { SearchParser.PREFIX, SearchParser.PREFIX,
            SearchParser.PREFIX, SearchParser.PREFIX, SearchParser.NEVER }, false);

    private static void searchProviders(Check c) {
        SearchParser.resetProviders();
        final ItemEntry iron = entry("minecraft:iron_ingot", "iron ingot");
        final ItemEntry stone = entry("minecraft:stone", "stone");

        // a made-up "pinyin": the first letter of each word
        final java.util.function.Function<java.util.function.Predicate<String>, ItemFilter> initials = m -> e -> {
            final StringBuilder sb = new StringBuilder();
            for (String w : e.name.split(" ")) sb.append(w.charAt(0));
            return m.test(sb.toString());
        };
        final SearchParser before = new SearchParser();
        c.isTrue("before: ~ is plain text, nothing matches", !before.parse("~ii", PLAIN).matches(iron));

        c.isTrue("a free prefix is added", SearchParser.addProvider('~', "Initials", 0xDDDDDD, initials));
        c.isFalse("the same prefix twice is refused", SearchParser.addProvider('~', "Again", 0xDDDDDD, initials));
        for (char taken : "@#&$%=".toCharArray()) {
            c.isFalse("NEI's own prefix " + taken + " is refused", SearchParser.addProvider(taken, "Mine", 0, initials));
        }
        for (char bad : "-!|<>^{}\"/ a7".toCharArray()) {
            c.isFalse("syntax character '" + bad + "' is refused", SearchParser.addProvider(bad, "Mine", 0, initials));
        }
        c.isFalse("no filter is refused", SearchParser.addProvider('?', "Mine", 0, null));

        // the parser that saw "~ii" before the provider existed gives the new answer (its cache is keyed by the provider count)
        c.isTrue("an old parser sees the new prefix", before.parse("~ii", PLAIN).matches(iron));
        final SearchParser parser = new SearchParser();
        c.isTrue("prefix finds a match", parser.parse("~ii", PLAIN).matches(iron));
        c.isFalse("prefix skips a non-match", parser.parse("~ii", PLAIN).matches(stone));
        c.isTrue("the words after the prefix are the matcher's text", parser.parse("~s", PLAIN).matches(stone));
        c.isTrue("negated", parser.parse("-~ii", PLAIN).matches(stone));
        c.isFalse("negated skips the match", parser.parse("-~ii", PLAIN).matches(iron));
        c.isTrue("with a name word", parser.parse("iron ~ii", PLAIN).matches(iron));
        c.isFalse("with a name word that does not match", parser.parse("stone ~ii", PLAIN).matches(iron));
        c.isTrue("Extended+ mode", parser.parse("~ii", EXPRESSION).matches(iron));
        c.isTrue("Extended+ mode, or", parser.parse("~ii|~s", EXPRESSION).matches(stone));
        c.isFalse("the prefix is not searched as a name", parser.parse("ii", PLAIN).matches(iron));

        final List<String> help = new ArrayList<>();
        for (SearchParser.PrefixHelp p : SearchParser.prefixHelp()) help.add(p.typed() + ":" + p.key());
        c.isTrue("the recipe search help lists the prefix with its name", help.contains("~:Initials"));

        final ItemEntry tie = entry("minecraft:iron_ingot", "\u94c1\u952d"); // iron ingot in Chinese
        final Settings pinyin = new Settings(0, 0, PLAIN.modes(), false, true);
        c.isFalse("pinyin off", parser.parse("tieding", PLAIN).matches(tie));
        c.isTrue("pinyin on", parser.parse("tieding", pinyin).matches(tie));
        c.isTrue("pinyin on: no index narrows the search", parser.plan("tieding", pinyin).expr() instanceof codechicken.nei.search.SearchIndex.All);
        c.isTrue("pinyin on: names in letters as before", parser.parse("iron", pinyin).matches(iron));
        c.isFalse("pinyin on: negated", parser.parse("-td", pinyin).matches(tie));
        c.isTrue("pinyin in Extended+", parser.parse("tied", new Settings(3, 0, PLAIN.modes(), false, true)).matches(tie));

        SearchParser.resetProviders();
        c.isFalse("reset drops the provider", new SearchParser().parse("~ii", PLAIN).matches(iron));
    }

    private static void events(Check c) {
        ApiEvents.reset();
        final List<String> searches = new ArrayList<>();
        final Runnable stop = ApiEvents.onSearch(searches::add);
        ApiEvents.searchChanged("iron");
        ApiEvents.searchChanged("iron");
        ApiEvents.searchChanged("iron ingot");
        ApiEvents.searchChanged(null);
        ApiEvents.searchChanged("");
        c.eq("search listener: only real changes", List.of("iron", "iron ingot", ""), searches);
        stop.run();
        ApiEvents.searchChanged("stone");
        c.eq("search listener: removed", 3, searches.size());

        // a listener that throws does not stop the next one
        ApiEvents.reset();
        final List<String> second = new ArrayList<>();
        ApiEvents.onSearch(s -> {
            throw new IllegalStateException("boom");
        });
        ApiEvents.onSearch(second::add);
        ApiEvents.searchChanged("a");
        c.eq("a failing listener does not stop the others", List.of("a"), second);

        ApiEvents.reset();
        final int[] runs = { 0 };
        final int[] fingerprint = { 7 };
        c.isFalse("no bookmark listener yet", ApiEvents.listensToBookmarks());
        final Runnable off = ApiEvents.onBookmarks(() -> runs[0]++, () -> fingerprint[0]);
        c.isTrue("bookmark listener registered", ApiEvents.listensToBookmarks());
        ApiEvents.bookmarksSaved(7);
        c.eq("bookmarks: a save with the same content fires nothing", 0, runs[0]);
        ApiEvents.bookmarksSaved(8);
        c.eq("bookmarks: a change fires", 1, runs[0]);
        ApiEvents.bookmarksSaved(8);
        c.eq("bookmarks: the same content again fires nothing", 1, runs[0]);
        ApiEvents.bookmarksSaved(7);
        c.eq("bookmarks: changing back fires", 2, runs[0]);
        off.run();
        ApiEvents.bookmarksSaved(9);
        c.eq("bookmarks: removed", 2, runs[0]);
        c.isFalse("no bookmark listener after removing", ApiEvents.listensToBookmarks());

        final int[] polled = { 0 };
        ApiEvents.onTick(() -> {
            polled[0]++;
            throw new IllegalStateException("must not be read while nobody listens");
        });
        c.eq("hover: not read while nobody listens", 0, polled[0]);
        ApiEvents.reset();
    }

    private static ItemEntry entry(String registryId, String name) {
        try {
            final Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            final sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
            final ItemEntry e = (ItemEntry) unsafe.allocateInstance(ItemEntry.class);
            set(e, "registryId", registryId);
            set(e, "name", name);
            set(e, "modId", "minecraft");
            set(e, "modName", "minecraft");
            set(e, "aliases", List.of());
            set(e, "tooltip", name + "\n");
            set(e, "tags", List.of());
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
}
