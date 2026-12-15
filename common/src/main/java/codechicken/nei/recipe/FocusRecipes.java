package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

/**
 * Recipes a source makes only when asked about one item (JEI's recipe manager plugins: AE2's facades, NTM's crafting
 * rows). The index can't list them because they don't exist until a lookup names the item. The recipe window asks here
 * for the item it looks up and adds what it gets after the index's recipes. Results are kept per stack in a small
 * cache, which is emptied when the index is rebuilt. Client thread only. Plain Java, so nothing here loads JEI classes.
 */
public final class FocusRecipes {

    /** Finds the recipes (or uses) of a stack that the index doesn't have; null when it can't tell yet. Client thread. */
    public interface Provider {
        List<RecipeView> find(ItemStack stack, boolean uses, boolean catalysts);
    }

    private static final int CACHE_SIZE = 256;
    private static volatile Provider provider;
    private static final Map<String, List<RecipeView>> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<RecipeView>> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    private static int cachedRevision = -1;
    private static Provider cachedFor;

    private FocusRecipes() {}

    public static void set(Provider p) {
        provider = p;
    }

    /** Removes the provider if it is still this one, with what it found (views drawn by the runtime that is going). */
    public static void clear(Provider p) {
        if (provider != p) return;
        provider = null;
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    /**
     * The recipes ({@code uses} false) or uses of the stack that only a lookup of it brings up; empty without a provider,
     * off the client thread or before the index is built. With {@code catalysts} the uses also cover what the stack
     * makes as a machine.
     */
    public static List<RecipeView> find(ItemStack stack, boolean uses, boolean catalysts) {
        final Provider p = provider;
        if (p == null || stack.isEmpty() || !Minecraft.getInstance().isSameThread() || !RecipeIndex.ready()) return List.of();
        final String key = key(stack) + (uses ? catalysts ? "|uses+" : "|uses" : "|recipes");
        synchronized (CACHE) {
            final int revision = RecipeIndex.revision();
            if (revision != cachedRevision || p != cachedFor) {
                CACHE.clear();
                cachedRevision = revision;
                cachedFor = p;
            }
            final List<RecipeView> hit = CACHE.get(key);
            if (hit != null) return hit;
        }
        final List<RecipeView> found;
        try {
            final List<RecipeView> raw = p.find(stack.copyWithCount(1), uses, catalysts);
            if (raw == null) return List.of(); // not ready: asked again next time
            found = raw.stream().filter(RecipeIndex::kept).toList();
        } catch (RuntimeException | LinkageError e) {
            codechicken.nei.NotEnoughItems.LOGGER.debug("NEI focus lookup of {} failed: {}", key, e.toString());
            return List.of(); // not kept: the next lookup tries again
        }
        synchronized (CACHE) {
            if (provider == p) CACHE.put(key, found);
        }
        return found;
    }

    /** The views, then the extra ones that aren't among them. The recipe window groups them by tab in this order. */
    public static List<RecipeView> merge(List<RecipeView> views, List<RecipeView> extra) {
        if (extra.isEmpty()) return views;
        final List<RecipeView> out = new ArrayList<>(views);
        final Set<RecipeView> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        seen.addAll(views);
        for (RecipeView v : extra) if (seen.add(v)) out.add(v);
        return out;
    }

    /** The item and its components: a facade of stone and one of oak are different lookups. */
    private static String key(ItemStack stack) {
        return codechicken.nei.item.FluidDisplay.idOf(stack.getItem())
                + (stack.getComponentsPatch().isEmpty() ? "" : String.valueOf(stack.getComponentsPatch()));
    }
}
