package codechicken.nei.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import codechicken.nei.Lang;
import codechicken.nei.recipe.CraftingBridge;
import codechicken.nei.recipe.CraftingBridge.Grid;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Fills the open crafting grid from the player's inventory, like NEI's "+" button.
 *
 * It works by simulating the clicks a player would make (clear the grid with shift-click, then for each ingredient
 * pick up a stack, right-click one item into the grid slot, and put the rest back), so the server sees ordinary
 * container clicks and no custom networking is needed. The ingredients do not have to be in the recipe book.
 *
 * Supported menus: the crafting table, the 2x2 grid in the player inventory, a grid a mod declared with
 * {@code API.addCraftingGrid} and one a mod registered with JEI.
 */
final class RecipeTransfer {

    /**
     * @param placed  how many ingredient slots were filled
     * @param sets    how many sets of the ingredients went in
     * @param missing indexes (into {@link RecipeView#slots()}) of ingredients the player does not have
     * @param error   non-null if nothing was done, with the reason
     */
    record Result(int placed, int sets, Set<Integer> missing, String error) {}

    private RecipeTransfer() {}

    /** The menu's crafting grid, or null. */
    private static Grid gridOf(AbstractContainerMenu menu) {
        final Grid own = ownGrid(menu);
        return own != null ? own : CraftingBridge.grid(menu);
    }

    /** A grid NEI knows itself: one a mod declared, or the crafting table's or inventory's. */
    private static Grid ownGrid(AbstractContainerMenu menu) {
        final Grid declared = ApiHooks.craftingGrid(menu);
        if (declared != null) return declared;
        // Both menus put the result in slot 0 and the grid directly after it.
        if (menu instanceof CraftingMenu) return Grid.rows(0, 1, 3, 3);
        if (menu instanceof InventoryMenu) return Grid.rows(0, 1, 2, 2);
        return null;
    }

    /**
     * True if the "+" fills this screen's grid by NEI's own clicks. A mod's transfer handler comes first, and so does
     * JEI's for a grid only JEI knows.
     */
    static boolean movesItems(AbstractContainerScreen<?> screen) {
        return ownGrid(screen.getMenu()) != null && !CraftingBridge.hasCustom(screen.getMenu());
    }

    /** True if a recipe can be shown faded in this screen's grid, whoever moves the items. */
    static boolean showsOverlay(AbstractContainerScreen<?> screen) {
        final AbstractContainerMenu menu = screen.getMenu();
        // the crafting table with a mod's own handler keeps to the handler alone, as before
        return movesItems(screen) || ApiHooks.craftingGrid(menu) != null || ownGrid(menu) == null && gridOf(menu) != null;
    }

    /** True if autocrafting can fill the grid and take the result. */
    static boolean canCraft(AbstractContainerScreen<?> screen) {
        final Grid grid = gridOf(screen.getMenu());
        return grid != null && grid.result() >= 0;
    }

    /** The result slot of a screen {@link #canCraft} is true for. */
    static Slot resultSlot(AbstractContainerScreen<?> screen) {
        final Grid grid = gridOf(screen.getMenu());
        return grid == null || grid.result() < 0 ? null : screen.getMenu().getSlot(grid.result());
    }

    /** The grid cell (column, row) an ingredient goes into, or null if the recipe does not fit the grid. */
    private static int[] target(RecipeView view, SlotView slot, int ordinal, Grid grid) {
        if (view.crafting() == RecipeView.Crafting.SHAPELESS) {
            // NEI puts them into the grid where its recipe page draws them
            if (ordinal >= RecipeGrid.SHAPELESS_ORDER.length) return null;
            final int[] cell = RecipeGrid.SHAPELESS_ORDER[ordinal];
            return cell[0] < grid.width() && cell[1] < grid.height() ? cell : null;
        }
        if (slot.gx() >= grid.width() || slot.gy() >= grid.height()) return null;
        return new int[] { slot.gx(), slot.gy() };
    }

    /** True if the screen has a crafting grid the "+" button (and the craftables panel) can use. */
    static boolean hasGrid(AbstractContainerScreen<?> screen) {
        return gridOf(screen.getMenu()) != null;
    }

