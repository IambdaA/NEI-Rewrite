package codechicken.nei.client;

import static codechicken.nei.client.NEIClientEvents.*;

import java.util.List;
import codechicken.nei.Lang;
import codechicken.nei.Bookmarks;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.NEIActions;
import codechicken.nei.NEIConfig;
import codechicken.nei.api.Hovered;
import codechicken.nei.item.ItemEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Mouse input on the container screen. A press, release or scroll goes to the open window first (tree, presets, recipes),
 * then to the search field, the quantity field, the subset bar, the bottom bar, the panels and, when none of them takes it,
 * the container itself (through {@link FastTransfer}). Also the rules for a stack on the cursor over a panel (it is
 * deleted or dropped) and the middle click drag, which hands the stack to {@link ItemDrag}.
 */
final class MouseInput {

    private MouseInput() {}

    /**
     * Set when NEI took a mouse press, so the matching release is not passed on either. Vanilla would otherwise see a
     * release without its press: over NEI's panels (outside the window) that counts as a click outside, which throws the
     * cursor stack into the world, the stack a cheat click just gave included.
     */
    private static boolean swallowRelease;

    public static void onMousePressed(ScreenEv event) {
        pressed(event);
        swallowRelease = event.isCanceled();
    }

    static void pressed(ScreenEv event) {
        final Screen screen = event.getScreen();
        if (!active(screen)) return;
        if (treeFor(screen) == null && presetsFor(screen) == null && SidebarMover.click(event)) { // a moved sidebar button of another mod
            event.setCanceled(true);
            return;
        }
        AutoFocus.cancel(); // NEI: any click ends autofocus

        final double mx = event.getMouseX();
        final double my = event.getMouseY();
        final int button = event.getButton();
        final var mouse = event.getMouseButtonEvent();

        final CraftingTreeOverlay treeWindow = treeFor(screen);
        if (treeWindow != null) {
            event.setCanceled(true); // nothing reaches the inventory behind the tree
            final RecipeOverlay recipeWindow = overlayFor(screen);
            if (recipeWindow == null) {
                treeWindow.mouseClicked(mx, my, button);
            } else if (recipeWindow.contains(mx, my)) {
                recipeWindow.mouseClicked(mx, my, button, recipeInput(event));
                if (recipeWindow.wantsClose()) overlay = null; // a recipe was picked for the tree
            } else {
                overlay = null; // click outside the recipe window closes it
            }
            return;
        }

        final ModalWindow modalWindow = presetsFor(screen);
        if (modalWindow != null) {
            event.setCanceled(true); // the presets window is modal
            modalWindow.click(mx, my, button, HotkeyHelp.isCtrlDown(), HotkeyHelp.isShiftDown());
            return;
        }

        if (ItemDrag.active()) { // as in NEI, while a stack is dragged every press is NEI's (see dragPressed)
            event.setCanceled(true);
            dragPressed(screen, mx, my, button);
            return;
        }

        if (searchBox != null) {
            if (PanelLayout.overSearch(mx, my)) {
                QUANTITY.blur();
                if (button == 0) InventorySearch.clicked(searchBox.isFocused());
                if (button == 1) {
                    searchBox.setValue(""); // right click clears, as in NEI
                } else {
                    searchBox.mouseClicked(mouse, false);
                }
                blurScreen(screen); // first: on 26.1.2 and 26.2 any text box that loses focus switches the game's IME input off
                searchBox.setFocused(true);
                event.setCanceled(true);
                return;
            }
            searchBox.setFocused(false);
        }

        if (quantityShown ? QUANTITY.click(mx, my, button, HotkeyHelp.isCtrlDown(), HotkeyHelp.isShiftDown())
                : blurQuantity()) {
            if (QUANTITY.focused()) {
                if (searchBox != null) searchBox.setFocused(false);
                blurScreen(screen);
            }
            event.setCanceled(true);
            return;
        }

        final RecipeOverlay open = overlayFor(screen);

        // The recipe window is modal over the container, but the side panels stay usable.
        if (open != null && open.contains(mx, my)) {
            open.mouseClicked(mx, my, button, recipeInput(event));
            if (open.wantsClose()) overlay = null; // the "+" put the recipe in the grid
            event.setCanceled(true);
            return;
        }

        final boolean shift = mouse.hasShiftDown();

        if (PanelLayout.subsetsShown((AbstractContainerScreen<?>) screen) && SubsetMenu.click(mx, my, button)) {
            event.setCanceled(true);
            return;
        }

        if (Toolbar.click(mx, my, button, (AbstractContainerScreen<?>) screen)) {
            event.setCanceled(true);
            return;
        }

        // NEI's delete mode: a click on a slot deletes instead of picking up (a slot under the recipe window is not shown)
        if (overlayFor(screen) == null && Deleting.modeOn(screen)) {
            final var slot = Frame.hovered(((AbstractContainerScreen<?>) screen));
            if (slot != null) {
                Deleting.modeClick((AbstractContainerScreen<?>) screen, slot, button);
                event.setCanceled(true);
                return;
            }
        }

        if (button == 0 && (PanelLayout.overWrench(mx, my, screen.height) || PanelLayout.overBook(mx, my, screen.height))) {
            event.setCanceled(true);
            if (PanelLayout.overBook(mx, my, screen.height)) toggleBookmarks();
            else if (HotkeyHelp.isCtrlDown()) NEIConfig.setCheatMode(NEIConfig.cheatMode() + 1); // NEI: Ctrl + click cycles the mode
            else {
                QUANTITY.blur();
                if (searchBox != null) searchBox.setFocused(false);
                overlay = null;
                setScreen(new SettingsScreen(screen)); // NEI's options screen replaces the inventory
            }
            return;
        }

        final codechicken.nei.api.BarButton barButton = button == 0 || button == 1 ? BarButtons.at(mx, my, screen.height) : null;
        if (barButton != null) {
            event.setCanceled(true);
            BarButtons.click(barButton, screen, button);
            return;
        }

        if (CRAFTABLES.contains(mx, my)) {
            event.setCanceled(true);
            if (button == 2) middleDrag(screen, CRAFTABLES.entryAt(mx, my), 0);
            else clickEntry(screen, CRAFTABLES.entryAt(mx, my), Hovered.Where.CRAFTABLES, button, shift, mx, my);
            return;
        }

        if (HISTORY.contains(mx, my)) {
            event.setCanceled(true);
            if (button == 2) middleDrag(screen, HISTORY.entryAt(mx, my), 0);
            else clickEntry(screen, HISTORY.entryAt(mx, my), Hovered.Where.HISTORY, button, shift, mx, my);
            return;
        }

        if (bookmarksVisible() && BOOKMARKS.contains(mx, my)) {
            event.setCanceled(true);
            if (BOOKMARKS.pressed(mx, my, button, shift)) return; // group strip: drag to group, click to change view
            if (BOOKMARKS.mouseClicked(mx, my, button)) return; // page buttons
            if (button == 0 && HotkeyHelp.isAltDown() && BOOKMARKS.altClicked(mx, my)) return;
            if (button == 2) { // a bookmark drags with its own amount
                final BookmarkGrid.Item item = BOOKMARKS.itemAt(mx, my);
                middleDrag(screen, BOOKMARKS.entryAt(mx, my), item == null ? 0 : item.amount);
                return;
            }
            clickEntry(screen, BOOKMARKS.entryAt(mx, my), Hovered.Where.BOOKMARKS, button, shift, mx, my);
            return;
        }

        if (ITEMS.contains(mx, my)) {
            event.setCanceled(true);
            if (button == 2) {
                middleDrag(screen, ITEMS.entryAt(mx, my), 0);
                return;
            }
            if (ITEMS.mouseClicked(mx, my, button)) return;
            if (button == 0 && HotkeyHelp.isAltDown() && ITEMS.altClicked(mx, my)) return;
            clickEntry(screen, ITEMS.entryAt(mx, my), Hovered.Where.ITEM_PANEL, button, shift, mx, my);
            return;
        }

        if (open != null) {
            // click outside everything: close the recipe window instead of poking the inventory behind it
            overlay = null;
            event.setCanceled(true);
            return;
        }

        // NEI's recipe transfer rects: a left click on a machine's recipe area (its arrow) shows that machine's recipes
        final var container = (AbstractContainerScreen<?>) screen;
        if (button == 0 && Frame.hovered(container) == null && ClickAreas.click(container, mx, my)) {
            event.setCanceled(true);
            return;
        }

        // NEI's Shift + click mass transfer and throw-all (stage 38); anything else goes on to vanilla
        if (shift && FastTransfer.shiftClick(container, mx, my, button)) {
            event.setCanceled(true);
            return;
        }
        FastTransfer.before(container.getMenu());
    }

