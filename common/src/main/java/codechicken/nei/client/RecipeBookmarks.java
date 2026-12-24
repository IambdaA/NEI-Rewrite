package codechicken.nei.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import codechicken.nei.Bookmarks;
import codechicken.nei.Favorites;
import codechicken.nei.ItemList;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGrid.RecipeItem;
import codechicken.nei.bookmark.BookmarkGrid.RecipeSpec;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.recipe.RecipeIndex;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

/**
 * Turns a {@link RecipeView} into what the bookmarks store (NEI's {@code Recipe} to bookmark items), and builds recipe
 * trees from favorites (NEI's {@code GuiFavoriteButton#getRecipesTree}).
 */
final class RecipeBookmarks {

    /** NEI: {@code inventory.favorites.depth}, default 9. */
    private static int treeDepth() {
        return codechicken.nei.NEIConfig.FAVORITE_DEPTH.getAsInt();
    }

    private RecipeBookmarks() {}

    private static String id(ItemStack stack) {
        return codechicken.nei.item.FluidDisplay.idOf(stack);
    }

    private static final Map<RecipeView, String> KEY_CACHE = new IdentityHashMap<>();
    private static int keyCacheRevision = -1;

    /** A stable id for the recipe: its type plus what it makes and uses. Cached per view identity. */
    static String key(RecipeView view) {
        final int rev = RecipeIndex.revision();
        if (rev != keyCacheRevision || KEY_CACHE.size() > 65536) {
            KEY_CACHE.clear();
            keyCacheRevision = rev;
        }
        String cached = KEY_CACHE.get(view);
        if (cached != null) return cached;
        final StringBuilder sb = new StringBuilder(view.title().replace(' ', '_')).append('@');
        for (SlotView s : view.slots()) {
            sb.append(s.output() ? 'o' : 'i').append(s.gx()).append(',').append(s.gy()).append('=')
                    .append(id(s.options().get(0))).append('x').append(s.options().get(0).getCount()).append(';');
        }
        cached = Integer.toHexString(sb.toString().hashCode()) + "_" + Integer.toHexString(sb.length());
        KEY_CACHE.put(view, cached);
        return cached;
    }

    /** The ids of everything a slot accepts, without repeats. */
    private static List<String> optionIds(SlotView slot) {
        final Set<String> ids = new LinkedHashSet<>();
        for (ItemStack s : slot.options()) if (!s.isEmpty()) ids.add(id(s));
        return new ArrayList<>(ids);
    }

    /** Slots that count as ingredients: not results, and not the slots that are not indexed (fuel). */
    private static boolean isIngredient(SlotView slot) {
        return !slot.output() && slot.indexed() && !slot.options().isEmpty();
    }

    /**
     * The results of a recipe, one entry per distinct item with its counts added up.
     *
     * @param only null for every result; otherwise just the result with this item, or the first one if none matches
     *             (NEI: {@code Recipe#getResult(stack)})
     */
    static List<RecipeItem> results(RecipeView view, ItemStack only) {
        return resultsFor(view, only == null ? null : only.isEmpty() ? "" : id(only));
    }

    /** Like {@link #results(RecipeView, ItemStack)} with the wanted result as an id ("" for the first one, null for all). */
    static List<RecipeItem> resultsFor(RecipeView view, String onlyId) {
        final Map<String, Integer> counts = new LinkedHashMap<>();
        // a chanced slot adds nothing to an item that also has a certain slot; an item with only chanced slots is chanced
        final Set<String> chanced = new LinkedHashSet<>();
        for (SlotView s : view.slots()) {
            if (!s.output() || s.options().isEmpty() || s.options().get(0).isEmpty()) continue;
            final String sid = id(s.options().get(0));
            final int n = Math.max(1, s.options().get(0).getCount());
            if (s.chanced()) {
                if (!counts.containsKey(sid)) {
                    counts.put(sid, n);
                    chanced.add(sid);
                }
            } else if (chanced.remove(sid)) {
                counts.put(sid, n);
            } else {
                counts.merge(sid, n, Integer::sum);
            }
        }
        if (onlyId != null && counts.size() > 1) {
            final String keep = !onlyId.isEmpty() && counts.containsKey(onlyId) ? onlyId
                    : counts.keySet().stream().filter(k -> !chanced.contains(k)).findFirst().orElse(counts.keySet().iterator().next());
            final int count = counts.get(keep);
            counts.clear();
            counts.put(keep, count);
        }
        final List<RecipeItem> out = new ArrayList<>();
        counts.forEach((k, v) -> out.add(new RecipeItem(k, v, null, chanced.contains(k))));
        return out;
    }

