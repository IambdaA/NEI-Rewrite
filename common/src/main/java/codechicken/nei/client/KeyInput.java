package codechicken.nei.client;

import static codechicken.nei.client.NEIClientEvents.*;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/**
 * Key input on the container screen: the keys that the open windows, the search field, the quantity field and the
 * autofocus take first, then the hide key and the drop key. The keys that remain go to {@link KeyHotkeys}. Also the
 * key release and the typed characters.
 */
final class KeyInput {

    private KeyInput() {}

    public static void onKeyPressed(ScreenEv event) {
        pressed(event);
        // The recipe window stands in for the inventory: a key nothing took must not reach its hidden slots (Q, number
        // keys). As on NEI's recipe screen, Escape and the inventory key go back to the inventory.
        final Screen screen = event.getScreen();
        if (event.isCanceled() || !activeScreen(screen) || overlayFor(screen) == null) return;
        final InputConstants.Key key = event.getKeyEvent().asKey();
        if (event.getKeyEvent().key() == GLFW_KEY_ESCAPE || NEIKeys.is(Minecraft.getInstance().options.keyInventory, key)) {
            overlay = null;
        }
        event.setCanceled(true);
    }

    private static void pressed(ScreenEv event) {
        final Screen screen = event.getScreen();
        if (!activeScreen(screen)) return;

        final var key = event.getKeyEvent();
        HotkeyHelp.track(key.key(), true);
        if (key.key() == GLFW_KEY_ESCAPE) ItemDrag.end(); // as in NEI: Escape ends a drag (the key still does its own job)
        skipChar = false; // the character of the key that focused the search arrives before the next key press

        final InputConstants.Key pressed = key.asKey();

        if (hidden) {
            if (NEIKeys.is(NEIKeys.HIDE, pressed) && !(screen.getFocused() instanceof EditBox)) {
                hidden = false;
                event.setCanceled(true);
            }
            return;
        }
        final CraftingTreeOverlay treeWindow = treeFor(screen);

        final ModalWindow modalWindow = presetsFor(screen);
        if (modalWindow != null) {
            event.setCanceled(true);
            if (key.key() == GLFW_KEY_ESCAPE) modalWindow.escape();
            else if (NEIKeys.is(NEIKeys.PREV_SEARCH, pressed) && modalWindow.historyKey(true)) return;
            else if (NEIKeys.is(NEIKeys.NEXT_SEARCH, pressed) && modalWindow.historyKey(false)) return;
            else if (modalWindow.typingBox() != null) modalWindow.typingBox().keyPressed(key.key(), key.scan(), key.modifiers());
            return;
        }

        // typing in the recipe window's search field
        final RecipeOverlay typing = overlayFor(screen);
        if (typing != null && typing.searchFocused()) {
            event.setCanceled(true);
            if (key.key() == GLFW_KEY_ESCAPE) typing.blurSearch();
            else if (NEIKeys.is(NEIKeys.PREV_SEARCH, pressed)) typing.walkHistory(true);
            else if (NEIKeys.is(NEIKeys.NEXT_SEARCH, pressed)) typing.walkHistory(false);
            else typing.searchBox().keyPressed(key.key(), key.scan(), key.modifiers());
            return;
        }

        if (treeWindow != null) {
            event.setCanceled(true); // the inventory behind the tree gets no keys (Q, number keys, E ...)
            // As in NEI, Escape and the inventory key leave the tree (or first the recipe window opened from it)
            // (while the tree's search field has focus the inventory key is just a letter)
            if (key.key() == GLFW_KEY_ESCAPE || !treeWindow.searchFocused()
                    && NEIKeys.is(Minecraft.getInstance().options.keyInventory, pressed)) {
                if (overlayFor(screen) != null) overlay = null;
                else if (key.key() == GLFW_KEY_ESCAPE && treeWindow.closePopup()) return;
                else tree = null;
                return;
            }
            if (treeWindow.searchFocused()) {
                if (key.key() == GLFW.GLFW_KEY_ENTER || key.key() == GLFW.GLFW_KEY_KP_ENTER) treeWindow.searchNext(!HotkeyHelp.isShiftDown()); // Enter, keypad Enter
                else treeWindow.searchBox().keyPressed(key.key(), key.scan(), key.modifiers());
                return;
            }
        } else {
            if (AutoFocus.active()) {
                if (overlayFor(screen) != null || screen.getFocused() instanceof EditBox box && box.isFocused()) {
                    AutoFocus.cancel();
                } else if (searchBox != null && PanelLayout.searchVisible && AutoFocus.onKey(key.key(), HotkeyHelp.isCtrlDown(), HotkeyHelp.isAltDown(),
                        NEIKeys.is(Minecraft.getInstance().options.keyInventory, pressed)) == AutoFocus.Key.TYPE) {
                    // NEI's autofocus: the first typing key goes to the search field, not to the inventory (E, number keys)
                    searchBox.setFocused(true);
                    event.setCanceled(true);
                    return;
                }
            }
            if (QUANTITY.focused()) {
                if (key.key() == GLFW_KEY_ESCAPE) {
                    QUANTITY.blur();
                    return; // let Escape close the screen
                }
                QUANTITY.key(key.key());
                event.setCanceled(true); // typing must not reach the inventory (E closes it, number keys move items)
                return;
            }

            if (searchBox != null && searchBox.isFocused()) {
                if (key.key() == GLFW_KEY_ESCAPE) {
                    searchBox.setFocused(false);
                    return; // let Escape close the screen
                }
                // As in NEI: Up / Down walk the search history
                final boolean older = NEIKeys.is(NEIKeys.PREV_SEARCH, pressed);
                if (older || NEIKeys.is(NEIKeys.NEXT_SEARCH, pressed)) {
                    final String text = searchBox.getValue();
                    (older ? SEARCH_HISTORY.previous(text) : SEARCH_HISTORY.next(text)).ifPresent(searchBox::setValue);
                    event.setCanceled(true);
                    return;
                }
                searchBox.keyPressed(key.key(), key.scan(), key.modifiers());
                event.setCanceled(true); // otherwise the inventory key would close the screen while typing
                return;
            }

            // Any other text box (e.g. the creative inventory's own search) keeps its keys.
            if (overlayFor(screen) == null && screen.getFocused() instanceof EditBox) return;
        }

        // a recipe's own input handler (JEI's addInputHandler) gets the keys pressed over it before NEI, except the two that
        // close the window: GregTech's recipes are screens of their own (LDLib) and close the player's inventory on them
        final RecipeOverlay recipes = overlayFor(screen);
        if (recipes != null && key.key() != GLFW_KEY_ESCAPE && !NEIKeys.is(Minecraft.getInstance().options.keyInventory, pressed)
                && recipes.recipeKey(lastMouseX, lastMouseY,
                new codechicken.nei.recipe.RecipeView.Drawn.Input(pressed, key.modifiers(), null))) {
            event.setCanceled(true);
            return;
        }

        // NEI's gui.search: the key (without modifiers; Shift + F is the favorite key) focuses the search field
        if (treeWindow == null && searchBox != null && PanelLayout.searchVisible && active(screen) && !HotkeyHelp.isShiftDown()
                && !HotkeyHelp.isCtrlDown() && NEIKeys.is(NEIKeys.FOCUS_SEARCH, pressed)) {
            searchBox.setFocused(true);
            skipChar = true; // the "f" that follows must not be typed into the field
            event.setCanceled(true);
            return;
        }

        // NEI's Shift + drop key over a slot: throw every stack of that kind in the zone (see FastTransfer)
        if (treeWindow == null && overlayFor(screen) == null && HotkeyHelp.isShiftDown()
                && NEIKeys.is(Minecraft.getInstance().options.keyDrop, pressed)
                && FastTransfer.shiftDrop((AbstractContainerScreen<?>) screen)) {
            event.setCanceled(true);
            return;
        }

        KeyHotkeys.handle(event, screen, key, pressed, treeWindow);
    }

