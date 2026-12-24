package codechicken.nei.jei.mixin;

import java.util.Map;
import java.util.Set;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.ingredients.subtypes.UidContext;

/**
 * JEI asks for every ingredient of every recipe page whether a mod removed or hid it, and makes the stack and its uid
 * to look that up. While no mod has removed or hidden anything the answer is no without them.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.ingredients.IngredientBlacklistInternal", remap = false)
public abstract class IngredientBlacklistMixin {
    @Shadow
    @Final
    private Set<Object> removedIngredientUids;
    @Shadow
    @Final
    private Map<UidContext, Set<Object>> hiddenIngredientUids;

    @Inject(method = "isIngredientRemoved", at = @At("HEAD"), cancellable = true, remap = false)
    private void nei$noneRemoved(CallbackInfoReturnable<Boolean> cir) {
        if (removedIngredientUids.isEmpty()) cir.setReturnValue(false);
    }

    @Inject(method = "isIngredientHidden", at = @At("HEAD"), cancellable = true, remap = false)
    private void nei$noneHidden(ITypedIngredient<?> ingredient, IIngredientHelper<?> helper, UidContext context,
            CallbackInfoReturnable<Boolean> cir) {
        final Set<Object> hidden = hiddenIngredientUids.get(context);
        if (hidden == null || hidden.isEmpty()) cir.setReturnValue(false);
    }
}
