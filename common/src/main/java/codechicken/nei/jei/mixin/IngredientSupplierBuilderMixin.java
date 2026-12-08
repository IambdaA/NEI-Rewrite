package codechicken.nei.jei.mixin;

import codechicken.nei.jei.IgnoredJeiSlot;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.recipe.RecipeIngredientRole;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Older JEI (before 15.71 for Minecraft 1.20.1, 19.66, 29.49 and 30.44 for the later versions) gives every furnace,
 * blast furnace and smoker recipe a render-only slot that lists every fuel in the game, and adds all of those fuels to
 * each recipe while it indexes recipes. All the Mods 9 Expert ships JEI 15.59, where this was about a minute of JEI's
 * start. Newer JEI leaves render-only slots out of the index, since they are only drawn, and this does the same for the
 * older ones. JeiFixPlugin keeps it out of a JEI that already does it. The builder patched here is only used for the
 * index and JEI's debug output, so recipe screens still show the fuels.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.gui.recipes.supplier.builder.IngredientSupplierBuilder", remap = false)
public abstract class IngredientSupplierBuilderMixin {
    @Inject(method = "addSlot(Lmezz/jei/api/recipe/RecipeIngredientRole;)Lmezz/jei/api/gui/builder/IRecipeSlotBuilder;",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void nei$skipRenderOnlySlot(RecipeIngredientRole role, CallbackInfoReturnable<IRecipeSlotBuilder> cir) {
        if (role == RecipeIngredientRole.RENDER_ONLY) {
            cir.setReturnValue(IgnoredJeiSlot.INSTANCE);
        }
    }
}
