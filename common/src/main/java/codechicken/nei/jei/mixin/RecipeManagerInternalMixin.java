package codechicken.nei.jei.mixin;

import java.util.List;

import codechicken.nei.jei.start.ParallelIndex;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import java.util.EnumMap;
import java.util.Set;

import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.library.ingredients.RecipeIngredientSupplier;
import mezz.jei.library.recipes.collect.RecipeMap;
import mezz.jei.library.recipes.collect.RecipeTypeDataMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets {@link ParallelIndex} work out the ingredients of a big batch of recipes on several threads before JEI adds
 * them. JEI's own checks, order and error messages stay as they are.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.recipes.RecipeManagerInternal", remap = false)
public abstract class RecipeManagerInternalMixin {
    @Shadow @Final private RecipeTypeDataMap recipeTypeDataMap;
    @Shadow @Final private IIngredientManager ingredientManager;
    @Shadow @Final private EnumMap<RecipeIngredientRole, RecipeMap> recipeMaps;

    @Inject(method = "addRecipes", at = @At("HEAD"), remap = false)
    private <T> void nei$prepare(RecipeType<T> recipeType, List<T> recipes, CallbackInfo ci) {
        try {
            ParallelIndex.prepare(recipeTypeDataMap, recipeType, recipes, ingredientManager, recipeMaps.keySet());
        } catch (RuntimeException | LinkageError e) {
            ParallelIndex.done(); // JEI adds them one by one, and reports a bad type itself
        }
    }

    @Inject(method = "addRecipes", at = @At("RETURN"), remap = false)
    private void nei$done(CallbackInfo ci) {
        ParallelIndex.done();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Redirect(method = "addRecipe", remap = false, at = @At(value = "INVOKE", remap = false,
        target = "Lmezz/jei/library/util/IngredientSupplierHelper;getIngredientSupplier(Ljava/lang/Object;Lmezz/jei/api/recipe/category/IRecipeCategory;Lmezz/jei/api/runtime/IIngredientManager;Ljava/util/Set;)Lmezz/jei/library/ingredients/RecipeIngredientSupplier;"))
    private RecipeIngredientSupplier nei$supplier(Object recipe, IRecipeCategory category, IIngredientManager manager, Set roles) {
        return ParallelIndex.supplier(recipe, category, manager, roles);
    }
}