    /**
     * The ingredients of a recipe: one entry per distinct item, its count the sum over every slot that accepts it
     * (six iron ingot slots are six iron ingots).
     *
     * @param chosen the item picked for a slot that accepts several; slots not in the map use their first
     */
    static List<RecipeItem> ingredients(RecipeView view, Map<SlotView, String> chosen) {
        final List<BookmarkGrid.SlotUse> slots = new ArrayList<>();

        for (SlotView s : view.slots()) {
            if (!isIngredient(s)) continue;
            final Map<String, Integer> accepts = new LinkedHashMap<>();
            for (ItemStack stack : s.options()) if (!stack.isEmpty()) accepts.putIfAbsent(id(stack), Math.max(1, stack.getCount()));
            if (accepts.isEmpty()) continue;
            final String pick = chosen != null && chosen.containsKey(s) && accepts.containsKey(chosen.get(s)) ? chosen.get(s)
                    : accepts.keySet().iterator().next();
            slots.add(new BookmarkGrid.SlotUse(pick, accepts, s.consumed()));
        }
        return BookmarkGrid.mergeSlots(slots);
    }

    static RecipeSpec spec(RecipeView view, Map<SlotView, String> chosen, ItemStack onlyResult) {
        return new RecipeSpec(key(view), results(view, onlyResult), ingredients(view, chosen));
    }

    /** A recipe of a tree: only the result the parent needs (the lead result), so byproducts do not crowd the row. */
    private static RecipeSpec leadSpec(RecipeView view, Map<SlotView, String> chosen, String leadId) {
        return new RecipeSpec(key(view), resultsFor(view, leadId), ingredients(view, chosen));
    }

    /** SHIFT + bookmark key over a recipe: adds it to the bookmarks, or removes it if it is there. */
    static boolean toggle(RecipeView view, ItemStack hovered, boolean withCount) {
        final RecipeSpec spec = spec(view, null, hovered == null ? ItemStack.EMPTY : hovered);
        return Bookmarks.toggleRecipe(spec.recipeId(), spec.results(), spec.ingredients(), withCount);
    }

    // ---- favorites ----

    /** The item the heart on this recipe is about: its favorite item, or else its first result. */
    static String favoriteItem(RecipeView view) {
        final String fav = Favorites.itemOf(key(view));
        if (fav != null) return fav;
        final List<RecipeItem> results = results(view, null);
        return results.isEmpty() ? null : results.get(0).id();
    }

    /** NEI's {@code GuiFavoriteButton}: the distinct results the heart can favorite, in recipe order. */
    static List<String> favoriteChoices(RecipeView view) {
        final List<String> ids = new ArrayList<>();
        for (RecipeItem r : results(view, null)) ids.add(r.id());
        return ids;
    }

    /**
     * The favorite recipe key to use for an item: its own favorite, else, if the option is on and exactly one favorited
     * recipe has the item among its results, that one (the heart stores a recipe under its first result only, so a recipe
     * favorited for "ethylene" would otherwise be invisible to an ingredient that is its fourth result). With several
     * candidates nothing is guessed. Null while the favorites are hidden.
     */
    static String manualKeyFor(String itemId) {
        final String own = Favorites.recipeOf(itemId);
        if (own != null || !codechicken.nei.NEIConfig.FAVORITE_ANY_RESULT.getAsBoolean()) return own;
        final ItemEntry entry = ItemList.find(itemId);
        if (entry == null) return null;
        String found = null;
        for (RecipeView v : RecipeIndex.makersOf(entry.stack.getItem())) {
            final String k = key(v);
            if (Favorites.itemOf(k) == null || k.equals(found)) continue;
            if (found != null) return null; // two favorited recipes make it: not guessed (Shift + F on its slot in the recipe picks one)
            found = k;
        }
        return found;
    }

    /** NEI's {@code getFavorite}: the manual favorite of an item, else the generated one. */
    static String favoriteKeyFor(String itemId) {
        final String manual = manualKeyFor(itemId);
        return manual != null ? manual : generatedKeyFor(itemId);
    }

    // ---- generated favorites (NEI's generateSingleRecipeFavorites) ----

    private static Map<String, String> generated = new java.util.HashMap<>();
    private static int generatedStamp = -1;

