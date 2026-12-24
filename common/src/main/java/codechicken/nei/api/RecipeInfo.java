package codechicken.nei.api;

import java.util.List;

import net.minecraft.world.item.ItemStack;

/**
 * A read-only view of one recipe in NEI's recipe window. Every list and stack is a copy; changing them changes nothing.
 *
 * @param id        the recipe's id; keep it to open the recipe again later ({@link API#openRecipe})
 * @param type      the recipe type's title as the window's tab shows it, in the player's language (e.g. "Shaped Crafting")
 * @param inputs    one entry per input slot, each the stacks that slot accepts (several for a tag or a cycling slot)
 * @param outputs   one stack per result slot
 * @param catalysts the machines that make this recipe (the station column); empty when the recipe names none
 * @param inputFacts  one {@link Fact} per entry of {@code inputs}, in the same order (empty for a recipe made by an older caller)
 * @param outputFacts one {@link Fact} per entry of {@code outputs}, in the same order
 * @param crafting    whether this is a crafting recipe, made in a crafting grid (shaped, shapeless or a mod's own kind)
 */
public record RecipeInfo(RecipeId id, String type, List<List<ItemStack>> inputs, List<ItemStack> outputs, List<ItemStack> catalysts,
        List<Fact> inputFacts, List<Fact> outputFacts, boolean crafting) {

    /** A recipe that is not known to be a crafting recipe. */
    public RecipeInfo(RecipeId id, String type, List<List<ItemStack>> inputs, List<ItemStack> outputs, List<ItemStack> catalysts,
            List<Fact> inputFacts, List<Fact> outputFacts) {
        this(id, type, inputs, outputs, catalysts, inputFacts, outputFacts, false);
    }

    /** A recipe with no facts beyond its stacks: every result always drops, every input is used up. */
    public RecipeInfo(RecipeId id, String type, List<List<ItemStack>> inputs, List<ItemStack> outputs, List<ItemStack> catalysts) {
        this(id, type, inputs, outputs, catalysts, List.of(), List.of());
    }

    /**
     * What NEI knows about one slot beyond its stacks.
     *
     * @param chance    for a result: how likely it drops, 1 for always; NaN when it drops only sometimes and nobody says how
     *                  often. Always 1 for an input.
     * @param consumed  for an input: false when a craft does not use it up
     * @param remainder for an input: what a craft leaves in its place, or an empty stack
     */
    public record Fact(float chance, boolean consumed, ItemStack remainder) {

        /** The plain case: always, used up, nothing left. */
        public static final Fact PLAIN = new Fact(1f, true, ItemStack.EMPTY);

        /** Whether a result drops only sometimes. */
        public boolean chanced() {
            return !(chance >= 1f);
        }
    }
}
