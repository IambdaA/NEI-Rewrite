package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import codechicken.nei.api.RecipeTab;
import codechicken.nei.recipe.RecipeIndex;
import codechicken.nei.recipe.RecipeSources;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.TabOrder;
import net.minecraft.core.registries.BuiltInRegistries;

/** The recipe window's tabs as {@code API.getRecipeTabs} names them, and the order and hidden tabs a mod set. Client thread only. */
public final class RecipeTabs {

    private RecipeTabs() {}

    private static List<String> first = List.of();
    private static Set<String> hidden = Set.of();

    private static final Map<String, String> IDS = new HashMap<>();
    private static int idsRevision = -1;
    /** The answer of {@link #all}: working it out reads every recipe. */
    private static List<RecipeTab> all;
    private static int allRevision;

    /** The id of the tab this recipe is in (see {@link RecipeTab#id()}). */
    static String idOf(RecipeView view) {
        if (idsRevision != RecipeIndex.revision()) {
            IDS.clear();
            idsRevision = RecipeIndex.revision();
        }
        return IDS.computeIfAbsent(view.title(), title -> makeId(view));
    }

    private static String makeId(RecipeView view) {
        final String title = view.title();
        final String own = switch (title) {
            case "Shaped Crafting" -> "nei:shaped_crafting";
            case "Shapeless Crafting" -> "nei:shapeless_crafting";
            case "Stonecutting" -> "nei:stonecutting";
            case "Smithing" -> "nei:smithing";
            case "Recipe" -> "nei:recipe";
            default -> null;
        };
        if (own != null) return own;
        final String uid = RecipeSources.typeIdOf(title);
        if (uid != null) return uid;
        if (!view.station().isEmpty() && title.equals(view.station().getHoverName().getString())) { // RecipeConverter's furnaces
            final var key = BuiltInRegistries.ITEM.getKey(view.station().getItem());
            return "nei:station/" + key.getNamespace() + "/" + key.getPath();
        }
        return "title:" + title;
    }

    /** Every tab NEI has recipes for, in the order it lists the recipes, tag pages last. */
    public static List<RecipeTab> all() {
        if (all != null && allRevision == RecipeIndex.revision()) return all;
        final int revision = RecipeIndex.revision();
        final Map<String, RecipeView> byTitle = new LinkedHashMap<>();
        for (RecipeView v : RecipeIndex.allViews()) byTitle.putIfAbsent(v.title(), v);
        final List<RecipeTab> out = new ArrayList<>();
        final List<RecipeTab> last = new ArrayList<>();
        for (RecipeView v : byTitle.values()) {
            (RecipeSources.lastTab(v) ? last : out).add(new RecipeTab(idOf(v), RecipeView.displayTitle(v.title())));
        }
        out.addAll(last);
        final List<RecipeTab> tabs = List.copyOf(out);
        if (tabs.isEmpty()) return tabs; // still loading: ask again
        all = tabs;
        allRevision = revision;
        return tabs;
    }

    public static void set(List<String> order, Collection<String> hide) {
        first = List.copyOf(order);
        hidden = Set.copyOf(hide);
    }

    /** The tabs of a lookup as the mod set them; {@code first} gives a tab's first recipe. */
    static <T> List<T> arrange(List<T> tabs, java.util.function.Function<T, RecipeView> firstOf) {
        return TabOrder.arrange(tabs, tab -> idOf(firstOf.apply(tab)), first, hidden);
    }

    /** Mods set it while the game loads, which NeoForge does on several threads. */
    private static final Map<String, Integer> MAX_PER_PAGE = new java.util.concurrent.ConcurrentHashMap<>();

    /** {@code API.setMaxRecipesPerPage}. */
    public static void setMaxPerPage(String tab, int most) {
        if (most < 1) MAX_PER_PAGE.remove(tab);
        else MAX_PER_PAGE.put(tab, most);
    }

    static int maxPerPage(RecipeView view) {
        return MAX_PER_PAGE.isEmpty() ? Integer.MAX_VALUE : MAX_PER_PAGE.getOrDefault(idOf(view), Integer.MAX_VALUE);
    }

    static boolean hidesAny() {
        return !hidden.isEmpty();
    }

    /** Whether a lookup that found these recipes has a tab left to show. */
    static boolean anyShown(List<RecipeView> views) {
        for (RecipeView v : views) if (!hidden.contains(idOf(v))) return true;
        return false;
    }
}
