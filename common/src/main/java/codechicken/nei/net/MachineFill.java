package codechicken.nei.net;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import codechicken.nei.Lang;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.Reflect;
import codechicken.nei.recipe.GtMachine;
import codechicken.nei.recipe.MachinePlan;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Fills the GregTech machine whose screen the player has open, after GregTech 5's NEI "+" (GT5-Unofficial,
 * {@code gregtech/nei/transfer}): what is in the machine and fits the recipe stays, other input items go back to the
 * player, the rest comes from the machine's outputs and then the inventory, fluids from its output tanks and then the
 * containers the player carries, and the programmed circuit is set. {@link MachinePlan} works it all out on copies, and it
 * is written back in the same server tick, so nothing moves unless a whole craft can be made up.
 */
public final class MachineFill {

    private static final int MAIN_SLOTS = 36;
    private static final String FLUID_UTIL = "net.minecraftforge.fluids.FluidUtil";
    /** Forge's fluid handlers that keep the fluid in the stack itself: GregTech's cells and buckets are of these. */
    private static final String[] IN_THE_STACK = {
            "net.minecraftforge.fluids.capability.templates.FluidHandlerItemStack",
            "net.minecraftforge.fluids.capability.templates.FluidHandlerItemStackSimple",
            "net.minecraftforge.fluids.capability.wrappers.FluidBucketWrapper" };

    private MachineFill() {}

    public static void handle(ServerPlayer player, FillRequest request) {
        try {
            fill(player, request);
        } catch (RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.warn("NEI could not fill the machine for {}: {}", request.recipe(), e.toString());
        }
    }

    /** One fluid of the recipe: the fluid chosen for it (a FluidStack) and what its input tank holds of it now. */
    private record Chosen(Object fluid, int before) {}

