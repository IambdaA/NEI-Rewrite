package codechicken.nei.unittest;

import java.util.List;

import codechicken.nei.item.SortOrder;

/** The item sort order: the keys, their saved text and reordering. */
final class SortOrderTest {

    private SortOrderTest() {}

    static void run(Check c) {
        c.eq("keys: the five sort keys", 5, SortOrder.KEYS.size());
        c.eq("default: the saved text of the default order", "minecraft,mod,id,default,name", SortOrder.DEFAULT);

        c.eq("parse: no saved text gives the default order", SortOrder.KEYS, SortOrder.parse(null));
        c.eq("parse: a saved order is kept, missing keys go to the end",
                List.of("id", "minecraft", "mod", "default", "name"), SortOrder.parse("id,minecraft"));
        c.eq("parse: unknown and repeated keys are dropped",
                List.of("name", "mod", "minecraft", "id", "default"),
                SortOrder.parse(" name , bogus , mod , mod "));
        c.eq("save: the default order saves as it is", SortOrder.DEFAULT, SortOrder.save(SortOrder.parse(null)));

        final List<String> order = SortOrder.KEYS;
        c.eq("move: a key to a later place", List.of("mod", "id", "minecraft", "default", "name"),
                SortOrder.move(order, 0, 2));
        c.eq("move: the last key to the front", List.of("name", "minecraft", "mod", "id", "default"),
                SortOrder.move(order, 4, 0));
        c.eq("move: positions outside the list are clamped", List.of("mod", "id", "default", "name", "minecraft"),
                SortOrder.move(order, -5, 99));
        c.eq("move: an empty list stays empty", List.of(), SortOrder.move(List.of(), 0, 0));

        // SortOrder returns language keys; the screen translates them when it draws
        c.eq("label: minecraft", "nei.sort.minecraft", SortOrder.labelKey("minecraft"));
        c.eq("label: id", "nei.sort.id", SortOrder.labelKey("id"));
        c.eq("label: an unknown key is shown as the display name", "nei.sort.name", SortOrder.labelKey("zzz"));

        c.eq("tip: minecraft", "nei.sort.minecraft.tip", SortOrder.tipKey("minecraft"));
        c.eq("tip: default", "nei.sort.default.tip", SortOrder.tipKey("default"));
        c.eq("tip: none for id", null, SortOrder.tipKey("id"));
    }
}
