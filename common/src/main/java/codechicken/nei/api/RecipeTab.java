package codechicken.nei.api;

/**
 * One recipe type, which the recipe window shows as a tab.
 *
 * @param id    stays the same in every language: a JEI category's id ({@code "mymod:crushing"}), {@code "nei:shaped_crafting"}
 *              and the like for the types NEI draws itself, {@code "nei:station/minecraft/furnace"} for one named after its
 *              block, and {@code "title:..."} for recipes a mod gave NEI without either
 * @param title the tab's name in the player's language
 */
public record RecipeTab(String id, String title) {}
