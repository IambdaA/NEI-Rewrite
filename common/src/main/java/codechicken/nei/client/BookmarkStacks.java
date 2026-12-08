package codechicken.nei.client;

import codechicken.nei.ItemList;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.item.ItemEntry;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;

/**
 * A bookmark's own stack data: what an inventory stack carries beyond its id (enchantments, a name, damage). It is saved
 * with the bookmark, and the panel draws, shows and gives the stack with it. The id stays the item's identity, so recipes
 * and chains look the bookmark up as before.
 */
final class BookmarkStacks {

    private static final Map<String, ItemEntry> ENTRIES = new ConcurrentHashMap<>();

    private BookmarkStacks() {}

    /** The stack's data (its NBT tag as SNBT, base64url) when it differs from the item list's stack of the same id, else null. */
    static String encode(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        final CompoundTag tag = stack.getTag();
        if (tag == null || tag.isEmpty()) return null;
        final ItemEntry listed = ItemList.find(codechicken.nei.item.FluidDisplay.idOf(stack));
        if (listed != null && ItemStack.isSameItemSameTags(listed.stack, stack)) return null;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(tag.getAsString().getBytes(StandardCharsets.UTF_8));
    }

    /** The entry to draw and give for a bookmark: the listed item, with the bookmark's data when it has some. */
    static ItemEntry entry(BookmarkGrid.Item item) {
        final ItemEntry listed = ItemList.find(item.id);
        if (listed == null || item.data == null) return listed;
        final ItemEntry made = ENTRIES.get(item.data);
        if (made != null && made.stack.getItem() == listed.stack.getItem()) return made;
        try {
            final CompoundTag tag = TagParser.parseTag(new String(Base64.getUrlDecoder().decode(item.data), StandardCharsets.UTF_8));
            final ItemStack stack = listed.stack.copy();
            stack.setTag(tag);
            final ItemEntry entry = new ItemEntry(stack);
            ENTRIES.put(item.data, entry);
            return entry;
        } catch (Exception e) {
            return listed;
        }
    }
}
