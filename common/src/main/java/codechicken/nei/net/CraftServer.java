package codechicken.nei.net;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.net.CraftPackets.CraftRequest;
import codechicken.nei.net.CraftPackets.CraftResult;
import codechicken.nei.net.CraftPackets.Reason;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.RecipeCraftingHolder;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

/**
 * The server half of autocrafting at a crafting grid: a craft request is done on the server thread in one tick, so the
 * client does not click item by item. Common code: nothing from the client is touched.
 *
 * The recipe is laid out in the grid cell by cell from the player's inventory, checked against the recipe itself, and taken
 * with the menu's own shift-click of the result, so remainders, tool wear, advancements and crafting events happen as for a
 * player's craft. It answers how many crafts were made and why it stopped ({@link Reason}); the client goes on by clicks
 * when the menu is not supported.
 */
public final class CraftServer {

    /** The player's main inventory and hotbar are container slots 0-35. */
    private static final int MAIN_SLOTS = 36;
    /** Per player: last tick with a request, first tick of the current second, requests in it. */
    private static final Map<UUID, long[]> LIMITS = new HashMap<>();
    private static MinecraftServer warnedFor;

    /** Tinkers' Crafting Station's menu and result slot, by class name. */
    private static final String STATION_MENU = "slimeknights.tconstruct.tables.menu.CraftingStationContainerMenu";
    private static final String STATION_RESULT = "slimeknights.tconstruct.tables.menu.slot.PlayerSensitiveLazyResultSlot";
    private static final String STATION_RESULT_BASE = "slimeknights.tconstruct.tables.menu.slot.LazyResultSlot";
    /**
     * The station's slots in order: its 3x3 grid (0-8), its result (9), then the player's 36 slots and a side inventory's
     * slots in any order (a chest's slots may come first). The player's slots are told apart by their container.
     */
    private static final int STATION_SIDE = 3;
    private static final int STATION_RESULT_INDEX = 9;
    private static final int STATION_SLOTS = 46;

    /** Sophisticated Storage / Backpacks: the storage menu base and its crafting upgrade, by class name. */
    private static final String STORAGE_MENU = "net.p3pp3rf1y.sophisticatedcore.common.gui.StorageContainerMenuBase";
    private static final String STORAGE_CRAFTING = "net.p3pp3rf1y.sophisticatedcore.upgrades.crafting.CraftingUpgradeContainer";
    /** The crafting upgrade's slots in order: its nine grid cells (0-8), then its result (9). */
    private static final int STORAGE_CELLS = 9;
    private static final int STORAGE_SLOTS = 10;

    /**
     * Tom's Storage crafting terminal, by class name (the package changed after 1.20.1). Its menu has a normal grid and result
     * slot, so it runs through the same path as a crafting table.
     */
    private static final String TOMS_MENU_OLD = "com.tom.storagemod.gui.CraftingTerminalMenu";
    private static final String TOMS_MENU = "com.tom.storagemod.menu.CraftingTerminalMenu";

    /** Ars Nouveau's crafting lectern: its terminal menu and its tile, by class name. */
    private static final String LECTERN_MENU = "com.hollingsworth.arsnouveau.client.container.CraftingTerminalMenu";
    private static final String LECTERN_TILE = "com.hollingsworth.arsnouveau.common.block.tile.CraftingLecternTile";
    /** The lectern's slots in order: its result (0), its 3x3 cells (1-9), then the player's 36 slots (10-45). */
    private static final int LECTERN_CELLS = 9;
    private static final int LECTERN_SLOTS = 46;

    private CraftServer() {}

    /** Handles a request on the server thread and answers it. Never throws. */
    public static void handle(ServerPlayer player, CraftRequest request) {
        CraftResult result;
        try {
            result = craft(player, request);
        } catch (RuntimeException | LinkageError e) {
            result = new CraftResult(request.requestId(), 0, Reason.ERROR, null);
        }
        try {
            NotEnoughItems.platform().sendToPlayer(player, result);
        } catch (RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.warn("Could not answer a server-side craft request", e);
        }
    }

    public static void onLogout(ServerPlayer player) {
        LIMITS.remove(player.getUUID());
    }

    public static void onStopped() {
        LIMITS.clear();
        warnedFor = null;
    }

    private static CraftResult craft(ServerPlayer player, CraftRequest request) {
        final MinecraftServer server = player.level().getServer();
        if (server == null) return new CraftResult(request.requestId(), 0, Reason.ERROR, null);
        if (!allow(player, server)) return new CraftResult(request.requestId(), 0, Reason.BUSY, null);
        if (request.times() < 1 || request.times() > CraftPackets.MAX_TIMES) {
            return new CraftResult(request.requestId(), 0, Reason.ERROR, null);
        }
        final Job job = new Job(player, request);
        Reason reason;
        Identifier missing = null;
        try {
            reason = job.run();
            missing = job.missing;
        } catch (RuntimeException | LinkageError e) {
            if (warnedFor != server) {
                warnedFor = server;
                NotEnoughItems.LOGGER.warn("Server-side autocrafting failed, the client falls back to its own clicks", e);
            }
            try {
                // the result is in the inventory: the craft happened (the station's only when its result arrived)
                if (job.tookResult) {
                    if (!job.station || job.stationGained() >= job.stationMade.getCount()) job.crafted++;
                }
                else if (!job.ae2) job.restoreGrid(); // an AE2 grid stays as AE2 left it
                if (job.menu != null) job.menu.broadcastChanges();
            } catch (RuntimeException | LinkageError ignored) {
                // the grid stays as it is
            }
            reason = job.crafted == 0 && !job.tookResult ? Reason.UNSUPPORTED_MENU : Reason.ERROR;
        }
        return new CraftResult(request.requestId(), job.crafted, reason, missing);
    }