    private static void fill(ServerPlayer player, FillRequest request) {
        final AbstractContainerMenu menu = player.containerMenu;
        if (menu.containerId != request.containerId() || !menu.stillValid(player) || player.isSpectator()) return;
        final Object machine = GtMachine.of(menu);
        if (machine == null) return;
        final Object recipe = player.level().getRecipeManager().byKey(request.recipe()).orElse(null);
        final GtMachine.Inputs inputs = GtMachine.isRecipe(recipe) && GtMachine.runs(machine, recipe)
                ? GtMachine.inputs(machine, recipe)
                : null;
        final Object inTrait = Reflect.field(machine, "importItems");
        final Object in = Reflect.field(inTrait, "storage");
        final Object out = Reflect.field(Reflect.field(machine, "exportItems"), "storage");
        if (inputs == null || in == null || out == null) {
            say(player, "nei.machine.bad_recipe", "This machine can't run that recipe");
            return;
        }

        final List<ItemStack> inventory = player.getInventory().items;
        final List<ItemStack> kinds = new ArrayList<>();
        final List<MachinePlan.Stack> inStacks = new ArrayList<>();
        for (int i = 0; i < count(in, "getSlots"); i++) inStacks.add(stack(kinds, get(in, i)));
        final List<MachinePlan.Stack> outStacks = new ArrayList<>();
        for (int i = 0; i < count(out, "getSlots"); i++) outStacks.add(stack(kinds, get(out, i)));
        final List<MachinePlan.Stack> carried = new ArrayList<>(MAIN_SLOTS);
        for (int i = 0; i < MAIN_SLOTS; i++) carried.add(stack(kinds, inventory.get(order(i))));

        final List<MachinePlan.Need> needs = new ArrayList<>();
        for (GtMachine.Item item : inputs.items()) {
            final Set<Integer> accepted = new HashSet<>();
            final Set<Integer> exact = new HashSet<>();
            for (int k = 0; k < kinds.size(); k++) {
                final ItemStack kind = kinds.get(k);
                if (!item.ingredient().test(kind)) continue;
                accepted.add(k);
                for (ItemStack named : item.ingredient().getItems()) {
                    if (ItemStack.isSameItemSameTags(named, kind)) exact.add(k);
                }
            }
            needs.add(new MachinePlan.Need(accepted, exact, item.kept() ? 0 : item.amount()));
        }

        // as in GT5, a machine without a tank (steam machines) leaves the fluid to the player
        final Object tanks = Reflect.field(machine, "importFluids");
        final Object outTanks = Reflect.field(machine, "exportFluids");
        final List<Chosen> chosen = new ArrayList<>();
        final List<MachinePlan.Fluid> fluids = new ArrayList<>();
        final Set<Integer> claimed = new HashSet<>();
        for (GtMachine.Fluid fluid : count(tanks, "getTanks") > 0 ? inputs.fluids() : List.<GtMachine.Fluid>of()) {
            if (fluid.amount() <= 0) continue;
            final int tank = tankFor(tanks, fluid, claimed);
            if (tank < 0) {
                say(player, "nei.machine.other_fluid", "The machine tank holds another fluid, empty it first");
                return;
            }
            claimed.add(tank);
            final Object there = fluidIn(tanks, tank);
            final Object one = accepts(fluid, there) ? there : best(player, machine, outTanks, fluid);
            if (one == null) {
                say(player, "nei.machine.missing", "Not enough ingredients for this recipe");
                return;
            }
            final int before = same(there, one) ? count(there, "getAmount") : 0;
            // a recipe that names one fluid twice must not count what is in the output tanks twice
            final boolean counted = chosen.stream().anyMatch(other -> same(other.fluid(), one));
            chosen.add(new Chosen(some(one, 1), before));
            fluids.add(new MachinePlan.Fluid(fluid.amount(), fluid.kept(), before, counted ? 0 : held(outTanks, one),
                    count(tanks, "getTankCapacity", tank), containers(machine, kinds, some(one, 1))));
        }

        final MachinePlan.Plan plan = MachinePlan.plan(needs, inStacks, outStacks, carried, fluids, (slot, k) -> {
            final ItemStack kind = kinds.get(k);
            if (Boolean.FALSE.equals(Reflect.call(inTrait, "isItemValid", slot, kind))) return 0;
            return Math.min(count(in, "getSlotLimit", slot), kind.getMaxStackSize());
        }, k -> kinds.get(k).getMaxStackSize(), request.addOne());
        switch (plan.outcome()) {
            case MISSING -> say(player, "nei.machine.missing", "Not enough ingredients for this recipe");
            case NO_ROOM -> say(player, "nei.machine.no_room",
                    "No room in your inventory for the items in the machine that are not part of this recipe");
            // the machine holds as much as it can; another recipe of the same items may still want another circuit
            case NOTHING_TO_ADD -> circuit(machine, inputs);
            case MOVED -> {
                // the tanks have to take what the containers give up, before anything moves
                for (int i = 0; i < chosen.size(); i++) {
                    final int add = plan.tanks()[i] - chosen.get(i).before();
                    if (add > 0 && fill(tanks, some(chosen.get(i).fluid(), add), "SIMULATE") < add) {
                        say(player, "nei.machine.bad_recipe", "This machine can't run that recipe");
                        return;
                    }
                }
                for (int i = 0; i < plan.inputs().size(); i++) write(in, i, plan.inputs().get(i), kinds);
                for (int i = 0; i < plan.outputs().size(); i++) write(out, i, plan.outputs().get(i), kinds);
                for (int i = 0; i < MAIN_SLOTS; i++) {
                    final ItemStack now = inventory.get(order(i));
                    final ItemStack then = result(now, plan.inventory().get(i), kinds);
                    if (then != null) inventory.set(order(i), then);
                }
                circuit(machine, inputs);
                for (int i = 0; i < chosen.size(); i++) {
                    final Object one = chosen.get(i).fluid();
                    if (plan.fromOutput()[i] > 0) {
                        Reflect.overload(outTanks, "drainInternal", some(one, plan.fromOutput()[i]), "EXECUTE");
                    }
                    final int add = plan.tanks()[i] - chosen.get(i).before();
                    if (add > 0) fill(tanks, some(one, add), "EXECUTE");
                }
                player.getInventory().setChanged();
            }
        }
    }

