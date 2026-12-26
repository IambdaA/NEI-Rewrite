package codechicken.nei.client;

import static codechicken.nei.client.NEIClientEvents.*;

import java.util.List;
import codechicken.nei.Lang;
import codechicken.nei.Bookmarks;
import codechicken.nei.ItemList;
import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Draws NEI on the container screen. The panels and the bottom bar are drawn in the background pass, before the screen's
 * slots and tooltips; the rest of the frame in the render pass. The tree and presets windows cover the screen while open.
 * Also the start of each frame (layout, search history, tooltips) and the Alt help box over the container's slots.
 * Input is in {@link MouseInput} and {@link KeyInput}.
 */
public final class PanelRender {

    private PanelRender() {}

    /** Set when this frame's panels were already drawn by {@link #onBackground}. */
    private static boolean panelsDrawn;
    private static final java.util.Set<Class<?>> LOGGED_SCREENS = new java.util.HashSet<>();

    /**
     * The recipe window and the tree window stand in for the inventory, as NEI's own screens do: the container is not drawn
     * (nor its slot tooltips) while one is open.
     */
    public static void onRenderPre(ScreenEv event) {
        // Cancelling Render.Pre skips drawing the screen itself.
        final Screen screen = event.getScreen();
        if (active(screen) && (treeFor(screen) != null || overlayFor(screen) != null || presetsFor(screen) instanceof PresetsWindow)) {
            event.setCanceled(true);
        }
    }

    /** Once per frame before anything is drawn: lays the panels out and starts the frame's tooltip request. */
    private static void frameStart(Screen screen, int mx, int my) {
        ItemDrag.endUnless(screen); // a drag ends with the screen it was started on
        ItemPanel.updateScale(); // NEI's Item Panel Scale, before the panels are laid out
        PanelLayout.layout((AbstractContainerScreen<?>) screen);
        if (LOGGED_SCREENS.add(screen.getClass())) {
            final var c = (AbstractContainerScreen<?>) screen;
            NotEnoughItems.LOGGER.info("NEI panel on {}: gui {}x{} at {},{} of {}x{}, panel {}..{}, {} items listed, hidden={}", screen.getClass().getName(),
                    Frame.width(c), Frame.height(c), Frame.left(c), Frame.top(c), screen.width, screen.height, panelLeft, panelRight,
                    ItemList.getFiltered().size(), hidden);
        }
        // NEI remembers the search text whenever the box gains or loses focus
        if (searchBox != null && searchBox.isFocused() != searchWasFocused) {
            searchWasFocused = searchBox.isFocused();
            SEARCH_HISTORY.add(searchBox.getValue());
        }
        lastMouseX = mx;
        lastMouseY = my;
        AutoFocus.frame(mx, my);
        ItemTooltip.begin();
        NEIConfig.flush();
    }

    /**
     * The first half of a frame: it runs right after the screen's dimmed background and before the screen draws its slots,
     * its tooltips, the potion effect boxes and the item on the cursor (NeoForge {@code ContainerScreenEvent.Render.Background};
     * a mixin on Fabric; JEI draws its panels at the same point). The item panels, history, craftables and bookmarks are
     * drawn here so that all of that ends up over them, as in NEI, where item tooltips are drawn last. While a window
     * covers the screen (recipes, crafting tree, presets) the whole frame is drawn by {@link #onRender} instead.
     */
    public static void onBackground(ScreenEv event) {
        panelsDrawn = false;
        final Screen screen = event.getScreen();
        if (!active(screen) || treeFor(screen) != null || presetsFor(screen) != null || overlayFor(screen) != null) return;

        final int mx = (int) event.getMouseX();
        final int my = (int) event.getMouseY();
        frameStart(screen, mx, my);
        ChainHighlight.draw(event.getGuiGraphics(), screen);
        drawPanels(event.getGuiGraphics(), mx, my, screen);
        drawControls(event.getGuiGraphics(), mx, my, event.getPartialTick(), screen);
        zoom(event.getGuiGraphics(), mx, my, screen); // the free area beside the window: the screen's tooltips draw over it
        panelsDrawn = true;
    }