    /** At most one request per player per tick and {@link CraftLimit#PER_SECOND} per second. */
    private static boolean allow(ServerPlayer player, MinecraftServer server) {
        final long tick = server.getTickCount();
        if (LIMITS.size() > 256) LIMITS.values().removeIf(v -> v[0] < tick - 200 || v[0] > tick);
        return CraftLimit.allow(LIMITS.computeIfAbsent(player.getUUID(), id -> CraftLimit.fresh(tick)), tick);
    }

    /**
     * Whether the menu is Tinkers' Crafting Station: the station's class name, its own 46 slots or more (more with a side
     * inventory beside it), a result slot of the station's kind, and a 3x3 grid that is one container which is not the
     * player's. Read by name only.
     */
    public static boolean isStation(AbstractContainerMenu menu) {
        if (!menu.getClass().getName().equals(STATION_MENU) || menu.slots.size() < STATION_SLOTS) return false;
        if (!isStationResult(menu.slots.get(STATION_RESULT_INDEX))) return false;
        final var grid = menu.slots.get(0).container;
        if (grid instanceof Inventory) return false;
        for (int i = 1; i < STATION_SIDE * STATION_SIDE; i++) {
            if (menu.slots.get(i).container != grid) return false;
        }
        return true;
    }

    /** Whether the slot is the station's result: a PlayerSensitiveLazyResultSlot, or any subclass of LazyResultSlot. */
    public static boolean isStationResult(Slot slot) {
        for (Class<?> type = slot == null ? null : slot.getClass(); type != null && type != Slot.class; type = type.getSuperclass()) {
            if (type.getName().equals(STATION_RESULT) || type.getName().equals(STATION_RESULT_BASE)) return true;
        }
        return false;
    }

    /**
     * Whether the menu is one a mod's crafting screen uses that the server path can craft at: Tinkers' Crafting Station,
     * Sophisticated's storage menu (its crafting upgrade is checked on the server), Ars Nouveau's lectern and Tom's Storage's
     * crafting terminal. The client's autocraft start uses it to let these screens begin.
     */
    public static boolean isModdedCrafting(AbstractContainerMenu menu) {
        return isStation(menu) || named(menu, STORAGE_MENU) || isLectern(menu) || named(menu, TOMS_MENU) || named(menu, TOMS_MENU_OLD);
    }

    /** Whether the object's class, or one of its superclasses, has the given name. */
    private static boolean named(Object o, String name) {
        for (Class<?> type = o == null ? null : o.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            if (type.getName().equals(name)) return true;
        }
        return false;
    }

