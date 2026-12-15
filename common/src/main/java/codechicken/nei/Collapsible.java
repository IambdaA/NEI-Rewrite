package codechicken.nei;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import codechicken.nei.api.ItemFilter;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.search.SearchParser;

/**
 * NEI's collapsible items ({@code CollapsibleItems}): groups of similar items (spawn eggs, music discs ...) that take
 * one slot of the item list until the group is expanded.
 *
 * Groups come from {@code config/notenoughitems-collapsible.txt} (written with defaults on first start): one search
 * expression per line, an item goes into the first group that matches; a {@code ; {"displayName": "...", "expanded":
 * true}} line before an expression sets that group's name and start state. Which groups are expanded is kept in
 * {@code config/notenoughitems-collapsible-state.txt}.
 *
 * Differences from NEI: groups are written in this port's search syntax (NEI's cfg uses the 1.7.10 item syntax) and the
 * default groups are the 26.2 equivalents of NEI's (spawn eggs, records -> music discs, splash potions, lingering
 * potions); the expanded state is global instead of per world.
 */
public final class Collapsible {

    public static final class Group {

        public final String key;
        final ItemFilter filter;
        public String name = "";
        volatile boolean expanded;
        /** When the group is nothing but a list of item ids: they are looked up in one map instead of tried one by one. */
        java.util.Set<String> ids;

        Group(String key, ItemFilter filter) {
            this.key = key;
            this.filter = filter;
        }
    }

    private static final String DEFAULTS = """
            # Collapsible items: one search expression per line, an item goes into the first group that matches.
            # A line "; {"displayName": "Name", "expanded": true}" before an expression names the group.
            # Search syntax: &id  @mod  $tag  #tooltip, plain text searches the name.
            ; {"displayName": "Spawn Eggs"}
            &_spawn_egg
            ; {"displayName": "Music Discs"}
            &music_disc_
            ; {"displayName": "Splash Potions"}
            &splash_potion
            ; {"displayName": "Lingering Potions"}
            &lingering_potion
            """;

    private static volatile List<Group> groups = List.of();
    private static final Map<ItemEntry, Integer> CACHE = new ConcurrentHashMap<>();
    private static volatile Map<String, Integer> idIndex = Map.of();
    private static volatile int[] filterGroups = new int[0];
    /** Whether a group of the file reads the tooltip (a {@code #} search): only then must an entry wait for its tooltip text. */
    private static volatile boolean readsTooltips = true;
    private static volatile int version;
    private static volatile boolean loaded;

    private Collapsible() {}

    // ---- groups ----

    private static void ensureLoaded() {
        if (!loaded) load(); // asked for every item shown, every frame: no lock once loaded
    }

    private static synchronized void load() {
        if (loaded) return;
        try {
            reload();
        } finally {
            loaded = true; // a reload that fails is not tried again for every item
        }
    }

