package codechicken.nei.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import codechicken.nei.ItemList;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.recipe.RecipeSources;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.search.SearchParser;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * NEI's mod API ({@code codechicken.nei.api.API}) for NeoForge. A mod listens to {@link NEIRegisterEvent} on its mod event
 * bus and calls these methods from there. Client side only: never touch this class on a dedicated server.
 *
 * Not carried over from NEI: GUI handlers and overlays (except the recipe "+": {@link #registerRecipeTransferHandler}),
 * key binds and options, layout styles, sort options, stack stringify handlers, fluid renderers, mode handlers.
 * Differences: NEI's {@code registerRecipeHandler} / {@code registerUsageHandler} are one {@link #registerRecipeSource}
 * here (a recipe is found by its inputs and outputs, so one list serves both), and {@code addItemListEntry} adds a stack
 * instead of replacing the item's default entries.
 *
 * <p>The calls from "Screen state" down ({@link #getHovered}, the recipe, search and bookmark calls, the {@code on...}
 * listeners) read and drive NEI's screens. <b>Call them on the client thread only</b>; listeners run there too. They work
 * the same on every Minecraft version NEI supports. For what JEI's runtime already offers (opening recipes, the filter
 * text, the ingredient under the mouse), JEI's API reaches the same NEI code; use whichever your mod already depends on.
 */
public final class API {

    private record Entry<T>(ItemStack stack, T value) {}

    /** A custom subset: a dotted path such as {@code Blocks.MobSpawners} and what belongs in it. */
    public record Subset(String name, ItemFilter filter) {}

    private static final java.util.Map<Item, List<ItemStack>> HIDDEN_BY_ITEM = new java.util.concurrent.ConcurrentHashMap<>();
    private static final List<ItemFilter> HIDDEN_RULES = new CopyOnWriteArrayList<>();
    private static final java.util.Map<Item, List<Entry<String>>> NAMES_BY_ITEM = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Item, List<Entry<List<String>>>> ALIASES_BY_ITEM = new java.util.concurrent.ConcurrentHashMap<>();
    private static final List<ItemStack> EXTRA = new CopyOnWriteArrayList<>();
    private static final List<Subset> SUBSETS = new CopyOnWriteArrayList<>();
    private static final List<Entry<String>> CATALYSTS = new CopyOnWriteArrayList<>();

    private API() {}

    /**
     * Adds recipes. {@code source} is called on the client thread whenever the recipe index builds (join a world, recipes
     * synced), so it can read the level; return the same list shape each time. The id names the source for logs and for
     * replacing it later.
     */
    public static void registerRecipeSource(String id, Supplier<List<RecipeView>> source) {
        RecipeSources.set(id, source, false);
    }

    /** Hides an item (same item and components) from the item panel; recipes still show it. */
    public static void hideItem(ItemStack item) {
        if (item.isEmpty()) return;
        final ItemStack copy = item.copy();
        HIDDEN_BY_ITEM.computeIfAbsent(copy.getItem(), k -> new CopyOnWriteArrayList<>()).add(copy);
        if (ItemList.isLoaded()) ItemList.refilter(); // before the first load the list filters on its own
    }

    /** Hides every item matching a search expression, e.g. {@code "@mymod"} or {@code "$c:ingots"}. */
    public static void hideItem(String rule) {
        final ItemFilter filter = new SearchParser().parsePlain(rule);
        if (filter == null) return;
        HIDDEN_RULES.add(filter);
        if (ItemList.isLoaded()) ItemList.refilter(); // before the first load the list filters on its own
    }

    /** Replaces the name shown for an item (item panel, search). A null name removes the override. */
    public static void setOverrideName(ItemStack item, String name) {
        final List<Entry<String>> bucket = NAMES_BY_ITEM.get(item.getItem());
        if (bucket != null) bucket.removeIf(e -> ItemStack.isSameItemSameComponents(e.stack(), item));
        if (name != null) {
            final Entry<String> entry = new Entry<>(item.copy(), name);
            NAMES_BY_ITEM.computeIfAbsent(item.getItem(), k -> new CopyOnWriteArrayList<>()).add(entry);
        } else if (bucket != null && bucket.isEmpty()) {
            NAMES_BY_ITEM.remove(item.getItem(), bucket);
        }
        ItemList.refresh();
    }

    /** Extra names an item is found by in the search field. Each is a translation key or plain text. */
    public static void setAliases(ItemStack item, String... aliases) {
        final List<Entry<List<String>>> bucket = ALIASES_BY_ITEM.get(item.getItem());
        if (bucket != null) bucket.removeIf(e -> ItemStack.isSameItemSameComponents(e.stack(), item));
        final List<String> list = new ArrayList<>();
        for (String a : aliases) if (a != null && !a.isBlank()) list.add(a.trim());
        if (!list.isEmpty()) {
            final Entry<List<String>> entry = new Entry<>(item.copy(), list);
            ALIASES_BY_ITEM.computeIfAbsent(item.getItem(), k -> new CopyOnWriteArrayList<>()).add(entry);
        } else if (bucket != null && bucket.isEmpty()) {
            ALIASES_BY_ITEM.remove(item.getItem(), bucket);
        }
        ItemList.refresh();
    }

    /** Adds a stack (an item with data) to the item panel. */
    public static void addItemListEntry(ItemStack item) {
        if (item.isEmpty()) return;
        EXTRA.add(item.copy());
        ItemList.refresh();
    }

    /** Adds an extra stack of an item to the item panel. */
    public static void addItemVariant(Item item, ItemStack variant) {
        if (variant.getItem() == item) addItemListEntry(variant);
    }

    /**
     * NEI's {@code addRecipeCatalyst}: shows {@code machine} in the station column of every recipe type with this title
     * (the tab's name, e.g. {@code "Shaped Crafting"}; not case sensitive), and lists those recipes under the machine's
     * "uses". Recipes you add with {@link #registerRecipeSource} can carry their own stations instead.
     */
    public static void addCatalyst(String recipeTitle, ItemStack machine) {
        if (machine.isEmpty() || recipeTitle == null || recipeTitle.isBlank()) return;
        CATALYSTS.add(new Entry<>(machine.copy(), recipeTitle.trim().toLowerCase(Locale.ROOT)));
        RecipeSources.invalidate();
    }

    /** NEI's {@code IOverlayHandler}: makes the recipe window's "+" place recipes into a menu of your own. */
    public static void registerRecipeTransferHandler(Class<? extends net.minecraft.world.inventory.AbstractContainerMenu> menu,
            RecipeTransferHandler handler) {
        codechicken.nei.recipe.CraftingBridge.register(menu, handler);
    }

    /** NEI's {@code registerBookmarkContainerHandler}: lets the bookmark panel pull items out of this screen's container. */
    public static void registerBookmarkContainerHandler(
            Class<? extends net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>> screen,
            IBookmarkContainerHandler handler) {
        codechicken.nei.client.ContainerPull.register(screen, handler);
    }

    /**
     * Adds a subset to the Subsets menu.
     *
     * @param name dotted path, e.g. {@code Blocks.MobSpawners}; not case sensitive; missing levels are created
     */
    public static void addSubset(String name, ItemFilter filter) {
        SUBSETS.add(new Subset(name, filter));
        ItemList.refresh();
    }

    public static void addSubset(String name, Iterable<ItemStack> items) {
        final List<ItemStack> list = new ArrayList<>();
        for (ItemStack s : items) list.add(s.copy());
        addSubset(name, e -> {
            for (ItemStack s : list) if (ItemStack.isSameItemSameComponents(s, e.stack)) return true;
            return false;
        });
    }

    // ---- Screen state and opening ----

    /**
     * What the mouse is over in NEI's screens right now: an item panel, the bookmarks, history, craftables, the recipe
     * window or the crafting tree. {@link Hovered#NONE} when it is over none of them, and over the container's own slots.
     */
    public static Hovered getHovered() {
        return codechicken.nei.client.ViewerCalls.hovered();
    }

    /**
     * Opens NEI's recipe window on the recipes that make this item (what the R key does). With no screen open it opens the
     * inventory first. Returns false when nothing could open, e.g. outside a world or over another mod's screen.
     */
    public static boolean openRecipes(ItemStack item) {
        return codechicken.nei.client.ViewerCalls.showItem(item, false);
    }

    /** Opens NEI's recipe window on the recipes that use this item (the U key). Same rules as {@link #openRecipes}. */
    public static boolean openUsages(ItemStack item) {
        return codechicken.nei.client.ViewerCalls.showItem(item, true);
    }

    /**
     * Closes NEI's recipe window and leaves the screen it was opened over as it is, the current screen again.
     *
     * @return whether a recipe window was open
     */
    public static boolean closeRecipes() {
        return codechicken.nei.client.ViewerCalls.closeRecipes();
    }

    /**
     * Whether one of NEI's windows is open over the current screen: the presets window, the enchantment or potion creator,
     * or the subsets menu. A screen that handles clicks itself, ahead of NEI, should leave them alone then.
     * For the recipe window and the crafting tree see {@link #getHovered}.
     */
    public static boolean isWindowOpen() {
        return codechicken.nei.client.ViewerCalls.windowOpen();
    }

    /**
     * Whether the next key typed on the current screen goes into one of NEI's text fields: the item search (autofocus
     * included), the quantity field, the search of the recipe window or the crafting tree, or a field of the presets
     * window or the enchantment and potion creators. A screen that reads keys ahead of NEI should leave them alone then.
     * While autofocus waits for the first character this is true for every key, although NEI leaves the ones that type
     * nothing (Escape, Enter, Ctrl or Alt with a key) to the screen.
     */
    public static boolean isTyping() {
        return codechicken.nei.client.ViewerCalls.typing();
    }

    /**
     * Whether NEI would take a press of this mouse button at this point of the current screen, so that it would not reach
     * the screen. Pressing Shift + click on a slot is not counted, although NEI may move the items itself.
     *
     * @param x      in GUI pixels, as {@code Screen.mouseClicked} gets it
     * @param button 0 left, 1 right, 2 middle
     */
    public static boolean takesClick(double x, double y, int button) {
        return codechicken.nei.client.ViewerCalls.takesClick(x, y, button);
    }

    /**
     * Draws NEI's open overlay window (recipe window, crafting tree, or modal/presets window) behind another mod's popup
     * screen, at mouse (-1, -1). Returns true when NEI drew its overlay (so the caller should skip {@code behind.render}).
     */
    public static boolean renderBehindOverlay(net.minecraft.client.gui.screens.Screen behind,
            net.minecraft.client.gui.GuiGraphicsExtractor graphics, float partialTick) {
        return codechicken.nei.client.PanelRender.renderBehindOverlay(behind, graphics, partialTick);
    }

    /**
     * Whether NEI draws something of its own over this point of the current screen: a panel, a button, the search or
     * quantity field, an open menu, the recipe window, the crafting tree or another of its windows. While the player drags a
     * stack out of a panel this is true everywhere. The delete mode over a slot does not count. To ask what a click would do
     * use {@link #takesClick}.
     *
     * @param x in GUI pixels, as {@code Screen.mouseClicked} gets it
     */
    public static boolean coversPoint(double x, double y) {
        return codechicken.nei.client.ViewerCalls.covers(x, y);
    }

    /**
     * Switches NEI's item zoom off on the screens this accepts, whatever the player's option and the zoom key say. The
     * option itself stays as it is. Asked every frame.
     *
     * @return call it to allow the zoom again
     */
    public static Runnable suppressItemZoom(Predicate<net.minecraft.client.gui.screens.Screen> when) {
        return codechicken.nei.client.ApiHooks.addNoZoom(java.util.Objects.requireNonNull(when, "when"));
    }

    /**
     * Tells NEI about container screens a mod keeps running while they are not the game's current screen. Autocrafting then
     * goes on in them until they leave the list, and the terminal search sync reaches them. Asked every tick.
     *
     * @return call it to take the list away again
     */
    public static Runnable addLiveScreens(
            Supplier<? extends java.util.Collection<? extends net.minecraft.client.gui.screens.Screen>> screens) {
        return codechicken.nei.client.ApiHooks.addLiveScreens(java.util.Objects.requireNonNull(screens, "screens"));
    }

    /**
     * The keys NEI lists for the item under the mouse while Alt is held, whether or not Alt is down. Empty over anything but
     * an item, and when the player switched the list off.
     */
    public static List<Hotkey> getHotkeys() {
        return codechicken.nei.client.ApiHooks.hotkeys();
    }

    /**
     * Adds a button to NEI's bar at the bottom left, right of the bookmarks button, on every screen NEI shows itself on.
     * Buttons go in the order they were added, as many as fit before the search field and the window.
     *
     * @return call it to take the button away again
     */
    public static Runnable addBarButton(BarButton button) {
        return codechicken.nei.client.ApiBridge.addBarButton(java.util.Objects.requireNonNull(button, "button"));
    }

    /**
     * Asks a mod about each left or right click on an item in NEI's panels before NEI gives the item or opens its
     * recipes. The first handler that returns true ends it, in the order they were added.
     *
     * @return call it to take the handler away again
     */
    public static Runnable addItemClick(ItemClick handler) {
        return codechicken.nei.client.ApiBridge.addClick(java.util.Objects.requireNonNull(handler, "handler"));
    }

    // ---- Recipes ----

    /**
     * Whether the player marked this item as a favorite, or one of its recipes with the heart. Items NEI lists in several
     * variants, such as potions, count per variant. The favorites NEI finds itself, for items with only one recipe, don't
     * count, and with the player's favorites switched off this is always false.
     */
    public static boolean isFavorite(ItemStack item) {
        return codechicken.nei.client.ViewerCalls.favorite(item);
    }

    /** The recipe under the mouse in the open recipe window, as of the last frame; empty when none. */
    public static Optional<RecipeInfo> getHoveredRecipe() {
        return codechicken.nei.client.ApiBridge.hoveredRecipe();
    }

    /** The recipes the open recipe window drew in its last frame, top to bottom; empty when it is closed. */
    public static List<RecipeInfo> getVisibleRecipes() {
        return codechicken.nei.client.ApiBridge.visibleRecipes();
    }

    /**
     * Opens the recipe window on exactly this recipe. False when the recipe no longer exists (the pack changed), the
     * recipes have not loaded yet, or no screen can show it.
     */
    public static boolean openRecipe(RecipeId id) {
        return codechicken.nei.client.ApiBridge.openRecipe(id);
    }

    /**
     * The recipe with this id, without opening anything. Empty when the recipe no longer exists (the pack changed) or the
     * recipes have not loaded yet.
     */
    public static Optional<RecipeInfo> findRecipe(RecipeId id) {
        return codechicken.nei.client.ApiBridge.findRecipe(java.util.Objects.requireNonNull(id, "id"));
    }

    /**
     * Which alternative each input slot of the recipe shows right now: what the open recipe window shows when it has drawn
     * the recipe, otherwise what NEI's one second cycle would show at this moment. Every slot on its first stack when the recipe is not found.
     */
    public static RecipeSelection currentSelection(RecipeInfo recipe) {
        return codechicken.nei.client.ApiBridge.currentSelection(recipe);
    }

    /**
     * A {@link RecipeDrawing} of this recipe showing these alternatives ({@link RecipeSelection#FIRST} or null for the
     * first of each). Never null: when the recipe is gone or not loaded yet, its {@link RecipeDrawing#status()} says so and
     * it draws nothing until the recipe is back.
     */
    public static RecipeDrawing createRecipeDrawing(RecipeId id, RecipeSelection selection) {
        return codechicken.nei.client.ApiBridge.createDrawing(java.util.Objects.requireNonNull(id, "id"), selection);
    }

    /**
     * Adds a button to every recipe it wants, drawn beside NEI's own "+" and heart. Buttons go in the order they were
     * added; none moves an existing button.
     *
     * @return call it to take the button away again
     */
    public static Runnable addRecipeButton(RecipeButton button) {
        return codechicken.nei.client.ApiBridge.addButton(java.util.Objects.requireNonNull(button, "button"));
    }

    /**
     * Tells NEI what a mod knows about its recipes: how often a result drops, which inputs a craft does not use up, what it
     * leaves behind ({@link RecipeFactsProvider}). The crafting chain counts an input that is not used up once instead of
     * once per craft. Register before the recipes load (the facts are read with the recipes); a provider added later only
     * applies to recipes read afterwards.
     *
     * @return call it to take the provider away again
     */
    public static Runnable addRecipeFactsProvider(RecipeFactsProvider provider) {
        return codechicken.nei.recipe.Facts.addProvider(java.util.Objects.requireNonNull(provider, "provider"));
    }

    /**
     * Adds lines to the tooltips NEI draws itself for items and fluids: in the item panel, bookmarks and other panels, and
     * in the recipe window. The container's own slots have the game's tooltip, so use the loader's tooltip event there. The
     * lines go under the item's own, above the mod name, in the order the providers were added.
     *
     * @return call it to take the lines away again
     */
    public static Runnable addTooltipLines(TooltipLines provider) {
        return codechicken.nei.client.ApiBridge.addTooltip(java.util.Objects.requireNonNull(provider, "provider"));
    }

    /**
     * Draws a mod's own marks on a recipe's ingredients while the mouse is on its "+", such as "the network can craft
     * this" over a storage terminal. It works for every recipe with a "+", over any screen that has one. The first mod
     * that marks a slot wins, in the order they were added.
     *
     * @return call it to take the marks away again
     */
    public static Runnable addSlotMarks(SlotMarks marks) {
        return codechicken.nei.client.ApiBridge.addMarks(java.util.Objects.requireNonNull(marks, "marks"));
    }

    /**
     * Counts items a mod holds for the player, such as ones it has staged for a craft, as if they were in the inventory: for
     * the craftables panel, the marks on a recipe's "+", and the totals of a crafting chain. NEI does not move them. Asked
     * often, so return a list you keep; NEI does not change the stacks.
     *
     * @return call it to take the list away again
     */
    public static Runnable addAvailableItems(Supplier<List<ItemStack>> items) {
        return codechicken.nei.client.ApiHooks.addAvailable(java.util.Objects.requireNonNull(items, "items"));
    }

    /** Every recipe type NEI has recipes for, which the recipe window shows as tabs. Empty until the recipes have loaded. */
    public static List<RecipeTab> getRecipeTabs() {
        return codechicken.nei.client.RecipeTabs.all();
    }

    /**
     * Orders and hides the recipe window's tabs. The tabs in {@code first} come first, in that order, and the others follow
     * as before. A tab in {@code hidden} is left out of what the recipe and usage keys show. {@link #findRecipe},
     * {@link #openRecipe} and the crafting tree still find its recipes. Each call replaces the one before, whichever mod made it,
     * so two empty lists undo it.
     *
     * @param first  {@link RecipeTab#id() ids}; one that no tab has is skipped
     * @param hidden ids as well
     */
    public static void setRecipeTabs(List<String> first, java.util.Collection<String> hidden) {
        codechicken.nei.client.RecipeTabs.set(first, hidden);
    }

    /**
     * The most recipes the recipe window puts on one page of a tab. With 1 it is GTNH's handler setting of
     * one recipe per page; without a limit a page takes as many as fit. NEI's "Infinite Scroll" option has no pages, so there
     * it does nothing.
     *
     * @param tab  its {@link RecipeTab#id() id}, for a JEI category the uid of its recipe type
     * @param most 0 for no limit
     */
    public static void setMaxRecipesPerPage(String tab, int most) {
        codechicken.nei.client.RecipeTabs.setMaxPerPage(java.util.Objects.requireNonNull(tab, "tab"), most);
    }

    /**
     * The registry id of the fluid that a stack from NEI stands for ({@code "minecraft:water"}), such as a fluid input in
     * {@link RecipeInfo} or a hovered fluid. Empty for an item, a bucket included.
     */
    public static Optional<String> fluidId(ItemStack stack) {
        return codechicken.nei.client.ApiBridge.fluidId(stack);
    }

    // ---- Search ----

    /** The text in NEI's item search field. */
    public static String getSearchText() {
        return codechicken.nei.client.ViewerCalls.searchText();
    }

    /** Sets the item search text, as typing it would (JEI's {@code setFilterText} does the same). */
    public static void setSearchText(String text) {
        codechicken.nei.client.ViewerCalls.setSearchText(text);
    }

    /**
     * Whether NEI's inventory search is on: a double click on the search field darkens the slots of the open container that
     * don't match the search. NEI remembers it per world.
     */
    public static boolean isInventorySearch() {
        return codechicken.nei.client.InventorySearch.on();
    }

    /**
     * The item search as it is typed now, as a test for any stack; it accepts everything while the field is empty. It does
     * not follow the field, so get a new one from {@link #onSearchChanged}. Testing a stack reads its name and maybe its
     * tooltip, so keep the answers instead of asking every frame. Client thread only.
     */
    public static Predicate<ItemStack> searchFilter() {
        return codechicken.nei.client.InventorySearch.filter();
    }

    /**
     * Adds a search the player types with a prefix, like {@code @} for mods: {@code prefix} followed by the words to find.
     * It works in the item search and in the recipe window's search, in every search mode, and mixes with the other
     * prefixes ({@code -}, {@code |}, quotes).
     *
     * <p>{@code filter} gets a predicate that tests one piece of text the way the player's search mode does (plain,
     * wildcard or regular expression) and returns the filter for the words typed. NEI keeps each item's name, tooltip and
     * other text ready on the {@link ItemEntry}; test that, not the stack, and the search stays fast. Example:
     * <pre>{@code
     * API.addSearchProvider('~', "Pinyin", matches -> entry -> matches.test(toPinyin(entry.name)));
     * }</pre>
     *
     * @param prefix a printable character that is not a letter, digit or part of the search syntax and that no other
     *               search uses (NEI uses {@code @ # & $ % =})
     * @param name   what the recipe window's search help shows next to the prefix
     * @return false, with a warning in the log, when the prefix is not allowed or already taken
     */
    public static boolean addSearchProvider(char prefix, String name, Function<Predicate<String>, ItemFilter> filter) {
        return addSearchProvider(prefix, name, 0xDDDDDD, filter);
    }

    /** Like {@link #addSearchProvider(char, String, Function)}, with the color (0xRRGGBB) the search box gives the prefix and its text. */
    public static boolean addSearchProvider(char prefix, String name, int color, Function<Predicate<String>, ItemFilter> filter) {
        if (!SearchParser.addProvider(prefix, name, color, filter)) {
            codechicken.nei.NotEnoughItems.LOGGER.warn("Search prefix '{}' ({}) was not added: it is NEI's own, part of the search syntax, "
                    + "or already taken", prefix, name);
            return false;
        }
        if (ItemList.isLoaded()) ItemList.refilter(); // a search already typed with the prefix applies now
        return true;
    }

    /**
     * Whether NEI has built its item list, which it does in the background after joining a world. Bookmarks are found in that
     * list, so {@link #getBookmarkGroups} can leave some out before then.
     */
    public static boolean isItemListLoaded() {
        return ItemList.isLoaded();
    }

    // ---- Bookmarks ----

    /**
     * Every group of bookmarks on every page, read-only. Bookmarks outside any group are the group with id 0. For a
     * crafting chain the group lists how often NEI's chain math runs each recipe. Everything is copied, so keep the answer
     * until {@link #onBookmarksChanged} says it is old. Until {@link #isItemListLoaded} is true some bookmarks may be missing.
     */
    public static List<BookmarkGroup> getBookmarkGroups() {
        return codechicken.nei.client.ApiBridge.bookmarkGroups();
    }

    /** The group whose strip the mouse is on, or the default group (id 0) over the page label. Empty elsewhere. */
    public static Optional<BookmarkGroupId> getHoveredGroup() {
        return codechicken.nei.client.ApiHooks.hoveredGroup();
    }

    /**
     * Asks a mod first when the player presses the "pull items" key over a group. The first handler that returns true ends
     * it, in the order they were added.
     *
     * @return call it to take the handler away again
     */
    public static Runnable addPullKey(PullKey handler) {
        return codechicken.nei.client.ApiHooks.addPullKey(java.util.Objects.requireNonNull(handler, "handler"));
    }

    /**
     * Adds lines to the key list NEI shows for a group while Alt is held.
     *
     * @return call it to take the lines away again
     */
    public static Runnable addGroupHotkeys(Function<BookmarkGroupId, List<Hotkey>> lines) {
        return codechicken.nei.client.ApiHooks.addGroupHotkeys(java.util.Objects.requireNonNull(lines, "lines"));
    }

    /**
     * Works a group's recipes out as if {@code stock} were already there, whether or not the group is a crafting chain.
     * Nothing changes in the bookmarks. Empty when there is no such group.
     */
    public static Optional<ChainPlan> solveChain(BookmarkGroupId group, List<ItemStack> stock) {
        return codechicken.nei.client.ApiBridge.solveChain(java.util.Objects.requireNonNull(group, "group"), stock);
    }

    /** The group the open crafting tree shows; empty when no tree is open. */
    public static Optional<BookmarkGroupId> getTreeGroup() {
        return codechicken.nei.client.ApiHooks.treeGroup();
    }

    /**
     * Makes the open crafting tree count the player's items again now, for a mod whose {@link #addAvailableItems} changed.
     *
     * @return whether a tree was open
     */
    public static boolean refreshTree() {
        return codechicken.nei.client.ApiHooks.refreshTree();
    }

    // ---- Chat links ----

    /** Whether {@link #sendChatLink} would reach anyone: in a world whose server has NEI. */
    public static boolean canSendChatLink() {
        return codechicken.nei.client.ChatLinks.canSend();
    }

    /**
     * Shares a payload the way NEI's own link key does: the server announces it in chat, and a click there runs
     * {@code /nei_bookmark <id>}, which adds the bookmarks in it. The payload is NEI's text format, one bookmark per line
     * ({@code codechicken.nei.bookmark.BookmarkPayload}); {@code #label My plan} gives the name shown in chat. NEI skips a line
     * that starts with {@code #} and a word it does not know, so a mod can put its own data there and read it with
     * {@link #chatLinkPayload}.
     *
     * @return false when the server has no NEI or the text is too long, and nothing was sent
     */
    public static boolean sendChatLink(String payload) {
        return codechicken.nei.client.ChatLinks.sendPayload(java.util.Objects.requireNonNull(payload, "payload"));
    }

    /** What the chat link with this id holds. Empty when it is not one of the last 64 this client received. */
    public static Optional<String> chatLinkPayload(String id) {
        return Optional.ofNullable(codechicken.nei.client.ChatLinks.payload(id));
    }

    // ---- Options ----

    /**
     * Adds a row to the data dumps in NEI's options, whose button writes {@code dumps/<label>.csv} in the game folder.
     *
     * @param label the row's name, or a language key; the file name is made from it as given here, so
     *              name your mod in it if another dump could be called the same
     * @param tip   its tooltip, or a language key; empty for none
     * @param rows  the table, the header first; called on the client thread when the player presses the button
     * @return call it to take the row away again
     */
    public static Runnable addDataDump(String label, String tip, Supplier<List<String[]>> rows) {
        java.util.Objects.requireNonNull(label, "label");
        java.util.Objects.requireNonNull(rows, "rows");
        return codechicken.nei.NEIConfig.addDump(label, tip, () -> codechicken.nei.client.Dumps.dumpRows(label, rows));
    }

    // ---- Events ----

    /** Calls {@code listener} when the player scrolls in NEI or deletes items with it. Returns a runnable that removes it. */
    public static Runnable onPanelAction(Consumer<PanelAction> listener) {
        return codechicken.nei.client.ApiHooks.onAction(java.util.Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Tells NEI that a mod's menu has a crafting grid. In that menu the "+" of a crafting recipe then works as at a
     * crafting table: it marks what you have, shows the recipe faded in the grid and moves the items, and the craft key
     * autocrafts there. NEI moves items with ordinary slot clicks, so the menu's shift-click has to empty a grid cell
     * into the player's inventory and craft from the result slot; a handler from {@link #registerRecipeTransferHandler}
     * takes over the "+" if the menu needs its own. A grid registered with JEI ({@code addRecipeTransferHandler} for
     * crafting recipes) is found without this call.
     *
     * {@code grid} returns null for every other menu, and is asked every frame, so keep it cheap. The {@code Runnable}
     * it returns removes it. Client only.
     */
    public static Runnable addCraftingGrid(
            Function<net.minecraft.world.inventory.AbstractContainerMenu, CraftingGrid> grid) {
        return codechicken.nei.client.ApiHooks.addCraftingGrid(java.util.Objects.requireNonNull(grid, "grid"));
    }

    /**
     * Lets a mod draw over a bookmark in the two seconds after the player adds it, on top of NEI's panel. The
     * {@code Runnable} it returns removes the effect. Client only.
     */
    public static Runnable addBookmarkEffect(BookmarkEffect effect) {
        return codechicken.nei.client.ApiHooks.addBookmarkEffect(java.util.Objects.requireNonNull(effect, "effect"));
    }

    /**
     * Calls {@code listener} on the client thread each time the player is given an item through NEI, copies one with a
     * middle click, or marks or unmarks a favorite. The {@code Runnable} it returns removes the listener. Client only.
     */
    public static Runnable onItemAction(Consumer<ItemAction> listener) {
        return codechicken.nei.client.ApiHooks.onItemAction(java.util.Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Calls {@code listener} when the crafting tree opens, closes or shows another group, with that group. Checked once per
     * client tick. Returns a runnable that removes it.
     */
    public static Runnable onTreeChanged(Consumer<Optional<BookmarkGroupId>> listener) {
        return codechicken.nei.ApiEvents.onTree(java.util.Objects.requireNonNull(listener, "listener"),
                codechicken.nei.client.ApiHooks::treeGroup);
    }

    /** Calls {@code listener} with the new text whenever the item search text changes. Returns a runnable that removes it. */
    public static Runnable onSearchChanged(Consumer<String> listener) {
        return codechicken.nei.ApiEvents.onSearch(java.util.Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Calls {@code listener} when what the mouse is over in NEI changes (a different item, or a different part). Checked
     * once per client tick, so a mouse flicking across items between two ticks is seen as one change. Returns a runnable
     * that removes it.
     */
    public static Runnable onHoverChanged(Consumer<Hovered> listener) {
        return codechicken.nei.ApiEvents.onHover(java.util.Objects.requireNonNull(listener, "listener"));
    }

    /** Calls {@code listener} after the bookmarks change (not when the player only switches page). Returns a runnable that removes it. */
    public static Runnable onBookmarksChanged(Runnable listener) {
        return codechicken.nei.ApiEvents.onBookmarks(java.util.Objects.requireNonNull(listener, "listener"),
                codechicken.nei.Bookmarks::fingerprint);
    }

    // ---- used by NEI itself ----

    /** True if any mod registered extra recipe catalysts through {@link #addCatalyst}. */
    public static boolean hasCatalysts() {
        return !CATALYSTS.isEmpty();
    }

    /** The machines {@link #addCatalyst} added for a recipe type, by its title. */
    public static List<ItemStack> catalystsFor(String title) {
        if (CATALYSTS.isEmpty()) return List.of();
        final String key = title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
        final List<ItemStack> out = new ArrayList<>();
        for (Entry<String> e : CATALYSTS) if (e.value().equals(key)) out.add(e.stack());
        return out;
    }


    /**
     * Hides items while the game runs, until {@link #unhideItems} brings them back (another mod taking items out of a
     * recipe viewer's list, e.g. JEI's {@code removeIngredientsAtRuntime}). An item counts as hidden in every form with the
     * same subtype (what JEI tells kinds apart by, such as an NTM fluid icon's fluid), not only with the same components.
     */
    public static void hideItems(java.util.Collection<ItemStack> items) {
        boolean changed = false;
        for (ItemStack s : items) {
            if (s.isEmpty()) continue;
            changed |= RUNTIME_HIDDEN.computeIfAbsent(s.getItem(), k -> java.util.concurrent.ConcurrentHashMap.newKeySet())
                    .add(codechicken.nei.item.FluidDisplay.listSubtypeOf(s));
        }
        if (changed) runtimeHiddenVersion.incrementAndGet();
        if (changed && ItemList.isLoaded()) ItemList.refilter();
    }

    /** Shows items again that {@link #hideItems} hid. */
    public static void unhideItems(java.util.Collection<ItemStack> items) {
        boolean changed = false;
        for (ItemStack s : items) {
            final java.util.Set<String> subtypes = s.isEmpty() ? null : RUNTIME_HIDDEN.get(s.getItem());
            if (subtypes == null) continue;
            changed |= subtypes.remove(codechicken.nei.item.FluidDisplay.listSubtypeOf(s));
            if (subtypes.isEmpty()) RUNTIME_HIDDEN.remove(s.getItem());
        }
        if (changed) runtimeHiddenVersion.incrementAndGet();
        if (changed && ItemList.isLoaded()) ItemList.refilter();
    }

    private static final java.util.Map<net.minecraft.world.item.Item, java.util.Set<String>> RUNTIME_HIDDEN =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Changes with every change to what {@link #hideItems} hid and to how subtypes are read; entries keep their answer until then. */
    private static final java.util.concurrent.atomic.AtomicInteger runtimeHiddenVersion = new java.util.concurrent.atomic.AtomicInteger();

    /** JEI's subtype reader changed: the subtypes the runtime-hidden check compared are stale. */
    public static void subtypesChanged() {
        runtimeHiddenVersion.incrementAndGet();
    }

    public static boolean hides(ItemEntry e) {
        if (!RUNTIME_HIDDEN.isEmpty()) {
            // asked for every item on every search: reading the subtype through JEI each time was 40% of a search in ATM9
            final int version = runtimeHiddenVersion.get() & 0x3FFFFFFF;
            final int cached = e.runtimeHidden;
            final boolean hidden;
            if (cached >>> 1 == version) {
                hidden = (cached & 1) != 0;
            } else {
                final java.util.Set<String> subtypes = RUNTIME_HIDDEN.get(e.stack.getItem());
                hidden = subtypes != null && subtypes.contains(codechicken.nei.item.FluidDisplay.listSubtypeOf(e.stack));
                e.runtimeHidden = version << 1 | (hidden ? 1 : 0);
            }
            if (hidden) return true;
        }
        if (!HIDDEN_BY_ITEM.isEmpty()) {
            final List<ItemStack> bucket = HIDDEN_BY_ITEM.get(e.stack.getItem());
            if (bucket != null) {
                for (ItemStack s : bucket) if (ItemStack.isSameItemSameComponents(s, e.stack)) return true;
            }
        }
        if (!HIDDEN_RULES.isEmpty()) {
            for (ItemFilter f : HIDDEN_RULES) if (f.matches(e)) return true;
        }
        return false;
    }

    /** Applies a name override to a panel stack (in place) and returns it. */
    public static ItemStack renamed(ItemStack stack) {
        if (NAMES_BY_ITEM.isEmpty()) return stack;
        final List<Entry<String>> bucket = NAMES_BY_ITEM.get(stack.getItem());
        if (bucket == null) return stack;
        for (Entry<String> e : bucket) {
            if (ItemStack.isSameItemSameComponents(e.stack(), stack)) {
                stack.set(DataComponents.CUSTOM_NAME, Component.literal(e.value()).withStyle(s -> s.withItalic(false)));
                break;
            }
        }
        return stack;
    }

    /** Lower-case aliases of a stack, translated where the text is a translation key. */
    public static List<String> aliasesOf(ItemStack stack) {
        if (ALIASES_BY_ITEM.isEmpty()) return List.of();
        final List<Entry<List<String>>> bucket = ALIASES_BY_ITEM.get(stack.getItem());
        if (bucket == null) return List.of();
        for (Entry<List<String>> e : bucket) {
            if (ItemStack.isSameItemSameComponents(e.stack(), stack)) {
                final List<String> raw = e.value();
                final List<String> out = new ArrayList<>(raw.size());
                for (int i = 0, n = raw.size(); i < n; i++) {
                    out.add(Component.translatable(raw.get(i)).getString().toLowerCase(Locale.ROOT));
                }
                return out;
            }
        }
        return List.of();
    }

    public static List<ItemStack> extraEntries() {
        return EXTRA;
    }

    public static List<Subset> subsets() {
        return SUBSETS;
    }
}
