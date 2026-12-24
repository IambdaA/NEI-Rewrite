package codechicken.nei.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import codechicken.nei.Collapsible;
import codechicken.nei.ItemList;
import codechicken.nei.Lang;
import codechicken.nei.NEIConfig;
import codechicken.nei.Presets;
import codechicken.nei.api.ItemFilter;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.item.Preset;
import codechicken.nei.search.SearchParser;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * NEI's presets screens ({@code GuiPresetList} and {@code GuiPresetSettings}), drawn over the whole screen in place of
 * the inventory.
 *
 * List: every preset with an enabled tick, its mode letter and name, and a delete cross; click a name to edit it,
 * Shift + click moves it up. Editor: name, mode, enabled, the items of the preset (click to remove) beside a searchable
 * list of all items (left click adds, right click removes, Ctrl = the whole mod, Shift = everything shown), and the "F"
 * box that hides items other presets already use.
 *
 * Differences from NEI: no drag selection or drag sorting (Shift and Ctrl clicks do the bulk work), items are registry
 * ids so Shift does not mean "the same item" as it does in NEI.
 */
final class PresetsWindow implements ModalWindow {

    private static final int ROW = 24;
    private static final int BTN = 20;
    private static final int AREA_Y = 20; // the dirt bands of NEI's OptionScrollPane

    private final Screen screen;
    private boolean list = true;
    private boolean close;
    private int scroll;
    private int sw;
    private int sh;

    // editor
    private Preset edit;
    private int editIndex;
    private final EditBox name;
    private final EditBox search;
    private boolean hideUsed = true;
    private final SearchParser parser = new SearchParser();
    private List<ItemEntry> shown = List.of();
    private String shownQuery;
    private boolean shownHideUsed;
    private int shownGeneration = -1;
    private int generation;
    private final ItemPanel mine = new ItemPanel(this::editItems, false, Lang.get("nei.presets.no_items_yet")).withLiveArrows();
    private final ItemPanel all = new ItemPanel(this::shownItems, false, Lang.get("nei.presets.no_items")).withLiveArrows().withSelected(
            e -> edit != null && edit.items.contains(e.registryId));
    private List<ItemEntry> editEntries = List.of();
    private int editEntriesGeneration = -1;

    // geometry: the list's rows, then the editor's two panels
    private int rowX;
    private int rowW;
    private int colLeftX;
    private int colRightX;
    private int colW;
    private int cellW;
    private int contentTop;
    private int panelBottom;

    PresetsWindow(Screen screen) {
        this.screen = screen;
        final Font font = Minecraft.getInstance().font;
        name = new EditBox(font, 0, 0, 100, BTN - 2 * PanelLayout.SEARCH_INSET, Component.empty());
        name.setMaxLength(40);
        name.setResponder(t -> {
            if (edit != null) edit.name = t;
        });
        search = new EditBox(font, 0, 0, 100, BTN - 2 * PanelLayout.SEARCH_INSET, Component.empty());
        search.setMaxLength(100);
        search.setHint(Component.translatable("nei.search.hint").withStyle(style -> style.withColor(0x303030)));
        SearchHighlight.apply(search);
        search.setResponder(t -> {
            generation++;
            all.resetPage();
        });
    }

    @Override
    public Screen screen() {
        return screen;
    }

    @Override
    public boolean wantsClose() {
        return close;
    }

    /** NEI's PresetSearchField history: the text is remembered whenever the field gains or loses focus. */
    private static final codechicken.nei.item.TextHistory HISTORY = new codechicken.nei.item.TextHistory();

    private void focusSearch(boolean on) {
        if (search.isFocused() != on) HISTORY.add(search.getValue());
        search.setFocused(on);
    }

    /** Up / Down in the search field walk its history (gui.getprevioussearch / gui.getnextsearch). */
    @Override
    public boolean historyKey(boolean older) {
        if (list || !search.isFocused()) return false;
        final String text = search.getValue();
        (older ? HISTORY.previous(text) : HISTORY.next(text)).ifPresent(search::setValue);
        return true;
    }

