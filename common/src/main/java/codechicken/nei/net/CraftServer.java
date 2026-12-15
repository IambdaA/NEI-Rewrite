package codechicken.nei.net;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.net.CraftPackets.CraftRequest;
import codechicken.nei.net.CraftPackets.CraftResult;
import codechicken.nei.net.CraftPackets.Reason;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

/**
 * The server half of autocrafting at a crafting grid: a craft request is done on the server thread in one tick, so the
 * client does not click item by item. Common code: nothing from the client is touched here.
 *
 * The recipe is laid out in the grid cell by cell from the player's inventory, checked against the recipe itself, and taken
 * as the menu takes it, so remainders, tool wear, advancements and crafting events happen as for a player's craft. It
 * answers how many crafts were made and why it stopped ({@link Reason}); the client goes on by clicks when the menu is not
 * supported. Covered: the vanilla crafting table and inventory grid, AE2's crafting terminal (see {@link Ae2Craft}), Tinkers'
 * Crafting Station, Sophisticated Storage's crafting upgrade (its cells are written quietly, as the addon does) and Ars
 * Nouveau's crafting lectern. All mod classes are read by name and reflection only.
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

    /** Sophisticated Storage's storage menu base and its crafting upgrade, by class name. */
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
        final MinecraftServer server = player.getServer();
        if (server == null) return new CraftResult(request.requestId(), 0, Reason.ERROR, null);
        if (!allow(player, server)) return new CraftResult(request.requestId(), 0, Reason.BUSY, null);
        if (request.times() < 1 || request.times() > CraftPackets.MAX_TIMES) {
            return new CraftResult(request.requestId(), 0, Reason.ERROR, null);
        }
        final Job job = new Job(player, request);
        final Reason reason = job.run();
        return new CraftResult(request.requestId(), job.crafted, reason, job.missing);
    }

    /** At most one request per player per tick and {@link CraftLimit#PER_SECOND} per second. */
    private static boolean allow(ServerPlayer player, MinecraftServer server) {
        final long tick = server.getTickCount();
        if (LIMITS.size() > 256) LIMITS.values().removeIf(v -> v[0] < tick - 200 || v[0] > tick);
        return CraftLimit.allow(LIMITS.computeIfAbsent(player.getUUID(), id -> CraftLimit.fresh(tick)), tick);
    }

    /** Logs that the server-side craft failed, once per server start. {@code cause} may be null. */
    private static void warnOnce(MinecraftServer server, String what, Throwable cause) {
        if (warnedFor == server) return;
        warnedFor = server;
        final String text = "Server-side autocrafting failed ({}); the client falls back to its own clicks";
        if (cause == null) NotEnoughItems.LOGGER.warn(text, what);
        else NotEnoughItems.LOGGER.warn(text, what, cause);
    }

    /**
     * Whether the menu is Tinkers' Crafting Station: the station's class name, its own 46 slots or more (more with a side
     * inventory beside it), a result slot of the station's kind, and a 3x3 grid that is one container which is not the
     * player's. Read by name only.
     */
    public static boolean isStation(AbstractContainerMenu menu) {
        if (!menu.getClass().getName().equals(STATION_MENU) || menu.slots.size() < STATION_SLOTS) return false;
        if (!isStationResult(menu.slots.get(STATION_RESULT_INDEX))) return false;
        final Container grid = menu.slots.get(0).container;
        if (grid instanceof Inventory) return false;
        for (int i = 1; i < STATION_SIDE * STATION_SIDE; i++) {
            if (menu.slots.get(i).container != grid) return false;
        }
        return true;
    }

    /** Whether the slot is the station's result: a PlayerSensitiveLazyResultSlot, or any subclass of LazyResultSlot. */
    public static boolean isStationResult(Slot slot) {
        if (slot == null) return false;
        for (Class<?> type = slot.getClass(); type != null && type != Slot.class; type = type.getSuperclass()) {
            if (type.getName().equals(STATION_RESULT) || type.getName().equals(STATION_RESULT_BASE)) return true;
        }
        return false;
    }

    /**
     * Whether the menu is Ars Nouveau's crafting lectern as the server crafts at it: the terminal menu's class name, its 46
     * slots, and the result and the nine cells active (the expanded view turns them off).
     */
    public static boolean isLectern(AbstractContainerMenu menu) {
        if (!named(menu, LECTERN_MENU) || menu.slots.size() != LECTERN_SLOTS) return false;
        for (int i = 0; i <= LECTERN_CELLS; i++) {
            if (!menu.slots.get(i).isActive()) return false;
        }
        return true;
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
        if (o == null) return false;
        for (Class<?> type = o.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            if (type.getName().equals(name)) return true;
        }
        return false;
    }

    /** Calls a public no-argument method by name; a changed name throws, which the craft answers as an unsupported menu. */
    private static Object reflect(Object target, String name) throws ReflectiveOperationException {
        final Method method = target.getClass().getMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    /** The value of a field by name, on the object's class or one of its superclasses. */
    private static Object field(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                final Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException notHere) {
                // the superclass is looked at next
            }
        }
        throw new NoSuchFieldException(name);
    }

    /**
     * The recipe's cells laid out for a grid of this size (shaped at the top-left, shapeless in the first cells). An
     * unused cell is null; {@code null} is returned when the recipe does not fit.
     */
    static Ingredient[] layout(CraftingRecipe recipe, int width, int height) {
        final Ingredient[] target = new Ingredient[width * height];
        if (recipe instanceof ShapedRecipe shaped) {
            if (shaped.getWidth() > width || shaped.getHeight() > height) return null;
            final List<Ingredient> cells = shaped.getIngredients();
            for (int i = 0; i < cells.size(); i++) {
                final Ingredient cell = cells.get(i);
                target[i / shaped.getWidth() * width + i % shaped.getWidth()] = cell.isEmpty() ? null : cell;
            }
        } else {
            int filled = 0;
            for (Ingredient ingredient : recipe.getIngredients()) {
                if (ingredient.isEmpty()) continue;
                if (filled >= target.length) return null;
                target[filled++] = ingredient;
            }
        }
        return target;
    }

    private static int countFilled(Ingredient[] target) {
        int n = 0;
        for (Ingredient ingredient : target) if (ingredient != null) n++;
        return n;
    }

    /** A read-only copy of a grid for the recipe's own check: the recipe reads this instead of a menu's cells. */
    private static final class GridView implements CraftingContainer {

        private final List<ItemStack> items = new ArrayList<>();
        private final int width;
        private final int height;

        GridView(List<Slot> grid, int width, int height) {
            this.width = width;
            this.height = height;
            for (Slot slot : grid) items.add(slot.getItem().copy());
        }

        @Override
        public int getWidth() {
            return width;
        }

        @Override
        public int getHeight() {
            return height;
        }

        @Override
        public List<ItemStack> getItems() {
            return Collections.unmodifiableList(items);
        }

        @Override
        public int getContainerSize() {
            return items.size();
        }

        @Override
        public boolean isEmpty() {
            for (ItemStack stack : items) {
                if (!stack.isEmpty()) return false;
            }
            return true;
        }

        @Override
        public ItemStack getItem(int index) {
            return index >= 0 && index < items.size() ? items.get(index) : ItemStack.EMPTY;
        }

        @Override
        public ItemStack removeItem(int index, int count) {
            throw new UnsupportedOperationException("the grid copy is read-only");
        }

        @Override
        public ItemStack removeItemNoUpdate(int index) {
            throw new UnsupportedOperationException("the grid copy is read-only");
        }

        @Override
        public void setItem(int index, ItemStack stack) {
            throw new UnsupportedOperationException("the grid copy is read-only");
        }

        @Override
        public void setChanged() {}

        @Override
        public boolean stillValid(Player player) {
            return true;
        }

        @Override
        public void clearContent() {
            throw new UnsupportedOperationException("the grid copy is read-only");
        }

        @Override
        public void fillStackedContents(StackedContents contents) {
            for (ItemStack stack : items) contents.accountSimpleStack(stack);
        }
    }

    /** One request in progress. */
    private static final class Job {

        private final ServerPlayer player;
        private final CraftRequest request;
        AbstractContainerMenu menu;
        private List<Slot> grid = List.of();
        private List<Slot> inventory = List.of();
        /** The side inventory (a station's chest) or Sophisticated's storage: the fill takes from it and returns to it. */
        private List<Slot> storage = List.of();
        private Slot resultSlot;
        private int width = STATION_SIDE;
        private int height = STATION_SIDE;
        int crafted;
        ResourceLocation missing;
        /** Set once a take has started, until its onTake has finished. */
        boolean tookResult;
        /** The result of the take in progress (a copy), and the player's count of it before the take. */
        private ItemStack takeMade = ItemStack.EMPTY;
        private int takeBefore;
        private boolean station;
        private boolean ae2;
        private boolean sophisticated;
        private boolean lectern;
        /** AE2: a craft was clicked; the result on the cursor; whether the network may take items. */
        private boolean clicked;
        private ItemStack madeOnCursor = ItemStack.EMPTY;
        private boolean network;
        /** Sophisticated: the craft matrix, the cell the fill last wrote quietly, the item handler written quietly. */
        private Container craftMatrix;
        private int lastWritten = -1;
        private Object quietHandler;
        private Method quietSetter;
        private boolean quietTried;
        /** Lectern: the tile the menu crafts for, and its selected tab. */
        private Object lecternTile;
        private String lecternTab;

        Job(ServerPlayer player, CraftRequest request) {
            this.player = player;
            this.request = request;
        }

        Reason run() {
            final MinecraftServer server = player.getServer();
            if (server == null) return Reason.ERROR;
            menu = player.containerMenu;
            ae2 = Ae2Craft.isTerminal(menu);
            station = !ae2 && isStation(menu);
            sophisticated = !ae2 && !station && named(menu, STORAGE_MENU);
            lectern = !ae2 && !station && !sophisticated && isLectern(menu);
            final boolean toms = named(menu, TOMS_MENU) || named(menu, TOMS_MENU_OLD);
            if (menu.containerId != request.containerId() || player.isSpectator() || !player.isAlive() || player.isRemoved()
                    || !menu.stillValid(player) || !ae2 && !station && !sophisticated && !lectern && !toms
                    && menu.getClass() != CraftingMenu.class && menu.getClass() != InventoryMenu.class) {
                return Reason.UNSUPPORTED_MENU;
            }
            final Level level = player.level();
            final Recipe<?> found = server.getRecipeManager().byKey(request.recipe()).orElse(null);
            if (!(found instanceof CraftingRecipe recipe)) return Reason.BAD_RECIPE;
            if (ae2) return runAe2(server, recipe, level);
            try {
                if (sophisticated) return runStorage(recipe, level);
                if (lectern) return runLectern(server, recipe, level);
                return runGrid(recipe, level);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                warnOnce(server, "the craft threw", e);
                final boolean took = tookResult;
                tookResult = false;
                try {
                    // a take that threw may have moved the result already: it counts when the inventory gained its count
                    if (took && tookLanded()) crafted++;
                    else if (!took && !lectern) restoreGrid();
                    if (menu != null) menu.broadcastChanges();
                } catch (RuntimeException | LinkageError ignored) {
                    // the grid stays as it is
                }
                return crafted == 0 && !took ? Reason.UNSUPPORTED_MENU : Reason.ERROR;
            }
        }

        /** The vanilla crafting table, the inventory, and Tinkers' Crafting Station. */
        private Reason runGrid(CraftingRecipe recipe, Level level) throws ReflectiveOperationException {
            final List<Slot> gridSlots = new ArrayList<>();
            final List<Slot> inventorySlots = new ArrayList<>();
            CraftingContainer container = null;
            if (station) {
                if (!readStation(gridSlots, inventorySlots)) return Reason.UNSUPPORTED_MENU;
            } else {
                for (Slot slot : menu.slots) {
                    if (slot instanceof ResultSlot) {
                        if (resultSlot == null) resultSlot = slot;
                    } else if (slot.container instanceof CraftingContainer) {
                        gridSlots.add(slot);
                    } else if (slot.container instanceof Inventory && slot.getContainerSlot() < MAIN_SLOTS) {
                        inventorySlots.add(slot);
                    }
                }
                gridSlots.sort(Comparator.comparingInt(Slot::getContainerSlot));
                if (resultSlot == null || gridSlots.isEmpty()
                        || !(gridSlots.get(0).container instanceof CraftingContainer crafting)) {
                    return Reason.UNSUPPORTED_MENU;
                }
                container = crafting;
                width = crafting.getWidth();
                height = crafting.getHeight();
            }
            if (gridSlots.size() != width * height || !recipe.canCraftInDimensions(width, height)) {
                return Reason.BAD_RECIPE;
            }
            grid = gridSlots;
            inventory = inventorySlots;

            final Ingredient[] target = layout(recipe, width, height);
            if (target == null || countFilled(target) == 0) return Reason.BAD_RECIPE;
            final ItemStack expected = recipe.getResultItem(level.registryAccess());
            final Set<Item> preferred = preferredItems();
            final long limit = ServerConfig.limitNanos();
            final long start = limit > 0 ? System.nanoTime() : 0;

            // the grid starts empty: what is in it goes back into the inventory
            for (Slot slot : grid) {
                if (!slot.getItem().isEmpty() && !stash(slot)) return finish(Reason.INVENTORY_FULL);
            }
            // the inventory first, then the side inventory (a station's chest): the fill takes from both
            final List<Slot> sources = new ArrayList<>(inventory);
            for (Slot slot : storage) {
                if (slot.mayPickup(player)) sources.add(slot);
            }
            final Item[] previous = new Item[grid.size()];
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
                // menu updates it. The station's grid is checked as a copy, so the recipe cannot change the real one.
                final CraftingContainer view = station ? new GridView(grid, width, height) : container;
                // A station disagreement on the first craft means its menu does not read like the recipe's, so the clicks go on
                final Reason disagree = station && crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.RESULT_CHANGED;
                if (!recipe.matches(view, level)) return finish(disagree);
                final ItemStack shown = recipe.assemble(view, level.registryAccess());
                if (shown.isEmpty() || !expected.isEmpty()
                        && (!ItemStack.isSameItem(shown, expected) || shown.getCount() != expected.getCount())) {
                    return finish(Reason.RESULT_CHANGED);
                }
                if (station) {
                    // the station makes its own result from its grid: it must be the one the recipe makes, tags and count
                    // included, since the count of the take is read with them
                    final ItemStack offered = resultSlot.getItem().copy();
                    if (offered.isEmpty() || !ItemStack.isSameItemSameTags(offered, shown)
                            || offered.getCount() != shown.getCount()) {
                        return finish(disagree);
                    }
                    if (freeFor(shown) < shown.getCount()) return finish(Reason.INVENTORY_FULL);
                    if (!takeAtStation(offered)) return finish(crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.ERROR);
                    continue;
                }
                // vanilla's own check: with limited crafting on, only recipes the player has unlocked
                if (!(resultSlot.container instanceof ResultContainer results) || !results.setRecipeUsed(level, player, recipe)) {
                    return finish(Reason.RESULT_CHANGED);
                }
                setResult(shown);
                if (!roomFor(shown)) return finish(Reason.INVENTORY_FULL);
                if (!take(level)) return finish(Reason.INVENTORY_FULL);
                crafted++;
            }
            return finish(Reason.DONE);
        }

        /** Tinkers' Crafting Station's slots: 0-8 the 3x3 grid, 9 the result, then the player's and the side inventory's. */
        private boolean readStation(List<Slot> gridSlots, List<Slot> inventorySlots) {
            if (menu.slots.size() < STATION_SLOTS) return false;
            final Container shared = menu.slots.get(0).container;
            if (shared instanceof Inventory) return false;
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
         * remainders back into the grid) and moves the result into the player's inventory. The inventory and the side
         * inventory must gain the result's count for each craft, else one warning and false.
         */
        private boolean takeAtStation(ItemStack made) {
            beginTake(made);
            menu.quickMoveStack(player, resultSlot.index);
            tookResult = false;
            final int gained = countHeld(made) - takeBefore;
            final int count = made.getCount();
            if (gained >= count && gained % count == 0) {
                crafted += gained / count;
                return true;
            }
            NotEnoughItems.LOGGER.warn("Server-side crafting at the station: the inventory gained {} of {} made, stopping", gained, count);
            return false;
        }

        /**
         * Sophisticated Storage's crafting upgrade. The grid is the upgrade's nine cells, the storage is the menu's slots that
         * are neither the player's, the cells nor the result. Each craft fills the empty cells from the player's inventory
         * first and then the storage, with quiet writes (see {@link #quietSet}), checks the grid as a copy, and takes with
         * the menu's own quickMoveStack of the result slot.
         */
        private Reason runStorage(CraftingRecipe recipe, Level level) throws ReflectiveOperationException {
            if (!menu.getCarried().isEmpty() || !readStorage()) return Reason.UNSUPPORTED_MENU;
            if (!recipe.canCraftInDimensions(STATION_SIDE, STATION_SIDE)) return Reason.BAD_RECIPE;
            final Ingredient[] target = layout(recipe, STATION_SIDE, STATION_SIDE);
            if (target == null || countFilled(target) == 0) return Reason.BAD_RECIPE;
            final ItemStack expected = recipe.getResultItem(level.registryAccess());
            final Set<Item> preferred = preferredItems();
            final long limit = ServerConfig.limitNanos();
            final long start = limit > 0 ? System.nanoTime() : 0;

            // the inventory first, then the storage: the cells are filled from these, and returned items go to them
            final List<Slot> places = new ArrayList<>(inventory);
            places.addAll(storage);
            final List<Slot> sources = new ArrayList<>();
            for (Slot slot : places) {
                if (slot.mayPickup(player)) sources.add(slot);
            }
            for (int i = 0; i < grid.size(); i++) {
                if (!grid.get(i).getItem().isEmpty() && !cellBack(i, places)) return finish(Reason.INVENTORY_FULL);
            }
            final Item[] previous = new Item[grid.size()];
            while (crafted < request.times()) {
                if (limit > 0 && crafted > 0 && System.nanoTime() - start >= limit) break;
                for (int i = 0; i < grid.size(); i++) {
                    final Ingredient ingredient = target[i];
                    final ItemStack held = grid.get(i).getItem();
                    if (ingredient == null) {
                        if (!held.isEmpty() && !cellBack(i, places)) return finish(Reason.RESULT_CHANGED);
                        continue;
                    }
                    if (!held.isEmpty()) {
                        if (ingredient.test(held)) {
                            previous[i] = held.getItem();
                            continue;
                        }
                        if (!cellBack(i, places)) return finish(Reason.RESULT_CHANGED);
                    }
                    final Slot from = pick(sources, ingredient, preferred, previous[i]);
                    if (from == null) {
                        missing = missingId(ingredient);
                        return finish(Reason.MISSING_INGREDIENT);
                    }
                    final ItemStack one = from.remove(1);
                    if (one.isEmpty()) {
                        missing = missingId(ingredient);
                        return finish(Reason.MISSING_INGREDIENT);
                    }
                    previous[i] = one.getItem();
                    try {
                        quietSet(i, one);
                        lastWritten = i;
                    } catch (RuntimeException | LinkageError e) {
                        // the rule for throwing writes (see setCell): a stack the cell holds is not given back
                        if (!sameStack(craftMatrix.getItem(i), one)) giveBack(from, one, places);
                        throw e;
                    }
                }
                // one ordinary write after the quiet ones: the upgrade looks the recipe up once for the whole fill
                if (lastWritten >= 0) {
                    resetGridList();
                    craftMatrix.setItem(lastWritten, craftMatrix.getItem(lastWritten));
                }
                lastWritten = -1;
                final GridView view = new GridView(grid, STATION_SIDE, STATION_SIDE);
                final Reason disagree = crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.RESULT_CHANGED;
                if (!recipe.matches(view, level)) return finish(disagree);
                final ItemStack shown = recipe.assemble(view, level.registryAccess());
                if (shown.isEmpty() || !expected.isEmpty()
                        && (!ItemStack.isSameItem(shown, expected) || shown.getCount() != expected.getCount())) {
                    return finish(Reason.RESULT_CHANGED);
                }
                // the menu's result must be this recipe's (item, tags and count), or the take crafts another one
                if (!agrees(shown, resultSlot.getItem())) return finish(disagree);
                if (!roomFor(shown)) return finish(Reason.INVENTORY_FULL);

                beginTake(shown);
                final ItemStack made = menu.quickMoveStack(player, resultSlot.index);
                tookResult = false;
                // nothing had room for the result: nothing was consumed
                if (made.isEmpty()) return finish(Reason.INVENTORY_FULL);
                if (!ItemStack.isSameItemSameTags(made, shown) || made.getCount() != shown.getCount()) {
                    warnOnce(player.getServer(), "the crafting upgrade's take gave " + made.getCount() + " of "
                        + shown.getCount(), null);
                    return finish(Reason.ERROR);
                }
                crafted++;
            }
            return finish(Reason.DONE);
        }

        /**
         * Finds the crafting upgrade and the storage of the open menu, by name and reflection. The menu must have exactly one
         * crafting upgrade whose ten slots are the menu's own (the nine cells, then the result), and as many storage slots as
         * the menu reports. Sets the grid, the result, the craft matrix, the inventory and the storage.
         */
        private boolean readStorage() throws ReflectiveOperationException {
            if (!(reflect(menu, "getUpgradeContainers") instanceof Map<?, ?> containers)) return false;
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
            if (!(reflect(upgrade, "getRecipeSlots") instanceof List<?> cells) || !cells.equals(all.subList(0, STORAGE_CELLS))) {
                return false;
            }
            final List<Slot> slots = new ArrayList<>(STORAGE_SLOTS);
            for (Object o : all) {
                // the menu hands out each of these at its index, so they are the menu's own slots
                if (!(o instanceof Slot slot) || menu.getSlot(slot.index) != slot) return false;
                slots.add(slot);
            }
            if (!(slots.get(STORAGE_SLOTS - 1) instanceof ResultSlot result)) return false;
            if (!(reflect(upgrade, "getCraftMatrix") instanceof Container matrix) || matrix.getContainerSize() != STORAGE_CELLS) {
                return false;
            }
            // The cell slots cannot be compared by container (Forge's shared empty container): each cell must hold the
            // matrix's own stack instead, since both read one item handler.
            for (int i = 0; i < STORAGE_CELLS; i++) {
                final ItemStack cell = slots.get(i).getItem();
                final ItemStack written = matrix.getItem(i);
                final boolean same = cell == written || cell.isEmpty() && written.isEmpty();
                if (slots.get(i).getContainerSlot() != i || !same) return false;
            }
            final List<Slot> cellSlots = slots.subList(0, STORAGE_CELLS);
            final List<Slot> side = new ArrayList<>();
            for (Slot slot : menu.slots) {
                if (!(slot.container instanceof Inventory) && slot != result && !cellSlots.contains(slot)) side.add(slot);
            }
            if (!(reflect(menu, "getNumberOfStorageInventorySlots") instanceof Integer size) || side.size() != size) return false;
            final List<Slot> main = new ArrayList<>();
            for (Slot slot : menu.slots) {
                if (slot.container instanceof Inventory && slot.getContainerSlot() < MAIN_SLOTS) main.add(slot);
            }
            grid = new ArrayList<>(cellSlots);
            resultSlot = result;
            craftMatrix = matrix;
            inventory = main;
            storage = side;
            width = STATION_SIDE;
            height = STATION_SIDE;
            return true;
        }

        /**
         * Ars Nouveau's crafting lectern. The grid and the result belong to the lectern's tile, and its storage is not among
         * the menu's slots. A fill is the lectern's own transfer: it moves the grid into its storage, then fills each cell from
         * the storage and the inventory. Each craft checks the grid as a copy against the recipe and the result slot, then
         * takes with the vanilla take; the result's onTake makes the lectern craft, but only while its current recipe is this
         * one, so that is checked first. The grid goes to the player before each fill and at the end.
         */
        private Reason runLectern(MinecraftServer server, CraftingRecipe recipe, Level level) throws ReflectiveOperationException {
            boolean read = false;
            try {
                if (!menu.getCarried().isEmpty() || !readLectern()) return Reason.UNSUPPORTED_MENU;
                read = true;
                width = STATION_SIDE;
                height = STATION_SIDE;
                if (!recipe.canCraftInDimensions(width, height)) return Reason.BAD_RECIPE;
                final Ingredient[] target = layout(recipe, width, height);
                if (target == null || countFilled(target) == 0) return Reason.BAD_RECIPE;
                final ItemStack expected = recipe.getResultItem(level.registryAccess());
                final ItemStack[][] candidates = candidates(target, preferredItems());
                final long limit = ServerConfig.limitNanos();
                final long start = limit > 0 ? System.nanoTime() : 0;
                while (crafted < request.times()) {
                    if (limit > 0 && crafted > 0 && System.nanoTime() - start >= limit) break;
                    ItemStack shown = showing(recipe, level);
                    if (!agrees(shown, resultSlot.getItem())) {
                        // the lectern's fill clears the grid into its storage and drops what does not fit, so the grid goes to
                        // the player first, and the step stops if anything is left in it
                        gridAway();
                        for (Slot cell : grid) {
                            if (!cell.getItem().isEmpty()) return Reason.INVENTORY_FULL;
                        }
                        fillLectern(candidates);
                        shown = showing(recipe, level);
                        if (!agrees(shown, resultSlot.getItem())) return notShown(target);
                    }
                    if (!expected.isEmpty() && (!ItemStack.isSameItem(shown, expected) || shown.getCount() != expected.getCount())) {
                        return Reason.RESULT_CHANGED;
                    }
                    // vanilla's own check: with limited crafting on, only recipes the player has unlocked
                    if (!(resultSlot.container instanceof ResultContainer results) || !results.setRecipeUsed(level, player, recipe)) {
                        return Reason.RESULT_CHANGED;
                    }
                    setResult(shown);
                    if (!roomFor(shown)) return Reason.INVENTORY_FULL;
                    // the lectern's craft does nothing without its current recipe, which would hand out the result for free
                    if (!lecternCurrent(recipe)) return crafted == 0 ? Reason.UNSUPPORTED_MENU : Reason.RESULT_CHANGED;
                    if (!take(level)) return Reason.INVENTORY_FULL;
                    crafted++;
                }
                return Reason.DONE;
            } finally {
                // what the step leaves in the grid goes to the player: the lectern pushes the grid into its storage when the
                // client's cleanup shift-clicks it or the next fill clears it
                if (read) {
                    try {
                        gridAway();
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                        warnOnce(server, "moving the lectern's grid to the player threw", e);
                    }
                }
            }
        }

        /**
         * Finds the lectern's tile (the menu's {@code te}) and checks the menu's slots against it: the result (slot 0) on the
         * tile's result container, the nine cells (1-9) on the tile's crafting container in order, and the player's 36 slots
         * after them. Sets the grid, the result, the inventory, the tile and the selected tab.
         */
        private boolean readLectern() throws ReflectiveOperationException {
            final Object tile = field(menu, "te");
            if (!named(tile, LECTERN_TILE) || !isLectern(menu)) return false;
            if (!(reflect(tile, "getCraftingInv") instanceof CraftingContainer crafting) || crafting.getWidth() != STATION_SIDE
                    || crafting.getHeight() != STATION_SIDE) {
                return false;
            }
            if (!(reflect(tile, "getCraftResult") instanceof ResultContainer results)) return false;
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

        /** The lectern's fill candidates: for each cell, the copies of its ingredient's items with the chosen ones first. */
        private static ItemStack[][] candidates(Ingredient[] target, Set<Item> preferred) {
            final ItemStack[][] cells = new ItemStack[target.length][];
            for (int i = 0; i < target.length; i++) {
                final List<ItemStack> chosen = new ArrayList<>();
                final List<ItemStack> others = new ArrayList<>();
                if (target[i] != null) {
                    for (ItemStack stack : target[i].getItems()) {
                        if (stack.isEmpty()) continue;
                        (preferred.contains(stack.getItem()) ? chosen : others).add(stack.copy());
                    }
                }
                chosen.addAll(others);
                cells[i] = chosen.toArray(new ItemStack[0]);
            }
            return cells;
        }

        /** The lectern's own fill (its JEI transfer's call): the grid goes to its storage, then each cell takes one. */
        private void fillLectern(ItemStack[][] candidates) throws ReflectiveOperationException {
            final Method transfer = lecternTile.getClass().getMethod("transferToGrid", Player.class, ItemStack[][].class, String.class);
            transfer.setAccessible(true);
            transfer.invoke(lecternTile, player, candidates, lecternTab);
        }

        /** Whether the lectern's current recipe (a private field of its tile) is the requested one; false if none. */
        private boolean lecternCurrent(CraftingRecipe recipe) throws ReflectiveOperationException {
            final Object current = field(lecternTile, "currentRecipe");
            return current instanceof Recipe<?> held && recipe.getId().equals(held.getId());
        }

        /**
         * AE2's crafting terminal. The grid holds real items, so the fill is AE2's own packet, and each craft is AE2's craft
         * action: one craft, the result on the cursor, then into the network and the inventory. The grid is read as a copy for
         * the recipe's check. It is left as AE2 left it: the next fill moves out what does not fit. The request's preferred
         * items are not used, since AE2's fill picks its own items. A failure is UNSUPPORTED_MENU before the first craft and
         * ERROR after.
         */
        private Reason runAe2(MinecraftServer server, CraftingRecipe recipe, Level level) {
            try {
                final Ingredient[] target = layout(recipe, STATION_SIDE, STATION_SIDE);
                if (!recipe.canCraftInDimensions(STATION_SIDE, STATION_SIDE) || target == null || countFilled(target) == 0) {
                    return Reason.BAD_RECIPE;
                }
                final List<Slot> gridSlots = Ae2Craft.slots(menu, "CRAFTING_GRID");
                final List<Slot> results = Ae2Craft.slots(menu, "CRAFTING_RESULT");
                if (gridSlots.size() != STATION_SIDE * STATION_SIDE || results.size() != 1 || !Ae2Craft.isResult(results.get(0))
                        || !Ae2Craft.usable(menu) || !menu.getCarried().isEmpty()) {
                    return Reason.UNSUPPORTED_MENU;
                }
                final Slot result = results.get(0);
                grid = gridSlots;
                final List<Slot> main = new ArrayList<>();
                for (Slot slot : menu.slots) {
                    if (slot.container instanceof Inventory && slot.getContainerSlot() < MAIN_SLOTS) main.add(slot);
                }
                inventory = main;
                // the grid's items and the results go into the network only when it has storage and its view can be refreshed
                network = Ae2Craft.networked(menu) && Ae2Craft.refreshNetworkView(menu);
                final long limit = ServerConfig.limitNanos();
                final long start = limit > 0 ? System.nanoTime() : 0;
                while (crafted < request.times()) {
                    if (limit > 0 && crafted > 0 && System.nanoTime() - start >= limit) break;
                    ItemStack shown = showing(recipe, level);
                    if (!agrees(shown, result.getItem())) {
                        // the grid is not the recipe's yet: its items go into the network (the inventory without one), the view
                        // is refreshed so AE2's fill sees them, and the check is made again on what AE2 left
                        gridAway();
                        if (network && !Ae2Craft.refreshNetworkView(menu)) network = false; // a wireless terminal left its range
                        Ae2Craft.fill(player, request.recipe());
                        shown = showing(recipe, level);
                        if (!agrees(shown, result.getItem())) return notShown(target);
                    }
                    // the result goes into the network, then the inventory: together they must have room for all of it
                    if (!roomFor(shown) && freeFor(shown) + networkTakes(shown) < shown.getCount()) return Reason.INVENTORY_FULL;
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
                warnOnce(server, "AE2's terminal craft path threw", e);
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

        /** What the recipe makes of the 3x3 grid as it is (read through a copy), or EMPTY when it does not match. */
        private ItemStack showing(CraftingRecipe recipe, Level level) {
            final GridView view = new GridView(grid, STATION_SIDE, STATION_SIDE);
            return recipe.matches(view, level) ? recipe.assemble(view, level.registryAccess()) : ItemStack.EMPTY;
        }

        /** Whether the result slot shows what the grid makes: the same item, tags and count. */
        private static boolean agrees(ItemStack shown, ItemStack held) {
            return !shown.isEmpty() && ItemStack.isSameItemSameTags(shown, held) && shown.getCount() == held.getCount();
        }

        /** The grid does not make the recipe's result even after the fill: an empty cell it needs names what is missing. */
        private Reason notShown(Ingredient[] target) {
            for (int i = 0; i < target.length; i++) {
                if (target[i] != null && grid.get(i).getItem().isEmpty()) {
                    missing = missingId(target[i]);
                    return Reason.MISSING_INGREDIENT;
                }
            }
            return Reason.RESULT_CHANGED;
        }

        /** How much of the result the network takes (simulated), 0 when it cannot be used. */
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
                    insertInto(inventory, moving, false);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    if (!moving.isEmpty()) {
                        if (cell.getItem().isEmpty()) cell.set(moving);
                        else player.drop(moving, false);
                    }
                    throw e;
                }
                if (!moving.isEmpty()) cell.set(moving);
            }
        }

        /**
         * Puts the stack into the network as far as it takes it, and takes that off the stack. A throw turns the network off;
         * if the insert stored a part before it threw, that part is read back from the network and comes off the stack too,
         * so it is never in the network and in the grid or inventory at once.
         */
        private void intoNetwork(ItemStack stack) throws ReflectiveOperationException {
            if (!network) return;
            final int count = stack.getCount();
            long before = -1;
            try {
                before = Ae2Craft.stored(menu, stack);
                stack.shrink((int) Ae2Craft.toNetwork(menu, stack, false));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                network = false;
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
            if (!carried.isEmpty()) insertInto(inventory, carried, false);
            if (!carried.isEmpty()) player.drop(carried.copy(), false);
            menu.setCarried(ItemStack.EMPTY);
        }

        /** The chosen item ids of the request that exist. */
        private Set<Item> preferredItems() {
            final Set<Item> preferred = new HashSet<>();
            for (ResourceLocation id : request.preferred()) BuiltInRegistries.ITEM.getOptional(id).ifPresent(preferred::add);
            return preferred;
        }

        /** The result's take as vanilla does it: onCraftedBy, the move into the inventory, onQuickCraft, onTake. */
        private boolean take(Level level) {
            final ItemStack stack = resultSlot.getItem();
            final ItemStack before = stack.copy();
            beginTake(before);
            if (menu.getClass() == CraftingMenu.class) stack.getItem().onCraftedBy(stack, level, player);
            insertInto(inventory, stack, true);
            if (stack.getCount() == before.getCount()) {
                tookResult = false;
                return false;
            }
            resultSlot.onQuickCraft(stack, before);
            setResult(ItemStack.EMPTY); // a leftover that did not fit is dropped below and must not stay takeable
            resultSlot.onTake(player, stack);
            if (!stack.isEmpty()) player.drop(stack, false);
            tookResult = false;
            return true;
        }

        private void beginTake(ItemStack made) {
            takeMade = made.copy();
            takeBefore = countHeld(made);
            tookResult = true;
        }

        /** Whether the inventory and the storage gained the result of the take in progress. */
        private boolean tookLanded() {
            return !takeMade.isEmpty() && countHeld(takeMade) - takeBefore >= takeMade.getCount();
        }

        /** How many of the item (with its tags) the inventory and the storage hold. */
        private int countHeld(ItemStack like) {
            return countIn(inventory, like) + countIn(storage, like);
        }

        private static int countIn(List<Slot> slots, ItemStack like) {
            int count = 0;
            for (Slot slot : slots) {
                final ItemStack held = slot.getItem();
                if (!held.isEmpty() && ItemStack.isSameItemSameTags(held, like)) count += held.getCount();
            }
            return count;
        }

        /** Puts the grid back (what does not fit stays in the grid), then syncs the menu. */
        private Reason finish(Reason reason) {
            restoreGrid();
            menu.broadcastChanges();
            return reason;
        }

        void restoreGrid() {
            if (sophisticated) {
                // the cells go back into the inventory, then the storage; what fits nowhere stays in its cell
                final List<Slot> places = new ArrayList<>(inventory);
                places.addAll(storage);
                for (int i = 0; i < grid.size(); i++) {
                    if (!grid.get(i).getItem().isEmpty()) cellBack(i, places);
                }
                if (menu != null) menu.broadcastChanges();
                return;
            }
            boolean empty = true;
            for (Slot slot : grid) {
                if (!slot.getItem().isEmpty()) stash(slot);
                if (!slot.getItem().isEmpty()) empty = false;
            }
            // the vanilla result slot was set by hand, so it must not keep showing a result the grid no longer makes
            if (!station && resultSlot != null && !grid.isEmpty()) {
                if (empty) setResult(ItemStack.EMPTY);
                else if (menu != null) menu.slotsChanged(grid.get(0).container);
            }
            if (menu != null) menu.broadcastChanges();
        }

        /** Writes the result through the slot's container (a mod's result slot may ignore {@code Slot.set}). */
        private void setResult(ItemStack stack) {
            resultSlot.container.setItem(resultSlot.getContainerSlot(), stack);
            resultSlot.setChanged();
        }

        /** Moves a grid slot's stack into the inventory, then the storage; false when some of it did not fit. */
        private boolean stash(Slot slot) {
            final ItemStack stack = slot.getItem().copy();
            insertInto(inventory, stack, false);
            insertInto(storage, stack, false);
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
        private ResourceLocation missingId(Ingredient ingredient) {
            for (ResourceLocation id : request.preferred()) {
                final Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
                if (item != null && ingredient.test(new ItemStack(item))) return id;
            }
            for (ItemStack stack : ingredient.getItems()) {
                if (!stack.isEmpty()) return BuiltInRegistries.ITEM.getKey(stack.getItem());
            }
            return null;
        }

        /** Whether the inventory has room for the whole stack. */
        private boolean roomFor(ItemStack stack) {
            return freeFor(stack) >= stack.getCount();
        }

        /** How much of the stack the inventory has room for, counted up to the stack's size. */
        private int freeFor(ItemStack stack) {
            int free = 0;
            for (Slot slot : inventory) {
                final ItemStack held = slot.getItem();
                if (held.isEmpty()) {
                    if (slot.mayPlace(stack)) free += Math.min(slot.getMaxStackSize(stack), stack.getMaxStackSize());
                } else if (stack.isStackable() && ItemStack.isSameItemSameTags(held, stack)) {
                    free += Math.max(0, slot.getMaxStackSize(held) - held.getCount());
                }
                if (free >= stack.getCount()) return stack.getCount();
            }
            return free;
        }

        /**
         * Moves what fits of the stack into the slots: onto stacks of the same item first, then into empty slots. The
         * stack shrinks by what moved. {@code reverse} walks from the last slot, as the result's shift-click does. Slots are
         * written with set, never by changing a stack in place, since a storage slot may hand out a copy of its stack.
         */
        private static void insertInto(List<Slot> places, ItemStack stack, boolean reverse) {
            final int n = places.size();
            if (stack.isStackable()) {
                for (int k = 0; k < n && !stack.isEmpty(); k++) {
                    final Slot slot = places.get(reverse ? n - 1 - k : k);
                    final ItemStack held = slot.getItem();
                    if (held.isEmpty() || !ItemStack.isSameItemSameTags(stack, held) || !slot.mayPlace(stack)) continue;
                    final int room = slot.getMaxStackSize(held) - held.getCount();
                    if (room <= 0) continue;
                    final int moved = Math.min(room, stack.getCount());
                    final ItemStack after = held.copy();
                    after.grow(moved);
                    slot.set(after);
                    stack.shrink(moved);
                }
            }
            for (int k = 0; k < n && !stack.isEmpty(); k++) {
                final Slot slot = places.get(reverse ? n - 1 - k : k);
                if (!slot.getItem().isEmpty() || !slot.mayPlace(stack)) continue;
                slot.set(stack.split(Math.min(stack.getCount(), slot.getMaxStackSize(stack))));
            }
        }

        /**
         * Moves a cell's stack into the places, in their order. Each move reduces the cell first, then writes the place (see
         * {@link #moveFromCell}), so the cell keeps what has not moved. True when the cell is empty.
         */
        private boolean cellBack(int cell, List<Slot> places) {
            ItemStack held = grid.get(cell).getItem().copy();
            if (held.isEmpty()) return true;
            if (held.isStackable()) {
                for (Slot slot : places) {
                    if (held.isEmpty()) break;
                    final ItemStack there = slot.getItem();
                    if (there.isEmpty() || !ItemStack.isSameItemSameTags(held, there) || !slot.mayPlace(held)) continue;
                    final int room = slot.getMaxStackSize(there) - there.getCount();
                    if (room <= 0) continue;
                    final int moved = Math.min(room, held.getCount());
                    final ItemStack after = there.copy();
                    after.grow(moved);
                    held = moveFromCell(cell, held, moved, slot, after);
                }
            }
            for (Slot slot : places) {
                if (held.isEmpty()) break;
                if (!slot.getItem().isEmpty() || !slot.mayPlace(held)) continue;
                final int moved = Math.min(held.getCount(), slot.getMaxStackSize(held));
                final ItemStack part = held.copy();
                part.setCount(moved);
                held = moveFromCell(cell, held, moved, slot, part);
            }
            return held.isEmpty();
        }

        /**
         * Moves {@code moved} of the cell's stack {@code held} into the slot, as {@code placed}. The cell is reduced first; if
         * the place write throws without storing, the cell gets {@code held} back. Returns what the cell keeps.
         */
        private ItemStack moveFromCell(int cell, ItemStack held, int moved, Slot slot, ItemStack placed) {
            final ItemStack rest = held.copy();
            rest.shrink(moved);
            setCell(cell, rest);
            try {
                slot.set(placed);
            } catch (RuntimeException | LinkageError e) {
                if (!sameStack(slot.getItem(), placed)) {
                    setCell(cell, held);
                    throw e;
                }
            }
            return rest;
        }

        /**
         * Sophisticated: writes a cell without the upgrade's recipe lookup. The craft matrix's setItem stores into its item
         * handler, then looks the recipe up again (slow, and a fill writes up to nine cells per craft). This stores into the
         * same handler only, and the fill ends with one ordinary setItem for the lookup. Without the handler it is setItem.
         */
        private void quietSet(int cell, ItemStack stack) {
            if (!quietTried) {
                quietTried = true;
                try {
                    if (field(craftMatrix, "supplyInventory") instanceof Supplier<?> supplier) {
                        final Object handler = supplier.get();
                        quietSetter = handler.getClass().getMethod("setStackInSlot", int.class, ItemStack.class);
                        quietHandler = handler;
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    quietSetter = null;
                }
            }
            if (quietSetter == null) {
                craftMatrix.setItem(cell, stack);
                return;
            }
            try {
                quietSetter.invoke(quietHandler, cell, stack);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("the grid's handler refused a write", e);
            }
        }

        /** Sophisticated: marks the craft matrix's list of its items as out of date, so the lookup reads the cells as they are. */
        private void resetGridList() {
            if (quietSetter == null) return;
            for (Class<?> type = craftMatrix.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    final Field flag = type.getDeclaredField("itemsInitialized");
                    flag.setAccessible(true);
                    flag.setBoolean(craftMatrix, false);
                    return;
                } catch (NoSuchFieldException notHere) {
                    // not on this class: the superclass is looked at next
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    return;
                }
            }
        }

        /** Writes a cell. A write that throws after storing counts (the cell is read back); otherwise the error goes on. */
        private void setCell(int cell, ItemStack wanted) {
            try {
                craftMatrix.setItem(cell, wanted);
            } catch (RuntimeException | LinkageError e) {
                if (!sameStack(craftMatrix.getItem(cell), wanted)) throw e;
            }
        }

        /** Whether two stacks are the same: both empty, or the same item and tags with the same count. */
        private static boolean sameStack(ItemStack a, ItemStack b) {
            if (a.isEmpty() || b.isEmpty()) return a.isEmpty() && b.isEmpty();
            return ItemStack.isSameItemSameTags(a, b) && a.getCount() == b.getCount();
        }

        /** Puts back a stack that came out of a source slot but could not reach the grid: into that slot, else the places, else the ground. */
        private void giveBack(Slot from, ItemStack stack, List<Slot> places) {
            if (from.getItem().isEmpty() && from.mayPlace(stack)) {
                from.set(stack);
                return;
            }
            insertInto(places, stack, false);
            if (!stack.isEmpty()) player.drop(stack, false);
        }
    }
}
