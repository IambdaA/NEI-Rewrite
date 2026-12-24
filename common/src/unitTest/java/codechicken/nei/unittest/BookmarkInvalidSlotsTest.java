package codechicken.nei.unittest;

import codechicken.nei.bookmark.BookmarkLayout;

/** Bookmark slots that stay empty under another mod's buttons: items flow around them and keep the same slots on every page. */
final class BookmarkInvalidSlotsTest {

    private BookmarkInvalidSlotsTest() {}

    static void run(Check check) {
        // 4 columns, 3 rows per page; the top right slot (index 3) and the one under it (index 7) are covered
        final boolean[] invalid = new boolean[12];
        invalid[3] = true;
        invalid[7] = true;
        final int n = 14;
        final BookmarkLayout lay = BookmarkLayout.generate(4, new int[n], new int[n], new String[n], g -> false, g -> false, g -> false, invalid);
        check.eq("no mask: slot 2 holds item 2", 2, lay.slotToItem.get(2));
        check.eq("item 3 skips the covered slot 3", 4, lay.itemToSlot.get(3));
        check.eq("item 6 skips the covered slot 7", 8, lay.itemToSlot.get(6));
        boolean onCovered = false;
        for (int slot : lay.slotToItem.keySet()) if (invalid[slot % 12]) onCovered = true;
        check.isFalse("no item on a covered slot, on any page", onCovered);
        check.eq("all items are placed", n, lay.slotToItem.size());
        // page 2 starts at slot 12: its covered slots are 15 and 19
        check.isFalse("page 2 skips slot 15", lay.slotToItem.containsKey(15));

        final BookmarkLayout plain = BookmarkLayout.generate(4, new int[n], new int[n], new String[n], g -> false, g -> false, g -> false);
        check.eq("without a mask item 3 takes slot 3", 3, plain.itemToSlot.get(3));
        check.eq("maxSlot matches last occupied slot + 1 with mask", 17, lay.maxSlot);
        check.eq("maxSlot matches last occupied slot + 1 without mask", 14, plain.maxSlot);
        final BookmarkLayout empty = BookmarkLayout.generate(4, new int[0], g -> false, g -> false);
        check.eq("empty layout maxSlot is 0", 0, empty.maxSlot);
    }
}
