package codechicken.nei.api;

/**
 * For a JEI recipe category whose recipes are not all the same height (NEI's {@code IRecipeHandler.getRecipeHeight}).
 * Implement it on the class that implements JEI's {@code IRecipeCategory<T>}; NEI then gives each recipe of the category
 * a cell of its own height in the recipe window, and fills each page with as many recipes as fit, as GTNH's NEI does.
 * A category without it keeps one height for every recipe (JEI's {@code getHeight()}).
 *
 * <p>Called on the client thread, once per recipe the first time NEI lays it out, and again after the recipes reload.
 *
 * @param <T> the category's recipe type, the same object JEI passes to {@code setRecipe}
 */
public interface RecipeHeight<T> {

    /**
     * The height of this recipe in GUI pixels, without JEI's border; 0 or less for the category's own height. A height
     * above the category's {@code getHeight()} is allowed, but JEI only takes the mouse inside the category's area.
     */
    int recipeHeight(T recipe);
}