    /**
     * NEI's {@code NEIClientUtils.presenceOverlay}: for each of the view's slots, whether the screen's slots hold an item for
     * it. Every ingredient takes one item out of the pool, so a recipe needing three plates needs three. Output slots, fuel
     * and slots the player cannot take from do not count. The result is null where a screen without a crafting grid fills
     * recipes through its mod and no mod has said what else is available: a storage terminal's items are not in its slots.
     */
    static boolean[] presence(AbstractContainerScreen<?> screen, RecipeView view) {
        final Player player = Minecraft.getInstance().player;
        if (player == null) return null;
        final List<ItemStack> extra = ApiHooks.available();
        final AbstractContainerMenu menu = screen.getMenu();
        // a mod's screen that a handler fills (a storage terminal) can hold its items outside the slots: no marks there
        if (extra.isEmpty() && gridOf(menu) == null
                && (view.drawn() != null || codechicken.nei.recipe.CraftingBridge.hasCustom(menu)
                || !menu.getClass().getName().startsWith("net.minecraft.")
                && codechicken.nei.recipe.CraftingBridge.state(menu, view) != RecipeView.Drawn.Transfer.NONE)) return null;
        // the creative inventory's own slots are the item catalogue, not what the player has
        final boolean creative = screen instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;

        final List<ItemStack> pool = new ArrayList<>();
        for (Slot s : creative ? player.inventoryMenu.slots : screen.getMenu().slots) {
            final ItemStack st = s.getItem();
            if (!st.isEmpty() && s.mayPlace(st) && s.mayPickup(player)) pool.add(st.copy());
        }
        for (ItemStack st : extra) pool.add(st.copy());

        final boolean[] found = new boolean[view.slots().size()];
        for (int i = 0; i < found.length; i++) {
            final SlotView slot = view.slots().get(i);
            if (slot.output() || !slot.indexed()) continue; // fuel is no ingredient
            for (ItemStack have : pool) {
                if (have.getCount() <= 0) continue;
                boolean match = false;
                for (ItemStack option : slot.options()) {
                    if (ItemStack.isSameItem(option, have)) {
                        match = true;
                        break;
                    }
                }
                if (match) {
                    have.shrink(1);
                    found[i] = true;
                    break;
                }
            }
        }
        return found;
    }

    /** True if the screen is a crafting grid and the recipe fits it. Cheap enough to call every frame. */
    static boolean canTransfer(AbstractContainerScreen<?> screen, RecipeView view) {
        if (view.crafting() == RecipeView.Crafting.NONE) return false;
        final Grid grid = gridOf(screen.getMenu());
        if (grid == null) return false;

        int ordinal = 0;
        for (SlotView slot : view.slots()) {
            if (slot.output()) continue;
            if (target(view, slot, ordinal++, grid) == null) return false;
        }
        return true;
    }

    /**
     * NEI's ghost items ({@code OverlayHandler.renderObjects}): what the "+" would put into the grid, drawn faded over the grid's
     * slots while the mouse is on the button. {@code pick} chooses the shown option of each ingredient.
     */
    private static void drawGhosts(net.minecraft.client.gui.GuiGraphicsExtractor g, AbstractContainerScreen<?> screen, RecipeView view,
            java.util.function.Function<SlotView, ItemStack> pick) {
        final AbstractContainerMenu menu = screen.getMenu();
        final Grid grid = gridOf(menu);
        if (grid == null || !canTransfer(screen, view)) return;

        int ordinal = 0;
        for (SlotView slot : view.slots()) {
            if (slot.output()) continue;
            final int[] cell = target(view, slot, ordinal++, grid);
            final Slot dest = menu.slots.get(grid.cells()[cell[1] * grid.width() + cell[0]]);
            if (dest.hasItem()) continue;
            final int x = screen.leftPos + dest.x;
            final int y = screen.topPos + dest.y;
            Draw.stack(g, pick.apply(slot), x, y);
            // NEI's DefaultOverlayRenderer veils the item with 0x66555555
            g.fill(x, y, x + 16, y + 16, 0x66555555);
        }
    }

    // NEI's LayoutManager.overlayRenderer: a recipe shown faded in the grid until another screen opens
    private static AbstractContainerScreen<?> overlayScreen;
    private static RecipeView overlayView;
    private static java.util.Map<SlotView, ItemStack> overlayStacks = java.util.Map.of();

