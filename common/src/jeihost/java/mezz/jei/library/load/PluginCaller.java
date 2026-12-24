package mezz.jei.library.load;

import com.google.common.base.Stopwatch;
import codechicken.nei.jeihost.HostStarter;
import codechicken.nei.jeihost.PluginTimes;
import mezz.jei.api.IModPlugin;
import mezz.jei.common.util.TimeUtil;
import mezz.jei.library.load.registration.RecipeRegistration;
import mezz.jei.library.plugins.vanilla.VanillaPlugin;
import net.minecraft.resources.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * NEI's copy of JEI 19.69's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), used in NEI's JEI
 * host in place of JEI's own. Changes: tells {@link HostStarter} which plugin threw and what it threw (for client-thread
 * fallback), and runs {@code "Registering recipes"} across worker threads when loading in the background so one slow mod
 * plugin does not block all others; any plugin that throws on a worker is retried serially on the main loader thread.
 * The workers take the plugins that were slowest at the last start first ({@link PluginTimes}).
 */
public class PluginCaller {
	private static final Logger LOGGER = LogManager.getLogger();

	public static void callOnPlugins(String title, List<IModPlugin> plugins, Consumer<IModPlugin> func) {
		LOGGER.info("{}...", title);
		Stopwatch stopwatch = Stopwatch.createStarted();

		if ("Registering recipes".equals(title) && plugins.size() > 2 && HostStarter.allowParallelRecipes()) {
			callParallel(title, plugins, func);
		} else {
			callSerial(title, plugins, func);
		}

		LOGGER.info("{} took {}", title, TimeUtil.toHumanString(stopwatch.elapsed()));
	}

	private static void callSerial(String title, List<IModPlugin> plugins, Consumer<IModPlugin> func) {
		try (PluginCallerTimer timer = new PluginCallerTimer()) {
			for (IModPlugin plugin : plugins) {
				callOne(title, plugin, func, timer);
			}
		}
	}

	private static void callOne(String title, IModPlugin plugin, Consumer<IModPlugin> func, PluginCallerTimer timer) {
		try {
			ResourceLocation pluginUid = plugin.getPluginUid();
			timer.begin(title, pluginUid);
			func.accept(plugin);
			timer.end();
		} catch (RuntimeException | LinkageError e) {
			if (plugin instanceof VanillaPlugin) {
				// Later plugins are going to crash if basic things added by the Vanilla Plugin are missing.
				// Better to just crash immediately, so that it doesn't hide the real problem in the logs.
				throw e;
			}
			LOGGER.error("Caught an error from mod plugin: {} {}", plugin.getClass(), plugin.getPluginUid(), e);
			HostStarter.pluginFailed(plugin.getClass().getName(), e);
		}
	}

	/** A plugin's id as text, or its class name when it has none to give. */
	private static String uidOf(IModPlugin plugin) {
		try {
			return String.valueOf(plugin.getPluginUid());
		} catch (RuntimeException | LinkageError e) {
			return plugin.getClass().getName();
		}
	}

	private static void callParallel(String title, List<IModPlugin> plugins, Consumer<IModPlugin> func) {
		int threads = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
		ClassLoader contextLoader = Thread.currentThread().getContextClassLoader();
		LOGGER.info("NEI registers JEI recipes from {} plugins across {} worker threads", plugins.size(), threads);

		// Slowest at the last start first, so the longest plugin is not the last one a worker begins. What each plugin
		// registered still goes in below in the plugins' own order.
		List<String> uids = new ArrayList<>(plugins.size());
		for (IModPlugin plugin : plugins) {
			uids.add(uidOf(plugin));
		}
		int[] order = PluginTimes.order(uids);
		AtomicInteger index = new AtomicInteger();
		AtomicInteger workerNum = new AtomicInteger();
		// what each plugin registered on a worker, by its place in the list; null for a plugin that threw there
		@SuppressWarnings("unchecked")
		List<Runnable>[] registered = new List[plugins.size()];
		ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
			Thread t = new Thread(r, "NEI JEI loader worker " + workerNum.incrementAndGet());
			t.setDaemon(true);
			// a little below the game's own threads: where the system honours it (Windows), frames come first while this runs
			t.setPriority(Thread.NORM_PRIORITY - 1);
			t.setContextClassLoader(contextLoader);
			return t;
		});

		HostStarter.beginParallelRecipes();
		try {
			Future<?>[] futures = new Future<?>[threads];
			for (int i = 0; i < threads; i++) {
				futures[i] = pool.submit(() -> {
					HostStarter.setParallelWorker(true);
					try {
						while (true) {
							int turn = index.getAndIncrement();
							if (turn >= order.length) {
								return;
							}
							int next = order[turn];
							IModPlugin plugin = plugins.get(next);
							long start = System.nanoTime();
							RecipeRegistration.beginWorkerPlugin();
							HostStarter.setPluginPlace(next);
							try {
								func.accept(plugin);
							} catch (RuntimeException | LinkageError e) {
								// Discard any partial additions and retry serially on the main loader thread.
								RecipeRegistration.abortWorkerPlugin();
								HostStarter.dropPluginEdits(next);
								LOGGER.info("NEI queues {} for serial retry after {}: {}",
									plugin.getPluginUid(), e.getClass().getSimpleName(), e.getMessage());
								continue;
							}
							registered[next] = RecipeRegistration.takeWorkerPlugin();
							long elapsedNs = System.nanoTime() - start;
							PluginTimes.took(uids.get(next), elapsedNs / 1_000_000L);
							if (elapsedNs >= 1_000_000_000L) {
								LOGGER.info("{}: {} took {} ms", title, plugin.getPluginUid(), elapsedNs / 1_000_000L);
							}
						}
					} finally {
						HostStarter.setPluginPlace(-1);
						HostStarter.setParallelWorker(false);
					}
				});
			}
			for (Future<?> future : futures) {
				try {
					future.get();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				} catch (java.util.concurrent.ExecutionException e) {
					LOGGER.warn("NEI JEI loader worker failed: {}", String.valueOf(e.getCause()));
				}
			}
		} catch (RuntimeException | Error e) {
			HostStarter.flushParallelRecipes();
			throw e;
		} finally {
			pool.shutdownNow();
		}
		PluginTimes.save(uids);

		// The recipes go in on this thread in the plugins' own order, as with JEI's one-thread start; a plugin that threw
		// on a worker (or that no worker got to) registers here, in its place.
		int retried = 0;
		try {
		try (PluginCallerTimer timer = new PluginCallerTimer()) {
			for (int i = 0; i < plugins.size(); i++) {
				IModPlugin plugin = plugins.get(i);
				List<Runnable> adds = registered[i];
				if (adds == null) {
					retried++;
					HostStarter.setPluginPlace(i);
					try {
						callOne(title, plugin, func, timer);
					} finally {
						HostStarter.setPluginPlace(-1);
					}
					continue;
				}
				try {
					for (Runnable add : adds) {
						add.run();
					}
				} catch (RuntimeException | LinkageError e) {
					if (plugin instanceof VanillaPlugin) {
						throw e;
					}
					LOGGER.error("Caught an error from mod plugin: {} {}", plugin.getClass(), plugin.getPluginUid(), e);
					HostStarter.pluginFailed(plugin.getClass().getName(), e);
				}
			}
		}
		} finally {
			// the ingredients that plugins added or removed meanwhile, on the client thread, after the recipes as before
			HostStarter.flushParallelRecipes();
		}
		if (retried > 0) {
			LOGGER.info("NEI ran {} plugin(s) on the loader thread after parallel {}", retried, title);
		}
	}
}
