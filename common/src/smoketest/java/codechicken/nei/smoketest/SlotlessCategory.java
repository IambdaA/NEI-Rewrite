package codechicken.nei.smoketest;

import java.util.List;

import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * A JEI category without a single visible slot, like Tetra's module pages: its recipes only name invisible ingredients.
 * Registered only after the script's {@code api slotlesson}, so other runs see no extra tab.
 */
final class SlotlessCategory implements IRecipeCategory<Integer> {

    static final List<Integer> PAGES = List.of(1, 2, 3);

    static final IRecipeType<Integer> TYPE = IRecipeType.create("nei_smoketest", "slotless", Integer.class);

    static volatile boolean on;

    static void registerCategory(IRecipeCategoryRegistration registration) {
        if (on) registration.addRecipeCategories(new SlotlessCategory());
    }

    static void registerRecipes(IRecipeRegistration registration) {
        if (on) registration.addRecipes(TYPE, PAGES);
    }

    @Override
    public IRecipeType<Integer> getRecipeType() {
        return TYPE;
    }

    @Override
    public Component getTitle() {
        return Component.literal("Slotless test");
    }

    @Override
    public int getWidth() {
        return 100;
    }

    @Override
    public int getHeight() {
        return 40;
    }

    @Override
    public IDrawable getIcon() {
        return null;
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, Integer page, IFocusGroup focuses) {
        if (page == 1) builder.addInvisibleIngredients(RecipeIngredientRole.OUTPUT).addItemStack(new ItemStack(Items.EMERALD));
        if (page == 2) builder.addInvisibleIngredients(RecipeIngredientRole.INPUT).addItemStack(new ItemStack(Items.ECHO_SHARD));
    }
}
