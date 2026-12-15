package codechicken.nei.client;

import static codechicken.nei.client.NEIClientEvents.*;

import java.util.Objects;
import codechicken.nei.ItemList;
import codechicken.nei.NEIConfig;
import codechicken.nei.Subsets;
import codechicken.nei.item.ItemEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Lays NEI's panels out on the container screen from the screen's size: the item list, history, craftables, bookmarks, the
 * search field, the quantity field and the subset button. {@link PanelRender} runs it every frame. Also the hit tests: the
 * bottom bar buttons, the subset bar and which panel item or stack is under the mouse. Draws nothing and handles no input.
 */
final class PanelLayout {

    private PanelLayout() {}

    private static String lastQuery = "";

    /**
     * Lays the panels out from the screen's current size. Runs every frame (it is cheap), so a screen whose values
     * were not final at init time (the creative inventory) still ends up right.
     */
    static void layout(AbstractContainerScreen<?> screen) {
        GuiAreas.refresh(screen); // what other mods draw beside the inventory: the panels keep away from it
        final int guiLeft = Frame.left(screen);
        // NEI's world.panels.items (World > Panels Settings): the item panel's edges moved in from its free area
        final int itemsFreeX = guiLeft + Frame.width(screen) + 6;
        final int[] itemPad = NEIConfig.PANEL_ITEMS.pixels(Math.max(1, screen.width - 4 - itemsFreeX), Math.max(1, screen.height - 12));
        final int right = itemsFreeX + itemPad[0];
        final int cols = Math.max(0, (screen.width - 4 - itemPad[2] - right) / ItemPanel.SLOT);

        // history: dash line + up to two rows, above the footer row (NEI: 8 + 18 * rows)
        final int rows = HISTORY_LIST.isEmpty() || cols == 0 || !NEIConfig.HISTORY_ENABLED.getAsBoolean() ? 0
                : Math.min(NEIConfig.HISTORY_ROWS.getAsInt(), (HISTORY_LIST.size() + cols - 1) / cols);
        final int h = rows == 0 ? 0 : 8 + ItemPanel.SLOT * rows;
        panelLeft = right;
        panelRight = screen.width - 4 - itemPad[2];

        // NEI's search widget position: centered (bottom of the screen) or right (under the item list, with the quantity
        // field at its right end); both need the footer row under the list
        final boolean searchBelow = !NEIConfig.SEARCH_CENTERED.getAsBoolean() && cols >= 3;
        final int quantityH = (QuantityBar.enabled() || searchBelow) && cols >= 3 ? QuantityBar.H : 0;
        // NEI: the footer row (quantity field, search field when it is not centered) is the very bottom of the panel, 2 pixels
        // from the screen edge; the history and the craftables panels sit above it, the item list above them
        final int bottom = screen.height - 2 - itemPad[3];
        final int footerTop = bottom - quantityH;
        historyTop = footerTop - h;

        Craftables.update(screen, cols);
        final int craftRows = Craftables.rows(cols);
        craftablesTop = historyTop - (craftRows == 0 ? 0 : 8 + ItemPanel.SLOT * craftRows);

        // item list: page row on top, grid below it
        final int listBottom = craftablesTop - (rows + craftRows == 0 ? 0 : 2);
        ITEMS.layout(right, panelRight, 6 + itemPad[1], listBottom);
        final int listW = cols * ItemPanel.SLOT;
        final boolean quantityOn = QuantityBar.enabled() && cols >= 3;
        quantityShown = quantityOn && ITEMS.isVisible();
        if (searchBelow) {
            // NEI: the quantity field is the right 30% (at least 50 pixels), the search field the rest
            final int qw = quantityOn ? Math.max((int) (QuantityBar.H * 2.5f), (int) (listW * 0.3f)) : 0;
            QUANTITY.layout(right + listW - qw, footerTop, qw);
            searchX = right;
            searchY = footerTop;
            searchW = listW - (quantityOn ? qw + 1 : 0);
        } else {
            QUANTITY.layout(right, footerTop, listW);
            // NEI's search field: centered at the bottom, as wide as the window (at most 176) minus 4
            searchW = Math.min(Frame.width(screen), 176) - 4;
            searchX = (screen.width - searchW) / 2;
            searchY = screen.height - BAR - 2;
        }
        HISTORY.layout(right, panelRight, historyTop + 4, historyTop + 4 + ItemPanel.SLOT * rows);
        CRAFTABLES.layout(right, panelRight, craftablesTop + 4, craftablesTop + 4 + ItemPanel.SLOT * craftRows);

        // bookmarks: page row on top, grid fills the left edge, page ("namespace") row at the bottom; the wrench and
        // book buttons take the bottom left corner
        final int toolbar = Toolbar.bottom(screen.width, Frame.width(screen));
        // the panel keeps its whole edge; the slots under other mods' widgets stay empty (BookmarkPanel.maskSlots)
        final int bookTop = toolbar == 0 ? 6 : toolbar + 4;
        // NEI's world.panels.bookmarks: the edges moved in from the free area, as set in World > Panels Settings
        // the width is NEI's BookmarkPanel.calculateBounds: the free space left of the window (minus 2 pixels of padding on
        // each side), cut to whole slots plus the group strip, starting 2 pixels from the screen edge
        final int maxWidth = Math.max(1, (screen.width - 176) / 2 - 4);
        final int maxHeight = Math.max(1, screen.height - 4);
        final int[] bookPad = NEIConfig.PANEL_BOOKMARKS.pixels(maxWidth, maxHeight);
        final int bookLeft = 2 + bookPad[0];
        final int free = Math.min(guiLeft - 4 - bookPad[0], maxWidth - bookPad[0] - bookPad[2]) - BookmarkPanel.STRIP;
        final int bookW = Math.max(BookmarkPanel.SLOT, free - free % BookmarkPanel.SLOT) + BookmarkPanel.STRIP;
        final int[] book = { bookLeft, bookTop + bookPad[1], bookLeft + bookW, Math.max(bookTop + bookPad[1] + ItemPanel.SLOT, screen.height - 2 - bookPad[3]) };
        final int key = Objects.hash(guiLeft, screen.width, screen.height, toolbar, java.util.Arrays.hashCode(book));
        if (key != layoutKey) {
            layoutKey = key;
            BOOKMARKS.layout(book[0], book[2], book[1], book[3]);
        }
        // NEI: a panel that reaches the bottom row puts its page buttons right of the book button, in that row
        BOOKMARKS.rowLeft(book[3] > screen.height - BAR - 2 ? 2 + BAR + 2 + BAR + 2 : 0);

        // subsets.widgetPosition off: the subsets button takes the left end of the search field
        final int sub = subsetsAtSearch(screen) ? BAR : 0;
        final int by = searchY;
        final int bx = searchX + sub;
        final int bw = searchW - sub;
        if (searchBox == null) {
            searchBox = new EditBox(Minecraft.getInstance().font, bx, by, bw, BAR, Component.empty());
            SearchHighlight.apply(searchBox);
            searchBox.setMaxLength(100);
            searchBox.setHint(Component.translatable("nei.search.hint"));
            searchBox.setValue(lastQuery);
            searchBox.setResponder(text -> {
                lastQuery = text;
                ItemList.updateFilter(text);
                ITEMS.resetPage();
            });
        } else {
            searchBox.setX(bx);
            searchBox.setY(by);
            searchBox.setWidth(bw);
        }
    }

