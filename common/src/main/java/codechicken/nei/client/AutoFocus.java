package codechicken.nei.client;

import codechicken.nei.NEIConfig;
import net.minecraft.client.gui.screens.Screen;

/**
 * NEI's {@code AutoFocusWidget}: with the option on, a vanilla container screen that has just opened sends the keys you type to
 * the search field without a click. It lets go as soon as the mouse moves (judged from the position it settled at after the
 * screen opened), a button or the wheel is used, Enter or Escape is pressed, or the recipe window or another text field takes
 * over. The first typing key focuses the search field and is typed into it (the inventory key too, unless the option is
 * Extended, where the inventory key lets go and closes the screen).
 */
final class AutoFocus {

    /** What a key press means to a running autofocus. */
    enum Key {
        /** Not a typing key (a modifier, an arrow ...): nothing happens. */
        IGNORE,
        /** Autofocus ended; the key goes on as usual. */
        CANCEL,
        /** The key types into the search field: focus it and swallow the key press. */
        TYPE
    }

    private static final int GLFW_ESCAPE = GLFW.GLFW_KEY_ESCAPE;
    private static final int GLFW_ENTER = GLFW.GLFW_KEY_ENTER;
    private static final int GLFW_KP_ENTER = GLFW.GLFW_KEY_KP_ENTER;
    /** NEI waits for two ticks with the mouse in the same place. */
    private static final long SETTLE_NANOS = 50_000_000L;

    private static boolean active;
    private static boolean settled;
    private static int pendingX = -1;
    private static int pendingY = -1;
    private static long pendingAt;

    private AutoFocus() {}

    /**
     * NEI's {@code isAllowedGuiAutoSearchFocus}: its default list holds the vanilla screens ({@code net.minecraft.client.gui.}).
     * On Fabric before 26.1 the game's classes are named {@code net.minecraft.class_490} instead.
     */
    private static boolean allowed(Screen screen) {
        final String name = screen.getClass().getName();
        return name.startsWith("net.minecraft.client.gui.") || name.startsWith("net.minecraft.class_");
    }

    /** A screen was opened (or resized). */
    static void load(Screen screen) {
        active = NEIConfig.SEARCH_AUTOFOCUS.getAsInt() != 0 && allowed(screen);
        settled = false;
        pendingX = -1;
        pendingY = -1;
    }

    static boolean active() {
        return active;
    }

    static void cancel() {
        active = false;
    }

    /** NEI's {@code guiTick}: called every frame with the mouse position in GUI pixels. */
    static void frame(int mx, int my) {
        if (!active) return;
        final long now = System.nanoTime();
        if (!settled) {
            if (mx == pendingX && my == pendingY) {
                if (now - pendingAt >= SETTLE_NANOS) settled = true;
            } else {
                pendingX = mx;
                pendingY = my;
                pendingAt = now;
            }
        } else if (mx != pendingX || my != pendingY) {
            cancel();
        }
    }

    /** Keys that put a character into a text field: the printable keys of the keyboard and the keypad (GLFW key codes, SDL scancodes from 26.3). */
    private static boolean printable(int key) {
        // SDL scancodes: letters and digits, space, the punctuation keys, the keypad's operators, digits and point
        return key >= 4 && key <= 39 || key >= 44 && key <= 56 || key >= 84 && key <= 87 || key >= 89 && key <= 100
                || key == 103;
    }

    /** A key was pressed while autofocus runs. */
    static Key onKey(int key, boolean ctrl, boolean alt, boolean inventoryKey) {
        if (!active) return Key.IGNORE;
        if (NEIConfig.SEARCH_AUTOFOCUS.getAsInt() == 2 && inventoryKey) {
            cancel();
            return Key.CANCEL;
        }
        if (key == GLFW_ENTER || key == GLFW_KP_ENTER || key == GLFW_ESCAPE) {
            cancel();
            return Key.CANCEL;
        }
        if (!printable(key) || ctrl || alt) return Key.IGNORE; // NEI: a character that cannot be typed does nothing
        cancel(); // from now on the search field has the focus itself
        return Key.TYPE;
    }
}
