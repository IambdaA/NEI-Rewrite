package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.Reflect;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.net.FillRequest;
import codechicken.nei.recipe.GtMachine;
import codechicken.nei.recipe.RecipeView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The "+" of a GregTech machine recipe while that kind of machine's screen is open, after GregTech 5: it asks the server
 * to fill the machine, or shows what goes in faded over the empty input slots. GregTech CEu Modern registers no recipe
 * transfer of its own with JEI.
 */
final class MachinePlus {

    private MachinePlus() {}

    /** The GregTech recipe this view shows, when the open machine can run it and the server can fill the machine. */
    private static Object recipe(Object machine, RecipeView view) {
        if (machine == null || view.drawn() == null || !NotEnoughItems.platform().serverHas(FillRequest.TYPE)) return null;
        // GTCEu gives JEI the GTRecipe itself; a wrapper with the recipe in a field is read too
        final Object shown = view.drawn().recipeObject();
        final Object recipe = shown == null || GtMachine.isRecipe(shown) ? shown : Reflect.field(shown, "recipe");
        if (!GtMachine.isRecipe(recipe) || !GtMachine.runs(machine, recipe)) return null;
        final ResourceLocation id = GtMachine.id(recipe);
        final var level = Minecraft.getInstance().level;
        return id != null && level != null && level.getRecipeManager().byKey(id).isPresent() ? recipe : null;
    }

    /** NONE: not a recipe for this screen. BLOCKED (greyed, as GT5's): an item of the recipe is nowhere to be had. */
    static RecipeView.Drawn.Transfer state(AbstractContainerMenu menu, RecipeView view) {
        final Object machine = GtMachine.of(menu);
        final Object recipe = recipe(machine, view);
        if (recipe == null) return RecipeView.Drawn.Transfer.NONE;
        final GtMachine.Inputs inputs = GtMachine.inputs(machine, recipe);
        if (inputs == null) return RecipeView.Drawn.Transfer.NONE;
        // as in GT5, all ingredients share one pool, so one stack is not counted for two of them
        final int[] left = counts(menu);
        for (GtMachine.Item item : inputs.items()) {
            if (take(menu, left, item.ingredient(), item.kept() ? 1 : item.amount()) > 0) {
                return RecipeView.Drawn.Transfer.BLOCKED;
            }
        }
        return RecipeView.Drawn.Transfer.OK;
    }

    /** What is in each of the screen's slots, which are the machine's and the player's inventory. */
    private static int[] counts(AbstractContainerMenu menu) {
        final int[] counts = new int[menu.slots.size()];
        for (int i = 0; i < counts.length; i++) counts[i] = menu.slots.get(i).getItem().getCount();
        return counts;
    }

    /** Takes up to {@code need} items that match out of the pool, and returns how many are still missing. */
    private static int take(AbstractContainerMenu menu, int[] left, Predicate<ItemStack> wanted, int need) {
        for (int i = 0; i < left.length && need > 0; i++) {
            if (left[i] <= 0 || !wanted.test(menu.slots.get(i).getItem())) continue;
            final int some = Math.min(need, left[i]);
            left[i] -= some;
            need -= some;
        }
        return need;
    }

    /** Whether the hover over this view's "+" marks what the player has: NEI's item presence overlay. */
    static boolean showsPresence(AbstractContainerMenu menu, RecipeView view) {
        return NEIConfig.PRESENCE_OVERLAY.getAsInt() > 0 && recipe(GtMachine.of(menu), view) != null;
    }

    /**
     * NEI's ticks and crosses over the item inputs of a GregTech recipe page.
     *
     * @param inputs what each input slot can show, and {@code placed} where that slot is (null: nowhere)
     * @param marked the slots another mod has marked already
     */
    static void drawPresence(GuiGraphics g, AbstractContainerMenu menu, List<List<ItemStack>> inputs,
            List<RecipeView.Drawn.Placed> placed, boolean[] marked) {
        final Object machine = GtMachine.of(menu);
        final boolean ghostCircuits = GtMachine.ghostCircuits(machine);
        final int[] left = counts(menu);
        for (int i = 0; i < placed.size() && i < inputs.size(); i++) {
            final RecipeView.Drawn.Placed p = placed.get(i);
            // fluids are left unmarked: the client may not know what the machine's tanks hold
            if (p == null || marked[i] || FluidDisplay.is(p.stack())) continue;
            final List<ItemStack> options = inputs.get(i);
            final boolean isCircuit = GtMachine.isCircuit(machine, p.stack());
            if (isCircuit && ghostCircuits) continue; // the machine sets it for free
            final Predicate<ItemStack> wanted = there -> options.stream().anyMatch(option -> isCircuit
                    ? ItemStack.isSameItemSameTags(option, there) // circuits differ by their number only
                    : ItemStack.isSameItem(option, there));
            final boolean have = isCircuit && wanted.test(GtMachine.heldCircuit(machine))
                    || take(menu, left, wanted, Math.max(1, p.stack().getCount())) <= 0;
            final int mode = NEIConfig.PRESENCE_OVERLAY.getAsInt();
            if (have && (mode == 3 || !NEIConfig.PRESENCE_HIGHLIGHT_PRESENT.get())) continue;
            if (mode == 3) { // JEI's: only what is missing, in its own red
                Gfx.fill(g, p.x(), p.y(), p.x() + 16, p.y() + 16, 0x66FF0000);
            } else if (mode == 2) {
                Gfx.fill(g, p.x(), p.y(), p.x() + 16, p.y() + 16, have ? 0x8000AA00 : 0x80AA0000);
            } else {
                Tex.blit(g, Tex.SPRITES, 256, 256, ApiBridge.markX(p.x()), ApiBridge.markY(p.y()), have ? 8 : 0, 40, 8, 8);
            }
        }
    }