    /** The item search text (kept while no screen shows the field). */
    static String query() {
        return lastQuery;
    }

    /** Sets the item search text: through the field when it exists, so it reacts as to typing. */
    static void setQuery(String text) {
        if (searchBox != null) {
            // setValue fires the responder (page reset, cursor to the end) even for the same text: a mod echoing NEI's
            // own search back (AE2's sync) must not do that while the player types
            if (!text.equals(searchBox.getValue())) searchBox.setValue(text);
        } else if (!text.equals(lastQuery)) {
            lastQuery = text;
            ItemList.updateFilter(text);
            ITEMS.resetPage();
        }
    }

    /** NEI shows the subset bar when there is room above the window. */
    static boolean subsetsShown(AbstractContainerScreen<?> screen) {
        return NEIConfig.SUBSETS_ENABLED.getAsBoolean() && (Frame.top(screen) > 20 || subsetsAtSearch(screen))
                && !Subsets.root().children.isEmpty();
    }

    /** NEI's {@code subsetWidgetOnTop} off: the button sits beside the search field and needs no room above the window. */
    static boolean subsetsAtSearch(AbstractContainerScreen<?> screen) {
        return NEIConfig.SUBSETS_ENABLED.getAsBoolean() && !NEIConfig.SUBSETS_ON_TOP.getAsBoolean()
                && !Subsets.root().children.isEmpty();
    }

    static boolean overWrench(double mx, double my, int sh) {
        return Draw.in(mx, my, 2, sh - BAR - 2, BAR, BAR);
    }

    static boolean overBook(double mx, double my, int sh) {
        return Draw.in(mx, my, 2 + BAR + 2, sh - BAR - 2, BAR, BAR);
    }

    static ItemStack panelStackAt(double mx, double my) {
        final ItemEntry entry = panelEntryAt(mx, my);
        return entry == null ? ItemStack.EMPTY : entry.stack;
    }

    /** The panel item under the point (either panel), or null. */
    static ItemEntry panelEntryAt(double mx, double my) {
        if (ITEMS.contains(mx, my)) return ITEMS.entryAt(mx, my);
        if (HISTORY.contains(mx, my)) return HISTORY.entryAt(mx, my);
        if (CRAFTABLES.contains(mx, my)) return CRAFTABLES.entryAt(mx, my);
        if (bookmarksVisible() && BOOKMARKS.contains(mx, my)) return BOOKMARKS.entryAt(mx, my);
        return null;
    }

    static ItemStack hoveredStack(Screen screen) {
        final RecipeOverlay open = overlayFor(screen);
        if (open != null && !open.hovered().isEmpty()) return open.hovered();

        // the tree window covers the panels and the container: only its own boxes count
        final CraftingTreeOverlay treeWindow = treeFor(screen);
        if (treeWindow != null) {
            return open != null && open.contains(lastMouseX, lastMouseY) ? ItemStack.EMPTY : treeWindow.hoveredStack();
        }

        final ItemEntry panelEntry = panelEntryAt(lastMouseX, lastMouseY);
        if (panelEntry != null) return panelEntry.stack;

        if (open == null && screen instanceof AbstractContainerScreen<?> container) {
            final var slot = Frame.hovered(container);
            if (slot != null) return slot.getItem();
        }
        return ItemStack.EMPTY;
    }
}