    /** The order items are taken from the inventory and given to it, as in GT5: the main inventory, then the hotbar. */
    private static int order(int i) {
        return (i + 9) % MAIN_SLOTS;
    }

    private static void circuit(Object machine, GtMachine.Inputs inputs) {
        final Object slot = GtMachine.circuitSlot(machine);
        if (slot != null) {
            set(slot, 0, inputs.circuit() < 0 ? ItemStack.EMPTY : GtMachine.circuit(machine, inputs.circuit()));
        }
    }

    // stacks as the planner's kinds

    private static boolean sameKind(ItemStack a, ItemStack b) {
        // areCapsCompatible: Forge items can carry data outside their tags
        return ItemStack.isSameItemSameTags(a, b) && !Boolean.FALSE.equals(Reflect.call(a, "areCapsCompatible", b));
    }

    private static int kind(List<ItemStack> kinds, ItemStack stack) {
        for (int i = 0; i < kinds.size(); i++) {
            if (sameKind(kinds.get(i), stack)) return i;
        }
        kinds.add(stack.copyWithCount(1));
        return kinds.size() - 1;
    }

    private static MachinePlan.Stack stack(List<ItemStack> kinds, ItemStack stack) {
        return stack.isEmpty() ? MachinePlan.EMPTY : new MachinePlan.Stack(kind(kinds, stack), stack.getCount());
    }

    /** What a slot holding {@code now} holds after the plan, or null when it stays as it is. */
    private static ItemStack result(ItemStack now, MachinePlan.Stack planned, List<ItemStack> kinds) {
        if (planned.count() == 0) return now.isEmpty() ? null : ItemStack.EMPTY;
        final boolean same = !now.isEmpty() && sameKind(now, kinds.get(planned.kind()));
        if (same && now.getCount() == planned.count()) return null;
        return (same ? now : kinds.get(planned.kind())).copyWithCount(planned.count());
    }

    private static void write(Object handler, int slot, MachinePlan.Stack planned, List<ItemStack> kinds) {
        final ItemStack then = result(get(handler, slot), planned, kinds);
        if (then != null) set(handler, slot, then);
    }

    // the machine's item handlers (Forge's IItemHandlerModifiable, which the other loaders' builds do not have)

    private static int count(Object target, String method, Object... args) {
        return target != null && Reflect.call(target, method, args) instanceof Integer n ? n : 0;
    }