    /**
     * Whether {@link #pressed} would take this click, without doing anything. It asks the same things in the same order,
     * so a change there belongs here too. Left out: Shift + click on a slot (FastTransfer), a click on the container.
     */
    static boolean takes(Screen screen, double mx, double my, int button) {
        if (!active(screen)) return false;
        if (treeFor(screen) != null || presetsFor(screen) != null || SidebarMover.over(screen, mx, my) || ItemDrag.active()) return true;
        if (overlayFor(screen) != null) return true; // a click beside the recipe window closes it
        if (PanelLayout.overSearch(mx, my) || quantityShown && QUANTITY.contains(mx, my)) return true;
        final var container = (AbstractContainerScreen<?>) screen;
        if (PanelLayout.subsetsShown(container) && SubsetMenu.contains(mx, my) || Toolbar.contains(mx, my, container)) return true;
        final boolean overSlot = Frame.hovered(container) != null;
        if (overSlot && Deleting.modeOn(screen)) return true;
        if (button == 0 && (PanelLayout.overWrench(mx, my, screen.height) || PanelLayout.overBook(mx, my, screen.height))) return true;
        if ((button == 0 || button == 1) && BarButtons.at(mx, my, screen.height) != null) return true;
        if (CRAFTABLES.contains(mx, my) || HISTORY.contains(mx, my) || bookmarksVisible() && BOOKMARKS.contains(mx, my)
                || ITEMS.contains(mx, my)) return true;
        return button == 0 && !overSlot && ClickAreas.at(container, mx, my) != null;
    }

