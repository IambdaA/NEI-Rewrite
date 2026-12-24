package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import codechicken.nei.Reflect;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * GregTech CEu Modern's machines and recipes, read by reflection, for filling a machine from a recipe page. Used by the
 * client (whether to offer the "+") and the server (what to move). A machine here is a singleblock one: it has its own
 * item inputs and outputs, which multiblock controllers do not.
 */
public final class GtMachine {

    private static final String MENU = "com.lowdragmc.lowdraglib.gui.modular.ModularUIContainer";
    private static final String MACHINE = "com.gregtechceu.gtceu.api.machine.MetaMachine";
    private static final String RECIPE = "com.gregtechceu.gtceu.api.recipe.GTRecipe";
    private static final String CIRCUIT = "com.gregtechceu.gtceu.common.item.IntCircuitBehaviour";

    private GtMachine() {}

    /** @param kept true for something a craft does not use up */
    public record Item(Ingredient ingredient, int amount, boolean kept) {}

    /** @param ingredient GregTech's FluidIngredient */
    public record Fluid(Object ingredient, int amount, boolean kept) {}

    /** @param circuit the number to set the circuit slot to, or -1 to clear it */
    public record Inputs(List<Item> items, List<Fluid> fluids, int circuit) {}

    /** The machine whose screen this menu is, or null. */
    public static Object of(AbstractContainerMenu menu) {
        if (menu == null || !Reflect.is(menu, MENU)) return null;
        final Object ui = Reflect.call(menu, "getModularUI");
        final Object holder = ui == null ? null : Reflect.field(ui, "holder");
        if (!Reflect.is(holder, MACHINE)) return null;
        return Reflect.field(holder, "importItems") == null || Reflect.field(holder, "exportItems") == null ? null : holder;
    }

    public static boolean isRecipe(Object o) {
        return Reflect.is(o, RECIPE);
    }

    public static ResourceLocation id(Object recipe) {
        return Reflect.field(recipe, "id") instanceof ResourceLocation id ? id : null;
    }

    /** Whether the machine runs recipes of this recipe's type. */
    public static boolean runs(Object machine, Object recipe) {
        final Object type = Reflect.field(recipe, "recipeType");
        if (type == null || !(Reflect.call(machine, "getRecipeTypes") instanceof Object[] types)) return false;
        for (Object t : types) if (t == type) return true;
        return false;
    }

    /**
     * The slot the programmed circuit is set in, or null: the machine has none, or GregTech's {@code ghostCircuit} option
     * is off and the slot holds a real item, which is the player's to move.
     */
    public static Object circuitSlot(Object machine) {
        return ghostCircuits(machine) ? circuitStorage(machine) : null;
    }

    /** The stack in the circuit slot, empty without one. */
    public static ItemStack heldCircuit(Object machine) {
        final Object slot = circuitStorage(machine);
        return slot != null && Reflect.call(slot, "getStackInSlot", 0) instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    public static boolean isCircuit(Object machine, ItemStack stack) {
        return Boolean.TRUE.equals(Reflect.callStatic(machine, CIRCUIT, "isIntegratedCircuit", stack));
    }

    /** What holds the machine's circuit slot, ghost or real; null for a machine without one. */
    public static Object circuitStorage(Object machine) {
        if (!Boolean.TRUE.equals(Reflect.call(machine, "isCircuitSlotEnabled"))) return null;
        final Object handler = Reflect.call(machine, "getCircuitInventory");
        return handler == null ? null : Reflect.field(handler, "storage");
    }

    /** GregTech's {@code ghostCircuit} option, on unless the pack turned it off. */
    public static boolean ghostCircuits(Object machine) {
        final Object config = Reflect.constant(machine, "com.gregtechceu.gtceu.config.ConfigHolder", "INSTANCE");
        final Object machines = config == null ? null : Reflect.field(config, "machines");
        return machines == null || !Boolean.FALSE.equals(Reflect.field(machines, "ghostCircuit"));
    }

    public static ItemStack circuit(Object machine, int number) {
        return Reflect.callStatic(machine, CIRCUIT, "stack", number) instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    /**
     * What the recipe takes in, or null when some of it cannot be read. A circuit the machine sets for free is a number;
     * where it is a real item it is one like a mold, unless the circuit slot holds it already.
     */
    public static Inputs inputs(Object machine, Object recipe) {
        if (!(Reflect.field(recipe, "inputs") instanceof Map<?, ?> inputs)) return null;
        final boolean set = circuitSlot(machine) != null;
        final List<Item> items = new ArrayList<>();
        final List<Fluid> fluids = new ArrayList<>();
        int circuit = -1;
        for (Map.Entry<?, ?> entry : inputs.entrySet()) {
            final String capability = entry.getKey().getClass().getSimpleName();
            final boolean item = capability.equals("ItemRecipeCapability");
            if (!item && !capability.equals("FluidRecipeCapability")) continue;
            for (Object content : (List<?>) entry.getValue()) {
                final Object value = Reflect.field(content, "content");
                final boolean kept = Reflect.field(content, "chance") instanceof Integer chance && chance == 0;
                if (!item) {
                    if (!(Reflect.call(value, "getAmount") instanceof Integer amount)) return null;
                    fluids.add(new Fluid(value, amount, kept));
                    continue;
                }
                if (!(value instanceof Ingredient ingredient)) return null;
                final ItemStack[] stacks = ingredient.getItems();
                if (stacks.length == 0) return null;
                if (kept && isCircuit(machine, stacks[0])) {
                    if (set && Reflect.callStatic(machine, CIRCUIT, "getCircuitConfiguration", stacks[0]) instanceof Integer n) {
                        circuit = n;
                        continue;
                    }
                    if (!set && ingredient.test(heldCircuit(machine))) continue;
                }
                final int amount = Reflect.call(value, "getAmount") instanceof Integer n ? n : 1;
                items.add(new Item(ingredient, amount, kept));
            }
        }
        return new Inputs(items, fluids, circuit);
    }
}
