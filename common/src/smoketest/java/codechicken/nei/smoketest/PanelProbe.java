package codechicken.nei.smoketest;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * What a mod that shows recipes outside NEI's window does with {@code API.createRecipeDrawing}: the {@code api draw...}
 * commands and probes of {@link ApiProbe}, and a screen that draws the recipe the way such a mod would.
 */
final class PanelProbe {

    private PanelProbe() {}

    static Object drawing;
    static Object selection;

    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName("codechicken.nei.api." + name);
    }

    static Object selectionOf(String text) throws Exception {
        final String[] parts = text.split(",");
        final int[] picks = new int[parts.length];
        for (int i = 0; i < parts.length; i++) picks[i] = Integer.parseInt(parts[i].trim());
        return type("RecipeSelection").getMethod("of", int[].class).invoke(null, (Object) picks);
    }

    /** {@code current}: the selection the window shows for the saved recipe. */
    static String current(String storedId) throws Exception {
        final Object id = type("RecipeId").getMethod("parse", String.class).invoke(null, storedId);
        final Optional<?> info = (Optional<?>) Class.forName("codechicken.nei.api.API").getMethod("findRecipe", type("RecipeId")).invoke(null, id);
        if (info.isEmpty()) return "none";
        selection = Class.forName("codechicken.nei.api.API").getMethod("currentSelection", type("RecipeInfo")).invoke(null, info.get());
        return String.valueOf(selection);
    }

    static String make(String idText, Object sel) throws Exception {
        final Object id = type("RecipeId").getMethod("parse", String.class).invoke(null, idText);
        drawing = Class.forName("codechicken.nei.api.API").getMethod("createRecipeDrawing", type("RecipeId"), type("RecipeSelection"))
                .invoke(null, id, sel);
        return "drawing of " + idText + " with " + sel;
    }

    static Object ask(String method) throws Exception {
        return drawing == null ? "none" : type("RecipeDrawing").getMethod(method).invoke(drawing);
    }

    static String hover(int x, int y) throws Exception {
        if (drawing == null) return "none";
        final Optional<?> o = (Optional<?>) type("RecipeDrawing").getMethod("hoveredStack", int.class, int.class).invoke(drawing, x, y);
        if (o.isEmpty()) return "empty";
        return idOf((ItemStack) o.get());
    }

    static String jeiExpected = "none";

    /**
     * {@code jei}: the first recipe a JEI category draws that has an input with a choice, drawn with its second stack in
     * that slot. Returns the recipe's id, or "none".
     */
    static String jei() throws Exception {
        final Class<?> view = Class.forName("codechicken.nei.recipe.RecipeView");
        final List<?> all = (List<?>) Class.forName("codechicken.nei.recipe.RecipeIndex").getMethod("allViews").invoke(null);
        for (Object v : all) {
            if (view.getMethod("drawn").invoke(v) == null) continue;
            final Object id = Class.forName("codechicken.nei.client.ApiBridge").getMethod("idOf", view).invoke(null, v);
            final Optional<?> info = (Optional<?>) Class.forName("codechicken.nei.api.API").getMethod("findRecipe", type("RecipeId")).invoke(null, id);
            if (info.isEmpty()) continue;
            final List<?> inputs = (List<?>) type("RecipeInfo").getMethod("inputs").invoke(info.get());
            for (int i = 0; i < inputs.size(); i++) {
                final List<?> options = (List<?>) inputs.get(i);
                if (options.size() < 2) continue;
                final String first = idOf((ItemStack) options.get(0));
                final String second = idOf((ItemStack) options.get(1));
                if (first.equals(second)) continue;
                final int[] picks = new int[inputs.size()];
                picks[i] = 1;
                jeiExpected = second;
                make(String.valueOf(id), type("RecipeSelection").getMethod("of", int[].class).invoke(null, (Object) picks));
                return String.valueOf(id);
            }
        }
        return "none";
    }

    private static String idOf(ItemStack stack) throws Exception {
        return String.valueOf(Class.forName("codechicken.nei.item.FluidDisplay").getMethod("idOf", ItemStack.class).invoke(null, stack));
    }

    /** {@code jeipinned}: "ok" when the chosen stack shows somewhere in the drawing (looked for every 2 px), else what was wanted. */
    static String jeiPinned() throws Exception {
        if (drawing == null) return "none";
        final int w = (Integer) ask("width");
        final int h = (Integer) ask("height");
        final java.util.Set<String> seen = new java.util.TreeSet<>();
        for (int y = 0; y < h; y += 2) for (int x = 0; x < w; x += 2) {
            final String at = hover(x, y);
            if (!at.equals("empty")) seen.add(at);
        }
        return seen.contains(jeiExpected) ? "ok" : "wanted " + jeiExpected + ", saw " + seen;
    }

    static void openScreen() throws Exception {
        Class.forName("codechicken.nei.client.Screens").getMethod("open", Screen.class).invoke(null, new PanelScreen());
    }

    /** Draws the drawing twice on a grey panel: frozen (animation time 0) and half way through NEI's 48 tick arrow. */
    private static final class PanelScreen extends Screen {

        PanelScreen() {
            super(Component.literal("NEI recipe drawing probe"));
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
            if (drawing == null) return;
            try {
                final int w = (Integer) ask("width");
                final int h = (Integer) ask("height");
                g.fill(4, 4, 28 + w, 28 + 2 * h + 8, 0xFFC6C6C6);
                Method draw = null;
                for (Method m : type("RecipeDrawing").getMethods()) if (m.getName().equals("draw") && m.getParameterCount() == 4) draw = m;
                draw.invoke(drawing, g, 16, 16, 0f);
                draw.invoke(drawing, g, 16, 16 + h + 8, 24f);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
