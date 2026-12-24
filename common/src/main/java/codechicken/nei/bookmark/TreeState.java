package codechicken.nei.bookmark;

import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/**
 * What the crafting tree window remembers about one bookmark group between openings: where the camera was, which boxes
 * are collapsed, and the toolbar toggles. Plain Java. Ported from GTNH NEI's {@code CraftingTreeState}. As there, the
 * toggles are saved and shared by all groups: a tree opens with what the toolbar was last left at. NEI saves them per
 * world, here they are in the settings file.
 */
public final class TreeState {

    /** The toolbar's collapse button cycles through these. */
    public enum CollapseMode {
        /** Everything open. */
        EXPANDED,
        /** Boxes that have nothing left to craft below them are closed. */
        SMART,
        /** Everything below the roots is closed. */
        ALL
    }

    private static final Map<BookmarkGrid.Group, TreeState> GROUP_STATES = new WeakHashMap<>();

    /** Puts the saved toolbar toggles into a state. The client sets it. */
    public static Consumer<TreeState> loadToggles = state -> {};

    public CollapseMode collapseMode = CollapseMode.EXPANDED;
    public boolean useInventorySnapshot;

    /** The stats panel under the tree and which of its sections show (NEI: {@code visibleStatsSections}). */
    public boolean statsVisible = true;
    public final Set<TreeStats.Section> statsSections = EnumSet.allOf(TreeStats.Section.class);

    public boolean initialized;
    public final TreeCamera camera = new TreeCamera();
    /** Boxes (by their bookmark item) whose children are hidden. */
    public final Set<BookmarkGrid.Item> collapsedItems = Collections.newSetFromMap(new IdentityHashMap<>());

    public void toggleUseInventorySnapshot() {
        useInventorySnapshot = !useInventorySnapshot;
    }

    public void toggleStatsSection(TreeStats.Section section) {
        if (!statsSections.remove(section)) statsSections.add(section);
    }

    public void cycleCollapseMode() {
        final CollapseMode[] modes = CollapseMode.values();
        collapseMode = modes[(collapseMode.ordinal() + 1) % modes.length];
    }

    /** The sections that show, one bit for each. */
    public int statsMask() {
        int mask = 0;
        for (TreeStats.Section section : statsSections) mask |= 1 << section.ordinal();
        return mask;
    }

    public void setStatsMask(int mask) {
        statsSections.clear();
        for (TreeStats.Section section : TreeStats.Section.values()) {
            if ((mask & 1 << section.ordinal()) != 0) statsSections.add(section);
        }
    }

    public static TreeState of(BookmarkGrid.Group group) {
        return GROUP_STATES.computeIfAbsent(group, g -> {
            final TreeState state = new TreeState();
            loadToggles.accept(state); // also for a mod that asks before the tree was opened
            return state;
        });
    }
}