    /**
     * Whether NEI draws something of its own over this point: a panel, a button, an open menu, the recipe window, or the
     * crafting tree and the other windows that take the whole screen. True everywhere while a stack is dragged. Unlike
     * {@link #takes} it leaves out what a click would do to the screen below: the delete mode, a machine's recipe area, and
     * closing the recipe window from beside it.
     */
    static boolean covers(Screen screen, double mx, double my) {
        if (!active(screen)) return false;
        if (treeFor(screen) != null || presetsFor(screen) != null || SidebarMover.over(screen, mx, my) || ItemDrag.active()) return true;
        final RecipeOverlay open = overlayFor(screen);
        if (open != null && open.contains(mx, my)) return true;
        if (PanelLayout.overSearch(mx, my) || quantityShown && QUANTITY.contains(mx, my)) return true;
        final var container = (AbstractContainerScreen<?>) screen;
        return PanelLayout.subsetsShown(container) && SubsetMenu.contains(mx, my) || Toolbar.contains(mx, my, container)
                || PanelLayout.overWrench(mx, my, screen.height) || PanelLayout.overBook(mx, my, screen.height)
                || BarButtons.at(mx, my, screen.height) != null
                || CRAFTABLES.contains(mx, my) || HISTORY.contains(mx, my) || bookmarksVisible() && BOOKMARKS.contains(mx, my)
                || ITEMS.contains(mx, my);
    }

    /** NEI's afterSlotClick: notes where the cursor stack was picked up (see FastTransfer). */
    public static void onMousePressedPost(ScreenEv event) {
        if (!active(event.getScreen())) return;
        final var container = (AbstractContainerScreen<?>) event.getScreen();
        final var slot = Frame.hovered(container);
        FastTransfer.after(container.getMenu(), slot == null ? -999 : container.getMenu().slots.indexOf(slot));
    }

    /**
     * Takes the keyboard away from a text box of the screen itself. One that never gives it up (the anvil's name field) stays
     * the screen's focus, or it would show a cursor and take no letters once NEI's field is left again.
     */
    private static void blurScreen(Screen screen) {
        if (screen.getFocused() instanceof net.minecraft.client.gui.components.EditBox box) {
            box.setFocused(false);
            if (box.isFocused()) return;
        }
        screen.setFocused(null);
    }

