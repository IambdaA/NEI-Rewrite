package codechicken.nei.api;

/**
 * Tells NEI what a mod knows about its recipes: result chances, inputs a craft does not use up, what a craft leaves behind.
 * Register one with {@link API#addRecipeFactsProvider}.
 *
 * <p>NEI asks once for every recipe it reads, with the recipe object as the mod gave it to JEI (the object a JEI recipe
 * category is built on). Return null for a recipe that is not yours. It can be called from any thread, for hundreds of
 * thousands of recipes in a large pack, so be quick and don't block. A provider that throws is skipped for that recipe.
 */
public interface RecipeFactsProvider {

    /** The facts of this recipe, or null when it is not one this provider knows. */
    RecipeFacts facts(Object recipe);
}
