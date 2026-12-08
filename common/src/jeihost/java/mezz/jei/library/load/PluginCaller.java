package mezz.jei.library.load;

import com.google.common.base.Stopwatch;
import codechicken.nei.jeihost.HostStarter;
import mezz.jei.api.IModPlugin;
import mezz.jei.common.util.TimeUtil;
import mezz.jei.library.plugins.vanilla.VanillaPlugin;
import net.minecraft.resources.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;
import java.util.function.Consumer;

/**
 * NEI's copy of JEI 15.59's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), used in NEI's JEI
 * host in place of JEI's own. The only change: it tells {@link HostStarter} which plugin threw and what it threw, so a
 * plugin that fails while NEI loads JEI in the background can be loaded again on the client thread.
 */
public class PluginCaller {
	private static final Logger LOGGER = LogManager.getLogger();

	public static void callOnPlugins(String title, List<IModPlugin> plugins, Consumer<IModPlugin> func) {
		LOGGER.info("{}...", title);
		Stopwatch stopwatch = Stopwatch.createStarted();

		try (PluginCallerTimer timer = new PluginCallerTimer()) {
			for (IModPlugin plugin : plugins) {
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
		}

		LOGGER.info("{} took {}", title, TimeUtil.toHumanString(stopwatch.elapsed()));
	}
}
