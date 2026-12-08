package codechicken.nei.unittest;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkPayload;

/** The chat link text of a bookmark group or of items: written, then read back by another grid. */
final class BookmarkPayloadTest {

    private BookmarkPayloadTest() {}

    static void run(Check c) {
        groupRoundTrip(c);
        itemsRoundTrip(c);
        existingItemsAreNotAddedTwice(c);
        itemLimit(c);
        amountsAreClamped(c);
        badLinesAreSkipped(c);
        labels(c);
    }

    /** "id|amount|type|recipe|factor|options" of an item, for comparing whole items in one check. */
    private static String describe(BookmarkGrid.Item i) {
        final String options = i.options == null ? "-" : String.join(",", i.options);
        return i.id + "|" + i.amount + "|" + i.type + "|" + i.recipeId + "|" + i.factor + "|" + options;
    }

    private static List<String> describeAll(List<BookmarkGrid.Item> items) {
        final List<String> out = new ArrayList<>();
        for (BookmarkGrid.Item i : items) out.add(describe(i));
        return out;
    }

    private static int countItemLines(String payload) {
        int n = 0;
        for (String line : payload.split("\n")) if (!line.startsWith("#")) n++;
        return n;
    }

    private static void groupRoundTrip(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        final BookmarkGrid.Group settings = new BookmarkGrid.Group(true);
        settings.crafting = true;
        settings.collapsed = true;
        settings.collapsedRecipes.add("r_chest");
        final int group = grid.addGroup(settings);

        final BookmarkGrid.Item chest = new BookmarkGrid.Item("minecraft:chest", 2, group);
        chest.type = 1;
        chest.recipeId = "r_chest";
        final BookmarkGrid.Item planks = new BookmarkGrid.Item("minecraft:oak_planks", 8, group);
        planks.type = 2;
        planks.recipeId = "r_chest";
        planks.factor = 4;
        planks.options = List.of("minecraft:oak_planks", "minecraft:spruce_planks");
        grid.items.add(chest);
        grid.items.add(planks);

        final String payload = BookmarkPayload.ofGroup(grid, group, "Chest chain");
        c.eq("group: label is read back", "Chest chain", BookmarkPayload.label(payload));
        c.eq("group: the settings line", true, payload.contains("#grp todo crafting collapsed\n"));
        c.eq("group: the folded recipe line", true, payload.contains("#collapse r_chest\n"));
        c.eq("group: one line per item, plus the header lines", 5, payload.split("\n").length);

        final BookmarkGrid other = new BookmarkGrid();
        final int added = BookmarkPayload.addTo(other, payload);
        c.eq("group: goes into a new group", true, added != BookmarkGrid.DEFAULT_GROUP_ID);
        final BookmarkGrid.Group read = other.group(added);
        c.eq("group: todo setting", true, read.todo);
        c.eq("group: crafting setting", true, read.crafting);
        c.eq("group: collapsed setting", true, read.collapsed);
        c.eq("group: folded recipes", Set.of("r_chest"), read.collapsedRecipes);
        c.eq("group: items as written",
                List.of("minecraft:chest|2|1|r_chest|1|-",
                        "minecraft:oak_planks|8|2|r_chest|4|minecraft:oak_planks,minecraft:spruce_planks"),
                describeAll(other.groupItems(added)));
        c.eq("group: writing it again gives the same text", payload,
                BookmarkPayload.ofGroup(other, added, "Chest chain"));
    }

