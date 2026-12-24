package codechicken.nei.jei.mixin;

import java.lang.invoke.MethodHandles;
import java.util.function.Consumer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import codechicken.nei.jei.SpoutRecipes;
import mezz.jei.api.runtime.IIngredientManager;

/** Create's spout recipes, made on several threads while JEI loads in the background: see {@link SpoutRecipes}. */
@Pseudo
@Mixin(targets = "com.simibubi.create.compat.jei.category.SpoutCategory", remap = false)
public abstract class SpoutCategoryMixin {
    @Inject(method = "consumeRecipes(Ljava/util/function/Consumer;Lmezz/jei/api/runtime/IIngredientManager;)V", at = @At("HEAD"),
            cancellable = true, remap = false)
    private static void nei$onSeveralThreads(Consumer<Object> consumer, IIngredientManager manager, CallbackInfo ci) {
        if (SpoutRecipes.make(MethodHandles.lookup(), consumer, manager)) ci.cancel();
    }
}
