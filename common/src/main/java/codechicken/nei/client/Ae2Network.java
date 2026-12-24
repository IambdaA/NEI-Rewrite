package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import codechicken.nei.Reflect;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Applied Energistics' ME terminals for {@link NetworkPull}: what the network holds comes from the terminal's own list, and
 * items are taken with the terminal's own clicks, so the server needs nothing from NEI. Found by class name: AE2 is
 * optional.
 */
final class Ae2Network implements NetworkPull.Network {

    private static final String MENU = "appeng.menu.me.common.MEStorageMenu";
    private static final String ITEM_KEY = "appeng.api.stacks.AEItemKey";

    private final AbstractContainerMenu menu;

    private Ae2Network(AbstractContainerMenu menu) {
        this.menu = menu;
    }

    static Ae2Network of(AbstractContainerMenu menu) {
        return Reflect.is(menu, MENU) ? new Ae2Network(menu) : null;
    }

    private Collection<?> entries() {
        final Object repo = Reflect.call(menu, "getClientRepo");
        return repo != null && Reflect.call(repo, "getAllEntries") instanceof Collection<?> all ? all : List.of();
    }

    /** The entry's item as a stack of one, or empty for fluids and other keys. */
    private static ItemStack item(Object entry) {
        final Object what = Reflect.call(entry, "getWhat");
        return Reflect.is(what, ITEM_KEY) && Reflect.call(what, "toStack") instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    private static long stored(Object entry) {
        return Reflect.call(entry, "getStoredAmount") instanceof Long n ? n : 0L;
    }

    @Override
    public List<ItemStack> stock() {
        final List<ItemStack> out = new ArrayList<>();
        for (Object entry : entries()) {
            final long stored = stored(entry);
            if (stored <= 0) continue;
            final ItemStack stack = item(entry);
            if (stack.isEmpty()) continue;
            stack.setCount((int) Math.min(stored, Integer.MAX_VALUE));
            out.add(stack);
        }
        return out;
    }

    private boolean interact(ItemStack kind, String action, int times) {
        for (Object entry : entries()) {
            if (stored(entry) <= 0 || !NetworkPull.identical(kind, item(entry))) continue;
            final Object serial = Reflect.call(entry, "getSerial");
            final Object value = Reflect.constant(menu, "appeng.helpers.InventoryAction", action);
            if (serial == null || value == null) return false;
            for (int i = 0; i < times; i++) {
                if (!Reflect.run(menu, "handleInteraction", serial, value)) return false;
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean takeStack(ItemStack kind) {
        return interact(kind, "SHIFT_CLICK", 1);
    }

    @Override
    public boolean takeToCursor(ItemStack kind, int count) {
        return interact(kind, "PICKUP_SINGLE", count);
    }
}
