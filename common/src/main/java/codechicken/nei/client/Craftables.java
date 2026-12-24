package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import codechicken.nei.Favorites;
import codechicken.nei.ItemList;
import codechicken.nei.NEIConfig;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.recipe.CraftCheck;
import codechicken.nei.recipe.CraftCheck.Need;
import codechicken.nei.recipe.RecipeIndex;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * NEI's craftables panel ({@code ItemCraftablesPanel}): what the player can craft right now from the inventory, for
 * the crafting grid of the open screen. Favorite recipes come first, then the item list's order; one entry per result
 * item, as many as fit {@code craftablesRows} rows.
 *
 * shortcut: recalculated on the client thread every 600 ms (NEI's own delay), not on a worker; the roughly 1500 vanilla
 * crafting recipes take a few milliseconds. Upgrade to a worker if a modpack with tens of thousands of recipes lags.
 */
final class Craftables {

    private static final long MIN_DELAY = 600;

    private static List<ItemEntry> items = List.of();
    private static final Map<ItemEntry, Integer> AMOUNTS = new HashMap<>();
    private static long last;
    private static int lastColumns = -1;
    private static Object lastScreen;
    private static int lastRevision = -1;
    private static int lastFavRevision = -1;
    private static int lastInvHash;
    private static boolean lastFavOnly;
    private static int lastRows;

    /** Inverted index from each crafting recipe's smallest input slot to its index in {@code all}. */
    private static final class CraftIndex {
        final int revision;
        final RecipeView[] all;
        final Map<net.minecraft.world.item.Item, int[]> byItem;
        final int[] alwaysCheck;

        CraftIndex(int revision, List<RecipeView> views) {
            this.revision = revision;
            this.all = views.toArray(new RecipeView[0]);
            final Map<net.minecraft.world.item.Item, List<Integer>> tmp = new java.util.IdentityHashMap<>();
            final List<Integer> always = new ArrayList<>();
            final java.util.Set<net.minecraft.world.item.Item> unique = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (int idx = 0; idx < all.length; idx++) {
                final List<SlotView> slots = all[idx].slots();
                List<ItemStack> smallest = null;
                int smallestDistinct = Integer.MAX_VALUE;
                for (int s = 0, sn = slots.size(); s < sn; s++) {
                    final SlotView slot = slots.get(s);
                    if (slot.output()) continue;
                    final List<ItemStack> opts = slot.options();
                    if (opts.isEmpty()) continue;
                    final int os = opts.size();
                    if (os < smallestDistinct) {
                        smallest = opts;
                        smallestDistinct = os;
                        if (os == 1) break;
                    }
                }
                if (smallest == null) {
                    always.add(idx);
                    continue;
                }
                if (smallest.size() == 1) {
                    final net.minecraft.world.item.Item item = smallest.get(0).getItem();
                    final List<Integer> list = tmp.computeIfAbsent(item, k -> new ArrayList<>());
                    if (list.isEmpty() || list.get(list.size() - 1) != idx) list.add(idx);
                } else {
                    unique.clear();
                    for (int j = 0, m = smallest.size(); j < m; j++) {
                        final net.minecraft.world.item.Item item = smallest.get(j).getItem();
                        if (unique.add(item)) {
                            tmp.computeIfAbsent(item, k -> new ArrayList<>()).add(idx);
                        }
                    }
                }
            }
            this.byItem = new java.util.IdentityHashMap<>(tmp.size() * 2 + 1);
            for (var e : tmp.entrySet()) {
                final List<Integer> l = e.getValue();
                final int[] arr = new int[l.size()];
                for (int i = 0; i < arr.length; i++) arr[i] = l.get(i);
                this.byItem.put(e.getKey(), arr);
            }
            this.alwaysCheck = new int[always.size()];
            for (int i = 0; i < this.alwaysCheck.length; i++) this.alwaysCheck[i] = always.get(i);
        }
    }

    private static CraftIndex craftIndex;

    private static CraftIndex indexFor(int rev) {
        CraftIndex ci = craftIndex;
        if (ci == null || ci.revision != rev) {
            ci = new CraftIndex(rev, RecipeIndex.craftingViews());
            craftIndex = ci;
        }
        return ci;
    }

    private Craftables() {}

    static List<ItemEntry> items() {
        return items;
    }

    static int amount(ItemEntry entry) {
        return AMOUNTS.getOrDefault(entry, 1);
    }

    /** Rows the panel needs for this many columns (0 = hidden). */
    static int rows(int columns) {
        if (items.isEmpty() || columns <= 0) return 0;
        return Math.min((items.size() + columns - 1) / columns, NEIConfig.CRAFTABLES_ROWS.get());
    }

    static void clear() {
        items = List.of();
        AMOUNTS.clear();
        lastScreen = null;
    }

    private static String id(ItemStack stack) {
        return codechicken.nei.item.FluidDisplay.idOf(stack);
    }

    /** The player's inventory, and what other mods hold for the player, as item id to count (the same ids the recipes' needs use). */
    static Map<String, Integer> inventoryIds() {
        final Map<String, Integer> inventory = new HashMap<>();
        if (Minecraft.getInstance().player == null) return inventory;
        final Inventory inv = Minecraft.getInstance().player.getInventory();
        for (int i = 0; i < 36; i++) {
            final ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) inventory.merge(id(stack), stack.getCount(), Integer::sum);
        }
        for (ItemStack stack : ApiHooks.available()) inventory.merge(id(stack), stack.getCount(), Integer::sum);
        return inventory;
    }

    /** Whether the inventory covers every input of this recipe. */
    static boolean canCraft(RecipeView view, Map<String, Integer> inventory) {
        final List<Need> needs = new ArrayList<>();
        for (SlotView slot : view.slots()) {
            if (slot.output() || slot.options().isEmpty()) continue;
            final List<String> options = new ArrayList<>();
            for (ItemStack option : slot.options()) if (!options.contains(id(option))) options.add(id(option));
            needs.add(new Need(options, Math.max(1, slot.options().get(0).getCount())));
        }
        return CraftCheck.craftable(needs, inventory);
    }

    /** True if every non-empty input slot has at least one option whose base item is in the player's inventory. */
    private static boolean hasAllInputItems(RecipeView view, java.util.Set<net.minecraft.world.item.Item> invItems) {
        boolean anyInput = false;
        final List<SlotView> slots = view.slots();
        for (int i = 0, n = slots.size(); i < n; i++) {
            final SlotView slot = slots.get(i);
            if (slot.output()) continue;
            final List<ItemStack> opts = slot.options();
            if (opts.isEmpty()) continue;
            anyInput = true;
            boolean hit = false;
            for (int j = 0, m = opts.size(); j < m; j++) {
                if (invItems.contains(opts.get(j).getItem())) {
                    hit = true;
                    break;
                }
            }
            if (!hit) return false;
        }
        return anyInput;
    }

    static void update(net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen, int columns) {
        if (!NEIConfig.CRAFTABLES_ENABLED.getAsBoolean() || !RecipeTransfer.hasGrid(screen)
                || Minecraft.getInstance().player == null || !ItemList.isLoaded()) {
            clear();
            return;
        }

        final long now = System.currentTimeMillis();
        if (screen == lastScreen && columns == lastColumns && now - last < MIN_DELAY) return;
        last = now;

        final Inventory inv = Minecraft.getInstance().player.getInventory();
        final boolean favoritesOnly = NEIConfig.CRAFTABLES_FAVORITES_ONLY.getAsBoolean();
        final int maxRows = NEIConfig.CRAFTABLES_ROWS.get();
        final int rev = RecipeIndex.revision();
        final int favRev = Favorites.revision() * 2 + (NEIConfig.FAVORITES_ENABLED.getAsBoolean() ? 1 : 0);
        int invHash = 1;
        final List<ItemStack> owned = new ArrayList<>(36);
        for (int i = 0; i < 36; i++) owned.add(inv.getItem(i));
        owned.addAll(ApiHooks.available());
        for (ItemStack stack : owned) {
            if (stack.isEmpty()) {
                invHash = 31 * invHash;
            } else {
                final int dataHash = stack.hasTag() ? stack.getTag().hashCode() : 0;
                invHash = 31 * invHash + (System.identityHashCode(stack.getItem()) * 31 + stack.getCount()) * 31 + dataHash;
            }
        }
        if (screen == lastScreen && columns == lastColumns && rev == lastRevision && favRev == lastFavRevision
                && invHash == lastInvHash && favoritesOnly == lastFavOnly && maxRows == lastRows) {
            return;
        }
        lastScreen = screen;
        lastColumns = columns;
        lastRevision = rev;
        lastFavRevision = favRev;
        lastInvHash = invHash;
        lastFavOnly = favoritesOnly;
        lastRows = maxRows;

        final Map<String, Integer> inventory = new HashMap<>();
        final java.util.Set<net.minecraft.world.item.Item> invItems = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (ItemStack stack : owned) {
            if (!stack.isEmpty()) {
                invItems.add(stack.getItem());
                inventory.merge(id(stack), stack.getCount(), Integer::sum);
            }
        }
        if (inventory.isEmpty()) {
            items = List.of();
            AMOUNTS.clear();
            return;
        }

        final Map<String, RecipeView> found = new LinkedHashMap<>(); // one recipe per result item, the last wins as in NEI
        final Map<String, Integer> sizes = new HashMap<>();

        final CraftIndex ci = indexFor(rev);
        final boolean[] picked = new boolean[ci.all.length];
        final int[] candIdx = new int[Math.min(ci.all.length, Math.max(16, ci.alwaysCheck.length + invItems.size() * 8))];
        int[] candidates = candIdx;
        int candCount = 0;
        for (int i = 0; i < ci.alwaysCheck.length; i++) {
            final int idx = ci.alwaysCheck[i];
            if (!picked[idx]) {
                picked[idx] = true;
                if (candCount == candidates.length) candidates = java.util.Arrays.copyOf(candidates, candCount << 1);
                candidates[candCount++] = idx;
            }
        }
        for (net.minecraft.world.item.Item item : invItems) {
            final int[] list = ci.byItem.get(item);
            if (list == null) continue;
            for (int i = 0; i < list.length; i++) {
                final int idx = list[i];
                if (!picked[idx]) {
                    picked[idx] = true;
                    if (candCount == candidates.length) candidates = java.util.Arrays.copyOf(candidates, candCount << 1);
                    candidates[candCount++] = idx;
                }
            }
        }
        java.util.Arrays.sort(candidates, 0, candCount); // preserves exact "last wins" order of RecipeIndex.craftingViews()

        for (int ciIdx = 0; ciIdx < candCount; ciIdx++) {
            final RecipeView view = ci.all[candidates[ciIdx]];
            if (!hasAllInputItems(view, invItems)) continue;
            final boolean favorite = Favorites.itemOf(RecipeBookmarks.key(view)) != null;
            if (favoritesOnly && !favorite) continue;
            if (!RecipeTransfer.canTransfer(screen, view)) continue;

            final List<Need> needs = new ArrayList<>();
            String result = null;
            int size = 0;
            for (SlotView slot : view.slots()) {
                if (slot.output()) {
                    // NEI sums the results of the same kind
                    final ItemStack out = slot.options().get(0);
                    if (result == null) result = id(out);
                    if (result.equals(id(out))) size += out.getCount();
                } else {
                    final List<String> options = new ArrayList<>(slot.options().size());
                    final java.util.Set<String> seenOpts = slot.options().size() > 4 ? new java.util.HashSet<>() : null;
                    for (ItemStack option : slot.options()) {
                        final String oid = id(option);
                        if (seenOpts != null ? seenOpts.add(oid) : !options.contains(oid)) options.add(oid);
                    }
                    needs.add(new Need(options, Math.max(1, slot.options().get(0).getCount())));
                }
            }

            if (result != null && CraftCheck.craftable(needs, inventory)) {
                found.put(result, view);
                sizes.put(result, size);
            }
        }

        // favorites first, then the order of the item list
        final List<String> order = new ArrayList<>(found.keySet());
        order.sort(Comparator.<String>comparingInt(r -> Favorites.itemOf(RecipeBookmarks.key(found.get(r))) != null ? 0 : 1)
                .thenComparing(r -> r));

        final int max = Math.max(columns, 1) * maxRows;
        final List<ItemEntry> list = new ArrayList<>();
        AMOUNTS.clear();
        for (String r : order) {
            final ItemEntry entry = ItemList.find(r);
            if (entry == null) continue;
            list.add(entry);
            AMOUNTS.put(entry, sizes.get(r));
            if (list.size() >= max) break;
        }
        items = list;
    }
}