    private static void itemsRoundTrip(Check c) {
        final List<BookmarkGrid.Item> items = new ArrayList<>();
        items.add(new BookmarkGrid.Item("minecraft:iron_ingot", 3, 0));
        final BookmarkGrid.Item chest = new BookmarkGrid.Item("minecraft:chest", 1, 0);
        chest.type = 1;
        chest.recipeId = "r_chest";
        items.add(chest);
        // a recipe needs a result and an ingredient in the group, or its items become plain items (BookmarkGrid.normalize)
        final BookmarkGrid.Item planks = new BookmarkGrid.Item("minecraft:oak_planks", 4, 0);
        planks.type = 2;
        planks.recipeId = "r_chest";
        planks.factor = 4;
        items.add(planks);

        final String payload = BookmarkPayload.ofItems(items, "Two things");
        c.eq("items: label", "Two things", BookmarkPayload.label(payload));
        c.eq("items: no group settings", false, payload.contains("#grp"));

        final BookmarkGrid other = new BookmarkGrid();
        c.eq("items: go to the default group", BookmarkGrid.DEFAULT_GROUP_ID, BookmarkPayload.addTo(other, payload));
        c.eq("items: all read back",
                List.of("minecraft:iron_ingot|3|0|null|1|-", "minecraft:chest|1|1|r_chest|1|-",
                        "minecraft:oak_planks|4|2|r_chest|4|-"),
                describeAll(other.items));
    }

    private static void existingItemsAreNotAddedTwice(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        grid.items.add(new BookmarkGrid.Item("minecraft:iron_ingot", 1, BookmarkGrid.DEFAULT_GROUP_ID));

        final List<BookmarkGrid.Item> items = new ArrayList<>();
        items.add(new BookmarkGrid.Item("minecraft:iron_ingot", 3, 0));
        items.add(new BookmarkGrid.Item("minecraft:gold_ingot", 1, 0));
        BookmarkPayload.addTo(grid, BookmarkPayload.ofItems(items, "Metals"));

        c.eq("existing: the plain item already in the grid is kept", 2, grid.items.size());
        c.eq("existing: and keeps its amount", 1, grid.items.get(0).amount);
        c.eq("existing: the new one is added", "minecraft:gold_ingot", grid.items.get(1).id);
    }

    private static void itemLimit(Check c) {
        final List<BookmarkGrid.Item> items = new ArrayList<>();
        for (int i = 0; i < 600; i++) items.add(new BookmarkGrid.Item("minecraft:item_" + i, 1, 0));
        final String payload = BookmarkPayload.ofItems(items, "Many");
        c.eq("limit: a payload holds at most 500 items", BookmarkPayload.MAX_ITEMS, countItemLines(payload));
        final BookmarkGrid other = new BookmarkGrid();
        BookmarkPayload.addTo(other, payload);
        c.eq("limit: the reader takes 500", 500, other.items.size());
    }

    private static void amountsAreClamped(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        BookmarkPayload.addTo(grid, "minecraft:stone 999999 0 - 1 -\n"
                + "minecraft:dirt 1 1 r 0 -\n"
                + "minecraft:sand 1 7 r 1 -\n"
                + "minecraft:gravel 1 2 - 1 -\n"
                + "minecraft:clay abc 0 - 1 -\n");
        final List<BookmarkGrid.Item> items = grid.items;
        c.eq("clamp: amount above the maximum", BookmarkGrid.MAX_AMOUNT, items.get(0).amount);
        c.eq("factor 0 stays 0 (the recipe does not use it up), as in NEI", 0, items.get(1).factor);
        c.eq("clamp: type above 2 becomes 2", 2, items.get(2).type);
        c.eq("clamp: no recipe makes a plain item", 0, items.get(3).type);
        c.eq("clamp: a number that is not one reads as 0", 0, items.get(4).amount);
    }

    private static void badLinesAreSkipped(Check c) {
        final BookmarkGrid grid = new BookmarkGrid();
        BookmarkPayload.addTo(grid, "#label Bad\n"
                + "minecraft:stone 1 0 - 1 -\n"
                + "too short\n"
                + "#unknown a b c d e f\n"
                + "\n");
        c.eq("bad lines: only the valid line is an item", 1, grid.items.size());
        c.eq("bad lines: the valid item", "minecraft:stone", grid.items.get(0).id);
    }

    private static void labels(Check c) {
        c.eq("label: from the label line", "Chest chain", BookmarkPayload.label("#label Chest chain\nx 1 0 - 1 -"));
        c.eq("label: spaces at the ends are trimmed", "spaced", BookmarkPayload.label("#label   spaced   \n"));
        c.eq("label: default when there is none", "Bookmarks", BookmarkPayload.label("minecraft:stone 1 0 - 1 -"));
    }
}
