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
 * A JEI category taller than NEI's recipe window, like the shepherd's trades of mobsinfo, with a tooltip of its own over an
 * area without a slot and an invisible ingredient beside its visible slots.
 * Registered only after the script's {@code api tallon}, so other runs see no extra tab.
 */
final class TallCategory implements IRecipeCategory<Integer> {

    static final List<Integer> PAGES = List.of(1, 2);

    static final IRecipeType<Integer> TYPE = IRecipeType.create("nei_smoketest", "tall", Integer.class);

    static volatile boolean on;

    static void registerCategory(IRecipeCategoryRegistration registration) {
        if (on) registration.addRecipeCategories(new TallCategory());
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
        return Component.literal("Tall test");
    }

    @Override
    public int getWidth() {
        return 120;
    }

    @Override
    public int getHeight() {
        return 400;
    }

    @Override
    public IDrawable getIcon() {
        return null;
    }

    /** How often NEI asked for the category's own tooltip over its text area (30 to 60, 0 to 20). */
    static volatile int tooltips;

    @Override
    public void getTooltip(mezz.jei.api.gui.builder.ITooltipBuilder tooltip, Integer page, mezz.jei.api.gui.ingredient.IRecipeSlotsView slots,
            double x, double y) {
        if (x < 30 || x >= 60 || y < 0 || y >= 20) return;
        tooltips++;
        tooltip.add(Component.literal("qol-page"));
        tooltip.add(Component.literal("Can take a while to load!"));
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, Integer page, IFocusGroup focuses) {
        builder.addSlot(RecipeIngredientRole.INPUT, 0, 0).addItemStack(new ItemStack(Items.BLAZE_ROD));
        builder.addSlot(RecipeIngredientRole.OUTPUT, 60, 382).addItemStack(new ItemStack(Items.CLOCK));
        if (page == 1) builder.addInvisibleIngredients(RecipeIngredientRole.INPUT).addItemStack(new ItemStack(Items.TOTEM_OF_UNDYING));
    }
}
