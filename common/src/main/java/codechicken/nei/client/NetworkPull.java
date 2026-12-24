package codechicken.nei.client;

import java.util.ArrayList;
import java.util.List;

import codechicken.nei.api.IBookmarkContainerHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Pulling bookmarked items out of a storage network's terminal (GTNH's AE2 does this for its own). The network's items are
 * not slots that can be clicked, so this asks the terminal for them over several ticks: full stacks go to the inventory at
 * once, the rest one item at a time onto the cursor and from there into the inventory.
 */
final class NetworkPull {

    /** A terminal as the pull sees it. */
    interface Network {
        /** What the network holds as the client knows it: one stack per kind, the stored amount as its count. */
        List<ItemStack> stock();

        /** Sends one full stack of exactly this kind to the inventory. */
        boolean takeStack(ItemStack kind);

        /** Puts {@code count} more of this kind on the cursor. */
        boolean takeToCursor(ItemStack kind, int count);
    }

    static final IBookmarkContainerHandler HANDLER = new IBookmarkContainerHandler() {
        @Override
        public List<ItemStack> getStorageStacks(AbstractContainerScreen<?> screen) {
            final Network network = of(screen);
            return network == null ? List.of() : network.stock();
        }

        @Override
        public void pullBookmarkItemsFromContainer(AbstractContainerScreen<?> screen, List<ItemStack> wanted) {
            start(screen, wanted, () -> {});
        }
    };

    /** Ticks without a change after which a request counts as not answered. */
    private static final int PATIENCE = 40;

    private static Job job;

    private NetworkPull() {}

    /** The storage network whose terminal this screen is, or null: AE2, Refined Storage, Tom's Simple Storage. */
    static Network of(AbstractContainerScreen<?> screen) {
        Network network = Ae2Network.of(screen.getMenu());
        if (network == null) network = RefinedNetwork.of(screen);
        return network != null ? network : TomsNetwork.of(screen.getMenu());
    }

    static boolean busy() {
        return job != null;
    }

    static boolean identical(ItemStack a, ItemStack b) {
        return ItemStack.isSameItemSameComponents(a, b);
    }

    /** @param after run once, when everything has arrived; not run when the terminal is closed first */
    static void start(AbstractContainerScreen<?> screen, List<ItemStack> wanted, Runnable after) {
        final Network network = of(screen);
        if (job != null || network == null) return;
        job = new Job(screen, network, wanted, after);
    }

    static void onTick() {
        if (job == null) return;
        final Minecraft mc = Minecraft.getInstance();
        final net.minecraft.client.gui.screens.Screen current = Screens.current();
        if (mc.player == null || mc.gameMode == null || current != job.screen || job.screen.getMenu() != job.menu
                || !job.step()) {
            job = null;
        }
    }

    private enum Phase { START, STACKS, NEXT, CURSOR, PLACED }

    private static final class Want {
        final ItemStack kind;
        int left;

        Want(ItemStack kind) {
            this.kind = kind;
            this.left = kind.getCount();
        }
    }

    private static final class Job {
        final AbstractContainerScreen<?> screen;
        final AbstractContainerMenu menu;
        final Network network;
        final Runnable after;
        final List<Want> wants = new ArrayList<>();
        Phase phase = Phase.START;
        int index;
        /** What the current request should bring the watched count to. */
        int target;
        int last;
        int quiet;
        int wait;

        Job(AbstractContainerScreen<?> screen, Network network, List<ItemStack> wanted, Runnable after) {
            this.screen = screen;
            this.menu = screen.getMenu();
            this.network = network;
            this.after = after;
            for (ItemStack stack : wanted) wants.add(new Want(stack));
        }

