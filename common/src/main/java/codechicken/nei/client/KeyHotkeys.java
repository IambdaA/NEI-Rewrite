package codechicken.nei.client;

import static codechicken.nei.client.NEIClientEvents.*;

import com.mojang.blaze3d.platform.InputConstants;
import codechicken.nei.Bookmarks;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.ItemList;
import codechicken.nei.NEIActions;
import codechicken.nei.NEIConfig;
import codechicken.nei.item.ItemEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.input.KeyEvent;

/**
 * The NEI hotkeys over the container screen: the bookmark key, favorites, chat links, pull, autocraft, the crafting tree,
 * the copy keys, the recipe and usage keys and the rest of the Shift and Ctrl keys. Called by {@link KeyInput} with the key
 * that the windows and the search field did not take.
 */
final class KeyHotkeys {

    private KeyHotkeys() {}

    /**
     * The hotkeys over the container screen, after {@link KeyInput} has let the windows and the search field have their keys:
     * hide, focus search, Shift + drop, item zoom, the enchant and potion creators, page keys, bookmarks, favorites, chat
     * links, pull, autocraft, the crafting tree, Ctrl + copy, and the recipe and usage keys.
     */
    static void handle(ScreenEv event, Screen screen, KeyEvent key, InputConstants.Key pressed, CraftingTreeOverlay treeWindow) {
        // NEI's gui.hide
        if (treeWindow == null && NEIKeys.is(NEIKeys.HIDE, pressed)) {
            hidden = true;
            overlay = null;
            modalWin = null;
            SubsetMenu.close();
            event.setCanceled(true);
            return;
        }

        final RecipeOverlay open = overlayFor(screen);
        if (open != null) {
            if (key.key() == GLFW_KEY_ESCAPE) {
                overlay = null;
                event.setCanceled(true);
                return;
            }
            if (NEIKeys.is(NEIKeys.BACK, pressed) && open.back()) {
                event.setCanceled(true);
                return;
            }
            if (open.pageKey(pressed)) {
                event.setCanceled(true);
                return;
            }
        }

        // the item zoom keys; Shift + the toggle key, like the other Shift keys, must not be stopped by the modifier
        if (treeWindow == null) {
            if (!HotkeyHelp.isCtrlDown() && ItemZoom.toggleKey(pressed, HotkeyHelp.isShiftDown())) {
                ItemZoom.toggle();
                event.setCanceled(true);
                return;
            }
            if (ItemZoom.key(pressed)) {
                event.setCanceled(true);
                return;
            }
        }

        // NEI's enchantment modifier (over an item) and potion creator windows
        // (Ctrl + X is the copy id key)
        if (treeWindow == null && !HotkeyHelp.isCtrlDown() && !NEIKeys.ENCHANT.isUnbound()
                && NEIKeys.is(NEIKeys.ENCHANT, pressed)) {
            final ItemStack target = PanelLayout.hoveredStack(screen);
            if (!target.isEmpty()) {
                modalWin = new CreatorWindow(screen, CreatorWindow.Kind.ENCHANT, target);
                event.setCanceled(true);
                return;
            }
        }
        if (treeWindow == null && !NEIKeys.POTION.isUnbound() && NEIKeys.is(NEIKeys.POTION, pressed)) {
            modalWin = new CreatorWindow(screen, CreatorWindow.Kind.POTION, ItemStack.EMPTY);
            event.setCanceled(true);
            return;
        }

        // NEI's gui.prev / gui.next (PanelWidget#onHotkeyPressed): over a panel, its previous / next page
        if (treeWindow == null && (NEIKeys.is(NEIKeys.PREV_PAGE, pressed) || NEIKeys.is(NEIKeys.NEXT_PAGE, pressed))) {
            final int delta = NEIKeys.is(NEIKeys.NEXT_PAGE, pressed) ? 1 : -1;
            if (ITEMS.contains(lastMouseX, lastMouseY)) {
                ITEMS.changePage(delta);
                event.setCanceled(true);
                return;
            }
            if (bookmarksVisible() && BOOKMARKS.contains(lastMouseX, lastMouseY)) {
                BOOKMARKS.changePage(delta);
                event.setCanceled(true);
                return;
            }
        }

        if (treeWindow == null && NEIKeys.is(NEIKeys.TOGGLE_BOOKMARKS, pressed)) {
            toggleBookmarks();
            event.setCanceled(true);
            return;
        }

        // NEI's favorite keys (both need Shift): in the recipe window an ingredient with alternatives becomes the
        // favorite one; over an item panel entry the item's favorite recipe tree is saved as a bookmark group
        if (HotkeyHelp.isShiftDown() && NEIKeys.is(NEIKeys.FAVORITE_ITEM, pressed) && overlayFor(screen) != null
                && overlayFor(screen).favoriteItemKey()) {
            event.setCanceled(true);
            return;
        }
        if (HotkeyHelp.isShiftDown() && treeWindow == null && NEIKeys.is(NEIKeys.FAVORITE, pressed)
                && (ITEMS.contains(lastMouseX, lastMouseY) || HISTORY.contains(lastMouseX, lastMouseY)
                        || CRAFTABLES.contains(lastMouseX, lastMouseY))) {
            final ItemStack over = PanelLayout.panelStackAt(lastMouseX, lastMouseY);
            if (!over.isEmpty()) RecipeBookmarks.saveFavoriteTree(codechicken.nei.item.FluidDisplay.idOf(over));
            event.setCanceled(true);
            return;
        }

        // NEI's bookmark.remove_recipe: Shift + key over a group's strip removes the whole group
        if (HotkeyHelp.isShiftDown() && treeWindow == null && bookmarksVisible() && NEIKeys.is(NEIKeys.REMOVE_GROUP, pressed)
                && BOOKMARKS.contains(lastMouseX, lastMouseY) && BOOKMARKS.itemAt(lastMouseX, lastMouseY) == null) {
            final int groupId = BOOKMARKS.hoveredGroup(lastMouseX, lastMouseY);
            if (groupId >= 0) {
                Bookmarks.removeGroup(groupId);
                event.setCanceled(true);
                return;
            }
        }

        // NEI's gui.overlay with Shift: fill the crafting grid with the recipe of the item under the mouse; with Ctrl
        // as well, as many sets as the bookmark slot's multiplier (the ghost-item overlay without Shift is not ported)
        if (HotkeyHelp.isShiftDown() && treeWindow == null && NEIKeys.is(NEIKeys.OVERLAY, pressed)
                && screen instanceof AbstractContainerScreen<?> container) {
            final ItemStack over = PanelLayout.hoveredStack(screen);
            if (!over.isEmpty()) {
                final String id = codechicken.nei.item.FluidDisplay.idOf(over);
                final BookmarkGrid.Item slot = bookmarksVisible() ? BOOKMARKS.itemAt(lastMouseX, lastMouseY) : null;
                final String recipeKey = slot != null && slot.recipeId != null ? slot.recipeId : RecipeBookmarks.favoriteKeyFor(id);
                final RecipeView view = recipeKey == null ? null : RecipeBookmarks.resolve(id, recipeKey);
                if (view != null) {
                    // As in NEI: multiplier 0 (Shift alone) is 64 sets at most; Ctrl + Shift uses the multiplier of the
                    // bookmark slot under the mouse (at most 64), or 1 when the mouse is not over one
                    int sets = 64;
                    if (HotkeyHelp.isCtrlDown()) {
                        final var calc = slot == null ? null : Bookmarks.grid().calc.get(slot);
                        final long multiplier = slot == null ? 1 : calc != null ? calc.multiplier
                                : slot.factor <= 0 ? 0 : slot.amount / slot.factor;
                        sets = (int) Math.min(64, multiplier);
                    }
                    if (!RecipeTransfer.movesItems(container) && RecipeTransfer.showsOverlay(container)) {
                        // a mod's handler, or JEI's, fills this grid; it takes one set or as many as fit, no other number
                        if (codechicken.nei.recipe.CraftingBridge.transfer(container.getMenu(), Minecraft.getInstance().player,
                                view, sets >= 64) == null) PolymorphBridge.filled(container, view);
                    } else {
                        RecipeTransfer.transfer(container, view, Math.max(1, sets));
                    }
                }
                event.setCanceled(true);
                return;
            }
        }

        // NEI's bookmark.chat_link (Ctrl + key): shares the group under the mouse, a bookmark (its whole recipe) or an item
        // of the panels in chat. Needs the mod on the server.
        if (treeWindow == null && HotkeyHelp.isCtrlDown() && !NEIKeys.CHAT_LINK.isUnbound()
                && NEIKeys.is(NEIKeys.CHAT_LINK, pressed)) {
            if (bookmarksVisible() && BOOKMARKS.contains(lastMouseX, lastMouseY)) {
                final var slot = BOOKMARKS.itemAt(lastMouseX, lastMouseY);
                final int groupId = slot == null ? BOOKMARKS.hoveredGroup(lastMouseX, lastMouseY) : -1;
                if (slot != null) ChatLinks.sendSlot(slot);
                else if (groupId >= 0) ChatLinks.sendGroup(groupId);
                if (slot != null || groupId >= 0) {
                    event.setCanceled(true);
                    return;
                }
            }
            // NEI's Ctrl + Shift + key: the whole recipe under the mouse (the recipe window's, or an item's favorite)
            final RecipeOverlay linkWindow = overlayFor(screen);
            final ItemEntry linkEntry = PanelLayout.panelEntryAt(lastMouseX, lastMouseY);
            if (HotkeyHelp.isShiftDown()) {
                RecipeView linked = linkWindow != null ? linkWindow.hoveredRecipe() : null;
                if (linked == null && linkEntry != null) {
                    final String favorite = RecipeBookmarks.favoriteKeyFor(linkEntry.registryId);
                    linked = favorite == null ? null : RecipeBookmarks.resolve(linkEntry.registryId, favorite);
                }
                if (linked != null) {
                    ChatLinks.sendRecipe(linked);
                    event.setCanceled(true);
                    return;
                }
            } else if (linkWindow != null && !linkWindow.hovered().isEmpty()) { // an item of the recipe window
                final ItemStack shown = linkWindow.hovered();
                ChatLinks.sendItem(codechicken.nei.item.FluidDisplay.idOf(shown), Math.max(1, shown.getCount()));
                event.setCanceled(true);
                return;
            }
            final ItemEntry entry = linkEntry;
            if (entry != null) {
                ChatLinks.sendItem(entry.registryId, QuantityBar.multiplier(entry.stack.getMaxStackSize()));
                event.setCanceled(true);
                return;
            }
        }

        // NEI's bookmark.pull_items: over a group's strip pulls the group's items out of the open container, over an item
        // pulls that item (Shift: only what the inventory lacks). Needs a container screen with a handler.
        // Another mod may take the key over a group first (API.addPullKey).
        final boolean pullKey = treeWindow == null && !NEIKeys.PULL_ITEMS.isUnbound() && NEIKeys.is(NEIKeys.PULL_ITEMS, pressed);
        if (pullKey && ApiHooks.pulled(screen, HotkeyHelp.isShiftDown())) {
            event.setCanceled(true);
            return;
        }
        if (pullKey && ContainerPull.available(screen)) {
            final boolean shift = HotkeyHelp.isShiftDown();
            final var slot = bookmarksVisible() && BOOKMARKS.contains(lastMouseX, lastMouseY)
                    ? BOOKMARKS.itemAt(lastMouseX, lastMouseY) : null;
            final ItemEntry bookmarked = slot != null ? ItemList.find(slot.id) : null;
            final ItemStack stack = bookmarked != null ? bookmarked.stack : PanelLayout.hoveredStack(screen);
            if (!stack.isEmpty()) {
                final int amount = slot != null && slot.amount > 0 ? slot.amount : QuantityBar.multiplier(stack.getMaxStackSize());
                ContainerPull.pullStack(codechicken.nei.item.FluidDisplay.idOf(stack), amount, shift);
                event.setCanceled(true);
                return;
            }
            final int groupId = bookmarksVisible() ? BOOKMARKS.hoveredGroup(lastMouseX, lastMouseY) : -1;
            if (groupId >= 0) {
                ContainerPull.pullGroup(groupId, shift);
                event.setCanceled(true);
                return;
            }
            if (bookmarksVisible() && BOOKMARKS.overHeader(lastMouseX, lastMouseY)) { // NEI: the page label is the default group
                ContainerPull.pullGroup(codechicken.nei.bookmark.BookmarkLayout.DEFAULT_GROUP, shift);
                event.setCanceled(true);
                return;
            }
        }

        // NEI's gui.craft_items (Shift +): autocraft the bookmarked recipe, crafting group or recipe under the mouse.
        // Ctrl as well: only what the inventory lacks. A recipe in a crafting group crafts what it needs from the group.
        if (treeWindow == null && AutoCraft.enabled() && !NEIKeys.CRAFT_ITEMS.isUnbound()
                && NEIKeys.is(NEIKeys.CRAFT_ITEMS, pressed) && HotkeyHelp.isShiftDown()) {
            final boolean missingOnly = HotkeyHelp.isCtrlDown();
            final BookmarkGrid grid = Bookmarks.grid();
            final BookmarkGrid.Item slot = bookmarksVisible() && BOOKMARKS.contains(lastMouseX, lastMouseY)
                    ? BOOKMARKS.itemAt(lastMouseX, lastMouseY) : null;
            final int groupId = slot == null && bookmarksVisible() ? BOOKMARKS.hoveredGroup(lastMouseX, lastMouseY) : -1;
            final RecipeOverlay window = overlayFor(screen);
            boolean used = false;
            if (slot != null && slot.recipeId != null && slot.type != 2) {
                used = grid.group(slot.groupId).crafting
                        ? AutoCraft.start(grid.groupItems(slot.groupId), missingOnly, slot.recipeId)
                        : AutoCraft.start(AutoCraft.itemsOf(grid, slot), missingOnly, null);
            } else if (groupId >= 0 && grid.group(groupId).crafting) {
                used = AutoCraft.start(grid.groupItems(groupId), missingOnly, null);
            } else if (slot == null && window != null && window.hoveredRecipe() != null) {
                used = AutoCraft.start(AutoCraft.itemsOf(window.hoveredRecipe()), missingOnly, null);
            }
            if (used) {
                event.setCanceled(true);
                return;
            }
        }

        // Shift / Ctrl + key are separate actions in NEI, so the modifier must not stop the key from matching
        // (NeoForge's isActiveAndMatches refuses a key whose binding has no modifier while Shift or Ctrl is held)
        if (!NEIKeys.BOOKMARK.isUnbound() && NEIKeys.is(NEIKeys.BOOKMARK, pressed)) {
            // As in NEI: over a bookmark slot the key removes that slot (a recipe's result takes its recipe along)
            if (treeWindow == null && bookmarksVisible() && BOOKMARKS.contains(lastMouseX, lastMouseY)) {
                final BookmarkGrid.Item slot = BOOKMARKS.itemAt(lastMouseX, lastMouseY);
                if (slot != null) {
                    Bookmarks.removeSlot(slot, HotkeyHelp.isShiftDown());
                    event.setCanceled(true);
                    return;
                }
            }

            // SHIFT over the favorite (heart) button saves the recipe tree as a crafting chain group (NEI)
            final RecipeOverlay heartTarget = overlayFor(screen);
            if (HotkeyHelp.isShiftDown() && heartTarget != null && heartTarget.hoveredHeart() != null) {
                RecipeBookmarks.saveTree(heartTarget.hoveredHeart());
                event.setCanceled(true);
                return;
            }

            // SHIFT over a recipe bookmarks the whole recipe (CTRL + SHIFT also keeps the counts)
            final RecipeOverlay recipeWindow = overlayFor(screen);
            if (HotkeyHelp.isShiftDown() && recipeWindow != null && recipeWindow.hoveredRecipe() != null) {
                // NEI: the counts are kept with Ctrl, or always with Bookmark recipe with count (off by default)
                RecipeBookmarks.toggle(recipeWindow.hoveredRecipe(), recipeWindow.hovered(),
                        HotkeyHelp.isCtrlDown() || NEIConfig.BOOKMARK_RECIPE_WITH_COUNT.getAsBoolean());
                event.setCanceled(true);
                return;
            }

            final ItemStack target = PanelLayout.lookupStack(screen);
            if (!target.isEmpty()) {
                // As in NEI (ShortcutInputHandler#saveToBookmarks): inside the recipe window the item remembers its recipe when
                // Bookmark items with recipe is on or that recipe is bookmarked already; Ctrl, or a bookmarked recipe, keeps a count
                final String focused = recipeWindow != null && recipeWindow.hoveredRecipe() != null
                        ? RecipeBookmarks.key(recipeWindow.hoveredRecipe())
                        : null;
                final boolean recipeBookmarked = focused != null && Bookmarks.existsRecipe(focused);
                final String recipeId = recipeBookmarked || NEIConfig.BOOKMARK_ITEMS_WITH_RECIPE.getAsBoolean() ? focused : null;
                final String targetId = codechicken.nei.item.FluidDisplay.idOf(target);
                if (Bookmarks.toggle(targetId, recipeId, HotkeyHelp.isCtrlDown() || recipeBookmarked) && recipeId == null) {
                    Bookmarks.setData(targetId, BookmarkStacks.encode(target));
                }
                event.setCanceled(true);
            }
            return;
        }

        // Not in NEI: in Cheat Mode the key over a crafting chain group's strip gives what the chain still lacks of its
        // ingredients (its Shift tooltip's Missing Items), so the group can be autocrafted from there
        if (treeWindow == null && !NEIKeys.GIVE_MISSING.isUnbound() && NEIKeys.is(NEIKeys.GIVE_MISSING, pressed)
                && NEIConfig.CHEAT_ENABLED.getAsBoolean() && bookmarksVisible() && BOOKMARKS.contains(lastMouseX, lastMouseY)) {
            final int groupId = BOOKMARKS.hoveredGroup(lastMouseX, lastMouseY);
            if (groupId >= 0 && Bookmarks.grid().group(groupId).crafting) {
                codechicken.nei.NEIActions.giveMissing(Bookmarks.grid(), groupId);
                event.setCanceled(true);
                return;
            }
        }

        // As in NEI, Shift + the tree key over a recipe's heart saves the recipe tree and opens it; the key alone over a
        // crafting chain group's strip opens that group's tree. Like the bookmark key it works with modifiers held.
        if (treeWindow == null && !NEIKeys.OPEN_TREE.isUnbound() && NEIKeys.is(NEIKeys.OPEN_TREE, pressed)) {
            final RecipeOverlay heartWindow = overlayFor(screen);
            if (HotkeyHelp.isShiftDown() && heartWindow != null && heartWindow.hoveredHeart() != null) {
                final int groupId = RecipeBookmarks.saveTree(heartWindow.hoveredHeart());
                if (groupId >= 0) openTree(screen, groupId);
                event.setCanceled(true);
                return;
            }
            if (bookmarksVisible() && BOOKMARKS.contains(lastMouseX, lastMouseY)) {
                final int groupId = BOOKMARKS.hoveredGroup(lastMouseX, lastMouseY);
                if (groupId >= 0 && Bookmarks.grid().group(groupId).crafting) {
                    openTree(screen, groupId);
                    event.setCanceled(true);
                    return;
                }
            }
        }

        // As in NEI: Ctrl + a copy key over an item copies its name, id or tags. Like the bookmark key, the modifier
        // must not stop the key from matching.
        if (HotkeyHelp.isCtrlDown()) {
            final String text = copyText(pressed, PanelLayout.hoveredStack(screen));
            if (text != null) {
                Minecraft.getInstance().keyboardHandler.setClipboard(text);
                event.setCanceled(true);
                return;
            }
        }

        // Not in NEI: T over an item or fluid types its name into an open storage terminal's search field (NEI's own search
        // follows through the terminal sync). Only in a terminal; anywhere else the key does nothing.
        if (NEIKeys.is(NEIKeys.TERMINAL_NAME, pressed) && !HotkeyHelp.isShiftDown() && TerminalSearchSync.isTerminal(screen)) {
            final ItemStack named = PanelLayout.hoveredStack(screen);
            if (!named.isEmpty() && TerminalSearchSync.type(screen, named.getHoverName().getString())) {
                event.setCanceled(true);
                return;
            }
        }

        final boolean recipe = NEIKeys.is(NEIKeys.RECIPE, pressed);
        final boolean usage = NEIKeys.is(NEIKeys.USAGE, pressed);
        if (recipe || usage) {
            ItemStack stack = PanelLayout.lookupStack(screen);
            final RecipeOverlay recipeWindow = overlayFor(screen);
            if (recipeWindow != null) stack = recipeWindow.lookupStack(stack, usage); // a cycling tag: the item that has recipes
            if (!stack.isEmpty()) {
                RecipeOverlay.focusNext(stack);
                openRecipes(screen, stack.getItem(), usage);
                event.setCanceled(true);
            } else if (recipe && screen instanceof AbstractContainerScreen<?> container && overlayFor(screen) == null
                    && treeFor(screen) == null && ClickAreas.click(container, lastMouseX, lastMouseY)) {
                event.setCanceled(true); // NEI: the recipe key over a machine's recipe area, as a click on it
            }
        }
    }

    /** The text a Ctrl + copy key puts on the clipboard for this stack, or null if the key is not a copy key. */
    private static String copyText(InputConstants.Key pressed, ItemStack stack) {
        if (stack.isEmpty()) return null;
        if (NEIKeys.is(NEIKeys.COPY_NAME, pressed)) {
            final String name = stack.getHoverName().getString();
            // shortcut: NEI also escapes search syntax by pattern mode; only quotes here, upgrade if pasted names misparse
            return name.contains(" ") ? '"' + name.replace("\"", "\\\"") + '"' : name;
        }
        if (NEIKeys.is(NEIKeys.COPY_ID, pressed)) {
            return codechicken.nei.item.FluidDisplay.idOf(stack);
        }
        if (NEIKeys.is(NEIKeys.COPY_TAGS, pressed)) {
            return BuiltInRegistries.ITEM.wrapAsHolder(stack.getItem()).tags().map(t -> t.location().toString()).sorted()
                    .collect(java.util.stream.Collectors.joining(","));
        }
        return null;
    }
}