    /** The utility buttons, the bar's buttons, the subsets button (its open menu is drawn last) and the search field. */
    private static void drawControls(net.minecraft.client.gui.GuiGraphics graphics, int mx, int my, float partialTick, Screen screen) {
        Toolbar.render(graphics, mx, my, (AbstractContainerScreen<?>) screen);
        drawBar(graphics, mx, my, screen.height);
        BarButtons.render(graphics, mx, my, screen);
        if (!PanelLayout.subsetsShown((AbstractContainerScreen<?>) screen)) SubsetMenu.close();
        else if (!SubsetMenu.isOpen()) drawSubsets(graphics, mx, my, screen);
        if (!PanelLayout.searchVisible) return; // a tall window: no room for the centred field
        // NEI's SearchField.getTextColour: red while the search leaves the item list empty
        final boolean none = ItemList.getFiltered().isEmpty() && (!searchBox.getValue().isEmpty() || !NEIConfig.SEARCH_HIDE_UNTIL.getAsBoolean());
        searchBox.setTextColor(searchBox.isFocused() ? none ? 0xFFCC3300 : 0xFFE0E0E0 : none ? 0xFF993300 : 0xFF909090);
        searchBox.render(graphics, mx, my, partialTick);
        fieldBorder(graphics, searchBox);
        InventorySearch.drawFrame(graphics, searchBox.getX() + 1 - FIELD_EDGE, searchBox.getY() + 1 - FIELD_EDGE,
                searchBox.getWidth() - 2 + 2 * FIELD_EDGE, searchBox.getHeight() - 2 + 2 * FIELD_EDGE);
    }

    /** How far outside its bounds a text field's border is: 1.20.1 draws it around the field, later versions inside. */
    private static final int FIELD_EDGE = PanelLayout.SEARCH_INSET - 1;

