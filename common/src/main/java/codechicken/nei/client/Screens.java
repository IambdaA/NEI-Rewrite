package codechicken.nei.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** The open screen, read and opened through one place (as in 26.2, where these calls moved from Minecraft to its Gui). */
public final class Screens {

    private Screens() {}

    /** The screen that is open now, or null. */
    public static Screen current() {
        return Minecraft.getInstance().screen;
    }

    /** Opens a screen (null closes the current one). */
    public static void open(Screen next) {
        Minecraft.getInstance().setScreen(next);
    }
}