    private static boolean blurQuantity() {
        QUANTITY.blur();
        return false;
    }

    public static void onMouseReleased(ScreenEv event) {
        final boolean swallow = swallowRelease;
        swallowRelease = false;
        SubsetMenu.released();
        released(event);
        if (swallow && active(event.getScreen())) event.setCanceled(true);
    }

    /** The mouse event as a recipe's own input handler gets it. */
    private static codechicken.nei.recipe.RecipeView.Drawn.Input recipeInput(ScreenEv event) {
        final var mouse = event.getMouseButtonEvent();
        return new codechicken.nei.recipe.RecipeView.Drawn.Input(
                com.mojang.blaze3d.platform.InputConstants.Type.MOUSE.getOrCreate(mouse.button()), mouse.modifiers(), mouse);
    }

    static void released(ScreenEv event) {
        if (!active(event.getScreen())) return;
        final CraftingTreeOverlay treeWindow = treeFor(event.getScreen());
        if (treeWindow != null) {
            final RecipeOverlay recipeWindow = overlayFor(event.getScreen());
            if (recipeWindow != null) recipeWindow.mouseReleased(event.getMouseX(), event.getMouseY(), recipeInput(event));
            treeWindow.mouseReleased();
            event.setCanceled(true);
            return;
        }
        final ModalWindow modalOpen = presetsFor(event.getScreen());
        if (modalOpen != null) {
            modalOpen.released();
            event.setCanceled(true);
            return;
        }
        final RecipeOverlay recipeOpen = overlayFor(event.getScreen());
        if (recipeOpen != null && recipeOpen.mouseReleased(event.getMouseX(), event.getMouseY(), recipeInput(event))) {
            event.setCanceled(true); // the press was the recipe's own
            return;
        }
        if (BOOKMARKS.released(event.getMouseX(), event.getMouseY(), event.getButton(), HotkeyHelp.isAltDown())) {
            event.setCanceled(true);
            // a Shift + click on a bookmark that did not turn into a sorting drag is a click after all
            final ItemEntry deferred = BOOKMARKS.takeDeferredClick();
            if (deferred != null) clickEntry(event.getScreen(), deferred, Hovered.Where.BOOKMARKS, 0, true, event.getMouseX(), event.getMouseY());
        }
    }

    /** The wheel moved an item of a container slot, which is no scrolling of NEI's. */
    private static boolean slotWheel;

    public static void onMouseScrolled(ScreenEv event) {
        slotWheel = false;
        scrolled(event);
        if (event.isCanceled() && !slotWheel) ApiHooks.did(codechicken.nei.api.PanelAction.SCROLL);
        // the wheel must not reach the slots the recipe window hides
        if (active(event.getScreen()) && overlayFor(event.getScreen()) != null) event.setCanceled(true);
    }

    private static void scrolled(ScreenEv event) {
        final Screen screen = event.getScreen();
        if (!active(screen)) return;
        AutoFocus.cancel();

        final double mx = event.getMouseX();
        final double my = event.getMouseY();
        final double dy = event.getScrollDeltaY();

        final CraftingTreeOverlay treeWindow = treeFor(screen);
        if (treeWindow != null) {
            event.setCanceled(true);
            final RecipeOverlay recipeWindow = overlayFor(screen);
            if (recipeWindow != null && recipeWindow.contains(mx, my)) {
                recipeWindow.scrolled(mx, my, dy);
            } else {
                treeWindow.scrolled(mx, my, dy, HotkeyHelp.isCtrlDown(), HotkeyHelp.isShiftDown(),
                        HotkeyHelp.isAltDown());
            }
            return;
        }

        final ModalWindow modalWindow = presetsFor(screen);
        if (modalWindow != null) {
            event.setCanceled(true);
            modalWindow.scrolled(mx, my, dy);
            return;
        }

        final RecipeOverlay open = overlayFor(screen);
        if (open != null && open.contains(mx, my)) {
            open.scrolled(mx, my, dy);
            event.setCanceled(true);
            return;
        }

        if (SubsetMenu.scrolled(mx, my, dy)) {
            event.setCanceled(true);
            return;
        }

        if (quantityShown && QUANTITY.scrolled(mx, my, dy, HotkeyHelp.isCtrlDown(), HotkeyHelp.isShiftDown())) {
            event.setCanceled(true);
            return;
        }

        // As in NEI, the wheel over a slot of the container moves one item (see FastTransfer); the panels come first
        if (!ITEMS.contains(mx, my) && !HISTORY.contains(mx, my) && !CRAFTABLES.contains(mx, my)
                && !(bookmarksVisible() && BOOKMARKS.contains(mx, my)) && open == null
                && FastTransfer.wheel((AbstractContainerScreen<?>) screen, dy)) {
            slotWheel = true;
            event.setCanceled(true);
            return;
        }

        // bookmarks: wheel over the page buttons switches page, Ctrl + wheel changes an amount, else turns the grid page
        if (bookmarksVisible() && BOOKMARKS.scrolled(mx, my, dy, HotkeyHelp.isCtrlDown())) {
            event.setCanceled(true);
            return;
        }
        if (ITEMS.contains(mx, my)) {
            ITEMS.changePage(dy > 0 ? -1 : 1);
            event.setCanceled(true);
        }
    }

