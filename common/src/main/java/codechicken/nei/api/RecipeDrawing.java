package codechicken.nei.api;

import java.util.Optional;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/**
 * One recipe drawn the way NEI's recipe window draws it, for a mod to put somewhere else: a panel, a book page, a texture
 * on a block. Made by {@link API#createRecipeDrawing}. It shows the alternatives of a {@link RecipeSelection} and never
 * cycles, hovers or draws NEI's buttons.
 *
 * <p>Keep one per recipe you show and draw it as often as you like. It finds its recipe again by itself after the recipes
 * reload, so {@link #status()} can change between two calls. Client thread only.
 */
public interface RecipeDrawing {

    /** Where the recipe stands. */
    enum Status {
        /** Found, with every saved alternative. */
        READY,
        /** Found, but a saved alternative no longer exists: the slot shows its first stack. */
        CHOICES_ADJUSTED,
        /** The recipe is gone (the pack changed it). Nothing is drawn. */
        MISSING,
        /** Found, but more than one recipe has this id; the first is drawn. */
        AMBIGUOUS,
        /** The recipes are not loaded yet (just after joining). Nothing is drawn; ask again later. */
        LOADING
    }

    Status status();

    /** The recipe type's name as NEI's tab shows it, in the player's language; "" while there is no recipe. */
    String title();

    /** The recipe as {@link API#findRecipe} gives it, or empty while there is no recipe. */
    Optional<RecipeInfo> info();

    /** Width of the recipe in GUI pixels, as NEI lays it out (at least 166, NEI's recipe width). */
    int width();

    /** Height of the recipe in GUI pixels, as NEI lays it out (65 for recipes NEI draws itself). */
    int height();

    /**
     * Draws the recipe with its top-left corner at (x, y): slots, items with their counts, fluids, arrows and the text the
     * recipe window shows, on the grey of the vanilla screen (recipes of JEI categories have no background). Draws into whatever {@code g} draws into, so a mod that wants a texture makes {@code g} write
     * to its own render target.
     *
     * @param animationTime ticks for NEI's own progress arrows and flames: 0 draws them empty, larger values fill them as
     *                      the recipe window would after that many ticks. Recipes that JEI's categories draw run their own
     *                      animations.
     */
    void draw(GuiGraphicsExtractor g, int x, int y, float animationTime);

    /** The item or fluid (as its display item) at (mx, my), measured from the recipe's top-left corner; empty if none. */
    Optional<ItemStack> hoveredStack(int mx, int my);
}
