package codechicken.nei.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import codechicken.nei.NotEnoughItems;

/**
 * The server's own settings file, {@code config/notenoughitems-server.toml}. Common code that a dedicated server loads: no
 * client classes. It is read on the first craft request and again when the file changes (looked at once a second at most),
 * so a new value applies without a restart.
 */
public final class ServerConfig {

    static final String FILE = "notenoughitems-server.toml";
    static final String KEY = "autocraftMillisPerTick";
    private static final long CHECK_NANOS = 1_000_000_000L;

    private static int millis;
    private static boolean loaded;
    private static long stamp = Long.MIN_VALUE;
    private static long lastCheck;
    private static boolean warned;

    private ServerConfig() {}

    /** The time limit of one request in nanoseconds, 0 for none. Never throws: a failed read counts as the last value. */
    public static synchronized long limitNanos() {
        try {
            final Path file = NotEnoughItems.platform().configDir().resolve(FILE);
            final long now = System.nanoTime();
            if (!loaded) {
                loaded = true;
                lastCheck = now;
                if (!Files.isRegularFile(file)) write(file);
                else read(file);
            } else if (now - lastCheck >= CHECK_NANOS) {
                lastCheck = now;
                final long mtime = modified(file);
                if (mtime != Long.MIN_VALUE && mtime != stamp) read(file);
            }
        } catch (RuntimeException | LinkageError e) {
            if (!warned) {
                warned = true;
                NotEnoughItems.LOGGER.warn("Could not read {}, autocrafting keeps its last time limit", FILE, e);
            }
        }
        return millis * 1_000_000L;
    }

    private static long modified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return Long.MIN_VALUE;
        }
    }

    private static void read(Path file) {
        stamp = modified(file);
        try {
            millis = parse(Files.readAllLines(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            NotEnoughItems.LOGGER.warn("Could not read {}; keeping the current value", file, e);
        }
    }

    /** The value of {@link #KEY} in the lines, 0-1000; a missing or invalid line gives 0 (no limit). */
    public static int parse(List<String> lines) {
        for (String line : lines) {
            final String t = line.trim();
            final int eq = t.indexOf('=');
            if (t.startsWith("#") || eq < 0 || !t.substring(0, eq).trim().equals(KEY)) continue;
            try {
                return Math.max(0, Math.min(1000, Integer.parseInt(t.substring(eq + 1).trim())));
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    private static void write(Path file) {
        final String text = "# The most milliseconds of server time one player's autocrafting request may use per tick. 0 means no limit.\n"
                + "# At least one craft always runs. A change to this file applies within a second, no restart needed.\n"
                + "# Range: 0 ~ 1000\n" + KEY + " = 0\n";
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
            stamp = modified(file);
        } catch (IOException e) {
            NotEnoughItems.LOGGER.warn("Could not write {}", file, e);
        }
    }
}
