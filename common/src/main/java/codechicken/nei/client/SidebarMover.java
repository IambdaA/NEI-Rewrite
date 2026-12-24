package codechicken.nei.client;

import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/**
 * Moves the sidebar buttons of FTB Library (quests, teams, chunk map, claims, the FTB config button) from the top left
 * corner, where the cheat toolbar and the bookmark panel are, to the strip left of the inventory window, as GTNH's
 * ServerUtilities does with "INVENTORY_SIDE". The mod keeps drawing at the corner, so its one widget is taken off the
 * screen (its draw method on 1.20.1 ignores {@code visible}) and drawn here with the pose moved, with the mouse moved the
 * same way, and a click on the new place is passed on to it. The widget is found by its class name and used as a plain
 * widget. On 1.20.1, where FTB lays its buttons out in fixed rows of its groups, they are drawn two to a row, as in GTNH.
 *
 * A button block that would cover another mod's widget or area there (Curios, Trinkets, the potion boxes, areas mods
 * register with JEI) stays in its corner. The option "Move other mods' sidebar buttons" switches all of this off.
 */
final class SidebarMover {

    private static final String FTB_GROUP = "dev.ftb.mods.ftblibrary.sidebar.SidebarGroupGuiButton";
    /** Space between the buttons and the inventory window (GTNH: guiLeft - 18 for 16 pixel buttons). */
    private static final int GAP = 2;

    private SidebarMover() {}

    private static AbstractWidget widget;
    private static Screen widgetScreen;
    private static boolean detached;
    private static boolean moved;
    private static boolean failed;
    private static int dx;
    private static int dy;
    private static int[] target = new int[4];

    /**
     * Decides, once per frame, whether the buttons move, and fixes {@code areas} (this frame's areas of other mods): the
     * place they leave is dropped from it and the place they take is added.
     */
    static void relocate(AbstractContainerScreen<?> screen, List<int[]> areas) {
        final AbstractWidget w = NEIConfig.MOVE_SIDEBAR_BUTTONS.getAsBoolean() && !failed ? current(screen) : null;
        if (w == null) {
            restore();
            return;
        }
        final int ow = w.getWidth();
        final int oh = w.getHeight();
        if (ow <= 0 || oh <= 0 || ow >= 400) { // it has not drawn yet
            restore();
            return;
        }
        final int ox = w.getX();
        final int oy = w.getY();
        final int left = Frame.left(screen);
        final int top = Frame.top(screen);
        final int tx = left - GAP - ow;
        final int ty = top;
        boolean free = tx >= 0 && ty + oh <= screen.height;
        for (int i = 0; free && i < areas.size(); i++) {
            final int[] a = areas.get(i);
            if (a[0] == ox && a[1] == oy && a[2] == ow && a[3] == oh) continue; // the buttons' own place
            if (EffectAreas.hits(List.of(a), tx, ty, ow, oh)) free = false;
        }
        if (!free) {
            restore();
            return;
        }
        if (!detached && !detach(screen, w)) {
            failed = true; // the widget cannot be taken off this game's screen: leave the buttons where the mod puts them
            return;
        }
        widget = w;
        widgetScreen = screen;
        areas.removeIf(a -> a[0] == ox && a[1] == oy && a[2] == ow && a[3] == oh);
        areas.add(new int[] { tx, ty, ow, oh });
        dx = tx - ox;
        dy = ty - oy;
        target = new int[] { tx, ty, ow, oh };
        moved = true;
    }

    private static AbstractWidget current(Screen screen) {
        final AbstractWidget f = find(screen);
        if (f != null) { // on the screen: the first sight of it, or a new one after the screen was set up again
            if (f != widget) {
                widget = f;
                widgetScreen = screen;
                detached = false;
            }
            return f;
        }
        return widgetScreen == screen ? widget : null; // taken off the screen by detach()
    }

