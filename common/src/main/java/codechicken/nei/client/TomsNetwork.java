package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import codechicken.nei.Reflect;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Tom's Simple Storage terminals for {@link NetworkPull}, through the terminal's own list and its own requests to the
 * server. Found by class name: the mod is optional, and its classes moved after 1.20.1.
 */
final class TomsNetwork implements NetworkPull.Network {

    private static final String[] MENUS = { "com.tom.storagemod.menu.StorageTerminalMenu",
            "com.tom.storagemod.gui.StorageTerminalMenu" };
    private static final String[] ACTIONS = { "com.tom.storagemod.util.TerminalSyncManager$SlotAction",
            "com.tom.storagemod.gui.StorageTerminalMenu$SlotAction" };

    private final AbstractContainerMenu menu;

    private TomsNetwork(AbstractContainerMenu menu) {
        this.menu = menu;
    }

    static TomsNetwork of(AbstractContainerMenu menu) {
        for (String name : MENUS) if (Reflect.is(menu, name)) return new TomsNetwork(menu);
        return null;
    }

    private Collection<?> entries() {
        return Reflect.field(menu, "itemListClient") instanceof Collection<?> all ? all : List.of();
    }

    private static ItemStack item(Object entry) {
        return Reflect.call(entry, "getStack") instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    private static long stored(Object entry) {
        return Reflect.call(entry, "getQuantity") instanceof Long n ? n : 0L;
    }

    @Override
    public List<ItemStack> stock() {
        final List<ItemStack> out = new ArrayList<>();
        for (Object entry : entries()) {
            final long stored = stored(entry);
            if (stored <= 0 || item(entry).isEmpty()) continue;
            final ItemStack stack = item(entry).copy();
            stack.setCount((int) Math.min(stored, Integer.MAX_VALUE));
            out.add(stack);
        }
        return out;
    }

    private boolean interact(ItemStack kind, String action, int times) {
        final Object sync = Reflect.field(menu, "sync");
        Object value = null;
        for (String name : ACTIONS) if (value == null) value = Reflect.constant(menu, name, action);
        if (sync == null || value == null) return false;
        for (Object entry : entries()) {
            if (stored(entry) <= 0 || !NetworkPull.identical(kind, item(entry))) continue;
            for (int i = 0; i < times; i++) {
                if (!Reflect.run(sync, "sendInteract", entry, value, false)) return false;
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean takeStack(ItemStack kind) {
        return interact(kind, "SHIFT_PULL", 1);
    }

    @Override
    public boolean takeToCursor(ItemStack kind, int count) {
        return interact(kind, "PULL_ONE", count);
    }
}