    public static synchronized void reload() {
        final List<Group> list = new ArrayList<>();
        final SearchParser parser = new SearchParser();
        try {
            final Path file = NotEnoughItems.platform().configDir().resolve("notenoughitems-collapsible.txt");
            if (!SafeFile.exists(file)) SafeFile.write(file, DEFAULTS.lines().toList());
            parse(SafeFile.readLines(file), parser, list);
        } catch (IOException e) {
            NotEnoughItems.LOGGER.warn("Could not read collapsible items: {}", e.toString());
            parse(DEFAULTS.lines().toList(), parser, list);
        }

        // NEI's Group presets come first, then the groups of the file
        final List<Group> withPresets = new ArrayList<>();
        for (var preset : Presets.active(codechicken.nei.item.Preset.Mode.GROUP)) {
            final Group group = new Group("preset:" + preset.name, e -> preset.items.contains(e.registryId));
            group.name = preset.name;
            withPresets.add(group);
        }
        list.addAll(0, withPresets);
        CgImport.load(list);

        loadStates(list);
        final Map<String, Integer> byId = new HashMap<>();
        final List<Integer> byFilter = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            final Group g = list.get(i);
            if (g.ids == null) byFilter.add(i);
            else for (String id : g.ids) byId.putIfAbsent(id, i);
        }
        boolean tooltips = false;
        for (Group g : list) if (!g.key.startsWith("cg:") && !g.key.startsWith("preset:") && g.key.indexOf('#') >= 0) tooltips = true;
        readsTooltips = tooltips;
        idIndex = byId;
        filterGroups = byFilter.stream().mapToInt(Integer::intValue).toArray();
        groups = List.copyOf(list); // before the cache empties: a lookup on the search thread in between uses the new groups
        CACHE.clear();
        version++;
        loaded = true;
    }

    /**
     * Works out the group of each entry ahead, on the search thread, so the item panel's first frame with a new search
     * result doesn't run every group's filter over the whole list.
     */
    public static void prepare(List<ItemEntry> entries) {
        if (isEmpty()) return;
        // an entry whose tooltip text isn't made yet is left to the client thread: a #tooltip group would read it as empty
        final boolean all = !readsTooltips; // the groups of the Collapsible Groups mod never read it
        for (ItemEntry e : entries) if (all || e.tooltipReady()) groupIndex(e);
    }

    static void parse(List<String> lines, SearchParser parser, List<Group> out) {
        String name = "";
        Boolean expanded = null;

        for (String raw : lines) {
            final String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;

            if (line.startsWith(";")) {
                try {
                    final var json = com.google.gson.JsonParser.parseString(line.substring(1).trim()).getAsJsonObject();
                    if (json.has("displayName")) name = json.get("displayName").getAsString();
                    if (json.has("expanded")) expanded = json.get("expanded").getAsBoolean();
                } catch (RuntimeException e) {
                    NotEnoughItems.LOGGER.warn("Bad collapsible items setting: {}", line);
                }
                continue;
            }

            final ItemFilter filter = parser.parsePlain(line);
            if (filter != ItemFilter.EVERYTHING) {
                final Group group = new Group(line, filter);
                group.name = name;
                group.expanded = expanded != null && expanded;
                out.add(group);
            }
            name = "";
            expanded = null;
        }
    }

    // ---- state ----

    public static boolean isEmpty() {
        ensureLoaded();
        return groups.isEmpty() || !NEIConfig.COLLAPSIBLE_ENABLED.getAsBoolean();
    }

    /** Changes whenever the groups or their open / closed state change, so callers can cache what they built. */
    public static int version() {
        return version;
    }

    public static int groupIndex(ItemEntry entry) {
        ensureLoaded();
        if (isEmpty() || entry == null) return -1;
        return CACHE.computeIfAbsent(entry, e -> {
            final List<Group> list = groups;
            final Integer byId = idIndex.isEmpty() ? null : idIndex.get(CgProbe.keyOf(e));
            final int limit = byId == null ? list.size() : byId;
            for (int i : filterGroups) {
                if (i >= limit) break;
                try {
                    if (list.get(i).filter.matches(e)) return i;
                } catch (RuntimeException ex) {
                    // a filter that cannot judge an item does not contain it
                }
            }
            if (byId != null) return byId;
            return -1;
        });
    }

    /** The name of the group a registry id lands in, "" for none; the test driver asks it. */
    public static String nameOfItem(String registryId) {
        final ItemEntry e = ItemList.find(registryId);
        return e == null ? "(no such item)" : displayName(groupIndex(e));
    }

    public static int groupCount() {
        ensureLoaded();
        return groups.size();
    }

    public static String displayName(int index) {
        return index >= 0 && index < groups.size() ? groups.get(index).name : "";
    }

    public static boolean isExpanded(int index) {
        return index < 0 || index >= groups.size() || groups.get(index).expanded;
    }

    public static void setExpanded(int index, boolean expanded) {
        if (index < 0 || index >= groups.size()) return;
        groups.get(index).expanded = expanded;
        changed();
    }

    /** NEI's "G" button: null opens everything unless something is already open, then closes everything. */
    public static void toggleAll(Boolean expanded) {
        ensureLoaded();
        final boolean value = expanded != null ? expanded : groups.stream().noneMatch(g -> g.expanded);
        for (Group g : groups) g.expanded = value;
        changed();
    }

    private static void changed() {
        version++;
        saveStates();
    }

    private static Path stateFile() {
        return NotEnoughItems.platform().configDir().resolve("notenoughitems-collapsible-state.txt");
    }

    private static void saveStates() {
        final List<String> lines = new ArrayList<>();
        for (Group g : groups) lines.add((g.expanded ? "open " : "closed ") + g.key);
        SafeFile.writeLater(stateFile(), lines);
    }

    private static void loadStates(List<Group> list) {
        try {
            if (!SafeFile.exists(stateFile())) return;
            final Map<String, Boolean> states = new HashMap<>();
            for (String line : SafeFile.readLines(stateFile())) {
                if (line.startsWith("open ")) states.put(line.substring(5), true);
                else if (line.startsWith("closed ")) states.put(line.substring(7), false);
            }
            for (Group g : list) if (states.containsKey(g.key)) g.expanded = states.get(g.key);
        } catch (IOException e) {
            NotEnoughItems.LOGGER.warn("Could not read collapsible items state: {}", e.toString());
        }
    }
}
