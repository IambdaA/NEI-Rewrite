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

    /** Left edge of the active screen (the recipe window while one is open, else the container screen). */
    static int windowLeft(AbstractContainerScreen<?> screen) {
        if (NEIClientEvents.overlayFor(screen) != null) return (screen.width - RecipeOverlay.W) / 2;
        return Frame.left(screen);
    }

    /**
     * Lays the panels out from the screen's current size. Runs every frame (it is cheap), so a screen whose values
     * were not final at init time (the creative inventory) still ends up right.
     */
    static void layout(AbstractContainerScreen<?> screen) {
        GuiAreas.refresh(screen); // what other mods draw beside the inventory: the panels keep away from it
        // NEI's panels take their sizes from the screen that shows: with the recipe window open, from that window
        final RecipeOverlay open = NEIClientEvents.overlayFor(screen);
        final int guiLeft = windowLeft(screen);
        // NEI's ItemPanel.calculateBounds: against the right edge of the screen, as wide as the free space beside the
        // window in whole slots. A window moved to the right (the recipe book) narrows it; a left-aligned window
        // (NEI Planner) uses the full space on the right. world.panels.items (World > Panels Settings) moves the edges in.
        final int windowW = windowWidth(screen);
        final int centred = (screen.width - windowW) / 2;
        final int itemsFree = (guiLeft == centred ? centred : screen.width - guiLeft - windowW) - 4; // NEI's own sum for a centred window
        final int maxW = (screen.width - 176) / 2 - 4;
        final int[] itemPad = NEIConfig.PANEL_ITEMS.pixels(Math.max(1, maxW), Math.max(1, screen.height - 4));
        final int cols = Math.max(0, Math.min(itemsFree - itemPad[2], maxW - itemPad[0] - itemPad[2]) / ItemPanel.SLOT);
        final int right = screen.width - 2 - itemPad[2] - cols * ItemPanel.SLOT;

        // history: dash line + up to two rows, above the footer row (NEI: 8 + 18 * rows)
        final int rows = HISTORY_LIST.isEmpty() || cols == 0 || !NEIConfig.HISTORY_ENABLED.getAsBoolean() ? 0
                : Math.min(NEIConfig.HISTORY_ROWS.getAsInt(), (HISTORY_LIST.size() + cols - 1) / cols);
        final int h = rows == 0 ? 0 : 8 + ItemPanel.SLOT * rows;
        panelLeft = right;
        panelRight = right + cols * ItemPanel.SLOT;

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
        final int listBottom = craftablesTop - (quantityH == 0 ? 0 : 2);
        ITEMS.layout(right, panelRight, 2 + itemPad[1], listBottom);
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
            searchW = Math.min(windowW, 176) - 4;
            searchX = (screen.width - searchW) / 2;
            final int minSearchX = 2 + BAR + 2 + BAR + 2; // clear the wrench and book buttons
            if (searchX < minSearchX) {
                searchW = Math.max(20, searchW - (minSearchX - searchX));
                searchX = minSearchX;
            }
            searchY = screen.height - BAR - 2;
        }
        HISTORY.layout(right, panelRight, historyTop + 4, historyTop + 4 + ItemPanel.SLOT * rows);
        CRAFTABLES.layout(right, panelRight, craftablesTop + 4, craftablesTop + 4 + ItemPanel.SLOT * craftRows);

        // bookmarks: page row on top, grid fills the left edge, page ("namespace") row at the bottom; the wrench and
        // book buttons take the bottom left corner
        final int toolbar = Toolbar.bottom(guiLeft);
        // the panel keeps its whole edge; the slots under other mods' widgets stay empty (BookmarkPanel.maskSlots)
        // NEI: 2 pixels from the top, or right under the utility buttons' rows
        final int bookTop = toolbar == 0 ? 2 : toolbar;
        // NEI's world.panels.bookmarks: the edges moved in from the free area, as set in World > Panels Settings
        // the width is NEI's BookmarkPanel.calculateBounds: the free space left of the window (minus 2 pixels of padding on
        // each side), cut to whole slots plus the group strip, starting 2 pixels from the screen edge
        final int maxWidth = Math.max(1, (screen.width - 176) / 2 - 4);
        final int maxHeight = Math.max(1, screen.height - 4);
        final int[] bookPad = NEIConfig.PANEL_BOOKMARKS.pixels(maxWidth, maxHeight);
        final int bookLeft = 2 + bookPad[0];
        final int free = Math.min(guiLeft - 4 - bookPad[0], maxWidth - bookPad[0] - bookPad[2]) - BookmarkPanel.STRIP;
        final int bookW = Math.max(BookmarkPanel.SLOT, free - free % BookmarkPanel.SLOT) + BookmarkPanel.STRIP;
        // other mods' buttons end at the search field, or at the window when it reaches down to their row (a window as wide as
        // the screen covers the wrench too, and stops nothing)
        final boolean windowInRow = open == null && Frame.top(screen) + Frame.height(screen) > screen.height - BAR - 2 && guiLeft >= BarButtons.LEFT;
        final int barEnd = BarButtons.layout(screen, windowInRow ? Math.min(guiLeft, searchX) - 2 : searchX - 2);
        // when they leave no room for the bookmark page buttons in that row, the panel ends above it
        final boolean aboveBar = barEnd > BarButtons.LEFT && barEnd + BookmarkPanel.PAGE_ROW > bookLeft + bookW;
        final int bookY = Math.max(2 + bookPad[1], bookTop);
        final int[] book = { bookLeft, bookY, bookLeft + bookW, Math.max(bookY + ItemPanel.SLOT, screen.height - 2 - (aboveBar ? Math.max(BAR + 2, bookPad[3]) : bookPad[3])) };
        final int key = Objects.hash(guiLeft, screen.width, screen.height, toolbar, java.util.Arrays.hashCode(book));
        if (key != layoutKey) {
            layoutKey = key;
            BOOKMARKS.layout(book[0], book[2], book[1], book[3]);
        }
        // NEI: a panel that reaches the bottom row puts its page buttons right of the book button (and other mods' buttons), in that row
        BOOKMARKS.rowLeft(book[3] > screen.height - BAR - 2 ? barEnd : 0);

        // subsets.widgetPosition off: the subsets button takes the left end of the search field
        final int sub = subsetsAtSearch(screen) ? BAR : 0;
        final int by = searchY;
        final int bx = searchX + sub;
        final int bw = searchW - sub;
        // NEI draws its search field inside the widget
        final int in = SEARCH_INSET;
        if (searchBox == null) {
            searchBox = new EditBox(Minecraft.getInstance().font, bx + in, by + in, bw - 2 * in, BAR - 2 * in, Component.empty());
            SearchHighlight.apply(searchBox);
            searchBox.setMaxLength(100);
            searchBox.setHint(Component.translatable("nei.search.hint").withStyle(style -> style.withColor(0x303030)));
            searchBox.setValue(lastQuery);
            searchBox.setResponder(text -> {
                lastQuery = text;
                ItemList.updateFilter(text);
                ITEMS.resetPage();
            });
        } else {
            searchBox.setX(bx + in);
            searchBox.setY(by + in);
            searchBox.setWidth(bw - 2 * in);
        }
        searchVisible = searchShown(screen);
        if (!searchVisible) searchBox.setFocused(false);
    }

    /** The width of the window NEI's panels and buttons are laid out beside: the recipe window's while it is open. */
    static int windowWidth(AbstractContainerScreen<?> screen) {
        if (NEIClientEvents.overlayFor(screen) != null) return RecipeOverlay.W;
        return Frame.width(screen);
    }

    /** Whether the search field is on screen, as of the last layout. */
    static boolean searchVisible = true;

    /**
     * NEI's {@code showSearchSection}: a window that leaves 40 pixels or less of the screen's height hides the centred
     * search field, which would cover its bottom row (a large chest at a large GUI scale). The recipe window always leaves
     * more.
     */
    static boolean searchShown(AbstractContainerScreen<?> screen) {
        if (!NEIConfig.SEARCH_CENTERED.getAsBoolean() || NEIClientEvents.overlayFor(screen) != null) return true;
        return screen.height - (Frame.top(screen) + Frame.height(screen)) > BAR;
    }

    /** How far the text field sits inside the search widget. 1.20.1 draws its border around the field, later versions inside it. */
    static final int SEARCH_INSET = 2;

    /** True anywhere on the search widget, its margin included. */
    static boolean overSearch(double mx, double my) {
        if (searchBox == null || !searchVisible) return false;
        final int x = searchBox.getX() - SEARCH_INSET;
        final int y = searchBox.getY() - SEARCH_INSET;
        return mx >= x && mx < x + searchBox.getWidth() + 2 * SEARCH_INSET && my >= y && my < y + searchBox.getHeight() + 2 * SEARCH_INSET;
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
        return NEIConfig.SUBSETS_ENABLED.getAsBoolean() && (NEIClientEvents.overlayFor(screen) != null || Frame.top(screen) > 20 || subsetsAtSearch(screen) && searchShown(screen))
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

    /**
     * What NEI shows under the mouse: the recipe window, the crafting tree (it covers the panels and the container, so
     * only its own boxes count), or a panel. Not the container's own slots. {@code hoveredStack} and the public API
     * ({@link ViewerCalls#hovered}) both read it.
     */
    static codechicken.nei.api.Hovered hover(Screen screen) {
        final RecipeOverlay open = overlayFor(screen);
        if (open != null && !open.hovered().isEmpty()) {
            return new codechicken.nei.api.Hovered(open.hovered(), codechicken.nei.api.Hovered.Where.RECIPE_WINDOW);
        }

        final CraftingTreeOverlay treeWindow = treeFor(screen);
        if (treeWindow != null) {
            return new codechicken.nei.api.Hovered(
                    open != null && open.contains(lastMouseX, lastMouseY) ? ItemStack.EMPTY : treeWindow.hoveredStack(),
                    codechicken.nei.api.Hovered.Where.CRAFTING_TREE);
        }

        final double mx = lastMouseX;
        final double my = lastMouseY;
        final ItemEntry entry;
        final codechicken.nei.api.Hovered.Where where;
        if (ITEMS.contains(mx, my)) {
            entry = ITEMS.entryAt(mx, my);
            where = codechicken.nei.api.Hovered.Where.ITEM_PANEL;
        } else if (HISTORY.contains(mx, my)) {
            entry = HISTORY.entryAt(mx, my);
            where = codechicken.nei.api.Hovered.Where.HISTORY;
        } else if (CRAFTABLES.contains(mx, my)) {
            entry = CRAFTABLES.entryAt(mx, my);
            where = codechicken.nei.api.Hovered.Where.CRAFTABLES;
        } else if (bookmarksVisible() && BOOKMARKS.contains(mx, my)) {
            entry = BOOKMARKS.entryAt(mx, my);
            where = codechicken.nei.api.Hovered.Where.BOOKMARKS;
        } else {
            return codechicken.nei.api.Hovered.NONE;
        }
        return entry == null ? codechicken.nei.api.Hovered.NONE : new codechicken.nei.api.Hovered(entry.stack, where);
    }

    /**
     * What the recipe, usage and bookmark keys act on: {@link #hoveredStack}, else what the open screen itself shows under
     * the mouse without a slot ({@link ScreenIngredients}), where nothing of NEI's covers it.
     */
    static ItemStack lookupStack(Screen screen) {
        final ItemStack stack = hoveredStack(screen);
        if (!stack.isEmpty() || overlayFor(screen) != null || MouseInput.covers(screen, lastMouseX, lastMouseY)) return stack;
        return ScreenIngredients.at(screen, lastMouseX, lastMouseY);
    }

    static ItemStack hoveredStack(Screen screen) {
        final codechicken.nei.api.Hovered nei = hover(screen);
        if (!nei.isEmpty()) return nei.stack();
        // the tree window covers the panels and the container: only its own boxes count
        if (treeFor(screen) != null) return ItemStack.EMPTY;

        final RecipeOverlay open = overlayFor(screen);
        if (open == null && screen instanceof AbstractContainerScreen<?> container) {
            final var slot = Frame.hovered(container);
            if (slot != null) return slot.getItem();
        }
        return ItemStack.EMPTY;
    }
}
