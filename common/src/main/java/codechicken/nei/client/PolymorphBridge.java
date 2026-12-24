package codechicken.nei.client;

import java.lang.reflect.Method;
import java.util.Optional;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.recipe.RecipeIndex;
import codechicken.nei.recipe.RecipeView;
import net.minecraft.client.gui.screens.Screen;

/**
 * Polymorph and Polymorph+ let the player choose between recipes with the same ingredients. After NEI fills a crafting grid it
 * makes that choice for the recipe it filled in, the way a click in Polymorph's own list does. Both mods share the package, and
 * NEI does not depend on either, so the calls go through reflection.
 */
final class PolymorphBridge {

    private PolymorphBridge() {}

    // the same class: Polymorph 0.49 on 1.20.1, then the later versions
    private static final String[] WIDGETS = { "com.illusivesoulworks.polymorph.client.recipe.RecipesWidget",
            "com.illusivesoulworks.polymorph.client.RecipesWidget" };

    private static boolean looked;
    /** {@code RecipesWidget.get()}: the widget of the open screen, if it has one. Null without the mod. */
    private static Method current;

    private static void look() {
        looked = true;
        for (String name : WIDGETS) {
            try {
                current = Class.forName(name).getMethod("get");
                return;
            } catch (ClassNotFoundException e) {
                // the other name, or no Polymorph
            } catch (NoSuchMethodException | LinkageError e) {
                failed(e);
                return;
            }
        }
    }

    private static boolean warned;

    private static void failed(Throwable e) {
        if (!warned) NotEnoughItems.LOGGER.warn("Polymorph's recipe choice can't be set by NEI: {}", e.toString());
        warned = true;
    }

    /**
     * Chooses this recipe, whose ingredients NEI has just put into this screen's grid. Not every recipe has an id. Polymorph
     * knows only the open screen, so a screen another mod keeps running beside it is left alone.
     */
    static void filled(Screen screen, RecipeView view) {
        if (!looked) look();
        if (current == null || screen != ApiHooks.current()) return;
        final Object id = RecipeIndex.craftingRecipeId(view);
        if (id == null) return;
        try {
            if (current.invoke(null) instanceof Optional<?> widget && widget.isPresent()) selectOn(widget.get(), id);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed(e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e);
        }
    }

    /** Calls the widget's {@code selectRecipe(id)}, whatever the id's class is named in this version. */
    static void selectOn(Object widget, Object id) throws ReflectiveOperationException {
        for (Method m : widget.getClass().getMethods()) {
            if (!m.getName().equals("selectRecipe") || m.getParameterCount() != 1 || !m.getParameterTypes()[0].isInstance(id)) continue;
            m.trySetAccessible();
            m.invoke(widget, id);
            return;
        }
        throw new NoSuchMethodException("selectRecipe(" + id.getClass().getSimpleName() + ") in " + widget.getClass().getName());
    }
}
