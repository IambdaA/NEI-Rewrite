package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Extra recipe providers next to the synced vanilla recipes: the JEI bridge today, a NEI-native mod API later. A source
 * returns finished {@link RecipeView}s; {@link RecipeIndex} calls it when it (re)builds, on the client thread.
 * Plain Java on purpose, so nothing here loads JEI classes.
 */
public final class RecipeSources {

    private static final Map<String, Supplier<List<RecipeView>>> SOURCES = new ConcurrentHashMap<>();
    /** Ids of sources that cover every modded machine (JEI): only they make result-only vanilla displays redundant. */
    private static final java.util.Set<String> COMPLETE = ConcurrentHashMap.newKeySet();
    /** Sources that said they are coming ({@link #expect}) and have not been set yet, with the time they said it. */
    private static final Map<String, Long> EXPECTED = new ConcurrentHashMap<>();
    /** How long the index waits for an expected source before it is built without it. */
    private static final long EXPECT_MS = 5 * 60_000;
    /** Sources to set on the next client tick ({@link #setNextTick}). */
    private static final Map<String, Runnable> NEXT_TICK = new ConcurrentHashMap<>();

    private RecipeSources() {}

    private static final String PRELIMINARY = "nei-cache";

    /**
     * The recipe cache's views stand in for the JEI source until it arrives (see {@link RecipeCache}): the index is built
     * from them at once, and when the live source is set it replaces them and the index is rebuilt (the old index keeps
     * answering until the new one is ready).
     */
    public static void setPreliminary(List<RecipeView> views) {
        if (SOURCES.size() > 0 && SOURCES.keySet().stream().anyMatch(k -> !k.equals(PRELIMINARY))) return; // the live source came first
        SOURCES.put(PRELIMINARY, () -> views);
        COMPLETE.add(PRELIMINARY);
        RecipeIndex.invalidate();
    }

    /** Adds or replaces a source and makes the index rebuild. */
    public static void set(String id, Supplier<List<RecipeView>> source) {
        set(id, source, false);
    }

    /**
     * @param complete the source has the full recipes of all modded machines, so vanilla displays that only know their
     *                 result are dropped (a mod's own source covers just that mod and must not hide other mods' entries)
     */
    public static void set(String id, Supplier<List<RecipeView>> source, boolean complete) {
        EXPECTED.remove(id);
        final boolean hadPreliminary = !id.equals(PRELIMINARY) && SOURCES.remove(PRELIMINARY) != null;
        if (hadPreliminary) COMPLETE.remove(PRELIMINARY);
        SOURCES.put(id, source);
        if (complete) COMPLETE.add(id);
        else COMPLETE.remove(id);
        if (hadPreliminary) RecipeIndex.invalidateKeeping();
        else RecipeIndex.invalidate();
    }

    public static void remove(String id) {
        NEXT_TICK.remove(id);
        EXPECTED.remove(id);
        COMPLETE.remove(id);
        if (SOURCES.remove(id) != null) RecipeIndex.invalidate();
    }

    /**
     * Says a source is on its way: JEI has started and loads its recipes in the background. The recipe index is not
     * built until the source is set or removed, or 5 minutes pass, so it is built once with everything in it.
     */
    public static void expect(String id) {
        LOADS.incrementAndGet();
        EXPECTED.put(id, System.currentTimeMillis());
    }

    private static final java.util.concurrent.atomic.AtomicInteger LOADS = new java.util.concurrent.atomic.AtomicInteger();

    /** Goes up each time a source starts loading ({@link #expect}). */
    static int loads() {
        return LOADS.get();
    }

    /** True while a source that said it is coming has not arrived (for at most 5 minutes). */
    public static boolean waiting() {
        if (EXPECTED.isEmpty() || SOURCES.containsKey(PRELIMINARY)) return false;
        final long now = System.currentTimeMillis();
        EXPECTED.values().removeIf(since -> now - since > EXPECT_MS);
        return !EXPECTED.isEmpty();
    }

    /**
     * {@link #set(String, Supplier, boolean)} on the next client tick. JEI makes its runtime reachable to mods only after
     * every plugin's onRuntimeAvailable has run, and a JEI category read before that throws ("Jei Runtime has not been
     * created yet", UtilitiX's gilding).
     */
    public static void setNextTick(String id, Supplier<List<RecipeView>> source, boolean complete) {
        NEXT_TICK.put(id, () -> set(id, source, complete));
    }

    /** Sets the sources waiting for this tick; called by {@link RecipeIndex#prewarm()} on the client thread. */
    static void applyNextTick() {
        if (NEXT_TICK.isEmpty()) return;
        for (String id : List.copyOf(NEXT_TICK.keySet())) {
            final Runnable set = NEXT_TICK.remove(id);
            if (set != null) set.run();
        }
    }

    /** Makes the index rebuild (the stations of a recipe type changed). */
    public static void invalidate() {
        RecipeIndex.invalidate();
    }

    public static boolean any() {
        return !SOURCES.isEmpty();
    }

    static boolean anyComplete() {
        return !COMPLETE.isEmpty();
    }

    /** The game recipe ids NEI made its own views of, set by the index build before it asks the sources. */
    private static volatile java.util.Set<?> ownIds = java.util.Set.of();
    /** A source's view of a type NEI draws itself -> its game recipe id, or another non-null object without one. */
    private static volatile java.util.function.Function<RecipeView, Object> gameIds = v -> null;

    /** Index thread: the ids of the game recipes NEI drew itself in this build. */
    static void setOwnIds(java.util.Set<?> ids) {
        ownIds = ids;
    }

    /** True if NEI drew the game recipe with this id itself: a source can leave that recipe out. */
    public static boolean ownHas(Object gameRecipeId) {
        return gameRecipeId != null && ownIds.contains(gameRecipeId);
    }

    /**
     * Lets a source mark its views of the recipe types NEI draws itself (JEI's crafting, furnace ... recipes): the
     * function gives the game recipe's id, or another non-null object for a recipe without one, and null for any other
     * view. The index skips such a view where NEI has its own view of that id, and doesn't list it as a station's use.
     */
    public static void setGameIds(java.util.function.Function<RecipeView, Object> ids) {
        gameIds = ids;
    }

    static Object gameIdOf(RecipeView view) {
        return gameIds.apply(view);
    }

    /** A source's views whose tab goes after every other tab (JEI's tag pages). */
    private static volatile java.util.function.Predicate<RecipeView> lastTabs = v -> false;

    public static void setLastTabs(java.util.function.Predicate<RecipeView> last) {
        lastTabs = last;
    }

    /** Gives the JEI category id behind a tab's title, or null when the title is none of JEI's. */
    private static volatile java.util.function.Function<String, String> typeIds = title -> null;

    public static void setTypeIds(java.util.function.Function<String, String> ids) {
        typeIds = ids;
    }

    public static String typeIdOf(String title) {
        return typeIds.apply(title);
    }

    /** True if the recipe window puts this view's tab after all the others. */
    public static boolean lastTab(RecipeView view) {
        return lastTabs.test(view);
    }

    static List<RecipeView> all() {
        final List<RecipeView> out = new ArrayList<>();
        for (Supplier<List<RecipeView>> s : SOURCES.values()) {
            try {
                out.addAll(s.get());
            } catch (RuntimeException | LinkageError e) {
                codechicken.nei.NotEnoughItems.LOGGER.warn("A recipe source failed: {}", e.toString());
            }
        }
        return out;
    }
}
