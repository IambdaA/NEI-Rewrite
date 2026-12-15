package codechicken.nei.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import codechicken.nei.Collapsible;
import codechicken.nei.NotEnoughItems;
import net.minecraft.client.gui.screens.Screen;

/**
 * The Groups button of NEI's options: opens the Collapsible Groups mod's own group editor, the screen JEI's overlay
 * normally opens it from. The mod is called by name, so NEI builds without it and does nothing when it is missing.
 * When the editor closes back into the options, NEI reads the groups again if its files changed.
 */
public final class CgEditor {

    private static final String MOD = "collapsible_groups";
    private static final String SCREEN = "com.starskyxiii.collapsible_groups.compat.jei.manager.GroupManagerScreen";

    /** The files' state when the editor opened, or -1 when it isn't open. */
    private static long opened = -1;

    private CgEditor() {}

    /** Whether the mod is installed (the Groups option shows only then). */
    public static boolean available() {
        try {
            return NotEnoughItems.platform().isModLoaded(MOD);
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /** Opens the editor over the current screen. */
    public static void open() {
        if (!available()) return;
        try {
            final Screen parent = net.minecraft.client.Minecraft.getInstance().screen;
            final Screen editor = (Screen) Class.forName(SCREEN).getConstructor(Screen.class).newInstance(parent);
            opened = stamp();
            NEIClientEvents.setScreen(editor);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            opened = -1;
            NotEnoughItems.LOGGER.warn("Could not open the Collapsible Groups editor: {}", e.toString());
        }
    }

    /** Back in NEI's screens: groups the editor saved are read again. */
    static void closed() {
        if (opened < 0) return;
        final boolean changed = stamp() != opened;
        opened = -1;
        if (changed) Collapsible.reload();
    }

    /** One number for the mod's group files, enabled switches and categories (not its window or expanded state). */
    private static long stamp() {
        final Path dir = NotEnoughItems.platform().configDir().resolve("collapsiblegroups");
        long sum = 17;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                final String name = p.getFileName().toString();
                if (!Files.isRegularFile(p) || name.equals("ui_state.json") || name.equals("expand_state.json")) continue;
                sum = sum * 31 + p.toString().hashCode();
                sum = sum * 31 + Files.getLastModifiedTime(p).toMillis();
                sum = sum * 31 + Files.size(p);
            }
        } catch (IOException | RuntimeException e) {
            // no folder yet: nothing saved
        }
        return sum;
    }
}
