package codechicken.nei.api;

import java.util.List;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * A button a mod adds to recipes in NEI's recipe window, drawn in the same 12 x 12 style as the "+" and the heart (GTNH
 * NEI's {@code RecipeOptionButton}). Register one with {@link API#addRecipeButton}. NEI asks it about every recipe it
 * draws, every frame, so all methods but {@link #onClick} must be quick and must not block.
 */
public interface RecipeButton {

    /** Whether the button appears on this recipe. */
    boolean shows(RecipeInfo recipe);

    /** The picture of the button, drawn about 12 pixels wide. An empty stack hides the button, unless it has a {@link #texture}. */
    default ItemStack icon(RecipeInfo recipe) {
        return ItemStack.EMPTY;
    }

    /**
     * A picture from a texture, drawn in the middle of the button instead of {@link #icon}; null to use the item.
     * {@code hovered}: the mouse is on the button (NEI's own icons turn yellow then).
     */
    default Texture texture(RecipeInfo recipe, boolean hovered) {
        return null;
    }

    /** False draws the button dark and keeps its clicks from {@link #onClick}. The tooltip still shows, to say why. */
    default boolean enabled(RecipeInfo recipe) {
        return true;
    }

    /**
     * A part of a texture file: {@code width} x {@code height} pixels at ({@code u}, {@code v}) of a file that is
     * {@code sheetWidth} x {@code sheetHeight}. The picture is multiplied with {@code color} (ARGB), so a white picture
     * takes that colour and 0xFFFFFFFF leaves it as it is.
     */
    record Texture(ResourceLocation file, int u, int v, int width, int height, int sheetWidth, int sheetHeight, int color) {

        /** A file that is one 8 x 8 picture. */
        public Texture(ResourceLocation file, int color) {
            this(file, 0, 0, 8, 8, 8, 8, color);
        }
    }

    /** The tooltip while the mouse is on the button; empty for none. */
    default List<Component> tooltip(RecipeInfo recipe) {
        return List.of();
    }

    /** The button was clicked: {@code mouseButton} 0 is left, 1 right. Runs on the client thread. */
    void onClick(RecipeInfo recipe, int mouseButton);
}
