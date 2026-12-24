package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * What a machine and the inventory hold after NEI's "+" filled the machine, after GregTech 5's
 * ({@code RecipeTransferPlanner} in GT5-Unofficial). It works on copies, so nothing moves unless the whole plan can. Items
 * are numbers ("kinds") the caller gives to each distinct stack, so this runs without the game.
 */
public final class MachinePlan {

    /** More crafts than any slot can hold. */
    private static final int MOST = 1 << 20;

    /** What a container leaves behind when nothing of it is left, and the answer of one that cannot give that amount. */
    public static final int GONE = -1, CANNOT = -2;

    private MachinePlan() {}

    /**
     * @param kinds    the kinds this ingredient accepts
     * @param exact    those of them the recipe names as they are (a plain item goes before the same one with data)
     * @param perCraft how many one craft uses; 0 for something the machine only needs to hold (a mold, a lens)
     */
    public record Need(Set<Integer> kinds, Set<Integer> exact, int perCraft) {}

    /** A slot's content; {@code count} 0 for an empty slot, whose kind does not matter. */
    public record Stack(int kind, int count) {}

    public static final Stack EMPTY = new Stack(-1, 0);

    /** How many of a kind an input slot holds at most; 0 when it does not take the kind. */
    public interface Limit {
        int of(int slot, int kind);
    }

    /** The carried containers of one fluid. */
    public interface Containers {
        /** How much of the fluid one container of this kind holds; 0 for anything else. */
        int amountIn(int kind);

        /** The kind left after taking {@code amount} out of one container, {@link #GONE} or {@link #CANNOT}. */
        int drain(int kind, int amount);
    }

    /**
     * One fluid of the recipe.
     *
     * @param perCraft what one craft uses; 0 amounts are left out by the caller
     * @param kept     the machine only needs to hold it
     * @param tank     what the input tank for it holds now
     * @param output   what the output tanks hold of it
     * @param capacity what the input tank holds at most
     */
    public record Fluid(int perCraft, boolean kept, int tank, int output, int capacity, Containers containers) {}

    public enum Outcome {
        MOVED, NOTHING_TO_ADD, MISSING, NO_ROOM
    }

    /**
     * @param inputs     what each input slot holds afterwards
     * @param outputs    what stays in each output slot
     * @param inventory  what each inventory slot holds afterwards
     * @param tanks      what each fluid's input tank holds afterwards
     * @param fromOutput how much of each fluid to take out of the output tanks
     */
    public record Plan(Outcome outcome, int crafts, List<Stack> inputs, List<Stack> outputs, List<Stack> inventory,
            int[] tanks, int[] fromOutput) {

        private static Plan failed(Outcome outcome) {
            return new Plan(outcome, 0, List.of(), List.of(), List.of(), new int[0], new int[0]);
        }
    }

    /** A slot while a plan is made. */
    private static final class Slot {
        int kind;
        int count;

        Slot(int kind, int count) {
            this.kind = count > 0 ? kind : -1;
            this.count = count;
        }

        Stack stack() {
            return count > 0 ? new Stack(kind, count) : EMPTY;
        }
    }

    private record State(List<Need> needs, List<Map<Integer, Integer>> present, List<Stack> outputs, List<Stack> inventory,
            List<Fluid> fluids, int slots, Limit limit, IntUnaryOperator maxStack) {}

