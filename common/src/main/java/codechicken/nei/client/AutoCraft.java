package codechicken.nei.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import codechicken.nei.Lang;
import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.bookmark.AutoCraftPlan;
import codechicken.nei.bookmark.AutoCraftPlan.Step;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGrid.RecipeItem;
import codechicken.nei.net.CraftPackets;
import codechicken.nei.net.CraftPackets.CraftRequest;
import codechicken.nei.net.CraftPackets.CraftResult;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * As in NEI: autocrafting. With a crafting grid open (crafting table or the inventory), Shift + the craft key over a
 * bookmarked recipe, a crafting chain group or a recipe of the recipe window crafts the recipes of the chain, bottom up
 * ({@link AutoCraftPlan}): fill the grid, wait for the result, Shift + click it, wait for the items to arrive.
 *
 * Runs on the client tick, because the server tells the client what the grid makes: each step waits for it. NEI does the
 * same on a worker thread. It stops when the screen changes or something is missing, and says why in chat.
 */
final class AutoCraft {

    private enum Phase {
        FILL, WAIT_RESULT, WAIT_ITEMS,
        /** A network's crafting terminal: craft one onto the cursor, wait for it, put the cursor stack into the inventory. */
        TERMINAL_CRAFT, TERMINAL_WAIT, TERMINAL_STOW,
        /** The request for server-side crafting is sent: wait for the answer. */
        SERVER
    }

    /** The output slots of AE2's crafting terminal and of Refined Storage's crafting grid (by name: both are optional). */
    private static final List<String> TERMINAL_OUTPUTS = List.of("appeng.menu.slot.CraftingTermSlot",
            "com.refinedmods.refinedstorage.container.slot.grid.ResultCraftingGridSlot",
            "com.refinedmods.refinedstorage.common.grid.CraftingGridResultSlot");

    /** The server crafts a whole request in one tick; this is only for a slow or stuck one. */
    private static final int SERVER_TIMEOUT = 200;
    private static final int RESULT_TIMEOUT = 40; // ticks
    private static final int ITEMS_TIMEOUT = 40;
    /** A big ME network on a busy server can take seconds to answer a craft. */
    private static final int TERMINAL_TIMEOUT = 200;

    private static Deque<Step> queue = new ArrayDeque<>();
    private static AbstractContainerScreen<?> screen;
    private static Step step;
    private static RecipeView view;
    private static String resultName;
    private static long left;
    private static int sets;
    private static Phase phase;
    private static int ticks;
    private static int stable;
    private static long itemsBefore;
    private static long itemsTarget;
    private static boolean crafted;
    /** The open screen is a network's crafting terminal: ingredients come from the network, through the mod's own handlers. */
    private static boolean terminal;
    private static int carriedBefore;
    /** Terminal: crafts asked for by the last batch of clicks, the cursor count they make, the last count seen, ticks unchanged. */
    private static int terminalBatch, terminalExpected, terminalSeen, terminalStill;
    /** Why the terminal step stops, said once the cursor stack is put away. */
    private static String terminalFail;

    /** Server-side crafting: the id of the request in flight, ticks to wait before the next one, busy answers, and "use clicks". */
    private static int serverId, serverDelay, serverBusy;
    private static boolean serverOff;
    private static int serverTimes;
    /** GTNH's speed ramp, or null when this player is let through (single player, operators). */
    private static CraftRamp ramp;

    private AutoCraft() {}

    /** The ramp is skipped in single player and for operators (GTNH: the {@code autocraft-instant} permission). */
    private static boolean instant() {
        return Minecraft.getInstance().getSingleplayerServer() != null || Perms.canUseCommands();
    }

    /** How many crafts the next batch may hold: {@code cap} without a ramp, 0 while the ramp has earned none yet. */
    private static int allowed(int cap) {
        return ramp == null ? cap : Math.min(cap, ramp.available(System.nanoTime()));
    }

    private static void spend(int crafts) {
        if (ramp != null) ramp.spend(crafts);
    }

