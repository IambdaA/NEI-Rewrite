package codechicken.nei.jei.start;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import codechicken.nei.NEIConfig;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.helpers.IColorHelper;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.transfer.IRecipeTransferManager;
import mezz.jei.api.runtime.IScreenHelper;
import mezz.jei.api.search.ISearchStorageBuilderFactory;
import mezz.jei.common.Internal;
import mezz.jei.common.config.ConfigManager;
import mezz.jei.common.config.IIngredientFilterConfig;
import mezz.jei.common.config.JeiClientConfigs;
import mezz.jei.common.network.ClientConnectionHelper;
import mezz.jei.common.network.IConnectionToServer;
import mezz.jei.common.network.packets.PacketRecipeTransferResult;
import mezz.jei.common.platform.Services;
import mezz.jei.common.recipes.VanillaClientRecipeLoader;
import mezz.jei.common.util.ChatUtil;
import mezz.jei.common.util.LoggedTimer;
import mezz.jei.common.util.RegistryUtil;
import mezz.jei.common.util.Translator;
import mezz.jei.library.color.ColorHelper;
import mezz.jei.library.config.ColorNameConfig;
import mezz.jei.library.config.EditModeConfig;
import mezz.jei.library.config.ModIdFormatConfig;
import mezz.jei.library.config.RecipeCategorySortingConfig;
import mezz.jei.library.focus.FocusFactory;
import mezz.jei.library.ingredients.IngredientManager;
import mezz.jei.library.ingredients.subtypes.SubtypeManager;
import mezz.jei.library.load.PluginCaller;
import mezz.jei.library.load.PluginLoader;
import mezz.jei.library.load.registration.RuntimeRegistration;
import mezz.jei.library.plugins.vanilla.VanillaPlugin;
import mezz.jei.library.recipes.RecipeManager;
import mezz.jei.library.runtime.JeiHelpers;
import mezz.jei.library.runtime.JeiRuntime;
import mezz.jei.library.startup.IStopCallback;
import mezz.jei.library.startup.PluginAwareJeiFeatures;
import mezz.jei.library.startup.StartData;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads an installed JEI's recipes in the background, the way NEI's built-in JEI does it (see the host's HostStarter,
 * which this follows). JEI 15.59 does its whole start on the client thread, so the game froze on world join until every
 * plugin had registered its recipes: 34 seconds in All the Mods 9 Expert.
 * <p>
 * JeiStarterMixin hands JEI's start and stop to this class, together with the fields JEI's constructor filled. The start
 * runs in three parts:
 * <ol>
 * <li>on the client thread: configs, subtypes, ingredients (they read the creative tabs) and JEI's helpers;</li>
 * <li>on the thread "NEI JEI loader": recipe categories, catalysts, recipes, transfer handlers and GUI handlers;</li>
 * <li>back on the client thread: the runtime is built and sent to the plugins.</li>
 * </ol>
 * JEI's own start runs instead when NEI's option jeiBackgroundStart is off (or {@code -Dnei.jeihost.syncStart=true}), and
 * when NEI can't watch for plugin errors (PluginCallerMixin missing). If a plugin throws in part 2, the result is thrown
 * away and JEI's own start runs on the client thread. A plugin that throws there too is broken either way. One that only
 * fails in the background turns background loading off until the game is restarted.
 * <p>
 * JeiFixPlugin only lets the mixins in when every JEI class, method and field this class uses is in the installed JEI
 * with the same signature. With a JEI whose start looks different, JEI starts as it always did.
 * <p>
 * JEI's own GUI plugin (jei:forge_gui or jei:fabric_gui) gets no runtime: NEI draws the item list, bookmarks and recipe
 * screens and hands mods its own versions of them (NEIJeiPlugin.registerRuntime), so JEI's would only be built to stay
 * hidden. Building them took about 6 s of the client thread in All the Mods 9 Expert, mostly JEI's item search. NEI's
 * built-in JEI has no GUI either, and JEI 30 and later get disableJeiGui.
 */
public final class InstalledJeiStarter {
	private static final Logger LOGGER = LoggerFactory.getLogger(InstalledJeiStarter.class);
	private static final String VANILLA_SERVER_BRAND = "vanilla";
	/** JeiFixPlugin sets this system property once PluginCallerMixin is in JEI's PluginCaller. */
	public static final String PLUGIN_CALLER_HOOKED = "nei.jei.pluginCallerHooked";

	/** The plugins that threw since the last {@link #clearFailures()}, by class name (from PluginCallerMixin). */
	private static final Set<String> FAILED = new LinkedHashSet<>();

