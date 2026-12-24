package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import codechicken.nei.Reflect;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Refined Storage's grids for {@link NetworkPull}, through the grid's own list and its own requests to the server. Found by
 * class name: Refined Storage is optional. Its 1.20.1 versions and its later ones share no classes, so there are two.
 */
abstract class RefinedNetwork implements NetworkPull.Network {

    static NetworkPull.Network of(AbstractContainerScreen<?> screen) {
        if (Reflect.is(screen, "com.refinedmods.refinedstorage.screen.grid.GridScreen")) return new Old(screen);
        if (Reflect.is(screen.getMenu(), "com.refinedmods.refinedstorage.common.grid.AbstractGridContainerMenu")) {
            return new Current(screen.getMenu());
        }
        return null;
    }

    /** Refined Storage 1.x (Forge 1.20.1). */
    private static final class Old extends RefinedNetwork {
        private static final String STACK = "com.refinedmods.refinedstorage.screen.grid.stack.ItemGridStack";
        /** Its {@code IItemGridHandler} flags: one item onto the cursor, one stack to the inventory. */
        private static final int SINGLE = 2;
        private static final int TO_INVENTORY = 4;

        private final AbstractContainerScreen<?> screen;

        Old(AbstractContainerScreen<?> screen) {
            this.screen = screen;
        }

        private Collection<?> entries() {
            final Object view = Reflect.call(screen, "getView");
            return view != null && Reflect.call(view, "getAllStacks") instanceof Collection<?> all ? all : List.of();
        }

        /** The entry's item and how many are stored; empty for fluids and for what can only be crafted. */
        private static ItemStack item(Object entry) {
            if (!Reflect.is(entry, STACK) || !(Reflect.call(entry, "getStack") instanceof ItemStack stack)
                    || !(Reflect.call(entry, "getQuantity") instanceof Integer n) || n <= 0) {
                return ItemStack.EMPTY;
            }
            final ItemStack copy = stack.copy();
            copy.setCount(n);
            return copy;
        }

        @Override
        public List<ItemStack> stock() {
            final List<ItemStack> out = new ArrayList<>();
            for (Object entry : entries()) {
                final ItemStack stack = item(entry);
                if (!stack.isEmpty()) out.add(stack);
            }
            return out;
        }

        private boolean extract(ItemStack kind, int flags, int times) {
            for (Object entry : entries()) {
                if (!NetworkPull.identical(kind, item(entry))) continue;
                final Object id = Reflect.call(entry, "getId");
                final Object handler = Reflect.constant(screen, "com.refinedmods.refinedstorage.RS", "NETWORK_HANDLER");
                if (id == null || handler == null) return false;
                for (int i = 0; i < times; i++) {
                    final Object message = Reflect.create(screen,
                            "com.refinedmods.refinedstorage.network.grid.GridItemPullMessage", id, flags);
                    if (message == null || !Reflect.run(handler, "sendToServer", message)) return false;
                }
                return true;
            }
            return false;
        }

        @Override
        public boolean takeStack(ItemStack kind) {
            return extract(kind, TO_INVENTORY, 1);
        }

        @Override
        public boolean takeToCursor(ItemStack kind, int count) {
            return extract(kind, SINGLE, count);
        }
    }

    /** Refined Storage 2 and later. */
    private static final class Current extends RefinedNetwork {
        private static final String ITEM = "com.refinedmods.refinedstorage.common.support.resource.ItemResource";

        private final AbstractContainerMenu menu;

        Current(AbstractContainerMenu menu) {
            this.menu = menu;
        }

        /** The grid's {@code ResourceAmount}s, of everything it holds (not only what its search shows). */
        private Collection<?> entries() {
            final Object repository = Reflect.call(menu, "getRepository");
            final Object list = repository == null ? null : Reflect.call(repository, "copyBackingList");
            return list != null && Reflect.call(list, "copyState") instanceof Collection<?> all ? all : List.of();
        }

        private static ItemStack item(Object resource) {
            return Reflect.is(resource, ITEM) && Reflect.call(resource, "toItemStack") instanceof ItemStack stack ? stack
                    : ItemStack.EMPTY;
        }

        @Override
        public List<ItemStack> stock() {
            final List<ItemStack> out = new ArrayList<>();
            for (Object entry : entries()) {
                if (!(Reflect.call(entry, "amount") instanceof Long n) || n <= 0) continue;
                final ItemStack stack = item(Reflect.call(entry, "resource"));
                if (stack.isEmpty()) continue;
                stack.setCount((int) Math.min(n, Integer.MAX_VALUE));
                out.add(stack);
            }
            return out;
        }

        private Object resource(ItemStack kind) {
            for (Object entry : entries()) {
                final Object resource = Reflect.call(entry, "resource");
                if (resource != null && NetworkPull.identical(kind, item(resource))) return resource;
            }
            return null;
        }

        @Override
        public boolean takeStack(ItemStack kind) {
            final Object resource = resource(kind);
            final Object mode = Reflect.constant(menu,
                    "com.refinedmods.refinedstorage.api.network.node.grid.GridExtractMode", "ENTIRE_RESOURCE");
            return resource != null && mode != null && Reflect.run(menu, "onExtract", resource, mode, false);
        }

        @Override
        public boolean takeToCursor(ItemStack kind, int count) {
            final Object resource = resource(kind);
            final Object mode = Reflect.constant(menu, "com.refinedmods.refinedstorage.common.api.grid.GridScrollMode",
                    "GRID_TO_CURSOR");
            if (resource == null || mode == null) return false;
            for (int i = 0; i < count; i++) {
                if (!Reflect.run(menu, "onScroll", resource, mode, -1)) return false;
            }
            return true;
        }
    }
}
