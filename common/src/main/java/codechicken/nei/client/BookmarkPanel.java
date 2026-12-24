package codechicken.nei.client;

import codechicken.nei.Lang;
import java.util.List;
import java.util.Map;

import codechicken.nei.Bookmarks;
import codechicken.nei.ItemList;
import codechicken.nei.NEIConfig;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.ChainMath;
import codechicken.nei.bookmark.BookmarkLayout;
import codechicken.nei.item.ItemEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The bookmark panel on the left, laid out like GTNH NEI's {@code BookmarkPanel}:
 *
 * <pre>
 * [<]  page 1/2  [>]       page row (top)
 * |  grid of bookmarks     the 7 px strip on the left of the grid shows the groups
 * |
 * [<]  1/2  [>]            "namespace" row (bottom): which page of bookmarks, hidden while there are none
 * </pre>
 *
 * Group strip, as in NEI: drag with the left button across rows to put them in a group (starting on a group's row
 * changes that group's extent), drag with the right button to take rows out of groups, click a group's strip to switch
 * it to a todo list (one item per row), Alt + click to collapse / expand it.
 *
 * Only drawing and input live here; the arithmetic is in {@link BookmarkLayout} and {@link BookmarkGrid}.
 * Shift + drag moves a group (by its strip) or an item / recipe (by its slot). Not ported: dropping an item into another
 * group of a todo list while sorting, the pull button.
 */
public final class BookmarkPanel {

    /** The slot size: {@link ItemPanel#SLOT} (Item Panel Scale). */
    public static int SLOT = 18;
    public static final int STRIP = 7; // NEI: BookmarkGrid.GROUP_PANEL_WIDTH
    private static final int BTN = 16;
    /** The width the page row ("<", a short label, ">") needs. */
    static final int PAGE_ROW = 18 + 2 * (2 + BTN);
    private static final Component PULL_TEXT = Component.literal("P");
    private static final long DRAG_MS = 250;

    // NEI colours (BookmarkGrid / ItemsGrid)
    private static final int GROUP_COLOR = 0xFF666666;
    private static final int SHADOW_COLOR = 0x66222222;
    private static final int HIGHLIGHT = 0xEE555555;
    // NEI's BookmarkGrid.GROUP_NONE_COLOR, GROUP_CHAIN_COLOR and RECIPE_COLOR: borders of collapsed groups / recipes
    private static final int BORDER_NONE = 0xFF666666;
    private static final int BORDER_CHAIN = 0x6645DA75;
    private static final int BORDER_RECIPE = 0x99A033A0;

    private final String[] emptyHint; // lang keys, translated when drawn

    private int x;
    private int top;
    private int bottom;
    private int right;
    private final Gfx.ItemBatch batch = new Gfx.ItemBatch();
    private int[] liveSlots = new int[0];
    private int[] liveItems = new int[0];
    private int[] amountSlots = new int[0];
    private int[] amountItems = new int[0];

    // derived by prepare()
    private int columns;
    private int rows;
    private int gridY;
    private int nsY;
    private boolean nsVisible;

    // Shift + drag sorting (NEI's SortableGroup / SortableItem)
    private int sortGroup = -1;
    private BookmarkGrid.Item sortItem;
    /** Shift + press on a slot: becomes a sort once the mouse leaves the slot or waits; a plain release is a click. */
    private BookmarkGrid.Item downItem;
    private long downMs;
    private boolean sortMoved;
    private ItemEntry deferredClick;

    // group strip drag
    private boolean dragging;
    private int dragGroup;
    private int dragStartRow = -1;
    private int dragEndRow = -1;
    private long dragStartMs;

    public BookmarkPanel(String... emptyHint) {
        this.emptyHint = emptyHint;
    }

    /** Sets the area available (screen coordinates). */
    public void layout(int left, int right, int top, int bottom) {
        this.x = left;
        this.right = right;
        this.top = top;
        this.bottom = bottom;
        cancelDrag();
    }

    private int gridX() {
        return x + STRIP;
    }

    private void prepare() {
        columns = Math.max(0, (right - x - STRIP) / SLOT);
        gridY = top + BTN + 2;
        nsVisible = !Bookmarks.isEmpty();
        nsY = bottom - BTN;
        final int limit = nsVisible || rowLeft > 0 ? nsY - 2 : bottom; // NEI keeps the page row free over the buttons
        rows = Math.max(0, (limit - gridY) / SLOT);
        maskSlots();
    }

    private List<int[]> maskAreas;
    private int maskX = Integer.MIN_VALUE;
    private int maskY;
    private int maskColumns;
    private int maskRows;

    /**
     * NEI's invalid slots: the slots of a page that lie under what another mod draws (its sidebar buttons, areas it registers
     * with JEI) stay empty, so the panel keeps its width and the items flow around them. Redone only when the areas or the
     * grid move.
     */
    private void maskSlots() {
        final List<int[]> areas = GuiAreas.current();
        if (areas == maskAreas && maskX == gridX() && maskY == gridY && maskColumns == columns && maskRows == rows) return;
        maskAreas = areas;
        maskX = gridX();
        maskY = gridY;
        maskColumns = columns;
        maskRows = rows;
        final boolean[] invalid = new boolean[Math.max(0, columns * rows)];
        for (int s = 0; s < invalid.length; s++) {
            invalid[s] = EffectAreas.hits(areas, maskX + (s % columns) * SLOT, gridY + (s / columns) * SLOT, SLOT, SLOT);
        }
        Bookmarks.grid().setInvalidSlots(invalid);
    }

    public boolean isVisible() {
        prepare();
        return columns >= 2 && rows >= 1;
    }

    private int panelW() {
        return STRIP + columns * SLOT;
    }

    private static boolean installed(BookmarkGrid.Item item) {
        return ItemList.find(item.id) != null;
    }

    private boolean builtWithList;

    private BookmarkLayout lay() {
        // a layout made before the item list finished loading would hide every bookmark, so redo it once loaded
        final boolean loaded = ItemList.isLoaded();
        if (!loaded || !builtWithList) Bookmarks.grid().invalidateLayout();
        builtWithList = loaded;
        return Bookmarks.grid().layout(columns, BookmarkPanel::installed);
    }

    private int perPage() {
        return Math.max(1, columns * rows);
    }

    private int pageCount() {
        return Math.max(1, (lay().maxSlot + perPage() - 1) / perPage());
    }

    private int page() {
        final BookmarkGrid grid = Bookmarks.grid();
        grid.page = Math.max(0, Math.min(grid.page, pageCount() - 1));
        return grid.page;
    }

    public void changePage(int delta) {
        prepare();
        final BookmarkGrid grid = Bookmarks.grid();
        grid.page = Math.floorMod(page() + delta, pageCount());
    }

    public void resetPage() {
        Bookmarks.grid().page = 0;
    }

    // ---- geometry of the two button rows ----

    /** Where the page row starts when it shares the bottom row with the wrench and book buttons (NEI), else 0. */
    private int rowLeft;

    void rowLeft(int left) {
        rowLeft = left;
    }

    private int nsLeft() {
        return rowLeft > 0 ? Math.max(rowLeft, x) : gridX();
    }

    private int nsCenter() {
        final int left = nsLeft();
        return left + Math.max(0, (x + panelW() - left) / 2);
    }

    private int nsLabelWidth() {
        return x + panelW() - nsLeft() >= 70 ? 36 : 18; // NEI switches to a short label on narrow panels
    }

    private int nsPrevX() {
        return nsCenter() - nsLabelWidth() / 2 - 2 - BTN;
    }

    private int nsNextX() {
        return nsCenter() + nsLabelWidth() / 2 + 2;
    }

    private String nsLabel() {
        final String active = String.valueOf(Bookmarks.activeIndex() + 1);
        return nsLabelWidth() == 36 ? active + "/" + Bookmarks.namespaceCount() : active;
    }

    // ---- hit testing ----

    /** True if the point is anywhere on the panel (grid, strip or either button row) and not on something another mod draws there. */
    public boolean contains(double mx, double my) {
        if (!isVisible() || GuiAreas.contains(mx, my)) return false; // as the item panel does
        return mx >= x && mx < x + panelW() && my >= top && my < bottom;
    }

    // NEI's "P" button right of the namespace arrows: pulls all bookmarked items out of the open container (Shift: only
    // what is missing). Shown when the screen is a container with a handler and everything fits in the panel.
    private int pullX() {
        return nsCenter() + nsLabelWidth() + 2; // NEI's own sum, which leaves a wider gap than the arrows have
    }

    private boolean pullVisible() {
        return nsVisible && !Bookmarks.grid().isEmpty() && pullX() + BTN <= x + panelW()
                && ContainerPull.available(Minecraft.getInstance().screen);
    }

    /**
     * NEI's group label: the page label between the two page buttons stands for the default group (its
     * {@code getHoveredGroupId(true)} returns {@code DEFAULT_GROUP_ID} there). Only while there are bookmarks.
     */
    public boolean overHeader(double mx, double my) {
        return isVisible() && !Bookmarks.grid().isEmpty() && Draw.in(mx, my, x + BTN, top, panelW() - 2 * BTN, BTN);
    }

    private boolean overNamespaceNav(double mx, double my) {
        return nsVisible && Draw.in(mx, my, nsPrevX(), nsY, nsNextX() + BTN - nsPrevX(), BTN);
    }

    /** The bookmark under the mouse, or null. */
    public BookmarkGrid.Item itemAt(double mx, double my) {
        if (!isVisible() || mx < gridX() || my < gridY) return null;
        final int col = (int) ((mx - gridX()) / SLOT);
        final int row = (int) ((my - gridY) / SLOT);
        if (col >= columns || row >= rows) return null;

        final Integer index = lay().slotToItem.get(page() * perPage() + row * columns + col);
        return index == null ? null : Bookmarks.grid().layoutItems().get(index);
    }

    public ItemEntry entryAt(double mx, double my) {
        final BookmarkGrid.Item item = itemAt(mx, my);
        return item == null ? null : BookmarkStacks.entry(item);
    }

    /** Row (on the current page) of the group strip under the mouse, or -1. */
    private int stripRow(double mx, double my) {
        if (mx < x || mx >= gridX() || my < gridY) return -1;
        final int row = (int) ((my - gridY) / SLOT);
        final int abs = page() * rows + row;
        return row < rows && abs < lay().rowCount() ? row : -1;
    }

    /** The group whose strip is under the mouse, or -1 (NEI's {@code getHoveredGroupId(true)}). */
    public int hoveredGroup(double mx, double my) {
        if (!isVisible()) return -1;
        final int row = stripRow(mx, my);
        if (row < 0) return -1;
        final int group = lay().groupOfRow(page() * rows + row);
        return group == BookmarkLayout.DEFAULT_GROUP ? -1 : group;
    }

    // ---- input ----

    /** Handles clicks on the page buttons. Returns true if the click was consumed. */
    public boolean mouseClicked(double mx, double my, int button) {
        if (!isVisible() || dragging) return false;

        // NEI's group label: click toggles the view mode, Alt + click folds the group, right click toggles the crafting chain
        if ((button == 0 || button == 1) && overHeader(mx, my)) {
            if (button == 0 && HotkeyHelp.isAltDown()) Bookmarks.grid().toggleCollapsed(BookmarkLayout.DEFAULT_GROUP);
            else if (button == 0) Bookmarks.grid().toggleTodo(BookmarkLayout.DEFAULT_GROUP);
            else Bookmarks.grid().toggleCrafting(BookmarkLayout.DEFAULT_GROUP);
            Bookmarks.save();
            return true;
        }
        if (button != 0 && button != 1) return false;

        if (pageRowShown() && Draw.in(mx, my, x, top, BTN, BTN)) {
            if (button == 1) Bookmarks.grid().page = 0; // NEI: a right click goes to the first page
            else changePage(-1);
            return true;
        }
        if (pageRowShown() && Draw.in(mx, my, x + panelW() - BTN, top, BTN, BTN)) {
            if (button == 1) Bookmarks.grid().page = pageCount() - 1; // or the last
            else changePage(1);
            return true;
        }
        if (button != 0) return false;
        if (nsVisible && Draw.in(mx, my, nsPrevX(), nsY, BTN, BTN)) {
            Bookmarks.prevNamespace();
            return true;
        }
        if (nsVisible && Draw.in(mx, my, nsNextX(), nsY, BTN, BTN)) {
            Bookmarks.nextNamespace();
            return true;
        }
        if (pullVisible() && Draw.in(mx, my, pullX(), nsY, BTN, BTN)) {
            ContainerPull.pullGroup(BookmarkLayout.DEFAULT_GROUP, HotkeyHelp.isShiftDown());
            return true;
        }
        return false;
    }

    /** NEI shows the page buttons and label only when the bookmark list has something in it. */
    private boolean pageRowShown() {
        return !Bookmarks.grid().isEmpty();
    }

    /**
     * Mouse wheel. Over the page buttons it switches page; Ctrl + wheel over a bookmark changes its amount (NEI);
     * elsewhere on the panel it turns the grid page. Returns true if consumed.
     */
    public boolean scrolled(double mx, double my, double dy, boolean ctrl) {
        if (!isVisible()) return false;

        if (!dragging && overNamespaceNav(mx, my)) {
            if (dy > 0) Bookmarks.prevNamespace();
            else Bookmarks.nextNamespace();
            return true;
        }
        if (!contains(mx, my)) return false;

        if (!dragging && ctrl) {
            final int steps = dy > 0 ? 1 : -1;
            final BookmarkGrid.Item item = itemAt(mx, my);
            if (item != null) {
                // As in NEI: Alt makes one step the item's stack size
                final ItemEntry entry = ItemList.find(item.id);
                final long stack = HotkeyHelp.isAltDown() && entry != null ? QuantityBar.multiplier(entry.stack.getMaxStackSize()) : 1;
                Bookmarks.shiftItem(item, steps, stack);
                return true;
            }
            final int row = stripRow(mx, my);
            if (row >= 0) {
                final int group = lay().groupOfRow(page() * rows + row);
                if (group != BookmarkLayout.DEFAULT_GROUP) {
                    Bookmarks.shiftGroup(group, steps, HotkeyHelp.isAltDown() ? QuantityBar.multiplier(64) : 1);
                    return true;
                }
            }
            if (overHeader(mx, my)) {
                Bookmarks.shiftGroup(BookmarkLayout.DEFAULT_GROUP, steps, HotkeyHelp.isAltDown() ? QuantityBar.multiplier(64) : 1);
                return true;
            }
        }
        changePage(dy > 0 ? -1 : 1);
        return true;
    }

    /**
     * Mouse button down. Starts a strip drag if the press is on a group strip (Shift is for other things in NEI, so it
     * is ignored here). Returns true if the press was on the strip.
     */
    public boolean pressed(double mx, double my, int button, boolean shift) {
        if (isVisible() && shift && button == 0) {
            // As in NEI, Shift + drag over a group's strip moves the group, over a slot moves the item (or recipe)
            final BookmarkGrid.Item over = itemAt(mx, my);
            if (over != null) {
                downItem = over;
                downMs = System.currentTimeMillis();
                return true;
            }
            final int stripRow = stripRow(mx, my);
            if (stripRow >= 0) {
                final int group = lay().groupOfRow(page() * rows + stripRow);
                if (group != BookmarkLayout.DEFAULT_GROUP) {
                    sortGroup = group;
                    return true;
                }
            }
        }
        if (!isVisible() || shift || (button != 0 && button != 1)) return false;
        final int row = stripRow(mx, my);
        if (row < 0) return false;

        final int abs = page() * rows + row;
        final BookmarkLayout lay = lay();
        if (lay.firstItemInRow(abs) < 0) return true;

        final int group = lay.groupOfRow(abs);
        dragGroup = button == 1 ? BookmarkLayout.DEFAULT_GROUP : (group == BookmarkLayout.DEFAULT_GROUP ? Integer.MIN_VALUE : group);
        dragStartRow = abs;
        dragEndRow = -1;
        dragStartMs = System.currentTimeMillis();
        dragging = true;
        return true;
    }

    /** Mouse button up. Finishes a strip drag. Returns true if a drag was in progress. */
    public boolean released(double mx, double my, int button, boolean alt) {
        if (sortGroup >= 0 || downItem != null) {
            // a Shift + click that never became a drag still does what a click does
            if (sortItem == null && sortGroup < 0 && downItem != null) deferredClick = ItemList.find(downItem.id);
            if (sortMoved) Bookmarks.save();
            cancelSort();
            return true;
        }
        if (!dragging) return false;
        dragging = false;

        if (dragEndRow != -1) {
            if (Bookmarks.grid().createGroup(columns, BookmarkPanel::installed, dragGroup, dragStartRow, dragEndRow)) {
                Bookmarks.save();
            }
        } else {
            final int group = lay().groupOfRow(dragStartRow);
            if (group != BookmarkLayout.DEFAULT_GROUP) {
                if (button == 0 && alt) Bookmarks.grid().toggleCollapsed(group);
                else if (button == 0) Bookmarks.grid().toggleTodo(group);
                else if (button == 1) Bookmarks.grid().toggleCrafting(group); // NEI: right click = crafting chain
                Bookmarks.save();
            }
        }
        dragStartRow = -1;
        dragEndRow = -1;
        return true;
    }

    /**
     * NEI's Alt + click on a bookmark: expands its group when collapsed, else folds / unfolds the recipe of the slot in a
     * crafting chain group. The click is always taken.
     */
    public boolean altClicked(double mx, double my) {
        final BookmarkGrid.Item slot = itemAt(mx, my);
        if (slot == null) return false;
        final BookmarkGrid grid = Bookmarks.grid();
        final BookmarkGrid.Group group = grid.group(slot.groupId);
        if (group.collapsed) {
            grid.toggleCollapsed(slot.groupId);
            Bookmarks.save();
        } else if (group.crafting && slot.recipeId != null) {
            grid.toggleCollapsedRecipe(slot.groupId, slot.recipeId);
            Bookmarks.save();
        }
        return true;
    }

    /** The click a Shift + press on a slot turned out to be (no drag happened), once. */
    public ItemEntry takeDeferredClick() {
        final ItemEntry entry = deferredClick;
        deferredClick = null;
        return entry;
    }

    private void cancelSort() {
        sortGroup = -1;
        sortItem = null;
        downItem = null;
        sortMoved = false;
    }

    /** Moves what is being dragged to where the mouse is (NEI does the same on every drag event). */
    private void updateSort(int mx, int my) {
        if (sortGroup >= 0) {
            final BookmarkLayout lay = lay();
            final int pageStart = page() * rows;
            if (my >= gridY && lay.rowCount() > 0) {
                final int over = Math.min(pageStart + (my - gridY) / SLOT, Math.min(pageStart + rows - 1, lay.rowCount() - 1));
                sortMoved |= Bookmarks.grid().moveGroup(columns, BookmarkPanel::installed, sortGroup, over);
            }
        } else if (downItem != null) {
            final BookmarkGrid.Item over = itemAt(mx, my);
            if (sortItem == null && (over != downItem || System.currentTimeMillis() - downMs > DRAG_MS)) {
                sortItem = Bookmarks.grid().real(downItem); // a collapsed recipe's stand-in slot drags the recipe
            }
            if (sortItem != null && Bookmarks.grid().crossGroup(sortItem)) {
                // in a todo list the row under the mouse decides, and the item may change group
                if (my >= gridY && (my - gridY) / SLOT < rows) {
                    final int row = page() * rows + (my - gridY) / SLOT;
                    sortMoved |= Bookmarks.grid().dragAcrossGroups(columns, BookmarkPanel::installed, sortItem, row,
                            ((my - gridY) % SLOT) / (double) SLOT);
                }
            } else if (sortItem != null && over != null) {
                sortMoved |= Bookmarks.grid().moveItem(sortItem, over);
            }
        }
    }

    /** NEI's {@code inEditingState}: a group being dragged out on the strip or bookmarks being sorted. */
    public boolean inEditingState() {
        return dragging || sorting();
    }

    private boolean sorting() {
        return sortGroup >= 0 || sortItem != null;
    }

    /** The dragged slots follow the mouse, the first one centred on it. */
    private void drawSorting(GuiGraphics g, int mx, int my, BookmarkLayout lay, int page) {
        final BookmarkGrid grid = Bookmarks.grid();
        final List<BookmarkGrid.Item> unit = sortGroup >= 0 ? grid.groupItems(sortGroup) : grid.sortUnit(sortItem);
        final List<BookmarkGrid.Item> laid = grid.layoutItems();
        int baseX = Integer.MIN_VALUE;
        int baseY = 0;

        for (Map.Entry<Integer, Integer> slot : new java.util.TreeMap<>(lay.slotToItem).entrySet()) {
            final int rel = slot.getKey() - page * perPage();
            final BookmarkGrid.Item item = laid.get(slot.getValue());
            if (rel < 0 || rel >= perPage() || !grid.inUnit(unit, item)) continue;
            final ItemEntry entry = BookmarkStacks.entry(item);
            if (entry == null) continue;

            final int cx = gridX() + (rel % columns) * SLOT;
            final int cy = gridY + (rel / columns) * SLOT;
            if (baseX == Integer.MIN_VALUE) {
                baseX = cx;
                baseY = cy;
            }
            Draw.stack(g, entry.stack, mx - 8 + cx - baseX, my - 8 + cy - baseY);
        }
    }

    public void cancelDrag() {
        cancelSort();
        dragging = false;
        dragStartRow = -1;
        dragEndRow = -1;
    }

    private void updateDrag(int my) {
        if (!dragging) return;
        final BookmarkLayout lay = lay();
        final int pageStart = page() * rows;
        final int lastOnPage = Math.min(pageStart + rows - 1, lay.rowCount() - 1);
        final int over = Math.max(pageStart, Math.min(pageStart + (my - gridY) / SLOT, lastOnPage));

        if (dragEndRow != -1 || over != dragStartRow || System.currentTimeMillis() - dragStartMs > DRAG_MS) {
            dragEndRow = over;
        }
    }

    // ---- drawing ----

    private static void rect(GuiGraphics g, int rx, int ry, int w, int h, int color) {
        Gfx.fill(g, rx, ry, rx + w, ry + h, color);
    }

    /** The slots being dragged to a new place follow the mouse over everything, so they are drawn after the panels. */
    public void renderDragged(GuiGraphics g, int mx, int my) {
        if (!isVisible() || !sorting() || Bookmarks.grid().isEmpty()) return;
        drawSorting(g, mx, my, lay(), page());
    }

    public void render(GuiGraphics g, int mx, int my) {
        if (!isVisible()) return;
        final Font font = Minecraft.getInstance().font;
        final BookmarkGrid grid = Bookmarks.grid();
        updateSort(mx, my); // before the layout is read: a move makes a new one
        final BookmarkLayout lay = lay();
        final int page = page();
        updateDrag(my);

        // page row: NEI adds it only when something is bookmarked
        if (pageRowShown()) {
            ItemPanel.pageArrows(g, mx, my, x, x + panelW() - BTN, top, pageCount() > 1);
            final String pageText = (page + 1) + "/" + pageCount();
            // as in NEI's getLabelText: the label gets green brackets while the default group is a crafting chain
            final String label = Bookmarks.grid().group(BookmarkLayout.DEFAULT_GROUP).crafting
                    ? "\u00a72[\u00a7r" + pageText + "\u00a72]\u00a7r" : pageText;
            Gfx.text(g, font, Component.literal(label), x + (panelW() - font.width(label)) / 2, top + 5, 0xFFFFFFFF, true);
        }

        // namespace row
        if (nsVisible) {
            ItemPanel.pageArrows(g, mx, my, nsPrevX(), nsNextX(), nsY, true);
            final String ns = nsLabel();
            Gfx.text(g, font, Component.literal(ns), nsCenter() - font.width(ns) / 2, nsY + 5, 0xFFFFFFFF, true);
            if (pullVisible()) {
                final boolean over = Draw.in(mx, my, pullX(), nsY, BTN, BTN);
                ItemPanel.pageArrow(g, PULL_TEXT, pullX(), nsY, true, over);
                if (over) ItemTooltip.requestPlain(List.of(Lang.of("nei.bookmarks.pull_tip")));
            }
        }

        // NEI's postDraw: while a stack is dragged over the panel, the slot a new bookmark would take is lit
        if (ItemDrag.active() && contains(mx, my)) drawNextSlot(g, grid, lay, page);

        if (grid.isEmpty()) {
            for (int i = 0; i < emptyHint.length; i++) {
                Gfx.text(g, font, Lang.of(emptyHint[i]), gridX() + 2, gridY + 2 + i * 10, 0xFFA0A0A0, true);
            }
            return;
        }

        drawStrip(g, lay, page, mx, my);

        // items
        final BookmarkGrid.Item hoveredSlot = dragging || sorting() ? null : itemAt(mx, my);
        final ItemEntry hovered = hoveredSlot == null ? null : ItemList.find(hoveredSlot.id);
        final List<BookmarkGrid.Item> laid = grid.layoutItems();
        final int start = page * perPage();
        // highlight, then borders, then the items, as NEI's beforeDrawItems / drawItems
        final Ctx ctx = contextAt(grid, lay, laid, mx, my);
        Gfx.batched(g, () -> drawBorders(g, grid, lay, laid, start, hoveredSlot, ctx));
        final int per = perPage();
        if (liveSlots.length < per) {
            liveSlots = new int[per];
            liveItems = new int[per];
            amountSlots = new int[per];
            amountItems = new int[per];
        }
        int liveCount = 0;
        int amountCount = 0;
        batch.reset();
        for (Map.Entry<Integer, Integer> slot : lay.slotToItem.entrySet()) {
            final int abs = slot.getKey();
            final int rel = abs - start;
            if (rel < 0 || rel >= per) continue;

            final int itemIdx = slot.getValue();
            final BookmarkGrid.Item item = laid.get(itemIdx);
            final ItemEntry entry = BookmarkStacks.entry(item);
            if (entry == null) continue;

            final int cx = gridX() + (rel % columns) * SLOT;
            final int cy = gridY + (rel / columns) * SLOT;
            if (grid.popping.containsKey(item) || !batch.add(entry.stack, cx + 1, cy + 1)) {
                liveSlots[liveCount] = abs;
                liveItems[liveCount] = itemIdx;
                liveCount++;
            } else {
                amountSlots[amountCount] = abs;
                amountItems[amountCount] = itemIdx;
                amountCount++;
            }
        }
        batch.flush(g, SLOT);
        for (int k = 0; k < liveCount; k++) {
            final int abs = liveSlots[k];
            final int rel = abs - start;
            final BookmarkGrid.Item item = laid.get(liveItems[k]);
            final ItemEntry entry = BookmarkStacks.entry(item);
            if (entry == null) continue;
            final int cx = gridX() + (rel % columns) * SLOT;
            final int cy = gridY + (rel / columns) * SLOT;
            final Float pop = grid.popping.get(item);
            if (pop != null) { // NEI's drawPoppingItem: a new bookmark grows from the middle of its slot
                final float scale = pop + 0.1f;
                if (scale >= 1) grid.popping.remove(item);
                else grid.popping.put(item, scale);
                g.pose().pushPose();
                g.pose().translate(cx + SLOT * (1 - scale) / 2f, cy + SLOT * (1 - scale) / 2f, 0f);
                g.pose().scale(Math.min(1f, scale), Math.min(1f, scale), 1f);
                g.pose().translate(-cx, -cy, 0f);
            }
            Draw.beginSlotScale(g, cx, cy, SLOT);
            Draw.stack(g, entry.stack, cx + 1, cy + 1);
            drawAmounts(g, font, grid, lay, laid, abs, item, cx, cy, ctx);
            Draw.endSlotScale(g, SLOT);
            if (pop != null) g.pose().popPose();
        }
        for (int k = 0; k < amountCount; k++) {
            final int abs = amountSlots[k];
            final int rel = abs - start;
            final BookmarkGrid.Item item = laid.get(amountItems[k]);
            final int cx = gridX() + (rel % columns) * SLOT;
            final int cy = gridY + (rel / columns) * SLOT;
            Draw.beginSlotScale(g, cx, cy, SLOT);
            drawAmounts(g, font, grid, lay, laid, abs, item, cx, cy, ctx);
            Draw.endSlotScale(g, SLOT);
        }

        // other mods' effects over the bookmarks added a moment ago (API.addBookmarkEffect)
        if (ApiHooks.hasBookmarkEffects()) {
            for (Map.Entry<Integer, Integer> slot : lay.slotToItem.entrySet()) {
                final int rel = slot.getKey() - start;
                if (rel < 0 || rel >= perPage()) continue;
                final BookmarkGrid.Item item = laid.get(slot.getValue());
                final long age = Bookmarks.age(item);
                if (age < 0 || age >= 2000) continue;
                final ItemEntry entry = BookmarkStacks.entry(item);
                if (entry != null) {
                    ApiHooks.drawBookmarkEffects(g, entry.stack, gridX() + (rel % columns) * SLOT, gridY + (rel / columns) * SLOT,
                            SLOT, age);
                }
            }
        }

        if (hovered != null) {
            HotkeyHelp.slotType = hoveredSlot.type;
            HotkeyHelp.slotRecipeId = hoveredSlot.recipeId;
            HotkeyHelp.slotAltToggle = grid.group(hoveredSlot.groupId).collapsed || grid.group(hoveredSlot.groupId).crafting;
            HotkeyHelp.slotOnlyResult = true;
            for (BookmarkGrid.Item o : grid.items) {
                if (o != hoveredSlot && o.type == 1 && hoveredSlot.type == 1 && o.inRecipe(hoveredSlot.recipeId, hoveredSlot.groupId)) {
                    HotkeyHelp.slotOnlyResult = false;
                }
            }
            ItemTooltip.request(hovered.stack, HotkeyHelp.Where.BOOKMARK);
            // NEI's HoveredRecipe BOOKMARK: a bookmark that remembers its recipe shows it, by Show Recipe Tooltips in Bookmarks
            // (normal groups are NEI's horizontal view, todo lists its vertical view)
            if (hoveredSlot.type != 2 && hoveredSlot.recipeId != null) {
                final int mode = NEIConfig.BOOKMARK_RECIPE_TOOLTIPS.getAsInt();
                final boolean todo = grid.group(hoveredSlot.groupId).todo;
                if (mode == 3 || mode == 1 && !todo || mode == 2 && todo) {
                    final codechicken.nei.recipe.RecipeView view = RecipeBookmarks.resolveCached(hoveredSlot.id, hoveredSlot.recipeId);
                    if (view != null) ItemTooltip.requestRecipe(view);
                }
            }
        } else if (!dragging && !sorting() && overHeader(mx, my)) {
            // NEI: the group label shows the default group's "Bookmarks Group" tooltip and hotkeys
            final boolean crafting = grid.group(BookmarkLayout.DEFAULT_GROUP).crafting;
            ItemTooltip.requestHeader(crafting);
            if (crafting) ItemTooltip.requestChain(chainLines(grid, BookmarkLayout.DEFAULT_GROUP));
        } else if (!dragging && !sorting()) {
            // NEI: hovering the strip shows "Bookmarks Group" and, with Alt held, its hotkeys
            final int row = stripRow(mx, my);
            if (row >= 0) {
                final int stripGroup = lay.groupOfRow(page * rows + row);
                final boolean inGroup = stripGroup != BookmarkLayout.DEFAULT_GROUP;
                ItemTooltip.requestStrip(inGroup, inGroup && grid.group(stripGroup).crafting);
                if (inGroup && grid.group(stripGroup).crafting) ItemTooltip.requestChain(chainLines(grid, stripGroup));
            }
        }
    }

    /**
     * What a crafting chain group's tooltip lists: what the chain makes, what it needs and, with Shift, the crafts on the
     * way and the ingredients against the inventory. A tool that stays in the grid and wears down (GregTech's hammers,
     * files, saws ...) is counted in durability: every craft that uses it adds the damage one craft does, so two recipes
     * using the same hammer add up their uses instead of asking for two hammers. A tool that stays in the grid and takes no
     * damage (an unbreakable one, like GregTech's neutronium tools) does every craft, so the chain needs one of it, counted as
     * an item (NEI's container items: a stack that comes back as itself is used again). Both kinds are in {@code tools}.
     * {@code wear} is the durability one craft takes from each ingredient (0: an unbreakable tool; -1, or no entry: not a
     * tool that stays in the grid), so a worn tool's number is its uses times its wear.
     */
    public record ChainTotals(Map<String, long[]> outputs, Map<String, long[]> inputs, Map<String, long[]> crafts,
            Map<String, long[]> missing, Map<String, long[]> available, java.util.Set<String> tools,
            Map<String, Integer> wear) {}

    /**
     * The durability one craft takes from this item when it is a tool that stays in the grid: 0 for one that takes none
     * (unbreakable), -1 when it is not such a tool.
     */
    public static int toolWear(String id) {
        final codechicken.nei.item.ItemEntry entry = ItemList.find(id);
        if (entry == null || !codechicken.nei.NotEnoughItems.platform().staysInGrid(entry.stack)) return -1;
        return codechicken.nei.NotEnoughItems.platform().toolDamagePerCraft(entry.stack);
    }

    /** For {@link ChainMath#usesPerTool}: crafts one fresh tool does (0: not a tool that stays in the grid). */
    public static long usesPerTool(String id) {
        final int wear = toolWear(id);
        if (wear < 0) return 0;
        if (wear == 0) return Long.MAX_VALUE;
        final codechicken.nei.item.ItemEntry entry = ItemList.find(id);
        final int max = entry == null ? 0 : entry.stack.getMaxDamage();
        return Math.max(1, (max + wear - 1) / wear);
    }

    /**
     * What a crafting chain makes in a machine or a furnace (a recipe that does not go on a crafting grid) and uses itself, less
     * what the player has ({@link #owned}). Autocrafting cannot make these, so the give-missing key hands them over with the missing
     * ingredients.
     */
    public static Map<String, long[]> machineMade(BookmarkGrid grid, int groupId, ChainTotals totals) {
        final Map<String, long[]> out = new java.util.LinkedHashMap<>();
        final List<ItemStack> owned = owned();
        for (BookmarkGrid.Item item : grid.items) {
            if (item.groupId != groupId || item.type != 1 || item.recipeId == null || out.containsKey(item.id)) continue;
            final long[] used = totals.crafts().get(item.id);
            if (used == null) continue;
            final codechicken.nei.recipe.RecipeView view = RecipeBookmarks.resolve(item.id, item.recipeId);
            if (view == null || view.crafting() != codechicken.nei.recipe.RecipeView.Crafting.NONE) continue;
            long have = 0;
            for (ItemStack s : owned) if (codechicken.nei.item.FluidDisplay.idOf(s).equals(item.id)) have += s.getCount();
            if (used[0] - have > 0) out.put(item.id, new long[] { used[0] - have });
        }
        return out;
    }

    /**
     * What a crafting chain counts as already there: the inventory, the open container's own slots (as the crafting tree
     * counts them), and what other mods hold for the player ({@code API.addAvailableItems}).
     */
    private static List<ItemStack> owned() {
        final List<ItemStack> out = new java.util.ArrayList<>();
        final var player = Minecraft.getInstance().player;
        if (player != null) {
            for (int i = 0; i < 36; i++) {
                final ItemStack s = player.getInventory().getItem(i);
                if (!s.isEmpty()) out.add(s);
            }
        }
        out.addAll(ApiHooks.openStorage());
        out.addAll(ApiHooks.available());
        return out;
    }

    /** The filled buckets of these fluids (other ids are skipped), by the fluid's id. */
    static Map<net.minecraft.world.item.Item, String> bucketsOf(java.util.Collection<String> ids) {
        final Map<net.minecraft.world.item.Item, String> buckets = new java.util.HashMap<>();
        for (String id : ids) {
            if (!codechicken.nei.item.FluidDisplay.isFluidId(id)) continue;
            final codechicken.nei.item.ItemEntry entry = ItemList.find(id);
            final net.minecraft.world.level.material.Fluid fluid = entry == null ? null
                    : codechicken.nei.item.FluidDisplay.fluidOf(entry.stack);
            if (fluid == null) continue;
            final net.minecraft.world.item.Item bucket = codechicken.nei.item.FluidDisplay.bucketItem(fluid);
            if (bucket != net.minecraft.world.item.Items.AIR) buckets.put(bucket, id);
        }
        return buckets;
    }

    public static ChainTotals chainTotals(BookmarkGrid grid, int groupId, boolean shift) {
        final Map<String, long[]> outputs = new java.util.LinkedHashMap<>();
        final Map<String, long[]> inputs = new java.util.LinkedHashMap<>();
        final Map<String, long[]> crafts = new java.util.LinkedHashMap<>();
        final java.util.Set<String> tools = new java.util.HashSet<>();
        final Map<String, Integer> wear = new java.util.HashMap<>();
        for (BookmarkGrid.Item item : grid.items) {
            if (item.groupId != groupId) continue;
            final ChainMath.Calc calc = grid.calc.get(item);
            if (calc == null) continue;
            // as NEI's RecipeChainTooltipLineHandler: what is left over of a result once the chain has used what it needs,
            // and of an ingredient only what no recipe of the chain makes (ChainMath's shiftAmount)
            final long need = calc.shiftAmount;
            if (calc.type == ChainMath.Calc.INGREDIENT) {
                if (need <= 0) continue;
                final int perCraft = wear.computeIfAbsent(item.id, BookmarkPanel::toolWear);
                if (perCraft >= 0) tools.add(item.id);
                final long[] in = inputs.computeIfAbsent(item.id, k -> new long[1]);
                if (perCraft == 0) in[0] = 1; // unbreakable: one does every craft, also over several recipes
                else in[0] += perCraft > 0 ? need * perCraft : need;
                continue;
            }
            if (need > 0 && (calc.type == ChainMath.Calc.RESULT || shift && calc.type == ChainMath.Calc.REMAINDER)) {
                outputs.computeIfAbsent(item.id, k -> new long[1])[0] += need; // NEI: Shift adds the remainders
            }
            final long used = calc.amount() - need; // what the chain itself uses of this result
            if (shift && used > 0) crafts.computeIfAbsent(item.id, k -> new long[1])[0] += used; // NEI's Required Crafts
        }
        // NEI's Shift view: the ingredients against what is there (owned), what is missing and what you already have
        // (a tool: the durability its copies in the inventory have left)
        final Map<String, long[]> missing = new java.util.LinkedHashMap<>();
        final Map<String, long[]> available = new java.util.LinkedHashMap<>();
        if (shift) {
            final Map<String, Long> have = new java.util.HashMap<>();
            // a filled bucket of a fluid the chain needs counts as 1000 mB of it (the give-missing key hands fluids
            // over as buckets)
            final Map<net.minecraft.world.item.Item, String> buckets = bucketsOf(inputs.keySet());
            for (ItemStack s : owned()) {
                final String fluidId = buckets.get(s.getItem());
                if (fluidId != null) {
                    have.merge(fluidId, 1000L * s.getCount(), Long::sum);
                    continue;
                }
                final String id = codechicken.nei.item.FluidDisplay.idOf(s);
                final long n = tools.contains(id) && s.isDamageableItem() ? (long) (s.getMaxDamage() - s.getDamageValue()) * s.getCount()
                        : s.getCount();
                have.merge(id, n, Long::sum);
            }
            for (Map.Entry<String, long[]> e : inputs.entrySet()) {
                final long need = e.getValue()[0];
                final long got = Math.min(need, have.getOrDefault(e.getKey(), 0L));
                if (need - got > 0) missing.put(e.getKey(), new long[] { need - got });
                if (got > 0) available.put(e.getKey(), new long[] { got });
            }
        }
        return new ChainTotals(outputs, inputs, crafts, missing, available, tools, wear);
    }

    /**
     * NEI's {@code RecipeChainTooltipLineHandler} without Shift: "Crafting Chain" lists what the chain makes (aqua; one item a
     * row with its name when it is the only one, up to Max Vertical Tooltip Rows), "Ingredients" what it needs (yellow), with
     * the amounts the panel calculates. Items before fluids, then the larger amounts first. A tool's number is the durability
     * the chain takes from it, drawn in blue; an unbreakable tool's is a plain count (one).
     */
    private static List<ItemTooltip.ItemLine> chainLines(BookmarkGrid grid, int groupId) {
        final boolean shift = HotkeyHelp.isShiftDown();
        final ChainTotals t = chainTotals(grid, groupId, shift);
        final int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        final int maxRows = Math.max(1, (screenH - 26 - 40 - 13) / 18); // NEI's maxLineRows
        final List<ItemTooltip.ItemLine> lines = new java.util.ArrayList<>();
        final java.util.Set<String> worn = new java.util.HashSet<>(); // tools whose number is durability (blue)
        for (String id : t.tools()) if (t.wear().getOrDefault(id, 0) > 0) worn.add(id);
        // NEI's order: Crafting Chain, Required Crafts, Missing Items (Shift), Ingredients (with Shift: the ones you have)
        final List<Map<String, long[]>> maps = shift ? List.of(t.outputs(), t.crafts(), t.missing(), t.available())
                : List.of(t.outputs(), t.inputs());
        final String[] labels = shift ? new String[] { Lang.get("nei.bookmarks.chain_title"), Lang.get("nei.bookmarks.chain_crafts"), Lang.get("nei.bookmarks.chain_missing"), Lang.get("nei.bookmarks.chain_ingredients") }
                : new String[] { Lang.get("nei.bookmarks.chain_title"), Lang.get("nei.bookmarks.chain_ingredients") };
        final net.minecraft.ChatFormatting[] colors = shift
                ? new net.minecraft.ChatFormatting[] { net.minecraft.ChatFormatting.AQUA, net.minecraft.ChatFormatting.BLUE,
                        net.minecraft.ChatFormatting.RED, net.minecraft.ChatFormatting.YELLOW }
                : new net.minecraft.ChatFormatting[] { net.minecraft.ChatFormatting.AQUA, net.minecraft.ChatFormatting.YELLOW };
        for (int pass = 0; pass < maps.size(); pass++) {
            final Map<String, long[]> map = maps.get(pass);
            final List<Map.Entry<String, long[]>> entries = new java.util.ArrayList<>(map.entrySet());
            entries.removeIf(e -> ItemList.find(e.getKey()) == null);
            // items, then tools, then fluids; the larger amounts first
            entries.sort(java.util.Comparator.comparingInt((Map.Entry<String, long[]> e) ->
                            codechicken.nei.item.FluidDisplay.isFluidId(e.getKey()) ? 2 : t.tools().contains(e.getKey()) ? 1 : 0)
                    .thenComparingLong(e -> -e.getValue()[0]));
            final List<ItemStack> stacks = new java.util.ArrayList<>();
            final List<Long> amounts = new java.util.ArrayList<>();
            for (Map.Entry<String, long[]> e : entries) {
                stacks.add(ItemList.find(e.getKey()).stack);
                amounts.add(e.getValue()[0]);
            }
            if (stacks.isEmpty()) continue;
            // NEI: a single output, and with Shift the missing and the available ingredients, get one row per item with its name
            final boolean vertical = pass == 0 && stacks.size() == 1 || shift && pass >= 2;
            final ItemTooltip.ItemLine line = new ItemTooltip.ItemLine(labels[pass], colors[pass], stacks, amounts, null,
                    maxRows, vertical ? NEIConfig.BOOKMARK_VERTICAL_ROWS.getAsInt() : 0, false);
            line.durability = worn;
            lines.add(line);
        }
        fitToScreen(lines, screenH);
        return lines;
    }

    /**
     * NEI's {@code CompositeTooltipLineHandler#fitToScreen}: the lines share the screen's height. The shortest lines keep
     * their rows and each longer one gets a fair share of what is left, so the Shift view's lists stay on screen.
     */
    static void fitToScreen(List<ItemTooltip.ItemLine> lines, int screenH) {
        if (lines.isEmpty()) return;
        final List<ItemTooltip.ItemLine> ordered = new java.util.ArrayList<>(lines);
        ordered.sort(java.util.Comparator.comparingInt((ItemTooltip.ItemLine l) -> l.rows));
        int budget = (screenH - 26 - 40 - lines.size() * 13) / ItemTooltip.ItemLine.SLOT; // NEI's availableHeight
        int rest = ordered.size();
        for (ItemTooltip.ItemLine line : ordered) {
            final int fair = Math.max(1, budget / rest);
            if (line.rows > fair) line.setMaxRows(fair);
            budget -= line.rows;
            rest--;
        }
    }

    /**
     * NEI's {@code getNextSlot}: a dropped stack becomes a plain bookmark at the end of the default group, so it goes after
     * the last slot, or to the next row when the last row belongs to another group or the default group is a todo list.
     * Nothing is lit when that slot is on another page.
     */
    private void drawNextSlot(GuiGraphics g, BookmarkGrid grid, BookmarkLayout lay, int page) {
        int next = lay.maxSlot;
        if (next % columns != 0) {
            final Integer last = lay.slotToItem.get(next - 1);
            final boolean otherGroup = last == null || grid.layoutItems().get(last).groupId != BookmarkGrid.DEFAULT_GROUP_ID;
            if (otherGroup || grid.group(BookmarkGrid.DEFAULT_GROUP_ID).todo) next += columns - next % columns;
        }
        final int rel = next - page * perPage();
        if (rel < 0 || rel >= perPage()) return;
        final int cx = gridX() + (rel % columns) * SLOT;
        final int cy = gridY + (rel / columns) * SLOT;
        g.fill(cx, cy, cx + SLOT, cy + SLOT, HIGHLIGHT);
    }

    /** NEI's {@code calculateGroupBorders} + {@code drawBorder}; shortcut: 1px lines, NEI's are 0.75px wide. */
    private void drawBorders(GuiGraphics g, BookmarkGrid grid, BookmarkLayout lay, List<BookmarkGrid.Item> laid,
            int start, BookmarkGrid.Item hoveredSlot, Ctx ctx) {
        final Map<Integer, String> keys = grid.borderKeys(lay);

        for (Map.Entry<Integer, Integer> slot : lay.slotToItem.entrySet()) {
            final int abs = slot.getKey();
            final int rel = abs - start;
            if (rel < 0 || rel >= perPage()) continue;

            final BookmarkGrid.Item item = laid.get(slot.getValue());
            final int cx = gridX() + (rel % columns) * SLOT;
            final int cy = gridY + (rel / columns) * SLOT;
            // NEI's BookmarksGridSlot#beforeDraw: with Ctrl or Shift held the slots of the hovered recipe / row / group are
            // coloured by what they are (ingredient, result, remainder); otherwise only the hovered slot is lit
            final int shownColor = shownColor(grid, item, abs, ctx);
            if (shownColor == 0 && item != hoveredSlot && item.type != 2 && item.recipeId != null
                    && NEIConfig.BOOKMARK_MARKER.getAsInt() == 2) {
                // NEI's drawMerkerBackground: Show Recipe Marker = Background (not while Shift shows a chain's amounts)
                final ChainMath.Calc calc = grid.calc.get(item);
                if (!(calc != null && shownOf(grid, item, calc, abs, ctx) == Shown.SHIFT)) {
                    final boolean fluid = codechicken.nei.item.FluidDisplay.isFluidId(item.id);
                    final boolean remainder = calc != null && calc.shiftAmount > 0 && calc.type == ChainMath.Calc.REMAINDER;
                    Gfx.fill(g, cx, cy, cx + SLOT, cy + SLOT, remainder ? (fluid ? 0x44A033A0 : 0x33A033A0) : (fluid ? 0x5566CCFF : 0x3366CCFF));
                }
            }
            if (shownColor != 0) Gfx.fill(g, cx, cy, cx + SLOT, cy + SLOT, shownColor);
            else if (item == hoveredSlot) Gfx.fill(g, cx, cy, cx + SLOT, cy + SLOT, HIGHLIGHT);

            final String key = keys.get(abs);
            if (key == null) continue;
            final BookmarkGrid.Group group = grid.group(item.groupId);
            final int color = !group.crafting ? BORDER_NONE : group.collapsed ? BORDER_CHAIN : BORDER_RECIPE;

            if (rel % columns == 0 || !key.equals(keys.get(abs - 1))) rect(g, cx, cy, 1, SLOT, color);
            if (rel % columns == columns - 1 || !key.equals(keys.get(abs + 1))) rect(g, cx + SLOT - 1, cy, 1, SLOT, color);
            if (!key.equals(keys.get(abs - columns))) rect(g, cx, cy, SLOT, 1, color);
            if (!key.equals(keys.get(abs + columns))) rect(g, cx, cy + SLOT - 1, SLOT, 1, color);
        }
    }

    /** Text at half size, as NEI draws amounts and markers over a slot ({@code NEIClientUtils#drawNEIOverlayText}). */
    private static void smallText(GuiGraphics g, Font font, String text, float x, float y, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(0.5f, 0.5f, 1f);
        Gfx.text(g, font, Component.literal(text), 0, 0, 0xFF000000 | color, true);
        g.pose().popPose();
    }

    private static String readable(long n) {
        return n < 10_000 ? String.valueOf(n) : n < 1_000_000 ? n / 1000 + "K" : n / 1_000_000 + "M";
    }

    /**
     * The amount (bottom right) and, on the first result of a recipe, the "xN" recipe marker (top left), as in NEI's
     * {@code BookmarksGridSlot#drawStackSize} / {@code afterDraw}. In a crafting chain group the amount is the
     * calculated one.
     */
    private void drawAmounts(GuiGraphics g, Font font, BookmarkGrid grid, BookmarkLayout lay,
            List<BookmarkGrid.Item> laid, int absSlot, BookmarkGrid.Item item, int cx, int cy, Ctx ctx) {
        final ChainMath.Calc calc = grid.calc.get(item);
        final Shown shown = shownOf(grid, item, calc, absSlot, ctx);
        // NEI's drawStackSize: the amount the player set (Ctrl, or no chain), the amount still to gather (Shift) or the calculated one
        final long amount = shown == null || shown == Shown.REAL || calc == null ? item.amount
                : shown == Shown.SHIFT ? calc.shiftAmount : calc.amount();

        if (amount > 0 || shown == Shown.REAL && item.factor > 0) {
            final String text = codechicken.nei.item.FluidDisplay.isFluidId(item.id) ? codechicken.nei.item.FluidDisplay.amountLabel(amount) : readable(amount);
            smallText(g, font, text, cx + 17 - font.width(text) * 0.5f, cy + 17 - 4.5f, 0xFFFFFF);
        }

        if (item.type == 2 || item.recipeId == null) return; // NEI: no marker on ingredients or without a recipe

        // first result of its recipe on a row
        final Integer prevIndex = lay.slotToItem.get(absSlot - 1);
        final BookmarkGrid.Item prev = prevIndex == null || absSlot % columns == 0 ? null : laid.get(prevIndex);
        final boolean todo = grid.group(item.groupId).todo;
        final boolean first = (absSlot % columns == 0 || !todo)
                && (prev == null || prev.type == 2 || !item.recipeId.equals(prev.recipeId));
        final int markerColor = NEIConfig.color(NEIConfig.BOOKMARK_MARKER_COLOR) & 0xFFFFFF;

        if (first) {
            final long real = calc != null ? calc.realMultiplier : item.factor <= 0 ? 0 : item.amount / item.factor;
            if (shown == Shown.REAL) {
                smallText(g, font, "x" + readable(real), cx + 1, cy + 1, 0xFFFFFF);
            } else if (shown == Shown.SHIFT) {
                smallText(g, font, "x" + readable(calc != null ? calc.multiplier : real), cx + 1, cy + 1, 0xFFFFFF);
            } else if (grid.isOutputRecipe(item.groupId, item.recipeId) || real > 1) {
                smallText(g, font, "x" + readable(real), cx + 1, cy + 1, markerColor);
            }
        }

        // NEI's drawRecipeMarker: the recipe type's icon (Show Handler Icon), else with Show Recipe Marker = Text an "R" at the
        // top right; on the first result of the recipe, or on every result while the marker is Text
        final int markerMode = NEIConfig.BOOKMARK_MARKER.getAsInt();
        if (first || markerMode == 1) {
            final ItemStack icon = NEIConfig.BOOKMARK_HANDLER_ICON.getAsBoolean() ? RecipeBookmarks.handlerIcon(item.id, item.recipeId) : ItemStack.EMPTY;
            if (!icon.isEmpty()) {
                final float f = 0.4f; // NEI: 40% of the slot, in its top right corner
                g.pose().pushPose();
                g.pose().translate(cx + 2 + 16 - 16 * f, cy, 0f);
                g.pose().scale(f, f, 1f);
                Draw.stack(g, icon, 0, 0);
                g.pose().popPose();
            } else if (markerMode == 1) {
                smallText(g, font, "R", cx + 17 - font.width("R") * 0.5f, cy + 1, markerColor);
            }
        }
    }

    // ---- NEI's ShownItemType: what Ctrl and Shift show while hovering ----

    private enum Shown { REAL, SHIFT, CALCULATED }

    /** NEI's {@code BookmarkMouseContext}: what is under the mouse. {@code slot} is -1 over an empty cell of a row. */
    private record Ctx(int groupId, int row, int slot, String recipeId, boolean ctrl, boolean shift) {}

    private Ctx contextAt(BookmarkGrid grid, BookmarkLayout lay, List<BookmarkGrid.Item> laid, double mx, double my) {
        if (dragging || sorting() || !isVisible() || mx < gridX() || my < gridY) return null;
        final int col = (int) ((mx - gridX()) / SLOT);
        final int row = (int) ((my - gridY) / SLOT);
        if (col >= columns || row >= rows) return null;
        final boolean ctrl = HotkeyHelp.isCtrlDown();
        final boolean shift = HotkeyHelp.isShiftDown();
        if (!ctrl && !shift) return null; // only these two change what is shown

        final int abs = page() * perPage() + row * columns + col;
        final Integer index = lay.slotToItem.get(abs);
        if (index != null) {
            final BookmarkGrid.Item item = laid.get(index);
            return new Ctx(item.groupId, abs / columns, abs, item.recipeId, ctrl, shift);
        }
        // an empty cell: the row speaks for its first item
        final int rowAbs = abs / columns;
        for (int c = 0; c < columns; c++) {
            final Integer first = lay.slotToItem.get(rowAbs * columns + c);
            if (first == null) continue;
            final BookmarkGrid.Item item = laid.get(first);
            final int groupId = lay.groupOfRow(rowAbs);
            return new Ctx(groupId, rowAbs, -1, grid.group(groupId).collapsed ? null : item.recipeId, ctrl, shift);
        }
        return null;
    }

    /** NEI's {@code getShownItemType} with {@code showShiftItem} / {@code showRealItem}. */
    private Shown shownOf(BookmarkGrid grid, BookmarkGrid.Item item, ChainMath.Calc calc, int abs, Ctx ctx) {
        if (ctx != null && item.groupId == ctx.groupId()) {
            final BookmarkGrid.Group group = grid.group(item.groupId);
            final int row = abs / columns;
            if (ctx.shift() && (abs == ctx.slot() || group.crafting
                    || item.type == 0 && group.todo && row == ctx.row()
                    || item.inRecipe(ctx.recipeId(), ctx.groupId()))) {
                return Shown.SHIFT;
            }
            if (ctx.ctrl() && (abs == ctx.slot() || group.collapsed
                    || ctx.recipeId() == null && group.todo && row == ctx.row()
                    || item.inRecipe(ctx.recipeId(), ctx.groupId())
                    || group.crafting && ctx.recipeId() != null && ctx.recipeId().equals(item.recipeId))) {
                return Shown.REAL;
            }
        }
        return calc != null ? Shown.CALCULATED : null;
    }

    /** The background of a slot while Ctrl / Shift show its amount, or 0. NEI's {@code beforeDraw} and {@code drawBackground}. */
    private int shownColor(BookmarkGrid grid, BookmarkGrid.Item item, int abs, Ctx ctx) {
        final ChainMath.Calc calc = grid.calc.get(item);
        final Shown shown = shownOf(grid, item, calc, abs, ctx);
        final BookmarkGrid.Group group = grid.group(item.groupId);
        int type = -1;
        if (shown == Shown.REAL) {
            type = realType(item, calc, group);
        } else if (shown == Shown.SHIFT) {
            if (calc != null) type = calc.shiftAmount > 0 ? calc.type : -1;
            else if (!group.crafting) type = realType(item, calc, group);
        }
        return switch (type) {
            case ChainMath.Calc.INGREDIENT -> 0x6645DA75;
            case ChainMath.Calc.RESULT -> 0x9966CCFF;
            case ChainMath.Calc.REMAINDER -> 0x55A033A0;
            default -> 0;
        };
    }

    /** NEI's {@code realType}: what the slot is when the amounts are the ones the player set. */
    private static int realType(BookmarkGrid.Item item, ChainMath.Calc calc, BookmarkGrid.Group group) {
        if (group.crafting && calc != null) return calc.type == ChainMath.Calc.INGREDIENT ? ChainMath.Calc.INGREDIENT : ChainMath.Calc.RESULT;
        return item.type == 2 || group.crafting && item.recipeId == null ? ChainMath.Calc.INGREDIENT : ChainMath.Calc.RESULT;
    }

    /** NEI's {@code BookmarkGrid#draw} strip part, ported line by line. */
    private void drawStrip(GuiGraphics g, BookmarkLayout lay, int page, int mx, int my) {
        final int rowShift = page * rows;
        final int totalRows = lay.rowCount();
        if (totalRows == 0 || !lay.rowToGroup.containsKey(rowShift)) return;

        Map<Integer, Integer> groups = lay.rowToGroup;
        if (dragging && dragEndRow != -1) {
            groups = BookmarkLayout.prepareGroups(groups, dragGroup, dragStartRow, dragEndRow);
        } else if (!dragging) {
            final int focused = stripRow(mx, my);
            if (focused != -1) rect(g, gridX() - STRIP, gridY + focused * SLOT, STRIP, SLOT, HIGHLIGHT);
        }

        final int lastRow = Math.min(rows - 1, totalRows - 1 - rowShift);
        final int previousPageGroup = groups.getOrDefault(rowShift - 1, BookmarkLayout.DEFAULT_GROUP);
        final int nextPageGroup = groups.getOrDefault(rowShift + rows, BookmarkLayout.DEFAULT_GROUP);
        int previous = BookmarkLayout.DEFAULT_GROUP;
        int groupStart = -2;

        if (previousPageGroup == groups.get(rowShift)) {
            previous = previousPageGroup;
            groupStart = -1;
        }

        for (int row = 0; row < rows && groups.containsKey(rowShift + row); row++) {
            final int group = groups.get(rowShift + row);

            if (groupStart != -2 && previous != group) {
                if (previous != BookmarkLayout.DEFAULT_GROUP) drawGroup(g, groupStart, row - 1, previous);
                else drawShadow(g, groupStart, row - 1);
                groupStart = -2;
            }
            if (groupStart == -2) groupStart = row;
            previous = group;
        }

        if (groupStart != -2) {
            final int end = nextPageGroup != BookmarkLayout.DEFAULT_GROUP
                    && groups.containsKey(rowShift + rows - 1) && nextPageGroup == groups.get(rowShift + rows - 1)
                            ? rows
                            : lastRow;
            if (previous != BookmarkLayout.DEFAULT_GROUP) drawGroup(g, groupStart, end, previous);
            else drawShadow(g, groupStart, end);
        }
    }

    /** NEI's {@code BookmarkGrid#drawGroup}: the strip is green for a crafting chain group (GROUP_CHAIN_COLOR), grey otherwise. */
    private void drawGroup(GuiGraphics g, int rowStart, int rowEnd, int groupId) {
        final int color = Bookmarks.grid().group(groupId).crafting ? BORDER_CHAIN : GROUP_COLOR;
        final int half = STRIP / 2;
        final int pad = SLOT / 4;
        final int left = gridX() - half - 1;
        int height = (Math.min(rowEnd, rows - 1) - Math.max(0, rowStart) + 1) * SLOT;
        int y = gridY + Math.max(0, rowStart) * SLOT;

        if (rowStart >= 0) {
            rect(g, left, gridY + rowStart * SLOT + pad, half, 1, color);
            y += pad + 1;
            height -= pad + 1;
        }
        if (rowEnd < rows) {
            rect(g, left, gridY + (rowEnd + 1) * SLOT - pad, half, 1, color);
            height -= pad;
        }
        rect(g, left, y, 1, height, color);
    }

    private void drawShadow(GuiGraphics g, int rowStart, int rowEnd) {
        final int y = gridY + Math.max(0, rowStart) * SLOT;
        final int height = (Math.min(rowEnd, rows - 1) - Math.max(0, rowStart) + 1) * SLOT;
        rect(g, gridX() - STRIP / 2 - 1, y + 2, 1, height - 4, SHADOW_COLOR);
    }
}
