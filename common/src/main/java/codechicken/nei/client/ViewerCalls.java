package codechicken.nei.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import codechicken.nei.ItemList;
import codechicken.nei.api.Hovered;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.recipe.RecipeView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.item.ItemStack;

/**
 * What other mods can ask of NEI's screens through a recipe viewer API (the JEI bridge answers JEI's runtime calls with
 * these): open the recipe window, read and set the item search, and see what NEI's panels show. Call on the client thread.
 */
public final class ViewerCalls {

    private ViewerCalls() {}

    /** The open screen (1.20.1 has no Gui screen holder: {@code Minecraft.screen}). */
    private static Screen current() {
        return Minecraft.getInstance().screen;
    }

    /** Opens a screen (null closes the current one). */
    private static void open(Screen next) {
        Minecraft.getInstance().setScreen(next);
    }

    /**
     * Opens NEI's recipe window on a stack: its recipes, or its uses. With no screen open that NEI works on, the player's
     * inventory opens first (NEI's recipe window lives over a container screen). Returns false if nothing could open.
     */
    public static boolean showItem(ItemStack stack, boolean uses) {
        if (stack.isEmpty()) return false;
        final Screen screen = containerScreen();
        if (screen == null) return false;
        RecipeOverlay.focusNext(stack);
        NEIClientEvents.openRecipes(screen, stack.getItem(), uses);
        return true;
    }

    /** Whether the player made this item a favorite, or a recipe of it. */
    public static boolean favorite(ItemStack stack) {
        return !stack.isEmpty() && codechicken.nei.Favorites.recipeOf(codechicken.nei.item.FluidDisplay.idOf(stack)) != null;
    }

    /** Whether NEI's presets window, its enchantment or potion creator or its subsets menu is open over the current screen. */
    public static boolean windowOpen() {
        final Screen screen = current();
        return screen != null && (NEIClientEvents.presetsFor(screen) != null || SubsetMenu.isOpen());
    }

    /** Whether one of NEI's text fields on the current screen has the keyboard. */
    public static boolean typing() {
        return KeyInput.typing(current());
    }

    /** Whether NEI would take this click on the current screen. */
    public static boolean takesClick(double x, double y, int button) {
        return MouseInput.takes(current(), x, y, button);
    }

    /** Whether NEI covers this point of the current screen. */
    public static boolean covers(double x, double y) {
        return MouseInput.covers(ApiHooks.current(), x, y);
    }

    /** Opens NEI's recipe window on these recipes, one tab per recipe type (a mod's "show my machine's recipes"). */
    public static boolean showViews(List<RecipeView> views) {
        return showViews(views, ItemStack.EMPTY, false);
    }

    /** The same, opened for a stack: JEI categories get it as their focus, as an ingredient ({@code uses}) or a result. */
    public static boolean showViews(List<RecipeView> views, ItemStack about, boolean uses) {
        if (views.isEmpty()) return false;
        final Screen screen = containerScreen();
        if (screen == null) return false;
        NEIClientEvents.openViews(screen, views, about, uses);
        return true;
    }

    /** The screen NEI's recipe window would open over: the current one, else the player's inventory, opened now. */
    private static Screen containerScreen() {
        final Minecraft mc = Minecraft.getInstance();
        Screen screen = current();
        if (NEIClientEvents.active(screen)) return screen;
        if (screen != null || mc.player == null) return null; // another mod's screen, or no world
        // as the inventory key does (in creative the inventory screen swaps itself for the creative one while it opens)
        mc.getTutorial().onOpenInventory();
        open(new InventoryScreen(mc.player));
        screen = current();
        return NEIClientEvents.active(screen) ? screen : null;
    }

    /** The screen under NEI's recipe window while it is open (JEI's "parent screen" of its recipes screen). */
    public static Optional<Screen> recipeWindowScreen() {
        final Screen screen = current();
        return NEIClientEvents.overlayFor(screen) != null ? Optional.of(screen) : Optional.empty();
    }

    /** NEI's recipe window while it is open on the current screen, or null. */
    static RecipeOverlay recipeWindow() {
        return NEIClientEvents.overlayFor(current());
    }

    /** Closes NEI's recipe window and leaves the screen under it open. False when no recipe window was open. */
    public static boolean closeRecipes() {
        if (recipeWindow() == null) return false;
        NEIClientEvents.overlay = null;
        return true;
    }

    /** The stack under the mouse in the open recipe window, or empty. */
    public static ItemStack recipeWindowHovered() {
        final RecipeOverlay open = recipeWindow();
        return open == null ? ItemStack.EMPTY : open.hovered();
    }

    /** NEI's item search text (kept while no screen shows the field). */
    public static String searchText() {
        return PanelLayout.query();
    }

    /** Sets NEI's item search text, as typing it would. */
    public static void setSearchText(String text) {
        PanelLayout.setQuery(text == null ? "" : text);
    }

    /** Whether NEI's item search field has the keyboard. */
    public static boolean searchFocused() {
        return NEIClientEvents.searchBox != null && NEIClientEvents.searchBox.isFocused()
                && NEIClientEvents.active(current());
    }

    /** Whether NEI's item panel is on screen now. */
    public static boolean itemPanelShown() {
        return NEIClientEvents.active(current()) && NEIClientEvents.ITEMS.isVisible();
    }

    /** The stack under the mouse in NEI's item panel, or empty. */
    public static ItemStack itemPanelHovered() {
        if (!itemPanelShown()) return ItemStack.EMPTY;
        final ItemEntry e = NEIClientEvents.ITEMS.entryAt(NEIClientEvents.lastMouseX, NEIClientEvents.lastMouseY);
        return e == null ? ItemStack.EMPTY : e.stack;
    }

    /** The stack under the mouse in NEI's bookmark panel, or empty. */
    public static ItemStack bookmarkPanelHovered() {
        if (!NEIClientEvents.active(current()) || !NEIClientEvents.bookmarksVisible()) return ItemStack.EMPTY;
        final ItemEntry e = NEIClientEvents.BOOKMARKS.entryAt(NEIClientEvents.lastMouseX, NEIClientEvents.lastMouseY);
        return e == null ? ItemStack.EMPTY : e.stack;
    }

    /**
     * What NEI shows under the mouse on the open screen: the recipe window, the crafting tree, or a panel (items,
     * bookmarks, history, craftables), and which of them. {@link Hovered#NONE} over the container's own slots, which JEI
     * already finds itself.
     */
    public static Hovered hovered() {
        final Screen screen = current();
        if (!NEIClientEvents.active(screen)) return Hovered.NONE;
        return PanelLayout.hover(screen);
    }

    /** {@link #hovered()}'s stack: what the JEI bridge hands JEI's screen-wide ingredient lookup. */
    public static ItemStack neiHovered() {
        return hovered().stack();
    }

    /** The stacks on the item panel's current page. */
    public static List<ItemStack> itemPanelPage() {
        if (!itemPanelShown()) return List.of();
        final List<ItemStack> out = new ArrayList<>();
        for (ItemEntry e : NEIClientEvents.ITEMS.visibleEntries()) out.add(e.stack);
        return out;
    }

    /** Every stack the item search lets through (all pages). */
    public static List<ItemStack> searchResults() {
        final List<ItemStack> out = new ArrayList<>();
        for (ItemEntry e : ItemList.getFiltered()) out.add(e.stack);
        return out;
    }
}
