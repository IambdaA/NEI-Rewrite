package codechicken.nei.client;

import codechicken.nei.Bookmarks;
import codechicken.nei.NEIConfig;
import codechicken.nei.bookmark.BookmarkGrid;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Highlight Chain Items: in a storage NEI can pull from (the screens {@link ContainerPull} knows), the slots holding an
 * item that one of the bookmarked crafting chains needs get a coloured background, drawn under the items.
 */
final class ChainHighlight {

    /** How often the items the chains need are worked out again (the chain maths is too slow for every frame). */
    private static final long REFRESH_MS = 1000;

    private static Set<String> wanted = Set.of();
    private static long wantedAt;
    private static Screen wantedFor;

    private ChainHighlight() {}

    static void draw(GuiGraphicsExtractor g, Screen screen) {
        if (!NEIConfig.HIGHLIGHT_CHAIN_ITEMS.getAsBoolean() || !ContainerPull.available(screen)
                || !(screen instanceof AbstractContainerScreen<?> container)) return;
        final Set<String> ids = wanted(screen);
        if (ids.isEmpty()) return;
        final int color = NEIConfig.color(NEIConfig.HIGHLIGHT_CHAIN_COLOR);
        final var slots = container.getMenu().slots;
        final var own = new java.util.BitSet();
        ContainerPull.playerSlots(container.getMenu()).forEach(own::set);
        for (int i = 0; i < slots.size(); i++) { // the storage's own slots, not the player's inventory
            if (own.get(i)) continue;
            final Slot slot = slots.get(i);
            final ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !ids.contains(codechicken.nei.item.FluidDisplay.idOf(stack))) continue;
            final int x = container.leftPos + slot.x;
            final int y = container.topPos + slot.y;
            g.fill(x, y, x + 16, y + 16, color);
        }
    }

    /** The ingredients of every crafting chain group (what the chains need from outside, as their tooltips list it). */
    private static Set<String> wanted(Screen screen) {
        final long now = System.currentTimeMillis();
        if (screen == wantedFor && now - wantedAt < REFRESH_MS) return wanted;
        final Set<String> ids = new HashSet<>();
        final BookmarkGrid grid = Bookmarks.grid();
        for (Map.Entry<Integer, BookmarkGrid.Group> e : grid.groups.entrySet()) {
            if (!e.getValue().crafting) continue;
            ids.addAll(BookmarkPanel.chainTotals(grid, e.getKey(), false).inputs().keySet());
        }
        wanted = ids;
        wantedAt = now;
        wantedFor = screen;
        return ids;
    }
}
