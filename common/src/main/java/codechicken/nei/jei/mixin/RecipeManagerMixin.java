package codechicken.nei.jei.mixin;

import java.util.Collection;
import java.util.List;

import codechicken.nei.jei.NEIJeiPlugin;
import mezz.jei.api.recipe.types.IRecipeType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells NEI when a mod hides, shows or adds recipes through JEI's runtime while the game runs. NEI keeps its own list of
 * JEI's recipes, and JEI has no event for this.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.recipes.RecipeManager", remap = false)
public abstract class RecipeManagerMixin {
    @Inject(method = "addRecipes", at = @At("TAIL"), remap = false)
    private void nei$added(IRecipeType<?> type, List<?> recipes, CallbackInfo ci) {
        NEIJeiPlugin.recipesChanged(type.getUid().toString());
    }

    @Inject(method = {"hideRecipes", "unhideRecipes"}, at = @At("TAIL"), remap = false)
    private void nei$shownOrHidden(IRecipeType<?> type, Collection<?> recipes, CallbackInfo ci) {
        NEIJeiPlugin.recipesChanged(type.getUid().toString());
    }

    @Inject(method = {"hideRecipeCategory", "unhideRecipeCategory"}, at = @At("TAIL"), remap = false)
    private void nei$categoryShownOrHidden(IRecipeType<?> type, CallbackInfo ci) {
        NEIJeiPlugin.recipesChanged(type.getUid().toString());
    }
}