    /** Whether the next key would be typed into one of NEI's text fields. In the order {@link #onCharTyped} asks them. */
    static boolean typing(Screen screen) {
        if (!active(screen)) return false;
        final ModalWindow modalWindow = presetsFor(screen);
        if (modalWindow != null) return modalWindow.typingBox() != null;
        final RecipeOverlay recipes = overlayFor(screen);
        if (recipes != null && recipes.searchFocused()) return true;
        final CraftingTreeOverlay treeWindow = treeFor(screen);
        if (treeWindow != null) return treeWindow.searchFocused();
        if (QUANTITY.focused()) return true;
        if (searchBox == null) return false;
        return searchBox.isFocused() || PanelLayout.searchVisible && AutoFocus.active() && recipes == null
                && !(screen.getFocused() instanceof EditBox box && box.isFocused());
    }

    public static void onKeyReleased(ScreenEv event) {
        if (!activeScreen(event.getScreen())) return;
        HotkeyHelp.track(event.getKeyEvent().key(), false);
        ItemZoom.released(event.getKeyEvent().asKey());
    }

    public static void onCharTyped(ScreenEv event) {
        typed(event);
        // nor is anything typed into a text box of the inventory the recipe window hides
        if (!event.isCanceled() && active(event.getScreen()) && overlayFor(event.getScreen()) != null) event.setCanceled(true);
    }

    private static void typed(ScreenEv event) {
        if (!active(event.getScreen())) return;
        if (skipChar) {
            skipChar = false;
            event.setCanceled(true);
            return;
        }
        final ModalWindow presetsTyping = presetsFor(event.getScreen());
        if (presetsTyping != null) {
            if (presetsTyping.typingBox() != null) presetsTyping.typingBox().charTyped(event.getCodePoint(), event.getModifiers());
            event.setCanceled(true);
            return;
        }
        final RecipeOverlay typing = overlayFor(event.getScreen());
        if (typing != null && typing.searchFocused()) {
            typing.searchBox().charTyped(event.getCodePoint(), event.getModifiers());
            event.setCanceled(true);
            return;
        }
        final CraftingTreeOverlay treeTyping = treeFor(event.getScreen());
        if (treeTyping != null) {
            if (treeTyping.searchFocused()) treeTyping.searchBox().charTyped(event.getCodePoint(), event.getModifiers());
            event.setCanceled(true); // typing goes nowhere else while the tree is open
            return;
        }
        if (QUANTITY.focused()) {
            final int codepoint = event.getCodePoint();
            if (codepoint < 0x10000) QUANTITY.typed((char) codepoint);
            event.setCanceled(true);
            return;
        }
        if (searchBox == null || !searchBox.isFocused()) return;

        searchBox.charTyped(event.getCodePoint(), event.getModifiers());
        event.setCanceled(true);
    }
}
