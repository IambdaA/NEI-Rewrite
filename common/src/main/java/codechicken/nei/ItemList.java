package codechicken.nei;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import codechicken.nei.api.API;
import codechicken.nei.api.ItemFilter;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.item.SortOrder;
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

    private static volatile String lastText = "";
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
     * Rebuilds the full list from the item registry. Must run on the client thread (display names need the language
     * manager).
     *
     * Variants (enchanted books, potions, ...) come from the creative search tab; items it does not list fall back to
     * their default stack.
     */
    public static void load() {
        final List<ItemEntry> list = new ArrayList<>();
        final Set<Item> seenItems = new HashSet<>();
        final Set<ItemStack> seenStacks = ItemStackLinkedSet.createTypeAndComponentsSet();

        // Variants first (enchanted books, potions, ...), straight from the creative search tab.
        for (ItemStack stack : creativeStacks()) {
            if (stack.isEmpty() || stack.getItem() == Items.AIR || !seenStacks.add(stack)) continue;
            add(list, stack.copy());
            seenItems.add(stack.getItem());
        }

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

        // Anything the creative tabs do not list still gets its default stack.
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == Items.AIR || seenItems.contains(item)) continue;
            final ItemStack stack = codechicken.nei.item.FluidDisplay.named(item.getDefaultInstance());
            if (!stack.isEmpty()) {
                add(list, stack);
                seenItems.add(item);
            }
        }

        // The fluid display items, even if the item registry no longer holds them (it is not what keeps them alive)
        for (Item item : codechicken.nei.item.FluidDisplay.items()) {
            if (seenItems.contains(item)) continue;
            add(list, codechicken.nei.item.FluidDisplay.named(new ItemStack(item)));
            seenItems.add(item);
        }
        NotEnoughItems.LOGGER.info("NEI item list: {} items, {} fluid display items made, {} of them still in the item registry",
                list.size(), codechicken.nei.item.FluidDisplay.items().size(), codechicken.nei.item.FluidDisplay.stillRegistered());
        base = List.copyOf(list);
        publish();
    }

    /**
     * Adds or drops JEI's ingredients that are neither items nor fluids (bees, chemicals ...) after JEI became ready or
     * the option changed, without reading the items again. Client thread.
     */
    public static void carriersChanged() {
        if (loaded) publish();
    }

    /** The loaded entries plus JEI's other ingredients, sorted, as the list everything reads from now on. */
    private static void publish() {
        final List<ItemEntry> list = withCarriers(base);
        for (int i = 0; i < list.size(); i++) list.get(i).order = i;
        list.sort(comparator());

        all = List.copyOf(list);
        final java.util.Map<String, ItemEntry> ids = new java.util.HashMap<>();
        for (ItemEntry e : all) ids.putIfAbsent(e.registryId, e);
        byId = java.util.Map.copyOf(ids);
        loaded = true;
        Subsets.rebuild(all);
        PARSER.clearCache();
        updateFilter(lastText);
    }

    /**
     * The entries with a carrier of each of JEI's other ingredients after the last entry of the same mod (Productive
     * Bees' bees after its items), or at the end for a mod with no items, when the option is on.
     */
    private static List<ItemEntry> withCarriers(List<ItemEntry> entries) {
        final List<ItemEntry> out = new ArrayList<>(entries);
        if (!NEIConfig.SHOW_NON_ITEM_INGREDIENTS.getAsBoolean()) return out;
        final java.util.Map<String, List<ItemEntry>> byMod = new java.util.LinkedHashMap<>();
        for (ItemStack stack : codechicken.nei.item.IngredientCarrier.listed()) {
            try {
                final ItemEntry e = new ItemEntry(stack);
                byMod.computeIfAbsent(e.modId, k -> new ArrayList<>()).add(e);
            } catch (RuntimeException e) {
                NotEnoughItems.LOGGER.warn("Skipping ingredient {}: {}", codechicken.nei.item.IngredientCarrier.ingredientIdOf(stack), e.toString());
            }
        }
        if (byMod.isEmpty()) return out;
        final java.util.Map<String, Integer> last = new java.util.HashMap<>();
        for (int i = 0; i < entries.size(); i++) last.put(entries.get(i).modId, i);
        out.clear();
        final java.util.Map<Integer, List<ItemEntry>> after = new java.util.HashMap<>();
        final List<ItemEntry> atEnd = new ArrayList<>();
        int count = 0;
        for (var e : byMod.entrySet()) {
            final Integer at = last.get(e.getKey());
            if (at == null) atEnd.addAll(e.getValue());
            else after.computeIfAbsent(at, k -> new ArrayList<>()).addAll(e.getValue());
            count += e.getValue().size();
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

    /** NEI's {@code ItemSorter}: the sort keys in the saved order, each deciding when the ones before it tie. */
    private static Comparator<ItemEntry> comparator() {
        Comparator<ItemEntry> result = null;
        for (String key : SortOrder.parse(NEIConfig.ITEM_SORT.get())) {
            final Comparator<ItemEntry> next = switch (key) {
                case "minecraft" -> Comparator.comparing((ItemEntry e) -> !e.modId.equals("minecraft"));
                case "mod" -> Comparator.comparing((ItemEntry e) -> e.modId);
                case "id" -> Comparator.comparingInt((ItemEntry e) -> e.numericId);
                case "default" -> Comparator.comparingInt((ItemEntry e) -> e.order);
                default -> Comparator.comparing((ItemEntry e) -> e.name);
            };
            result = result == null ? next : result.thenComparing(next);
        }
        return result.thenComparingInt(e -> e.order); // List.sort is stable; this also keeps the order total
    }

    /** Sorts the loaded list again after the sort order changed. */
    public static void resort() {
        if (!loaded) return;
        final List<ItemEntry> list = new ArrayList<>(all);
        list.sort(comparator());
        all = List.copyOf(list);
        refilter();
    }

    private static void add(List<ItemEntry> list, ItemStack stack) {
        try {
            list.add(new ItemEntry(API.renamed(stack)));
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.warn("Skipping item {}: {}", stack.getItem(), e.toString());
        }
    }

    /** Every stack the creative search tab shows, operator items included. Empty if there is no world yet. */
    private static Collection<ItemStack> creativeStacks() {
        final var level = Minecraft.getInstance().level;
        if (level == null) return List.of();
        try {
            CreativeModeTabs.tryRebuildTabContents(level.enabledFeatures(), true, level.registryAccess());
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
        if (!loaded) return;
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
        final int generation = GENERATION.incrementAndGet();
        // NEI's hideItemsUntilSearching: an empty search shows nothing
        final boolean hide = (text == null || text.isEmpty()) && NEIConfig.SEARCH_HIDE_UNTIL.getAsBoolean();
        final ItemFilter filter = hide ? e -> false : PARSER.parse(text);
        final List<ItemEntry> source = all;

        CompletableFuture.runAsync(() -> {
            // one thread: the text it reads is prepared already (tooltips on the client thread, see prepareTooltips)
            // the text test first: it throws out most items, so the four hidden checks run only for the few that match.
            // A big list (ATM9 has about 94,000 items) splits across cores; toList keeps the list's order.
            final java.util.stream.Stream<ItemEntry> items = source.size() > PARALLEL_FROM ? source.parallelStream() : source.stream();
            final List<ItemEntry> result = items.filter(e -> safeMatch(filter, e) && !Subsets.isHidden(e) && !Presets.hides(e)
                    && !API.hides(e) && !codechicken.nei.item.FluidDisplay.standInListed(e.stack)).toList();
            if (generation != GENERATION.get()) return;
            Collapsible.prepare(result);
            if (generation == GENERATION.get()) filtered = result;
        }, WORKER).exceptionally(t -> {
            NotEnoughItems.LOGGER.error("Item search failed", t);
            return null;
        });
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
        if (i >= list.size() && ItemEntry.failedTooltips() > reportedFailures) {
            reportedFailures = ItemEntry.failedTooltips();
            NotEnoughItems.LOGGER.warn("NEI: the tooltips of {} items failed while making the item list's search text", reportedFailures);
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
