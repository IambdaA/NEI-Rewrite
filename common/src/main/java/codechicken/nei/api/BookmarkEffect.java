package codechicken.nei.api;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/**
 * Draws over a bookmark the player has just added, for example a heart that beats once. Register with
 * {@link API#addBookmarkEffect}. Called on the client thread, every frame, for two seconds after the bookmark is added,
 * while the bookmark panel shows it.
 */
@FunctionalInterface
public interface BookmarkEffect {

    /**
     * @param stack what the bookmark shows; don't change it
     * @param x     left edge of the bookmark's slot on the screen
     * @param y     top edge of the slot
     * @param size  the slot's width and height
     * @param age   milliseconds since the player added the bookmark
     */
    void draw(GuiGraphicsExtractor g, ItemStack stack, int x, int y, int size, long age);
}