        /** One tick. False when the job is over. */
        boolean step() {
            switch (phase) {
                case START -> {
                    // a click that emptied the cursor before this job must reach the server first
                    if (++wait < 3) return true;
                    takeStacks();
                }
                case STACKS -> {
                    final int have = carriedByPlayer();
                    if (have >= target || stalled(have)) phase = Phase.NEXT;
                }
                case NEXT -> {
                    if (!menu.getCarried().isEmpty()) return false; // the player picked something up
                    if (!ask()) {
                        after.run();
                        return false;
                    }
                }
                case CURSOR -> {
                    final ItemStack carried = menu.getCarried();
                    final Want want = wants.get(index);
                    if (!carried.isEmpty() && !ContainerPull.same(want.kind, carried)) return false;
                    if (carried.getCount() < target && !stalled(carried.getCount())) return true;
                    final int placed = carried.isEmpty() ? 0 : place();
                    want.left -= placed;
                    if (placed == 0) index++; // nothing came, or there is no room
                    phase = Phase.PLACED;
                    wait = 0;
                }
                case PLACED -> {
                    if (++wait >= 3) phase = Phase.NEXT; // the clicks must reach the server before the next request
                }
            }
            return true;
        }

        private boolean stalled(int value) {
            if (value != last) {
                last = value;
                quiet = 0;
                return false;
            }
            return ++quiet > PATIENCE;
        }

        private void await(Phase next, int wanted) {
            phase = next;
            target = wanted;
            last = -1;
            quiet = 0;
        }

        /** How many of the wanted items the player's inventory holds. */
        private int carriedByPlayer() {
            int n = 0;
            for (int i : ContainerPull.playerSlots(menu)) {
                final ItemStack stack = menu.slots.get(i).getItem();
                for (Want want : wants) {
                    if (ContainerPull.same(want.kind, stack)) {
                        n += stack.getCount();
                        break;
                    }
                }
            }
            return n;
        }

        /** Asks for every full stack that has an empty slot to go to, all at once. */
        private void takeStacks() {
            int empty = 0;
            for (int i : ContainerPull.playerSlots(menu)) if (!menu.slots.get(i).hasItem()) empty++;
            final List<ItemStack> stock = network.stock();
            final int before = carriedByPlayer();
            int coming = 0;
            for (Want want : wants) {
                for (ItemStack have : stock) {
                    if (!ContainerPull.same(want.kind, have)) continue;
                    final int max = have.getMaxStackSize();
                    while (want.left >= max && have.getCount() >= max && empty > 0 && network.takeStack(have)) {
                        want.left -= max;
                        have.shrink(max);
                        coming += max;
                        empty--;
                    }
                }
            }
            if (coming > 0) await(Phase.STACKS, before + coming);
            else phase = Phase.NEXT;
        }

        /** Asks for the next part of a stack. False when nothing is left to ask for. */
        private boolean ask() {
            final List<ItemStack> stock = network.stock();
            while (index < wants.size()) {
                final Want want = wants.get(index);
                if (want.left > 0) {
                    for (ItemStack have : stock) {
                        if (!ContainerPull.same(want.kind, have)) continue;
                        final int n = Math.min(Math.min(want.left, have.getCount()), Math.min(have.getMaxStackSize(), room(have)));
                        if (n > 0 && network.takeToCursor(have, n)) {
                            await(Phase.CURSOR, n);
                            return true;
                        }
                    }
                }
                index++;
            }
            return false;
        }

        private int room(ItemStack stack) {
            int room = 0;
            for (int i : ContainerPull.playerSlots(menu)) {
                final Slot slot = menu.slots.get(i);
                if (!slot.mayPlace(stack)) continue;
                final ItemStack in = slot.getItem();
                if (in.isEmpty()) room += stack.getMaxStackSize();
                else if (identical(in, stack)) room += Math.max(0, in.getMaxStackSize() - in.getCount());
            }
            return room;
        }

        /** Puts the cursor's stack into the inventory, onto stacks of its kind first. Returns how many went in. */
        private int place() {
            final int before = menu.getCarried().getCount();
            for (boolean empty : new boolean[] { false, true }) {
                for (int i : ContainerPull.playerSlots(menu)) {
                    final ItemStack held = menu.getCarried();
                    if (held.isEmpty()) return before;
                    final Slot slot = menu.slots.get(i);
                    final ItemStack in = slot.getItem();
                    if (!slot.mayPlace(held)) continue;
                    if (empty ? in.isEmpty() : !in.isEmpty() && identical(in, held) && in.getCount() < in.getMaxStackSize()) {
                        FastTransfer.click(menu, i, 0);
                    }
                }
            }
            return before - menu.getCarried().getCount();
        }
    }
}
