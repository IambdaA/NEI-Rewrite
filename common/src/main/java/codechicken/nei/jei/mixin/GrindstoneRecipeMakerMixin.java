package codechicken.nei.jei.mixin;

import java.util.stream.Stream;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * JEI 15.59, the JEI All the Mods 9 Expert ships and the one NEI carries for 1.20.1, makes a grindstone recipe for every
 * enchantment, level and item that takes it (151,058 in that pack). Its grindstone category then throws on each one
 * ("All slots must have the same number of ingredients in order to create a focus link"), because the empty bottom slot
 * is dropped but still linked, so JEI never shows them. Making them still costs a few seconds of JEI's start. This skips
 * making them; the grindstone's repair recipes stay. JeiFixPlugin keeps it out of a JEI whose category handles them.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.plugins.vanilla.grindstone.GrindstoneRecipeMaker", remap = false)
public abstract class GrindstoneRecipeMakerMixin {
    @Inject(method = "getDisenchantRecipes", at = @At("HEAD"), cancellable = true, remap = false)
    private static void nei$skipDisenchantRecipes(CallbackInfoReturnable<Stream<?>> cir) {
        cir.setReturnValue(Stream.empty());
    }
}
