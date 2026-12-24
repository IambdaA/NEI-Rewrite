package codechicken.nei.client;

import java.util.ArrayList;
import java.util.List;
import codechicken.nei.Bookmarks;
import codechicken.nei.ItemList;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.NEIConfig;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.HistoryFile;
import codechicken.nei.item.TextHistory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Hooks NEI's UI into container screens (including the creative inventory):
 * item list on the right, bookmarks on the left, recipe window in the middle.
 *
 * Mouse: left click an item = its recipes, right click = its uses, shift + click = give it (needs cheats / creative), middle
 * click = drag it (see {@link ItemDrag}).
 * Keys over an item: R recipes, U uses, A bookmark, B show/hide the bookmark panel, Backspace back (in the recipe
 * window), Escape closes the recipe window. T over a crafting chain group's strip opens the crafting tree window
 * (Shift + T over a recipe's heart saves the recipe tree and opens it); Escape or the inventory key leaves it.
 *
 * The state lives here, package-private, so the other classes and the test driver reach it by name. The work is split by
 * job: {@link PanelLayout} lays the panels out and answers hit tests, {@link PanelRender} draws, {@link MouseInput} takes
 * the mouse, {@link KeyInput} takes the keys and {@link KeyHotkeys} runs the hotkeys. The public methods below forward to them.
 */
public final class NEIClientEvents {

    static final int GLFW_KEY_ESCAPE = GLFW.GLFW_KEY_ESCAPE;

    static final ItemPanel ITEMS = new ItemPanel(ItemList::getFiltered, false).withCollapsible().withLoadingBar();
    static final BookmarkPanel BOOKMARKS = new BookmarkPanel("nei.bookmarks.hint_1", "nei.bookmarks.hint_2", "nei.bookmarks.hint_3", "nei.bookmarks.hint_4");

    /** NEI's item history: the items whose recipes or uses were looked up, newest first (max 50). */
    static final List<ItemEntry> HISTORY_LIST = new ArrayList<>();
    static String historyKey;
    static final ItemPanel HISTORY = new ItemPanel(() -> HISTORY_LIST, false).withoutNav();

    /** NEI's bottom bar: wrench (config) and book (bookmark panel on / off), 20 x 20 with 2 pixels between. */
    static final int BAR = 20;

    /** NEI's {@code inventory.bookmarks.enabled}: the book button, the bookmark.hide key and the settings switch it. */
    static boolean bookmarksVisible() {
        return NEIConfig.BOOKMARKS_ENABLED.getAsBoolean();
    }

    static void toggleBookmarks() {
        NEIConfig.BOOKMARKS_ENABLED.set(!NEIConfig.BOOKMARKS_ENABLED.getAsBoolean());
        NEIConfig.changed();
    }

    /** Where the search field is (NEI's {@code getSearchFieldArea}); the subsets button sits at its left end. */
    static int searchX;
    static int searchY;
    static int searchW;
    static RecipeOverlay overlay;
    static CraftingTreeOverlay tree;
    static ModalWindow modalWin;
    static EditBox searchBox;

    /** What is in the item search, or null while the search field does not exist (no panel on this screen). */
    static String searchText() {
        return searchBox == null ? null : searchBox.getValue();
    }

    /** Puts text into the item search (NEI's {@code searchField.setText}). */
    static void searchFor(String text) {
        if (searchBox != null) searchBox.setValue(text);
    }
    /** Set when a key focused the search field: its character must not be typed into it. */
    static boolean skipChar;
    static int layoutKey;
    static int historyTop;
    // NEI's craftables panel: above the history panel, same dashed line and a grid of up to craftablesRows rows
    static final ItemPanel CRAFTABLES = new ItemPanel(Craftables::items, false).withoutNav()
            .withAmounts(Craftables::amount);
    static int craftablesTop;
    // NEI's item quantity field: the bottom 20 pixels of the item list's area
    static final QuantityBar QUANTITY = new QuantityBar();
    static boolean quantityShown;
    static int panelLeft;
    static int panelRight;
    static int lastMouseX;
    static int lastMouseY;

    private NEIClientEvents() {}

    static {
        codechicken.nei.bookmark.TreeState.loadToggles = CraftingTreeOverlay::loadToggles;
    }

    /** NEI's {@code gui.hide}: while set, NEI draws and handles nothing except the key that brings it back. */
    // shortcut: not saved between sessions (NEI keeps inventory.hidden in its config), upgrade if that is missed
    static boolean hidden;
    static final TextHistory SEARCH_HISTORY = new TextHistory();
    static boolean searchWasFocused;

    static boolean activeScreen(Screen screen) {
        return NEIConfig.PANEL_ENABLED.getAsBoolean() && screen instanceof AbstractContainerScreen<?>;
    }

    static boolean active(Screen screen) {
        return !hidden && activeScreen(screen);
    }

    /** The open recipe window, if it belongs to this screen. Drops it if the player moved to another screen. */
    static RecipeOverlay overlayFor(Screen screen) {
        if (overlay != null && overlay.screen() != screen) overlay = null;
        return overlay;
    }

    /** The open presets window, if it belongs to this screen. */
    static ModalWindow presetsFor(Screen screen) {
        if (modalWin != null && (modalWin.screen() != screen || modalWin.wantsClose())) modalWin = null;
        return modalWin;
    }

    /** The open crafting tree window, if it belongs to this screen. Drops it if the player moved or the group is gone. */
    static CraftingTreeOverlay treeFor(Screen screen) {
        if (tree != null && (tree.screen() != screen || !tree.alive())) {
            tree = null;
            overlay = null;
        }
        return tree;
    }

    /** The open crafting tree window of this screen, or null. Drops nothing, so it can be asked while another screen is open. */
    static CraftingTreeOverlay peekTree(Screen screen) {
        return tree != null && tree.screen() == screen && tree.alive() ? tree : null;
    }

    static void openTree(Screen screen, int groupId) {
        overlay = null;
        tree = new CraftingTreeOverlay(screen, Bookmarks.grid(), groupId, (item, uses) -> openRecipes(screen, item, uses));
    }

    /** NEI's {@code ItemHistoryPanel#addItem}: newest first, no repeats, at most 50. */
    private static void addHistory(Item item) {
        loadHistory(); // so a first lookup does not overwrite the saved list
        // the stack the lookup is about (an NTM fluid icon is one item for many fluids: the item alone would be "None")
        final ItemStack focus = RecipeOverlay.pendingFocus();
        final String id = focus.getItem() == item ? codechicken.nei.item.FluidDisplay.idOf(focus)
                : codechicken.nei.item.FluidDisplay.idOf(item);
        final ItemEntry entry = ItemList.find(id);
        if (entry == null) return;
        HISTORY_LIST.removeIf(e -> e.registryId.equals(entry.registryId));
        HISTORY_LIST.add(0, entry);
        if (HISTORY_LIST.size() > 50) HISTORY_LIST.remove(HISTORY_LIST.size() - 1);
        if (NEIConfig.HISTORY_SAVE.getAsBoolean()) {
            HistoryFile.write(HISTORY_LIST.stream().map(e -> e.registryId).toList());
        }
    }

    /** Reads the saved history once the item list exists (a saved item that no longer exists is dropped). */
    private static void loadHistory() {
        if (!NEIConfig.HISTORY_SAVE.getAsBoolean()) return;
        // compared on every call instead of listening for the login: a different world (or the option being switched) reloads
        final String key = HistoryFile.key();
        if (key.equals(historyKey)) return;
        historyKey = key;
        HISTORY_LIST.clear();
        for (String id : HistoryFile.read()) {
            final ItemEntry e = ItemList.find(id.trim());
            if (e != null && HISTORY_LIST.size() < 50 && !HISTORY_LIST.contains(e)) HISTORY_LIST.add(e);
        }
    }

    static void openRecipes(Screen screen, Item item, boolean uses) {
        if (!RecipeOverlay.anyRecipes(item, uses)) { // as in NEI: nothing to show opens nothing
            RecipeOverlay.focusNext(ItemStack.EMPTY); // and the stack doesn't stay for the next lookup
            return;
        }
        addHistory(item);
        final RecipeOverlay open = overlayFor(screen);
        if (open != null) open.show(item, uses, true);
        else overlay = new RecipeOverlay(screen, item, uses);

        // opened from the crafting tree, the recipe window's "+" picks the recipe for the tree
        final CraftingTreeOverlay treeWindow = treeFor(screen);
        overlay.setPicker(treeWindow != null ? treeWindow::addRecipe : null);
    }

    /** Opens the recipe window on these recipes, one tab per recipe type (NEI's {@code openRecipeGui(handlerId)}). */
    static void openViews(Screen screen, List<RecipeView> views, ItemStack about, boolean uses) {
        final RecipeOverlay open = overlayFor(screen);
        if (open != null) open.showAll(views, about, uses, true);
        else overlay = new RecipeOverlay(screen, views, about, uses);
        final CraftingTreeOverlay treeWindow = treeFor(screen);
        overlay.setPicker(treeWindow != null ? treeWindow::addRecipe : null);
    }

    public static void onInit(ScreenEv event) {
        if (!active(event.getScreen())) return;
        // The layout itself happens every frame in onRender: opening the inventory in creative mode swaps screens inside
        // init(), so this event also arrives for the discarded survival screen, whose values (guiLeft 0, width 176) are
        // wrong. Only reset state here.
        HotkeyHelp.reset();
        ItemZoom.reset();
        QUANTITY.blur();
        ItemList.hurry(); // a loading bar shows over the item panel while it goes on
        loadHistory();
        layoutKey = 0;
        SubsetMenu.close();
        if (searchBox != null) searchBox.setFocused(false);
        AutoFocus.load(event.getScreen());
    }

    /** Opens the presets window over the container screen (the settings screen's World > Presets List). */
    public static void openPresets(Screen screen) {
        QUANTITY.blur();
        if (searchBox != null) searchBox.setFocused(false);
        overlay = null;
        modalWin = new PresetsWindow(screen);
    }

    /** Opens a screen. */
    static void setScreen(Screen next) {
        Minecraft.getInstance().setScreen(next);
    }

    /** The tree window covers the whole screen: skip drawing the container (and its slot tooltips) underneath. */
    public static void onRenderPre(ScreenEv event) {
        PanelRender.onRenderPre(event);
    }

    /**
     * The first half of a frame: it runs right after the screen's dimmed background and before the screen draws its slots,
     * its tooltips, the potion effect boxes and the item on the cursor (NeoForge {@code ContainerScreenEvent.Render.Background};
     * a mixin on Fabric; JEI draws its panels at the same point). The item panels, history, craftables and bookmarks are
     * drawn here so that all of that ends up over them, as in NEI, where item tooltips are drawn last. While a window
     * covers the screen (recipes, crafting tree, presets) the whole frame is drawn by {@link #onRender} instead.
     */
    public static void onBackground(ScreenEv event) {
        PanelRender.onBackground(event);
    }

    /** True while the Alt help box stands in for vanilla's slot tooltip, which the loader glue then drops. */
    public static boolean suppressVanillaTooltip() {
        return PanelRender.suppressVanillaTooltip();
    }

    public static void onRender(ScreenEv event) {
        PanelRender.onRender(event);
    }

    public static void onMousePressed(ScreenEv event) {
        MouseInput.onMousePressed(event);
    }

    /** NEI's afterSlotClick: notes where the cursor stack was picked up (see FastTransfer). */
    public static void onMousePressedPost(ScreenEv event) {
        MouseInput.onMousePressedPost(event);
    }

    public static void onMouseReleased(ScreenEv event) {
        MouseInput.onMouseReleased(event);
    }

    public static void onMouseScrolled(ScreenEv event) {
        MouseInput.onMouseScrolled(event);
    }

    public static void onKeyPressed(ScreenEv event) {
        KeyInput.onKeyPressed(event);
    }

    public static void onKeyReleased(ScreenEv event) {
        KeyInput.onKeyReleased(event);
    }

    public static void onCharTyped(ScreenEv event) {
        KeyInput.onCharTyped(event);
    }
}
