package codechicken.nei.api;

import java.util.List;

import net.minecraft.world.item.ItemStack;

/**
 * What a mod knows about one recipe that a list of stacks cannot say: how often a result drops, which inputs a craft leaves
 * alone, and what a craft leaves behind. A {@link RecipeFactsProvider} returns one for the recipes it knows; NEI's crafting
 * chain and recipe window read them.
 *
 * <p>Each entry names a stack the way the recipe shows it (item and amount); NEI finds the slot that shows it. List only
 * the entries that differ from the plain case (a result that always drops, an input a craft uses up, nothing left behind).
 *
 * @param inputs  facts about inputs
 * @param outputs facts about results
 */
public record RecipeFacts(List<Entry> inputs, List<Entry> outputs) {

    public RecipeFacts {
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
    }

    /** No facts. */
    public static RecipeFacts none() {
        return new RecipeFacts(List.of(), List.of());
    }

    /**
     * @param stack     the item (a stack as the recipe shows it; its count is the amount the recipe uses or makes)
     * @param chance    for a result: the chance it drops, above 0 and at most 1 (1 is always). Ignored for an input.
     * @param consumed  for an input: false when a craft does not use it up (a programmed circuit, a mold). Ignored for a result.
     * @param remainder for an input: what a craft leaves in its place (a bucket), or an empty stack. Ignored for a result.
     */
    public record Entry(ItemStack stack, float chance, boolean consumed, ItemStack remainder) {

        public Entry {
            stack = stack == null ? ItemStack.EMPTY : stack.copy();
            remainder = remainder == null ? ItemStack.EMPTY : remainder.copy();
        }

        /** A result that drops with this chance. */
        public static Entry output(ItemStack stack, float chance) {
            return new Entry(stack, chance, true, ItemStack.EMPTY);
        }

        /** An input a craft does not use up. */
        public static Entry kept(ItemStack stack) {
            return new Entry(stack, 1f, false, ItemStack.EMPTY);
        }

        /** An input that leaves this behind. */
        public static Entry leaving(ItemStack stack, ItemStack remainder) {
            return new Entry(stack, 1f, true, remainder);
        }
    }
}