    static boolean enabled() {
        return NEIConfig.AUTOCRAFT.getAsBoolean();
    }

    static boolean running() {
        return screen != null;
    }

    private static void say(String text) {
        final var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Component.literal(text));
    }

    /** One recipe of the recipe window as the items a bookmark would store (NEI: {@code RecipeChainMath.of(recipe, 1)}). */
    static List<BookmarkGrid.Item> itemsOf(RecipeView view) {
        final String key = RecipeBookmarks.key(view);
        final List<BookmarkGrid.Item> items = new ArrayList<>();
        for (RecipeItem r : RecipeBookmarks.results(view, null)) {
            final BookmarkGrid.Item item = new BookmarkGrid.Item(r.id(), r.chanced() ? 0 : r.count(), 0);
            item.chanced = r.chanced();
            item.type = 1;
            item.recipeId = key;
            item.factor = r.count();
            items.add(item);
        }
        for (RecipeItem r : RecipeBookmarks.ingredients(view, Map.of())) {
            final BookmarkGrid.Item item = new BookmarkGrid.Item(r.id(), r.count(), 0);
            item.type = 2;
            item.recipeId = key;
            item.factor = r.count();
            item.catalyst = r.catalyst();
            item.options = r.options();
            items.add(item);
        }
        return items;
    }

    /** The items of a plain (not chained) bookmarked recipe: what the player set is already in the amounts. */
    static List<BookmarkGrid.Item> itemsOf(BookmarkGrid grid, BookmarkGrid.Item slot) {
        final List<BookmarkGrid.Item> items = new ArrayList<>();
        for (BookmarkGrid.Item i : grid.items) if (i.inRecipe(slot.recipeId, slot.groupId)) items.add(i);
        return items;
    }

    /** The server only takes clicks for the menu it has open; the inventory opened over a mod's live screen shows another one. */
    private static boolean served(AbstractContainerScreen<?> s) {
        final var player = Minecraft.getInstance().player;
        return player != null && player.containerMenu == s.getMenu();
    }

    /** Whether autocrafting can work in this screen: it has a crafting grid NEI or the server can fill, and the server has it open. */
    private static boolean crafts(net.minecraft.client.gui.screens.Screen open) {
        return open instanceof AbstractContainerScreen<?> s && served(s) && (RecipeTransfer.canCraft(s) || terminalOutput(s.getMenu()) != null
                || codechicken.nei.net.CraftServer.isModdedCrafting(s.getMenu()));
    }

    /**
     * @param missingOnly NEI's Shift + Ctrl: only make what the inventory lacks of the wanted items
     * @param focus       only this recipe and what it needs, or null for everything in {@code items}
     * @return true if the key was used (even if it only said why nothing happens)
     */
    static boolean start(List<BookmarkGrid.Item> items, boolean missingOnly, String focus) {
        if (!enabled()) return false;
        if (NetworkPull.busy()) return true; // a pull from a storage network has the cursor
        if (!(ApiHooks.firstLive(AutoCraft::crafts) instanceof AbstractContainerScreen<?> s)) {
            say(Lang.get("nei.autocraft.needs_grid"));
            return true;
        }

        final List<Step> plan = AutoCraftPlan.plan(items, inventory(s.getMenu()), missingOnly, focus);
        if (plan.isEmpty()) {
            say(Lang.get("nei.autocraft.nothing"));
            return true;
        }

        stop(); // NEI: pressing it again restarts
        queue = new ArrayDeque<>(plan);
        screen = s;
        terminal = !RecipeTransfer.canCraft(s);
        terminalFail = null;
        crafted = false;
        serverOff = false;
        serverDelay = 0;
        serverBusy = 0;
        ramp = instant() ? null : new CraftRamp();
        return true;
    }

    private static void stop() {
        screen = null;
        ramp = null;
        step = null;
        view = null;
        ServerCraft.clear();
        queue = new ArrayDeque<>();
    }

    private static void fail(String reason) {
        say(Lang.get("nei.autocraft.stopped", reason));
        stop();
    }

    private static void finish() {
        final boolean any = crafted;
        stop();
        if (any) Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F, 0.25F));
    }

    private static String id(ItemStack stack) {
        return codechicken.nei.item.FluidDisplay.idOf(stack);
    }

    /** What the player carries (main inventory and hotbar) by item id; the grid and the result do not count. */
    private static Map<String, Long> inventory(AbstractContainerMenu menu) {
        final var player = Minecraft.getInstance().player;
        final Map<String, Long> counts = new HashMap<>();
        for (Slot s : menu.slots) {
            if (s.container == player.getInventory() && s.getContainerSlot() < 36 && !s.getItem().isEmpty()) {
                counts.merge(id(s.getItem()), (long) s.getItem().getCount(), Long::sum);
            }
        }
        return counts;
    }

    /** True if the stack is one of the results of the recipe being crafted. */
    private static boolean isResult(ItemStack stack) {
        for (SlotView slot : view.slots()) {
            if (!slot.output()) continue;
            for (ItemStack option : slot.options()) if (stack.is(option.getItem())) return true;
        }
        return false;
    }

    private static SlotView firstResult() {
        for (SlotView slot : view.slots()) if (slot.output() && !slot.options().isEmpty()) return slot;
        return null;
    }

    /** "missing Stick" or "missing Stick and 2 more": the ingredients that ran out, by their first option's name. */
    private static String missingText(java.util.Set<Integer> missing) {
        final java.util.List<String> names = new java.util.ArrayList<>();
        for (int i : new java.util.TreeSet<>(missing)) {
            if (i < 0 || i >= view.slots().size() || view.slots().get(i).options().isEmpty()) continue;
            final String name = view.slots().get(i).options().get(0).getHoverName().getString();
            if (!names.contains(name)) names.add(name);
        }
        if (names.isEmpty()) return Lang.get("nei.autocraft.missing_ingredients");
        return names.size() > 1 ? Lang.get("nei.autocraft.missing_more", names.get(0), names.size() - 1)
                : Lang.get("nei.autocraft.missing_one", names.get(0));
    }

    /** The crafting terminal's output slot in this menu (AE2, Refined Storage), or null. */
    private static Slot terminalOutput(AbstractContainerMenu menu) {
        for (Slot s : menu.slots) {
            for (Class<?> c = s.getClass(); c != null && c != Slot.class; c = c.getSuperclass()) {
                if (TERMINAL_OUTPUTS.contains(c.getName())) return s;
            }
        }
        return null;
    }

    /**
     * One craft in a network's crafting terminal: a plain click on its output, given to the screen, so AE2 sends its own
     * "craft one onto the cursor" action (Refined Storage takes it as an ordinary click) and refills the grid from the
     * network. AE2 reads Shift from the keyboard (Shift crafts a
     * whole stack), so this waits while Shift is held.
     */
    private static void terminalCraft(AbstractContainerMenu menu) {
        final Slot out = terminalOutput(menu);
        if (out == null || out.getItem().isEmpty() || !isResult(out.getItem())) {
            // the grid is used up (the terminal refills it from the network only): put away what was made, then fill it again;
            // when nothing can fill it, the wait for a result says what is missing
            phase = menu.getCarried().isEmpty() ? Phase.FILL : Phase.TERMINAL_STOW;
            ticks = 0;
            return;
        }
        if (HotkeyHelp.isShiftDown()) {
            if (++ticks > 200) fail(Lang.get("nei.autocraft.release_shift", resultName));
            return;
        }
        final ItemStack carried = menu.getCarried();
        final ItemStack made = out.getItem();
        if (!carried.isEmpty() && (!ItemStack.isSameItemSameComponents(carried, made)
                || carried.getCount() + made.getCount() > carried.getMaxStackSize())) {
            phase = Phase.TERMINAL_STOW;
            ticks = 0;
            return;
        }
        carriedBefore = carried.getCount();
        // as many crafts as the cursor holds, sent at once (the server does them in order and refills the grid between
        // them), so a stack takes a few ticks instead of a round trip per craft
        final int per = Math.max(1, made.getCount());
        final int room = (carried.isEmpty() ? made.getMaxStackSize() : carried.getMaxStackSize() - carried.getCount()) / per;
        terminalBatch = (int) Math.max(1, Math.min(left, room));
        if (ramp != null) {
            terminalBatch = Math.min(terminalBatch, allowed(terminalBatch));
            if (terminalBatch == 0) return; // the ramp has not earned a craft yet: look again next tick
            spend(terminalBatch);
        }
        terminalExpected = carriedBefore + terminalBatch * per;
        terminalSeen = carriedBefore;
        terminalStill = 0;
        // a left click on the output, given to the screen itself (AE2's screen turns it into its own craft action)
        final var click = new net.minecraft.client.input.MouseButtonEvent(screen.leftPos + out.x + 8, screen.topPos + out.y + 8,
                new net.minecraft.client.input.MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0));
        for (int i = 0; i < terminalBatch; i++) {
            screen.mouseClicked(click, false);
            screen.mouseReleased(click);
        }
        phase = Phase.TERMINAL_WAIT;
        ticks = 0;
    }

    /** Puts the cursor stack into the inventory (a stack of the same item with room first, then an empty slot). */
    private static void terminalStow(AbstractContainerMenu menu, Minecraft mc) {
        final ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            if (terminalFail != null) {
                final String why = terminalFail;
                terminalFail = null;
                fail(why);
                return;
            }
            if (left > 0) phase = Phase.TERMINAL_CRAFT;
            else step = null;
            ticks = 0;
            return;
        }
        if (ticks++ % 2 != 0) return; // one click, then a tick for the server
        if (ticks > ITEMS_TIMEOUT) {
            fail(Lang.get("nei.autocraft.cannot_stow", resultName));
            return;
        }
        Slot target = null;
        for (Slot s : menu.slots) {
            if (s.container != mc.player.getInventory() || s.getContainerSlot() >= 36) continue;
            final ItemStack have = s.getItem();
            if (!have.isEmpty() && ItemStack.isSameItemSameComponents(have, carried) && have.getCount() < have.getMaxStackSize()) {
                target = s;
                break;
            }
            if (have.isEmpty() && target == null) target = s;
        }
        if (target == null) {
            fail(Lang.get("nei.autocraft.inventory_full", resultName));
            return;
        }
        mc.gameMode.handleContainerInput(menu.containerId, target.index, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, mc.player);
    }

    /**
     * Asks the server to craft the step at the open crafting table or inventory grid, when the server has the channel and the
     * recipe is one of the game's crafting recipes. False means the clicks do it.
     */
    /** The server can craft this step: it has the channel and the step's recipe is one of the game's crafting recipes. */
    private static boolean serverCan() {
        return !serverOff && NotEnoughItems.platform().serverHas(CraftRequest.TYPE)
                && codechicken.nei.recipe.RecipeIndex.craftingRecipeId(view) != null;
    }

    private static boolean trySendToServer(AbstractContainerMenu menu) {
        if (serverOff || !NotEnoughItems.platform().serverHas(CraftRequest.TYPE)) return false;
        final var recipe = codechicken.nei.recipe.RecipeIndex.craftingRecipeId(view);
        if (recipe == null) return false;
        serverId++;
        serverTimes = allowed((int) Math.min(left, CraftPackets.MAX_TIMES));
        if (serverTimes == 0) return true; // the ramp has not earned a craft yet: wait in FILL
        spend(serverTimes);
        ServerCraft.clear();
        ServerCraft.sent++;
        NotEnoughItems.platform().sendToServer(new CraftRequest(serverId, menu.containerId, recipe, serverTimes, List.of()));
        phase = Phase.SERVER;
        ticks = 0;
        return true;
    }

    /** The server's answer: what it made, then the next craft, the next step, or why it stopped. */
    private static void serverWait() {
        final CraftResult r = ServerCraft.take(serverId);
        if (r == null) {
            if (++ticks > SERVER_TIMEOUT) fail(Lang.get("nei.autocraft.server_silent", resultName));
            return;
        }
        if (r.crafted() > 0) {
            crafted = true;
            left -= r.crafted();
        }
        switch (r.reason()) {
        case DONE -> {
            serverBusy = 0;
            if (left <= 0) step = null;
            else if (r.crafted() > 0) phase = Phase.FILL; // the server's time limit ended the request early: ask for the rest
            else {
                serverOff = true; // nothing made and no reason: the clicks go on
                phase = Phase.FILL;
            }
        }
        case MISSING_INGREDIENT -> fail(Lang.get("nei.autocraft.missing_for", serverMissing(r.missing()), resultName));
        case INVENTORY_FULL -> fail(Lang.get("nei.autocraft.cannot_take", resultName));
        case BAD_RECIPE, RESULT_CHANGED -> fail(Lang.get("nei.autocraft.grid_mismatch", resultName));
        case BUSY -> {
            // too many requests: try again shortly, then use clicks
            if (++serverBusy > 20) serverOff = true;
            serverDelay = 5;
            phase = Phase.FILL;
        }
        case UNSUPPORTED_MENU, ERROR -> {
            // the clicks go on from here; the server put the grid back and its sync is on its way
            serverOff = true;
            serverDelay = 3;
            phase = Phase.FILL;
        }
        }
    }

    private static String serverMissing(net.minecraft.resources.Identifier id) {
        if (id == null) return Lang.get("nei.autocraft.missing_ingredients");
        final var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id);
        return Lang.get("nei.autocraft.missing_one", item.map(i -> new ItemStack(i).getHoverName().getString()).orElse(id.toString()));
    }

    private static boolean next() {
        step = queue.poll();
        if (step == null) {
            finish();
            return false;
        }
        view = RecipeBookmarks.resolve(step.resultId(), step.recipeId());
        final SlotView result = view == null ? null : firstResult();
        if (result == null) {
            fail(Lang.get("nei.autocraft.recipe_gone"));
            return false;
        }
        resultName = result.options().get(0).getHoverName().getString();
        if (ramp != null) ramp.recipe(step.recipeId());
        if (terminal ? codechicken.nei.recipe.CraftingBridge.state(screen.getMenu(), view) == RecipeView.Drawn.Transfer.NONE && !serverCan()
                : !RecipeTransfer.canTransfer(screen, view)) {
            fail(Lang.get("nei.autocraft.no_fit", resultName));
            return false;
        }
        left = step.runs();
        phase = Phase.FILL;
        return true;
    }
    public static void onTick() {
        if (screen == null) return;
        final Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !ApiHooks.live(screen)) { // NEI: any other screen stops it
            stop();
            return;
        }
        if (!served(screen)) {
            say(Lang.get("nei.autocraft.needs_grid"));
            stop();
            return;
        }

        try {
            if (step == null && !next()) return;
            final AbstractContainerMenu menu = screen.getMenu();

            switch (phase) {
            case FILL -> {
                if (!menu.getCarried().isEmpty()) {
                    fail(Lang.get("nei.autocraft.cursor_first"));
                    return;
                }
                if (serverDelay > 0) {
                    serverDelay--;
                    return;
                }
                if (trySendToServer(menu)) return;
                if (terminal) {
                    // the mod's own recipe transfer fills the terminal's grid from the network and the inventory
                    final String error = codechicken.nei.recipe.CraftingBridge.transfer(menu, mc.player, view, false);
                    if (error != null) {
                        fail(error);
                        return;
                    }
                    PolymorphBridge.filled(screen, view);
                    phase = Phase.WAIT_RESULT;
                    ticks = 0;
                    stable = 0;
                    return;
                }
                final int batch = allowed((int) Math.min(left, 64));
                if (batch == 0) return; // the ramp has not earned a craft yet
                final RecipeTransfer.Result r = RecipeTransfer.transfer(screen, view, batch);
                if (r.error() != null) {
                    fail(r.error());
                } else if (!r.missing().isEmpty() || r.sets() == 0) {
                    RecipeTransfer.clearGrid(screen);
                    fail(Lang.get("nei.autocraft.missing_for", missingText(r.missing()), resultName));
                } else {
                    sets = r.sets();
                    spend(sets);
                    phase = Phase.WAIT_RESULT;
                    ticks = 0;
                    stable = 0;
                }
            }
            case WAIT_RESULT -> {
                // the server computes what the grid makes; a half filled grid can show another recipe for a moment
                final Slot outSlot = terminal ? terminalOutput(menu) : RecipeTransfer.resultSlot(screen);
                final ItemStack out = outSlot == null ? ItemStack.EMPTY : outSlot.getItem();
                if (!out.isEmpty() && isResult(out)) {
                    if (++stable >= 2 && terminal) {
                        phase = Phase.TERMINAL_CRAFT;
                        ticks = 0;
                    } else if (stable >= 2) {
                        final var made = firstResult().options().get(0);
                        itemsBefore = inventory(menu).getOrDefault(id(made), 0L);
                        itemsTarget = itemsBefore + (long) sets * Math.max(1, made.getCount());
                        RecipeTransfer.takeResult(screen);
                        phase = Phase.WAIT_ITEMS;
                        ticks = 0;
                    }
                } else {
                    stable = 0;
                    if (++ticks > RESULT_TIMEOUT) {
                        RecipeTransfer.clearGrid(screen);
                        fail(terminal ? Lang.get("nei.autocraft.me_lacks", resultName)
                                : Lang.get("nei.autocraft.grid_mismatch", resultName));
                    }
                }
            }
            case WAIT_ITEMS -> {
                // the client guesses one craft of the Shift + click; the server's answer brings the real amount
                final String made = id(firstResult().options().get(0));
                if (inventory(menu).getOrDefault(made, 0L) >= itemsTarget) {
                    crafted = true;
                    left -= sets;
                    RecipeTransfer.clearGrid(screen);
                    if (left > 0) {
                        phase = Phase.FILL;
                    } else {
                        step = null;
                    }
                } else if (++ticks > ITEMS_TIMEOUT) {
                    RecipeTransfer.clearGrid(screen);
                    fail(Lang.get("nei.autocraft.cannot_take", resultName));
                }
            }
            case TERMINAL_CRAFT -> terminalCraft(menu);
            case TERMINAL_WAIT -> {
                final int now = menu.getCarried().getCount();
                if (now != terminalSeen) {
                    terminalSeen = now;
                    terminalStill = 0;
                } else {
                    terminalStill++;
                }
                // all of the batch made, or some of it and nothing more for a while (the grid ran out: it is filled again)
                if (now >= terminalExpected || now > carriedBefore && terminalStill >= 6) {
                    final ItemStack made = firstResult().options().get(0);
                    final int done = Math.min(terminalBatch, (now - carriedBefore) / Math.max(1, made.getCount()));
                    crafted = true;
                    left -= Math.max(1, done);
                    phase = left > 0 ? Phase.TERMINAL_CRAFT : Phase.TERMINAL_STOW;
                    ticks = 0;
                } else if (++ticks > TERMINAL_TIMEOUT) {
                    // put away what was made before saying so
                    terminalFail = Lang.get("nei.autocraft.terminal_failed", resultName);
                    left = 0;
                    phase = Phase.TERMINAL_STOW;
                    ticks = 0;
                }
            }
            case TERMINAL_STOW -> terminalStow(menu, mc);
            case SERVER -> serverWait();
            }
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.warn("Autocrafting failed: {}", e.toString());
            fail(String.valueOf(e.getMessage()));
        }
    }
}
