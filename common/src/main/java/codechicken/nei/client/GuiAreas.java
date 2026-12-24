package codechicken.nei.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/**
 * The rectangles of an inventory screen that other mods draw into: the sidebar buttons of FTB Quests and FTB Library, a
 * recipe book, the potion effect boxes, the buttons other mods add beside the inventory. The item panels and the bookmark
 * panel leave the slots under them empty.
 *
 * Four sources, merged once per frame by {@link #refresh}:
 * <ul>
 * <li>the exclusion areas that mods register with JEI (the way JEI's own overlay keeps away from them), read through
 * {@link #setProvider} from the JEI plugin;</li>
 * <li>the game's recipe book ({@link RecipeBookArea}), when JEI did not report it;</li>
 * <li>the potion effect boxes ({@link EffectAreas}, which the option "Ignore potion effect overlap" switches off);</li>
 * <li>visible widgets of the screen that lie (partly) outside the inventory window, for mods that add buttons but register
 * no area.</li>
 * </ul>
 * Each area is {@code {x, y, w, h}} in screen coordinates.
 */
public final class GuiAreas {

    private GuiAreas() {}

    private static volatile Function<Screen, List<int[]>> provider = screen -> List.of();
    private static List<int[]> areas = List.of();
    private static boolean warned;
    private static Object lastScreen;
    private static int lastW, lastH, lastLeft, lastTop;
    private static Object lastOverlay;
    private static boolean lastIgnoreEffects;
    private static List<int[]> lastEffects;
    private static long lastTick = Long.MIN_VALUE;

    /** Source of the areas that mods register with JEI; set when JEI's runtime is available. */
    public static void setProvider(Function<Screen, List<int[]>> source) {
        provider = source;
        lastScreen = null;
    }

    public static void clearProvider() {
        provider = screen -> List.of();
        lastScreen = null;
    }

    /** Collects this frame's areas (cached per client tick when screen, bounds, overlay, and effects are unchanged). */
    static void refresh(AbstractContainerScreen<?> screen) {
        final int guiLeft = Frame.left(screen);
        final int guiTop = Frame.top(screen);
        final RecipeOverlay recipes = NEIClientEvents.overlayFor(screen);
        final boolean ignoreEffects = codechicken.nei.NEIConfig.IGNORE_POTION_OVERLAP.getAsBoolean();
        final List<int[]> curEffects = EffectAreas.current();
        final var level = net.minecraft.client.Minecraft.getInstance().level;
        final long tick = level != null ? level.getGameTime() : Long.MIN_VALUE + 1;
        if (tick == lastTick && screen == lastScreen && screen.width == lastW && screen.height == lastH
                && guiLeft == lastLeft && guiTop == lastTop && recipes == lastOverlay
                && ignoreEffects == lastIgnoreEffects && curEffects == lastEffects) {
            return;
        }
        lastTick = tick;
        lastScreen = screen;
        lastW = screen.width;
        lastH = screen.height;
        lastLeft = guiLeft;
        lastTop = guiTop;
        lastOverlay = recipes;
        lastIgnoreEffects = ignoreEffects;
        lastEffects = curEffects;

        final List<int[]> out = new ArrayList<>(curEffects);
        try {
            final List<int[]> effects = ignoreEffects ? EffectAreas.boxes() : List.of();
            for (int[] a : reported(screen)) {
                // JEI draws the potion boxes itself; with the option on they are not an obstacle for NEI's panels either
                if (ignoreEffects && isEffectBox(effects, a)) continue;
                add(out, a);
            }
            recipeBook(screen, out);
            widgets(screen, out);
            // as NEI's hideItemPanelSlot: the item panel's slots under the recipe window's sort buttons are left out
            if (recipes != null) add(out, recipes.optionsArea());
            // FTB Library's sidebar buttons go beside the inventory when there is room (SidebarMover)
            SidebarMover.relocate(screen, out);
        } catch (RuntimeException | LinkageError e) {
            warn(e); // the panels must stay up
        }
        if (!same(areas, out)) {
            areas = out;
        }
    }

    /** The areas registered with JEI; none when a mod's handler fails, so that the other sources still count. */
    private static List<int[]> reported(Screen screen) {
        try {
            return provider.apply(screen);
        } catch (RuntimeException | LinkageError e) {
            warn(e);
            return List.of();
        }
    }

    private static void warn(Throwable e) {
        if (warned) return;
        warned = true;
        codechicken.nei.NotEnoughItems.LOGGER.warn("NEI could not read the GUI areas of other mods: {}", e.toString());
    }

    /** Adds the open recipe book. JEI reports it with exactly the tabs that show, so its answer is kept when there is one. */
    private static void recipeBook(Screen screen, List<int[]> out) {
        final List<int[]> book = RecipeBookArea.of(screen);
        if (book.isEmpty()) return;
        for (int[] a : out) if (java.util.Arrays.equals(a, book.get(0))) return;
        for (int[] a : book) add(out, a);
    }

    private static boolean same(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!java.util.Arrays.equals(a.get(i), b.get(i))) return false;
        return true;
    }

    /** The areas found by the latest {@link #refresh}. */
    static List<int[]> current() {
        return areas;
    }

    private static boolean isEffectBox(List<int[]> boxes, int[] a) {
        for (int[] b : boxes) if (a[0] == b[0] && a[1] == b[1] && a[3] == b[3]) return true;
        return false;
    }

    private static void add(List<int[]> out, int[] a) {
        if (a[2] <= 0 || a[3] <= 0) return;
        for (int[] b : out) if (b[0] == a[0] && b[1] == a[1] && b[2] == a[2] && b[3] == a[3]) return;
        out.add(a);
    }

    /** Visible widgets that stick out of the inventory window; ones that cover half the screen are overlays, not buttons. */
    private static void widgets(AbstractContainerScreen<?> screen, List<int[]> out) {
        final int left = Frame.left(screen);
        final int top = Frame.top(screen);
        final int right = left + Frame.width(screen);
        final int bottom = top + Frame.height(screen);
        for (GuiEventListener child : screen.children()) {
            if (!(child instanceof AbstractWidget w) || !widgetVisible(w)) continue;
            final int x = w.getX();
            final int y = w.getY();
            final int width = w.getWidth();
            final int height = w.getHeight();
            if (width <= 0 || height <= 0) continue;
            if (x >= left && y >= top && x + width <= right && y + height <= bottom) continue; // the window's own widgets
            if ((long) width * height * 2 > (long) screen.width * screen.height) continue;
            add(out, new int[] { x, y, width, height });
        }
    }

    /** True if the point is inside one of the areas. */
    static boolean contains(double mx, double my) {
        for (int[] a : areas) {
            if (mx >= a[0] && mx < a[0] + a[2] && my >= a[1] && my < a[1] + a[3]) return true;
        }
        return false;
    }

    private static boolean widgetVisible(AbstractWidget w) {
        return w.visible;
    }
}
