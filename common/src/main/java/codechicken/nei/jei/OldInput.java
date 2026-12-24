package codechicken.nei.jei;

import java.lang.reflect.Field;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import codechicken.nei.NotEnoughItems;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.inputs.IJeiGuiEventListener;
import mezz.jei.api.gui.inputs.IJeiInputHandler;
import mezz.jei.api.gui.inputs.IJeiUserInput;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.client.gui.navigation.ScreenRectangle;

/**
 * Clicks and keys over a recipe of JEI 15 and 19. Their layout answers yes to every press inside the recipe, whether or not
 * a handler wants it, so this asks the handlers one by one, as JEI's own window does.
 */
final class OldInput {

    private static boolean looked;
    private static Field handlers;
    private static Field listeners;

    private OldInput() {}

    /** Screen coordinates. True if one of the category's handlers took the input. */
    static <T> boolean handle(IRecipeLayoutDrawable<T> layout, T recipe, double mx, double my, IJeiUserInput input) {
        if (!layout.isMouseOver(mx, my)) return false;
        final double x = mx - layout.getRect().getX();
        final double y = my - layout.getRect().getY();
        final Object all = layout.getInputHandler();
        for (Object h : list(all, true)) {
            if (!(h instanceof IJeiInputHandler handler)) continue;
            final ScreenRectangle area = handler.getArea();
            if (inside(area, x, y) && handler.handleInput(x - area.left(), y - area.top(), input)) return true;
        }
        for (Object l : list(all, false)) {
            if (!(l instanceof IJeiGuiEventListener listener)) continue;
            final ScreenRectangle area = listener.getArea();
            if (inside(area, x, y) && listen(listener, x - area.left(), y - area.top(), input)) return true;
        }
        // IRecipeCategory.handleInput, older than the handlers: after the slots, and a click when the button is let go
        final IRecipeCategory<T> category = layout.getRecipeCategory();
        if (!OWN_INPUT.get(category.getClass()) || layout.getSlotUnderMouse(mx, my).isPresent()) return false;
        return input.isSimulate() || categoryInput(category, recipe, x, y, input.getKey());
    }

    @SuppressWarnings("removal")
    private static <T> boolean categoryInput(IRecipeCategory<T> category, T recipe, double x, double y, InputConstants.Key key) {
        return category.handleInput(recipe, x, y, key);
    }

    /** Whether the category class has a handleInput of its own. */
    private static final ClassValue<Boolean> OWN_INPUT = new ClassValue<>() {

        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("handleInput", Object.class, double.class, double.class, InputConstants.Key.class)
                        .getDeclaringClass() != IRecipeCategory.class;
            } catch (NoSuchMethodException | LinkageError e) {
                return false;
            }
        }
    };

    private static boolean listen(IJeiGuiEventListener listener, double x, double y, IJeiUserInput input) {
        final InputConstants.Key key = input.getKey();
        if (key.getType() == InputConstants.Type.MOUSE) {
            return input.isSimulate() ? listener.mouseClicked(x, y, key.getValue()) : listener.mouseReleased(x, y, key.getValue());
        }
        return key.getType() == InputConstants.Type.KEYSYM && !input.isSimulate()
                && listener.keyPressed(x, y, key.getValue(), 0, input.getModifiers());
    }

    private static boolean inside(ScreenRectangle area, double x, double y) {
        return x >= area.left() && x < area.right() && y >= area.top() && y < area.bottom();
    }

    /** The two lists in JEI's handler for a whole recipe. JEI has no way to ask for them. Client thread. */
    private static List<?> list(Object all, boolean input) {
        if (!looked) {
            looked = true;
            try {
                handlers = all.getClass().getDeclaredField("inputHandlers");
                listeners = all.getClass().getDeclaredField("guiEventListeners");
                handlers.setAccessible(true);
                listeners.setAccessible(true);
            } catch (ReflectiveOperationException | RuntimeException e) {
                handlers = null;
                listeners = null;
                NotEnoughItems.LOGGER.warn("NEI can't pass clicks on to the recipes of this JEI: {}", e.toString());
            }
        }
        final Field field = input ? handlers : listeners;
        try {
            return field != null && field.get(all) instanceof List<?> list ? List.copyOf(list) : List.of();
        } catch (IllegalAccessException e) {
            return List.of();
        }
    }
}
