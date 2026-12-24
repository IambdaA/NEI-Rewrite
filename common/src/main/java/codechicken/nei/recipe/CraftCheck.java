package codechicken.nei.recipe;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The "can I craft this from my inventory" test of NEI's craftables panel ({@code existsIngredients}), on plain ids. */
public final class CraftCheck {

    /** One ingredient slot: any of {@code options}, {@code count} of it. */
    public record Need(List<String> options, int count) {}

    private CraftCheck() {}

    /** True if every ingredient can be taken from the inventory, each item used up as it is taken. */
    public static boolean craftable(List<Need> needs, Map<String, Integer> inventory) {
        if (needs.isEmpty() || inventory.isEmpty()) return false;

        // Fast zero-allocation pre-check: reject before copying the inventory map if any slot cannot be satisfied.
        for (int i = 0, n = needs.size(); i < n; i++) {
            final Need need = needs.get(i);
            final List<String> opts = need.options();
            final int count = need.count();
            boolean any = false;
            for (int j = 0, m = opts.size(); j < m; j++) {
                final Integer have = inventory.get(opts.get(j));
                if (have != null && have >= count) {
                    any = true;
                    break;
                }
            }
            if (!any) return false;
        }
        if (needs.size() == 1) return true;

        final Map<String, Integer> left = new HashMap<>(inventory);
        for (int i = 0, n = needs.size(); i < n; i++) {
            final Need need = needs.get(i);
            final List<String> opts = need.options();
            final int count = need.count();
            String used = null;
            for (int j = 0, m = opts.size(); j < m; j++) {
                final String option = opts.get(j);
                final Integer have = left.get(option);
                if (have != null && have >= count) {
                    used = option;
                    break;
                }
            }
            if (used == null) return false;
            left.put(used, left.get(used) - count);
        }
        return true;
    }
}
