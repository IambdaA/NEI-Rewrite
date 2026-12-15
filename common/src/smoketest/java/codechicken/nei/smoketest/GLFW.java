package codechicken.nei.smoketest;


/**
 * A copy of codechicken.nei.client.GLFW for the test driver, which is a separate jar and cannot see NEI's classes.
 * Keep the two files the same apart from the package line.
 *
 * The key, button and modifier numbers NEI's input code compares against, under their GLFW names.
 * Up to 26.2 these are GLFW's. Minecraft 26.3 moved from GLFW to SDL3, so there they carry the SDL values
 * Minecraft now delivers: keys are scancodes (A is 4, not 65), mouse buttons count from 1 (left 1, middle 2,
 * right 3) and the modifier bits are SDL's.
 */
public final class GLFW {
    private GLFW() {}

    public static final int GLFW_RELEASE = org.lwjgl.glfw.GLFW.GLFW_RELEASE;
    public static final int GLFW_PRESS = org.lwjgl.glfw.GLFW.GLFW_PRESS;
    public static final int GLFW_REPEAT = org.lwjgl.glfw.GLFW.GLFW_REPEAT;
    public static final int GLFW_KEY_UNKNOWN = org.lwjgl.glfw.GLFW.GLFW_KEY_UNKNOWN;
    public static final int GLFW_MOUSE_BUTTON_LEFT = org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT;
    public static final int GLFW_MOUSE_BUTTON_MIDDLE = org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
    public static final int GLFW_MOUSE_BUTTON_RIGHT = org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT;
    public static int button(int raw) { return raw; }
    public static final int GLFW_MOD_SHIFT = org.lwjgl.glfw.GLFW.GLFW_MOD_SHIFT;
    public static final int GLFW_MOD_CONTROL = org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL;
    public static final int GLFW_MOD_ALT = org.lwjgl.glfw.GLFW.GLFW_MOD_ALT;
    public static final int GLFW_KEY_A = org.lwjgl.glfw.GLFW.GLFW_KEY_A;
    public static final int GLFW_KEY_B = org.lwjgl.glfw.GLFW.GLFW_KEY_B;
    public static final int GLFW_KEY_C = org.lwjgl.glfw.GLFW.GLFW_KEY_C;
    public static final int GLFW_KEY_D = org.lwjgl.glfw.GLFW.GLFW_KEY_D;
    public static final int GLFW_KEY_E = org.lwjgl.glfw.GLFW.GLFW_KEY_E;
    public static final int GLFW_KEY_F = org.lwjgl.glfw.GLFW.GLFW_KEY_F;
    public static final int GLFW_KEY_G = org.lwjgl.glfw.GLFW.GLFW_KEY_G;
    public static final int GLFW_KEY_H = org.lwjgl.glfw.GLFW.GLFW_KEY_H;
    public static final int GLFW_KEY_I = org.lwjgl.glfw.GLFW.GLFW_KEY_I;
    public static final int GLFW_KEY_J = org.lwjgl.glfw.GLFW.GLFW_KEY_J;
    public static final int GLFW_KEY_K = org.lwjgl.glfw.GLFW.GLFW_KEY_K;
    public static final int GLFW_KEY_L = org.lwjgl.glfw.GLFW.GLFW_KEY_L;
    public static final int GLFW_KEY_M = org.lwjgl.glfw.GLFW.GLFW_KEY_M;
    public static final int GLFW_KEY_N = org.lwjgl.glfw.GLFW.GLFW_KEY_N;
    public static final int GLFW_KEY_O = org.lwjgl.glfw.GLFW.GLFW_KEY_O;
    public static final int GLFW_KEY_P = org.lwjgl.glfw.GLFW.GLFW_KEY_P;
    public static final int GLFW_KEY_Q = org.lwjgl.glfw.GLFW.GLFW_KEY_Q;
    public static final int GLFW_KEY_R = org.lwjgl.glfw.GLFW.GLFW_KEY_R;
    public static final int GLFW_KEY_S = org.lwjgl.glfw.GLFW.GLFW_KEY_S;
    public static final int GLFW_KEY_T = org.lwjgl.glfw.GLFW.GLFW_KEY_T;
    public static final int GLFW_KEY_U = org.lwjgl.glfw.GLFW.GLFW_KEY_U;
    public static final int GLFW_KEY_V = org.lwjgl.glfw.GLFW.GLFW_KEY_V;
    public static final int GLFW_KEY_W = org.lwjgl.glfw.GLFW.GLFW_KEY_W;
    public static final int GLFW_KEY_X = org.lwjgl.glfw.GLFW.GLFW_KEY_X;
    public static final int GLFW_KEY_Y = org.lwjgl.glfw.GLFW.GLFW_KEY_Y;
    public static final int GLFW_KEY_Z = org.lwjgl.glfw.GLFW.GLFW_KEY_Z;
    public static final int GLFW_KEY_0 = org.lwjgl.glfw.GLFW.GLFW_KEY_0;
    public static final int GLFW_KEY_1 = org.lwjgl.glfw.GLFW.GLFW_KEY_1;
    public static final int GLFW_KEY_2 = org.lwjgl.glfw.GLFW.GLFW_KEY_2;
    public static final int GLFW_KEY_3 = org.lwjgl.glfw.GLFW.GLFW_KEY_3;
    public static final int GLFW_KEY_4 = org.lwjgl.glfw.GLFW.GLFW_KEY_4;
    public static final int GLFW_KEY_5 = org.lwjgl.glfw.GLFW.GLFW_KEY_5;
    public static final int GLFW_KEY_6 = org.lwjgl.glfw.GLFW.GLFW_KEY_6;
    public static final int GLFW_KEY_7 = org.lwjgl.glfw.GLFW.GLFW_KEY_7;
    public static final int GLFW_KEY_8 = org.lwjgl.glfw.GLFW.GLFW_KEY_8;
    public static final int GLFW_KEY_9 = org.lwjgl.glfw.GLFW.GLFW_KEY_9;
    public static final int GLFW_KEY_F1 = org.lwjgl.glfw.GLFW.GLFW_KEY_F1;
    public static final int GLFW_KEY_F2 = org.lwjgl.glfw.GLFW.GLFW_KEY_F2;
    public static final int GLFW_KEY_F3 = org.lwjgl.glfw.GLFW.GLFW_KEY_F3;
    public static final int GLFW_KEY_F4 = org.lwjgl.glfw.GLFW.GLFW_KEY_F4;
    public static final int GLFW_KEY_F5 = org.lwjgl.glfw.GLFW.GLFW_KEY_F5;
    public static final int GLFW_KEY_F6 = org.lwjgl.glfw.GLFW.GLFW_KEY_F6;
    public static final int GLFW_KEY_F7 = org.lwjgl.glfw.GLFW.GLFW_KEY_F7;
    public static final int GLFW_KEY_F8 = org.lwjgl.glfw.GLFW.GLFW_KEY_F8;
    public static final int GLFW_KEY_F9 = org.lwjgl.glfw.GLFW.GLFW_KEY_F9;
    public static final int GLFW_KEY_F10 = org.lwjgl.glfw.GLFW.GLFW_KEY_F10;
    public static final int GLFW_KEY_F11 = org.lwjgl.glfw.GLFW.GLFW_KEY_F11;
    public static final int GLFW_KEY_F12 = org.lwjgl.glfw.GLFW.GLFW_KEY_F12;
    public static final int GLFW_KEY_UP = org.lwjgl.glfw.GLFW.GLFW_KEY_UP;
    public static final int GLFW_KEY_DOWN = org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN;
    public static final int GLFW_KEY_LEFT = org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT;
    public static final int GLFW_KEY_RIGHT = org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT;
    public static final int GLFW_KEY_PAGE_UP = org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP;
    public static final int GLFW_KEY_PAGE_DOWN = org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN;
    public static final int GLFW_KEY_HOME = org.lwjgl.glfw.GLFW.GLFW_KEY_HOME;
    public static final int GLFW_KEY_END = org.lwjgl.glfw.GLFW.GLFW_KEY_END;
    public static final int GLFW_KEY_DELETE = org.lwjgl.glfw.GLFW.GLFW_KEY_DELETE;
    public static final int GLFW_KEY_BACKSPACE = org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE;
    public static final int GLFW_KEY_TAB = org.lwjgl.glfw.GLFW.GLFW_KEY_TAB;
    public static final int GLFW_KEY_SPACE = org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE;
    public static final int GLFW_KEY_ENTER = org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER;
    public static final int GLFW_KEY_KP_ENTER = org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER;
    public static final int GLFW_KEY_ESCAPE = org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;
    public static final int GLFW_KEY_LEFT_SHIFT = org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT;
    public static final int GLFW_KEY_RIGHT_SHIFT = org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT;
    public static final int GLFW_KEY_LEFT_CONTROL = org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_CONTROL;
    public static final int GLFW_KEY_RIGHT_CONTROL = org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_CONTROL;
    public static final int GLFW_KEY_LEFT_ALT = org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_ALT;
    public static final int GLFW_KEY_RIGHT_ALT = org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_ALT;
    public static final int GLFW_KEY_KP_0 = org.lwjgl.glfw.GLFW.GLFW_KEY_KP_0;

    public static int glfwGetKeyScancode(int key) {
        return org.lwjgl.glfw.GLFW.glfwGetKeyScancode(key);
    }

    public static void glfwSetCursorPos(long window, double x, double y) {
        org.lwjgl.glfw.GLFW.glfwSetCursorPos(window, x, y);
    }

    /** Whether the key is held right now, read from the keyboard (from 26.3 the key is an SDL scancode). */
    public static boolean isDown(int key) {
        return org.lwjgl.glfw.GLFW.glfwGetKey(net.minecraft.client.Minecraft.getInstance().getWindow().getWindow(), key)
                == GLFW_PRESS;
    }
}
