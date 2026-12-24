package codechicken.nei.jeihost;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import mezz.jei.common.platform.Services;

/**
 * How long each plugin took to register its recipes at the last start, kept in
 * {@code config/notenoughitems-jei-plugin-times.txt}. The worker threads take the slowest plugins first with it. In a
 * huge pack two plugins take most of a minute each and a worker used to reach the second one late, so the others sat
 * idle while it finished. The recipes still go in in the plugins' own order, so the file changes only how long the start
 * takes. Without the file (a first start) the plugins are taken in their own order.
 * {@code -Dnei.jeihost.pluginTimes=<file>} keeps the times somewhere else (the test runner empties NEI's config).
 */
public final class PluginTimes {

	private PluginTimes() {}

	private static final Logger LOGGER = LogManager.getLogger();
	private static final String FILE = "notenoughitems-jei-plugin-times.txt";
	/** Plugins faster than this are not written down: they are all taken last, in their own order. */
	private static final long KEEP_FROM_MS = 100;
	/** NEI's own file has one short line per slow plugin; a file larger than this is not read. */
	private static final long MAX_BYTES = 1 << 20;

	private static final Map<String, Long> TIMES = new ConcurrentHashMap<>();
	private static boolean read;

	private static Path file() {
		String other = System.getProperty("nei.jeihost.pluginTimes");
		if (other != null && !other.isEmpty()) {
			return Path.of(other);
		}
		return Services.PLATFORM.getConfigHelper().createJeiConfigDir().resolveSibling(FILE);
	}

	private static synchronized void read() {
		if (read) {
			return;
		}
		read = true;
		try {
			Path file = file();
			if (Files.size(file) > MAX_BYTES) {
				return; // not a file NEI wrote: the plugins are taken in their own order, and the next save replaces it
			}
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
				int space = line.lastIndexOf(' ');
				if (space <= 0) {
					continue;
				}
				try {
					TIMES.putIfAbsent(line.substring(0, space), Long.parseLong(line.substring(space + 1).trim()));
				} catch (NumberFormatException e) {
					// a line someone edited: that plugin counts as fast
				}
			}
		} catch (NoSuchFileException e) {
			// a first start
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("NEI could not read {}: {}", FILE, e.toString());
		}
	}

	/**
	 * The places of {@code uids} in the order the workers should take them: slowest at the last start first, the rest
	 * (fast or new plugins) after them in their own order.
	 */
	public static int[] order(List<String> uids) {
		read();
		List<Integer> order = new ArrayList<>(uids.size());
		for (int i = 0; i < uids.size(); i++) {
			order.add(i);
		}
		// the times as they are now: a worker of an earlier start may still be noting one
		long[] millis = new long[uids.size()];
		for (int i = 0; i < millis.length; i++) {
			millis[i] = TIMES.getOrDefault(uids.get(i), 0L);
		}
		// a stable sort: plugins with the same time keep their own order
		order.sort((a, b) -> Long.compare(millis[b], millis[a]));
		int[] result = new int[order.size()];
		for (int i = 0; i < result.length; i++) {
			result[i] = order.get(i);
		}
		return result;
	}

	/** Notes how long a plugin took on a worker this time. */
	public static void took(String uid, long millis) {
		TIMES.put(uid, millis);
	}

	/** Writes the times of the plugins that are there now ({@code uids}) down for the next start. Never throws. */
	public static synchronized void save(List<String> uids) {
		try {
			Map<String, Long> sorted = new TreeMap<>();
			for (String uid : uids) {
				long millis = TIMES.getOrDefault(uid, 0L);
				if (millis >= KEEP_FROM_MS && uid.indexOf('\n') < 0 && uid.indexOf('\r') < 0) {
					sorted.put(uid, millis);
				}
			}
			StringBuilder text = new StringBuilder();
			sorted.forEach((uid, millis) -> text.append(uid).append(' ').append(millis).append('\n'));
			Path file = file();
			if (sorted.isEmpty()) {
				Files.deleteIfExists(file);
				return;
			}
			Path part = file.resolveSibling(file.getFileName() + ".part");
			Files.writeString(part, text, StandardCharsets.UTF_8);
			Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("NEI could not write {}: {}", FILE, e.toString());
		}
	}
}
