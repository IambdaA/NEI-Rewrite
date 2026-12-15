package codechicken.nei.client;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;

/** What a container screen exposes: from 26.4 its hovered slot comes from the loader. */
final class Frame {
    private Frame() {}

    static Slot hovered(AbstractContainerScreen<?> screen) {
        return ClientPlatform.HOLDER.get().hoveredSlot(screen);
    }
}
