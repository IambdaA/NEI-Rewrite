package codechicken.nei.jei.mixin;

import java.util.Map;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * JEI asks for every ingredient of every recipe page whether the player hid it in JEI's edit mode, and makes two uids to
 * look that up. While the player has hidden nothing the answer is no without them.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.config.EditModeConfig", remap = false)
public abstract class EditModeConfigMixin {
    @Shadow
    @Final
    private Map<Object, ?> blacklist;

    @Inject(method = "isIngredientOnConfigBlacklist(Lmezz/jei/api/ingredients/ITypedIngredient;Lmezz/jei/api/ingredients/IIngredientHelper;)Z",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void nei$noneHidden(CallbackInfoReturnable<Boolean> cir) {
        if (blacklist.isEmpty()) cir.setReturnValue(false);
    }
}
