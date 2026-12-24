package codechicken.nei.item;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;

/** The grouping step of NEI's collapsible items, on plain lists so it can be tested without the game. */
public final class ItemGroups {

    private ItemGroups() {}

    /** The item list after grouping: what is shown, and which shown slot belongs to which group. */
    public static final class Arranged<T> {

        public final List<T> shown = new ArrayList<>();
        /** Shown position to group index, or -1 (primitive array to avoid per-slot boxing every frame). */
        public int[] groupOf = new int[0];
        /** Group index to all of its items (also those not shown). */
        public final Map<Integer, List<T>> members = new LinkedHashMap<>();
        /** Only one group is in the list and nothing else: it is shown open and cannot be collapsed. */
        public boolean forceExpand;

        public int groupAt(int index) {
            return index >= 0 && index < groupOf.length ? groupOf[index] : -1;
        }
    }

    /**
     * NEI's {@code ItemsPanelGrid#refresh}: a collapsed group shows its first item, an expanded one all of its items
     * next to each other.
     *
     * @param groupOf group index of an item, or -1
     */
    public static <T> Arranged<T> arrange(List<T> items, ToIntFunction<T> groupOf, IntPredicate expanded) {
        final Arranged<T> out = new Arranged<>();
        final Set<Integer> emitted = new HashSet<>();
        boolean outside = false;
        final int n = items.size();
        final int[] itemGroup = new int[n];

        for (int i = 0; i < n; i++) {
            final T item = items.get(i);
            final int g = groupOf.applyAsInt(item);
            itemGroup[i] = g;
            if (g < 0) outside = true;
            else out.members.computeIfAbsent(g, k -> new ArrayList<>()).add(item);
        }

        // opens by itself when nothing but one group is listed
        if (!outside && out.members.size() == 1) {
            final int g = out.members.keySet().iterator().next();
            out.shown.addAll(items);
            out.groupOf = new int[n];
            Arrays.fill(out.groupOf, g);
            out.forceExpand = true;
            return out;
        }

        final int[] groups = new int[n];
        int len = 0;
        for (int i = 0; i < n; i++) {
            final int g = itemGroup[i];
            if (g < 0) {
                groups[len++] = -1;
                out.shown.add(items.get(i));
            } else if (emitted.add(g)) {
                final List<T> all = out.members.get(g);
                if (expanded.test(g)) {
                    for (T member : all) {
                        groups[len++] = g;
                        out.shown.add(member);
                    }
                } else {
                    groups[len++] = g;
                    out.shown.add(items.get(i));
                }
            }
        }
        out.groupOf = len == groups.length ? groups : Arrays.copyOf(groups, len);
        return out;
    }
}