    /**
     * @param inputs    what each input slot holds now
     * @param outputs   what each output slot holds now; taken from first
     * @param inventory the player's slots, in the order to take from them and give to them
     * @param addOne    one craft more than the machine holds now; otherwise as many as fit
     */
    public static Plan plan(List<Need> needs, List<Stack> inputs, List<Stack> outputs, List<Stack> inventory,
            List<Fluid> fluids, Limit limit, IntUnaryOperator maxStack, boolean addOne) {
        final List<Need> merged = merge(needs);
        // what is in the input slots counts for the first ingredient that accepts it; the rest does not belong there
        final List<Map<Integer, Integer>> present = new ArrayList<>();
        for (int i = 0; i < merged.size(); i++) present.add(new LinkedHashMap<>());
        final List<Stack> foreign = new ArrayList<>();
        for (Stack stack : inputs) {
            if (stack.count() <= 0) continue;
            int need = 0;
            while (need < merged.size() && !merged.get(need).kinds().contains(stack.kind())) need++;
            if (need < merged.size()) present.get(need).merge(stack.kind(), stack.count(), Integer::sum);
            else foreign.add(stack);
        }
        final State state = new State(merged, present, outputs, inventory, fluids, inputs.size(), limit, maxStack);

        final int current = currentCrafts(state);
        final int bound = upperBound(state);
        if (bound <= 0) return Plan.failed(current > 0 ? Outcome.NOTHING_TO_ADD : Outcome.MISSING);
        final int wanted = addOne ? Math.min(bound, current + 1) : bound;
        if (wanted <= current) return Plan.failed(Outcome.NOTHING_TO_ADD);

        // All that is wanted first: an inventory stack used up can free the slot a drained container needs. Below that,
        // if n crafts fit, fewer do too.
        Layout best = layout(state, wanted);
        int low = current + 1;
        int high = best == null ? wanted - 1 : low - 1;
        while (low <= high) {
            final int middle = (low + high) >>> 1;
            final Layout layout = layout(state, middle);
            if (layout == null) {
                high = middle - 1;
            } else {
                best = layout;
                low = middle + 1;
            }
        }
        if (best == null) return Plan.failed(current > 0 ? Outcome.NOTHING_TO_ADD : Outcome.MISSING);

        for (Stack stack : foreign) {
            if (give(best.inventory, stack.kind(), stack.count(), maxStack) > 0) return Plan.failed(Outcome.NO_ROOM);
        }
        // as in GT5: what the machine had made goes to the inventory, as far as it fits
        for (Slot made : best.outputs) {
            if (made.count > 0) made.count = give(best.inventory, made.kind, made.count, maxStack);
        }
        return new Plan(Outcome.MOVED, best.crafts, best.inputs.stream().map(Slot::stack).toList(),
                best.outputs.stream().map(Slot::stack).toList(), best.inventory.stream().map(Slot::stack).toList(),
                best.tanks, best.fromOutput);
    }

    /** Joins the ingredients that accept the same items: recipes list more than a stack of one over several slots. */
    private static List<Need> merge(List<Need> needs) {
        final List<Need> merged = new ArrayList<>();
        for (Need need : needs) {
            int same = 0;
            while (same < merged.size() && !(merged.get(same).kinds().equals(need.kinds())
                    && (merged.get(same).perCraft() == 0) == (need.perCraft() == 0))) {
                same++;
            }
            if (same == merged.size()) {
                merged.add(need);
            } else {
                final Need first = merged.get(same);
                merged.set(same, new Need(first.kinds(), first.exact(), first.perCraft() + need.perCraft()));
            }
        }
        return merged;
    }

