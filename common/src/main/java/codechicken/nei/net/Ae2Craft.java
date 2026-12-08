package codechicken.nei.net;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The AE2 half of server-side crafting, by class name only (AE2 is optional): the server finds an AE2 crafting terminal
 * (AE2WTLib's wireless one is a subclass), fills its grid with AE2's own fill packet and takes a craft with AE2's own slot
 * click. {@link CraftServer} does the steps and the counting. Names that differ between AE2 versions are looked up by
 * more than one name. Every call may throw a reflection error, which the caller turns into an answer.
 */
final class Ae2Craft {

    static final String MENU = "appeng.menu.me.items.CraftingTermMenu";
    private static final String RESULT = "appeng.menu.slot.CraftingTermSlot";
    private static final String MENU_BASE = "appeng.menu.me.common.MEStorageMenu";
    private static final String KEY = "appeng.api.stacks.AEKey";
    private static final String ACTIONABLE = "appeng.api.config.Actionable";
    private static final String[] FILL_PACKETS = { "appeng.core.network.serverbound.FillCraftingGridFromRecipePacket",
            "appeng.core.sync.packets.FillCraftingGridFromRecipePacket" };

    private static Api api;
    private static final Map<Class<?>, Network> NETWORKS = new ConcurrentHashMap<>();

    private Ae2Craft() {}

    /** AE2's static members the network helpers call. */
    private static final class Api {

        final Method of;
        final Method insert;
        final Method extract;
        final Method grid;
        final Method service;
        final Method invalidate;
        final Object modulate;
        final Object simulate;

        Api() throws ReflectiveOperationException {
            final Class<?> key = Class.forName(KEY);
            final Class<?> actionable = Class.forName(ACTIONABLE);
            final Class<?> storage = Class.forName("appeng.api.storage.MEStorage");
            final Class<?> source = Class.forName("appeng.api.networking.security.IActionSource");
            of = Class.forName("appeng.api.stacks.AEItemKey").getMethod("of", ItemStack.class);
            insert = Class.forName("appeng.api.storage.StorageHelper").getMethod("poweredInsert",
                    Class.forName("appeng.api.networking.energy.IEnergySource"), storage, key, long.class, source, actionable);
            extract = storage.getMethod("extract", key, long.class, actionable, source);
            grid = Class.forName("appeng.api.networking.IGridNode").getMethod("getGrid");
            service = Class.forName("appeng.api.networking.IGrid").getMethod("getStorageService");
            invalidate = Class.forName("appeng.api.networking.storage.IStorageService").getMethod("invalidateCache");
            modulate = actionable.getField("MODULATE").get(null);
            simulate = actionable.getField("SIMULATE").get(null);
        }
    }

    /** One terminal class's network members: its storage, power source, node, action source and view cells check. */
    private static final class Network {

        final Field storage;
        final Field powerField;
        final Method powerMethod;
        final Method node;
        final Method visible;
        final Method source;

        Network(Class<?> type) throws ReflectiveOperationException {
            storage = Class.forName(MENU_BASE).getDeclaredField("storage");
            storage.setAccessible(true);
            Field field = null;
            Method method = null;
            try {
                method = type.getMethod("getEnergySource");
            } catch (NoSuchMethodException e) {
                field = Class.forName(MENU_BASE).getDeclaredField("powerSource");
                field.setAccessible(true);
            }
            powerField = field;
            powerMethod = method;
            Method n;
            try {
                n = type.getMethod("getNetworkNode");
            } catch (NoSuchMethodException e) {
                n = type.getMethod("getGridNode");
            }
            node = n;
            visible = type.getMethod("isKeyVisible", Class.forName(KEY));
            source = type.getMethod("getActionSource");
        }
    }

    private static Api api() throws ReflectiveOperationException {
        if (api == null) api = new Api();
        return api;
    }

    private static Network network(AbstractContainerMenu menu) throws ReflectiveOperationException {
        Network found = NETWORKS.get(menu.getClass());
        if (found == null) {
            found = new Network(menu.getClass());
            NETWORKS.put(menu.getClass(), found);
        }
        return found;
    }

    private static Object power(AbstractContainerMenu menu, Network net) throws ReflectiveOperationException {
        return net.powerMethod != null ? net.powerMethod.invoke(menu) : net.powerField.get(menu);
    }

    /** Whether the menu is an AE2 crafting terminal, or a subclass of one (AE2's wireless one, AE2WTLib's). */
    static boolean isTerminal(AbstractContainerMenu menu) {
        return named(menu.getClass(), MENU);
    }

    /** Whether the slot is the terminal's crafting result: AE2's CraftingTermSlot, or a subclass of it. */
    static boolean isResult(Slot slot) {
        return named(slot.getClass(), RESULT);
    }

    private static boolean named(Class<?> start, String name) {
        for (Class<?> type = start; type != null && type != Object.class; type = type.getSuperclass()) {
            if (type.getName().equals(name)) return true;
        }
        return false;
    }

    /** The slots of one of AE2's slot semantics ({@code SlotSemantics.CRAFTING_GRID}), in the menu's own order. */
    @SuppressWarnings("unchecked")
    static List<Slot> slots(AbstractContainerMenu menu, String semantic) throws ReflectiveOperationException {
        final Object key = Class.forName("appeng.menu.SlotSemantics").getField(semantic).get(null);
        for (Method method : menu.getClass().getMethods()) {
            if (method.getName().equals("getSlots") && method.getParameterCount() == 1 && method.getParameterTypes()[0].isInstance(key)) {
                return new ArrayList<>((List<Slot>) method.invoke(menu, key));
            }
        }
        throw new NoSuchMethodException("getSlots(" + semantic + ")");
    }

    /** The terminal's node: its own, or for a wireless terminal the one of its host (reached through the access point). */
    private static Object node(AbstractContainerMenu menu) throws ReflectiveOperationException {
        final Object node = network(menu).node.invoke(menu);
        if (node != null) return node;
        try {
            final Object host = Class.forName(MENU_BASE).getMethod("getHost").invoke(menu);
            final Class<?> actionHost = Class.forName("appeng.api.networking.security.IActionHost");
            return actionHost.isInstance(host) ? actionHost.getMethod("getActionableNode").invoke(host) : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Whether AE2's own fill can work: the terminal has a network node (a portable cell or an unlinked one has none). */
    static boolean usable(AbstractContainerMenu menu) throws ReflectiveOperationException {
        return node(menu) != null;
    }

    /** Whether the terminal has a network to put items into: its storage and its power source are both set. */
    static boolean networked(AbstractContainerMenu menu) throws ReflectiveOperationException {
        final Network net = network(menu);
        return net.storage.get(menu) != null && power(menu, net) != null;
    }

    /** Drops the cached item view of the network, so AE2's next fill sees what was stored since. False when there is none. */
    static boolean refreshNetworkView(AbstractContainerMenu menu) throws ReflectiveOperationException {
        final Object node = node(menu);
        if (node == null) return false;
        final Api a = api();
        final Object grid = a.grid.invoke(node);
        if (grid == null) return false;
        final Object service = a.service.invoke(grid);
        if (service == null) return false;
        a.invalidate.invoke(service);
        return true;
    }

    /** How much of the stack the network accepts, as AE2's own shift-click into the terminal counts it; kept unless simulated. */
    static long toNetwork(AbstractContainerMenu menu, ItemStack stack, boolean simulate) throws ReflectiveOperationException {
        final Network net = network(menu);
        final Object storage = net.storage.get(menu);
        final Object power = power(menu, net);
        if (storage == null || power == null || stack.isEmpty()) return 0;
        final Api a = api();
        final Object key = a.of.invoke(null, stack);
        if (key == null || !(Boolean) net.visible.invoke(menu, key)) return 0;
        final long accepted = (Long) a.insert.invoke(null, power, storage, key, (long) stack.getCount(), net.source.invoke(menu),
                simulate ? a.simulate : a.modulate);
        return Math.max(0, Math.min(accepted, stack.getCount()));
    }

    /** How much of the stack's item the live network storage holds (a simulated extract of all of it). */
    static long stored(AbstractContainerMenu menu, ItemStack stack) throws ReflectiveOperationException {
        final Network net = network(menu);
        final Object storage = net.storage.get(menu);
        if (storage == null || stack.isEmpty()) return 0;
        final Api a = api();
        final Object key = a.of.invoke(null, stack);
        if (key == null) return 0;
        return (Long) a.extract.invoke(storage, key, Long.MAX_VALUE, a.simulate, net.source.invoke(menu));
    }

    /**
     * AE2's own grid fill for a recipe, on the server (the packet's server code): what does not fit the recipe moves out,
     * and each empty cell gets one item from the displaced items, the network or the player's inventory. Nothing is
     * crafted (craftMissing is false).
     */
    static void fill(ServerPlayer player, ResourceLocation recipe) throws ReflectiveOperationException {
        ClassNotFoundException missing = null;
        for (String name : FILL_PACKETS) {
            final Class<?> packet;
            try {
                packet = Class.forName(name);
            } catch (ClassNotFoundException e) {
                missing = e;
                continue;
            }
            java.lang.reflect.Constructor<?> ctor = null;
            for (var c : packet.getConstructors()) {
                final Class<?>[] types = c.getParameterTypes();
                if (types.length == 3 && types[1] == NonNullList.class && types[2] == boolean.class) ctor = c;
            }
            if (ctor == null) throw new NoSuchMethodException(name + "(recipe, NonNullList, boolean)");
            final Object id = ctor.getParameterTypes()[0] == ResourceKey.class ? ResourceKey.create(Registries.RECIPE, recipe) : recipe;
            final Object fill = ctor.newInstance(id, NonNullList.create(), false);
            for (Method method : packet.getMethods()) {
                if ((method.getName().equals("handleOnServer") || method.getName().equals("serverPacketData"))
                        && method.getParameterCount() == 1 && method.getParameterTypes()[0].isInstance(player)) {
                    method.invoke(fill, player);
                    return;
                }
            }
            throw new NoSuchMethodException(name + " server handler");
        }
        throw missing;
    }

    /** One craft at the terminal, as a click on its result does (CRAFT_ITEM): the result goes onto the cursor. */
    static void craftOnce(Slot result, Player player, Runnable clicking) throws ReflectiveOperationException {
        final Class<?> action = Class.forName("appeng.helpers.InventoryAction");
        final Object craft = action.getField("CRAFT_ITEM").get(null);
        final Method click = result.getClass().getMethod("doClick", action, Player.class);
        clicking.run(); // every name is found: from here on the click may have changed something
        click.invoke(result, craft, player);
    }
}
