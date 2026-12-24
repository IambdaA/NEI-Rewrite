package codechicken.nei.client;

import static codechicken.nei.client.NEIClientEvents.BAR;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.api.BarButton;
import codechicken.nei.api.RecipeButton;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The buttons mods added with {@code API.addBarButton}: in the bottom row, right of the bookmarks button, where GTNH's
 * add-ons put theirs. {@link PanelLayout} decides every frame which ones show; drawing and clicks use that list.
 */
final class BarButtons {

    /** Where the first one goes: after the wrench and the bookmarks button. */
    static final int LEFT = 2 + 2 * (BAR + 2);

    private static final List<BarButton> ADDED = new CopyOnWriteArrayList<>();
    private static final Set<BarButton> WARNED = Collections.newSetFromMap(new WeakHashMap<>());
    private static List<BarButton> shown = List.of();

    private BarButtons() {}

    static Runnable add(BarButton button) {
        ADDED.add(button);
        return () -> ADDED.remove(button);
    }

    /** Picks the buttons for this screen, as many as fit left of {@code limit}. Returns where the row ends. */
    static int layout(Screen screen, int limit) {
        if (ADDED.isEmpty()) {
            shown = List.of();
            return LEFT;
        }
        final List<BarButton> now = new ArrayList<>();
        for (BarButton button : ADDED) {
            if (x(now.size()) + BAR > limit) break;
            try {
                if (button.shows(screen)) now.add(button);
            } catch (RuntimeException | LinkageError e) {
                failed(button, e);
            }
        }
        shown = now;
        return x(now.size());
    }

    private static int x(int index) {
        return LEFT + index * (BAR + 2);
    }

    /** The button under the point, or null. */
    static BarButton at(double mx, double my, int screenHeight) {
        for (int i = 0; i < shown.size(); i++) {
            if (Draw.in(mx, my, x(i), screenHeight - BAR - 2, BAR, BAR)) return shown.get(i);
        }
        return null;
    }

    static void click(BarButton button, Screen screen, int mouseButton) {
        try {
            button.onClick(screen, mouseButton);
        } catch (RuntimeException | LinkageError e) {
            failed(button, e);
        }
    }

    static void render(GuiGraphicsExtractor g, int mx, int my, Screen screen) {
        final int y = screen.height - BAR - 2;
        final BarButton hovered = at(mx, my, screen.height);
        for (int i = 0; i < shown.size(); i++) {
            final BarButton button = shown.get(i);
            Draw.button(g, x(i), y, BAR, BAR, button == hovered);
            try {
                final RecipeButton.Texture t = button.texture(screen, button == hovered);
                if (t != null) {
                    final int size = Math.max(1, Math.min(BAR, button.iconSize()));
                    Tex.blitScaledTinted(g, t.file(), t.sheetWidth(), t.sheetHeight(), x(i) + (BAR - size) / 2, y + (BAR - size) / 2,
                            size, size, t.u(), t.v(), t.width(), t.height(), t.color());
                }
                if (button != hovered) continue;
                final List<Component> lines = button.tooltip(screen);
                if (lines != null && !lines.isEmpty()) ItemTooltip.requestPlain(lines);
            } catch (RuntimeException | LinkageError e) {
                failed(button, e);
            }
        }
    }

    private static void failed(BarButton button, Throwable e) {
        if (WARNED.add(button)) NotEnoughItems.LOGGER.warn("A bar button from {} failed: {}", button.getClass().getName(), e.toString());
    }
}
