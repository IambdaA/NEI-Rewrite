package codechicken.nei.api;

import java.util.Arrays;

/**
 * Which alternative each input slot of a recipe shows: one index per entry of {@link RecipeInfo#inputs()}, in the same
 * order, into that entry's list of stacks. A slot with one stack is always 0. Save it with {@link #toArray()} and read it
 * back with {@link #of}; an index that no longer fits (the recipe changed) falls back to the first stack.
 */
public final class RecipeSelection {

    /** Every slot on its first stack. */
    public static final RecipeSelection FIRST = new RecipeSelection(new int[0]);

    private final int[] picks;

    private RecipeSelection(int[] picks) {
        this.picks = picks;
    }

    /** A selection from saved indices; null or empty means every slot on its first stack. */
    public static RecipeSelection of(int... picks) {
        return picks == null || picks.length == 0 ? FIRST : new RecipeSelection(picks.clone());
    }

    /** The index for input slot {@code slot}, or 0 when the selection does not name one. */
    public int pick(int slot) {
        return slot >= 0 && slot < picks.length ? Math.max(0, picks[slot]) : 0;
    }

    /** How many slots the selection names. */
    public int size() {
        return picks.length;
    }

    /** The indices, for saving (a copy). */
    public int[] toArray() {
        return picks.clone();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof RecipeSelection s && Arrays.equals(picks, s.picks);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(picks);
    }

    @Override
    public String toString() {
        return Arrays.toString(picks);
    }
}
