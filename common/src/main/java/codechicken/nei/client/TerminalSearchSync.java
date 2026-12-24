package codechicken.nei.client;

import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.Reflect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

/**
 * A storage terminal's search field and NEI: AE2's "sync with JEI" done with NEI's item search (the two show the same text,
 * whichever one you type in), and typing an item's name into the field. Works on AE2's ME terminals, Refined Storage's grids
 * and Tom's Simple Storage terminals. Their mods' own sync talks to JEI's search, which NEI replaces, so this reads the
 * terminal's text box from the screen instead. Nothing here refers to their classes, so NEI runs without them.
 */
final class TerminalSearchSync {

    private static final String AE2 = "appeng.client.gui.me.";

    private static Screen tracked;
    private static EditBox terminal;
    /** The two texts as they were after the last sync, to tell which side changed. */
    private static String lastTerminal;
    private static String lastNei;

    private TerminalSearchSync() {}

    /** Is this a storage terminal's screen with a search field? */
    static boolean isTerminal(Screen screen) {
        return field(screen) != null;
    }

    private static EditBox field(Screen screen) {
        if (screen == null) return null;
        Object named = null;
        if (Reflect.is(screen, "com.refinedmods.refinedstorage.screen.grid.GridScreen")) {
            named = Reflect.call(screen, "getSearchField");
        } else if (Reflect.is(screen, "com.refinedmods.refinedstorage.common.grid.screen.AbstractGridScreen")
                || Reflect.is(screen, "com.tom.storagemod.screen.AbstractStorageTerminalScreen")
                || Reflect.is(screen, "com.tom.storagemod.gui.AbstractStorageTerminalScreen")) {
            named = Reflect.field(screen, "searchField");
        } else {
            for (Class<?> c = screen.getClass(); c != null; c = c.getSuperclass()) { // add-ons extend AE2's screens
                if (!c.getName().startsWith(AE2)) continue;
                for (GuiEventListener child : screen.children()) if (child instanceof EditBox box) return box;
                return null;
            }
        }
        return named instanceof EditBox box ? box : null;
    }

    /** Types a name into the terminal's search field (its own text is replaced). Returns false when there is no terminal. */
    static boolean type(Screen screen, String text) {
        final EditBox box = field(screen);
        if (box == null) return false;
        box.setValue(text);
        return true;
    }


    public static void onTick() {
        final Screen screen = NEIConfig.SYNC_TERMINAL_SEARCH.get() ? ApiHooks.firstLive(TerminalSearchSync::isTerminal) : null;
        if (screen == null) {
            tracked = null;
            terminal = null;
            return;
        }
        if (screen != tracked) { // a new terminal screen: find its field again
            tracked = screen;
            terminal = null;
            lastTerminal = null;
            lastNei = null;
        }
        if (terminal == null) {
            terminal = field(screen);
            if (terminal == null) return;
        }

        String nei = NEIClientEvents.searchText();
        if (nei == null) return; // NEI has no search field on this screen
        final String text = terminal.getValue();

        if (lastTerminal == null) { // first sight: text the terminal remembered wins, else NEI's text is kept
            if (!text.isEmpty() && !text.equals(nei)) {
                NEIClientEvents.searchFor(text);
                nei = NEIClientEvents.searchText();
            }
            lastTerminal = text;
            lastNei = nei;
        } else if (!text.equals(lastTerminal)) { // typed in the terminal
            NEIClientEvents.searchFor(text);
            lastTerminal = text;
            lastNei = NEIClientEvents.searchText();
        } else if (!nei.equals(lastNei)) { // typed in NEI's search
            terminal.setValue(nei);
            lastTerminal = terminal.getValue();
            lastNei = nei;
        }
    }
}