    @Override
    public EditBox typingBox() {
        if (list) return null;
        return name.isFocused() ? name : search.isFocused() ? search : null;
    }

    /** Escape: leave the box, else the editor, else the window. */
    @Override
    public void escape() {
        if (typingBox() != null) {
            name.setFocused(false);
            focusSearch(false);
        } else if (!list) {
            list = true;
        } else {
            close = true;
        }
    }

    // ---- geometry ----

    private void layout(int sw, int sh) {
        this.sw = sw;
        this.sh = sh;
        // GuiPresetList: NEI's option pane, at most 320 wide, with the rows 24 in from its left and 20 from its right
        final int paneW = Math.min(sw - 80, 320);
        rowX = (sw - paneW) / 2 + 24;
        rowW = paneW - 44;

        // GuiPresetSettings: two panels, each two fifths of the width inside margins of 6
        final int width = sw - 12;
        colW = width * 2 / 5;
        colLeftX = 6;
        colRightX = 6 + width - colW;
        contentTop = AREA_Y + 4;
        panelBottom = contentTop + sh - 56;
        cellW = (colW - 12) / 4;

        if (!list) {
            final int in = PanelLayout.SEARCH_INSET;
            name.setX(colLeftX + in);
            name.setY(contentTop + 14 + in);
            name.setWidth(colW - cellW - 6 - 2 * in);
            search.setX(colRightX + BTN + 3 + in);
            search.setY(searchTop() + in);
            search.setWidth(colW - BTN - 3 - 2 * in);
            // NEI's left grid takes the panel's height as if it started at the screen's top, so it ends 26 pixels higher
            mine.layout(colLeftX + 1, colLeftX + colW - 1, contentTop + 72, sh - 58);
            all.layout(colRightX, colRightX + colW, contentTop, searchTop() - 2);
        }
    }

    private int searchTop() {
        return panelBottom - 2 - BTN;
    }

    private int listTop() {
        return AREA_Y + 4;
    }

    private int visibleRows() {
        return Math.max(1, (sh - 58) / ROW);
    }

    /** Left edge of the bottom buttons: Back alone on the list, Back and Save in the editor. */
    private int bottomWidth() {
        return Math.min(200, sw - 40);
    }

    // ---- list data ----

    private List<ItemEntry> editItems() {
        if (editEntriesGeneration != generation) {
            final List<ItemEntry> out = new ArrayList<>();
            for (String id : edit.items) {
                final ItemEntry e = ItemList.find(id);
                if (e != null) out.add(e);
            }
            editEntries = out;
            editEntriesGeneration = generation;
        }
        return editEntries;
    }

    /** The right grid: the search result, without items other presets or collapsible groups already take (the "F" box). */
    private List<ItemEntry> shownItems() {
        final String query = search.getValue();
        if (shownGeneration != generation || !query.equals(shownQuery) || hideUsed != shownHideUsed) {
            final ItemFilter filter = parser.parse(query);
            final Set<String> used = new HashSet<>();
            if (hideUsed) {
                for (Preset p : Presets.list()) if (!(editIndex >= 0 && Presets.list().get(editIndex) == p)) used.addAll(p.items);
            }
            final List<ItemEntry> out = new ArrayList<>();
            for (ItemEntry e : ItemList.all()) {
                if (edit.items.contains(e.registryId)) {
                    if (matches(filter, e)) out.add(e);
                    continue;
                }
                if (hideUsed && (used.contains(e.registryId) || Collapsible.groupIndex(e) >= 0)) continue;
                if (matches(filter, e)) out.add(e);
            }
            shown = out;
            shownQuery = query;
            shownHideUsed = hideUsed;
            shownGeneration = generation;
        }
        return shown;
    }