    /**
     * Left / right click on a panel item. As in NEI ({@code PanelWidget#mouseUp}): while cheating, a plain click gives
     * the item and Shift + click opens recipes / uses; otherwise (cheats off, or the recipe window is open) a click
     * opens recipes (left) / uses (right). Mods are asked first ({@code API.addItemClick}).
     */
    private static void clickEntry(Screen screen, ItemEntry entry, Hovered.Where where, int button, boolean shift, double mx, double my) {
        if (button != 0 && button != 1) return;
        if (heldClick(screen, button, mx, my)) return;
        if (entry == null) return;
        if (ApiBridge.itemClicked(screen, entry.stack, where, button)) return;
        if (!shift && overlayFor(screen) == null && NEIConfig.CHEAT_ENABLED.getAsBoolean()
                && !codechicken.nei.item.IngredientCarrier.is(entry.stack)
                && !(codechicken.nei.item.FluidDisplay.is(entry.stack) && NEIActions.bucketOf(entry.stack).isEmpty())) {
            // NEI: a left click gives the quantity field's amount (a full stack when it is empty), a right click gives one
            NEIActions.give(entry, button == 1 ? 1 : QuantityBar.multiplier(entry.stack.getMaxStackSize()), screen);
        } else {
            RecipeOverlay.focusNext(entry.stack);
            openRecipes(screen, entry.stack.getItem(), button == 1);
        }
    }

    /**
     * NEI's middle click on a panel item ({@code PanelWidget#handleClick}, button 2): starts dragging it. The amount is one
     * stack's worth of the quantity field (NEI's {@code prepareStackWithQuantity(stack, 0)}), or the bookmark's own amount.
     */
    private static void middleDrag(Screen screen, ItemEntry entry, int amount) {
        if (entry == null || entry.stack.isEmpty()) return;
        final int count = amount > 0 ? amount : Math.max(1, QuantityBar.multiplier(entry.stack.getMaxStackSize()));
        ItemDrag.start(screen, entry.stack.copyWithCount(count));
        if (ItemDrag.active()) ApiHooks.did(codechicken.nei.api.ItemAction.Type.COPY, ItemDrag.dragged());
    }

    /**
     * NEI's {@code handleClickExt} and {@code handleDraggedClick} while a stack is dragged, in NEI's order: the bookmark panel
     * takes it as a bookmark and the drag ends; a ghost target of another mod (JEI's), then the search field, then a container
     * slot take it and the drag goes on. A press on the container's window that hits nothing does nothing; a press outside the
     * window ends the drag.
     */
    private static void dragPressed(Screen screen, double mx, double my, int button) {
        final ItemStack held = ItemDrag.dragged();
        if (bookmarksVisible() && BOOKMARKS.contains(mx, my)) {
            final String heldId = codechicken.nei.item.FluidDisplay.idOf(held);
            if (Bookmarks.add(heldId, held.getCount())) Bookmarks.setData(heldId, BookmarkStacks.encode(held));
            ItemDrag.end();
            return;
        }
        final RecipeOverlay open = overlayFor(screen);
        if (open != null && open.contains(mx, my)) return;
        if (open == null && GhostTargets.drop(screen, mx, my, held)) {
            if (screen instanceof AbstractContainerScreen<?> c && c.getMenu().slots.isEmpty()) ItemDrag.end();
            return;
        }
        if (PanelLayout.overSearch(mx, my)) {
            searchBox.setValue(codechicken.nei.search.SearchParser.escapedText(held.getHoverName().getString()));
            return;
        }
        if (open == null && screen instanceof AbstractContainerScreen<?> container && inWindow(container, mx, my)) {
            if (container.getMenu().slots.isEmpty()) {
                ItemDrag.end();
                return;
            }
            final var slot = Frame.hovered(container);
            if (slot != null && !ItemDrag.dropInto(container, slot, button)) ItemDrag.end();
            return;
        }
        ItemDrag.end(); // outside the container's window
    }

