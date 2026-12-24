package codechicken.nei.fabric.mixin;

import codechicken.nei.client.ClientHooks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NeoForge's {@code ScreenEvent.Render.Background}: NEI's panels are drawn right after the screen's background and before
 * its slots, tooltips and potion effect boxes, so those end up over the panels. (Placed like JEI's own hook.)
 *
 * <p>Also NeoForge's cancellable {@code ScreenEvent.Render.Pre}, which lets NEI's recipe and tree windows stand in for the
 * screen. It wraps the whole draw, as NeoForge's does: a container's background, and what a subclass draws after its
 * superclass (the recipe book), are skipped with the rest.
 */
@Mixin(Screen.class)
public abstract class ScreenMixin {

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At("HEAD"), cancellable = true)
    private void nei$renderPre(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        final int mouseX = graphics.mouseX();
        final int mouseY = graphics.mouseY();
        final float partialTick = graphics.partialTicks();
        if (ClientHooks.renderPre((Screen) (Object) this, graphics, mouseX, mouseY, partialTick)) ci.cancel();
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", ordinal = 0, shift = At.Shift.AFTER))
    private void nei$background(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        final int mouseX = graphics.mouseX();
        final int mouseY = graphics.mouseY();
        final float partialTick = graphics.partialTicks();
        ClientHooks.renderBackground((Screen) (Object) this, graphics, mouseX, mouseY, partialTick);
    }
}