    private static boolean matches(ItemFilter filter, ItemEntry e) {
        try {
            return filter.matches(e);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private void openEditor(int index) {
        editIndex = index;
        edit = index < 0 ? new Preset() : Presets.list().get(index).copy();
        name.setValue(edit.name);
        search.setValue("");
        name.setFocused(false);
        focusSearch(false);
        hideUsed = true;
        generation++;
        mine.resetPage();
        all.resetPage();
        list = false;
    }

    private boolean canSave() {
        return !edit.name.isEmpty() && edit.mode != null && !edit.items.isEmpty();
    }

    private static String modeKey(Preset.Mode m) {
        return switch (m) {
            case HIDE -> Lang.get("nei.presets.mode_hide");
            case SUBSET -> Lang.get("nei.presets.mode_subset");
            case REMOVE -> Lang.get("nei.presets.mode_remove");
            case GROUP -> Lang.get("nei.presets.mode_group");
        };
    }

    private static String modeTip(Preset.Mode m) {
        return switch (m) {
            case HIDE -> Lang.get("nei.presets.tip_hide");
            case SUBSET -> Lang.get("nei.presets.tip_subset");
            case REMOVE -> Lang.get("nei.presets.tip_remove");
            case GROUP -> Lang.get("nei.presets.tip_group");
        };
    }

    private static final Preset.Mode[] MODES = { Preset.Mode.HIDE, Preset.Mode.SUBSET, Preset.Mode.REMOVE, Preset.Mode.GROUP };

    private static Component modeChar(Preset.Mode m) {
        return switch (m) {
            case HIDE -> Component.literal("H").withStyle(ChatFormatting.GOLD);
            case SUBSET -> Component.literal("S").withStyle(ChatFormatting.DARK_PURPLE);
            case REMOVE -> Component.literal("R").withStyle(ChatFormatting.RED);
            case GROUP -> Component.literal("G").withStyle(ChatFormatting.AQUA);
        };
    }

    // ---- drawing ----

    /** One of NEI's own buttons. {@code state}: 0 switched off or checked, 1 normal, 2 mouse over. */
    private static void button(GuiGraphicsExtractor g, Font font, int x, int y, int w, String label, int state, boolean over) {
        Draw.neiButton(g, x, y, w, BTN, state);
        text(g, font, label, x + (w - font.width(label)) / 2, y + (BTN - 8) / 2, over ? 0xFFFFFFA0 : 0xFFE0E0E0);
    }

    /** The game's button, as CodeChickenCore's {@code GuiCCButton} draws it. */
    private static void gameButton(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String label, boolean over) {
        Draw.mcButton(g, x, y, w, h, over ? 2 : 1);
        text(g, font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, over ? 0xFFFFFFA0 : 0xFFE0E0E0);
    }

    private static void text(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color) {
        g.text(font, Component.literal(text), x, y, color, true);
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mx, int my, int sw, int sh) {
        layout(sw, sh);
        final Font font = Minecraft.getInstance().font;

        // NEI's OptionScrollPane.drawOverlay: dirt above and below, each ending in a 4 pixel fade to black
        final int low = sh - 30;
        Draw.dirt(g, 0, 0, sw, AREA_Y);
        Draw.dirt(g, 0, low, sw, sh - low);
        g.fillGradient(0, AREA_Y, sw, AREA_Y + 4, 0xFF000000, 0x00000000);
        g.fillGradient(0, low - 4, sw, low, 0x00000000, 0xFF000000);

        final String title = Lang.get(list ? "nei.presets.title_list" : editIndex < 0 ? "nei.presets.title_create" : "nei.presets.title_update");
        // centred as in NEI; on a narrow screen it moves left of the two buttons at the top right
        final int buttonsLeft = list ? sw - createWidth(font) - toggleWidth(font) - 25 : sw;
        text(g, font, title, Math.max(4, Math.min((sw - font.width(title)) / 2, buttonsLeft - font.width(title) - 4)), 6, 0xFFFFFFFF);

        if (list) renderList(g, font, mx, my);
        else renderEditor(g, font, mx, my);
    }

    private int createWidth(Font font) {
        return font.width(Lang.get("nei.presets.btn_new")) + 15;
    }

    private int toggleWidth(Font font) {
        return font.width(Lang.get("nei.presets.btn_toggle")) + 15;
    }

    private void renderList(GuiGraphicsExtractor g, Font font, int mx, int my) {
        final List<Preset> presets = Presets.list();
        final int createX = sw - createWidth(font) - 15;
        final int toggleX = createX - toggleWidth(font) - 10;
        gameButton(g, font, createX, 2, createWidth(font), 16, Lang.get("nei.presets.btn_new"), Draw.in(mx, my, createX, 2, createWidth(font), 16));
        gameButton(g, font, toggleX, 2, toggleWidth(font), 16, Lang.get("nei.presets.btn_toggle"), Draw.in(mx, my, toggleX, 2, toggleWidth(font), 16));

        final int rows = visibleRows();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, presets.size() - rows)));
        if (presets.isEmpty()) text(g, font, Lang.get("nei.presets.none"), rowX, listTop() + 6, 0xFFA0A0A0);