    private static boolean inWindow(AbstractContainerScreen<?> container, double mx, double my) {
        return mx >= container.leftPos && mx < container.leftPos + container.imageWidth
                && my >= container.topPos && my < container.topPos + container.imageHeight;
    }

    /**
     * NEI's {@code HeldItemHandler#contains}: a stack on the cursor over the bookmarks or the item panels, while no bookmarks
     * are being edited and no autocrafting runs.
     */
    private static boolean heldOverPanel(Screen screen, double mx, double my) {
        if (!(screen instanceof AbstractContainerScreen<?> container) || container.getMenu().getCarried().isEmpty()) return false;
        if (BOOKMARKS.inEditingState() || AutoCraft.running()) return false;
        return ITEMS.contains(mx, my) || HISTORY.contains(mx, my) || CRAFTABLES.contains(mx, my)
                || bookmarksVisible() && BOOKMARKS.contains(mx, my);
    }

    /**
     * NEI's rule for a click with a held stack: delete it when the delete and item actions are allowed or the player is in
     * creative mode, else drop it. Deleting also needs a way to do it here: the creative inventory, or NEI on the server.
     */
    private static boolean heldDeletes(Screen screen) {
        final boolean creativeScreen = screen instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
        final var player = Minecraft.getInstance().player;
        final boolean allowed = NEIConfig.canPerform("delete") && NEIConfig.canPerform("item") || player != null && player.isCreative();
        return allowed && (creativeScreen || Deleting.server());
    }

    /** NEI's {@code HeldItemHandler#handleTooltip}: over a panel the held stack's tooltip is "Delete Item", or nothing at all. */
    static void requestHeldHint(Screen screen, int mx, int my) {
        if (!heldOverPanel(screen, mx, my)) return;
        ItemTooltip.requestPlain(heldDeletes(screen)
                ? List.of(Lang.of("nei.panel.delete_item").withStyle(net.minecraft.ChatFormatting.RED))
                : List.of());
    }

    /**
     * NEI's {@code PanelWidget.handleDraggedClick}: a click on a panel while holding a stack never picks anything. When
     * NEI may delete (Cheat Mode, or Utility Mode with Delete) a left click deletes the held stack and a right click one
     * item of it; otherwise the stack is dropped as vanilla drops it outside the window (left all, right one).
     */
    private static boolean heldClick(Screen screen, int button, double mx, double my) {
        if (!heldOverPanel(screen, mx, my)) return false;
        final var container = (AbstractContainerScreen<?>) screen;
        final ItemStack held = container.getMenu().getCarried();
        final boolean creative = screen instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
        if (heldDeletes(screen)) {
            if (button == 1) Deleting.decreaseHeld(container);
            else Deleting.deleteHeld(container);
            Deleting.tell();
        } else if (creative) {
            final var player = Minecraft.getInstance().player; // as the creative screen drops a stack clicked outside
            final ItemStack drop = button == 1 ? held.split(1) : held.copyAndClear();
            if (held.isEmpty()) container.getMenu().setCarried(ItemStack.EMPTY);
            player.drop(drop, true, net.minecraft.util.Prediction.PREDICTED);
            Minecraft.getInstance().gameMode.handleCreativeModeItemDrop(drop);
        } else {
            FastTransfer.click(container.getMenu(), -999, button);
        }
        return true;
    }
}
