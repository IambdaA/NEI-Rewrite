package codechicken.nei.fabric.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import codechicken.nei.item.CreativeTabs;
import net.minecraft.world.item.CreativeModeTab;

/**
 * NEI builds the creative tabs one per tick ({@link CreativeTabs}) and then lets the game's own call finish the build,
 * because Fabric API gives the tabs their pages at the end of that call. This keeps that call from building a tab a
 * second time.
 */
@Mixin(CreativeModeTab.class)
public abstract class CreativeModeTabMixin {

    @Inject(method = "buildContents", at = @At("HEAD"), cancellable = true, require = 0)
    private void nei$builtAlready(CreativeModeTab.ItemDisplayParameters params, CallbackInfo ci) {
        if (CreativeTabs.builtAlready((CreativeModeTab) (Object) this, params)) ci.cancel();
    }
}
