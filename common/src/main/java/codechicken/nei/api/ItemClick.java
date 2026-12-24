package codechicken.nei.api;

import net.minecraft.client.gui.screens.Screen;

/** A click on an item in one of NEI's panels, offered to a mod before NEI acts on it. Register with {@link API#addItemClick}. */
@FunctionalInterface
public interface ItemClick {

    /**
     * A left or right click on an item in the item panel, the bookmarks, the history or the craftables. NEI would give the
     * item (cheat mode) or open its recipes or uses. It is not called while the cursor holds an item or a stack is dragged.
     *
     * @param screen the screen NEI's panels are on
     * @param item   what was clicked, and in which panel
     * @param button 0 left, 1 right
     * @return true when the mod handled the click; NEI then does nothing
     */
    boolean onClick(Screen screen, Hovered item, int button);
}