    private static ItemStack get(Object handler, int slot) {
        return Reflect.call(handler, "getStackInSlot", slot) instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    private static void set(Object handler, int slot, ItemStack stack) {
        Reflect.run(handler, "setStackInSlot", slot, stack);
    }

    // fluids: the stacks are Forge's FluidStack

    private static Object fluidIn(Object tanks, int tank) {
        return Reflect.call(tanks, "getFluidInTank", tank);
    }

    private static boolean empty(Object fluid) {
        return fluid == null || Boolean.TRUE.equals(Reflect.call(fluid, "isEmpty"));
    }

    private static boolean accepts(GtMachine.Fluid wanted, Object fluid) {
        return !empty(fluid) && Boolean.TRUE.equals(Reflect.overload(wanted.ingredient(), "test", fluid));
    }

    private static boolean same(Object fluid, Object other) {
        return !empty(fluid) && Boolean.TRUE.equals(Reflect.overload(fluid, "isFluidEqual", other));
    }

    private static Object some(Object fluid, int amount) {
        final Object copy = Reflect.call(fluid, "copy");
        Reflect.run(copy, "setAmount", amount);
        return copy;
    }

    /** The tank that will hold this fluid: the one that has it, else an empty one no other fluid of the recipe wants. */
    private static int tankFor(Object tanks, GtMachine.Fluid wanted, Set<Integer> claimed) {
        final int n = count(tanks, "getTanks");
        for (int i = 0; i < n; i++) {
            if (!claimed.contains(i) && accepts(wanted, fluidIn(tanks, i))) return i;
        }
        for (int i = 0; i < n; i++) {
            if (!claimed.contains(i) && empty(fluidIn(tanks, i))) return i;
        }
        return -1;
    }

    private static int held(Object tanks, Object fluid) {
        int amount = 0;
        for (int i = 0; i < count(tanks, "getTanks"); i++) {
            final Object there = fluidIn(tanks, i);
            if (same(there, fluid)) amount += count(there, "getAmount");
        }
        return amount;
    }

    /**
     * For an empty tank: of the fluids the recipe takes (a cutter takes water, distilled water or lubricant), the one the
     * player has most of, in the output tanks and in containers. Null when there is none at all.
     */
    private static Object best(ServerPlayer player, Object machine, Object outTanks, GtMachine.Fluid wanted) {
        final List<Object> found = new ArrayList<>();
        final List<Long> amounts = new ArrayList<>();
        for (int i = 0; i < count(outTanks, "getTanks"); i++) {
            final Object fluid = fluidIn(outTanks, i);
            if (accepts(wanted, fluid)) add(found, amounts, fluid, count(fluid, "getAmount"));
        }
        for (ItemStack stack : player.getInventory().items) {
            if (stack.isEmpty()) continue;
            final Object handler = container(machine, stack);
            final Object fluid = handler == null ? null : fluidIn(handler, 0);
            if (accepts(wanted, fluid)) add(found, amounts, fluid, (long) count(fluid, "getAmount") * stack.getCount());
        }
        Object best = null;
        long most = 0;
        for (int i = 0; i < found.size(); i++) {
            if (amounts.get(i) > most) {
                most = amounts.get(i);
                best = found.get(i);
            }
        }
        return best;
    }

    private static void add(List<Object> found, List<Long> amounts, Object fluid, long amount) {
        for (int i = 0; i < found.size(); i++) {
            if (same(found.get(i), fluid)) {
                amounts.set(i, amounts.get(i) + amount);
                return;
            }
        }
        found.add(fluid);
        amounts.add(amount);
    }

    /**
     * Forge's fluid handler of a copy of one item of the stack, or null. Only handlers that keep their fluid in the stack:
     * planning drains these copies for real, and a tank that lives elsewhere (a backpack's is in the world's saved data,
     * under an id the copy has too) would be emptied by it.
     */
    private static Object container(Object machine, ItemStack stack) {
        final Object lazy = Reflect.callStatic(machine, FLUID_UTIL, "getFluidHandler", stack.copyWithCount(1));
        final Object found = lazy == null ? null : Reflect.call(lazy, "resolve");
        final Object handler = found instanceof Optional<?> optional ? optional.orElse(null) : null;
        for (String type : IN_THE_STACK) {
            if (Reflect.is(handler, type)) return handler;
        }
        return null;
    }

    private static MachinePlan.Containers containers(Object machine, List<ItemStack> kinds, Object fluid) {
        final Map<Integer, Integer> amounts = new HashMap<>();
        return new MachinePlan.Containers() {

            @Override
            public int amountIn(int kind) {
                return amounts.computeIfAbsent(kind, k -> {
                    final Object handler = container(machine, kinds.get(k));
                    final Object there = handler == null ? null : fluidIn(handler, 0);
                    return same(there, fluid) ? count(there, "getAmount") : 0;
                });
            }

            @Override
            public int drain(int kind, int amount) {
                final Object handler = container(machine, kinds.get(kind));
                if (handler == null) return MachinePlan.CANNOT;
                final Object drained = Reflect.overload(handler, "drain", some(fluid, amount), "EXECUTE");
                // a bucket or a cell gives all of it or nothing
                if (empty(drained) || count(drained, "getAmount") != amount) return MachinePlan.CANNOT;
                if (!(Reflect.call(handler, "getContainer") instanceof ItemStack rest)) return MachinePlan.CANNOT;
                return rest.isEmpty() ? MachinePlan.GONE : kind(kinds, rest);
            }
        };
    }

    private static int fill(Object tanks, Object fluid, String action) {
        return Reflect.overload(tanks, "fillInternal", fluid, action) instanceof Integer n ? n : 0;
    }

    private static void say(ServerPlayer player, String key, String english) {
        player.displayClientMessage(Lang.server(key, english), false);
    }
}
