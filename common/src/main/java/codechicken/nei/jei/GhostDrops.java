package codechicken.nei.jei;

import java.util.List;
import java.util.Optional;

import codechicken.nei.item.FluidDisplay;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.helpers.IPlatformFluidHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/**
 * NEI's drag onto a ghost target of a mod's screen, through JEI's ghost ingredient handlers: the first target under the mouse
 * takes the item (or the fluid, as JEI's fluid ingredient), then the handler is told the drop is complete. The item or fluid
 * is copied into the target, so the dragged stack is not used up. Set as {@code GhostTargets} by {@link NEIJeiPlugin}.
 */
final class GhostDrops {

    private GhostDrops() {}

    static boolean drop(IJeiRuntime runtime, Screen screen, double mx, double my, ItemStack stack) {
        final List<IGhostIngredientHandler<Screen>> handlers = runtime.getScreenHelper().getGhostIngredientHandlers(screen);
        if (handlers.isEmpty()) return false;

        if (FluidDisplay.is(stack)) {
            final Fluid fluid = FluidDisplay.fluidOf(stack);
            return fluid != null && dropFluid(runtime, handlers, screen, mx, my, fluid);
        }
        if (codechicken.nei.item.IngredientCarrier.is(stack)) { // a chemical: JEI's own ingredient for it
            final ITypedIngredient<?> other = IngredientCarriers.typedOf(runtime, stack);
            return other != null && dropAny(handlers, screen, mx, my, other);
        }
        final Optional<ITypedIngredient<ItemStack>> typed = runtime.getIngredientManager()
                .createTypedIngredient(VanillaTypes.ITEM_STACK, stack);
        return typed.isPresent() && dropAny(handlers, screen, mx, my, typed.get());
    }

    /** JEI's fluid ingredient of a fluid, made by JEI's platform helper; nothing when JEI has no fluid type for it. */
    private static <T> boolean dropFluid(IJeiRuntime runtime, List<IGhostIngredientHandler<Screen>> handlers, Screen screen,
            double mx, double my, Fluid fluid) {
        @SuppressWarnings("unchecked")
        final IPlatformFluidHelper<T> helper = (IPlatformFluidHelper<T>) runtime.getJeiHelpers().getPlatformFluidHelper();
        final T value = helper.create(BuiltInRegistries.FLUID.wrapAsHolder(fluid), helper.bucketVolume());
        final Optional<ITypedIngredient<T>> typed = runtime.getIngredientManager()
                .createTypedIngredient(helper.getFluidIngredientType(), value);
        return typed.isPresent() && dropAny(handlers, screen, mx, my, typed.get());
    }

    private static boolean dropAny(List<IGhostIngredientHandler<Screen>> handlers, Screen screen, double mx, double my,
            ITypedIngredient<?> typed) {
        for (IGhostIngredientHandler<Screen> handler : handlers) {
            if (dropOne(handler, screen, mx, my, typed)) return true;
        }
        return false;
    }

    private static <I> boolean dropOne(IGhostIngredientHandler<Screen> handler, Screen screen, double mx, double my,
            ITypedIngredient<I> typed) {
        boolean taken = false;
        try {
            for (IGhostIngredientHandler.Target<I> target : handler.getTargetsTyped(screen, typed, true)) {
                final Rect2i area = target.getArea();
                if (mx >= area.getX() && mx < area.getX() + area.getWidth() && my >= area.getY()
                        && my < area.getY() + area.getHeight()) {
                    target.accept(typed.getIngredient());
                    taken = true;
                    break;
                }
            }
        } finally {
            handler.onComplete(); // also when no target took it, so the screen does not stay in its drop state
        }
        return taken;
    }
}
