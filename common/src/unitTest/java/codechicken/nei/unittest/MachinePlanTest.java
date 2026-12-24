package codechicken.nei.unittest;

import java.util.List;
import java.util.Set;

import codechicken.nei.recipe.MachinePlan;
import codechicken.nei.recipe.MachinePlan.Fluid;
import codechicken.nei.recipe.MachinePlan.Need;
import codechicken.nei.recipe.MachinePlan.Outcome;
import codechicken.nei.recipe.MachinePlan.Stack;

/**
 * Filling a machine. Kinds: 1 iron, 2 copper, 3 a mold, 4 a water bucket, 5 an empty bucket, 6 a full cell that can be
 * partly drained, 7 the cell after that.
 */
final class MachinePlanTest {

    private MachinePlanTest() {}

    private static final Stack EMPTY = MachinePlan.EMPTY;

    private static final MachinePlan.Containers WATER = new MachinePlan.Containers() {

        @Override
        public int amountIn(int kind) {
            return kind == 4 || kind == 6 ? 1000 : kind == 7 ? 856 : 0;
        }

        @Override
        public int drain(int kind, int amount) {
            if (kind == 4) return amount == 1000 ? 5 : MachinePlan.CANNOT;
            return amount == 144 && kind == 6 ? 7 : MachinePlan.CANNOT;
        }
    };

    private static MachinePlan.Plan plan(List<Need> needs, List<Stack> inputs, List<Stack> inventory, List<Fluid> fluids,
            boolean addOne) {
        return MachinePlan.plan(needs, inputs, List.of(), inventory, fluids, (slot, kind) -> kind == 3 ? 1 : 64,
                kind -> 64, addOne);
    }

    private static Need need(int perCraft, Integer... kinds) {
        return new Need(Set.of(kinds), Set.of(), perCraft);
    }

    static void run(Check c) {
        final Need iron = need(2, 1);
        final Need metal = need(1, 1, 2);
        final Need mold = need(0, 3);

        final var full = plan(List.of(iron), List.of(EMPTY, EMPTY), List.of(new Stack(1, 11)), List.of(), false);
        c.eq("as many crafts as there are items for", 5, full.crafts());
        c.eq("two per craft, in the first slot", List.of(new Stack(1, 10), EMPTY), full.inputs());
        c.eq("only what is needed is taken", List.of(new Stack(1, 1)), full.inventory());

        final var one = plan(List.of(iron), List.of(new Stack(1, 4)), List.of(new Stack(1, 11)), List.of(), true);
        c.eq("one more craft than the machine holds", 3, one.crafts());
        c.eq("adds one craft's items", List.of(new Stack(1, 9)), one.inventory());

        final var tight = plan(List.of(iron, mold), List.of(EMPTY, EMPTY), List.of(new Stack(1, 640), new Stack(3, 1)),
                List.of(), false);
        c.eq("the slots limit the crafts when a mold takes one of them", 32, tight.crafts());
        c.eq("the mold goes in", new Stack(3, 1), tight.inputs().get(1));

        final var both = plan(List.of(metal, iron), List.of(EMPTY, EMPTY), List.of(new Stack(1, 8), new Stack(2, 4)),
                List.of(), false);
        c.eq("the looser ingredient leaves the only kind the other can use", 4, both.crafts());

        final var exact = plan(List.of(new Need(Set.of(1, 2), Set.of(2), 1)), List.of(EMPTY),
                List.of(new Stack(1, 64), new Stack(2, 5)), List.of(), false);
        c.eq("the kind the recipe names goes first", new Stack(2, 5), exact.inputs().get(0));

        final var other = plan(List.of(iron), List.of(new Stack(2, 7)), List.of(new Stack(1, 2), EMPTY), List.of(), false);
        c.eq("what does not belong goes back to the player", List.of(new Stack(2, 7), EMPTY), other.inventory());
        c.eq("and makes way", new Stack(1, 2), other.inputs().get(0));
        c.eq("nothing moves when it has nowhere to go", Outcome.NO_ROOM,
                plan(List.of(iron), List.of(new Stack(2, 7)), List.of(new Stack(1, 3)), List.of(), false).outcome());

        // a fluid and a circuit only: as many crafts as the fluid allows
        final var liquid = plan(List.of(), List.of(EMPTY), List.of(),
                List.of(new Fluid(250, false, 0, 1000, 8000, WATER)), false);
        c.eq("fluid alone counts as consumed", 4, liquid.crafts());
        c.eq("from the output tank", 1000, liquid.fromOutput()[0]);

        final var bucket = plan(List.of(iron), List.of(EMPTY), List.of(new Stack(1, 64), new Stack(4, 1)),
                List.of(new Fluid(250, false, 0, 0, 8000, WATER)), false);
        c.eq("the items follow the fluid", 4, bucket.crafts());
        c.eq("the bucket comes back empty", new Stack(5, 1), bucket.inventory().get(1));
        c.eq("its water is in the tank", 1000, bucket.tanks()[0]);

        final var small = plan(List.of(iron), List.of(EMPTY), List.of(new Stack(1, 64), new Stack(4, 1)),
                List.of(new Fluid(144, false, 0, 0, 500, WATER)), false);
        c.eq("a bucket that does not fit the tank stays full, and nothing is loaded", Outcome.MISSING, small.outcome());

        final var cell = plan(List.of(iron), List.of(EMPTY), List.of(new Stack(1, 2), new Stack(6, 1)),
                List.of(new Fluid(144, false, 0, 0, 500, WATER)), false);
        c.eq("a cell gives just what is needed", 144, cell.tanks()[0]);
        c.eq("and keeps the rest", new Stack(7, 1), cell.inventory().get(1));

        final var held = plan(List.of(iron), List.of(new Stack(1, 64)), List.of(new Stack(4, 1)),
                List.of(new Fluid(144, false, 144, 0, 8000, WATER)), true);
        c.eq("one more counts what the tank holds", 2, held.crafts());

        c.eq("nothing when not one craft can be made", Outcome.MISSING,
                plan(List.of(iron), List.of(EMPTY), List.of(new Stack(1, 1)), List.of(), false).outcome());
        c.eq("nothing without the mold", Outcome.MISSING,
                plan(List.of(iron, mold), List.of(EMPTY, EMPTY), List.of(new Stack(1, 8)), List.of(), false).outcome());
        c.eq("a full machine has nothing to add", Outcome.NOTHING_TO_ADD,
                plan(List.of(iron), List.of(new Stack(1, 64)), List.of(), List.of(), false).outcome());
    }
}
