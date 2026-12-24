package codechicken.nei.api;

import net.minecraft.client.gui.screens.Screen;

/** Asked when the player presses NEI's "pull items" key over a group of bookmarks ({@link API#addPullKey}). */
@FunctionalInterface
public interface PullKey {

    /**
     * @param screen      the open screen; it need not be one NEI can pull from
     * @param group       the group whose strip the mouse is on, or the default group (id 0) over the page label
     * @param missingOnly true with Shift held: only what the inventory lacks
     * @return true when the mod handled it, so NEI does nothing
     */
    boolean onPull(Screen screen, BookmarkGroupId group, boolean missingOnly);
}