        for (int i = 0; i < rows && scroll + i < presets.size(); i++) {
            final Preset p = presets.get(scroll + i);
            final int y = listTop() + i * ROW;
            final boolean overOn = Draw.in(mx, my, rowX, y, BTN, BTN);
            final boolean overName = Draw.in(mx, my, rowX + 26, y, rowW - 52, BTN);
            final boolean overDel = Draw.in(mx, my, rowX + rowW - BTN, y, BTN, BTN);

            Draw.neiButton(g, rowX, y, BTN, BTN, p.enabled ? 0 : overOn ? 2 : 1);
            text(g, font, "\u2714", rowX + 7, y + 6, overOn ? 0xFFFFFFA0 : 0xFFE0E0E0);
            Draw.neiButton(g, rowX + 26, y, rowW - 52, BTN, overName ? 2 : 1);
            final Component label = Component.empty().append(modeChar(p.mode))
                    .append(Component.literal(" " + font.plainSubstrByWidth(p.name, rowW - 52 - 16 - 10)));
            g.text(font, label, rowX + 36, y + 6, overName ? 0xFFFFFFA0 : 0xFFE0E0E0, true);
            Draw.neiButton(g, rowX + rowW - BTN, y, BTN, BTN, overDel ? 2 : 1);
            text(g, font, "\u2715", rowX + rowW - BTN + 7, y + 6, overDel ? 0xFFFFFFA0 : 0xFFE0E0E0);

            if (overOn) ItemTooltip.requestPlain(List.of(Lang.of("nei.presets.enabled")));
            if (overName) ItemTooltip.requestPlain(List.of(Lang.of("nei.presets.mode_count", modeKey(p.mode), p.items.size()),
                    Lang.of("nei.presets.move_up")));
        }
        if (presets.size() > rows) scrollBar(g, presets.size(), rows);

