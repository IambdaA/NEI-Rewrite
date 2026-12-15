package codechicken.nei.jei.mixin;

import java.util.List;

import codechicken.nei.jei.start.InstalledJeiStarter;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.runtime.config.IJeiConfigManager;
import mezz.jei.common.config.ClientConfigs;
import mezz.jei.library.config.ColorNameConfig;
import mezz.jei.library.config.ModIdFormatConfig;
import mezz.jei.library.config.RecipeCategorySortingConfig;
import mezz.jei.library.plugins.vanilla.VanillaPlugin;
import mezz.jei.library.startup.StartData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hands an installed JEI's start and stop to {@link InstalledJeiStarter}, which loads JEI's recipes in the background.
 * When it says no (option off, JEI's own start called from it), JEI's own code runs as before. JeiFixPlugin only lets
 * this in when the installed JEI has every field and method that class uses.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.startup.JeiStarter", remap = false)
public abstract class JeiStarterMixin {
    @Shadow @Final private StartData data;
    @Shadow @Final private List<IModPlugin> plugins;
    @Shadow @Final private VanillaPlugin vanillaPlugin;
    @Shadow @Final private ModIdFormatConfig modIdFormatConfig;
    @Shadow @Final private ColorNameConfig colorNameConfig;
    @Shadow @Final private RecipeCategorySortingConfig recipeCategorySortingConfig;
    @Shadow @Final private IJeiConfigManager configManagerForPlugins;
    @Shadow @Final private ClientConfigs jeiClientConfigs;
    @Shadow private boolean running;

    @Shadow public abstract void start();

    @Unique
    private InstalledJeiStarter nei$starter;

    @Inject(method = "start", at = @At("HEAD"), cancellable = true, remap = false)
    private void nei$start(CallbackInfo ci) {
        if (nei$starter().start()) {
            ci.cancel();
        }
    }

    @Inject(method = "stop", at = @At("HEAD"), cancellable = true, remap = false)
    private void nei$stop(CallbackInfo ci) {
        if (nei$starter().stop()) {
            ci.cancel();
        }
    }

    @Unique
    private InstalledJeiStarter nei$starter() {
        if (nei$starter == null) {
            nei$starter = new InstalledJeiStarter(data, plugins, vanillaPlugin, modIdFormatConfig, colorNameConfig,
                recipeCategorySortingConfig, configManagerForPlugins, jeiClientConfigs, () -> start(), () -> running);
        }
        return nei$starter;
    }
}
