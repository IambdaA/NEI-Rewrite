package codechicken.nei.jei.mixin;

import codechicken.nei.jei.start.InstalledJeiStarter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Tells {@link InstalledJeiStarter} which plugin threw. JEI's PluginCaller catches the error and logs it with the
 * plugin's class as the first value; this reads that value and leaves the log line as it was.
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.load.PluginCaller", remap = false)
public abstract class PluginCallerMixin {
    @ModifyArg(method = "callOnPlugins", index = 1, remap = false,
        at = @At(value = "INVOKE", remap = false,
            target = "Lorg/apache/logging/log4j/Logger;error(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V"))
    private static Object nei$pluginFailed(Object pluginClass) {
        InstalledJeiStarter.pluginFailed(pluginClass);
        return pluginClass;
    }
}