        final int w = bottomWidth();
        gameButton(g, font, (sw - w) / 2, sh - 25, w, BTN, Lang.get("nei.presets.btn_back"), Draw.in(mx, my, (sw - w) / 2, sh - 25, w, BTN));
    }

    /** NEI's OptionScrollPane scroll bar: a black column at the pane's right edge with a grey block in it. */
    private void scrollBar(GuiGraphicsExtractor g, int count, int rows) {
        final int area = sh - 50;
        final int h = Math.max(area / 15, Math.min(area, area * (area - 8) / (count * ROW)));
        final int x = rowX + rowW + 20 - 6;
        final int y = AREA_Y + (int) ((area - h) * (scroll / (float) (count - rows)) + 0.4999f);
        g.fill(x, AREA_Y, x + 6, AREA_Y + area, 0xFF000000);
        g.fill(x, y, x + 6, y + h, 0xFF8B8B8B);
        g.fill(x, y, x + 5, y + h - 1, 0xFFF0F0F0);
        g.fill(x + 1, y + 1, x + 6, y + h, 0xFF555555);
        g.fill(x + 1, y + 1, x + 5, y + h - 1, 0xFFC6C6C6);
    }

    /** Where the mode button {@code i} starts; the four of them and Enabled are a quarter of the panel wide. */
    private int modeX(int i) {
        return colLeftX + 1 + i * (cellW + 6);
    }

    private void renderEditor(GuiGraphicsExtractor g, Font font, int mx, int my) {
        text(g, font, Lang.get("nei.presets.name"), colLeftX + 2, contentTop + 4, 0xFFFFFFFF);
        name.extractRenderState(g, mx, my, 0f);
        PanelRender.fieldBorder(g, name);

        final int enabledX = colLeftX + colW - cellW;
        final boolean overEnabled = Draw.in(mx, my, enabledX, contentTop + 14, cellW, BTN);
        button(g, font, enabledX, contentTop + 14, cellW, Lang.get("nei.presets.enabled"),
                edit.enabled ? 0 : overEnabled ? 2 : 1, overEnabled);

        text(g, font, Lang.get("nei.presets.mode"), colLeftX + 2, contentTop + 40, 0xFFFFFFFF);
        for (int i = 0; i < MODES.length; i++) {
            final boolean over = Draw.in(mx, my, modeX(i), contentTop + 50, cellW, BTN);
            button(g, font, modeX(i), contentTop + 50, cellW, font.plainSubstrByWidth(modeKey(MODES[i]), cellW - 2),
                    edit.mode == MODES[i] ? 0 : over ? 2 : 1, over);
            if (over) ItemTooltip.requestPlain(List.of(Component.literal(modeTip(MODES[i]))));
        }

        mine.render(g, mx, my, sw, sh);

        // NEI's preset search field: red as soon as something is typed
        search.setTextColor(search.getValue().isEmpty() ? search.isFocused() ? 0xFFE0E0E0 : 0xFF909090
                : search.isFocused() ? 0xFFCC3300 : 0xFF993300);
        search.extractRenderState(g, mx, my, 0f);
        PanelRender.fieldBorder(g, search);
        final boolean overF = Draw.in(mx, my, colRightX, searchTop(), BTN, BTN);
        button(g, font, colRightX, searchTop(), BTN, "F", hideUsed ? 0 : overF ? 2 : 1, overF);
        if (overF) ItemTooltip.requestPlain(List.of(Lang.of("nei.presets.hide_used")));
        all.render(g, mx, my, sw, sh);

        final int w = bottomWidth();
        final boolean overBack = Draw.in(mx, my, (sw - w) / 2, sh - 25, w / 2 - 3, BTN);
        final boolean overSave = canSave() && Draw.in(mx, my, sw / 2 + 3, sh - 25, w / 2 - 3, BTN);
        button(g, font, (sw - w) / 2, sh - 25, w / 2 - 3, Lang.get("nei.presets.btn_back"), overBack ? 2 : 1, overBack);
        Draw.neiButton(g, sw / 2 + 3, sh - 25, w / 2 - 3, BTN, !canSave() ? 0 : overSave ? 2 : 1);
        final String save = Lang.get("nei.presets.btn_save");
        text(g, font, save, sw / 2 + 3 + (w / 2 - 3 - font.width(save)) / 2, sh - 19, !canSave() ? 0xFF601010 : overSave ? 0xFFFFFFA0 : 0xFFE0E0E0);
    }

    // ---- input ----

    @Override
    public void click(double mx, double my, int button, boolean ctrl, boolean shift) {
        layout(sw, sh);
        if (list) clickList(mx, my, button, shift);
        else clickEditor(mx, my, button, ctrl, shift);
    }

    private void clickList(double mx, double my, int button, boolean shift) {
        if (button != 0) return;
        final Font font = Minecraft.getInstance().font;
        final List<Preset> presets = Presets.list();
        final int createX = sw - createWidth(font) - 15;
        if (Draw.in(mx, my, createX, 2, createWidth(font), 16)) {
            openEditor(-1);
            return;
        }
        if (Draw.in(mx, my, createX - toggleWidth(font) - 10, 2, toggleWidth(font), 16)) {
            final boolean enable = presets.stream().noneMatch(p -> p.enabled);
            for (Preset p : presets) p.enabled = enable;
            Presets.save();
            return;
        }
        final int w = bottomWidth();
        if (Draw.in(mx, my, (sw - w) / 2, sh - 25, w, BTN)) {
            close = true;
            return;
        }
        for (int i = 0; i < visibleRows() && scroll + i < presets.size(); i++) {
            final int index = scroll + i;
            final int y = listTop() + i * ROW;
            if (Draw.in(mx, my, rowX, y, BTN, BTN)) {
                presets.get(index).enabled = !presets.get(index).enabled;
                Presets.save();
            } else if (Draw.in(mx, my, rowX + 26, y, rowW - 52, BTN)) {
                if (shift && index > 0) {
                    presets.add(index - 1, presets.remove(index));
                    Presets.save();
                } else {
                    openEditor(index);
                }
            } else if (Draw.in(mx, my, rowX + rowW - BTN, y, BTN, BTN)) {
                presets.remove(index);
                Presets.save();
            } else {
                continue;
            }
            return;
        }
    }

    private void clickEditor(double mx, double my, int button, boolean ctrl, boolean shift) {
        // text boxes, their borders included
        final boolean overName = Draw.in(mx, my, colLeftX, contentTop + 14, colW - cellW - 6, BTN);
        final boolean overSearch = Draw.in(mx, my, colRightX + BTN + 3, searchTop(), colW - BTN - 3, BTN);
        name.setFocused(overName);
        focusSearch(overSearch);
        if (overSearch && button == 1) search.setValue(""); // right click clears, as in the search field
        if (overName || overSearch) return;

        final int w = bottomWidth();
        if (Draw.in(mx, my, (sw - w) / 2, sh - 25, w / 2 - 3, BTN)) {
            list = true;
            return;
        }
        if (Draw.in(mx, my, sw / 2 + 3, sh - 25, w / 2 - 3, BTN)) {
            if (canSave()) {
                if (editIndex < 0) Presets.list().add(edit);
                else Presets.list().set(editIndex, edit);
                Presets.save();
                list = true;
            }
            return;
        }

        if (button == 0 || button == 1) { // NEI's checkboxes take both buttons
            for (int i = 0; i < MODES.length; i++) {
                // NEI's checkboxes: a click on the ticked one leaves no mode, and then there is nothing to save
                if (Draw.in(mx, my, modeX(i), contentTop + 50, cellW, BTN)) edit.mode = edit.mode == MODES[i] ? null : MODES[i];
            }
            if (Draw.in(mx, my, colLeftX + colW - cellW, contentTop + 14, cellW, BTN)) edit.enabled = !edit.enabled;
            if (Draw.in(mx, my, colRightX, searchTop(), BTN, BTN)) {
                hideUsed = !hideUsed;
                all.resetPage();
            }
        }

        if (mine.contains(mx, my)) {
            if (mine.mouseClicked(mx, my, button)) return;
            final ItemEntry e = mine.entryAt(mx, my);
            if (e != null) {
                edit.items.remove(e.registryId);
                generation++;
            }
            return;
        }

        if (all.contains(mx, my)) {
            if (all.mouseClicked(mx, my, button)) return;
            final ItemEntry e = all.entryAt(mx, my);
            if (e == null || (button != 0 && button != 1)) return;
            final boolean add = button == 0;
            final List<ItemEntry> targets = new ArrayList<>();
            if (shift) {
                targets.addAll(shownItems()); // everything the search shows
            } else if (ctrl) {
                for (ItemEntry other : ItemList.all()) if (other.modId.equals(e.modId)) targets.add(other); // the whole mod
            } else {
                targets.add(e);
            }
            for (ItemEntry t : targets) {
                if (add) edit.items.add(t.registryId);
                else edit.items.remove(t.registryId);
            }
            generation++;
        }
    }

    @Override
    public void scrolled(double mx, double my, double dy) {
        layout(sw, sh);
        if (list) {
            scroll = Math.max(0, scroll + (dy > 0 ? -1 : 1));
        } else if (mine.contains(mx, my)) {
            mine.changePage(dy > 0 ? -1 : 1);
        } else if (all.contains(mx, my)) {
            all.changePage(dy > 0 ? -1 : 1);
        }
    }
}