    /** Calls a public no-argument method by name; a changed name throws, which the craft answers as an unsupported menu. */
    private static Object reflect(Object target, String name) throws ReflectiveOperationException {
        final java.lang.reflect.Method method = target.getClass().getMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    /** The value of a field by name, on the object's class or one of its superclasses. */
    private static Object field(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                final java.lang.reflect.Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException notHere) {
                // the superclass is looked at next
            }
        }
        throw new NoSuchFieldException(name);
    }

    /** Ars Nouveau's lectern as the server crafts at it: the menu's class, its 46 slots, the result and nine cells active. */
    public static boolean isLectern(AbstractContainerMenu menu) {
        if (!named(menu, LECTERN_MENU) || menu.slots.size() != LECTERN_SLOTS) return false;
        for (int i = 0; i <= LECTERN_CELLS; i++) if (!menu.slots.get(i).isActive()) return false;
        return true;
    }

    /** The recipe's cells laid out for a grid of this size ({@code null} when it does not fit); an unused cell is null. */
    static Ingredient[] layout(CraftingRecipe recipe, int width, int height) {
        final Ingredient[] target = new Ingredient[width * height];
        if (recipe instanceof ShapedRecipe shaped) {
            final List<Optional<Ingredient>> cells = shaped.getIngredients();
            if (shaped.getWidth() > width || shaped.getHeight() > height) return null;
            for (int i = 0; i < cells.size(); i++) {
                target[i / shaped.getWidth() * width + i % shaped.getWidth()] = cells.get(i).orElse(null);
            }
        } else {
            final var info = recipe.placementInfo();
            if (info.isImpossibleToPlace() || info.ingredients().size() > target.length) return null;
            int filled = 0;
            for (Ingredient ingredient : info.ingredients()) target[filled++] = ingredient;
        }
        return target;
    }

    /** One request in progress. */
    private static final class Job {

        private final ServerPlayer player;
        private final CraftRequest request;
        AbstractContainerMenu menu;
        private List<Slot> grid = List.of();
        private List<Slot> inventory = List.of();
        private Slot resultSlot;
        int crafted;
        Identifier missing;
        /** Set once the result is in the inventory, until the craft's onTake has finished. */
        boolean tookResult;
        /** Whether the open menu is an AE2 crafting terminal (see {@link Ae2Craft}), and how its craft is going. */
        boolean ae2;
        private boolean clicked;
        private ItemStack madeOnCursor = ItemStack.EMPTY;
        /** AE2: whether the network may take items: it has storage and its view can be refreshed, and no call has thrown. */
        private boolean network;
        /** Whether the open menu is Tinkers' Crafting Station, its side inventory (a chest beside it), and a take in progress. */
        boolean station;
        private List<Slot> storage = List.of();
        ItemStack stationMade = ItemStack.EMPTY;
        private int stationBefore;
        /** Sophisticated's crafting upgrade (its menu takes like the station's), and Ars Nouveau's lectern. */
        boolean sophisticated;
        boolean lectern;
        private Object lecternTile;
        private String lecternTab;

        Job(ServerPlayer player, CraftRequest request) {
            this.player = player;
            this.request = request;
        }

        Reason run() {
            final MinecraftServer server = player.level().getServer();
            menu = player.containerMenu;
            ae2 = Ae2Craft.isTerminal(menu);
            station = !ae2 && isStation(menu);
            sophisticated = !ae2 && !station && named(menu, STORAGE_MENU);
            lectern = !ae2 && !station && !sophisticated && isLectern(menu);
            final boolean toms = named(menu, TOMS_MENU) || named(menu, TOMS_MENU_OLD);
            if (menu.containerId != request.containerId() || player.isSpectator() || !player.isAlive() || player.isRemoved()
                    || !menu.stillValid(player) || !ae2 && !station && !sophisticated && !lectern && !toms && menu.getClass() != CraftingMenu.class && menu.getClass() != InventoryMenu.class) {
                return Reason.UNSUPPORTED_MENU;
            }
            final Level level = player.level();
            final Optional<RecipeHolder<?>> found = server.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, request.recipe()));
            if (found.isEmpty() || !(found.get().value() instanceof CraftingRecipe recipe)) return Reason.BAD_RECIPE;
            final RecipeHolder<?> holder = found.get();
            if (ae2) return runAe2(recipe, level);
            if (lectern) return runLectern(recipe, level);

            final List<Slot> gridSlots = new ArrayList<>();
            final List<Slot> inventorySlots = new ArrayList<>();
            int resultIndex = -1;
            if (station) {
                if (!readStation(gridSlots, inventorySlots)) return Reason.UNSUPPORTED_MENU;
                resultIndex = STATION_RESULT_INDEX;
            } else if (sophisticated) {
                try {
                    if (!menu.getCarried().isEmpty() || !readStorage(gridSlots, inventorySlots)) return Reason.UNSUPPORTED_MENU;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    return Reason.UNSUPPORTED_MENU;
                }
                station = true; // its menu takes like the station's: the menu's own shift-click of the result
                resultIndex = resultSlot.index;
            }
            for (int i = 0; !station && i < menu.slots.size(); i++) {
                final Slot slot = menu.slots.get(i);
                if (slot instanceof ResultSlot) {
                    if (resultSlot == null) {
                        resultSlot = slot;
                        resultIndex = i;
                    }
                } else if (slot.container instanceof CraftingContainer) {
                    gridSlots.add(slot);
                } else if (slot.container instanceof Inventory && slot.getContainerSlot() < MAIN_SLOTS) {
                    inventorySlots.add(slot);
                }
            }
            gridSlots.sort(Comparator.comparingInt(Slot::getContainerSlot));
            if (resultSlot == null || gridSlots.isEmpty()
                    || !station && !(gridSlots.get(0).container instanceof CraftingContainer)) {
                return Reason.UNSUPPORTED_MENU;
            }
            final int width = station ? STATION_SIDE : ((CraftingContainer) gridSlots.get(0).container).getWidth();
            final int height = station ? STATION_SIDE : ((CraftingContainer) gridSlots.get(0).container).getHeight();
            if (gridSlots.size() != width * height) return Reason.UNSUPPORTED_MENU;
            grid = gridSlots;
            inventory = inventorySlots;

            // lay the recipe out once: shaped at the grid's top-left, shapeless in the first slots
            final Ingredient[] target = layout(recipe, width, height);
            if (target == null || Arrays.stream(target).allMatch(java.util.Objects::isNull)) return Reason.BAD_RECIPE;

            final Set<Item> preferred = new HashSet<>();
            for (Identifier id : request.preferred()) BuiltInRegistries.ITEM.getOptional(id).ifPresent(preferred::add);
            final long limit = ServerConfig.limitNanos();
            final long start = limit > 0 ? System.nanoTime() : 0;

            // the grid starts empty: what is in it goes back into the inventory
            for (Slot slot : grid) {
                if (!slot.getItem().isEmpty() && !stash(slot)) return finish(Reason.INVENTORY_FULL);
            }
            // the inventory first, then the side inventory (a station's chest): the fill takes from both
            final List<Slot> sources = new ArrayList<>(inventory);
            for (Slot slot : storage) if (slot.mayPickup(player)) sources.add(slot);
            final Item[] previous = new Item[grid.size()];
            ItemStack expected = ItemStack.EMPTY;
            while (crafted < request.times()) {
                // the time limit: never before the first craft, never inside one
                if (limit > 0 && crafted > 0 && System.nanoTime() - start >= limit) break;
                for (int i = 0; i < grid.size(); i++) {
                    final Slot slot = grid.get(i);
                    final Ingredient ingredient = target[i];
                    final ItemStack held = slot.getItem();
                    if (ingredient == null) {
                        if (!held.isEmpty() && !stash(slot)) return finish(Reason.INVENTORY_FULL);
                        continue;
                    }
                    if (!held.isEmpty()) {
                        // a tool the last craft left in its slot stays; anything else (an empty bucket) goes back
                        if (ingredient.test(held)) {
                            previous[i] = held.getItem();
                            continue;
                        }
                        if (!stash(slot)) return finish(Reason.INVENTORY_FULL);
                    }
                    final Slot from = pick(sources, ingredient, preferred, previous[i]);
                    if (from == null) {
                        missing = missingId(ingredient);
                        return finish(Reason.MISSING_INGREDIENT);
                    }
                    final ItemStack one = from.remove(1);
                    previous[i] = one.getItem();
                    slot.set(one);
                }
                // The result comes from the asked-for recipe itself, not from the result slot: mods change when and how the
                // menu updates it.
                final CraftingInput input = CraftingInput.of(width, height, grid.stream().map(s -> s.getItem().copy()).toList());
                // A station disagreement on the first craft means its menu does not read like the recipe's (a mod's own grid or
                // result logic), so the client clicks instead of giving up the visit as a changed result.
                final Reason disagree = station && crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.RESULT_CHANGED;
                if (!recipe.matches(input, level)) return finish(disagree);
                final ItemStack shown = recipe.assemble(input);
                if (shown.isEmpty() || !expected.isEmpty()
                        && (!ItemStack.isSameItemSameComponents(shown, expected) || shown.getCount() != expected.getCount())) {
                    return finish(Reason.RESULT_CHANGED);
                }
                expected = shown.copy();
                if (station) {
                    // the station makes its own result from its grid: it must be the one the recipe makes, components and
                    // count included, since the count of the take is read with them
                    final ItemStack offered = resultSlot.getItem().copy();
                    if (offered.isEmpty() || !ItemStack.isSameItemSameComponents(offered, shown) || offered.getCount() != shown.getCount()) {
                        return finish(disagree);
                    }
                    if (freeFor(shown) < shown.getCount()) return finish(Reason.INVENTORY_FULL);
                    if (!takeAtStation(offered)) return finish(crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.ERROR);
                    continue;
                }
                // vanilla's own check: with limited crafting on, only recipes the player has unlocked
                if (!(resultSlot.container instanceof RecipeCraftingHolder results) || !results.setRecipeUsed(player, holder)) {
                    return finish(Reason.RESULT_CHANGED);
                }
                setResult(shown);
                if (freeFor(shown) < shown.getCount()) return finish(Reason.INVENTORY_FULL);
                // the menu's own shift-click of the result: onCraftedBy, the move, onQuickCraft, onTake
                tookResult = true;
                menu.quickMoveStack(player, resultIndex);
                tookResult = false;
                final ItemStack left = resultSlot.getItem();
                if (!left.isEmpty()) {
                    // nothing moved: nothing was taken. Part moved: the craft happened, the rest is dropped at the player's feet
                    if (left.getCount() == shown.getCount()) return finish(Reason.INVENTORY_FULL);
                    dropAtFeet(player, left.copy());
                    setResult(ItemStack.EMPTY);
                }
                crafted++;
            }
            return finish(Reason.DONE);
        }

        /**
         * The AE2 terminal's path (see {@link Ae2Craft}). The grid holds real items, so the fill is AE2's own packet, and each
         * craft is AE2's craft action: one craft, the result on the cursor, then into the network and the inventory. The grid
         * is read as a copy for the recipe's check. It is left as AE2 left it: the next fill moves out what does not fit. The request's preferred items are not used, since AE2's fill picks its own items
         * (the network's best match, then the inventory). A failure is UNSUPPORTED_MENU before the first craft and ERROR after.
         */
        private Reason runAe2(CraftingRecipe recipe, Level level) {
            final MinecraftServer server = player.level().getServer();
            try {
                final Ingredient[] target = layout(recipe, 3, 3);
                if (target == null || Arrays.stream(target).allMatch(java.util.Objects::isNull)) return Reason.BAD_RECIPE;
                final List<Slot> gridSlots = Ae2Craft.slots(menu, "CRAFTING_GRID");
                final List<Slot> results = Ae2Craft.slots(menu, "CRAFTING_RESULT");
                if (gridSlots.size() != 9 || results.size() != 1 || !Ae2Craft.isResult(results.get(0)) || !Ae2Craft.usable(menu)
                        || !menu.getCarried().isEmpty()) {
                    return Reason.UNSUPPORTED_MENU;
                }
                final Slot result = results.get(0);
                grid = gridSlots;
                final List<Slot> main = new ArrayList<>();
                for (Slot slot : menu.slots) {
                    if (slot.container instanceof Inventory && slot.getContainerSlot() < MAIN_SLOTS) main.add(slot);
                }
                inventory = main;
                network = Ae2Craft.networked(menu) && Ae2Craft.refreshNetworkView(menu);
                final long limit = ServerConfig.limitNanos();
                final long start = limit > 0 ? System.nanoTime() : 0;
                while (crafted < request.times()) {
                    if (limit > 0 && crafted > 0 && System.nanoTime() - start >= limit) break;
                    ItemStack shown = showing(recipe, level);
                    if (!agrees(shown, result.getItem())) {
                        // the grid is not the recipe's yet: its items go into the network (the inventory without one), the
                        // network's view is refreshed so AE2's fill sees them, and the check is made again on what AE2 left
                        gridAway();
                        if (network && !Ae2Craft.refreshNetworkView(menu)) network = false; // a wireless terminal left its range
                        Ae2Craft.fill(player, request.recipe());
                        shown = showing(recipe, level);
                        if (!agrees(shown, result.getItem())) return notShown(target);
                    }
                    // the result goes into the network, then the inventory: together they must have room for all of it
                    if (freeFor(shown) < shown.getCount() && free(shown) + networkTakes(shown) < shown.getCount()) {
                        return Reason.INVENTORY_FULL;
                    }
                    Ae2Craft.craftOnce(result, player, () -> clicked = true);
                    final ItemStack made = menu.getCarried().copy();
                    madeOnCursor = made;
                    stowCarried();
                    madeOnCursor = ItemStack.EMPTY;
                    if (made.isEmpty() || made.getCount() != shown.getCount()) return Reason.ERROR;
                    crafted++;
                }
                return Reason.DONE;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                if (warnedFor != server) {
                    warnedFor = server;
                    NotEnoughItems.LOGGER.warn("Server-side autocrafting at an AE2 terminal failed; the client clicks instead", e);
                }
                try {
                    stowCarried();
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // what did not move is still on the cursor, which the menu returns on close
                }
                // a craft whose result left the cursor (into the network, the inventory or the ground) happened
                if (!madeOnCursor.isEmpty() && menu.getCarried().isEmpty()) crafted++;
                madeOnCursor = ItemStack.EMPTY;
                return crafted == 0 && !clicked ? Reason.UNSUPPORTED_MENU : Reason.ERROR;
            }
        }

        /** What the recipe makes of the grid as it is (read through a copy), or EMPTY when it does not match. */
        private ItemStack showing(CraftingRecipe recipe, Level level) {
            final CraftingInput input = CraftingInput.of(3, 3, grid.stream().map(s -> s.getItem().copy()).toList());
            return recipe.matches(input, level) ? recipe.assemble(input) : ItemStack.EMPTY;
        }

        /** Whether the result slot shows what the grid makes: the same item, components and count. */
        private static boolean agrees(ItemStack shown, ItemStack held) {
            return !shown.isEmpty() && ItemStack.isSameItemSameComponents(shown, held) && shown.getCount() == held.getCount();
        }

        /** The grid does not make the recipe's result even after AE2's fill: an empty cell it needs names what is missing. */
        private Reason notShown(Ingredient[] target) {
            for (int i = 0; i < target.length; i++) {
                if (target[i] != null && grid.get(i).getItem().isEmpty()) {
                    missing = missingId(target[i]);
                    return Reason.MISSING_INGREDIENT;
                }
            }
            return Reason.RESULT_CHANGED;
        }

        private int free(ItemStack stack) {
            return freeFor(stack);
        }

        /** How much of the stack the network takes (simulated), 0 when it cannot be used. */
        private long networkTakes(ItemStack stack) throws ReflectiveOperationException {
            return network ? Ae2Craft.toNetwork(menu, stack, true) : 0;
        }

        /**
         * Each grid stack goes into the network as far as it goes, then into the player's main slots; what fits nowhere stays
         * in its cell. The cell is emptied before the stack moves, so a throw cannot leave the stack in both.
         */
        private void gridAway() throws ReflectiveOperationException {
            for (Slot cell : grid) {
                final ItemStack held = cell.getItem();
                if (held.isEmpty()) continue;
                final ItemStack moving = held.copy();
                cell.set(ItemStack.EMPTY);
                try {
                    intoNetwork(moving);
                    insert(moving);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    if (!moving.isEmpty()) {
                        if (cell.getItem().isEmpty()) cell.set(moving);
                        else dropAtFeet(player, moving);
                    }
                    throw e;
                }
                if (!moving.isEmpty()) cell.set(moving);
            }
        }

        /** Puts the stack into the network as far as it takes it, and takes that off the stack. A throw turns the network off. */
        private void intoNetwork(ItemStack stack) throws ReflectiveOperationException {
            if (!network) return;
            final int count = stack.getCount();
            long before = -1;
            try {
                before = Ae2Craft.stored(menu, stack);
                stack.shrink((int) Ae2Craft.toNetwork(menu, stack, false));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                network = false;
                // the insert may have stored a part before it threw: what the network holds now comes off the stack, so
                // it is never in the network and in the grid or inventory at once
                if (before >= 0 && stack.getCount() == count) {
                    try {
                        stack.shrink((int) Math.max(0, Math.min(count, Ae2Craft.stored(menu, stack) - before)));
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError readBackFailed) {
                        // nothing is known to have landed
                    }
                }
                throw e;
            }
        }

        /** The cursor's stack goes into the network, then the inventory; what neither takes is dropped. */
        private void stowCarried() throws ReflectiveOperationException {
            final ItemStack carried = menu.getCarried();
            if (carried.isEmpty()) return;
            intoNetwork(carried);
            if (!carried.isEmpty()) insert(carried);
            if (!carried.isEmpty()) dropAtFeet(player, carried.copy());
            menu.setCarried(ItemStack.EMPTY);
        }

        /**
         * Finds Sophisticated's crafting upgrade and storage in the open menu, by name and reflection. The menu must have
         * exactly one crafting upgrade whose ten slots are the menu's own (the nine cells, then the result). Sets the grid, the
         * result, the inventory and the storage. False when any of that does not hold.
         */
        private boolean readStorage(List<Slot> gridSlots, List<Slot> inventorySlots) throws ReflectiveOperationException {
            if (!(reflect(menu, "getUpgradeContainers") instanceof java.util.Map<?, ?> containers)) return false;
            Object upgrade = null;
            int upgrades = 0;
            for (Object part : containers.values()) {
                if (named(part, STORAGE_CRAFTING)) {
                    upgrade = part;
                    upgrades++;
                }
            }
            if (upgrades != 1) return false;
            if (!(reflect(upgrade, "getSlots") instanceof List<?> all) || all.size() != STORAGE_SLOTS) return false;
            if (!(reflect(upgrade, "getRecipeSlots") instanceof List<?> cells) || !cells.equals(all.subList(0, STORAGE_CELLS))) return false;
            final List<Slot> slots = new ArrayList<>(STORAGE_SLOTS);
            for (Object o : all) {
                // the menu hands out each of these at its index, so they are the menu's own slots
                if (!(o instanceof Slot slot) || menu.getSlot(slot.index) != slot) return false;
                slots.add(slot);
            }
            if (!(slots.get(STORAGE_SLOTS - 1) instanceof ResultSlot result)) return false;
            final List<Slot> cellSlots = slots.subList(0, STORAGE_CELLS);
            final List<Slot> side = new ArrayList<>();
            for (Slot slot : menu.slots) {
                if (slot.container instanceof Inventory) {
                    if (slot.getContainerSlot() < MAIN_SLOTS) inventorySlots.add(slot);
                } else if (slot != result && !cellSlots.contains(slot)) {
                    side.add(slot);
                }
            }
            if (!(reflect(menu, "getNumberOfStorageInventorySlots") instanceof Integer size) || side.size() != size) return false;
            gridSlots.addAll(cellSlots);
            resultSlot = result;
            storage = side;
            return true;
        }

        /**
         * Ars Nouveau's crafting lectern. The grid and the result belong to the lectern's tile, and its storage is not among
         * the menu's slots. A fill is the lectern's own transfer (what its JEI transfer calls): it moves the grid into its
         * storage, then fills each cell from the storage and the inventory. Each craft checks the grid as a copy against the
         * recipe and the result slot, then takes as vanilla does; the result slot's onTake makes the lectern craft, but only
         * while its current recipe is this one, so that is checked first. The grid goes to the player before each fill and
         * at the end. A failure before the first take is UNSUPPORTED_MENU, a later one ERROR.
         */
        private Reason runLectern(CraftingRecipe recipe, Level level) {
            final MinecraftServer server = player.level().getServer();
            boolean read = false;
            try {
                if (!menu.getCarried().isEmpty() || !readLectern()) return Reason.UNSUPPORTED_MENU;
                read = true;
                final Ingredient[] target = layout(recipe, 3, 3);
                if (target == null || Arrays.stream(target).allMatch(java.util.Objects::isNull)) return Reason.BAD_RECIPE;
                final Set<Item> preferred = new HashSet<>();
                for (Identifier id : request.preferred()) BuiltInRegistries.ITEM.getOptional(id).ifPresent(preferred::add);
                final ItemStack[][] candidates = candidates(target, preferred);
                final long limit = ServerConfig.limitNanos();
                final long start = limit > 0 ? System.nanoTime() : 0;
                while (crafted < request.times()) {
                    if (limit > 0 && crafted > 0 && System.nanoTime() - start >= limit) break;
                    ItemStack shown = showing(recipe, level);
                    if (!agrees(shown, resultSlot.getItem())) {
                        // the lectern's fill clears the grid into its storage and drops what does not fit, so the grid goes to
                        // the player first, and the step stops if anything is left in it
                        gridAway();
                        for (Slot cell : grid) if (!cell.getItem().isEmpty()) return Reason.INVENTORY_FULL;
                        fillLectern(candidates);
                        shown = showing(recipe, level);
                        if (!agrees(shown, resultSlot.getItem())) return notShown(target);
                    }
                    final RecipeHolder<?> holder = server.getRecipeManager()
                            .byKey(ResourceKey.create(Registries.RECIPE, request.recipe())).orElse(null);
                    if (holder == null || !(resultSlot.container instanceof RecipeCraftingHolder results)
                            || !results.setRecipeUsed(player, holder)) {
                        return Reason.RESULT_CHANGED;
                    }
                    setResult(shown);
                    if (freeFor(shown) < shown.getCount()) return Reason.INVENTORY_FULL;
                    // the lectern's craft does nothing without its current recipe, which would hand out the result for free
                    if (!lecternCurrent()) return crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.RESULT_CHANGED;
                    tookResult = true;
                    final boolean moved = take();
                    tookResult = false;
                    if (!moved) return Reason.INVENTORY_FULL;
                    crafted++;
                }
                return Reason.DONE;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                if (warnedFor != server) {
                    warnedFor = server;
                    NotEnoughItems.LOGGER.warn("Server-side autocrafting at an Ars Nouveau lectern failed; the client clicks instead", e);
                }
                if (tookResult) {
                    crafted++; // the result reached the inventory
                    tookResult = false;
                    return Reason.ERROR;
                }
                return crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.ERROR;
            } finally {
                // what the step leaves in the grid goes to the player: the lectern pushes the grid into its storage (and drops
                // what does not fit) when the client's cleanup shift-clicks it or the next fill clears it
                if (read) {
                    try {
                        gridAway();
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                        NotEnoughItems.LOGGER.warn("Moving the lectern's grid to the player failed", e);
                    }
                }
            }
        }

        /**
         * Finds the lectern's tile (the menu's {@code te}) and checks the menu's slots against it: the result (slot 0) on the
         * tile's result container, the nine cells (1-9) on the tile's crafting container in order, and the player's 36 slots
         * after them. Sets the grid, the result, the inventory, the tile and the selected tab. False when that does not hold.
         */
        private boolean readLectern() throws ReflectiveOperationException {
            final Object tile = field(menu, "te");
            if (!named(tile, LECTERN_TILE) || !isLectern(menu)) return false;
            if (!(reflect(tile, "getCraftingInv") instanceof CraftingContainer crafting) || crafting.getWidth() != 3
                    || crafting.getHeight() != 3) {
                return false;
            }
            final Object results = reflect(tile, "getCraftResult");
            final Slot result = menu.slots.get(0);
            if (!(result instanceof ResultSlot) || result.container != results) return false;
            final List<Slot> cells = new ArrayList<>(LECTERN_CELLS);
            for (int i = 0; i < LECTERN_CELLS; i++) {
                final Slot slot = menu.slots.get(i + 1);
                if (slot.container != crafting || slot.getContainerSlot() != i) return false;
                cells.add(slot);
            }
            final List<Slot> main = new ArrayList<>(MAIN_SLOTS);
            final boolean[] seen = new boolean[MAIN_SLOTS];
            for (int i = LECTERN_CELLS + 1; i < LECTERN_SLOTS; i++) {
                final Slot slot = menu.slots.get(i);
                final int at = slot.getContainerSlot();
                if (slot.container != player.getInventory() || at < 0 || at >= MAIN_SLOTS || seen[at]) return false;
                seen[at] = true;
                main.add(slot);
            }
            // null until the player picks a tab: the lectern reads it as "all tabs"
            final Object tab = field(menu, "selectedTab");
            if (tab != null && !(tab instanceof String)) return false;
            grid = cells;
            resultSlot = result;
            inventory = main;
            lecternTile = tile;
            lecternTab = (String) tab;
            return true;
        }

        /** The lectern's fill candidates: for each cell, copies of its ingredient's items with the chosen ones first. */
        private static ItemStack[][] candidates(Ingredient[] target, Set<Item> preferred) {
            final ItemStack[][] cells = new ItemStack[target.length][];
            for (int i = 0; i < target.length; i++) {
                final List<ItemStack> chosen = new ArrayList<>();
                final List<ItemStack> others = new ArrayList<>();
                if (target[i] != null) {
                    target[i].items().forEach(holder -> {
                        final ItemStack stack = new ItemStack(holder.value());
                        (preferred.contains(stack.getItem()) ? chosen : others).add(stack);
                    });
                }
                chosen.addAll(others);
                cells[i] = chosen.toArray(new ItemStack[0]);
            }
            return cells;
        }

        /** The lectern's own fill (its JEI transfer's call): the grid goes to its storage, then each cell takes one. */
        private void fillLectern(ItemStack[][] candidates) throws ReflectiveOperationException {
            final java.lang.reflect.Method transfer = lecternTile.getClass().getMethod("transferToGrid",
                    net.minecraft.world.entity.player.Player.class, ItemStack[][].class, String.class);
            transfer.setAccessible(true);
            transfer.invoke(lecternTile, player, candidates, lecternTab);
        }

        /** Whether the lectern's current recipe (a private field of its tile) is the requested one; false if none. */
        private boolean lecternCurrent() throws ReflectiveOperationException {
            final Object current = field(lecternTile, "currentRecipe");
            if (current == null) return false;
            // 1.20.1 holds the recipe itself and later versions a holder: the id is read by name either way
            final Object id = current instanceof RecipeHolder<?> holder ? holder.id().identifier() : reflect(current, "getId");
            return request.recipe().equals(id);
        }

        /** The vanilla take of the result slot: move it into the inventory, onQuickCraft, clear the slot, onTake. */
        private boolean take() {
            final ItemStack stack = resultSlot.getItem();
            final ItemStack before = stack.copy();
            insert(stack);
            if (stack.getCount() == before.getCount()) return false;
            resultSlot.onQuickCraft(stack, before);
            setResult(ItemStack.EMPTY); // a leftover that did not fit is dropped below and must not stay takeable
            resultSlot.onTake(player, stack);
            if (!stack.isEmpty()) dropAtFeet(player, stack);
            return true;
        }

        /**
         * The station's slots: 0-8 the 3x3 grid (one container that is not the player's, row-major), 9 the result. From 10 on,
         * the player's slots are the ones in the player's inventory (exactly 36, each once), and every other slot is the side
         * inventory, wherever it sits in the menu.
         */
        private boolean readStation(List<Slot> gridSlots, List<Slot> inventorySlots) {
            final var shared = menu.slots.get(0).container;
            for (int i = 0; i < STATION_SIDE * STATION_SIDE; i++) {
                final Slot slot = menu.slots.get(i);
                if (slot.container != shared || slot.getContainerSlot() != i || slot.index != i) return false;
                gridSlots.add(slot);
            }
            resultSlot = menu.slots.get(STATION_RESULT_INDEX);
            if (resultSlot.index != STATION_RESULT_INDEX) return false;
            final boolean[] seen = new boolean[MAIN_SLOTS];
            final List<Slot> side = new ArrayList<>();
            for (int i = STATION_RESULT_INDEX + 1; i < menu.slots.size(); i++) {
                final Slot slot = menu.slots.get(i);
                if (slot.container != player.getInventory()) {
                    side.add(slot);
                    continue;
                }
                final int at = slot.getContainerSlot();
                if (at < 0 || at >= MAIN_SLOTS || seen[at]) return false;
                seen[at] = true;
                inventorySlots.add(slot);
            }
            if (inventorySlots.size() != MAIN_SLOTS) return false;
            storage = side;
            return true;
        }

        /**
         * The station's own take: its quickMoveStack crafts one batch (awards the recipe, uses the ingredients, puts the
         * remainders back into the grid) and moves the result into the player's inventory. The result slot is not set or
         * cleared here. The inventory and the side inventory must gain the result's count for each craft.
         */
        private boolean takeAtStation(ItemStack made) {
            stationMade = made;
            stationBefore = countHeld(made);
            // cleared only after the call returns: if it throws, the flag stays and the grid is left as it is, since the
            // ingredients may already be used up
            tookResult = true;
            menu.quickMoveStack(player, resultSlot.index);
            tookResult = false;
            final int gained = stationGained();
            final int count = made.getCount();
            if (gained >= count && gained % count == 0) {
                crafted += gained / count;
                return true;
            }
            NotEnoughItems.LOGGER.warn("Server-side crafting at the station: the inventory gained {} of {} made, stopping", gained, count);
            return false;
        }

        /** How many of the station's result the inventory and the side inventory gained since the take began. */
        int stationGained() {
            return countHeld(stationMade) - stationBefore;
        }

        private int countHeld(ItemStack like) {
            int count = 0;
            for (List<Slot> slots : List.of(inventory, storage)) {
                for (Slot slot : slots) {
                    final ItemStack held = slot.getItem();
                    if (!held.isEmpty() && ItemStack.isSameItemSameComponents(held, like)) count += held.getCount();
                }
            }
            return count;
        }

        /** Puts the grid back into the inventory (what does not fit stays in the grid), then syncs the menu. */
        private Reason finish(Reason reason) {
            restoreGrid();
            menu.broadcastChanges();
            return reason;
        }

        void restoreGrid() {
            boolean empty = true;
            for (Slot slot : grid) {
                if (!slot.getItem().isEmpty()) stash(slot);
                if (!slot.getItem().isEmpty()) empty = false;
            }
            // The result slot was set by hand, so it must not keep showing a result the grid no longer makes.
            if (!station && resultSlot != null && !grid.isEmpty()) {
                if (empty) setResult(ItemStack.EMPTY);
                else if (menu != null) menu.slotsChanged(grid.get(0).container);
            }
        }

        /** Writes the result through the slot's container (a mod's result slot may ignore {@code Slot.set}). */
        private void setResult(ItemStack stack) {
            resultSlot.container.setItem(resultSlot.getContainerSlot(), stack);
            resultSlot.setChanged();
        }

        /** Moves a grid slot's stack into the inventory; false when some of it did not fit (it stays in the slot). */
        private boolean stash(Slot slot) {
            final ItemStack stack = slot.getItem();
            insert(stack);
            insertInto(storage, stack); // what the inventory did not take goes into the side inventory
            slot.set(stack.isEmpty() ? ItemStack.EMPTY : stack);
            return stack.isEmpty();
        }

        /** One item of the slots the ingredient accepts: a chosen one first, then the one the slot had last. */
        private static Slot pick(List<Slot> from, Ingredient ingredient, Set<Item> preferred, Item previous) {
            Slot best = null;
            int bestScore = -1;
            for (Slot slot : from) {
                final ItemStack stack = slot.getItem();
                if (stack.isEmpty() || !ingredient.test(stack)) continue;
                final int score = (preferred.contains(stack.getItem()) ? 2 : 0) + (stack.getItem() == previous ? 1 : 0);
                if (score > bestScore) {
                    best = slot;
                    bestScore = score;
                }
            }
            return best;
        }

        /** The id of the item that ran out: the chosen one that fits the ingredient, else the ingredient's first. */
        private Identifier missingId(Ingredient ingredient) {
            for (Identifier id : request.preferred()) {
                final Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
                if (item != null && ingredient.test(new ItemStack(item))) return id;
            }
            return ingredient.items().findFirst().map(h -> BuiltInRegistries.ITEM.getKey(h.value())).orElse(null);
        }

        /** How much of the stack the inventory has room for, counted up to the stack's size. */
        private int freeFor(ItemStack stack) {
            int free = 0;
            for (Slot slot : inventory) {
                final ItemStack held = slot.getItem();
                if (held.isEmpty()) {
                    if (slot.mayPlace(stack)) free += Math.min(slot.getMaxStackSize(stack), stack.getMaxStackSize());
                } else if (stack.isStackable() && ItemStack.isSameItemSameComponents(held, stack)) {
                    free += Math.max(0, slot.getMaxStackSize(held) - held.getCount());
                }
                if (free >= stack.getCount()) return stack.getCount();
            }
            return free;
        }

        /** Moves the stack into the player's main slots: first onto stacks of the same item, then into empty slots. */
        private void insert(ItemStack stack) {
            insertInto(inventory, stack);
        }

        /** Moves what fits of the stack into the slots: onto stacks of the same item first, then into empty slots. Slots are
         *  written with set, never by changing a stack in place, since a storage slot may hand out a copy of its stack. */
        private static void insertInto(List<Slot> places, ItemStack stack) {
            if (stack.isStackable()) {
                for (Slot slot : places) {
                    if (stack.isEmpty()) return;
                    final ItemStack held = slot.getItem();
                    if (held.isEmpty() || !ItemStack.isSameItemSameComponents(stack, held) || !slot.mayPlace(stack)) continue;
                    final int room = slot.getMaxStackSize(held) - held.getCount();
                    if (room <= 0) continue;
                    final int moved = Math.min(room, stack.getCount());
                    final ItemStack after = held.copy();
                    after.grow(moved);
                    slot.set(after);
                    stack.shrink(moved);
                }
            }
            for (Slot slot : places) {
                if (stack.isEmpty()) return;
                if (!slot.getItem().isEmpty() || !slot.mayPlace(stack)) continue;
                slot.set(stack.split(Math.min(stack.getCount(), slot.getMaxStackSize(stack))));
            }
        }
    }

    /** Drops a stack at the player's feet; from 26.3 the server says so with a {@code Prediction}. */
    private static void dropAtFeet(net.minecraft.world.entity.player.Player player, ItemStack stack) {
        player.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY);
    }
}