    /** @param addOne one craft more than the machine holds; otherwise as many as fit */
    static void fill(AbstractContainerMenu menu, RecipeView view, boolean addOne) {
        final Object recipe = recipe(GtMachine.of(menu), view);
        if (recipe == null) return;
        ghostScreen = null;
        NotEnoughItems.platform().sendToServer(new FillRequest(menu.containerId, GtMachine.id(recipe), addOne));
    }

    private static AbstractContainerScreen<?> ghostScreen;
    private static List<GtMachine.Item> ghosts = List.of();
    private static List<Slot> inputSlots = List.of();
    private static Object circuitStorage;
    private static ItemStack circuit = ItemStack.EMPTY;

    /** NEI's overlay (the "+" without Shift): the recipe's items faded over the input slots, until the screen closes. */
    static void showGhosts(AbstractContainerScreen<?> screen, RecipeView view) {
        final Object machine = GtMachine.of(screen.getMenu());
        final Object recipe = recipe(machine, view);
        if (recipe == null) return;
        final GtMachine.Inputs inputs = GtMachine.inputs(machine, recipe);
        if (inputs == null) return;
        final Object trait = Reflect.field(machine, "importItems");
        final Object storage = trait == null ? null : Reflect.field(trait, "storage");
        final List<Slot> slots = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            if (slot.getClass() == Slot.class) continue;
            final Object handler = Reflect.call(slot, "getItemHandler");
            if (handler != null && (handler == trait || handler == storage)) slots.add(slot);
        }
        slots.sort(Comparator.comparingInt(Slot::getContainerSlot));
        ghostScreen = screen;
        ghosts = inputs.items();
        inputSlots = slots;
        circuitStorage = inputs.circuit() < 0 ? null : GtMachine.circuitStorage(machine);
        circuit = circuitStorage == null ? ItemStack.EMPTY : GtMachine.circuit(machine, inputs.circuit());
    }

    static void draw(GuiGraphics g, AbstractContainerScreen<?> screen) {
        if (ghostScreen == null) return;
        if (screen != ghostScreen) {
            ghostScreen = null; // as NEI's: the overlay ends when another screen loads
            return;
        }
        final List<GtMachine.Item> missing = new ArrayList<>(ghosts);
        for (Slot slot : inputSlots) {
            if (!slot.hasItem()) continue;
            for (int i = 0; i < missing.size(); i++) {
                if (missing.get(i).ingredient().test(slot.getItem())) {
                    missing.remove(i);
                    break;
                }
            }
        }
        int next = 0;
        for (Slot slot : inputSlots) {
            if (slot.hasItem() || next >= missing.size()) continue;
            final GtMachine.Item item = missing.get(next++);
            final ItemStack[] options = item.ingredient().getItems();
            drawGhost(g, screen, slot, options[(int) (System.currentTimeMillis() / 1000 % options.length)]
                    .copyWithCount(Math.max(1, item.amount())));
        }
        if (circuitStorage == null) return;
        // the circuit slot is in a side tab: it gets its ghost while the tab is open
        for (Slot slot : screen.getMenu().slots) {
            if (slot.getClass() != Slot.class && !slot.hasItem() && shown(slot)
                    && Reflect.call(slot, "getItemHandler") == circuitStorage) {
                drawGhost(g, screen, slot, circuit);
            }
        }
    }

    private static void drawGhost(GuiGraphics g, AbstractContainerScreen<?> screen, Slot slot, ItemStack stack) {
        final int x = Frame.left(screen) + slot.x;
        final int y = Frame.top(screen) + slot.y;
        Draw.stack(g, stack, x, y);
        Gfx.fill(g, x, y, x + 16, y + 16, 0x66555555); // NEI's veil
    }

    /** Whether the slot's widget and every group around it is on screen: LDLib hides a group without telling its slots. */
    private static boolean shown(Slot slot) {
        if (!slot.isActive()) return false;
        for (Object widget = Reflect.field(slot, "this$0"); widget != null; widget = Reflect.call(widget, "getParent")) {
            if (Boolean.FALSE.equals(Reflect.call(widget, "isVisible"))) return false;
        }
        return true;
    }
}
