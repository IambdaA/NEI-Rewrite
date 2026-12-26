package codechicken.nei.jeihost.neoforge;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Supplier;

import mezz.jei.common.platform.IPlatformFluidHelperInternal;
import mezz.jei.common.util.function.LazySupplier;
import mezz.jei.neoforge.platform.FluidHelper;
import mezz.jei.neoforge.platform.ItemStackHelper;
import mezz.jei.neoforge.platform.PlatformHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.client.fluid.FluidTintSource;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * JEI 32.5's platform helpers for every NeoForge 26.4 beta. JEI 32.5 itself asks for 26.4.0.25 or newer and calls two
 * methods that differ in the older betas. They are looked up by name here, so the host works with those too. JEI finds
 * this class through {@code META-INF/services}.
 */
public final class NewerNeoForge extends PlatformHelper {

    // made when asked for, as JEI does: a dedicated server has none of the client classes these use
    private final Supplier<Items> items = new LazySupplier<>(Items::new);
    private final Supplier<Fluids> fluids = new LazySupplier<>(Fluids::new);

    @Override
    public ItemStackHelper getItemStackHelper() {
        return items.get();
    }

    @Override
    public IPlatformFluidHelperInternal<?> getFluidHelper() {
        return fluids.get();
    }

    private static Method method(Class<?> owner, String name) {
        return Arrays.stream(owner.getMethods()).filter(m -> m.getName().equals(name) && !m.isBridge()).findFirst().orElse(null);
    }

    private static Object call(Method method, Object owner, Object... args) {
        try {
            return method.invoke(owner, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Items extends ItemStackHelper {
        private static final Method CREATOR_MOD_ID = method(Item.class, "getCreatorModId");

        @Override
        public Optional<String> getCreatorModId(ItemStack stack) {
            if (CREATOR_MOD_ID == null) return Optional.empty();
            // the older betas also want the registries
            return Optional.ofNullable((String) (CREATOR_MOD_ID.getParameterCount() == 1
                    ? call(CREATOR_MOD_ID, stack.getItem(), stack)
                    : call(CREATOR_MOD_ID, stack.getItem(), Minecraft.getInstance().level.registryAccess(), stack)));
        }
    }

    private static final class Fluids extends FluidHelper {
        private static final Method COLOR_AS_STACK = method(FluidTintSource.class, "colorAsStack");

        @Override
        public int getColorTint(FluidStack stack) {
            final Fluid fluid = stack.getFluid();
            final FluidTintSource tint = Minecraft.getInstance().getModelManager().getFluidStateModelSet()
                    .get(fluid.defaultFluidState()).fluidTintSource();
            if (tint == null) return 0xFFFFFFFF;
            return COLOR_AS_STACK == null ? tint.color(fluid.defaultFluidState()) : (int) call(COLOR_AS_STACK, tint, stack);
        }
    }
}
