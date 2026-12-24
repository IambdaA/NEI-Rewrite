package codechicken.nei.client;

import codechicken.nei.item.Stacks;
import java.util.List;
import java.util.function.Supplier;

import codechicken.nei.Collapsible;
import codechicken.nei.ItemList;
import codechicken.nei.Lang;
import codechicken.nei.NEIConfig;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.item.ItemGroups;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * A paged grid of items with a page row, like NEI's side panels. The right-hand item list puts the page row above the
 * grid; the left-hand bookmark panel puts it below. Layout, paging and hit testing are plain arithmetic; only
 * {@link #render} touches the GUI API.
 */
public final class ItemPanel {

    /** NEI's {@code ItemsGrid.SLOT_SIZE}: 18, or what Item Panel Scale makes it (shared by every panel, the bookmarks too). */
    public static int SLOT = 18;

    /** NEI's {@code ItemsPanelGrid#updateScale}: {@code 2 + ceil(8 * scale / 100) * 2}. */
    static void updateScale() {
        SLOT = 2 + (int) Math.ceil(8f * codechicken.nei.NEIConfig.ITEM_PANEL_SCALE.getAsInt() / 100) * 2;
        BookmarkPanel.SLOT = SLOT;
    }
    private static final int BTN = 16; // NEI's page row buttons
    private static final Component PREV_TEXT = Component.literal("<");
    private static final Component NEXT_TEXT = Component.literal(">");

    private final Supplier<List<ItemEntry>> source;
    private final boolean navBottom;
    private boolean liveArrows;

    /** For the preset grids, whose page arrows NEI never greys out. */
    ItemPanel withLiveArrows() {
        liveArrows = true;
        return this;
    }
    private final String[] emptyHint;
    private final HotkeyHelp.Where where;
    private java.util.function.ToIntFunction<ItemEntry> amounts;
    private java.util.function.Predicate<ItemEntry> selected;
    private boolean collapsible;
    private boolean loadingBar;
    private List<ItemEntry> arrangedFrom;
    private int arrangedVersion = -1;
    private ItemGroups.Arranged<ItemEntry> arranged;

    private int x;
    private int gridY;
    private int navY;
    private int columns;
    private int rows;
    private int page;
    /** Slots under the potion effect boxes (NEI's hideItemPanelSlot) are left out; the items continue in the next slot. */
    private boolean[] hidden = new boolean[0];
    private int[] rank = new int[0]; // slot -> how many shown slots come before it
    private int[] slotGroup = new int[0];
    private int shownSlots;
    private boolean nav = true;
    private List<int[]> maskAreas;
    private int maskX = Integer.MIN_VALUE;
    private int maskY;
    private int maskCols;
    private int maskRows;
    private int maskSlot;
    private final Gfx.PageCache pageCache = new Gfx.PageCache();
    private int[] fallbackSlots = new int[0];
    private int fallbackCount;

    /** The item list groups similar items into one slot (NEI's collapsible items). */
    public ItemPanel withCollapsible() {
        collapsible = true;
        return this;
    }

    /** What is shown: the source, or the source with its collapsible groups folded. */
    private List<ItemEntry> items() {
        final List<ItemEntry> raw = source.get();
        if (!collapsible || Collapsible.isEmpty() || raw.isEmpty()) {
            arranged = null;
            return raw;
        }
        if (arranged == null || arrangedFrom != raw || arrangedVersion != Collapsible.version()) {
            arrangedFrom = raw;
            arrangedVersion = Collapsible.version();
            arranged = ItemGroups.arrange(raw, Collapsible::groupIndex, Collapsible::isExpanded);
        }
        return arranged.shown;
    }

    /** Group index of the shown item at this index, or -1; a group of one item does not count (NEI draws it plain). */
    private int groupAtIndex(int index) {
        items();
        return groupAtIndexFast(index);
    }

    private int groupAtIndexFast(int index) {
        if (arranged == null) return -1;
        final int g = arranged.groupAt(index);
        return g >= 0 && arranged.members.get(g).size() > 1 ? g : -1;
    }

    /** Stacks with the amount as their count, kept between frames instead of a copy per slot per frame. */
    private final java.util.IdentityHashMap<ItemEntry, net.minecraft.world.item.ItemStack> countedStacks = new java.util.IdentityHashMap<>();

    private net.minecraft.world.item.ItemStack counted(ItemEntry entry, int n) {
        net.minecraft.world.item.ItemStack s = countedStacks.get(entry);
        if (s == null || s.getCount() != n) {
            if (countedStacks.size() > 4096) countedStacks.clear();
            s = Stacks.withCount(entry.stack, n);
            countedStacks.put(entry, s);
        }
        return s;
    }

    private boolean groupButtonShown() {
        return collapsible && nav && !Collapsible.isEmpty() && !items().isEmpty();
    }

    private int groupButtonX() {
        return x + gridW() - 2 * BTN - 2;
    }

    /** No page row (NEI's history panel is just a grid; extra items are cut off). */
    public ItemPanel withoutNav() {
        nav = false;
        return this;
    }

    /**
     * @param source    what to show; called often, so it must be cheap
     * @param navBottom true to put the page row under the grid instead of above it
     * @param emptyHint lines of text shown while the source is empty
     */
    /** While the item list is still being made, shows a loading bar with a hint to the setting that makes it earlier. */
    public ItemPanel withLoadingBar() {
        loadingBar = true;
        return this;
    }

    public ItemPanel(Supplier<List<ItemEntry>> source, boolean navBottom, String... emptyHint) {
        this.source = source;
        this.navBottom = navBottom;
        this.emptyHint = emptyHint;
        this.where = navBottom ? HotkeyHelp.Where.BOOKMARK : HotkeyHelp.Where.LIST;
    }

    /** Draws a green background behind the items for which this is true (NEI's preset editor marks its items so). */
    public ItemPanel withSelected(java.util.function.Predicate<ItemEntry> selected) {
        this.selected = selected;
        return this;
    }

    /** Shows an amount on each item (only when above 1), e.g. bookmark quantities. */
    public ItemPanel withAmounts(java.util.function.ToIntFunction<ItemEntry> amounts) {
        this.amounts = amounts;
        return this;
    }

    /**
     * Sets the area available (screen coordinates). The page row takes {@code BTN + 2} pixels at the top (or bottom,
     * for a bottom panel) of that area, so callers leave room for it.
     */
    public void layout(int left, int right, int top, int bottom) {
        this.x = left;
        this.columns = Math.max(0, (right - left) / SLOT);
        if (navBottom) {
            this.navY = bottom - BTN;
            this.gridY = top;
            this.rows = Math.max(0, (navY - 2 - top) / SLOT);
        } else {
            this.navY = top;
            this.gridY = nav ? top + BTN + 2 : top;
            this.rows = Math.max(0, (bottom - gridY) / SLOT);
        }
        refreshMask();
        clampPage();
    }

    /** Called with every layout (every frame): redone only when exclusion areas or grid bounds change. */
    private void refreshMask() {
        final List<int[]> areas = GuiAreas.current(); // other mods' widgets, JEI's exclusion areas, the potion boxes
        if (areas == maskAreas && maskX == x && maskY == gridY && maskCols == columns && maskRows == rows && maskSlot == SLOT) {
            return;
        }
        maskAreas = areas;
        maskX = x;
        maskY = gridY;
        maskCols = columns;
        maskRows = rows;
        maskSlot = SLOT;
        final int n = Math.max(0, columns * rows);
        if (hidden.length != n) {
            hidden = new boolean[n];
            rank = new int[n];
        }
        int count = 0;
        for (int s = 0; s < n; s++) {
            hidden[s] = EffectAreas.hits(areas, x + (s % columns) * SLOT, gridY + (s / columns) * SLOT, SLOT, SLOT);
            rank[s] = count;
            if (!hidden[s]) count++;
        }
        shownSlots = count;
    }

    private int gridW() {
        return columns * SLOT;
    }

    public boolean isVisible() {
        return columns >= 3 && rows >= 1;
    }

    public void resetPage() {
        page = 0;
    }

    public void changePage(int delta) {
        page = Math.floorMod(page + delta, pageCount()); // as in NEI, the last page leads back to the first
    }

    /** NEI's page buttons, "<" and ">", greyed out while there is only one page. */
    static void pageArrows(GuiGraphics g, int mx, int my, int prevX, int nextX, int y, boolean enabled) {
        pageArrow(g, PREV_TEXT, prevX, y, enabled, enabled && Draw.in(mx, my, prevX, y, BTN, BTN));
        pageArrow(g, NEXT_TEXT, nextX, y, enabled, enabled && Draw.in(mx, my, nextX, y, BTN, BTN));
    }

    static void pageArrow(GuiGraphics g, Component text, int x, int y, boolean enabled, boolean hover) {
        Gfx.batched(g, () -> Draw.neiButton(g, x, y, BTN, BTN, !enabled ? 0 : hover ? 2 : 1));
        final Font font = Minecraft.getInstance().font;
        final int color = !enabled ? 0xFF601010 : hover ? 0xFFFFFFA0 : 0xFFE0E0E0; // NEI's button label colours
        final int tx = x + BTN / 2 - font.width(text) / 2;
        Gfx.text(g, font, text, tx, y + (BTN - 8) / 2, color, true);
    }

    private int perPage() {
        return Math.max(1, shownSlots);
    }

    public int pageCount() {
        return Math.max(1, (items().size() + perPage() - 1) / perPage());
    }

    private void clampPage() {
        page = Math.max(0, Math.min(page, pageCount() - 1));
    }

    /** True if the point is on the grid or the page row (and not on something another mod draws there). */
    public boolean contains(double mx, double my) {
        if (!isVisible()) return false;
        if (GuiAreas.contains(mx, my)) return false; // the click belongs to that mod's widget
        final int top = nav ? Math.min(gridY, navY) : gridY;
        final int bottom = nav ? Math.max(gridY + rows * SLOT, navY + BTN) : gridY + rows * SLOT;
        return mx >= x && mx < x + gridW() && my >= top && my < bottom;
    }

    /** Handles clicks on the page buttons. Returns true if the click was consumed. */
    public boolean mouseClicked(double mx, double my, int button) {
        if (!nav || !isVisible() || items().isEmpty()) return false; // as in NEI, no page row without items
        // NEI's "G" button: left toggles every group, right closes them all
        if (groupButtonShown() && Draw.in(mx, my, groupButtonX(), navY, BTN, BTN) && (button == 0 || button == 1)) {
            Collapsible.toggleAll(button == 1 ? Boolean.FALSE : null);
            return true;
        }
        if (button != 0 && button != 1) return false;
        // as in NEI: a left click turns one page, a right click goes to the first or the last page
        if (Draw.in(mx, my, x, navY, BTN, BTN)) {
            if (button == 1) page = 0;
            else changePage(-1);
            return true;
        }
        if (Draw.in(mx, my, x + gridW() - BTN, navY, BTN, BTN)) {
            if (button == 1) page = pageCount() - 1;
            else changePage(1);
            return true;
        }
        return false;
    }

    /** NEI's Alt + click on a grouped item: opens or closes its group. Returns true if it did. */
    public boolean altClicked(double mx, double my) {
        final int index = indexAt(mx, my);
        if (index < 0 || arranged == null || arranged.forceExpand) return false;
        final int group = groupAtIndex(index);
        if (group < 0) return false;
        Collapsible.setExpanded(group, !Collapsible.isExpanded(group));
        return true;
    }

    private int indexAt(double mx, double my) {
        if (!isVisible() || mx < x || my < gridY) return -1;
        final int col = (int) ((mx - x) / SLOT);
        final int row = (int) ((my - gridY) / SLOT);
        if (col >= columns || row >= rows) return -1;
        final int slot = row * columns + col;
        if (slot >= hidden.length || hidden[slot]) return -1;
        final int index = page * perPage() + rank[slot];
        return index < items().size() ? index : -1;
    }

    /** The entries on the current page, in order. */
    public List<ItemEntry> visibleEntries() {
        if (!isVisible()) return List.of();
        final List<ItemEntry> items = items();
        final int from = Math.min(items.size(), page * perPage());
        return List.copyOf(items.subList(from, Math.min(items.size(), from + perPage())));
    }

    /** The entry under the mouse, or null. */
    public ItemEntry entryAt(double mx, double my) {
        if (!isVisible() || mx < x || my < gridY) return null;
        final int col = (int) ((mx - x) / SLOT);
        final int row = (int) ((my - gridY) / SLOT);
        if (col >= columns || row >= rows) return null;

        final int slot = row * columns + col;
        if (slot >= hidden.length || hidden[slot]) return null;
        final List<ItemEntry> items = items();
        final int index = page * perPage() + rank[slot];
        return index < items.size() ? items.get(index) : null;
    }

    private static List<String> wrap(Font font, String text, int width) {
        final List<String> lines = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && font.width(line + " " + word) > width) {
                lines.add(line.toString());
                line = new StringBuilder();
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }

    private void drawLoading(GuiGraphics g, Font font) {
        final float progress = ItemList.loadProgress();
        final int width = Math.max(40, gridW() - 4);
        int y = gridY + 2;
        final String title = Lang.get("nei.loading.title", Math.round(progress * 100));
        final int barX = x + 2;
        Gfx.text(g, font, Component.literal(title), barX, y, 0xFFFFFFFF, true);
        y += 12;
        Gfx.fill(g, barX, y, barX + width, y + 6, 0xFF202020);
        Gfx.fill(g, barX, y, barX + width, y + 1, 0xFF000000);
        Gfx.fill(g, barX + 1, y + 1, barX + 1 + Math.round((width - 2) * progress), y + 5, 0xFF55AA55);
        y += 12;
        for (String key : new String[] {"nei.loading.note", "nei.loading.setting"}) {
            for (String line : wrap(font, Lang.get(key), width)) {
                Gfx.text(g, font, Component.literal(line), barX, y, 0xFFA0A0A0, true);
                y += 10;
            }
            y += 4;
        }
    }

    public void render(GuiGraphics g, int mx, int my, int sw, int sh) {
        if (!isVisible()) return;
        clampPage();

        final Font font = Minecraft.getInstance().font;
        final List<ItemEntry> items = items();
        final int start = page * perPage();
        final ItemEntry hovered = entryAt(mx, my);

        if (nav && (liveArrows || !items.isEmpty())) { // NEI adds the page row only when the list has items; its preset grids always
            // page row: [<]   page/total   [>]
            pageArrows(g, mx, my, x, x + gridW() - BTN, navY, liveArrows || pageCount() > 1);

            final String label = (page + 1) + "/" + pageCount();
            Gfx.text(g, font, Component.literal(label), x + (gridW() - font.width(label)) / 2, navY + 5, 0xFFFFFFFF, true);
        }

        if (items.isEmpty() && loadingBar && ItemList.isLoading()) {
            drawLoading(g, font);
            return;
        }

        if (items.isEmpty()) {
            for (int i = 0; i < emptyHint.length; i++) {
                Gfx.text(g, font, Component.literal(emptyHint[i]), x + 2, gridY + 2 + i * 10, 0xFFA0A0A0, true);
            }
            return;
        }

        // NEI's order: highlight and group backgrounds, then group borders, then the items
        final int hoveredIndex = indexAt(mx, my);
        final int slots = hidden.length;
        if (slotGroup.length != slots) slotGroup = new int[slots];
        java.util.Arrays.fill(slotGroup, -1);
        boolean anyGroup = false;
        if (arranged != null) {
            for (int i = 0; i < slots; i++) {
                if (!hidden[i] && start + rank[i] < items.size()) {
                    final int gr = groupAtIndexFast(start + rank[i]);
                    slotGroup[i] = gr;
                    if (gr >= 0) anyGroup = true;
                }
            }
        }

        final int collapsedBg = anyGroup ? NEIConfig.color(NEIConfig.COLLAPSIBLE_COLLAPSED_COLOR) : 0;
        final int expandedBg = anyGroup ? NEIConfig.color(NEIConfig.COLLAPSIBLE_EXPANDED_COLOR) : 0;
        final boolean force = arranged != null && arranged.forceExpand;
        final boolean hasGroups = anyGroup;

        Gfx.batched(g, () -> {
        for (int i = 0; i < slots; i++) {
            if (hidden[i]) continue;
            final int index = start + rank[i];
            if (index >= items.size()) break;
            final int cx = x + (i % columns) * SLOT;
            final int cy = gridY + (i / columns) * SLOT;

            if (index == hoveredIndex) Gfx.fill(g, cx, cy, cx + SLOT, cy + SLOT, 0xEE555555);
            if (selected != null && selected.test(items.get(index))) Gfx.fill(g, cx, cy, cx + SLOT, cy + SLOT, 0x9955AA55);
            if (slotGroup[i] >= 0) {
                Gfx.fill(g, cx, cy, cx + SLOT, cy + SLOT, force || Collapsible.isExpanded(slotGroup[i]) ? expandedBg : collapsedBg);
            }
        }

        if (hasGroups) {
            for (int i = 0; i < slots; i++) {
                if (slotGroup[i] < 0) continue;
                final int cx = x + (i % columns) * SLOT;
                final int cy = gridY + (i / columns) * SLOT;
                final int bg = force || Collapsible.isExpanded(slotGroup[i]) ? expandedBg : collapsedBg;
                final int border = (bg & 0xFFFFFF) | (Math.min(((bg >>> 24) + 102), 255) << 24); // NEI's darkerColor
                final int col = i % columns;

                if (col == 0 || slotGroup[i - 1] != slotGroup[i]) Gfx.fill(g, cx, cy, cx + 1, cy + SLOT, border);
                if (col == columns - 1 || i + 1 >= slotGroup.length || slotGroup[i + 1] != slotGroup[i]) {
                    Gfx.fill(g, cx + SLOT - 1, cy, cx + SLOT, cy + SLOT, border);
                }
                if (i - columns < 0 || slotGroup[i - columns] != slotGroup[i]) Gfx.fill(g, cx, cy, cx + SLOT, cy + 1, border);
                if (i + columns >= slotGroup.length || slotGroup[i + columns] != slotGroup[i]) {
                    Gfx.fill(g, cx, cy + SLOT - 1, cx + SLOT, cy + SLOT, border);
                }
            }
        }
        });

        pageCache.begin();
        if (fallbackSlots.length < slots) fallbackSlots = new int[slots];
        fallbackCount = 0;
        for (int i = 0; i < slots; i++) {
            if (hidden[i]) continue;
            final int index = start + rank[i];
            if (index >= items.size()) break;

            final ItemEntry entry = items.get(index);
            final int cx = x + (i % columns) * SLOT;
            final int cy = gridY + (i / columns) * SLOT;
            final boolean collapsed = slotGroup[i] >= 0 && !force && !Collapsible.isExpanded(slotGroup[i]);
            if (collapsed || !pageCache.offer(i, entry.stack, cx + 1, cy + 1)) {
                fallbackSlots[fallbackCount++] = i;
            }
        }
        pageCache.draw(g, SLOT, slotIdx -> {
            if (fallbackSlots.length <= fallbackCount) fallbackSlots = java.util.Arrays.copyOf(fallbackSlots, fallbackSlots.length << 1);
            fallbackSlots[fallbackCount++] = slotIdx;
        });

        for (int f = 0; f < fallbackCount; f++) {
            final int i = fallbackSlots[f];
            final ItemEntry entry = items.get(start + rank[i]);
            final int cx = x + (i % columns) * SLOT;
            final int cy = gridY + (i / columns) * SLOT;

            Draw.beginSlotScale(g, cx, cy, SLOT);
            if (slotGroup[i] >= 0 && !force && !Collapsible.isExpanded(slotGroup[i])) {
                // a collapsed group: its last item peeks out from behind the first
                final List<ItemEntry> all = arranged.members.get(slotGroup[i]);
                Draw.stack(g, all.get(all.size() - 1).stack, cx + 2, cy);
                Draw.stack(g, entry.stack, cx - 1, cy + 3);
            } else {
                Draw.stack(g, entry.stack, cx + 1, cy + 1);
            }
            Draw.endSlotScale(g, SLOT);
        }

        if (amounts != null) {
            for (int i = 0; i < slots; i++) {
                if (hidden[i]) continue;
                final int index = start + rank[i];
                if (index >= items.size()) break;
                final ItemEntry entry = items.get(index);
                final int n = amounts.applyAsInt(entry);
                if (n > 1) {
                    final int cx = x + (i % columns) * SLOT;
                    final int cy = gridY + (i / columns) * SLOT;
                    Draw.beginSlotScale(g, cx, cy, SLOT);
                    Gfx.decorations(g, font, counted(entry, n), cx + 1, cy + 1);
                    Draw.endSlotScale(g, SLOT);
                }
            }
        }

        if (groupButtonShown()) {
            final boolean over = Draw.in(mx, my, groupButtonX(), navY, BTN, BTN);
            pageArrow(g, Lang.of("nei.itempanel.group_glyph"), groupButtonX(), navY, true, over);
            if (over) ItemTooltip.requestPlain(List.of(Lang.of("nei.itempanel.collapse_all")));
        }

        if (hovered != null) {
            final int group = groupAtIndex(hoveredIndex);
            HotkeyHelp.listGroupSize = group >= 0 && !force ? arranged.members.get(group).size() : 0;
            HotkeyHelp.listGroupExpanded = group >= 0 && Collapsible.isExpanded(group);
            final String name = group >= 0 && !force && !Collapsible.isExpanded(group) ? Collapsible.displayName(group) : "";
            // As in NEI: a collapsed group shows its own name instead of the first item's
            if (!name.isEmpty() && NEIConfig.COLLAPSIBLE_CUSTOM_NAME.getAsBoolean() && !HotkeyHelp.helpDown()) {
                ItemTooltip.requestPlain(List.of(Component.literal(name)));
            } else {
                ItemTooltip.request(hovered.stack, where);
                // NEI's HoveredRecipe ITEM_PANEL: an item with a favorite recipe shows it (Show Recipe Tooltips in Right Panel)
                if (codechicken.nei.NEIConfig.FAVORITE_TOOLTIP_PANEL.getAsBoolean()) {
                    final codechicken.nei.recipe.RecipeView favorite = RecipeBookmarks.favoriteView(hovered.stack);
                    if (favorite != null) ItemTooltip.requestRecipe(favorite);
                }
            }
        }
    }
}
