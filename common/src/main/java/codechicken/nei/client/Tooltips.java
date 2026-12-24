package codechicken.nei.client;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * An item's tooltip lines, asked for the way vanilla's screens ask: with the level (music discs, potion durations and
 * mods that look up registries need it) and with the advanced lines when F3+H is on. Search text asks without the
 * advanced lines, as GTNH NEI does, so what a search finds doesn't depend on F3+H.
 */
public final class Tooltips {

    private Tooltips() {}

    /**
     * Item tooltips asked for by NEI's own threads (the JEI recipe read) run one at a time under this lock. Every mod's
     * tooltip event runs inside an item's tooltip, and some of them fill caches that only one thread may write: GregTech's
     * material lookup ({@code ChemicalHelper.getMaterialEntry}, a plain fastutil map) broke when NEI's 8 read threads
     * filled it at once, and the game hung in it afterwards (All the Mods 9, 2026-12-08).
     */
    private static final java.util.concurrent.locks.ReentrantLock OFF_THREAD = new java.util.concurrent.locks.ReentrantLock();
    private static final java.util.concurrent.atomic.AtomicLong OFF_THREAD_READS = new java.util.concurrent.atomic.AtomicLong();

    /** Runs tooltip code: right away on the game thread, else one call at a time across NEI's threads. */
    public static <T> T offThread(java.util.function.Supplier<T> read) {
        if (Minecraft.getInstance().isSameThread()) return read.get();
        OFF_THREAD.lock();
        try {
            OFF_THREAD_READS.incrementAndGet();
            return read.get();
        } finally {
            OFF_THREAD.unlock();
        }
    }

    /** How many tooltips NEI's threads read since the last call (for the read's log line). */
    public static long takeOffThreadReads() {
        return OFF_THREAD_READS.getAndSet(0);
    }

    /**
     * For the game thread's own bulk tooltip work (the item list's search text): takes the lock unless one of NEI's
     * threads is reading a tooltip right now. Call {@link #releaseBulk} after a true answer.
     */
    public static boolean tryBulk() {
        return OFF_THREAD.tryLock();
    }

    public static void releaseBulk() {
        OFF_THREAD.unlock();
    }

    /** The lines NEI shows: advanced ones included when F3+H is on. */
    public static List<Component> lines(ItemStack stack) {
        return lines(stack, advanced());
    }

    /** The lines for search text and for reading values out of a tooltip: never the advanced ones. */
    public static List<Component> plainLines(ItemStack stack) {
        return lines(stack, false);
    }

    public static boolean advanced() {
        return Minecraft.getInstance().options.advancedItemTooltips;
    }

    public static TooltipFlag flag(boolean advanced) {
        return advanced ? TooltipFlag.ADVANCED : TooltipFlag.NORMAL;
    }

    /** The level's tooltip context, or the empty one outside a world. */
    public static Item.TooltipContext context() {
        final Minecraft mc = Minecraft.getInstance();
        return mc.level != null ? Item.TooltipContext.of(mc.level) : Item.TooltipContext.EMPTY;
    }

    private static List<Component> lines(ItemStack stack, boolean advanced) {
        final List<Component> carried = CarrierRenderer.tooltip(stack); // a bee, a chemical ...: JEI's own lines
        if (carried != null) return carried;
        final Minecraft mc = Minecraft.getInstance();
        return offThread(() -> stack.getTooltipLines(context(), mc.player, flag(advanced)));
    }
}
