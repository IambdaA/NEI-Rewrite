package codechicken.nei.api;

import java.util.List;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * A button a mod adds to NEI's bar at the bottom left of the screen, right of the wrench and the bookmarks button and
 * drawn like them (20 x 20). Register one with {@link API#addBarButton}. NEI asks it while it draws, so all
 * methods but {@link #onClick} must be quick.
 */
public interface BarButton {

    /** Whether the button appears on this screen. NEI only asks about screens it shows itself on. */
    default boolean shows(Screen screen) {
        return true;
    }

    /**
     * The picture, scaled to {@link #iconSize} in the middle of the button (at 12 x 12, a 24 x 24 picture is sharp at
     * GUI scale 2). Null leaves the button blank.
     */
    RecipeButton.Texture texture(Screen screen, boolean hovered);

    /**
     * The width and height the picture is drawn at, from 1 to 20. The default is 12; NEI's wrench and bookmarks
     * pictures are 16.
     */
    default int iconSize() {
        return 12;
    }

    /** The tooltip while the mouse is on the button; empty for none. */
    default List<Component> tooltip(Screen screen) {
        return List.of();
    }

    /** The button was clicked: {@code mouseButton} 0 is left, 1 right. Runs on the client thread; it may open another screen. */
    void onClick(Screen screen, int mouseButton);
}