    private static AbstractWidget find(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget w && w.getClass().getName().equals(FTB_GROUP)) return w;
        }
        return null;
    }

    /** Gives the widget back to its screen. */
    private static void restore() {
        final Screen open = Minecraft.getInstance().screen;
        if (widget != null && detached && widgetScreen != null && open == widgetScreen) attach(widgetScreen, widget);
        widget = null;
        widgetScreen = null;
        detached = false;
        moved = false;
    }

    // The screen's own methods are protected before 1.21 and have other names in each loader's game files.
    private static final String[] REMOVE = { "removeWidget", "m_169411_", "method_37066" };
    private static final String[] ADD = { "addRenderableWidget", "m_142416_", "method_37063" };
    private static java.lang.reflect.Method removeMethod;
    private static java.lang.reflect.Method addMethod;
    private static boolean removeLookedUp;
    private static boolean addLookedUp;

    private static java.lang.reflect.Method screenMethod(String[] names) {
        for (String n : names) {
            try {
                final var m = Screen.class.getDeclaredMethod(n, GuiEventListener.class);
                m.setAccessible(true);
                return m;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // the next name
            }
        }
        return null;
    }

    private static boolean detach(Screen screen, AbstractWidget w) {
        if (!removeLookedUp) {
            removeMethod = screenMethod(REMOVE);
            removeLookedUp = true;
        }
        final var m = removeMethod;
        if (m == null) {
            NotEnoughItems.LOGGER.warn("NEI cannot move FTB Library's sidebar buttons: Screen has no removeWidget here");
            return false;
        }
        try {
            m.invoke(screen, w);
            detached = true;
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            NotEnoughItems.LOGGER.warn("NEI cannot move FTB Library's sidebar buttons: {}", e.toString());
            return false;
        }
    }

    private static void attach(Screen screen, AbstractWidget w) {
        if (!addLookedUp) {
            addMethod = screenMethod(ADD);
            addLookedUp = true;
        }
        final var m = addMethod;
        if (m == null) return;
        try {
            m.invoke(screen, w);
        } catch (ReflectiveOperationException | RuntimeException e) {
            NotEnoughItems.LOGGER.warn("NEI could not give FTB Library's sidebar buttons back to the screen: {}", e.toString());
        }
    }

    /** Draws the moved buttons; called early in the frame's last pass, so NEI's own tooltips stay on top. */
    static void draw(Screen screen, net.minecraft.client.gui.GuiGraphics g, int mx, int my, float partial) {
        if (!moved || widget == null || widgetScreen != screen) return;
        final Regroup regroup = Regroup.apply();
        try {
            g.pose().pushPose();
            g.pose().translate(dx, dy, 0);
            widget.render(g, mx - dx, my - dy, partial);
            g.pose().popPose();
            Gfx.layer(g); // clear high Z (e.g. FTB Library's Z=500) so later tooltips and panels aren't depth-culled
        } finally {
            regroup.undo();
        }
    }

    /** Whether the point is on the buttons' new place on this screen. */
    static boolean over(Screen screen, double mx, double my) {
        return moved && widget != null && widgetScreen == screen
                && mx >= target[0] && my >= target[1] && mx < target[0] + target[2] && my < target[1] + target[3];
    }

    /** A click on the buttons' new place goes to the widget; true when it took it. */
    static boolean click(ScreenEv event) {
        final Screen screen = event.getScreen();
        final double mx = event.getMouseX();
        final double my = event.getMouseY();
        if (!over(screen, mx, my)) return false;
        {
            return widget.mouseClicked(mx - dx, my - dy, event.getButton()) || true;
        }
    }

    /**
     * On 1.20.1 FTB Library lays its buttons out in rows, one row for each button group, which gives 3 wide and 2 tall. For
     * the one draw call the groups are swapped for rows of two (GTNH's sidebar is 2 wide), then put back. Anything that
     * goes wrong leaves the layout as the mod makes it.
     */
    private static final class Regroup {

        private static final Regroup NONE = new Regroup(null, null);
        private static boolean handlesReady;
        private static Object managerInstance;
        private static java.lang.reflect.Method managerGetGroups;
        private static java.lang.reflect.Method buttonVisible;
        private static Class<?> cachedGroupClass;
        private static java.lang.reflect.Method groupGetId;
        private static java.lang.reflect.Method groupGetButtons;
        private static java.lang.reflect.Constructor<?> groupMake;
        private final List<Object> groups;
        private final List<Object> saved;

        private Regroup(List<Object> groups, List<Object> saved) {
            this.groups = groups;
            this.saved = saved;
        }

        @SuppressWarnings("unchecked")
        static Regroup apply() {
            try {
                if (!handlesReady) {
                    handlesReady = true;
                    final Class<?> manager = Class.forName("dev.ftb.mods.ftblibrary.sidebar.SidebarButtonManager");
                    managerInstance = manager.getField("INSTANCE").get(null);
                    managerGetGroups = manager.getMethod("getGroups");
                    buttonVisible = Class.forName("dev.ftb.mods.ftblibrary.sidebar.SidebarButton").getMethod("isActuallyVisible");
                }
                if (managerGetGroups == null) return NONE;
                final List<Object> groups = (List<Object>) managerGetGroups.invoke(managerInstance);
                if (groups.isEmpty()) return NONE;
                final List<Object> saved = new java.util.ArrayList<>(groups);
                final Object first = saved.get(0);
                final Class<?> groupClass = first.getClass();
                if (groupClass != cachedGroupClass) {
                    groupGetId = groupClass.getMethod("getId");
                    groupMake = groupClass.getConstructor(groupGetId.getReturnType(), int.class, boolean.class);
                    groupGetButtons = groupClass.getMethod("getButtons");
                    cachedGroupClass = groupClass;
                }
                final List<Object> shown = new java.util.ArrayList<>();
                for (Object g : saved) {
                    for (Object b : (List<Object>) groupGetButtons.invoke(g)) if ((Boolean) buttonVisible.invoke(b)) shown.add(b);
                }
                final Object firstId = groupGetId.invoke(first);
                final List<Object> rows = new java.util.ArrayList<>();
                for (int i = 0; i < shown.size(); i += 2) {
                    final Object row = groupMake.newInstance(firstId, rows.size(), true);
                    final List<Object> in = (List<Object>) groupGetButtons.invoke(row);
                    in.add(shown.get(i));
                    if (i + 1 < shown.size()) in.add(shown.get(i + 1));
                    rows.add(row);
                }
                groups.clear();
                groups.addAll(rows);
                return new Regroup(groups, saved);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return NONE;
            }
        }

        void undo() {
            if (groups == null) return;
            groups.clear();
            groups.addAll(saved);
        }
    }
}
