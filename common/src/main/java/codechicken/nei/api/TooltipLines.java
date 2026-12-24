package codechicken.nei.api;

import java.util.function.Consumer;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/**
 * Lines a mod adds to the tooltips NEI draws itself. Register with {@link API#addTooltipLines}. NEI asks every frame while
 * a tooltip shows, on the client thread, so answer quickly.
 */
@FunctionalInterface
public interface TooltipLines {

    /**
     * Adds lines to the tooltip of {@code stack}.
     *
     * @param stack what the mouse is on; don't change it. For a fluid it is the item NEI shows the fluid with
     * @param fluid the fluid when the mouse is on one, else null
     * @param lines takes the lines, in order
     */
    void addLines(ItemStack stack, Fluid fluid, Consumer<Component> lines);
}
