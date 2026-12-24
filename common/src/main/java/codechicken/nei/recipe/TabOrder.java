package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** How {@code API.setRecipeTabs} arranges the recipe window's tabs. Plain Java, so it is tested without the game. */
public final class TabOrder {

    private TabOrder() {}

    /**
     * The tabs named in {@code first} in that order, then the others as they were; the ones in {@code hidden} are left out,
     * also when {@code first} names them. Ids that no tab has are skipped.
     */
    public static <T> List<T> arrange(List<T> tabs, Function<T, String> idOf, List<String> first, Set<String> hidden) {
        if (first.isEmpty() && hidden.isEmpty()) return tabs;
        final List<T> named = new ArrayList<>();
        final List<T> rest = new ArrayList<>();
        final List<Integer> at = new ArrayList<>();
        for (T tab : tabs) {
            final String id = idOf.apply(tab);
            if (hidden.contains(id)) continue;
            final int index = first.indexOf(id);
            if (index < 0) {
                rest.add(tab);
                continue;
            }
            int pos = 0; // tabs with the same id keep their order
            while (pos < at.size() && at.get(pos) <= index) pos++;
            at.add(pos, index);
            named.add(pos, tab);
        }
        named.addAll(rest);
        return named;
    }
}
