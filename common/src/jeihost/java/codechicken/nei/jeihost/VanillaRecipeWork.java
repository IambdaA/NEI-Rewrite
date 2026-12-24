package codechicken.nei.jeihost;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Makes JEI's anvil and grindstone recipes on several threads. JEI asks a fake anvil or grindstone menu for the result
 * of every item with every enchantment, one after another on one thread: 63 seconds in a pack with 200,000 items. Here
 * every thread has its own menu, and the results are put together in JEI's order, so the recipes are the same.
 * <p>
 * The game itself asks these menus on two threads at once (client and server) whenever a player uses an anvil, so mods'
 * anvil code has to cope with that. Should a piece still fail next to another thread, it is made again alone afterwards,
 * the way JEI makes it. {@code -Dnei.vanillaRecipeThreads=1} makes everything on one thread, as JEI does.
 */
public final class VanillaRecipeWork {
	private static final Logger LOGGER = LogManager.getLogger();
	private static final int CHUNK = 8;

	private VanillaRecipeWork() {}

	/** One piece of the work. {@code strict}: throw what JEI would only log, so the piece is made again alone. */
	public interface Job<C, R> {
		R run(int index, C context, boolean strict);
	}

	private static final ThreadLocal<Boolean> ONE_THREAD = ThreadLocal.withInitial(() -> Boolean.FALSE);

	/** Runs {@code work} with every {@link #run} inside it on the calling thread only (for the check). */
	public static <T> T onOneThread(Supplier<T> work) {
		ONE_THREAD.set(Boolean.TRUE);
		try {
			return work.get();
		} finally {
			ONE_THREAD.remove();
		}
	}

	public static int threads() {
		if (ONE_THREAD.get()) {
			return 1;
		}
		Integer set = Integer.getInteger("nei.vanillaRecipeThreads");
		if (set != null && set > 0) {
			return set;
		}
		return Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
	}

	/** True with {@code -Dnei.vanillaRecipeCheck=true}: the makers also make their recipes on one thread and compare. */
	public static boolean check() {
		return Boolean.getBoolean("nei.vanillaRecipeCheck");
	}

	/**
	 * The results of {@code job} for 0 to {@code count - 1}, in that order. {@code context} makes what a thread needs for
	 * itself (its fake menu); it is called on that thread.
	 */
	public static <C, R> List<R> run(String what, int count, Supplier<C> context, Job<C, R> job) {
		int threads = Math.min(threads(), (count + CHUNK - 1) / CHUNK);
		@SuppressWarnings("unchecked")
		R[] results = (R[]) new Object[count];
		if (threads <= 1) {
			C own = context.get();
			for (int i = 0; i < count; i++) {
				results[i] = job.run(i, own, false);
			}
			return Arrays.asList(results);
		}
		boolean[] done = new boolean[count];
		AtomicInteger next = new AtomicInteger();
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		List<Thread> workers = new ArrayList<>(threads);
		for (int t = 0; t < threads; t++) {
			Thread worker = new Thread(() -> {
				C own;
				try {
					own = context.get();
				} catch (RuntimeException | LinkageError e) {
					return; // this thread makes nothing; the others, or the thread that asked, make its share
				}
				for (int from = next.getAndAdd(CHUNK); from < count; from = next.getAndAdd(CHUNK)) {
					for (int i = from; i < Math.min(from + CHUNK, count); i++) {
						try {
							results[i] = job.run(i, own, true);
							done[i] = true;
						} catch (RuntimeException | LinkageError e) {
							// made again below, alone
						}
					}
				}
			}, "NEI JEI " + what + " " + (t + 1));
			worker.setDaemon(true);
			worker.setPriority(Thread.NORM_PRIORITY - 1);
			worker.setContextClassLoader(loader);
			workers.add(worker);
		}
		for (Thread worker : workers) {
			worker.start();
		}
		boolean interrupted = false;
		for (Thread worker : workers) {
			while (true) {
				try {
					worker.join(); // also publishes what the worker wrote to results and done
					break;
				} catch (InterruptedException e) {
					interrupted = true;
				}
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
		C own = null;
		int again = 0;
		for (int i = 0; i < count; i++) {
			if (!done[i]) {
				if (own == null) {
					own = context.get();
				}
				results[i] = job.run(i, own, false);
				again++;
			}
		}
		if (again > 0) {
			LOGGER.warn("NEI made {} of {} parts of JEI's {} again on one thread: they failed while several threads made them", again, count, what);
		}
		return Arrays.asList(results);
	}
}