    /**
     * NEI's {@code getGeneratedFavorite}: with the option on, the one recipe of an item that exactly one recipe makes.
     * Computed lazily per item on demand so hovering an item never stalls the client thread over the whole item list.
     */
    static String generatedKeyFor(String itemId) {
        if (!codechicken.nei.NEIConfig.FAVORITES_ENABLED.getAsBoolean()
                || !codechicken.nei.NEIConfig.FAVORITE_GENERATE.getAsBoolean()) {
            return null;
        }
        final int stamp = RecipeIndex.revision() * 31 + ItemList.totalCount();
        if (stamp != generatedStamp) {
            generatedStamp = stamp;
            generated.clear();
        }
        String found = generated.get(itemId);
        if (found == null && !generated.containsKey(itemId)) {
            if (ItemList.listed(itemId)) {
                final ItemEntry entry = ItemList.find(itemId);
                if (entry != null) {
                    final List<RecipeView> recipes = RecipeIndex.makersOf(entry.stack.getItem());
                    if (recipes.size() == 1) found = key(recipes.get(0));
                }
            }
            generated.put(itemId, found);
        }
        return found;
    }

    /** Whether this recipe is the favorite of that item. */
    static boolean isFavoriteFor(RecipeView view, String itemId) {
        return key(view).equals(Favorites.recipeOf(itemId));
    }

    /** NEI's {@code GuiFavoriteButton#toggleFavorite} with a chosen result (the mouse wheel over the heart picks it). */
    static void toggleFavorite(RecipeView view, String itemId) {
        if (itemId == null) {
            toggleFavorite(view);
            return;
        }
        setFavorite(itemId, isFavoriteFor(view, itemId) ? null : key(view));
    }

    /** {@link Favorites#set} for a mark the player made or took away, which other mods hear about. */
    private static void setFavorite(String itemId, String recipeKey) {
        Favorites.set(itemId, recipeKey);
        final ItemEntry entry = ItemList.find(itemId);
        ApiHooks.did(recipeKey == null ? codechicken.nei.api.ItemAction.Type.UNFAVORITE
                : codechicken.nei.api.ItemAction.Type.FAVORITE, entry == null ? ItemStack.EMPTY : entry.stack);
    }

    static boolean isFavorite(RecipeView view) {
        return Favorites.itemOf(key(view)) != null;
    }

    /** NEI's {@code GuiFavoriteButton#toggleFavorite}. */
    static void toggleFavorite(RecipeView view) {
        final String item = favoriteItem(view);
        if (item == null) return;
        setFavorite(item, isFavorite(view) ? null : key(view));
    }

    /** Key of a manual favorite item (NEI's FAVORITE_ITEM recipe id): the item is preferred in trees, no recipe. */
    static final String FAV_ITEM = "favorite_item:";

    /** The recipe an item's favorite points to (NEI's {@code FavoriteRecipes#getFavorite}), or null (none, or a favorite item). */
    static RecipeView favoriteView(ItemStack stack) {
        if (stack.isEmpty() || !codechicken.nei.NEIConfig.FAVORITES_ENABLED.getAsBoolean()) return null;
        final String itemId = codechicken.nei.item.FluidDisplay.idOf(stack);
        final String key = Favorites.recipeOf(itemId);
        if (key == null || key.startsWith(FAV_ITEM)) return null;
        return resolveCached(itemId, key);
    }

    private static String lastResolved;
    private static RecipeView lastView;
    private static int lastRevision = -1;

    /** {@link #resolve} for tooltips: the same item is asked every frame, so the last answer is kept. */
    static RecipeView resolveCached(String itemId, String key) {
        final String k = itemId + "|" + key;
        if (!k.equals(lastResolved) || lastRevision != RecipeIndex.revision()) {
            lastResolved = k;
            lastRevision = RecipeIndex.revision();
            lastView = resolve(itemId, key);
        }
        return lastView;
    }

    private static final Map<String, ItemStack> ICONS = new java.util.HashMap<>();
    private static int iconsRevision = -1;

    /**
     * The icon of a bookmarked recipe's type (NEI's handler icon): the machine that makes it, as the recipe window's tab
     * shows it, or empty when the recipe is not found (then NEI falls back to the R marker).
     */
    static ItemStack handlerIcon(String itemId, String recipeKey) {
        if (iconsRevision != RecipeIndex.revision()) {
            ICONS.clear();
            iconsRevision = RecipeIndex.revision();
        }
        return ICONS.computeIfAbsent(itemId + "|" + recipeKey, k -> {
            final RecipeView view = resolve(itemId, recipeKey);
            if (view == null) return ItemStack.EMPTY;
            if (!view.station().isEmpty()) return view.station();
            if (!view.stations().isEmpty()) return view.stations().get(0);
            final List<ItemStack> catalysts = codechicken.nei.api.API.catalystsFor(view.title());
            return catalysts.isEmpty() ? ItemStack.EMPTY : catalysts.get(0);
        });
    }

