package codechicken.nei;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Saves NEI's own files (bookmarks, favorites, the creative+ inventory ...) so that a crash or a power cut during a
 * save can't leave them empty or cut short.
 *
 * A save writes {@code <name>.tmp}, syncs it to disk, copies the old file to {@code <name>.bak} and then moves the new
 * one over the old in one step. {@link #readLines} reads {@code .bak} when the file is there but empty, which is what a
 * cut-off write used to leave behind. The files, their names and their format are the same as before.
 *
 * {@link #writeLater} hands the save to one background thread and merges the saves of the next half second, so a
 * click that changes a bookmark doesn't write the file on the render thread. Call {@link #flush} when leaving a world
 * or stopping a server; a shutdown hook flushes on exit.
 */
public final class SafeFile {

    private static final class Log {
        static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    }

    /** Logs through the game's logger; plain stderr where slf4j can't load (the 1.20.1 unit tests). */
    private static void warn(String message, Object... args) {
        try {
            Log.LOGGER.warn(message, args);
        } catch (LinkageError e) {
            System.err.println("[NEI] " + message + " " + java.util.Arrays.toString(args));
        }
    }

    /** How long {@link #writeLater} waits for more saves of the same file before it writes. */
    static final long DELAY_MS = 500;

    private static final Object QUEUE = new Object();
    private static final Object DISK = new Object();
    private static final Map<Path, List<String>> PENDING = new LinkedHashMap<>();
    private static Map<Path, List<String>> writing = Map.of();
    private static boolean scheduled;

    private static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor(r -> {
        final Thread t = new Thread(r, "NEI file writer");
        t.setDaemon(true);
        return t;
    });

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(SafeFile::flush, "NEI file flush"));
    }

    private SafeFile() {}

    private static Path sibling(Path file, String suffix) {
        return file.resolveSibling(file.getFileName() + suffix);
    }

    public static Path backupOf(Path file) {
        return sibling(file, ".bak");
    }

    /** Writes the lines now, on this thread, replacing the file in one step and keeping the old one as .bak. */
    public static void write(Path file, List<String> lines) throws IOException {
        synchronized (DISK) {
            writeNow(file, lines);
        }
    }

    private static void writeNow(Path file, List<String> lines) throws IOException {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        final Path tmp = sibling(file, ".tmp");
        final StringBuilder text = new StringBuilder();
        for (String line : lines) text.append(line).append(System.lineSeparator());
        try (FileChannel out = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            final ByteBuffer bytes = StandardCharsets.UTF_8.encode(text.toString());
            while (bytes.hasRemaining()) out.write(bytes);
            out.force(true);
        }
        // the last good file stays as .bak; an empty one (from an older, cut-off save) is not worth keeping
        if (Files.isRegularFile(file) && Files.size(file) > 0) {
            Files.copy(file, backupOf(file), StandardCopyOption.REPLACE_EXISTING);
        }
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Queues a save: the background writer writes the newest lines for the file about half a second later. */
    public static void writeLater(Path file, List<String> lines) {
        synchronized (QUEUE) {
            PENDING.put(file, List.copyOf(lines));
            if (scheduled) return;
            scheduled = true;
        }
        WRITER.schedule(SafeFile::flush, DELAY_MS, TimeUnit.MILLISECONDS);
    }

    /** Writes every queued save now and returns when they are on disk. Safe from any thread. */
    public static void flush() {
        synchronized (DISK) {
            final Map<Path, List<String>> batch;
            synchronized (QUEUE) {
                scheduled = false;
                if (PENDING.isEmpty()) return;
                batch = new LinkedHashMap<>(PENDING);
                PENDING.clear();
                writing = batch;
            }
            for (Map.Entry<Path, List<String>> e : batch.entrySet()) {
                try {
                    writeNow(e.getKey(), e.getValue());
                } catch (IOException | RuntimeException ex) {
                    warn("Could not save {}: {}", e.getKey(), ex.toString());
                }
            }
            synchronized (QUEUE) {
                writing = Map.of();
            }
        }
    }

    /** True when the file is on disk or a save of it is queued. */
    public static boolean exists(Path file) {
        synchronized (QUEUE) {
            if (PENDING.containsKey(file) || writing.containsKey(file)) return true;
        }
        return Files.exists(file);
    }

    /**
     * The file's lines, with a queued save counted as written. A file that is there but empty (a save cut off by a
     * crash) is read from its .bak when that has anything in it. A missing file reads as no lines.
     */
    public static List<String> readLines(Path file) throws IOException {
        synchronized (QUEUE) {
            final List<String> queued = PENDING.containsKey(file) ? PENDING.get(file) : writing.get(file);
            if (queued != null) return queued;
        }
        if (!Files.exists(file)) return List.of();
        final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (isBlank(lines)) {
            final Path bak = backupOf(file);
            if (Files.isRegularFile(bak)) {
                final List<String> old = Files.readAllLines(bak, StandardCharsets.UTF_8);
                if (!isBlank(old)) {
                    warn("{} is empty (a save was cut off?); reading {} instead", file, bak.getFileName());
                    return old;
                }
            }
        }
        return lines;
    }

    /** The .bak file's lines, or null when there is none. */
    public static List<String> readBackup(Path file) {
        final Path bak = backupOf(file);
        try {
            return Files.isRegularFile(bak) ? Files.readAllLines(bak, StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean isBlank(List<String> lines) {
        for (String line : lines) {
            if (!line.isBlank()) return false;
        }
        return true;
    }

    /**
     * GTNH NEI's backup of a file it couldn't read: a copy named {@code <name>.backup-<time>}, made before the next save
     * replaces the file without the lines that didn't load. Returns the copy, or null when there was nothing to copy.
     */
    public static Path backupUnreadable(Path file) {
        if (!Files.isRegularFile(file)) return null;
        final String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path copy = sibling(file, ".backup-" + time);
        for (int i = 1; Files.exists(copy); i++) copy = sibling(file, ".backup-" + time + "-" + i);
        try {
            Files.copy(file, copy);
            warn("Some lines of {} could not be read; the file was copied to {}", file, copy.getFileName());
            return copy;
        } catch (IOException e) {
            warn("Could not copy {} before saving over it: {}", file, e.toString());
            return null;
        }
    }
}
