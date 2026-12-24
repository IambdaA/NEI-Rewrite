package codechicken.nei;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import codechicken.nei.api.API;
import codechicken.nei.api.ItemFilter;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.item.SortOrder;
import codechicken.nei.search.SearchIndex;
import codechicken.nei.search.SearchParser;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackLinkedSet;
import net.minecraft.world.item.Items;

/**
 * Client side list of every item, plus the currently filtered view.
 *
 * Like the original, list fields are replaced atomically and their contents are never modified, so the render thread
 * can read them while a worker thread is searching.
 */
public final class ItemList {

    private static volatile List<ItemEntry> all = List.of();
    private static volatile List<ItemEntry> filtered = List.of();
    private static volatile boolean loaded;
    private static volatile java.util.Map<String, ItemEntry> byId = java.util.Map.of();
    /** The loaded entries in their natural order, before JEI's other ingredients are added and before sorting. */
    private static List<ItemEntry> base = List.of();
    private static boolean hadCarriers;

    private static volatile String lastText = "";
    private static volatile SearchIndex searchIndex = new SearchIndex(List.of());
    private static final AtomicInteger GENERATION = new AtomicInteger();
    private static final SearchParser PARSER = new SearchParser();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "NEI-search");
        t.setDaemon(true);
        return t;
    });

    private ItemList() {}

    public static boolean isLoaded() {
        return loaded;
    }

    public static List<ItemEntry> getFiltered() {
        return filtered;
    }

    /** The entry for a registry id such as {@code minecraft:iron_ingot}, or null if unknown. */
    /** The full list, before searching and hiding. */
    public static List<ItemEntry> all() {
        return all;
    }

    /** Entries made for subtyped ids that the item list does not hold (every fluid of an NTM fluid icon). */
    private static final java.util.Map<String, ItemEntry> SUBTYPED = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether the item list itself holds this id (not counting entries made on demand for subtyped ids). */
    public static boolean listed(String registryId) {
        return registryId != null && byId.containsKey(registryId);
    }

    public static ItemEntry find(String registryId) {
        final ItemEntry e = byId.get(registryId);
        if (e != null || registryId == null || registryId.indexOf(codechicken.nei.item.FluidDisplay.MARK) < 0) return e;
        final ItemEntry made = SUBTYPED.get(registryId);
        if (made != null) return made;
        final ItemStack stack = codechicken.nei.item.FluidDisplay.stackOf(registryId);
        if (stack.isEmpty()) return null;
        final ItemEntry entry = new ItemEntry(stack);
        SUBTYPED.put(registryId, entry);
        return entry;
    }

    /** Forgets the entries made on demand for subtyped ids (their names may have been made before JEI was ready). */
    public static void forgetSubtyped() {
        SUBTYPED.clear();
    }

    public static int totalCount() {
        return all.size();
    }

    /**
     * Rebuilds the full list from the item registry, all of it before it returns (what {@link #preload} already did of a
     * first load is kept). Must run on the client thread (display names need the language manager).
     *
     * Variants (enchanted books, potions, ...) come from the creative search tab; items it does not list fall back to
     * their default stack.
     */
    public static void load() {
        final Loading l = loading != null ? loading : new Loading();
        loading = null;
        l.run(0);
    }

    /** The first load, begun by {@link #preload} and not finished yet. Client thread only. */
    private static Loading loading;
    private static int ticksInWorld;
    /** How long {@link #preload} works in one tick. */
    private static final long PRELOAD_NANOS = 5_000_000L;
    /** How long a tick works on the list once a screen is open and waiting for it; the screen shows a loading bar meanwhile. */
    private static final long HURRY_NANOS = 30_000_000L;
    private static boolean hurried;
    private static final boolean PRELOAD = !"false".equals(System.getProperty("nei.itemListPreload"));

    /**
     * Client thread, every tick: once the player is in a world, makes the list a few milliseconds at a time, so the first
     * inventory the player opens does not stand still for it (seconds in a pack with 200,000 items). A screen that needs
     * the list earlier finishes the rest at once ({@link #load}).
     */
    public static void preload() {
        if (loaded || !PRELOAD || preloadFailed || pausedForTest) return;
        final Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            loading = null;
            ticksInWorld = 0;
            hurried = false;
            return;
        }
        // The first two seconds in the world have enough to do, unless the player asked for the list before the world opens.
        final boolean now = NEIConfig.LOAD_LIST_BEFORE_WORLD.getAsBoolean();
        if (++ticksInWorld < 40 && !now && !hurried) return;
        if (loading == null) loading = new Loading();
        try {
            if (loading.run(now ? 0 : hurried ? HURRY_NANOS : PRELOAD_NANOS)) loading = null;
        } catch (RuntimeException | LinkageError e) {
            // a mod's item or creative tab threw: no more early loading; the first inventory loads the list as it always did
            NotEnoughItems.LOGGER.warn("NEI could not make its item list ahead of the first inventory", e);
            loading = null;
            preloadFailed = true;
        }
    }

    private static boolean preloadFailed;

    /**
     * A screen that shows the item panel is open and the list is not made yet. The list goes on in parts (the screen
     * shows a loading bar and the game keeps running); only where it cannot be made in parts is it made at once.
     */
    public static void hurry() {
        if (loaded) return;
        if (!PRELOAD || preloadFailed) load();
        else hurried = true;
    }

    private static boolean pausedForTest;

    /** For the smoke tests: stops the first load where it is, so a shot can show the loading bar. */
    public static void pauseForTest(boolean paused) {
        pausedForTest = paused;
    }

    /** For the smoke tests: the list counts as not made again and the first load starts over, as after joining a world. */
    public static void restartFirstLoad() {
        loaded = false;
        all = List.of();
        filtered = List.of();
        loading = null;
        ticksInWorld = 0;
    }

    /** True from the moment the player is in a world until the list is published: the item panel shows a loading bar. */
    public static boolean isLoading() {
        return !loaded && !preloadFailed;
    }

    /** How far the first load is, 0 to 1, for the loading bar. Most of it is the creative tabs, so they count most. */
    public static float loadProgress() {
        final Loading l = loading;
        return l == null ? 0f : l.progress();
    }

    /** One load of the list, which can stop between two items and go on in a later tick. */
    private static final class Loading {

        private final List<ItemEntry> list;
        private final Set<Item> seenItems;
        private final Set<ItemStack> seenStacks;
        private int phase;
        private boolean tabsBegun;
        private codechicken.nei.item.CreativeTabs.Build tabs;
        private java.util.Iterator<ItemStack> creative;
        private java.util.Iterator<Item> registered;
        private final long started = System.nanoTime();
        private long tabsNanos;
        private long workNanos;
        private int slices;

        Loading() {
            final int regSize = BuiltInRegistries.ITEM.size();
            list = new ArrayList<>(Math.max(256, regSize));
            seenItems = Collections.newSetFromMap(new IdentityHashMap<>(Math.max(256, regSize)));
            seenStacks = ItemStackLinkedSet.createTypeAndComponentsSet();
        }

        float progress() {
            return switch (phase) {
                case 0 -> 0.8f * (tabs != null ? tabs.progress() : tabsBegun ? 1f : 0f);
                case 1 -> 0.82f;
                case 2 -> 0.88f;
                case 3 -> 0.94f;
                default -> 1f;
            };
        }

        /** Works for about {@code budget} nanoseconds (0: until the list is done); true once the list is published. */
        boolean run(long budget) {
            final long begin = System.nanoTime();
            slices++;
            try {
                while (phase < 5) {
                    step(begin, budget);
                    if (budget > 0 && System.nanoTime() - begin >= budget) return phase >= 5;
                }
                return true;
            } finally {
                workNanos += System.nanoTime() - begin;
            }
        }

        private boolean timeLeft(long begin, long budget, int count) {
            return budget <= 0 || (count & 31) != 0 || System.nanoTime() - begin < budget;
        }

        private void step(long begin, long budget) {
            switch (phase) {
                case 0 -> {
                    // Variants first (enchanted books, potions, ...), straight from the creative search tab. A load in
                    // parts builds the creative tabs one at a time (most of the load in a big pack); the game's own call
                    // in creativeStacks() then finds them built.
                    final long before = System.nanoTime();
                    try {
                        if (budget > 0 && !tabsBegun) {
                            tabsBegun = true;
                            tabs = codechicken.nei.item.CreativeTabs.begin();
                        }
                        while (tabs != null) {
                            if (tabs.step()) tabs = null;
                            else if (budget > 0 && System.nanoTime() - begin >= budget) return;
                        }
                    } catch (RuntimeException e) {
                        tabs = null; // a tab threw: creativeStacks() asks the game the usual way and reports it
                    } finally {
                        tabsNanos += System.nanoTime() - before;
                    }
                    // A copy: the tab makes a new collection when it is built again, and this one is read over several ticks.
                    final long read = System.nanoTime();
                    creative = new ArrayList<>(creativeStacks()).iterator();
                    tabsNanos += System.nanoTime() - read;
                    phase = 1;
                }
                case 1 -> {
                    int count = 0;
                    while (creative.hasNext() && timeLeft(begin, budget, ++count)) {
                        final ItemStack stack = creative.next();
                        if (stack == null || stack.isEmpty() || stack.getItem() == Items.AIR || !seenStacks.add(stack)) continue;
                        add(list, stack.copy());
                        seenItems.add(stack.getItem());
                    }
                    if (!creative.hasNext()) {
                        creative = null;
                        phase = 2;
                    }
                }
                case 2 -> {
                    // Stacks mods added through the API (NEI's addItemListEntry / addItemVariant).
                    for (ItemStack stack : API.extraEntries()) {
                        if (stack.isEmpty() || !seenStacks.add(stack)) continue;
                        add(list, stack.copy());
                        seenItems.add(stack.getItem());
                    }

                    // NEI's mob spawners: one for every mob.
                    final var level = Minecraft.getInstance().level;
                    if (level != null) {
                        for (ItemStack stack : codechicken.nei.item.MobSpawners.stacks(level.registryAccess())) {
                            if (seenStacks.add(stack)) add(list, stack.copy());
                        }
                    }
                    registered = BuiltInRegistries.ITEM.iterator();
                    phase = 3;
                }
                case 3 -> {
                    // Anything the creative tabs do not list still gets its default stack.
                    int count = 0;
                    while (registered.hasNext() && timeLeft(begin, budget, ++count)) {
                        final Item item = registered.next();
                        if (item == Items.AIR || seenItems.contains(item)) continue;
                        final ItemStack stack = codechicken.nei.item.FluidDisplay.named(item.getDefaultInstance());
                        if (!stack.isEmpty()) {
                            add(list, stack);
                            seenItems.add(item);
                        }
                    }
                    if (!registered.hasNext()) {
                        registered = null;
                        phase = 4;
                    }
                }
                default -> {
                    // The fluid display items, even if the item registry no longer holds them (it is not what keeps them alive)
                    for (Item item : codechicken.nei.item.FluidDisplay.items()) {
                        if (seenItems.contains(item)) continue;
                        add(list, codechicken.nei.item.FluidDisplay.named(new ItemStack(item)));
                        seenItems.add(item);
                    }
                    NotEnoughItems.LOGGER.info("NEI item list: {} items, {} fluid display items made, {} of them still in the item registry",
                            list.size(), codechicken.nei.item.FluidDisplay.items().size(), codechicken.nei.item.FluidDisplay.stillRegistered());
                    base = List.copyOf(list);
                    final long before = System.nanoTime();
                    publish();
                    final long now = System.nanoTime();
                    NotEnoughItems.LOGGER.info("NEI item list: made in {} ms of work over {} ms, in {} parts (creative tabs {} ms, sort and publish {} ms)",
                            (workNanos + now - begin) / 1_000_000, (now - started) / 1_000_000, slices, tabsNanos / 1_000_000,
                            (now - before) / 1_000_000);
                    phase = 5;
                }
            }
        }
    }

    /**
     * Adds or drops JEI's ingredients that are neither items nor fluids (bees, chemicals ...) after JEI became ready or
     * the option changed, without reading the items again. Client thread.
     */
    public static void carriersChanged() {
        if (!loaded) return;
        final boolean hasNow = NEIConfig.SHOW_NON_ITEM_INGREDIENTS.getAsBoolean()
                && !codechicken.nei.item.IngredientCarrier.listed().isEmpty();
        if (!hadCarriers && !hasNow) return;
        publish();
    }

    /** The loaded entries plus JEI's other ingredients, sorted, as the list everything reads from now on. */
    private static void publish() {
        final List<ItemEntry> list = withCarriers(base);
        hadCarriers = list.size() != base.size();
        for (int i = 0, n = list.size(); i < n; i++) list.get(i).order = i;
        final List<ItemEntry> sorted = sortEntries(list);

        all = sorted;
        WORKER.execute(() -> {
            final long started = System.nanoTime();
            searchIndex = new SearchIndex(sorted);
            NotEnoughItems.LOGGER.info("NEI item list: search index for {} entries in {} ms", sorted.size(), (System.nanoTime() - started) / 1_000_000);
        });
        final java.util.Map<String, ItemEntry> ids = new java.util.HashMap<>((int) (sorted.size() / 0.75f) + 1);
        for (int i = 0, n = sorted.size(); i < n; i++) {
            final ItemEntry e = sorted.get(i);
            ids.putIfAbsent(e.registryId, e);
        }
        byId = Collections.unmodifiableMap(ids);
        loaded = true;
        Subsets.rebuildAsync(sorted);
        PARSER.clearCache();
        if (NEIConfig.pinyinSearch()) codechicken.nei.search.Pinyin.warmUp();
        updateFilter(lastText);
    }

    /**
     * The entries with a carrier of each of JEI's other ingredients after the last entry of the same mod (Productive
     * Bees' bees after its items), or at the end for a mod with no items, when the option is on.
     */
    private static List<ItemEntry> withCarriers(List<ItemEntry> entries) {
        if (!NEIConfig.SHOW_NON_ITEM_INGREDIENTS.getAsBoolean()) return new ArrayList<>(entries);
        final java.util.Map<String, List<ItemEntry>> byMod = new java.util.LinkedHashMap<>();
        int count = 0;
        for (ItemStack stack : codechicken.nei.item.IngredientCarrier.listed()) {
            try {
                final ItemEntry e = new ItemEntry(stack);
                byMod.computeIfAbsent(e.modId, k -> new ArrayList<>()).add(e);
                count++;
            } catch (RuntimeException e) {
                NotEnoughItems.LOGGER.warn("Skipping ingredient {}: {}", codechicken.nei.item.IngredientCarrier.ingredientIdOf(stack), e.toString());
            }
        }
        if (byMod.isEmpty()) return new ArrayList<>(entries);
        final java.util.Map<String, Integer> last = new java.util.HashMap<>();
        for (int i = 0; i < entries.size(); i++) last.put(entries.get(i).modId, i);
        final List<ItemEntry> out = new ArrayList<>(entries.size() + count);
        final java.util.Map<Integer, List<ItemEntry>> after = new java.util.HashMap<>();
        final List<ItemEntry> atEnd = new ArrayList<>();
        for (var e : byMod.entrySet()) {
            final Integer at = last.get(e.getKey());
            if (at == null) atEnd.addAll(e.getValue());
            else after.computeIfAbsent(at, k -> new ArrayList<>()).addAll(e.getValue());
        }
        for (int i = 0; i < entries.size(); i++) {
            out.add(entries.get(i));
            final List<ItemEntry> mine = after.get(i);
            if (mine != null) out.addAll(mine);
        }
        out.addAll(atEnd);
        NotEnoughItems.LOGGER.info("NEI item list: {} of JEI's other ingredients (bees, chemicals ...) added", count);
        return out;
    }

    private static final int SORT_MINECRAFT = 0;
    private static final int SORT_MOD = 1;
    private static final int SORT_ID = 2;
    private static final int SORT_DEFAULT = 3;
    private static final int SORT_NAME = 4;

    /** NEI's {@code ItemSorter}: the sort keys in the saved order, each deciding when the ones before it tie. */
    private static Comparator<ItemEntry> comparator() {
        final List<String> parsed = SortOrder.parse(NEIConfig.ITEM_SORT.get());
        final int[] keys = new int[parsed.size()];
        for (int i = 0; i < parsed.size(); i++) {
            keys[i] = switch (parsed.get(i)) {
                case "minecraft" -> SORT_MINECRAFT;
                case "mod" -> SORT_MOD;
                case "id" -> SORT_ID;
                case "default" -> SORT_DEFAULT;
                default -> SORT_NAME;
            };
        }
        return (a, b) -> {
            for (int i = 0; i < keys.length; i++) {
                final int cmp = switch (keys[i]) {
                    case SORT_MINECRAFT -> Boolean.compare(!"minecraft".equals(a.modId), !"minecraft".equals(b.modId));
                    case SORT_MOD -> a.modId.compareTo(b.modId);
                    case SORT_ID -> Integer.compare(a.numericId, b.numericId);
                    case SORT_DEFAULT -> Integer.compare(a.order, b.order);
                    default -> a.name.compareTo(b.name);
                };
                if (cmp != 0) return cmp;
            }
            return Integer.compare(a.order, b.order);
        };
    }

    /** Sorts entries (in parallel for large packs) and returns an unmodifiable list backed by the sorted array. */
    private static List<ItemEntry> sortEntries(List<ItemEntry> list) {
        final ItemEntry[] arr = list.toArray(new ItemEntry[0]);
        final Comparator<ItemEntry> cmp = comparator();
        if (arr.length >= 8192) Arrays.parallelSort(arr, cmp);
        else Arrays.sort(arr, cmp);
        return Collections.unmodifiableList(Arrays.asList(arr));
    }

    /** Sorts the loaded list again after the sort order changed. */
    public static void resort() {
        if (!loaded) return;
        final List<ItemEntry> sorted = sortEntries(all);
        all = sorted;
        WORKER.execute(() -> searchIndex = new SearchIndex(sorted));
        refilter();
    }

    private static void add(List<ItemEntry> list, ItemStack stack) {
        try {
            list.add(new ItemEntry(API.renamed(stack)));
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.warn("Skipping item {}: {}", stack.getItem(), e.toString());
        }
    }

    /** Every stack the creative search tab shows. Empty if there is no world yet. */
    private static Collection<ItemStack> creativeStacks() {
        final Minecraft mc = Minecraft.getInstance();
        final var level = mc.level;
        if (level == null) return List.of();
        try {
            // Match vanilla CreativeModeInventoryScreen's parameters so we reuse its cached tab contents instead of
            // invalidating CreativeModeTabs.CACHED_PARAMETERS and forcing 2x full creative-tab rebuilds in huge packs.
            // Operator items themselves are still added via BuiltInRegistries.ITEM below.
            final boolean hasPermissions = mc.player != null && mc.options.operatorItemsTab().get() && mc.player.canUseGameMasterBlocks();
            if (CreativeModeTabs.tryRebuildTabContents(level.enabledFeatures(), hasPermissions, level.registryAccess())) {
                codechicken.nei.item.CreativeTabs.builtByNei();
            }
            return CreativeModeTabs.searchTab().getSearchTabDisplayItems();
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.warn("Could not read creative tab contents, item variants will be missing: {}", e.toString());
            return List.of();
        }
    }

    private static final java.util.ArrayDeque<Long> REFRESHES = new java.util.ArrayDeque<>();
    private static boolean refreshWarned;

    /** Rebuilds the list after the API changed what it holds. Does nothing before the first load. */
    public static void refresh() {
        if (!loaded) {
            loading = null; // a first load in parts begins again with what the API holds now
            return;
        }
        // every rebuild starts the search-text pass again: a mod that asks for one again and again would keep it busy
        final long now = System.currentTimeMillis();
        REFRESHES.addLast(now);
        while (!REFRESHES.isEmpty() && now - REFRESHES.peekFirst() > 60_000) REFRESHES.pollFirst();
        if (REFRESHES.size() > 5 && !refreshWarned) {
            refreshWarned = true;
            NotEnoughItems.LOGGER.warn("NEI's item list was rebuilt {} times in a minute; the last request came from {}", REFRESHES.size(),
                    StackWalker.getInstance().walk(f -> f.skip(1).findFirst().map(Object::toString).orElse("?")));
        }
        load();
    }

    /** Re-filters in the background. A newer call supersedes an older one that has not finished yet. */
    public static void updateFilter(String text) {
        lastText = text;
        ApiEvents.searchChanged(text);
        final int generation = GENERATION.incrementAndGet();
        // NEI's hideItemsUntilSearching: an empty search shows nothing
        final boolean hide = (text == null || text.isEmpty()) && NEIConfig.SEARCH_HIDE_UNTIL.getAsBoolean();
        final SearchParser.Plan plan = hide ? new SearchParser.Plan(e -> false, SearchIndex.None.INSTANCE) : PARSER.plan(text);
        final ItemFilter filter = plan.filter();
        final List<ItemEntry> source = all;
        final SearchIndex index = searchIndex;

        CompletableFuture.runAsync(() -> {
            if (generation != GENERATION.get()) return;
            final List<ItemEntry> result;
            if (hide || plan.expr() instanceof SearchIndex.None) {
                result = List.of();
            } else {
                final int[] cands = index.source() == source ? index.candidates(plan.expr()) : null;
                if (cands != null) {
                    final List<ItemEntry> out = new ArrayList<>(Math.min(cands.length, 256));
                    for (int i = 0; i < cands.length; i++) {
                        if ((i & 1023) == 0 && generation != GENERATION.get()) return;
                        final ItemEntry e = source.get(cands[i]);
                        if (safeMatch(filter, e) && isVisible(e)) out.add(e);
                    }
                    result = out;
                } else if (filter == ItemFilter.EVERYTHING) {
                    final List<ItemEntry> out = new ArrayList<>(source.size());
                    for (int i = 0, n = source.size(); i < n; i++) {
                        if ((i & 2047) == 0 && generation != GENERATION.get()) return;
                        final ItemEntry e = source.get(i);
                        if (isVisible(e)) out.add(e);
                    }
                    result = out;
                } else if (source.size() > PARALLEL_FROM) {
                    result = source.parallelStream().filter(e -> safeMatch(filter, e) && isVisible(e)).toList();
                } else {
                    final List<ItemEntry> out = new ArrayList<>(Math.min(source.size(), 256));
                    for (int i = 0, n = source.size(); i < n; i++) {
                        if ((i & 2047) == 0 && generation != GENERATION.get()) return;
                        final ItemEntry e = source.get(i);
                        if (safeMatch(filter, e) && isVisible(e)) out.add(e);
                    }
                    result = out;
                }
            }
            if (generation != GENERATION.get()) return;
            Collapsible.prepare(result);
            if (generation == GENERATION.get()) filtered = result;
        }, WORKER).exceptionally(t -> {
            NotEnoughItems.LOGGER.error("Item search failed", t);
            return null;
        });
    }

    /** The filter of a search with the player's search settings; the same object until the text or the settings change. */
    public static ItemFilter searchFilter(String text) {
        return PARSER.parse(text == null ? "" : text);
    }

    private static boolean isVisible(ItemEntry e) {
        return !Subsets.isHidden(e) && !Presets.hides(e)
                && !API.hides(e) && !codechicken.nei.item.FluidDisplay.standInListed(e.stack);
    }

    /** From this many items a search runs on several threads (smaller lists lose more to the hand-off than they win). */
    private static final int PARALLEL_FROM = 30_000;

    private static List<ItemEntry> preparing = List.of();
    private static int prepared;
    private static int ticksSinceRefilter;
    private static int reportedFailures;

    /**
     * Client thread, every tick: makes the tooltip search text of a slice of the list (a few ms; more while a search is
     * waiting for it). Other mods' tooltip code then runs only on the client thread, and the search thread reads
     * finished strings. While a search misses text that isn't ready, it is run again every half second and once at the end.
     */
    public static void prepareTooltips() {
        if (!loaded) return;
        final List<ItemEntry> list = all;
        if (list != preparing) {
            preparing = list;
            prepared = 0;
        }
        if (prepared >= list.size()) return;
        final boolean wanted = ItemEntry.tooltipMissed;
        // not while one of NEI's threads reads a tooltip: some mods' tooltip code allows one thread at a time
        if (!codechicken.nei.client.Tooltips.tryBulk()) return;
        int i = prepared;
        try {
            final long end = System.nanoTime() + (wanted ? 20_000_000L : 3_000_000L);
            // an item whose tooltip fails gets empty search text and the pass goes on (prepareTooltip never throws)
            while (i < list.size() && System.nanoTime() < end) {
                list.get(i).prepareTooltip();
                prepared = ++i;
            }
        } finally {
            codechicken.nei.client.Tooltips.releaseBulk();
        }
        if (i >= list.size()) {
            if (ItemEntry.failedTooltips() > reportedFailures) {
                reportedFailures = ItemEntry.failedTooltips();
                NotEnoughItems.LOGGER.warn("NEI: the tooltips of {} items failed while making the item list's search text", reportedFailures);
            }
            final SearchIndex idx = searchIndex;
            if (idx.source() == list) WORKER.execute(idx::warmTooltips);
        }
        if (wanted && (i >= list.size() || ++ticksSinceRefilter >= 10)) {
            ticksSinceRefilter = 0;
            ItemEntry.tooltipMissed = false;
            refilter();
        }
    }

    /** Filters again with the last search text (after a subset was hidden or shown). */
    public static void refilter() {
        updateFilter(lastText);
    }

    private static boolean safeMatch(ItemFilter filter, ItemEntry entry) {
        try {
            return filter.matches(entry);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
