package codechicken.nei.client;

import codechicken.nei.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import codechicken.nei.NEIActions;
import codechicken.nei.NEIConfig;
import codechicken.nei.Subsets;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.search.SearchParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * NEI's "Item Subsets" widget: a bar at the top centre that opens cascading menus of {@link Subsets}. Click the bar to
 * open it, hover a row to open the menu below it, left click shows a subset, right click hides it, double left click
 * shows only that subset, double click on the bar shows everything. It closes half a second after the mouse leaves it.
 *
 * As in NEI a menu lists the items of its subset as icon rows below the rows of the subsets inside it: a click hides or
 * shows that item, Ctrl + click gives it (cheat mode) and Shift + click searches its name (see {@link #searchByClick()}).
 */
final class SubsetMenu {

    private static final int BAR_W = 150;
    private static final int BAR_H = 16;
    private static final int ROW = 18;
    private static final int SCROLL_W = 5; // NEI's scroll bar (CodeChickenCore's GuiScrollPane)
    private static final long DOUBLE_CLICK_MS = 500;

    /** One menu. {@code right}: it opened to the right, which puts a scroll bar on its right side; else on its left. */
    private record Panel(int x, int y, int w, int h, Subsets.Tag owner, int offset, boolean right) {

        boolean at(double mx, double my) {
            return Draw.in(mx, my, x, y, w, h);
        }

        boolean scrolls() {
            return rows() > h / ROW;
        }

        int barX() {
            return right ? x + w - SCROLL_W : x;
        }

        int rowX() {
            return scrolls() && !right ? x + SCROLL_W : x;
        }

        int rowW() {
            return scrolls() ? w - SCROLL_W : w;
        }

        boolean onBar(double mx, double my) {
            return scrolls() && Draw.in(mx, my, barX(), y, SCROLL_W, h);
        }

        int barHeight() {
            return Math.max(h / 15, Math.min(h, h * h / (rows() * ROW)));
        }

        int rows() {
            return owner.children.size() + owner.own.size();
        }

        int indexAt(double my) {
            final int index = offset + (int) ((my - y) / ROW);
            return index >= 0 && index < rows() ? index : -1;
        }

        /** The subset of a row, or null for an icon row (or no row). */
        Subsets.Tag rowAt(double my) {
            final int index = indexAt(my);
            return index >= 0 && index < owner.children.size() ? owner.children.get(index) : null;
        }

        /** The item of an icon row, or null. */
        ItemEntry itemAt(double my) {
            final int index = indexAt(my) - owner.children.size();
            return index >= 0 && index < owner.own.size() ? owner.own.get(index) : null;
        }
    }

    /** NEI's {@code enableSearchBySubsets}: Shift + click searches only while the subsets search mode is "Prefix". */
    static boolean searchByClick() {
        return NEIConfig.SEARCH_SUBSET_MODE.getAsInt() == SearchParser.PREFIX;
    }

    private static boolean open;

    static boolean isOpen() {
        return open;
    }

    private static long lastInside;
    private static long lastClick;
    private static Subsets.Tag lastClickTag;
    /** chain.get(i) is the tag whose children are shown in panel i + 1 (panel 0 shows the root's). */
    private static final List<Subsets.Tag> CHAIN = new ArrayList<>();
    private static final Map<Subsets.Tag, Integer> SCROLL = new HashMap<>();
    private static List<Panel> panels = List.of();
    private static Subsets.Tag dragged; // the menu whose scroll bar is held
    private static int barX;
    private static int barY = 2;
    private static int barW = BAR_W;
    private static int barH = BAR_H;
    private static boolean up; // the bar sits at the bottom (NEI's subsets.widgetPosition off): menus open upwards

    private SubsetMenu() {}

    static void close() {
        open = false;
        CHAIN.clear();
        panels = List.of();
        dragged = null;
    }

    static void released() {
        dragged = null;
    }

    /** Scrolls a menu to where its bar is held. */
    private static void drag(double my) {
        for (Panel p : panels) {
            if (p.owner() != dragged) continue;
            final int travel = p.h() - p.barHeight();
            if (travel <= 0) return;
            final double at = Math.max(0, Math.min(1, (my - p.y() - p.barHeight() / 2.0) / travel));
            SCROLL.put(dragged, (int) Math.round(at * (p.rows() - p.h() / ROW)));
        }
    }

    private static boolean overBar(double mx, double my) {
        return Draw.in(mx, my, barX, barY, barW, barH);
    }

    static boolean contains(double mx, double my) {
        if (overBar(mx, my)) return true;
        if (open) for (Panel p : panels) if (p.at(mx, my)) return true;
        return false;
    }

    /**
     * @param top true: the wide "Item Subsets" bar at the top centre; false: a square "%" button at (sx, sy), left of the
     *            search field, whose menus open upwards (NEI's {@code inventory.subsets.widgetPosition})
     */
    static void render(GuiGraphicsExtractor g, int mx, int my, int sw, int sh, boolean top, int sx, int sy, int size) {
        final Font font = Minecraft.getInstance().font;
        final long now = System.currentTimeMillis();
        up = !top;
        barW = top ? BAR_W : size;
        barH = top ? BAR_H : size;
        barX = top ? (sw - BAR_W) / 2 : sx;
        barY = top ? 2 : sy;

        final boolean overBar = overBar(mx, my);
        Draw.button(g, barX, barY, barW, barH, overBar || open);
        final String label = top ? Lang.get("nei.subsets.bar") : "%";
        g.text(font, Component.literal(label), barX + (barW - font.width(label)) / 2, barY + (barH - 8) / 2,
                0xFFE0E0E0, true);
        if (!open) return;
        if (dragged != null) drag(my);

        // panels, left to right: each one sits beside the row of the previous panel that opened it
        final List<Panel> list = new ArrayList<>();
        Subsets.Tag owner = Subsets.root();
        // NEI: a menu takes what fits in whole rows, and moves up from its row when it would run past the bottom
        final int room = (up ? barY - 2 : sh - 2 - (barY + barH)) / ROW * ROW;
        final int roomBottom = up ? barY : barY + barH + room;
        int y = up ? barY : barY + barH; // the row the menu opens beside
        int depth = 0;
        Subsets.Tag hovered = null;
        ItemEntry hoveredItem = null;

        while (owner != null) {
            // NEI's widths: the longest name and 6 pixels, at least 20 for items, and the scroll bar
            int width = 0;
            for (Subsets.Tag t : owner.children) width = Math.max(width, font.width(t.name) + 4);
            width = Math.max(width + 2, owner.own.isEmpty() ? 0 : 20);
            final int totalRows = owner.children.size() + owner.own.size();
            final int visibleRows = Math.max(1, Math.min(totalRows, room / ROW));
            final int offset = Math.max(0, Math.min(SCROLL.getOrDefault(owner, 0), totalRows - visibleRows));
            SCROLL.put(owner, offset);

            if (totalRows > visibleRows) width += SCROLL_W;

            // NEI: menus keep going the way the first one opened (towards the screen's middle), and turn at an edge
            boolean right;
            int px;
            if (depth == 0) {
                right = barX < sw / 2;
                px = right ? barX : barX + barW - width;
            } else {
                final Panel prev = list.get(depth - 1);
                right = prev.right();
                if (right && prev.x() + prev.w() + width >= sw - 2) right = false;
                else if (!right && prev.x() - width <= 2) right = true;
                px = right ? prev.x() + prev.w() : prev.x() - width;
            }
            final Panel panel = new Panel(px, y + Math.min(0, (roomBottom - y - visibleRows * ROW) / ROW * ROW), width,
                    visibleRows * ROW, owner, offset, right);
            list.add(panel);

            // hover: opens the menu of the row under the mouse and closes the ones deeper than this panel
            Subsets.Tag next = null;
            if (dragged == null && panel.at(mx, my) && !panel.onBar(mx, my)) {
                final Subsets.Tag t = panel.rowAt(my);
                if (t != null) {
                    hovered = t;
                    while (CHAIN.size() > depth) CHAIN.remove(CHAIN.size() - 1);
                    if (!t.children.isEmpty()) CHAIN.add(t);
                } else if (panel.itemAt(my) != null) {
                    hoveredItem = panel.itemAt(my);
                    while (CHAIN.size() > depth) CHAIN.remove(CHAIN.size() - 1);
                }
            }
            if (CHAIN.size() > depth) {
                next = CHAIN.get(depth);
                final int row = owner.children.indexOf(next) - offset;
                y = panel.y() + Math.max(0, row) * ROW;
            }
            owner = next;
            depth++;
        }
        panels = list;

        for (Panel p : list) {
            g.fill(p.x(), p.y(), p.x() + p.w(), p.y() + p.h(), 0xFF202020);
            final int rx = p.rowX();
            final int rw = p.rowW();
            for (int i = 0; i < p.h() / ROW; i++) {
                final int ry = p.y() + i * ROW;
                final boolean over = Draw.in(mx, my, rx, ry, rw, ROW);
                final int index = p.offset() + i;
                if (index >= p.owner().children.size()) { // an icon row: the item, dark when hidden
                    final ItemEntry item = p.owner().own.get(index - p.owner().children.size());
                    rowButton(g, rx, ry, rw, Subsets.isHidden(item) ? 0 : 1);
                    Draw.stack(g, item.stack, rx + rw / 2 - 8, ry + 1);
                    continue;
                }
                final Subsets.Tag t = p.owner().children.get(index);
                final int state = Subsets.state(t);
                rowButton(g, rx, ry, rw, state == 0 ? 0 : 1);
                if (state == 1) g.fill(rx, ry, rx + rw, ry + ROW, 0x59000000); // NEI: a partly hidden subset at 0.65
                final int color = over ? 0xFFFFFFA0 : state == 2 ? 0xFFE0E0E0 : 0xFFA0A0A0;
                g.text(font, Component.literal(t.name), rx + (rw - font.width(t.name)) / 2, ry + (ROW - 8) / 2, color, true);
            }
            if (p.scrolls()) scrollBar(g, p);
        }

        if (dragged != null || overBar || hovered != null || hoveredItem != null || contains(mx, my)) lastInside = now;
        else if (now - lastInside > DOUBLE_CLICK_MS) close();

        if (hoveredItem != null) ItemTooltip.request(hoveredItem.stack, HotkeyHelp.Where.SUBSET);
        else if (hovered != null) ItemTooltip.requestSubset(hovered.name);
    }

    /** A row's button without its outline, as NEI draws it: one pixel larger each way and cut to the row. */
    private static void rowButton(GuiGraphicsExtractor g, int x, int y, int w, int state) {
        g.enableScissor(x, y, x + w, y + ROW);
        Draw.neiButton(g, x - 1, y - 1, w + 2, ROW + 2, state);
        g.disableScissor();
    }

    /** NEI's scroll bar: a raised grey block that moves down the menu's side. */
    private static void scrollBar(GuiGraphicsExtractor g, Panel p) {
        final int h = p.barHeight();
        final int hidden = p.rows() - p.h() / ROW;
        final int x = p.barX();
        final int y = p.y() + (int) ((p.h() - h) * (p.offset() / (float) hidden) + 0.4999f);
        g.fill(x, y, x + SCROLL_W, y + h, 0xFF8B8B8B);
        g.fill(x, y, x + SCROLL_W - 1, y + h - 1, 0xFFF0F0F0);
        g.fill(x + 1, y + 1, x + SCROLL_W, y + h, 0xFF555555);
        g.fill(x + 1, y + 1, x + SCROLL_W - 1, y + h - 1, 0xFFC6C6C6);
    }

    /** Returns true if the click was on the widget. A click anywhere else closes the menu and is not consumed. */
    static boolean click(double mx, double my, int button) {
        final long now = System.currentTimeMillis();

        if (overBar(mx, my)) {
            if (button == 0) {
                if (now - lastClick < DOUBLE_CLICK_MS) Subsets.unhideAll();
                else {
                    open = true;
                    lastInside = now;
                }
                lastClick = now;
                lastClickTag = null;
            }
            return true;
        }

        if (open) {
            for (Panel p : panels) {
                if (!p.at(mx, my)) continue;
                if (p.onBar(mx, my)) {
                    if (button == 0) dragged = p.owner();
                    return true;
                }
                final Subsets.Tag t = p.rowAt(my);
                if (t == null && p.itemAt(my) != null) {
                    clickItem(p.itemAt(my), button);
                    return true;
                }
                if (t != null && button == 0 && HotkeyHelp.isShiftDown() && searchByClick()) {
                    // As in NEI: Shift + click searches the subset ("%" prefix, the tag's path without spaces)
                    NEIClientEvents.searchFor(SearchParser.typedPrefix('%') + Subsets.pathOf(t).replace(" ", ""));
                    return true;
                }
                if (t != null && (button == 0 || button == 1)) {
                    if (button == 1) Subsets.setHidden(t, true);
                    else if (t == lastClickTag && now - lastClick < DOUBLE_CLICK_MS) Subsets.showOnly(t);
                    else Subsets.setHidden(t, false);
                    lastClick = now;
                    lastClickTag = t;
                }
                return true;
            }
            close();
        }
        return false;
    }

    /** NEI's SubsetSlot#slotClicked for an item row. */
    private static void clickItem(ItemEntry item, int button) {
        if (button != 0 && button != 1) return;
        final var screen = Screens.current();
        if (HotkeyHelp.isCtrlDown() && NEIConfig.CHEAT_ENABLED.getAsBoolean() && screen != null) {
            NEIActions.give(item, button == 1 ? 1 : QuantityBar.multiplier(item.stack.getMaxStackSize()), screen);
        } else if (HotkeyHelp.isShiftDown() && searchByClick()) {
            NEIClientEvents.searchFor(SearchParser.escapedText(item.stack.getHoverName().getString()));
        } else {
            Subsets.setHidden(item, button == 1);
        }
    }

    static boolean scrolled(double mx, double my, double dy) {
        if (!open) return false;
        for (Panel p : panels) {
            if (p.at(mx, my)) {
                if (p.scrolls()) {
                    SCROLL.put(p.owner(), p.offset() + (dy > 0 ? -1 : 1));
                }
                return true;
            }
        }
        return false;
    }
}