    /** NEI's {@code useOverlayRenderer}: the + without Shift. The cycling slots keep the stack they showed at the click. */
    static void showOverlay(AbstractContainerScreen<?> screen, RecipeView view, java.util.function.Function<SlotView, ItemStack> pick) {
        final java.util.Map<SlotView, ItemStack> stacks = new java.util.IdentityHashMap<>();
        for (SlotView slot : view.slots()) if (!slot.output()) stacks.put(slot, pick.apply(slot));
        overlayScreen = screen;
        overlayView = view;
        overlayStacks = stacks;
    }

    /** Draws the overlay over the empty grid slots of the screen it was made for (nothing on any other screen). */
    static void drawOverlay(net.minecraft.client.gui.GuiGraphicsExtractor g, AbstractContainerScreen<?> screen) {
        if (overlayView == null) return;
        if (screen != overlayScreen) {
            overlayView = null; // NEI: the overlay ends when another screen loads
            overlayScreen = null;
            return;
        }
        drawGhosts(g, screen, overlayView, s -> overlayStacks.getOrDefault(s, s.options().get(0)));
    }

    private static void click(AbstractContainerMenu menu, int slot, int button, ContainerInput input) {
        final Minecraft mc = Minecraft.getInstance();
        final Player player = mc.player;
        mc.gameMode.handleContainerInput(menu.containerId, slot, button, input, player);
    }

    static Result transfer(AbstractContainerScreen<?> screen, RecipeView view) {
        return transfer(screen, view, 1);
    }

