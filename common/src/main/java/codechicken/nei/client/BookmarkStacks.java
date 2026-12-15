package codechicken.nei.client;

import codechicken.nei.ItemList;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.item.ItemEntry;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.world.item.ItemStack;

/**
 * A bookmark's own stack data: what an inventory stack carries beyond its id (enchantments, a name, damage). It is saved
 * with the bookmark, and the panel draws, shows and gives the stack with it. The id stays the item's identity, so recipes
 * and chains look the bookmark up as before.
 */
final class BookmarkStacks {

    private static final Map<String, ItemEntry> ENTRIES = new ConcurrentHashMap<>();

    private BookmarkStacks() {}

    /** The stack's data when it differs from the item list's stack of the same id, else null. */
    static String encode(ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getComponentsPatch().isEmpty()) return null;
        final ItemEntry listed = ItemList.find(codechicken.nei.item.FluidDisplay.idOf(stack));
        if (listed != null && ItemStack.isSameItemSameComponents(listed.stack, stack)) return null;
        final var level = Minecraft.getInstance().level;
        if (level == null) return null;
        try {
            final var ops = level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
            return DataComponentPatch.CODEC.encodeStart(ops, stack.getComponentsPatch()).result()
                    .map(json -> Base64.getUrlEncoder().withoutPadding().encodeToString(json.toString().getBytes(StandardCharsets.UTF_8)))
                    .orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The entry to draw and give for a bookmark: the listed item, with the bookmark's data when it has some. */
    static ItemEntry entry(BookmarkGrid.Item item) {
        final ItemEntry listed = ItemList.find(item.id);
        if (listed == null || item.data == null) return listed;
        final ItemEntry made = ENTRIES.get(item.data);
        if (made != null && made.stack.getItem() == listed.stack.getItem()) return made;
        final var level = Minecraft.getInstance().level;
        if (level == null) return listed;
        try {
            final var ops = level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
            final var json = com.google.gson.JsonParser.parseString(new String(Base64.getUrlDecoder().decode(item.data), StandardCharsets.UTF_8));
            final DataComponentPatch patch = DataComponentPatch.CODEC.parse(ops, json).result().orElse(null);
            if (patch == null) return listed;
            final ItemStack stack = listed.stack.copy();
            stack.applyComponents(patch);
            final ItemEntry entry = new ItemEntry(stack);
            ENTRIES.put(item.data, entry);
            return entry;
        } catch (RuntimeException e) {
            return listed;
        }
    }
}