    /** NEI's text fields keep their grey border while focused, where the game's turns white. */
    static void fieldBorder(net.minecraft.client.gui.GuiGraphics g, net.minecraft.client.gui.components.EditBox box) {
        final int x = box.getX() - FIELD_EDGE;
        final int y = box.getY() - FIELD_EDGE;
        final int w = box.getWidth() + 2 * FIELD_EDGE;
        final int h = box.getHeight() + 2 * FIELD_EDGE;
        g.fill(x, y, x + w, y + 1, 0xFFA0A0A0);
        g.fill(x, y + h - 1, x + w, y + h, 0xFFA0A0A0);
        g.fill(x, y + 1, x + 1, y + h - 1, 0xFFA0A0A0);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, 0xFFA0A0A0);
    }

    private static void drawSubsets(net.minecraft.client.gui.GuiGraphics graphics, int mx, int my, Screen screen) {
        SubsetMenu.render(graphics, mx, my, screen.width, screen.height, !PanelLayout.subsetsAtSearch((AbstractContainerScreen<?>) screen),
                searchX, searchY, BAR);
    }

    private static void zoom(net.minecraft.client.gui.GuiGraphics graphics, int mx, int my, Screen screen) {
        final var container = (AbstractContainerScreen<?>) screen;
        if (ApiHooks.zoomOff(screen)) {
            ItemZoom.none();
            return;
        }
        ItemZoom.update(container, NEIConfig.ZOOM_NEI_ONLY.getAsBoolean() ? PanelLayout.panelStackAt(mx, my) : PanelLayout.hoveredStack(screen), mx,
                bookmarksVisible() && BOOKMARKS.isVisible() ? Bookmarks.grid().size() : 0,
                ITEMS.isVisible() ? ItemList.getFiltered().size() : 0);
        ItemZoom.render(graphics, container);
    }

    private static void drawPanels(net.minecraft.client.gui.GuiGraphics graphics, int mx, int my, Screen screen) {
        ITEMS.render(graphics, mx, my, screen.width, screen.height);
        if (quantityShown) QUANTITY.render(graphics, mx, my);
        if (!Craftables.items().isEmpty() && CRAFTABLES.isVisible()) {
            final int color = NEIConfig.color(NEIConfig.CRAFTABLES_COLOR);
            Gfx.batched(graphics, () -> {
                for (int dx = panelLeft; dx < panelRight; dx += 3) {
                    Gfx.fill(graphics, dx, craftablesTop, Math.min(dx + 2, panelRight), craftablesTop + 1, color);
                }
            });
            CRAFTABLES.render(graphics, mx, my, screen.width, screen.height);
        }
        if (!HISTORY_LIST.isEmpty() && HISTORY.isVisible() && NEIConfig.HISTORY_ENABLED.getAsBoolean()) {
            // NEI draws a dashed line (nei:textures/dash.png, colour inventory.history.color) above the history grid
            final int historyColor = NEIConfig.color(NEIConfig.HISTORY_COLOR);
            Gfx.batched(graphics, () -> {
                for (int dx = panelLeft; dx < panelRight; dx += 3) {
                    Gfx.fill(graphics, dx, historyTop, Math.min(dx + 2, panelRight), historyTop + 1, historyColor);
                }
            });
            HISTORY.render(graphics, mx, my, screen.width, screen.height);
        }
        if (bookmarksVisible()) BOOKMARKS.render(graphics, mx, my);
    }

    /** NEI's wrench and book buttons (icons from its sprite sheet). */
    private static void drawBar(net.minecraft.client.gui.GuiGraphics g, int mx, int my, int sh) {
        final int y = sh - BAR - 2;
        final boolean wrench = PanelLayout.overWrench(mx, my, sh);
        final boolean book = PanelLayout.overBook(mx, my, sh);
        Gfx.batched(g, () -> {
            Draw.button(g, 2, y, BAR, BAR, wrench);
            Draw.button(g, 2 + BAR + 2, y, BAR, BAR, book);
        });
        Tex.blit(g, Tex.SPRITES, 256, 256, 4, y + 2, 32 + 16 * NEIConfig.cheatMode(), 0, 16, 16); // white, gold, red wrench
        Tex.blit(g, Tex.SPRITES, 256, 256, 2 + BAR + 4, y + 2, bookmarksVisible() ? 16 : 0, 0, 16, 16);

        if (wrench) {
            // NEI's LayoutManager.options tooltip: the mode in its colour (none, gold, red) and how to change it
            final int mode = NEIConfig.cheatMode();
            final int color = mode == 1 ? 0xFFAA00 : mode == 2 ? 0xFF5555 : 0xFFFFFF;
            ItemTooltip.requestPlain(List.of(Lang.of("nei.panel.config"),
                    Lang.of(NEIConfig.MODE_NAMES[mode]).withStyle(st -> st.withColor(color)),
                    Lang.of("nei.panel.cycle_mode")
                            .withStyle(st -> st.withColor(color))));
        } else if (book) {
            ItemTooltip.requestPlain(List.of(Lang.of("nei.panel.toggle_bookmarks")));
        }
    }

    /**
     * The stack the Alt help box is drawn for over the container's own slots, or empty. The box replaces vanilla's tooltip
     * for that slot (NEI shows one tooltip: the name, the hotkeys, then the item's other lines).
     */
    private static ItemStack slotHelpStack(Screen screen) {
        if (!HotkeyHelp.helpDown() || !active(screen) || !(screen instanceof AbstractContainerScreen<?> container)) {
            return ItemStack.EMPTY;
        }
        if (treeFor(screen) != null || presetsFor(screen) != null || overlayFor(screen) != null) return ItemStack.EMPTY;
        if (!container.getMenu().getCarried().isEmpty() || ITEMS.entryAt(lastMouseX, lastMouseY) != null) return ItemStack.EMPTY;
        final var slot = Frame.hovered(container);
        return slot == null ? ItemStack.EMPTY : slot.getItem();
    }

    /** True while the Alt help box stands in for vanilla's slot tooltip, which the loader glue then drops. */
    public static boolean suppressVanillaTooltip() {
        if (ItemTooltip.drawingPage()) return false; // a recipe page's own tooltip, drawn by its category
        final Screen screen = Minecraft.getInstance().screen;
        // a window over the screen (recipes, crafting tree, presets) hides the slots under it, and their tooltips too
        return active(screen) && (overlayFor(screen) != null || treeFor(screen) != null || presetsFor(screen) != null
                || !slotHelpStack(screen).isEmpty());
    }

    /**
     * Draws NEI's open overlay window (recipe window, crafting tree, or modal/presets window) behind another mod's popup
     * screen, at mouse (-1, -1) so nothing hovers or shows tooltips. Returns false when no NEI overlay is open on {@code behind}.
     */
    public static boolean renderBehindOverlay(Screen behind, net.minecraft.client.gui.GuiGraphics graphics, float partialTick) {
        if (behind == null || !active(behind)) return false;
        final RecipeOverlay open = overlayFor(behind);
        final CraftingTreeOverlay treeWindow = treeFor(behind);
        final ModalWindow modalWindow = presetsFor(behind);
        if (open == null && treeWindow == null && modalWindow == null) return false;

        Gfx.layer(graphics);
        if (treeWindow != null) {
            treeWindow.render(graphics, -1, -1, behind.width, behind.height, false);
            if (open != null) {
                Gfx.fill(graphics, 0, 0, behind.width, behind.height, 0x90000000);
                Gfx.layer(graphics);
                open.render(graphics, -1, -1, behind.width, behind.height);
            }
            return true;
        }
        if (modalWindow != null) {
            if (modalWindow instanceof PresetsWindow) {
                Gfx.fillGradient(graphics, 0, 0, behind.width, behind.height, 0xC0101010, 0xD0101010);
            }
            modalWindow.render(graphics, -1, -1, behind.width, behind.height);
            return true;
        }
        Gfx.fillGradient(graphics, 0, 0, behind.width, behind.height, 0xC0101010, 0xD0101010);
        SidebarMover.draw(behind, graphics, -1, -1, partialTick);
        drawPanels(graphics, -1, -1, behind);
        drawControls(graphics, -1, -1, partialTick, behind);
        if (SubsetMenu.isOpen()) drawSubsets(graphics, -1, -1, behind);
        Gfx.layer(graphics);
        open.render(graphics, -1, -1, behind.width, behind.height);
        return true;
    }

    public static void onRender(ScreenEv event) {
        final Screen screen = event.getScreen();
        if (!active(screen)) return;

        final boolean early = panelsDrawn; // the panels are already under what the screen drew
        panelsDrawn = false;

        final var graphics = event.getGuiGraphics();
        Gfx.layer(graphics); // everything below is drawn over the container and its items
        final int mx = (int) event.getMouseX();
        final int my = (int) event.getMouseY();
        if (!early) frameStart(screen, mx, my);

        final RecipeOverlay open = overlayFor(screen);
        final CraftingTreeOverlay treeWindow = treeFor(screen);

        if (treeWindow != null) {
            ItemZoom.reset();
            // the tree window replaces the panels; a recipe window opened from it goes on top
            treeWindow.render(graphics, mx, my, screen.width, screen.height, open != null && open.contains(mx, my));
            if (open != null) {
                Gfx.fill(graphics, 0, 0, screen.width, screen.height, 0x90000000);
                Gfx.layer(graphics);
                open.render(graphics, mx, my, screen.width, screen.height);
            }
            ItemDrag.render(graphics, mx, my);
            ItemTooltip.flush(graphics, mx, my, screen.width, screen.height);
            return;
        }

        final ModalWindow modalWindow = presetsFor(screen);
        if (modalWindow != null) {
            ItemZoom.reset();
            if (modalWindow instanceof PresetsWindow) { // the inventory was not drawn: dim the world behind, as vanilla does
                Gfx.fillGradient(graphics, 0, 0, screen.width, screen.height, 0xC0101010, 0xD0101010);
            }
            modalWindow.render(graphics, mx, my, screen.width, screen.height);
            ItemDrag.render(graphics, mx, my);
            ItemTooltip.flush(graphics, mx, my, screen.width, screen.height);
            return;
        }

        // The screen was not drawn, its background included: vanilla's dimming of the world goes behind the recipe window
        if (open != null) {
            Gfx.fillGradient(graphics, 0, 0, screen.width, screen.height, 0xC0101010, 0xD0101010);
        }

        SidebarMover.draw(screen, graphics, mx, my, event.getPartialTick()); // other mods' sidebar buttons, moved beside the inventory

        if (!early) {
            drawPanels(graphics, mx, my, screen);
            drawControls(graphics, mx, my, event.getPartialTick(), screen);
        }
        if (SubsetMenu.isOpen()) drawSubsets(graphics, mx, my, screen); // over the screen's slots
        if (bookmarksVisible()) BOOKMARKS.renderDragged(graphics, mx, my); // the dragged slots go over everything

        if (open != null) {
            Gfx.layer(graphics); // the recipe window's items must not hide behind the panels' items
            open.render(graphics, mx, my, screen.width, screen.height);
        } else {
            // hotkey help for items in the container's own slots (panel items draw theirs themselves)
            final ItemStack helped = slotHelpStack(screen);
            if (!helped.isEmpty()) ItemTooltip.request(helped, HotkeyHelp.Where.SLOT);
            MouseInput.requestHeldHint(screen, mx, my); // over a panel with a stack on the cursor: what a click does
            RecipeTransfer.drawOverlay(graphics, (AbstractContainerScreen<?>) screen); // NEI's overlay renderer (the + without Shift)
            MachinePlus.draw(graphics, (AbstractContainerScreen<?>) screen); // the same over a GregTech machine's input slots
            // NEI's transfer rect tooltip: over a machine's recipe area (and nothing else), "Recipes"
            final var area = (AbstractContainerScreen<?>) screen;
            if (Frame.hovered(area) == null && area.getMenu().getCarried().isEmpty() && PanelLayout.panelEntryAt(mx, my) == null
                    && ClickAreas.at(area, mx, my) != null) {
                ItemTooltip.requestPlain(List.of(Component.translatable("nei.recipe.tooltip")));
            }
        }

        // As in NEI, the zoomed item is drawn over everything but the tooltip. With the panels drawn early the zoom was drawn
        // there too, under the screen's own slot tooltips.
        if (!early) zoom(graphics, mx, my, screen);

        // a stack held on the cursor stays visible, as on NEI's recipe screen (the hidden container draws it otherwise)
        if (open != null) ItemDrag.drawStack(graphics, ((AbstractContainerScreen<?>) screen).getMenu().getCarried(), mx, my);
        ItemDrag.render(graphics, mx, my); // a dragged stack is over the windows, under the tooltip
        // the tooltip goes last so nothing paints over it
        ItemTooltip.flush(graphics, mx, my, screen.width, screen.height);
    }
}
