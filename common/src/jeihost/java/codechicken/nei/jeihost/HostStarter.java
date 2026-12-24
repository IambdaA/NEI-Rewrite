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
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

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
	private static final ThreadLocal<Boolean> PARALLEL_WORKER = ThreadLocal.withInitial(() -> Boolean.FALSE);
	private static final ExecutorService LOADER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "NEI JEI loader");
		t.setDaemon(true);
		loaderThread = t;
		return t;
	});

	/** True on NEI's main JEI loader thread or one of its parallel plugin registration workers. */
	public static boolean isLoaderThread() {
		return Thread.currentThread() == loaderThread || Boolean.TRUE.equals(PARALLEL_WORKER.get());
	}

	/** Marks or unmarks the current thread as a parallel plugin registration worker for {@link #isLoaderThread()}. */
	public static void setParallelWorker(boolean worker) {
		if (worker) {
			PARALLEL_WORKER.set(Boolean.TRUE);
		} else {
			PARALLEL_WORKER.remove();
		}
	}

	/** True when {@link PluginCaller} may parallelize plugin recipe registration on background worker threads. */
	public static boolean allowParallelRecipes() {
		return !Boolean.getBoolean("nei.jeihost.syncPlugins") && Thread.currentThread() == loaderThread;
	}

	/**
	 * While parallel recipe registration runs, plugins' {@code addIngredientsAtRuntime} /
	 * {@code removeIngredientsAtRuntime} calls are queued and replayed on the client thread immediately after
	 * the parallel workers finish, so mutating IngredientManager never causes {@link java.util.ConcurrentModificationException}
	 * in sibling workers iterating {@code getAllIngredients()}. They are replayed in the plugins' own order.
	 */
	private static volatile boolean parallelRecipesActive;

	/** One queued edit: the place of the plugin that made it in the plugin list, and its turn among all edits. */
	private record DeferredEdit(int place, long turn, Runnable edit) {}

	private static final Queue<DeferredEdit> DEFERRED_INGREDIENT_EDITS = new ConcurrentLinkedQueue<>();
	private static final java.util.concurrent.atomic.AtomicLong EDIT_TURN = new java.util.concurrent.atomic.AtomicLong();
	/** The place in the plugin list of the plugin this thread is registering now. */
	private static final ThreadLocal<Integer> PLUGIN_PLACE = new ThreadLocal<>();

	public static void beginParallelRecipes() {
		DEFERRED_INGREDIENT_EDITS.clear();
		parallelRecipesActive = true;
	}

	/** Says which plugin this thread registers now, by its place in the plugin list; a negative place: none. */
	public static void setPluginPlace(int place) {
		if (place < 0) {
			PLUGIN_PLACE.remove();
		} else {
			PLUGIN_PLACE.set(place);
		}
	}

	/** Forgets the edits a plugin queued on a worker before it threw there: it registers again on the loader thread. */
	public static void dropPluginEdits(int place) {
		DEFERRED_INGREDIENT_EDITS.removeIf(edit -> edit.place() == place);
	}

	public static void flushParallelRecipes() {
		parallelRecipesActive = false;
		if (DEFERRED_INGREDIENT_EDITS.isEmpty()) {
			return;
		}
		List<DeferredEdit> edits = new ArrayList<>();
		DeferredEdit r;
		while ((r = DEFERRED_INGREDIENT_EDITS.poll()) != null) {
			edits.add(r);
		}
		if (edits.isEmpty()) {
			return;
		}
		// plugin by plugin in the plugins' own order, as with JEI's one-thread start, whichever worker finished first
		edits.sort(java.util.Comparator.comparingInt(DeferredEdit::place).thenComparingLong(DeferredEdit::turn));
		try {
			Minecraft.getInstance().submit(() -> {
				for (DeferredEdit edit : edits) {
					edit.edit().run();
				}
			}).join();
		} catch (CompletionException e) {
			Throwable cause = e.getCause();
			if (cause instanceof RuntimeException runtime) throw runtime;
			if (cause instanceof Error error) throw error;
			throw e;
		}
	}

	/** Set by NEIJeiPlugin.focusViews so LazyInternalPlugin skips static RecipeMap indexing when NEI's index already covers it. */
	private static final ThreadLocal<Boolean> EXTERNAL_FOCUS_ONLY = ThreadLocal.withInitial(() -> Boolean.FALSE);
	/** Set by NEIJeiPlugin.read() on its own thread while it enumerates recipes: laying a recipe out checks FocusLink visibility anyway, on the reader threads. */
	private static final ThreadLocal<Boolean> READING_RECIPES = ThreadLocal.withInitial(() -> Boolean.FALSE);
	private static final Set<String> READ_FAILED_UIDS = ConcurrentHashMap.newKeySet();
	private static volatile int readAddGeneration = -1;
	private static volatile IntSupplier activeAddGeneration;
	private static volatile Consumer<String> activeCategoryIndexer;

	public static void setExternalFocusOnly(boolean externalOnly) {
		if (externalOnly) {
			EXTERNAL_FOCUS_ONLY.set(Boolean.TRUE);
		} else {
			EXTERNAL_FOCUS_ONLY.remove();
		}
	}

	public static boolean isExternalFocusOnly() {
		return Boolean.TRUE.equals(EXTERNAL_FOCUS_ONLY.get());
	}

	public static void setReadingRecipes(boolean reading) {
		if (reading) {
			READING_RECIPES.set(Boolean.TRUE);
		} else {
			READING_RECIPES.remove();
		}
	}

	public static boolean isReadingRecipes() {
		return Boolean.TRUE.equals(READING_RECIPES.get());
	}

	/** Builds the whole lookup index of NEI's recipe manager in the background; null with JEI's own recipe manager, which has it built already. */
	private static volatile java.util.function.Supplier<CompletableFuture<Void>> activeIndexAll;

	public static void setActiveRecipeManagerHooks(IntSupplier addGen, Consumer<String> categoryIndexer,
		java.util.function.Supplier<CompletableFuture<Void>> indexAll) {
		activeAddGeneration = addGen;
		activeCategoryIndexer = categoryIndexer;
		activeIndexAll = indexAll;
	}

	/** Answers whether a recipe has no layout because its ingredients are hidden; null with JEI's own recipe manager, which does not hand such a recipe out. */
	private static volatile java.util.function.BiPredicate<Object, Object> hiddenRecipeCheck;

	public static void setHiddenRecipeCheck(java.util.function.BiPredicate<Object, Object> check) {
		hiddenRecipeCheck = check;
	}

	/** Called by NEIJeiPlugin for a recipe JEI made no layout of: true when that is because its ingredients are hidden. */
	public static boolean recipeHiddenByIngredients(Object category, Object recipe) {
		java.util.function.BiPredicate<Object, Object> check = hiddenRecipeCheck;
		return check != null && check.test(category, recipe);
	}

	public static void clearActiveRecipeManagerHooks() {
		hiddenRecipeCheck = null;
		activeAddGeneration = null;
		activeCategoryIndexer = null;
		activeIndexAll = null;
		READ_FAILED_UIDS.clear();
		readAddGeneration = -1;
		addedTypesGeneration = -1;
		ADDED_TYPES.clear();
	}

	/**
	 * Counts the calls that hide or show recipes or recipe types. NEI's read starts before other mods' plugins get the
	 * runtime (see {@link #finish}), and some of them hide recipes there, so NEI waits for {@link #runtimeSent} after its
	 * read and looks at these: a changed count means it asks JEI again which recipes are visible.
	 */
	private static final java.util.concurrent.atomic.AtomicInteger HIDES = new java.util.concurrent.atomic.AtomicInteger();
	private static final java.util.concurrent.atomic.AtomicInteger UNHIDES = new java.util.concurrent.atomic.AtomicInteger();
	private static volatile int hidesAtRead;
	private static volatile int unhidesAtRead;
	/** Done once every plugin has the runtime (or JEI stopped before that). */
	private static volatile CompletableFuture<Void> runtimeSent = CompletableFuture.completedFuture(null);

	/** A plugin hid recipes or a recipe type (also a recipe NEI's recipe manager found broken while it built its index). */
	public static void recipesHidden() {
		HIDES.incrementAndGet();
	}

	/** A plugin made hidden recipes or a hidden recipe type visible again. */
	public static void recipesUnhidden() {
		UNHIDES.incrementAndGet();
	}

	/**
	 * Called by NEIJeiPlugin after its read, on a thread of its own: waits until every plugin has the runtime, then
	 * answers what changed since the read began: 0 nothing, 1 recipes or types were hidden or JEI's ingredient list
	 * changed, 2 hidden recipes were made visible again (the read has not seen those), 3 recipes were added
	 * ({@link #addedTypesSinceRead} says to which types) and some may have been hidden too.
	 */
	public static int awaitRuntimeSent(long timeoutMs) {
		try {
			runtimeSent.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
			LOGGER.warn("NEI's recipe read went on before every JEI plugin had the runtime: {}", e.toString());
		}
		if (UNHIDES.get() != unhidesAtRead) {
			return 2;
		}
		// recipes a plugin added when it got the runtime (NTM's arc furnace does): the read has not seen those either
		IntSupplier adds = activeAddGeneration;
		if (adds != null && readAddGeneration != -1 && adds.getAsInt() != readAddGeneration) {
			return 3;
		}
		return HIDES.get() != hidesAtRead ? 1 : 0;
	}

	/** The ids of the recipe types that got recipes since NEI's read began. */
	private static final Set<String> ADDED_TYPES = ConcurrentHashMap.newKeySet();
	/** The add generation {@link #addedTypesSinceRead} saw, for {@link #addedTypesRead}. */
	private static volatile int addedTypesGeneration = -1;

	/** Called by NEI's recipe manager for every list of recipes it takes in. */
	public static void recipesAdded(String recipeTypeUid) {
		if (readBegun) {
			ADDED_TYPES.add(recipeTypeUid);
		}
	}

	/** Called by NEIJeiPlugin before it reads the recipes that were added after its read: the ids of their recipe types. */
	public static Set<String> addedTypesSinceRead() {
		IntSupplier adds = activeAddGeneration;
		addedTypesGeneration = adds != null ? adds.getAsInt() : -1; // before the copy: a later add leaves the generations apart
		return Set.copyOf(ADDED_TYPES);
	}

	/** Called by NEIJeiPlugin when its recipes include the added ones: lookups then go through NEI's index alone again. */
	public static void addedTypesRead() {
		if (readAddGeneration != -1 && addedTypesGeneration != -1) {
			readAddGeneration = addedTypesGeneration;
		}
	}

	/** True while other mods' plugins still wait for the runtime (see {@link #finish}); the read then goes on without them. */
	public static boolean runtimeSentPending() {
		return !runtimeSent.isDone();
	}

	/**
	 * Done when NEI has read JEI's recipes (or will not): the lookup index is built after that, so the two do not share
	 * the processor and NEI's recipes are there sooner. Other mods' plugins, which wait for the index, come later for it.
	 */
	private static volatile CompletableFuture<Void> readGate = CompletableFuture.completedFuture(null);
	private static volatile boolean readBegun;

	/** Called by NEIJeiPlugin when its reader threads are done (also when the read failed). */
	public static void recipeReadDone() {
		readGate.complete(null);
	}

	/** A gate for this start's index: open when the read ends, when no read begins within 10 seconds, or after 5 minutes. */
	private static CompletableFuture<Void> newReadGate() {
		CompletableFuture<Void> gate = new CompletableFuture<>();
		if (Boolean.getBoolean("nei.jeiIndexWithRead")) {
			gate.complete(null); // -Dnei.jeiIndexWithRead=true: index and read at the same time, as before
			return gate;
		}
		readBegun = false;
		readGate = gate;
		CompletableFuture.delayedExecutor(10, java.util.concurrent.TimeUnit.SECONDS).execute(() -> {
			if (!readBegun) {
				gate.complete(null);
			}
		});
		CompletableFuture.delayedExecutor(300, java.util.concurrent.TimeUnit.SECONDS).execute(() -> gate.complete(null));
		return gate;
	}

	/** Called by NEIJeiPlugin at the start of read() to record the recipe-add generation and reset failed categories. */
	public static void beginRecipeRead() {
		readBegun = true;
		READ_FAILED_UIDS.clear();
		hidesAtRead = HIDES.get();
		unhidesAtRead = UNHIDES.get();
		ADDED_TYPES.clear();
		addedTypesGeneration = -1;
		IntSupplier gen = activeAddGeneration;
		readAddGeneration = gen != null ? gen.getAsInt() : -1;
	}

	/** Called by NEIJeiPlugin when a category had any failed layout during read(); indexes that category eagerly. */
	public static void markReadFailed(String categoryUid) {
		if (categoryUid == null) return;
		READ_FAILED_UIDS.add(categoryUid);
		Consumer<String> indexer = activeCategoryIndexer;
		if (indexer != null) {
			indexer.accept(categoryUid);
		}
	}

	public static int readAddGeneration() {
		return readAddGeneration;
	}

	public static Set<String> readFailedUids() {
		return READ_FAILED_UIDS;
	}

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
	/** Other mods' plugins that get the runtime once the lookup index is built (see {@link #finish}); empty otherwise. */
	private List<IModPlugin> waitingForRuntime = List.of();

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
	 * A mod built for another JEI (a missing class, field or method), a null value, or a deterministic JEI
	 * registration validation error ({@link IllegalArgumentException} thrown inside {@code mezz.jei.*}) fails the
	 * same way on the client thread; anything else might be a call that only works there.
	 */
	static boolean failsOnAnyThread(Throwable error) {
		for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
			if (t instanceof LinkageError || t instanceof NullPointerException) {
				return true;
			}
			if (t instanceof IllegalArgumentException) {
				StackTraceElement[] trace = t.getStackTrace();
				if (trace.length > 0 && trace[0].getClassName().startsWith("mezz.jei.")) {
					return true;
				}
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
		if (!isLoaderThread()) {
			return ingredientManager;
		}
		InvocationHandler handler = (proxy, method, args) -> {
			String name = method.getName();
			boolean clientOnly = name.equals("addIngredientsAtRuntime") || name.equals("removeIngredientsAtRuntime");
			if (!clientOnly || !isLoaderThread()) {
				return invoke(ingredientManager, method, args);
			}
			if (parallelRecipesActive) {
				Object[] copiedArgs = args != null ? args.clone() : null;
				if (copiedArgs != null && copiedArgs.length >= 2 && copiedArgs[1] instanceof Collection<?> c) {
					copiedArgs[1] = new ArrayList<>(c);
				}
				Integer place = PLUGIN_PLACE.get();
				DEFERRED_INGREDIENT_EDITS.add(new DeferredEdit(place != null ? place : Integer.MAX_VALUE, EDIT_TURN.getAndIncrement(),
					() -> invoke(ingredientManager, method, copiedArgs)));
				return null;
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
		if (isLoaderThread()) {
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
		warmTooltips(minecraft, level);
		long clientMs = (System.nanoTime() - clientStart) / 1_000_000;
		int startedFor = generation;
		loading = true;
		clearFailures();
		beginBackground();
		LOGGER.info("NEI loads JEI's recipes in the background; the world can be played meanwhile");
		CompletableFuture.supplyAsync(() -> startLate(early), LOADER)
			.whenComplete((late, error) -> minecraft.execute(() -> afterBackground(early, late, error, startedFor, totalTime, clientMs)));
	}

	/** Initializes lazy client tooltip handlers (e.g. KubeJS staticItemTooltips) once on the client thread before background workers start. */
	private static void warmTooltips(Minecraft minecraft, ClientLevel level) {
		try {
			final var stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE);
			final var flag = minecraft.options.advancedItemTooltips
					? net.minecraft.world.item.TooltipFlag.ADVANCED
					: net.minecraft.world.item.TooltipFlag.NORMAL;
			stack.getTooltipLines(net.minecraft.world.item.Item.TooltipContext.of(level), minecraft.player, flag);
		} catch (RuntimeException | LinkageError ignored) {}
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

		java.util.function.Supplier<CompletableFuture<Void>> indexAll = activeIndexAll;
		if (indexAll == null) {
			PluginCaller.callOnPlugins("Sending Runtime", plugins, p -> p.onRuntimeAvailable(jeiRuntime));
			Internal.setRuntime(jeiRuntime);
			this.running = true;

			totalTime.stop();

			verifyClientRecipes(Minecraft.getInstance());
			return;
		}

		// NEI's recipe manager builds its lookup index only when asked. A plugin that looks recipes up by ingredient in
		// onRuntimeAvailable (Malum, for the recipes of its hidden items) asked for all of it on the client thread: the
		// game stood still for minutes in a pack with 840,000 recipes. So JEI's own plugins and NEI's get the runtime now,
		// NEI reads the recipes and shows them, the index is built in the background after that read, and the other
		// plugins get the runtime when it is done. NEI then looks at what they hid (awaitRuntimeSent).
		List<IModPlugin> own = new ArrayList<>();
		List<IModPlugin> others = new ArrayList<>();
		for (IModPlugin plugin : plugins) {
			String name = plugin.getClass().getName();
			(name.startsWith("mezz.jei.") || name.startsWith("codechicken.nei.") ? own : others).add(plugin);
		}
		if (others.isEmpty()) {
			// nobody else to send it to: the index stays unbuilt until a lookup asks for it
			PluginCaller.callOnPlugins("Sending Runtime", own, p -> p.onRuntimeAvailable(jeiRuntime));
			Internal.setRuntime(jeiRuntime);
			this.running = true;
			totalTime.stop();
			verifyClientRecipes(Minecraft.getInstance());
			return;
		}
		CompletableFuture<Void> sent = new CompletableFuture<>();
		runtimeSent = sent;
		this.waitingForRuntime = others;
		CompletableFuture<Void> gate = newReadGate();
		boolean ownDone = false;
		try {
			PluginCaller.callOnPlugins("Sending Runtime", own, p -> p.onRuntimeAvailable(jeiRuntime));
			ownDone = true;
		} finally {
			if (!ownDone) {
				// JEI's own plugin threw: the start fails here, and nobody may wait for the rest of it
				this.waitingForRuntime = List.of();
				sent.complete(null);
				gate.complete(null);
			}
		}
		Internal.setRuntime(jeiRuntime);
		this.running = true;

		// A plugin that takes ingredients out of JEI's list or puts some in when it gets the runtime changes which
		// recipes JEI shows (one whose slot has only hidden ingredients is hidden): NEI then asks again which are visible.
		jeiRuntime.getIngredientManager().registerIngredientListener(new IIngredientManager.IIngredientListener() {
			@Override
			public <V> void onIngredientsAdded(mezz.jei.api.ingredients.IIngredientHelper<V> helper,
					Collection<mezz.jei.api.ingredients.ITypedIngredient<V>> added) {
				recipesHidden();
			}

			@Override
			public <V> void onIngredientsRemoved(mezz.jei.api.ingredients.IIngredientHelper<V> helper,
					Collection<mezz.jei.api.ingredients.ITypedIngredient<V>> removed) {
				recipesHidden();
			}
		});

		int startedFor = generation;
		Minecraft minecraft = Minecraft.getInstance();
		// the index thread is started from the client thread: it takes that thread's class loader along
		gate.thenComposeAsync(nothing -> indexAll.get(), minecraft).whenComplete((nothing, error) -> minecraft.execute(() -> {
			try {
				if (startedFor != generation || !running || waitingForRuntime != others) {
					return; // JEI stopped meanwhile
				}
				waitingForRuntime = List.of();
				PluginCaller.callOnPlugins("Sending Runtime", others, p -> p.onRuntimeAvailable(jeiRuntime));
				totalTime.stop();
				verifyClientRecipes(minecraft);
			} finally {
				sent.complete(null);
			}
		}));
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
		if (!waitingForRuntime.isEmpty()) {
			// stopped before the other mods' plugins got the runtime: they are not told that it is gone either
			plugins = new ArrayList<>(plugins);
			plugins.removeAll(waitingForRuntime);
			waitingForRuntime = List.of();
		}
		runtimeSent.complete(null);
		readGate.complete(null);
		PluginCaller.callOnPlugins("Sending Runtime Unavailable", plugins, IModPlugin::onRuntimeUnavailable);
		PacketRecipeTransferResult.clearPendingRecipeTransfers();

		Internal.onRuntimeStopped();

		runStopCallbacks();
		RegistryUtil.setRegistryAccess(null);
	}
}
