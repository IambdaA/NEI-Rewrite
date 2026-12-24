package codechicken.nei.client;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import codechicken.nei.HistoryFile;
import codechicken.nei.ItemList;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.SafeFile;
import codechicken.nei.api.ItemFilter;
import codechicken.nei.item.ItemEntry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * NEI's inventory search: a double click on the search field darkens every slot of the open container whose item does not
 * match the search, and a second one ends it (SearchField#searchInventories, LayoutManager#renderSlotOverlay). Each world
 * remembers whether it is on. Client thread only.
 */
public final class InventorySearch {

    private InventorySearch() {}

    private static final long DOUBLE_CLICK_MS = 400;
    private static final int SHADE = 0x80000000;

    /** The worlds it is on in, as their file names; null until they are read. */
    private static List<String> worlds;
    private static long lastClick;

    private static List<String> worlds() {
        if (worlds == null) {
            worlds = new ArrayList<>();
            try {
                for (String line : SafeFile.readLines(HistoryFile.plainFile("inventory-search"))) if (!line.isBlank()) worlds.add(line.trim());
            } catch (IOException | RuntimeException e) {
                NotEnoughItems.LOGGER.warn("Could not read the worlds with inventory search: {}", e.toString());
            }
        }
        return worlds;
    }

    public static boolean on() {
        return worlds().contains(HistoryFile.currentWorld());
    }

    static void toggle() {
        final String world = HistoryFile.currentWorld();
        if (!worlds().remove(world)) worlds.add(world);
        SafeFile.writeLater(HistoryFile.plainFile("inventory-search"), worlds);
    }

    /** A left click on the search field; the second within 0.4 seconds on the field that has the cursor switches the mode. */
    static void clicked(boolean focused) {
        final long now = System.currentTimeMillis();
        if (focused && now - lastClick < DOUBLE_CLICK_MS) toggle();
        lastClick = now;
    }

    /** The search as typed now, for any stack; a stack whose item code fails does not match. */
    public static Predicate<ItemStack> filter() {
        final ItemFilter filter = ItemList.searchFilter(PanelLayout.query());
        if (filter == ItemFilter.EVERYTHING) return stack -> true;
        return stack -> stack != null && !stack.isEmpty() && matches(filter, stack);
    }

    private static boolean matches(ItemFilter filter, ItemStack stack) {
        try {
            return filter.matches(new ItemEntry(stack.copy()));
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** What a slot held when it was last tested; the test (its tooltip above all) is too slow for every frame. */
    private record Tested(ItemStack stack, boolean match) {}

    private static final Map<Slot, Tested> TESTED = new IdentityHashMap<>();
    private static Object testedMenu;
    private static ItemFilter testedFilter;

    private static boolean dark(Slot slot, ItemFilter filter, boolean empty) {
        final ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return !empty;
        if (filter == ItemFilter.EVERYTHING) return false;
        Tested last = TESTED.get(slot);
        if (last == null || !ItemStack.isSameItemSameComponents(last.stack, stack)) {
            last = new Tested(stack.copy(), matches(filter, stack));
            TESTED.put(slot, last);
        }
        return !last.match;
    }

    /** Over the container's slots and under the carried item, in screen coordinates. */
    static void drawSlots(GuiGraphicsExtractor g, Screen screen) {
        if (!NEIClientEvents.active(screen) || NEIClientEvents.treeFor(screen) != null || !on()
                || !(screen instanceof AbstractContainerScreen<?> container)) {
            if (testedMenu != null) forget();
            return;
        }
        final String text = PanelLayout.query();
        final ItemFilter filter = ItemList.searchFilter(text);
        if (container.getMenu() != testedMenu || filter != testedFilter) {
            forget();
            testedMenu = container.getMenu();
            testedFilter = filter;
        }
        final int left = container.leftPos, top = container.topPos;
        for (Slot slot : container.getMenu().slots) {
            if (!slot.isActive() || !dark(slot, filter, text.isEmpty())) continue;
            final int x = left + slot.x, y = top + slot.y;
            g.fill(x, y, x + 16, y + 16, SHADE);
        }
    }

    /** Once per client tick: lets go of the menu, and the world behind it, once no container screen draws. */
    static void onTick() {
        if (testedMenu != null && !(ApiHooks.current() instanceof AbstractContainerScreen<?>)) forget();
    }

    private static void forget() {
        TESTED.clear();
        testedMenu = null;
        testedFilter = null;
    }

    /** The yellow frame around the search field while the mode is on; GTNH draws each side as a gradient of its own. */
    static void drawFrame(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (!on()) return;
        strip(g, x - 1, y - 1, 1, h + 2);
        strip(g, x - 1, y - 1, w + 2, 1);
        strip(g, x + w, y - 1, 1, h + 2);
        strip(g, x - 1, y + h, w + 2, 1);
    }

    private static void strip(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fillGradient(x, y, x + w, y + h, 0xFFFFFF00, 0xFFC0B000);
    }
}
