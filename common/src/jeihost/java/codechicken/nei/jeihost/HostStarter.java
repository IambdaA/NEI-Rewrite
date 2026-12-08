package codechicken.nei.jeihost;

import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.gui.builder.IIngredientAcceptor;
import mezz.jei.api.helpers.IColorHelper;
import mezz.jei.api.recipe.advanced.IRecipeButtonControllerFactory;
import mezz.jei.api.recipe.advanced.IRecipeManagerPlugin;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.category.extensions.IRecipeCategoryDecorator;
import mezz.jei.api.recipe.transfer.IRecipeTransferManager;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IScreenHelper;
import mezz.jei.api.runtime.config.IJeiConfigManager;
import mezz.jei.api.search.ISearchStorageBuilderFactory;
import mezz.jei.common.Internal;
import mezz.jei.common.config.ClientConfigs;
import mezz.jei.common.config.ConfigManagerAdapter;
import mezz.jei.common.network.ClientConnectionHelper;
import mezz.jei.common.network.IConnectionToServer;
import mezz.jei.common.network.packets.PacketRecipeTransferResult;
import mezz.jei.common.platform.Services;
import mezz.jei.common.recipes.BrewingExtensionHelper;
import mezz.jei.common.recipes.VanillaClientRecipeLoader;
import mezz.jei.common.util.ChatUtil;
import mezz.jei.common.util.ErrorUtil;
import mezz.jei.common.util.LoggedTimer;
import mezz.jei.common.util.RegistryUtil;
import mezz.jei.common.util.Translator;
import mezz.jei.library.color.ColorHelper;
import mezz.jei.library.config.ColorNameConfig;
import mezz.jei.library.config.EditModeConfig;
import mezz.jei.library.config.JeiConfigData;
import mezz.jei.library.config.ModIdFormatConfig;
import mezz.jei.library.config.RecipeCategorySortingConfig;
import mezz.jei.library.focus.FocusFactory;
import mezz.jei.library.helpers.CodecHelper;
import mezz.jei.library.ingredients.IngredientManager;
import mezz.jei.library.ingredients.subtypes.SubtypeManager;
import mezz.jei.library.load.PluginCaller;
import mezz.jei.library.load.PluginHelper;
import mezz.jei.library.load.PluginLoader;
import mezz.jei.library.load.registration.AdvancedRegistration;
import mezz.jei.library.load.registration.RecipeCatalystRegistration;
import mezz.jei.library.load.registration.RecipeCategoryRegistration;
import mezz.jei.library.load.registration.RecipeManagerPluginHelper;
import mezz.jei.library.load.registration.RecipeRegistration;
import mezz.jei.library.load.registration.RuntimeRegistration;
import mezz.jei.library.load.registration.VanillaCategoryExtensionRegistration;
import mezz.jei.library.plugins.jei.JeiInternalPlugin;
import mezz.jei.library.plugins.vanilla.VanillaPlugin;
import mezz.jei.library.plugins.vanilla.anvil.SmithingRecipeCategory;
import mezz.jei.library.plugins.vanilla.crafting.CraftingRecipeCategory;
import mezz.jei.library.recipes.RecipeManager;
import mezz.jei.library.recipes.RecipeManagerInternal;
import mezz.jei.library.runtime.JeiHelpers;
import mezz.jei.library.runtime.JeiRuntime;
import mezz.jei.library.startup.IStopCallback;
import mezz.jei.library.startup.PluginAwareJeiFeatures;
import mezz.jei.library.startup.StartData;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Starts JEI's library for NEI's JEI host. Based on JEI 29.53's {@code JeiStarter} (Just Enough Items, MIT License,
 * Copyright (c) 2014-2015 mezz).
 * <p>
 * JEI does all of its start on the client thread, so the game froze on world join until every plugin had registered its
 * recipes. Here the start is split in three parts:
 * <ol>
 * <li>on the client thread: configs, subtypes, ingredients (they read the creative tabs), JEI's helpers and the recipe
 * categories;</li>
 * <li>on a background thread: catalysts, recipes, transfer handlers and GUI handlers, the slow part;</li>
 * <li>back on the client thread: the runtime is built and sent to the plugins.</li>
 * </ol>
 * The world is playable during part 2. NEI shows the game's own recipes until JEI's arrive.
 * <p>
 * The categories stay in part 1 because measuring text loads the font's glyphs onto the graphics card, and since
 * Minecraft 26.x that only works on the client thread. JEI's fuel category measures its text when it is created, so
 * with the categories in part 2 every background start failed and fell back to the client thread.
 * <p>
 * Some plugins may only work on the client thread. Several hide items in registerRecipes with the ingredient manager's
 * removeIngredientsAtRuntime, which JEI only allows on the client thread (Blue Skies, Theurgy and Delightful in All the
 * Mods 9): {@link #forPlugins} runs those calls on the client thread while the plugin waits. If a plugin throws during
 * part 2 in a way that could come from the thread, the result is thrown away and the whole start runs again on the
 * client thread, as JEI does it. A plugin that throws there too is broken either way and does not stop the next
 * background start. One that only fails in the background turns background loading off until the game is restarted.
 * A plugin built for another JEI ({@code LinkageError}) or one that throws a {@code NullPointerException} fails the
 * same way on any thread, so it doesn't cause that reload. NEI's option jeiBackgroundStart (or
 * {@code -Dnei.jeihost.syncStart=true}) turns background loading off.
 * <p>
 * JEI's start also used to finish before the game handled the packets that come after the recipes. Some mods rely on
 * that: they keep their recipe registration and add recipes the server sends later. During part 2 such additions wait
 * ({@link #addLater}) and are added before part 3, and {@link EvilCraftRecipes} covers a mod whose packets arrive even
 * before its plugin registered.
 */
@SuppressWarnings({"deprecation", "removal"})
public final class HostStarter {
	private static final Logger LOGGER = LogManager.getLogger();
	private static final String VANILLA_SERVER_BRAND = "vanilla";

	/**
	 * The plugins that threw since the last {@link #clearFailures()}, by class name (from NEI's PluginCaller), and
	 * whether their first failure could come from the thread they ran on.
	 */
	private static final Map<String, Boolean> FAILED = new LinkedHashMap<>();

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

	private record LateAdd<T>(IRecipeType<T> type, List<T> recipes) {
		void addTo(RecipeManager recipeManager) {
			recipeManager.addRecipes(type, recipes);
		}
	}

	private final StartData data;
	private final List<IModPlugin> plugins;
	private final VanillaPlugin vanillaPlugin;
	private final ModIdFormatConfig modIdFormatConfig;
	private final ColorNameConfig colorNameConfig;
	private final RecipeCategorySortingConfig recipeCategorySortingConfig;
	private final IJeiConfigManager configManagerForPlugins;
	private final ClientConfigs jeiClientConfigs;
	private final List<IStopCallback> stopCallbacks = new ArrayList<>();
	private boolean running = false;

	// client thread only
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
	private record Early(IngredientManager ingredientManager, JeiHelpers jeiHelpers, EditModeConfig editModeConfig,
		ISearchStorageBuilderFactory searchStorageBuilderFactory, ContextMap contextMap, List<IRecipeCategory<?>> recipeCategories) {}

	/** What part 2 makes. */
	private record Late(RecipeManager recipeManager, IRecipeTransferManager recipeTransferManager, IScreenHelper screenHelper) {}

	public HostStarter(StartData data) {
		ErrorUtil.checkNotEmpty(data.plugins(), "plugins");
		this.data = data;
		this.plugins = data.plugins();
		PluginHelper.removePluginsWithCrashingUids(plugins);
		this.vanillaPlugin = PluginHelper.getPluginWithClass(VanillaPlugin.class, plugins)
			.orElseThrow(() -> new IllegalStateException("vanilla plugin not found"));
		JeiInternalPlugin jeiInternalPlugin = PluginHelper.getPluginWithClass(JeiInternalPlugin.class, plugins)
			.orElse(null);
		PluginHelper.sortPlugins(plugins, vanillaPlugin, jeiInternalPlugin);

		JeiConfigData configData = data.configData();
		this.jeiClientConfigs = configData.clientConfigs();
		this.configManagerForPlugins = ConfigManagerAdapter.create(
			jeiClientConfigs::registerRuntimeListenerRemoval
		);
		this.modIdFormatConfig = configData.modIdFormatConfig();
		this.colorNameConfig = configData.colorNameConfig();
		this.recipeCategorySortingConfig = new RecipeCategorySortingConfig(jeiClientConfigs);

		PluginCaller.callOnPlugins("Sending ConfigManager", plugins, p -> p.onConfigManagerAvailable(configManagerForPlugins));
	}

	/**
	 * Called by NEI's PluginCaller when a plugin throws, on whichever thread it ran. Only a plugin's first failure in a
	 * start decides its kind: a later one usually follows from it (a recipe type whose category failed to register).
	 */
	public static void pluginFailed(String pluginClass, Throwable error) {
		synchronized (FAILED) {
			FAILED.putIfAbsent(pluginClass, !failsOnAnyThread(error));
		}
	}

	/**
	 * A mod built for another JEI (a missing class, field or method) or a null value fails the same way on the client
	 * thread; anything else might be a call that only works there.
	 */
	static boolean failsOnAnyThread(Throwable error) {
		for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
			if (t instanceof LinkageError || t instanceof NullPointerException) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The ingredient manager as a plugin sees it during registration. On the loader thread, the two calls that JEI only
	 * allows on the client thread (addIngredientsAtRuntime and removeIngredientsAtRuntime, which some plugins use in
	 * registerRecipes to hide items) run there while the plugin waits, so the plugin goes on exactly as in JEI's own
	 * start. The client thread never waits on the loader thread, and no JEI runtime uses the manager before part 3.
	 */
	public static IIngredientManager forPlugins(IIngredientManager ingredientManager) {
		if (Thread.currentThread() != loaderThread) {
			return ingredientManager;
		}
		InvocationHandler handler = (proxy, method, args) -> {
			String name = method.getName();
			boolean clientOnly = name.equals("addIngredientsAtRuntime") || name.equals("removeIngredientsAtRuntime");
			if (!clientOnly || Thread.currentThread() != loaderThread) {
				return invoke(ingredientManager, method, args);
			}
			try {
				return Minecraft.getInstance().submit(() -> invoke(ingredientManager, method, args)).join();
			} catch (CompletionException e) {
				throw e.getCause() != null ? e.getCause() : e;
			}
		};
		return (IIngredientManager) Proxy.newProxyInstance(IIngredientManager.class.getClassLoader(),
			new Class<?>[] {IIngredientManager.class}, handler);
	}

	private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) {
		try {
			return method.invoke(target, args);
		} catch (InvocationTargetException e) {
			Throwable cause = e.getCause();
			if (cause instanceof RuntimeException runtime) throw runtime;
			if (cause instanceof Error error) throw error;
			throw new IllegalStateException(cause);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void clearFailures() {
		synchronized (FAILED) {
			FAILED.clear();
		}
	}

	/**
	 * Called by NEI's RecipeRegistration for every addRecipes. While part 2 runs, a call from any thread but the loader
	 * keeps the recipes for later instead of adding them next to the loader.
	 * @return true if the recipes were kept for later
	 */
	public static <T> boolean addLater(IRecipeType<T> type, List<T> recipes) {
		if (Thread.currentThread() == loaderThread) {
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

	/** Adds the recipes kept during part 2, on the client thread before the runtime is built. */
	private static void addLate(Late late, List<LateAdd<?>> lateAdds) {
		int count = 0;
		for (LateAdd<?> lateAdd : lateAdds) {
			try {
				lateAdd.addTo(late.recipeManager());
				count += lateAdd.recipes().size();
			} catch (RuntimeException e) {
				LOGGER.error("NEI could not add {} recipes of type {} that a mod gave JEI while it loaded", lateAdd.recipes().size(), lateAdd.type().getUid(), e);
			}
		}
		if (count > 0) {
			LOGGER.info("NEI added {} recipes that mods gave JEI while it loaded in the background", count);
		}
	}

	/**
	 * NEI's option jeiBackgroundStart. The host can't see NEI's classes, so it reads NEI's config file, at every start:
	 * a change counts from the next world you join.
	 */
	private static boolean backgroundWanted() {
		if (Boolean.getBoolean("nei.jeihost.syncStart")) {
			return false;
		}
		Path file = Services.PLATFORM.getConfigHelper().createJeiConfigDir().resolveSibling("notenoughitems-client.json");
		try (Reader in = Files.newBufferedReader(file)) {
			JsonElement value = JsonParser.parseReader(in).getAsJsonObject().get("jeiBackgroundStart");
			return value == null || value.getAsBoolean();
		} catch (NoSuchFileException e) {
			return true;
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("NEI could not read jeiBackgroundStart from {}: {}", file, e.toString());
			return true;
		}
	}

	/** The plugins that threw since the last {@link #clearFailures()}. */
	private static Set<String> failures() {
		synchronized (FAILED) {
			return new LinkedHashSet<>(FAILED.keySet());
		}
	}

	/** The plugins whose failure since the last {@link #clearFailures()} might come from the thread. */
	private static Set<String> threadFailures() {
		synchronized (FAILED) {
			Set<String> result = new LinkedHashSet<>();
			FAILED.forEach((plugin, thread) -> {
				if (thread) result.add(plugin);
			});
			return result;
		}
	}

	public void start() {
		if (running) {
			LOGGER.error("Failed to start JEI, it is already running.");
			return;
		}
		if (loading) {
			startPending = true;
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		if (level == null) {
			LOGGER.error("Failed to start JEI, there is no Minecraft client level.");
			return;
		}
		RegistryAccess registryAccess = level.registryAccess();
		RegistryUtil.setRegistryAccess(registryAccess);
		ContextMap contextMap = SlotDisplayContext.fromLevel(level);

		if (!Internal.hasClientRecipes()) {
			RecipeMap vanillaRecipes = VanillaClientRecipeLoader.getVanillaRecipes(registryAccess);
			if (!vanillaRecipes.values().isEmpty()) {
				Internal.setClientFallbackRecipes(vanillaRecipes);
			}
		}

		LoggedTimer totalTime = new LoggedTimer();
		totalTime.start("Starting JEI");
		long clientStart = System.nanoTime();

		if (backgroundOff || !backgroundWanted()) {
			startOnClientThread(registryAccess, contextMap, totalTime, clientStart, List.of());
			return;
		}

		clearFailures();
		Early early = startEarly(registryAccess, contextMap);
		long clientMs = (System.nanoTime() - clientStart) / 1_000_000;
		int startedFor = generation;
		loading = true;
		clearFailures();
		beginBackground();
		LOGGER.info("NEI loads JEI's recipes in the background; the world can be played meanwhile");
		CompletableFuture.supplyAsync(() -> startLate(early), LOADER)
			.whenComplete((late, error) -> minecraft.execute(() -> afterBackground(early, late, error, startedFor, totalTime, clientMs)));
	}

	/** Back on the client thread once part 2 is done (or threw). */
	private void afterBackground(Early early, Late late, Throwable error, int startedFor, LoggedTimer totalTime, long clientMs) {
		loading = false;
		Minecraft minecraft = Minecraft.getInstance();
		if (startedFor != generation || minecraft.level == null) {
			// stopped (left the world, new recipes or tags, a resource reload) while loading: this result is stale, and
			// recipes added to it meanwhile go with it, as they would have with JEI's own start
			endBackground();
			dropLate(late);
			runStopCallbacks();
			if (startPending) {
				startPending = false;
				start();
			} else {
				RegistryUtil.setRegistryAccess(null);
			}
			return;
		}
		startPending = false;

		Set<String> brokenAnyway = failures();
		Set<String> failed = threadFailures();
		brokenAnyway.removeAll(failed);
		if (!brokenAnyway.isEmpty()) {
			LOGGER.warn("JEI plugins failed in a way that doesn't depend on the thread, so NEI keeps loading JEI in the background without them: {}",
				String.join(", ", brokenAnyway));
		}
		failed.removeAll(failsAnyway);
		if (error != null || !failed.isEmpty()) {
			List<LateAdd<?>> lateAdds = endBackground();
			LOGGER.warn("JEI plugins failed while NEI loaded JEI in the background ({}); loading JEI on the client thread instead",
				error != null ? error.toString() : String.join(", ", failed), error);
			dropLate(late);
			runStopCallbacks();
			clearFailures();
			startOnClientThread(minecraft.level.registryAccess(), early.contextMap(), totalTime, System.nanoTime(), lateAdds);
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
		addLate(late, endBackground());
		finish(early, late, totalTime);
		LOGGER.info("NEI loaded JEI in the background; the client thread was busy for {} ms of it",
			clientMs + (System.nanoTime() - finishStart) / 1_000_000);
	}

	/** A part 2 result that won't be used: its recipe manager still listens to a config. */
	private static void dropLate(Late late) {
		if (late != null) {
			late.recipeManager().onRuntimeStopped();
		}
	}

	/** JEI's own way: every part on the client thread. lateAdds: kept during a background part this replaces. */
	private void startOnClientThread(RegistryAccess registryAccess, ContextMap contextMap, LoggedTimer totalTime, long clientStart,
		List<LateAdd<?>> lateAdds) {
		Early early = startEarly(registryAccess, contextMap);
		Late late = startLate(early);
		EvilCraftRecipes.recover();
		addLate(late, lateAdds);
		finish(early, late, totalTime);
		LOGGER.info("NEI loaded JEI on the client thread in {} ms", (System.nanoTime() - clientStart) / 1_000_000);
	}

	/** Part 1, on the client thread. */
	private Early startEarly(RegistryAccess registryAccess, ContextMap contextMap) {
		PluginCaller.callOnPlugins("Configuring JEI", plugins, p -> p.configureJei(new PluginAwareJeiFeatures(Internal.getJeiFeatures(), p)));

		IColorHelper colorHelper = new ColorHelper(colorNameConfig);
		SubtypeManager subtypeManager = PluginLoader.registerSubtypes(data);
		IngredientManager ingredientManager = PluginLoader.registerIngredients(
			data,
			subtypeManager,
			colorHelper,
			contextMap
		);
		stopCallbacks.add(ingredientManager::onRuntimeStopped);

		FocusFactory focusFactory = new FocusFactory(ingredientManager);
		CodecHelper codecHelper = new CodecHelper(ingredientManager, focusFactory);

		Path configDir = Services.PLATFORM.getConfigHelper().createJeiConfigDir();
		EditModeConfig.FileSerializer editModeSerializer = new EditModeConfig.FileSerializer(
			configDir.resolve("blacklist.json"),
			registryAccess,
			codecHelper
		);
		EditModeConfig editModeConfig = new EditModeConfig(editModeSerializer, ingredientManager);

		ImmutableSetMultimap<String, String> modAliases = PluginLoader.registerModAliases(data);

		JeiHelpers jeiHelpers = PluginLoader.createJeiHelpers(
			modAliases,
			modIdFormatConfig,
			colorHelper,
			editModeConfig,
			focusFactory,
			codecHelper,
			ingredientManager,
			subtypeManager,
			contextMap
		);
		stopCallbacks.add(jeiHelpers::onRuntimeStopped);

		ISearchStorageBuilderFactory searchStorageBuilderFactory = PluginLoader.createSearchStorageFactory(plugins);
		List<IRecipeCategory<?>> recipeCategories = createRecipeCategories(jeiHelpers);
		return new Early(ingredientManager, jeiHelpers, editModeConfig, searchStorageBuilderFactory, contextMap, recipeCategories);
	}

	/** The first part of JEI's PluginLoader.createRecipeManager, which is private there. */
	private List<IRecipeCategory<?>> createRecipeCategories(JeiHelpers jeiHelpers) {
		RecipeCategoryRegistration recipeCategoryRegistration = new RecipeCategoryRegistration(jeiHelpers);
		PluginCaller.callOnPlugins("Registering categories", plugins, p -> p.registerCategories(recipeCategoryRegistration));
		CraftingRecipeCategory craftingCategory = vanillaPlugin.getCraftingCategory()
			.orElseThrow(() -> new NullPointerException("vanilla crafting category"));
		SmithingRecipeCategory smithingCategory = vanillaPlugin.getSmithingCategory()
			.orElseThrow(() -> new NullPointerException("vanilla smithing category"));
		BrewingExtensionHelper brewingExtensionHelper = vanillaPlugin.getBrewingExtensionHelper()
			.orElseThrow(() -> new NullPointerException("vanilla brewing extension helper"));
		var smeltingCategory = vanillaPlugin.getSmeltingCategory()
			.orElseThrow(() -> new NullPointerException("vanilla smelting category"));
		var blastingCategory = vanillaPlugin.getBlastingCategory()
			.orElseThrow(() -> new NullPointerException("vanilla blasting category"));
		var smokingCategory = vanillaPlugin.getSmokingCategory()
			.orElseThrow(() -> new NullPointerException("vanilla smoking category"));
		var campfireCookingCategory = vanillaPlugin.getCampfireCookingCategory()
			.orElseThrow(() -> new NullPointerException("vanilla campfire cooking category"));
		VanillaCategoryExtensionRegistration vanillaCategoryExtensionRegistration = new VanillaCategoryExtensionRegistration(
			craftingCategory,
			smithingCategory,
			brewingExtensionHelper,
			smeltingCategory,
			blastingCategory,
			smokingCategory,
			campfireCookingCategory,
			jeiHelpers
		);
		PluginCaller.callOnPlugins("Registering vanilla category extensions", plugins, p -> p.registerVanillaCategoryExtensions(vanillaCategoryExtensionRegistration));
		return recipeCategoryRegistration.getRecipeCategories();
	}

	/** Part 2, the slow one: on the background thread, or on the client thread as a fallback. */
	private Late startLate(Early early) {
		RecipeManager recipeManager = createRecipeManager(early);
		IRecipeTransferManager recipeTransferManager = PluginLoader.createRecipeTransferManager(
			vanillaPlugin,
			plugins,
			early.jeiHelpers(),
			data.serverConnection()
		);
		IScreenHelper screenHelper = PluginLoader.createGuiScreenHelper(plugins, early.jeiHelpers(), early.ingredientManager());
		return new Late(recipeManager, recipeTransferManager, screenHelper);
	}

	/** The rest of JEI's PluginLoader.createRecipeManager, from the categories that part 1 made. */
	private RecipeManager createRecipeManager(Early early) {
		JeiHelpers jeiHelpers = early.jeiHelpers();
		IngredientManager ingredientManager = early.ingredientManager();
		ContextMap contextMap = early.contextMap();

		RecipeCatalystRegistration recipeCatalystRegistration = new RecipeCatalystRegistration(ingredientManager, jeiHelpers, contextMap);
		PluginCaller.callOnPlugins("Registering recipe catalysts", plugins, p -> p.registerRecipeCatalysts(recipeCatalystRegistration));
		ImmutableListMultimap<IRecipeType<?>, Consumer<IIngredientAcceptor<?>>> craftingStations = recipeCatalystRegistration.getCraftingStations();

		LoggedTimer timer = new LoggedTimer();
		timer.start("Building recipe registry");
		RecipeManagerInternal recipeManagerInternal = new RecipeManagerInternal(
			early.recipeCategories(),
			craftingStations,
			ingredientManager,
			contextMap,
			recipeCategorySortingConfig,
			jeiHelpers.getIngredientVisibility()
		);
		timer.stop();

		RecipeManagerPluginHelper recipeManagerPluginHelper = new RecipeManagerPluginHelper(recipeManagerInternal);
		AdvancedRegistration advancedRegistration = new AdvancedRegistration(jeiHelpers, Internal.getJeiFeatures(), recipeManagerPluginHelper);
		PluginCaller.callOnPlugins("Registering advanced plugins", plugins, p -> p.registerAdvanced(advancedRegistration));

		List<IRecipeManagerPlugin> recipeManagerPlugins = advancedRegistration.getRecipeManagerPlugins();
		List<IRecipeButtonControllerFactory> recipeButtonControllerFactories = advancedRegistration.getRecipeButtonControllerFactories();
		ImmutableListMultimap<IRecipeType<?>, IRecipeCategoryDecorator<?>> recipeCategoryDecorators = advancedRegistration.getRecipeCategoryDecorators();
		recipeManagerInternal.addPlugins(recipeManagerPlugins);

		RecipeRegistration recipeRegistration = new RecipeRegistration(jeiHelpers, ingredientManager, recipeManagerInternal, contextMap);
		PluginCaller.callOnPlugins("Registering recipes", plugins, p -> p.registerRecipes(recipeRegistration));

		recipeManagerInternal.compact();

		return new RecipeManager(recipeManagerInternal, ingredientManager, recipeCategoryDecorators, recipeButtonControllerFactories, contextMap);
	}

	/** Part 3, on the client thread: the runtime is built and sent to the plugins. */
	private void finish(Early early, Late late, LoggedTimer totalTime) {
		stopCallbacks.add(late.recipeManager()::onRuntimeStopped);

		LoggedTimer timer = new LoggedTimer();
		timer.start("Building runtime");
		RuntimeRegistration runtimeRegistration = new RuntimeRegistration(
			late.recipeManager(),
			early.jeiHelpers(),
			early.editModeConfig(),
			early.ingredientManager(),
			late.recipeTransferManager(),
			late.screenHelper(),
			early.searchStorageBuilderFactory()
		);
		PluginCaller.callOnPlugins("Registering Runtime", plugins, p -> p.registerRuntime(runtimeRegistration));

		JeiRuntime jeiRuntime = new JeiRuntime(
			late.recipeManager(),
			early.ingredientManager(),
			Internal.getKeyMappings(),
			early.jeiHelpers(),
			late.screenHelper(),
			late.recipeTransferManager(),
			early.editModeConfig(),
			runtimeRegistration.getIngredientListOverlay(),
			runtimeRegistration.getBookmarkOverlay(),
			runtimeRegistration.getBookmarkManager(),
			runtimeRegistration.getRecipesGui(),
			runtimeRegistration.getIngredientFilter(),
			configManagerForPlugins
		);
		timer.stop();

		PluginCaller.callOnPlugins("Sending Runtime", plugins, p -> p.onRuntimeAvailable(jeiRuntime));
		Internal.setRuntime(jeiRuntime);
		this.running = true;

		totalTime.stop();

		verifyClientRecipes(Minecraft.getInstance());
	}

	private void runStopCallbacks() {
		for (IStopCallback stopCallback : stopCallbacks) {
			stopCallback.onRuntimeStopped();
		}
		stopCallbacks.clear();
	}

	private void verifyClientRecipes(Minecraft minecraft) {
		IConnectionToServer serverConnection = data.serverConnection();
		RecipeMap clientRecipes = Internal.getClientSyncedRecipes();
		boolean showWarning = jeiClientConfigs.getClientConfig().recipeSyncWarningEnabled().get();

		if (Internal.hasClientSyncedRecipes() && clientRecipes.values().isEmpty()) {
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

	public void stop() {
		generation++;
		startPending = false;
		if (!running) {
			// a background part still running is thrown away when it is done (afterBackground)
			return;
		}
		this.running = false;

		LOGGER.info("Stopping JEI");

		List<IModPlugin> plugins = data.plugins();
		PluginCaller.callOnPlugins("Sending Runtime Unavailable", plugins, IModPlugin::onRuntimeUnavailable);
		PacketRecipeTransferResult.clearPendingRecipeTransfers();

		Internal.onRuntimeStopped();

		runStopCallbacks();
		RegistryUtil.setRegistryAccess(null);
	}
}