    /** NEI's {@code FavoriteRecipes#containsManual}: the item is a manual favorite (Shift + F over an alternative). */
    static boolean isFavoriteItem(String itemId) {
        final String current = Favorites.recipeOf(itemId);
        return current != null && current.startsWith(FAV_ITEM);
    }

    /** NEI's {@code FavoriteRecipes#toggleFavoriteItem}. */
    static void toggleFavoriteItem(String itemId) {
        final String current = Favorites.recipeOf(itemId);
        setFavorite(itemId, current != null && current.startsWith(FAV_ITEM) ? null : FAV_ITEM + itemId);
    }

    /** NEI's {@code bookmark.favorite} over an item: saves the tree of its favorite recipe. */
    static void saveFavoriteTree(String itemId) {
        final String key = favoriteKeyFor(itemId);
        final RecipeView view = key == null ? null : resolve(itemId, key);
        if (view != null) saveTree(view);
    }

    /** The recipe with this key that makes this item, or null. */
    static RecipeView resolve(String itemId, String key) {
        final ItemEntry entry = ItemList.find(itemId);
        if (entry == null) return null;
        for (RecipeView v : RecipeIndex.recipesFor(entry.stack.getItem())) if (key(v).equals(key)) return v;
        return null;
    }

    /**
     * NEI's {@code GuiFavoriteButton#getRecipesTree}: the recipe plus, level by level, the favorite recipe of each of
     * its ingredients, down to {@code inventory.favorites.depth} levels.
     */
    static List<RecipeSpec> tree(RecipeView main) {
        final Map<SlotView, String> chosen = new IdentityHashMap<>();
        final Set<String> items = new HashSet<>();
        final List<RecipeView> result = new ArrayList<>();
        final Map<RecipeView, String> lead = new IdentityHashMap<>(); // sub-recipe -> the result its parent needs
        List<RecipeView> loop = new ArrayList<>();
        loop.add(main);
        result.add(main);
        int depth = treeDepth();

        while (!loop.isEmpty() && depth-- >= 0) {
            final List<RecipeView> next = new ArrayList<>();

            for (RecipeView view : loop) {
                for (SlotView slot : view.slots()) {
                    if (!isIngredient(slot)) continue;
                    final List<String> perms = optionIds(slot);
                    if (perms.isEmpty()) continue;

                    String stack = perms.stream().filter(items::contains).findFirst().orElse(null);

                    if (stack == null) {
                        stack = perms.get(0);
                        // NEI: the manual favorite of the item or of one of its alternatives first, then the generated ones
                        String recipeKey = manualKeyFor(stack);
                        if (recipeKey == null) {
                            for (String perm : perms) {
                                if ((recipeKey = manualKeyFor(perm)) != null) {
                                    stack = perm;
                                    break;
                                }
                            }
                        }
                        if (recipeKey == null) recipeKey = generatedKeyFor(stack);
                        if (recipeKey == null) {
                            for (String perm : perms) {
                                if ((recipeKey = generatedKeyFor(perm)) != null) {
                                    stack = perm;
                                    break;
                                }
                            }
                        }

                        final RecipeView recipe = recipeKey == null ? null : resolve(stack, recipeKey);
                        if (recipe == null) {
                            // a favorite item has no recipe but is still the one to use
                            if (recipeKey == null || !recipeKey.startsWith(FAV_ITEM)) stack = null;
                        } else {
                            items.add(stack);
                            if (depth >= 0) {
                                lead.put(recipe, stack);
                                result.add(recipe);
                                next.add(recipe);
                            }
                        }
                    }

                    if (stack != null) chosen.put(slot, stack);
                }
            }
            loop = next;
        }

        final List<RecipeSpec> specs = new ArrayList<>();
        for (RecipeView v : result) specs.add(lead.containsKey(v) ? leadSpec(v, chosen, lead.get(v)) : spec(v, chosen, null));
        return specs;
    }

    /** Shift + bookmark key on the heart: saves the recipe tree as a new crafting chain group. Returns its id, or -1. */
    static int saveTree(RecipeView view) {
        return Bookmarks.addRecipeTree(tree(view));
    }
}
