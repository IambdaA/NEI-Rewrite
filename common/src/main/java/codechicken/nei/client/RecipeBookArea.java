package codechicken.nei.client;

import java.util.List;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;

/**
 * Where the game's own recipe book is on the screen. JEI's library reports the same area, but NEI must know it when that
 * library is not there or still loading: the bookmark panel lies in the same place and would take the clicks.
 */
final class RecipeBookArea {

    private RecipeBookArea() {}

    private static final int W = RecipeBookComponent.IMAGE_WIDTH, H = RecipeBookComponent.IMAGE_HEIGHT;
    /** How far left of the center it opens (the game's own constant is private). */
    private static final int SHIFT = 86;
    /** On a narrower screen the book opens in the center, over the window. */
    private static final int NARROW = 379;
    /** The tabs on its left edge: how far they stick out, the height of one, and the most a book has.
     * A book with fewer tabs keeps the same room free: which ones show is private to the game. */
    private static final int TAB_OUT = 30, TAB_H = 27, TABS = 5;

    /** The open book and its tabs, each {@code {x, y, w, h}}; empty when the screen has no open recipe book. */
    static List<int[]> of(Screen screen) {
        return open(screen) ? rects(screen.width, screen.height) : List.of();
    }

    static List<int[]> rects(int width, int height) {
        final int x = (width - W) / 2 - (width < NARROW ? 0 : SHIFT);
        final int y = (height - H) / 2;
        return List.of(new int[] { x, y, W, H }, new int[] { x - TAB_OUT, y + 3, TAB_OUT, TABS * TAB_H });
    }

    private static boolean open(Screen screen) {
        // a mod's screen may have no book to give
        return screen instanceof RecipeUpdateListener holder && holder.getRecipeBookComponent() != null
                && holder.getRecipeBookComponent().isVisible();
    }
}