    /** @param maxSets how many sets of the ingredients to place at most (Integer.MAX_VALUE: as many as possible) */
    static Result transfer(AbstractContainerScreen<?> screen, RecipeView view, int maxSets) {
        final AbstractContainerMenu menu = screen.getMenu();
        final Grid grid = gridOf(menu);
        final Minecraft mc = Minecraft.getInstance();
        if (grid == null || mc.gameMode == null || mc.player == null || !canTransfer(screen, view)) {
            return new Result(0, 0, Set.of(), Lang.get("nei.transfer.no_fit"));
        }
        if (!menu.getCarried().isEmpty()) {
            return new Result(0, 0, Set.of(), Lang.get("nei.transfer.cursor_first"));
        }

        // 1. empty the grid
        if (!clearGrid(screen)) return new Result(0, 0, Set.of(), Lang.get("nei.transfer.inventory_full"));

        // 2. plan: for each ingredient, the inventory slot to take one item from. With maxSets > 1 (NEI's maxTransfer,
        // Shift + click on the "+") whole sets are planned one after another while every ingredient is still available
        // and no grid cell would hold more than a stack.
        final List<Integer> sources = new ArrayList<>(); // menu slot indexes holding items we may take
        int[] remaining = new int[menu.slots.size()];
        for (int i = 0; i < menu.slots.size(); i++) {
            final Slot s = menu.slots.get(i);
            // main inventory and hotbar are container slots 0..35
            if (s.container == mc.player.getInventory() && s.getContainerSlot() < 36 && !s.getItem().isEmpty()) {
                sources.add(i);
                remaining[i] = s.getItem().getCount();
            }
        }

        Set<Integer> missing = new HashSet<>();
        final Map<Long, Integer> moves = new LinkedHashMap<>(); // (source << 32 | destination) -> how many items
        final int[] inCell = new int[menu.slots.size()];
        final net.minecraft.world.item.Item[] cellItem = new net.minecraft.world.item.Item[menu.slots.size()];
        // cells holding a tool that crafting puts back (a GregTech hammer): the first set's one serves every set, as many
        // sets as the tool has uses left
        final boolean[] stays = new boolean[menu.slots.size()];
        int toolUses = Integer.MAX_VALUE;

        int sets = 0;
        for (int set = 0; set < Math.min(maxSets, toolUses); set++) {
            final int[] left = remaining.clone();
            final Set<Integer> setMissing = new HashSet<>();
            final List<int[]> setMoves = new ArrayList<>(); // {source menu slot, destination menu slot}
            boolean fits = true;
            int ordinal = 0;

            for (int viewIndex = 0; viewIndex < view.slots().size(); viewIndex++) {
                final SlotView slot = view.slots().get(viewIndex);
                if (slot.output()) continue;

                final int[] cell = target(view, slot, ordinal++, grid);
                final int dest = grid.cells()[cell[1] * grid.width() + cell[0]];
                if (set > 0 && stays[dest]) continue;
                int best = -1;
                for (int src : sources) {
                    if (left[src] <= 0 || !matches(slot, menu.slots.get(src).getItem())) continue;
                    // a cell that already got an item (earlier set) only takes more of that item
                    if (cellItem[dest] != null && !menu.slots.get(src).getItem().is(cellItem[dest])) continue;
                    // prefer the smallest stack, so big stacks stay whole
                    if (best < 0 || left[src] < left[best]) best = src;
                }

                if (best < 0) {
                    setMissing.add(viewIndex);
                    continue;
                }
                final int limit = Math.min(menu.slots.get(best).getItem().getMaxStackSize(), menu.slots.get(dest).getMaxStackSize());
                if (inCell[dest] + 1 > limit) fits = false;
                left[best]--;
                setMoves.add(new int[] { best, dest });
                final ItemStack source = menu.slots.get(best).getItem();
                if (set == 0 && codechicken.nei.NotEnoughItems.platform().staysInGrid(source)) {
                    stays[dest] = true;
                    if (source.isDamageableItem()) toolUses = Math.min(toolUses, source.getMaxDamage() - source.getDamageValue());
                }
            }

            if (set == 0) missing = setMissing; // the first set places what it can and reports the rest
            else if (!setMissing.isEmpty() || !fits) break;
            if (set == 0 && !fits) break; // cannot happen with a stack limit of 1+, kept for safety
            remaining = left;
            sets++;
            for (int[] m : setMoves) {
                inCell[m[1]]++;
                cellItem[m[1]] = menu.slots.get(m[0]).getItem().getItem();
                moves.merge(((long) m[0] << 32) | m[1], 1, Integer::sum);
            }
            if (!missing.isEmpty()) break; // an incomplete set is never repeated
        }

        // 3. do it: pick up the source stack, right-click the wanted number of items into the grid, put the rest back
        for (Map.Entry<Long, Integer> move : moves.entrySet()) {
            final int src = (int) (move.getKey() >> 32);
            final int dest = (int) (long) move.getKey();
            final int count = move.getValue();
            final boolean all = count == menu.slots.get(src).getItem().getCount();
            click(menu, src, 0, ContainerInput.PICKUP);
            if (all) {
                click(menu, dest, 0, ContainerInput.PICKUP); // the whole stack goes in with one click
            } else {
                for (int i = 0; i < count; i++) click(menu, dest, 1, ContainerInput.PICKUP);
            }
            if (!menu.getCarried().isEmpty()) click(menu, src, 0, ContainerInput.PICKUP);
        }

        int filled = 0;
        for (int i = 0; i < inCell.length; i++) if (inCell[i] > 0) filled++;
        if (sets > 0 && missing.isEmpty()) PolymorphBridge.filled(screen, view);
        return new Result(filled, sets, missing, null);
    }

    /**
     * Shift-clicks everything out of the crafting grid (the client simulates it, so the slots are up to date afterwards).
     *
     * @return false if something stayed in (no room in the inventory)
     */
    static boolean clearGrid(AbstractContainerScreen<?> screen) {
        final AbstractContainerMenu menu = screen.getMenu();
        final Grid grid = gridOf(menu);
        if (grid == null) return true;
        for (final int slotIndex : grid.cells()) {
            if (!menu.slots.get(slotIndex).getItem().isEmpty()) click(menu, slotIndex, 0, ContainerInput.QUICK_MOVE);
        }
        for (final int slotIndex : grid.cells()) {
            if (!menu.slots.get(slotIndex).getItem().isEmpty()) return false;
        }
        return true;
    }

    /** Shift-clicks the result slot: crafts as many sets as the grid holds. */
    static void takeResult(AbstractContainerScreen<?> screen) {
        click(screen.getMenu(), resultSlot(screen).index, 0, ContainerInput.QUICK_MOVE);
    }

    private static boolean matches(SlotView slot, ItemStack candidate) {
        for (ItemStack option : slot.options()) {
            if (candidate.is(option.getItem())) return true;
        }
        return false;
    }
}