	private static volatile Thread loaderThread;
	private static final ExecutorService LOADER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "NEI JEI loader");
		t.setDaemon(true);
		loaderThread = t;
		return t;
	});

	/** Recipes added from other threads while part 2 runs (guards {@link #backgroundRunning} too). */
	private static final List<LateAdd<?>> LATE_ADDS = new ArrayList<>();
	private static boolean backgroundRunning;

	private record LateAdd<T>(RecipeType<T> type, List<T> recipes) {
		void addTo(IRecipeManager recipeManager) {
			recipeManager.addRecipes(type, recipes);
		}
	}

	// JEI's JeiStarter fields
	private final StartData data;
	private final List<IModPlugin> plugins;
	private final VanillaPlugin vanillaPlugin;
	private final ModIdFormatConfig modIdFormatConfig;
	private final ColorNameConfig colorNameConfig;
	private final RecipeCategorySortingConfig recipeCategorySortingConfig;
	private final ConfigManager configManager;
	private final JeiClientConfigs jeiClientConfigs;
	/** JEI's own start, and whether JEI's own start is running (its field running). */
	private final Runnable jeiStart;
	private final BooleanSupplier jeiRunning;

	// client thread only
	private final List<IStopCallback> stopCallbacks = new ArrayList<>();
	/** The plugins that get the runtime: all but JEI's GUI plugin. */
	private List<IModPlugin> runtimePlugins = List.of();
	/** NEI started this runtime (JEI's own start sets its own flag instead). */
	private boolean running;
	/** JEI's own start is running, called from here: the mixin lets it through. */
	private boolean inJeiStart;
	/** Changes on every stop: a background part started before it is thrown away. */
	private int generation;
	/** A background part is running. */
	private boolean loading;
	/** start() was called while a background part was still running; it runs once that part is done. */
	private boolean startPending;
	/** A plugin failed only in the background: JEI loads on the client thread until the game is restarted. */
	private boolean backgroundOff;
	/** Plugins that also threw on the client thread: their failure in the background says nothing about threads. */
	private final Set<String> failsAnyway = new HashSet<>();

	/** What part 1 makes. */
	private record Early(IngredientManager ingredientManager, JeiHelpers jeiHelpers, EditModeConfig editModeConfig) {}

	/** What part 2 makes. */
	private record Late(RecipeManager recipeManager, IRecipeTransferManager recipeTransferManager, IScreenHelper screenHelper,
		ISearchStorageBuilderFactory searchStorageBuilderFactory) {}

	public InstalledJeiStarter(StartData data, List<IModPlugin> plugins, VanillaPlugin vanillaPlugin, ModIdFormatConfig modIdFormatConfig,
		ColorNameConfig colorNameConfig, RecipeCategorySortingConfig recipeCategorySortingConfig, ConfigManager configManager,
		JeiClientConfigs jeiClientConfigs, Runnable jeiStart, BooleanSupplier jeiRunning) {
		this.data = data;
		this.plugins = plugins;
		this.vanillaPlugin = vanillaPlugin;
		this.modIdFormatConfig = modIdFormatConfig;
		this.colorNameConfig = colorNameConfig;
		this.recipeCategorySortingConfig = recipeCategorySortingConfig;
		this.configManager = configManager;
		this.jeiClientConfigs = jeiClientConfigs;
		this.jeiStart = jeiStart;
		this.jeiRunning = jeiRunning;
	}

	/** Called by PluginCallerMixin when a plugin throws, on whichever thread it ran. JEI passes the plugin's class. */
	public static void pluginFailed(Object pluginClass) {
		String name = pluginClass instanceof Class<?> c ? c.getName() : String.valueOf(pluginClass);
		synchronized (FAILED) {
			FAILED.add(name);
		}
	}

	private static void clearFailures() {
		synchronized (FAILED) {
			FAILED.clear();
		}
	}

	private static Set<String> failures() {
		synchronized (FAILED) {
			return new LinkedHashSet<>(FAILED);
		}
	}

	/**
	 * Called by RecipeRegistrationMixin for every addRecipes. While part 2 runs, a call from any thread but the loader
	 * keeps the recipes for later instead of adding them next to the loader.
	 * @return true if the recipes were kept for later
	 */
	public static <T> boolean addLater(RecipeType<T> type, List<T> recipes) {
		if (type == null || recipes == null || Thread.currentThread() == loaderThread) {
			return false;
		}
		synchronized (LATE_ADDS) {
			if (!backgroundRunning) {
				return false;
			}
			LATE_ADDS.add(new LateAdd<>(type, new ArrayList<>(recipes)));
			return true;
		}
	}

	private static void beginBackground() {
		synchronized (LATE_ADDS) {
			LATE_ADDS.clear();
			backgroundRunning = true;
		}
	}

	/** Ends part 2 and returns the recipes kept meanwhile. */
	private static List<LateAdd<?>> endBackground() {
		synchronized (LATE_ADDS) {
			backgroundRunning = false;
			List<LateAdd<?>> lateAdds = new ArrayList<>(LATE_ADDS);
			LATE_ADDS.clear();
			return lateAdds;
		}
	}

	/** Adds the recipes kept during part 2 to a recipe manager, on the client thread. */
	private static void addLate(IRecipeManager recipeManager, List<LateAdd<?>> lateAdds) {
		int count = 0;
		for (LateAdd<?> lateAdd : lateAdds) {
			try {
				lateAdd.addTo(recipeManager);
				count += lateAdd.recipes().size();
			} catch (RuntimeException e) {
				LOGGER.error("NEI could not add {} recipes of type {} that a mod gave JEI while it loaded", lateAdd.recipes().size(), lateAdd.type().getUid(), e);
			}
		}
		if (count > 0) {
			LOGGER.info("NEI added {} recipes that mods gave JEI while it loaded in the background", count);
		}
	}

	private static boolean backgroundWanted() {
		return !Boolean.getBoolean("nei.jeihost.syncStart") && NEIConfig.JEI_BACKGROUND_START.getAsBoolean();
	}

	/**
	 * JEI's JeiStarter.start().
	 * @return false to let JEI's own start run
	 */
	public boolean start() {
		if (inJeiStart || jeiRunning.getAsBoolean()) {
			return false;
		}
		if (running) {
			LOGGER.error("Failed to start JEI, it is already running.");
			return true;
		}
		if (loading) {
			startPending = true;
			return true;
		}
		if (backgroundOff || !backgroundWanted()) {
			return false;
		}
		if (System.getProperty(PLUGIN_CALLER_HOOKED) == null) {
			LOGGER.warn("NEI can't see plugin errors in this JEI, so JEI loads on the client thread as usual");
			backgroundOff = true;
			return false;
		}

		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		if (level == null) {
			return false; // JEI's own start reports it
		}
		if (!Internal.hasClientRecipes()) {
			List<Recipe<?>> vanillaRecipes = VanillaClientRecipeLoader.getVanillaRecipes();
			if (!vanillaRecipes.isEmpty()) {
				Internal.setClientFallbackRecipes(vanillaRecipes);
				level.getRecipeManager().replaceRecipes(vanillaRecipes);
			}
		}
		RegistryUtil.setRegistryAccess(level.registryAccess());

		LoggedTimer totalTime = new LoggedTimer();
		totalTime.start("Starting JEI");
		long clientStart = System.nanoTime();
		this.configManager.onJeiStarted();

		clearFailures();
		Early early = startEarly();
		long clientMs = (System.nanoTime() - clientStart) / 1_000_000;
		int startedFor = generation;
		loading = true;
		clearFailures();
		beginBackground();
		LOGGER.info("NEI loads JEI's recipes in the background; the world can be played meanwhile");
		CompletableFuture.supplyAsync(() -> startLate(early), LOADER)
			.whenComplete((late, error) -> minecraft.execute(() -> afterBackground(early, late, error, startedFor, totalTime, clientMs)));
		return true;
	}

	/** Back on the client thread once part 2 is done (or threw). */
	private void afterBackground(Early early, Late late, Throwable error, int startedFor, LoggedTimer totalTime, long clientMs) {
		loading = false;
		if (startedFor != generation || Minecraft.getInstance().level == null) {
			// stopped (left the world, new recipes or tags, a resource reload) while loading: this result is stale, and
			// recipes added to it meanwhile go with it, as they would have with JEI's own start
			endBackground();
			runStopCallbacks();
			if (startPending) {
				startPending = false;
				runStart();
			} else {
				RegistryUtil.setRegistryAccess(null);
			}
			return;
		}
		startPending = false;

		Set<String> failed = failures();
		failed.removeAll(failsAnyway);
		if (error != null || !failed.isEmpty()) {
			List<LateAdd<?>> lateAdds = endBackground();
			LOGGER.warn("JEI plugins failed while NEI loaded JEI in the background ({}); loading JEI on the client thread instead",
				error != null ? error.toString() : String.join(", ", failed), error);
			runStopCallbacks();
			RegistryUtil.setRegistryAccess(null);
			clearFailures();
			startJeiItself();
			EvilCraftRecipes.recover();
			if (Internal.getOptionalJeiRuntime().isPresent()) {
				addLate(Internal.getJeiRuntime().getRecipeManager(), lateAdds);
			}
			Set<String> failedHere = failures();
			for (String plugin : failed) {
				if (failedHere.contains(plugin)) {
					failsAnyway.add(plugin);
				} else {
					backgroundOff = true;
				}
			}
			if (backgroundOff || error != null) {
				backgroundOff = true;
				LOGGER.warn("NEI loads JEI on the client thread until the game is restarted");
			}
			return;
		}

		long finishStart = System.nanoTime();
		EvilCraftRecipes.recover();
		addLate(late.recipeManager(), endBackground());
		finish(early, late, totalTime);
		LOGGER.info("NEI loaded JEI in the background; the client thread was busy for {} ms of it",
			clientMs + (System.nanoTime() - finishStart) / 1_000_000);
	}

	/** A start that waited for a stale background part: in the background again, or JEI's own. */
	private void runStart() {
		if (!start()) {
			startJeiItself();
		}
	}

	/** JEI's own start, every part on the client thread. */
	private void startJeiItself() {
		inJeiStart = true;
		try {
			jeiStart.run();
		} finally {
			inJeiStart = false;
		}
	}

	/** Part 1, on the client thread. */
	private Early startEarly() {
		PluginCaller.callOnPlugins("Configuring JEI", plugins, p -> p.configureJei(new PluginAwareJeiFeatures(Internal.getJeiFeatures(), p)));

		IColorHelper colorHelper = new ColorHelper(colorNameConfig);
		IIngredientFilterConfig ingredientFilterConfig = jeiClientConfigs.getIngredientFilterConfig();
		SubtypeManager subtypeManager = PluginLoader.registerSubtypes(data);
		IngredientManager ingredientManager = PluginLoader.registerIngredients(data, subtypeManager, colorHelper, ingredientFilterConfig);
		stopCallbacks.add(ingredientManager::onRuntimeStopped);

		FocusFactory focusFactory = new FocusFactory(ingredientManager);

		Path configDir = Services.PLATFORM.getConfigHelper().createJeiConfigDir();
		EditModeConfig editModeConfig = new EditModeConfig(new EditModeConfig.FileSerializer(configDir.resolve("blacklist.json"), configDir.resolve("blacklist.cfg")), ingredientManager);

		JeiHelpers jeiHelpers = PluginLoader.createJeiHelpers(plugins, modIdFormatConfig, colorHelper, editModeConfig, focusFactory, ingredientManager, subtypeManager);
		stopCallbacks.add(jeiHelpers::onRuntimeStopped);
		return new Early(ingredientManager, jeiHelpers, editModeConfig);
	}

	/** Part 2, the slow one, on the loader thread. */
	private Late startLate(Early early) {
		RecipeManager recipeManager = PluginLoader.createRecipeManager(
			plugins,
			vanillaPlugin,
			recipeCategorySortingConfig,
			early.jeiHelpers(),
			early.ingredientManager()
		);
		IRecipeTransferManager recipeTransferManager = PluginLoader.createRecipeTransferManager(
			plugins,
			vanillaPlugin,
			early.jeiHelpers(),
			data.serverConnection()
		);
		IScreenHelper screenHelper = PluginLoader.createGuiScreenHelper(plugins, early.jeiHelpers(), early.ingredientManager());
		ISearchStorageBuilderFactory searchStorageBuilderFactory = PluginLoader.createSearchStorageFactory(plugins);
		return new Late(recipeManager, recipeTransferManager, screenHelper, searchStorageBuilderFactory);
	}

	/** Part 3, on the client thread: the runtime is built and sent to the plugins. */
	private void finish(Early early, Late late, LoggedTimer totalTime) {
		LoggedTimer timer = new LoggedTimer();
		timer.start("Building runtime");
		RuntimeRegistration runtimeRegistration = new RuntimeRegistration(
			late.recipeManager(),
			early.jeiHelpers(),
			early.editModeConfig(),
			early.ingredientManager(),
			late.recipeTransferManager(),
			late.screenHelper(),
			late.searchStorageBuilderFactory()
		);
		runtimePlugins = withoutJeiGui();
		PluginCaller.callOnPlugins("Registering Runtime", runtimePlugins, p -> p.registerRuntime(runtimeRegistration));

		JeiRuntime jeiRuntime = new JeiRuntime(
			late.recipeManager(),
			early.ingredientManager(),
			data.keyBindings(),
			early.jeiHelpers(),
			late.screenHelper(),
			late.recipeTransferManager(),
			early.editModeConfig(),
			runtimeRegistration.getIngredientListOverlay(),
			runtimeRegistration.getBookmarkOverlay(),
			runtimeRegistration.getBookmarkManager(),
			runtimeRegistration.getRecipesGui(),
			runtimeRegistration.getIngredientFilter(),
			configManager
		);
		timer.stop();

		PluginCaller.callOnPlugins("Sending Runtime", runtimePlugins, p -> p.onRuntimeAvailable(jeiRuntime));
		Internal.setRuntime(jeiRuntime);
		this.running = true;

		totalTime.stop();

		verifyClientRecipes(Minecraft.getInstance());
	}

	/** The plugins without JEI's own GUI plugin (see the class comment). */
	private List<IModPlugin> withoutJeiGui() {
		List<IModPlugin> kept = new ArrayList<>(plugins.size());
		for (IModPlugin plugin : plugins) {
			ResourceLocation uid;
			try {
				uid = plugin.getPluginUid();
			} catch (RuntimeException | LinkageError e) {
				uid = null;
			}
			if (uid != null && uid.getNamespace().equals("jei") && uid.getPath().endsWith("_gui")) {
				LOGGER.info("NEI skips JEI's own item list and recipe screens ({}): NEI shows its own", uid);
			} else {
				kept.add(plugin);
			}
		}
		return kept;
	}

	private void runStopCallbacks() {
		for (IStopCallback stopCallback : stopCallbacks) {
			stopCallback.onRuntimeStopped();
		}
		stopCallbacks.clear();
	}

	private void verifyClientRecipes(Minecraft minecraft) {
		IConnectionToServer serverConnection = data.serverConnection();
		List<Recipe<?>> clientRecipes = Internal.getClientSyncedRecipes();
		boolean showWarning = jeiClientConfigs.getClientConfig().isRecipeSyncWarningEnabled();

		if (Internal.hasClientSyncedRecipes() && clientRecipes.isEmpty()) {
			String key = "jei.message.server.recipe.sync.error";
			if (showWarning) {
				writeChatMessage(minecraft, Component.translatable(key).withStyle(ChatFormatting.RED));
			}
			LOGGER.error(Translator.translateToLocal(key));
		} else if (Internal.hasClientFallbackRecipes()) {
			if (!serverConnection.isJeiOnServer() &&
				serverConnection.isSameModLoader()
			) {
				String key = "jei.message.server.recipe.sync.jei.missing";
				String serverBrand = ClientConnectionHelper.getServerBrand();
				if (showWarning) {
					writeChatMessage(minecraft, Component.translatable(key, serverBrand).withStyle(ChatFormatting.RED));
				}
				LOGGER.warn(Translator.translateToLocalFormatted(key, serverBrand));
			} else if (ClientConnectionHelper.hasServerBrand(VANILLA_SERVER_BRAND)) {
				String key = "jei.message.server.recipe.sync.vanilla";
				if (showWarning) {
					writeChatMessage(minecraft, Component.translatable(key).withStyle(ChatFormatting.YELLOW));
				}
				LOGGER.warn(Translator.translateToLocal(key));
			} else {
				String key = "jei.message.server.recipe.sync.unavailable";
				String serverBrand = ClientConnectionHelper.getServerBrand();
				if (showWarning) {
					writeChatMessage(minecraft, Component.translatable(key, serverBrand).withStyle(ChatFormatting.RED));
				}
				LOGGER.warn(Translator.translateToLocalFormatted(key, serverBrand));
			}
		}
	}

	private static void writeChatMessage(Minecraft minecraft, Component component) {
		LocalPlayer player = minecraft.player;
		if (player != null) {
			ChatUtil.writeChatMessage(player, component);
		}
	}

	/**
	 * JEI's JeiStarter.stop().
	 * @return false to let JEI's own stop run (it does nothing unless JEI's own start ran)
	 */
	public boolean stop() {
		generation++;
		startPending = false;
		if (!running) {
			// a background part still running is thrown away when it is done (afterBackground)
			return false;
		}
		this.running = false;

		LOGGER.info("Stopping JEI");

		PluginCaller.callOnPlugins("Sending Runtime Unavailable", runtimePlugins, IModPlugin::onRuntimeUnavailable);
		PacketRecipeTransferResult.clearPendingRecipeTransfers();

		Internal.onRuntimeStopped();

		runStopCallbacks();
		RegistryUtil.setRegistryAccess(null);
		return true;
	}
}