    private static int count(Map<Integer, Integer> kinds) {
        return kinds.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Complete crafts the machine holds now. One that consumes nothing counts as one once it is complete. */
    private static int currentCrafts(State state) {
        int crafts = Integer.MAX_VALUE;
        for (int i = 0; i < state.needs().size(); i++) {
            final int amount = state.needs().get(i).perCraft();
            final int there = count(state.present().get(i));
            if (amount == 0) {
                if (there == 0) return 0;
            } else {
                crafts = Math.min(crafts, there / amount);
            }
        }
        for (Fluid fluid : state.fluids()) {
            if (!fluid.kept()) crafts = Math.min(crafts, fluid.tank() / fluid.perCraft());
            else if (fluid.tank() < fluid.perCraft()) return 0;
        }
        return crafts == Integer.MAX_VALUE ? 1 : crafts;
    }

    /** No more crafts than the machine and the inventory hold together. */
    private static int upperBound(State state) {
        long bound = MOST;
        boolean consumes = false;
        for (int i = 0; i < state.needs().size(); i++) {
            final Need need = state.needs().get(i);
            if (need.perCraft() == 0) continue;
            consumes = true;
            long have = count(state.present().get(i));
            for (Stack s : state.outputs()) if (need.kinds().contains(s.kind())) have += s.count();
            for (Stack s : state.inventory()) if (need.kinds().contains(s.kind())) have += s.count();
            bound = Math.min(bound, have / need.perCraft());
        }
        for (Fluid fluid : state.fluids()) {
            if (fluid.kept()) continue;
            consumes = true;
            long have = (long) fluid.tank() + fluid.output();
            for (Stack s : state.inventory()) {
                if (s.count() > 0) have += (long) fluid.containers().amountIn(s.kind()) * s.count();
            }
            bound = Math.min(bound, Math.min(have, fluid.capacity()) / fluid.perCraft());
        }
        return consumes ? (int) bound : (int) Math.min(bound, 1);
    }

    private record Layout(int crafts, List<Slot> inputs, List<Slot> outputs, List<Slot> inventory, int[] tanks,
            int[] fromOutput) {}

    private static List<Slot> copy(List<Stack> stacks) {
        final List<Slot> out = new ArrayList<>(stacks.size());
        for (Stack s : stacks) out.add(new Slot(s.kind(), s.count()));
        return out;
    }

    /** The machine and the inventory with this many crafts in the machine, or null when that cannot be. */
    private static Layout layout(State state, int crafts) {
        for (Fluid fluid : state.fluids()) {
            if (!fluid.kept() && (long) fluid.perCraft() * crafts > fluid.capacity()) return null;
        }
        final List<Slot> outputs = copy(state.outputs());
        final List<Slot> inventory = copy(state.inventory());

        final List<Map<Integer, Integer>> groups = new ArrayList<>();
        for (Map<Integer, Integer> there : state.present()) groups.add(new LinkedHashMap<>(there));
        // the choosiest ingredient takes first, so that a looser one does not use up the only kind it can have
        final List<Integer> order = new ArrayList<>();
        for (int i = 0; i < state.needs().size(); i++) order.add(i);
        order.sort(Comparator.comparingInt(i -> state.needs().get(i).kinds().size()));
        for (int i : order) {
            final Need need = state.needs().get(i);
            final int there = count(groups.get(i));
            final long missing = need.perCraft() > 0 ? (long) need.perCraft() * crafts - there : there > 0 ? 0 : 1;
            if (missing > 0 && !take(List.of(outputs, inventory), need, missing, groups.get(i))) return null;
        }

        final int[] tanks = new int[state.fluids().size()];
        final int[] fromOutput = new int[tanks.length];
        for (int i = 0; i < tanks.length; i++) {
            final Fluid fluid = state.fluids().get(i);
            long missing = (fluid.kept() ? fluid.perCraft() : (long) fluid.perCraft() * crafts) - fluid.tank();
            fromOutput[i] = (int) Math.max(0, Math.min(missing, fluid.output()));
            tanks[i] = fluid.tank() + fromOutput[i];
            missing -= fromOutput[i];
            if (missing <= 0) continue;
            final long poured = pour(inventory, fluid.containers(), missing, fluid.capacity() - tanks[i], state.maxStack());
            if (poured < 0) return null;
            tanks[i] += (int) poured;
        }

        // the ingredients go into the input slots in order, so that what was spread over them is gathered again
        final List<Slot> inputs = new ArrayList<>(state.slots());
        for (int i = 0; i < state.slots(); i++) inputs.add(new Slot(-1, 0));
        int slot = 0;
        for (Map<Integer, Integer> group : groups) {
            for (Map.Entry<Integer, Integer> kind : group.entrySet()) {
                int left = kind.getValue();
                while (left > 0) {
                    while (slot < state.slots() && state.limit().of(slot, kind.getKey()) <= 0) slot++;
                    if (slot >= state.slots()) return null;
                    final int amount = Math.min(left, state.limit().of(slot, kind.getKey()));
                    inputs.get(slot).kind = kind.getKey();
                    inputs.get(slot).count = amount;
                    slot++;
                    left -= amount;
                }
            }
        }
        return new Layout(crafts, inputs, outputs, inventory, tanks, fromOutput);
    }

    /**
     * Takes items for an ingredient from the sources, in order: the kinds already in the machine first, then those the
     * recipe names exactly, then those there is most of, so the recipe uses as few slots as possible.
     */
    private static boolean take(List<List<Slot>> sources, Need need, long amount, Map<Integer, Integer> group) {
        final Map<Integer, Integer> kinds = new LinkedHashMap<>();
        for (List<Slot> source : sources) {
            for (Slot s : source) if (s.count > 0 && need.kinds().contains(s.kind)) kinds.merge(s.kind, s.count, Integer::sum);
        }
        final List<Integer> order = new ArrayList<>(kinds.keySet());
        order.sort(Comparator.<Integer, Boolean>comparing(k -> !group.containsKey(k))
                .thenComparing(k -> !need.exact().contains(k))
                .thenComparing(k -> -kinds.get(k)));
        for (int kind : order) {
            for (List<Slot> source : sources) {
                for (Slot s : source) {
                    if (amount <= 0) return true;
                    if (s.count <= 0 || s.kind != kind) continue;
                    final int taken = (int) Math.min(amount, s.count);
                    group.merge(kind, taken, Integer::sum);
                    s.count -= taken;
                    amount -= taken;
                }
            }
        }
        return amount <= 0;
    }

    /**
     * Drains the fluid out of the carried containers, the emptiest first, and puts the drained containers back. Returns how
     * much was poured, which can be more than needed but never more than the room in the tank, or -1 when there is not
     * enough or no room for a drained container.
     */
    private static long pour(List<Slot> inventory, Containers containers, long missing, long room, IntUnaryOperator maxStack) {
        final List<Slot> holding = new ArrayList<>();
        for (Slot s : inventory) if (s.count > 0 && containers.amountIn(s.kind) > 0) holding.add(s);
        holding.sort(Comparator.comparingInt(s -> containers.amountIn(s.kind)));
        long poured = 0;
        for (Slot s : holding) {
            while (missing > 0 && s.count > 0) {
                final int content = containers.amountIn(s.kind);
                if (content <= 0) break;
                int amount = (int) Math.min(missing, content);
                int rest = containers.drain(s.kind, amount);
                if (rest == CANNOT) {
                    // cannot be partly drained: used whole when the tank has room for all of it
                    if (poured + content > room) break;
                    amount = content;
                    rest = containers.drain(s.kind, amount);
                    if (rest == CANNOT) break;
                }
                if (s.count == 1) {
                    s.kind = rest;
                    s.count = rest == GONE ? 0 : 1;
                } else {
                    s.count--;
                    if (rest != GONE && give(inventory, rest, 1, maxStack) > 0) return -1;
                }
                poured += amount;
                missing -= amount;
            }
            if (missing <= 0) break;
        }
        return missing > 0 ? -1 : poured;
    }

    /** Puts items into the slots, onto the same kind first; returns how many did not fit. */
    private static int give(List<Slot> slots, int kind, int count, IntUnaryOperator maxStack) {
        final int max = maxStack.applyAsInt(kind);
        for (Slot s : slots) {
            if (count <= 0) return 0;
            if (s.count <= 0 || s.kind != kind) continue;
            final int moved = Math.max(0, Math.min(count, max - s.count));
            s.count += moved;
            count -= moved;
        }
        for (Slot s : slots) {
            if (count <= 0) return 0;
            if (s.count > 0) continue;
            s.kind = kind;
            s.count = Math.min(count, max);
            count -= s.count;
        }
        return Math.max(0, count);
    }
}
