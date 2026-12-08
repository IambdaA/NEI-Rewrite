package codechicken.nei.jei.mixin;

import java.util.List;

import codechicken.nei.jei.start.InstalledJeiStarter;
import mezz.jei.api.recipe.RecipeType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Some mods keep JEI's recipe registration and add recipes that the server sends after you join. While
 * {@link InstalledJeiStarter} loads JEI in the background, those additions wait and go in before the runtime is built
 * (see {@link InstalledJeiStarter#addLater}).
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.load.registration.RecipeRegistration", remap = false)
public abstract class RecipeRegistrationMixin {
    @Inject(method = "addRecipes", at = @At("HEAD"), cancellable = true, remap = false)
    private <T> void nei$addLater(RecipeType<T> recipeType, List<T> recipes, CallbackInfo ci) {
        if (InstalledJeiStarter.addLater(recipeType, recipes)) {
            ci.cancel();
        }
    }
}
