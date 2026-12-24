package mezz.jei.library.recipes;

import codechicken.nei.jeihost.HostStarter;
import com.google.common.collect.ImmutableListMultimap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IIngredientAcceptor;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.advanced.IRecipeManagerPlugin;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.category.extensions.IRecipeCategoryDecorator;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IIngredientVisibility;
import mezz.jei.common.util.ErrorUtil;
import mezz.jei.library.config.RecipeCategorySortingConfig;
import mezz.jei.library.ingredients.RecipeIngredientSupplier;
import mezz.jei.library.ingredients.SimpleIngredientAcceptor;
import mezz.jei.library.recipes.collect.RecipeMap;
import mezz.jei.library.recipes.collect.RecipeTypeData;
import mezz.jei.library.recipes.collect.RecipeTypeDataMap;
import mezz.jei.library.util.IngredientSupplierHelper;
import mezz.jei.library.util.RecipeDebugUtil;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * NEI's copy of JEI 15.75's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), used in NEI's JEI
 * host in place of JEI's own.
 * <p>
 * Change: {@link #addRecipes} validates {@link IRecipeCategory#isHandled} and appends recipes to each category's
 * {@link RecipeTypeData} under a per-category lock, deferring {@link IngredientSupplierHelper#getIngredientSupplier}
 * and {@link RecipeMap} insertion until a focus query actually needs that category (or all categories). Because NEI
 * reads all recipes directly from {@link RecipeTypeData} and builds its own recipe index, this eliminates a duplicate
 * {@code setRecipe()} pass over up to ~1,000,000 recipes during world load and removes cross-plugin lock contention
 * across {@code PluginCaller}'s parallel workers. Every JEI API lookup remains 100% lossless and exact.
 */
public class RecipeManagerInternal implements IIngredientVisibility.IListener {
	private static final Logger LOGGER = LogManager.getLogger();
	private static final int PARALLEL_THRESHOLD = 256;
	private static final int PARALLEL_CHUNK = 128;
	private static final int INDEX_WINDOW = 2048;
	private static final boolean EAGER_RECIPE_MAP = Boolean.getBoolean("nei.jeihost.eagerRecipeMap");

	private static volatile ExecutorService indexPool;

	private final List<IRecipeCategory<?>> recipeCategories;
	private final IIngredientManager ingredientManager;
	private final RecipeTypeDataMap recipeTypeDataMap;
	private final Comparator<IRecipeCategory<?>> recipeCategoryComparator;
	private final EnumMap<RecipeIngredientRole, RecipeMap> recipeMaps;
	private final PluginManager pluginManager;
	private final Set<RecipeType<?>> hiddenRecipeTypes = ConcurrentHashMap.newKeySet();
	private final IIngredientVisibility ingredientVisibility;
	private ImmutableListMultimap<RecipeType<?>, IRecipeCategoryDecorator<?>> recipeCategoryDecorators = ImmutableListMultimap.of();
	private final RecipeCategorySortingConfig recipeCategorySortingConfig;
	private final List<RecipeType<?>> recipeTypes;
	@Nullable
	private volatile RecipeCategorySortingConfig.Snapshot recipeCategorySortingSnapshot;
	private final Runnable removeRecipeCategorySortingConfigChangeListener;
	@Nullable
	private volatile List<IRecipeCategory<?>> recipeCategoriesVisibleCache;

	/** Recipes appended to RecipeTypeData that have not yet been indexed into {@link #recipeMaps}. */
	private final Map<RecipeType<?>, List<Object>> pendingByType = new ConcurrentHashMap<>();
	/** Bumped whenever any recipe is added; lets NEI know if late recipes arrived after its read. */
	private final AtomicInteger addGeneration = new AtomicInteger();
	/** True once any ingredient has been hidden in {@link UidContext#Recipe}; enables fast-path visibility otherwise. */
	private volatile boolean anyRecipeIngredientHidden;

	public RecipeManagerInternal(
		List<IRecipeCategory<?>> recipeCategories,
		ImmutableListMultimap<RecipeType<?>, Consumer<IIngredientAcceptor<?>>> recipeCatalysts,
		IIngredientManager ingredientManager,
		RecipeCategorySortingConfig recipeCategorySortingConfig,
		IIngredientVisibility ingredientVisibility
	) {
		ErrorUtil.checkNotEmpty(recipeCategories, "recipeCategories");

		this.ingredientManager = ingredientManager;
		this.ingredientVisibility = ingredientVisibility;
		this.ingredientVisibility.registerListener(this);

		this.recipeCategorySortingConfig = recipeCategorySortingConfig;
		this.removeRecipeCategorySortingConfigChangeListener = this.recipeCategorySortingConfig.addChangeListener(this::onRecipeCategorySortingConfigChanged);

		this.recipeTypes = recipeCategories.stream()
			.<RecipeType<?>>map(IRecipeCategory::getRecipeType)
			.toList();

		Comparator<RecipeType<?>> recipeTypeComparator = (a, b) -> getRecipeCategorySortingSnapshot().getComparator().compare(a, b);

		this.recipeMaps = new EnumMap<>(RecipeIngredientRole.class);
		for (RecipeIngredientRole role : EnumSet.of(RecipeIngredientRole.INPUT, RecipeIngredientRole.OUTPUT, RecipeIngredientRole.CATALYST)) {
			RecipeMap recipeMap = new RecipeMap(ingredientManager, role);
			this.recipeMaps.put(role, recipeMap);
		}

		this.recipeCategoryComparator = Comparator.comparing(IRecipeCategory::getRecipeType, recipeTypeComparator);
		this.recipeCategories = recipeCategories.stream()
			.sorted(this.recipeCategoryComparator)
			.toList();

		RecipeCatalystBuilder recipeCatalystBuilder = new RecipeCatalystBuilder(this.recipeMaps.get(RecipeIngredientRole.CATALYST));
		for (IRecipeCategory<?> recipeCategory : recipeCategories) {
			RecipeType<?> recipeType = recipeCategory.getRecipeType();
			List<Consumer<IIngredientAcceptor<?>>> catalysts = recipeCatalysts.get(recipeType);
			recipeCatalystBuilder.addCategoryCatalysts(recipeCategory, catalysts, this::resolveRecipeCatalyst);
		}
		ImmutableListMultimap<IRecipeCategory<?>, Consumer<IIngredientAcceptor<?>>> categoryCatalysts = recipeCatalystBuilder.buildRecipeCategoryCatalysts();

		this.recipeTypeDataMap = new RecipeTypeDataMap(recipeCategories, categoryCatalysts);
		InternalRecipeManagerPlugin internalRecipeManagerPlugin = new InternalRecipeManagerPlugin(ingredientManager, recipeTypeDataMap, recipeMaps);
		this.pluginManager = new PluginManager(new LazyInternalPlugin(internalRecipeManagerPlugin));
		HostStarter.setActiveRecipeManagerHooks(this.addGeneration::get, this::ensureIndexedByUid, this::indexAllInBackground);
		HostStarter.setHiddenRecipeCheck(this::hiddenByIngredients);
	}

	/**
	 * Whether JEI makes no layout of this recipe because every choice of its linked slots has a hidden ingredient. NEI
	 * asks when a layout did not come out, to tell such a recipe from a broken one. False when it can't be told.
	 */
	@SuppressWarnings("unchecked")
	private boolean hiddenByIngredients(Object category, Object recipe) {
		// not behind anyRecipeIngredientHidden: that only knows of ingredients hidden through JEI's API, not by tag or config
		if (!(category instanceof IRecipeCategory<?> recipeCategory)) {
			return false;
		}
		try {
			RecipeTypeData<Object> recipeTypeData = (RecipeTypeData<Object>) recipeTypeDataMap.get(recipeCategory.getRecipeType());
			for (RecipeIngredientSupplier.FocusLink focusLink : getFocusLinks(recipeTypeData, recipe)) {
				if (!isUnfocusedLinkVisible(focusLink)) {
					return true;
				}
			}
		} catch (RuntimeException | LinkageError e) {
			// a broken recipe: not hidden
		}
		return false;
	}

	/** Set on the index pool's own threads: work that runs there must not hand parts of itself to the pool and wait for them. */
	private static final ThreadLocal<Boolean> ON_INDEX_POOL = ThreadLocal.withInitial(() -> Boolean.FALSE);

	private static ExecutorService indexPool() {
		ExecutorService pool = indexPool;
		if (pool != null) {
			return pool;
		}
		synchronized (RecipeManagerInternal.class) {
			pool = indexPool;
			if (pool == null) {
				int threads = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
				AtomicInteger n = new AtomicInteger();
				ClassLoader cl = Thread.currentThread().getContextClassLoader();
				pool = Executors.newFixedThreadPool(threads, r -> {
					Thread t = new Thread(() -> {
						ON_INDEX_POOL.set(Boolean.TRUE);
						r.run();
					}, "NEI JEI lazy indexer " + n.incrementAndGet());
					t.setDaemon(true);
					// a little below the game's own threads: where the system honours it (Windows), frames come first while this runs
					t.setPriority(Thread.NORM_PRIORITY - 1);
					t.setContextClassLoader(cl);
					return t;
				});
				indexPool = pool;
			}
			return pool;
		}
	}

	private static volatile ExecutorService mapPool;

	/**
	 * Fills the lookup maps of the three roles side by side. Not the index pool: the thread that asks holds the maps'
	 * lock while it waits, and the index pool's threads may all be waiting for that lock with a small recipe type each.
	 */
	private static ExecutorService mapPool() {
		ExecutorService pool = mapPool;
		if (pool != null) {
			return pool;
		}
		synchronized (RecipeManagerInternal.class) {
			pool = mapPool;
			if (pool == null) {
				AtomicInteger n = new AtomicInteger();
				ClassLoader cl = Thread.currentThread().getContextClassLoader();
				pool = Executors.newFixedThreadPool(3, r -> {
					Thread t = new Thread(r, "NEI JEI lazy indexer map " + n.incrementAndGet());
					t.setDaemon(true);
					t.setPriority(Thread.NORM_PRIORITY - 1);
					t.setContextClassLoader(cl);
					return t;
				});
				mapPool = pool;
			}
			return pool;
		}
	}

	/** Wraps JEI's InternalRecipeManagerPlugin so RecipeMap focus indices build lazily on demand. */
	private final class LazyInternalPlugin implements IRecipeManagerPlugin {
		private final IRecipeManagerPlugin delegate;

		LazyInternalPlugin(IRecipeManagerPlugin delegate) {
			this.delegate = delegate;
		}

		@Override
		public <V> List<RecipeType<?>> getRecipeTypes(IFocus<V> focus) {
			if (HostStarter.isExternalFocusOnly()) {
				// NEI's own RecipeIndex already holds all static recipes from InternalRecipeManagerPlugin.
				// Only index & query categories that had failed layouts during NEI's read (or late recipes added after).
				if (HostStarter.readAddGeneration() == addGeneration.get()) {
					Set<String> failed = HostStarter.readFailedUids();
					if (failed.isEmpty()) {
						return List.of();
					}
					for (String uid : failed) {
						ensureIndexedByUid(uid);
					}
					List<RecipeType<?>> matched = delegate.getRecipeTypes(focus);
					if (matched.isEmpty()) {
						return List.of();
					}
					List<RecipeType<?>> out = new ArrayList<>();
					for (RecipeType<?> rt : matched) {
						if (failed.contains(rt.getUid().toString())) {
							out.add(rt);
						}
					}
					return out;
				}
			}
			ensureAllIndexed();
			return delegate.getRecipeTypes(focus);
		}

		@Override
		public <T, V> List<T> getRecipes(IRecipeCategory<T> recipeCategory, IFocus<V> focus) {
			ensureIndexed(recipeCategory.getRecipeType());
			return delegate.getRecipes(recipeCategory, focus);
		}

		@Override
		public <T> List<T> getRecipes(IRecipeCategory<T> recipeCategory) {
			return delegate.getRecipes(recipeCategory);
		}
	}

	public void addPlugins(List<IRecipeManagerPlugin> plugins) {
		this.pluginManager.addAll(plugins);
	}

	public void addDecorators(ImmutableListMultimap<RecipeType<?>, IRecipeCategoryDecorator<?>> recipeCategoryDecorators) {
		this.recipeCategoryDecorators = recipeCategoryDecorators;
	}

	public <T> void validateRecipeType(RecipeType<T> recipeType) {
		recipeTypeDataMap.get(recipeType);
	}

	public <T> void addRecipes(RecipeType<T> recipeType, List<T> recipes) {
		LOGGER.debug("Adding recipes: {}", recipeType);
		RecipeTypeData<T> recipeTypeData = recipeTypeDataMap.get(recipeType);
		IRecipeCategory<T> recipeCategory = recipeTypeData.getRecipeCategory();
		Set<T> hiddenRecipes = recipeTypeData.getHiddenRecipes();

		if (EAGER_RECIPE_MAP) {
			List<T> validRecipes = new ArrayList<>(recipes.size());
			synchronized (recipeMaps) {
				for (T recipe : recipes) {
					RecipeIngredientSupplier supplier = addRecipe(recipeCategory, recipe, hiddenRecipes);
					if (supplier != null) {
						keepFocusLinks(recipeTypeData, recipe, supplier.getFocusLinks());
						validRecipes.add(recipe);
					}
				}
				if (!validRecipes.isEmpty()) {
					recipeTypeData.addRecipes(validRecipes);
					HostStarter.recipesAdded(recipeType.getUid().toString());
					addGeneration.incrementAndGet();
					recipeCategoriesVisibleCache = null;
				}
			}
			return;
		}

		List<T> validRecipes = new ArrayList<>(recipes.size());
		for (T recipe : recipes) {
			if (recipe == null) {
				continue;
			}
			boolean isHidden;
			synchronized (recipeTypeData) {
				isHidden = hiddenRecipes.contains(recipe);
			}
			if (isHidden) {
				if (LOGGER.isDebugEnabled()) {
					String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
					LOGGER.debug("Recipe not added because it is hidden: {}", debugInfo);
				}
				continue;
			}
			boolean handled;
			try {
				handled = recipeCategory.isHandled(recipe);
			} catch (RuntimeException | LinkageError e) {
				String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
				LOGGER.error("Found a broken recipe, failed isHandled: {}\n", debugInfo, e);
				continue;
			}
			if (!handled) {
				if (LOGGER.isDebugEnabled()) {
					String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
					LOGGER.debug("Recipe not added because the recipe category cannot handle it: {}", debugInfo);
				}
				continue;
			}
			validRecipes.add(recipe);
		}

		if (!validRecipes.isEmpty()) {
			synchronized (recipeTypeData) {
				recipeTypeData.addRecipes(validRecipes);
				pendingByType.computeIfAbsent(recipeType, k -> new ArrayList<>(validRecipes.size())).addAll(validRecipes);
			}
			HostStarter.recipesAdded(recipeType.getUid().toString());
			addGeneration.incrementAndGet();
			recipeCategoriesVisibleCache = null;
		}
	}

	private void ensureIndexedByUid(String uid) {
		if (pendingByType.isEmpty()) {
			return;
		}
		for (RecipeType<?> type : recipeTypes) {
			if (type.getUid().toString().equals(uid)) {
				ensureIndexed(type);
				return;
			}
		}
	}

	private void ensureAllIndexed() {
		if (pendingByType.isEmpty()) {
			return;
		}
		List<RecipeType<?>> todo = new ArrayList<>(pendingByType.keySet());
		for (RecipeType<?> type : todo) {
			ensureIndexed(type);
		}
	}

	/**
	 * Builds the whole lookup index on its own thread (the big categories across the index pool), so no later lookup has
	 * to build a category where it is asked: {@link HostStarter} sends the runtime to other mods' plugins once this is
	 * done, because a plugin that looks up recipes by ingredient there (Malum hides the recipes of its hidden items)
	 * would otherwise build every category on the client thread.
	 */
	private java.util.concurrent.CompletableFuture<Void> indexAllInBackground() {
		java.util.concurrent.CompletableFuture<Void> done = new java.util.concurrent.CompletableFuture<>();
		if (pendingByType.isEmpty()) {
			done.complete(null);
			return done;
		}
		ClassLoader cl = Thread.currentThread().getContextClassLoader();
		Thread t = new Thread(() -> {
			long start = System.nanoTime();
			int recipes = 0;
			for (List<Object> pending : pendingByType.values()) {
				recipes += pending.size();
			}
			try {
				indexAllAcrossPool();
				LOGGER.info("NEI built JEI's lookup index for {} recipes in {} ms, in the background", recipes, (System.nanoTime() - start) / 1_000_000);
			} catch (RuntimeException | LinkageError e) {
				LOGGER.error("NEI could not build JEI's lookup index in the background; categories are indexed when they are asked for", e);
			} finally {
				done.complete(null); // also after an Error: the plugins that wait for this must get the runtime
			}
		}, "NEI JEI indexer");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY - 1);
		t.setContextClassLoader(cl);
		try {
			t.start();
		} catch (RuntimeException | Error e) {
			LOGGER.error("NEI could not start the thread that builds JEI's lookup index; categories are indexed when they are asked for", e);
			done.complete(null);
		}
		return done;
	}

	/**
	 * The whole index, on the calling thread and the index pool: a small recipe type is one task of the pool, a big one is
	 * split into parts for the pool by this thread, as {@link #indexPending} does it. Recipes go into the lookup maps one
	 * recipe type at a time, in each type's own order, so what a lookup answers is the same as with one thread.
	 */
	private void indexAllAcrossPool() {
		List<RecipeType<?>> big = new ArrayList<>();
		List<Future<?>> small = new ArrayList<>();
		ExecutorService pool = indexPool();
		for (RecipeType<?> type : new ArrayList<>(pendingByType.keySet())) {
			List<Object> pending = pendingByType.get(type);
			if (pending != null && pending.size() >= PARALLEL_THRESHOLD) {
				big.add(type);
			} else {
				small.add(pool.submit(() -> ensureIndexed(type)));
			}
		}
		for (RecipeType<?> type : big) {
			ensureIndexed(type);
		}
		for (Future<?> f : small) {
			try {
				f.get();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			} catch (ExecutionException e) {
				LOGGER.warn("NEI could not index a recipe type in the background; it is indexed when it is asked for: {}", String.valueOf(e.getCause()));
			}
		}
		ensureAllIndexed(); // recipes added meanwhile
	}

	/** One lock per recipe type: a second thread that asks for a type while it is indexed waits for the whole of it. */
	private final Map<RecipeType<?>, Object> indexLocks = new ConcurrentHashMap<>();
	private final Set<RecipeType<?>> indexing = ConcurrentHashMap.newKeySet();
	/** Set on a thread while it indexes: a recipe category that looks up recipes from its setRecipe must not wait for another type. */
	private static final ThreadLocal<Boolean> INDEXING_HERE = ThreadLocal.withInitial(() -> Boolean.FALSE);

	private <T> void ensureIndexed(RecipeType<T> recipeType) {
		if (!pendingByType.containsKey(recipeType) && !indexing.contains(recipeType)) {
			return;
		}
		if (Boolean.TRUE.equals(INDEXING_HERE.get())) {
			// asked from inside an indexing pass (a category's setRecipe looked recipes up): answer with what is indexed so
			// far instead of waiting for a lock that the thread waiting for this one may hold
			return;
		}
		Object lock = indexLocks.computeIfAbsent(recipeType, k -> new Object());
		synchronized (lock) {
			if (!pendingByType.containsKey(recipeType)) {
				return;
			}
			indexing.add(recipeType);
			INDEXING_HERE.set(Boolean.TRUE);
			try {
				indexPending(recipeType);
			} finally {
				INDEXING_HERE.remove();
				indexing.remove(recipeType);
			}
		}
	}

	@SuppressWarnings("unchecked")
	private <T> void indexPending(RecipeType<T> recipeType) {
		RecipeTypeData<T> recipeTypeData = recipeTypeDataMap.get(recipeType);
		List<Object> batch;
		synchronized (recipeTypeData) {
			batch = pendingByType.remove(recipeType);
		}
		if (batch == null || batch.isEmpty()) {
			return;
		}

		IRecipeCategory<T> recipeCategory = recipeTypeData.getRecipeCategory();
		Set<RecipeIngredientRole> roles = recipeMaps.keySet();
		int total = batch.size();
		ExecutorService pool = total >= PARALLEL_THRESHOLD && !Boolean.TRUE.equals(ON_INDEX_POOL.get()) ? indexPool() : null;
		RecipeIngredientSupplier[] suppliers = new RecipeIngredientSupplier[Math.min(total, INDEX_WINDOW)];
		List<RecipeMap> maps = new ArrayList<>(recipeMaps.values());

		// Stream in bounded windows so large categories (100k+ recipes) never hold hundreds of thousands of
		// RecipeIngredientSupplier objects on the heap at once and trigger stop-the-world GC pauses.
		for (int winStart = 0; winStart < total; winStart += INDEX_WINDOW) {
			int winEnd = Math.min(total, winStart + INDEX_WINDOW);
			int winLen = winEnd - winStart;
			for (int i = 0; i < winLen; i++) {
				suppliers[i] = null;
			}

			if (pool != null && winLen >= PARALLEL_THRESHOLD) {
				List<Future<?>> futures = new ArrayList<>((winLen + PARALLEL_CHUNK - 1) / PARALLEL_CHUNK);
				for (int start = 0; start < winLen; start += PARALLEL_CHUNK) {
					int from = start;
					int to = Math.min(winLen, start + PARALLEL_CHUNK);
					int base = winStart;
					futures.add(pool.submit(() -> {
						INDEXING_HERE.set(Boolean.TRUE);
						try {
							for (int i = from; i < to; i++) {
								try {
									suppliers[i] = IngredientSupplierHelper.getIngredientSupplier((T) batch.get(base + i), recipeCategory, ingredientManager, roles);
								} catch (RuntimeException | LinkageError e) {
									// Retried serially below so broken recipes log and hide cleanly
								}
							}
						} finally {
							INDEXING_HERE.remove();
						}
					}));
				}
				for (Future<?> f : futures) {
					try {
						f.get();
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					} catch (ExecutionException e) {
						// Retried serially below
					}
				}
			}

			// Fill any recipes not computed on the pool (or failed on worker) serially
			Set<T> hiddenRecipes = recipeTypeData.getHiddenRecipes();
			for (int i = 0; i < winLen; i++) {
				if (suppliers[i] == null) {
					T recipe = (T) batch.get(winStart + i);
					try {
						suppliers[i] = IngredientSupplierHelper.getIngredientSupplier(recipe, recipeCategory, ingredientManager, roles);
					} catch (RuntimeException | LinkageError e) {
						String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
						LOGGER.error("Found a broken recipe, failed to addRecipe: {}\n", debugInfo, e);
						synchronized (recipeTypeData) {
							hiddenRecipes.add(recipe);
							HostStarter.recipesHidden();
						}
					}
				}
			}

			// Insert into the three independent RecipeMaps (INPUT, OUTPUT, CATALYST) concurrently under recipeMaps lock
			synchronized (recipeMaps) {
				if (pool != null && winLen >= PARALLEL_THRESHOLD && maps.size() > 1) {
					int base = winStart;
					List<Future<?>> mapFutures = new ArrayList<>(maps.size());
					for (RecipeMap recipeMap : maps) {
						mapFutures.add(mapPool().submit(() -> {
							for (int i = 0; i < winLen; i++) {
								RecipeIngredientSupplier supplier = suppliers[i];
								if (supplier == null) continue;
								T recipe = (T) batch.get(base + i);
								try {
									recipeMap.addRecipe(recipeType, recipe, supplier);
								} catch (RuntimeException | LinkageError e) {
									String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
									LOGGER.error("Found a broken recipe, failed to addRecipe: {}\n", debugInfo, e);
									synchronized (recipeTypeData) {
										hiddenRecipes.add(recipe);
										HostStarter.recipesHidden();
									}
								}
							}
						}));
					}
					synchronized (recipeTypeData) {
						for (int i = 0; i < winLen; i++) {
							RecipeIngredientSupplier supplier = suppliers[i];
							if (supplier != null) {
								keepFocusLinks(recipeTypeData, (T) batch.get(winStart + i), supplier.getFocusLinks());
							}
						}
					}
					for (Future<?> f : mapFutures) {
						try {
							f.get();
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
						} catch (ExecutionException e) {
							LOGGER.warn("NEI JEI lazy RecipeMap insert failed: {}", String.valueOf(e.getCause()));
						}
					}
				} else {
					for (int i = 0; i < winLen; i++) {
						RecipeIngredientSupplier supplier = suppliers[i];
						if (supplier == null) continue;
						T recipe = (T) batch.get(winStart + i);
						try {
							for (RecipeMap recipeMap : maps) {
								recipeMap.addRecipe(recipeType, recipe, supplier);
							}
							synchronized (recipeTypeData) {
								keepFocusLinks(recipeTypeData, recipe, supplier.getFocusLinks());
							}
						} catch (RuntimeException | LinkageError e) {
							String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
							LOGGER.error("Found a broken recipe, failed to addRecipe: {}\n", debugInfo, e);
							synchronized (recipeTypeData) {
								hiddenRecipes.add(recipe);
								HostStarter.recipesHidden();
							}
						}
					}
				}
			}
		}
		synchronized (recipeMaps) {
			for (RecipeMap recipeMap : maps) {
				recipeMap.compact(recipeType);
			}
		}
	}

	@Nullable
	private <T> RecipeIngredientSupplier addRecipe(IRecipeCategory<T> recipeCategory, T recipe, Set<T> hiddenRecipes) {
		RecipeType<T> recipeType = recipeCategory.getRecipeType();
		if (hiddenRecipes.contains(recipe)) {
			if (LOGGER.isDebugEnabled()) {
				String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
				LOGGER.debug("Recipe not added because it is hidden: {}", debugInfo);
			}
			return null;
		}
		if (!recipeCategory.isHandled(recipe)) {
			if (LOGGER.isDebugEnabled()) {
				String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
				LOGGER.debug("Recipe not added because the recipe category cannot handle it: {}", debugInfo);
			}
			return null;
		}
		RecipeIngredientSupplier ingredientSupplier = IngredientSupplierHelper.getIngredientSupplier(
			recipe,
			recipeCategory,
			ingredientManager,
			recipeMaps.keySet()
		);
		try {
			for (RecipeMap recipeMap : recipeMaps.values()) {
				recipeMap.addRecipe(recipeType, recipe, ingredientSupplier);
			}
			return ingredientSupplier;
		} catch (RuntimeException | LinkageError e) {
			String debugInfo = RecipeDebugUtil.getDebugInfoFromRecipe(recipe, recipeCategory, ingredientManager);
			LOGGER.error("Found a broken recipe, failed to addRecipe: {}\n", debugInfo, e);
			return null;
		}
	}

	public boolean isCategoryHidden(IRecipeCategory<?> recipeCategory, IFocusGroup focuses) {
		RecipeType<?> recipeType = recipeCategory.getRecipeType();
		if (isRecipeTypeHidden(recipeType)) {
			return true;
		}
		if (hasRecipeCatalysts(recipeType, true) && !hasRecipeCatalysts(recipeType, false)) {
			return true;
		}
		Stream<?> visibleRecipes = getRecipesStream(recipeType, focuses, false);
		return visibleRecipes.findAny().isEmpty();
	}

	private boolean hasRecipeCatalysts(RecipeType<?> recipeType, boolean includeHidden) {
		return getRecipeCatalystGroups(recipeType, includeHidden).findAny().isPresent();
	}

	public Stream<IRecipeCategory<?>> getRecipeCategoriesForTypes(Collection<RecipeType<?>> recipeTypes, IFocusGroup focuses, boolean includeHidden) {
		List<IRecipeCategory<?>> categories = recipeTypes.stream()
			.map(recipeTypeDataMap::get)
			.<IRecipeCategory<?>>map(RecipeTypeData::getRecipeCategory)
			.toList();
		return getRecipeCategoriesCached(categories, focuses, includeHidden);
	}

	public <T> IRecipeCategory<T> getRecipeCategory(RecipeType<T> recipeType) {
		RecipeTypeData<T> recipeTypeData = recipeTypeDataMap.get(recipeType);
		return recipeTypeData.getRecipeCategory();
	}

	private Stream<IRecipeCategory<?>> getRecipeCategoriesCached(Collection<IRecipeCategory<?>> recipeCategories, IFocusGroup focuses, boolean includeHidden) {
		if (recipeCategories.isEmpty() && focuses.isEmpty() && !includeHidden) {
			List<IRecipeCategory<?>> cached = this.recipeCategoriesVisibleCache;
			if (cached == null) {
				cached = getRecipeCategoriesUncached(recipeCategories, focuses, false).toList();
				this.recipeCategoriesVisibleCache = cached;
			}
			return cached.stream();
		}
		return getRecipeCategoriesUncached(recipeCategories, focuses, includeHidden);
	}

	private Stream<IRecipeCategory<?>> getRecipeCategoriesUncached(Collection<IRecipeCategory<?>> recipeCategories, IFocusGroup focuses, boolean includeHidden) {
		Stream<IRecipeCategory<?>> categoryStream;
		if (focuses.isEmpty()) {
			if (recipeCategories.isEmpty()) {
				categoryStream = this.recipeCategories.stream();
			} else {
				categoryStream = recipeCategories.stream().distinct();
			}
		} else {
			categoryStream = this.pluginManager.getRecipeTypes(focuses)
				.map(recipeTypeDataMap::get)
				.map(RecipeTypeData::getRecipeCategory);
			if (!recipeCategories.isEmpty()) {
				categoryStream = categoryStream.filter(recipeCategories::contains);
			}
		}
		if (!includeHidden) {
			categoryStream = categoryStream.filter(c -> !isCategoryHidden(c, focuses));
		}
		return categoryStream.sorted(this.recipeCategoryComparator);
	}

	public <T> Stream<T> getRecipesStream(RecipeType<T> recipeType, IFocusGroup focuses, boolean includeHidden) {
		if (!includeHidden && isRecipeTypeHidden(recipeType)) {
			return Stream.empty();
		}
		RecipeTypeData<T> recipeTypeData = recipeTypeDataMap.get(recipeType);
		Stream<T> recipes = this.pluginManager.getRecipes(recipeTypeData, focuses, includeHidden);
		if (!includeHidden) {
			FocusVisibilityMatcher[] matcherBox = focuses.isEmpty() ? null : new FocusVisibilityMatcher[1];
			recipes = recipes.filter(r -> isRecipeVisible(recipeTypeData, r, focuses, matcherBox));
		}
		return recipes;
	}

	public <T> boolean isRecipeVisible(IRecipeCategory<T> recipeCategory, T recipe, IFocusGroup focuses) {
		RecipeTypeData<T> recipeTypeData = recipeTypeDataMap.get(recipeCategory.getRecipeType());
		if (recipeTypeData.getHiddenRecipes().contains(recipe)) {
			return false;
		}
		return isRecipeVisible(recipeTypeData, recipe, focuses, null);
	}

	private <T> boolean isRecipeVisible(RecipeTypeData<T> recipeTypeData, T recipe, IFocusGroup focuses, @Nullable FocusVisibilityMatcher[] matcherBox) {
		// Fast path when there is no focus:
		// 1. While NEIJeiPlugin.read() enumerates recipes (the flag is set on that thread only), every recipe is handed
		//    out: createRecipeLayoutDrawable makes the same FocusLink visibility check on the reader threads, and NEI
		//    asks hiddenByIngredients about a recipe that got no layout. A second pass here (one setRecipe() per
		//    recipe) is not needed.
		// 2. In an unindexed category, when no recipe-context ingredients are hidden, every ingredient is visible so
		//    FocusLinks cannot hide a recipe.
		if (focuses.isEmpty() && (HostStarter.isReadingRecipes()
				|| !anyRecipeIngredientHidden && pendingByType.containsKey(recipeTypeData.getRecipeCategory().getRecipeType()))) {
			return true;
		}
		List<RecipeIngredientSupplier.FocusLink> focusLinks = getFocusLinks(recipeTypeData, recipe);
		if (focusLinks.isEmpty()) {
			return true;
		}
		if (focuses.isEmpty()) {
			for (RecipeIngredientSupplier.FocusLink focusLink : focusLinks) {
				if (!isUnfocusedLinkVisible(focusLink)) {
					return false;
				}
			}
			return true;
		}
		FocusVisibilityMatcher matcher;
		if (matcherBox != null) {
			matcher = matcherBox[0];
			if (matcher == null) {
				matcher = new FocusVisibilityMatcher(focuses, ingredientManager);
				matcherBox[0] = matcher;
			}
		} else {
			matcher = new FocusVisibilityMatcher(focuses, ingredientManager);
		}
		for (RecipeIngredientSupplier.FocusLink focusLink : focusLinks) {
			if (!matcher.isLinkVisible(focusLink, this::isIngredientVisible)) {
				return false;
			}
		}
		return true;
	}

	private boolean isUnfocusedLinkVisible(RecipeIngredientSupplier.FocusLink focusLink) {
		List<RecipeIngredientSupplier.FocusLink.Slot> slots = focusLink.slots();
		if (slots.isEmpty()) {
			return true;
		}
		int n = slots.get(0).ingredients().size();
		if (n == 0) {
			return true;
		}
		for (int i = 0; i < n; i++) {
			if (isLinkIndexVisible(slots, i, this::isIngredientVisible)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isLinkIndexVisible(
		List<RecipeIngredientSupplier.FocusLink.Slot> slots,
		int index,
		Predicate<ITypedIngredient<?>> isVisible
	) {
		for (int s = 0, slotCount = slots.size(); s < slotCount; s++) {
			List<? extends @Nullable ITypedIngredient<?>> ingredients = slots.get(s).ingredients();
			if (index < 0 || index >= ingredients.size()) {
				return false;
			}
			ITypedIngredient<?> ingredient = ingredients.get(index);
			if (ingredient != null && !isVisible.test(ingredient)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Pre-hashed O(S + F) matcher for {@link RecipeIngredientSupplier.FocusLink} visibility checks.
	 * Semantically identical to {@code FocusLink.getVisibleIngredientIndexes(...) != null}, but hashes the
	 * focus group's UIDs once per lookup stream instead of rescanning every slot ingredient for every focus
	 * (which is O(F * S) and stalls for minutes when mods like Malum query hundreds of focuses per category).
	 */
	private static final class FocusVisibilityMatcher {
		private final EnumMap<RecipeIngredientRole, RoleFocusIndex> byRole = new EnumMap<>(RecipeIngredientRole.class);

		FocusVisibilityMatcher(IFocusGroup focuses, IIngredientManager ingredientManager) {
			for (RecipeIngredientRole role : RecipeIngredientRole.values()) {
				List<IFocus<?>> roleFocuses = focuses.getFocuses(role).toList();
				if (!roleFocuses.isEmpty()) {
					byRole.put(role, new RoleFocusIndex(roleFocuses, ingredientManager));
				}
			}
		}

		boolean isLinkVisible(RecipeIngredientSupplier.FocusLink link, Predicate<ITypedIngredient<?>> isVisible) {
			List<RecipeIngredientSupplier.FocusLink.Slot> slots = link.slots();
			if (slots.isEmpty()) {
				return true;
			}
			IntOpenHashSet focusMatches = null;
			for (int s = 0, slotCount = slots.size(); s < slotCount; s++) {
				RecipeIngredientSupplier.FocusLink.Slot slot = slots.get(s);
				RoleFocusIndex roleIndex = byRole.get(slot.role());
				if (roleIndex != null) {
					focusMatches = roleIndex.matchSlot(slot.ingredients(), focusMatches);
				}
			}
			if (focusMatches != null && !focusMatches.isEmpty()) {
				var it = focusMatches.iterator();
				while (it.hasNext()) {
					if (isLinkIndexVisible(slots, it.nextInt(), isVisible)) {
						return true;
					}
				}
				return false;
			}
			int n = slots.get(0).ingredients().size();
			if (n == 0) {
				return true;
			}
			for (int i = 0; i < n; i++) {
				if (isLinkIndexVisible(slots, i, isVisible)) {
					return true;
				}
			}
			return false;
		}
	}

	private static final class RoleFocusIndex {
		private final IIngredientManager ingredientManager;
		private final int focusCount;
		private final Map<IIngredientType<?>, Map<Object, IntList>> exactByType = new HashMap<>();
		private final Map<IIngredientType<?>, Map<Object, IntList>> recipeByType = new HashMap<>();
		/**
		 * The items of the focuses. A stack's uid is its item, or its item with the subtype data, so a stack of another
		 * item matches none of them. Asking for its uid would first build the stack, which was most of the time a lookup
		 * spent on recipes that list thousands of items (the grindstone's).
		 */
		private final Set<Item> focusItems = Collections.newSetFromMap(new IdentityHashMap<>());

		RoleFocusIndex(List<IFocus<?>> focuses, IIngredientManager ingredientManager) {
			this.ingredientManager = ingredientManager;
			this.focusCount = focuses.size();
			for (int f = 0; f < focusCount; f++) {
				ITypedIngredient<?> tv = focuses.get(f).getTypedValue();
				IIngredientType<?> type = tv.getType();
				if (type == VanillaTypes.ITEM_STACK) {
					focusItems.add(itemOf(tv));
				}
				IIngredientHelper<?> helper = ingredientManager.getIngredientHelper(type);
				Object exactUid = getUidUnchecked(helper, tv, UidContext.Ingredient);
				Object recipeUid = getUidUnchecked(helper, tv, UidContext.Recipe);
				exactByType.computeIfAbsent(type, k -> new HashMap<>())
					.computeIfAbsent(exactUid, k -> new IntArrayList(1))
					.add(f);
				recipeByType.computeIfAbsent(type, k -> new HashMap<>())
					.computeIfAbsent(recipeUid, k -> new IntArrayList(1))
					.add(f);
			}
		}

		@Nullable
		IntOpenHashSet matchSlot(List<? extends @Nullable ITypedIngredient<?>> ingredients, @Nullable IntOpenHashSet results) {
			int size = ingredients.size();
			if (size == 0) {
				return results;
			}
			boolean[] exactMatched = null;
			int exactMatchedCount = 0;

			// Pass 1: exact (UidContext.Ingredient) matches
			IIngredientType<?> lastType = null;
			IIngredientHelper<?> lastHelper = null;
			Map<Object, IntList> lastExactMap = null;
			for (int i = 0; i < size; i++) {
				ITypedIngredient<?> ti = ingredients.get(i);
				if (ti == null) continue;
				IIngredientType<?> type = ti.getType();
				if (type != lastType) {
					lastType = type;
					lastExactMap = exactByType.get(type);
					lastHelper = lastExactMap != null ? ingredientManager.getIngredientHelper(type) : null;
				}
				if (lastExactMap == null || isOtherItem(ti, type)) continue;
				Object uid = getUidUnchecked(lastHelper, ti, UidContext.Ingredient);
				IntList hits = lastExactMap.get(uid);
				if (hits != null) {
					if (results == null) {
						results = new IntOpenHashSet();
					}
					results.add(i);
					if (exactMatched == null) {
						exactMatched = new boolean[focusCount];
					}
					for (int k = 0, n = hits.size(); k < n; k++) {
						int f = hits.getInt(k);
						if (!exactMatched[f]) {
							exactMatched[f] = true;
							exactMatchedCount++;
						}
					}
				}
			}

			// Pass 2: fallback (UidContext.Recipe) matches for focuses that had no exact match in this slot
			if (exactMatchedCount < focusCount) {
				lastType = null;
				lastHelper = null;
				Map<Object, IntList> lastRecipeMap = null;
				for (int i = 0; i < size; i++) {
					ITypedIngredient<?> ti = ingredients.get(i);
					if (ti == null) continue;
					IIngredientType<?> type = ti.getType();
					if (type != lastType) {
						lastType = type;
						lastRecipeMap = recipeByType.get(type);
						lastHelper = lastRecipeMap != null ? ingredientManager.getIngredientHelper(type) : null;
					}
					if (lastRecipeMap == null || isOtherItem(ti, type)) continue;
					Object uid = getUidUnchecked(lastHelper, ti, UidContext.Recipe);
					IntList hits = lastRecipeMap.get(uid);
					if (hits != null) {
						boolean anyUnmatched = (exactMatched == null);
						if (!anyUnmatched) {
							for (int k = 0, n = hits.size(); k < n; k++) {
								if (!exactMatched[hits.getInt(k)]) {
									anyUnmatched = true;
									break;
								}
							}
						}
						if (anyUnmatched) {
							if (results == null) {
								results = new IntOpenHashSet();
							}
							results.add(i);
						}
					}
				}
			}
			return results;
		}

		private boolean isOtherItem(ITypedIngredient<?> ingredient, IIngredientType<?> type) {
			return type == VanillaTypes.ITEM_STACK && !focusItems.contains(itemOf(ingredient));
		}

		@SuppressWarnings("unchecked")
		private static Item itemOf(ITypedIngredient<?> ingredient) {
			return ((ITypedIngredient<ItemStack>) ingredient).getBaseIngredient(VanillaTypes.ITEM_STACK);
		}

		@SuppressWarnings("unchecked")
		private static <T> Object getUidUnchecked(IIngredientHelper<?> helper, ITypedIngredient<?> ingredient, UidContext context) {
			return ((IIngredientHelper<T>) helper).getUid((ITypedIngredient<T>) ingredient, context);
		}
	}

	private boolean isIngredientVisible(ITypedIngredient<?> ingredient) {
		return ingredientVisibility.isIngredientVisible(ingredient, UidContext.Recipe);
	}

	/**
	 * JEI keeps every recipe's focus links, and a link holds a copy of each stack in its slots, NBT included: for the
	 * 350,000 anvil recipes of a pack with 200,000 items that was 2.4 million stacks. NEI's recipe manager remembers
	 * that a recipe has no links (nearly all of them). Small links are made again from the recipe when a lookup needs
	 * them, as JEI does for a recipe it has not indexed. Big links are kept for as long as the game has memory to spare
	 * ({@link #bigLinks}).
	 */
	private <T> void keepFocusLinks(RecipeTypeData<T> recipeTypeData, T recipe, List<RecipeIngredientSupplier.FocusLink> links) {
		if (links.isEmpty()) {
			recipeTypeData.addFocusLinks(recipe, links);
		} else if (linkedIngredients(links) > REMAKE_LINKS_UP_TO) {
			bigLinks.put(recipe, new SoftReference<>(List.copyOf(links)));
		}
	}

	/**
	 * Links with more ingredients than this are worth keeping: making them again runs the category's setRecipe over
	 * all of them, and a lookup with a focus asks for the links of every recipe the focus is in (a grindstone recipe of
	 * a big pack lists thousands of items, 7 ms each time). An anvil recipe has about seven.
	 */
	private static final int REMAKE_LINKS_UP_TO = 32;

	/**
	 * The big links by recipe, softly held: about 2 GB in a pack with 200,000 items, which the garbage collector may
	 * take back when memory runs short. A link that was taken back is made again from its recipe and kept again.
	 */
	private final Map<Object, SoftReference<List<RecipeIngredientSupplier.FocusLink>>> bigLinks =
		Collections.synchronizedMap(new IdentityHashMap<>());

	private static int linkedIngredients(List<RecipeIngredientSupplier.FocusLink> links) {
		int count = 0;
		for (RecipeIngredientSupplier.FocusLink link : links) {
			for (RecipeIngredientSupplier.FocusLink.Slot slot : link.slots()) {
				count += slot.ingredients().size();
			}
		}
		return count;
	}

	private <T> List<RecipeIngredientSupplier.FocusLink> getFocusLinks(RecipeTypeData<T> recipeTypeData, T recipe) {
		List<RecipeIngredientSupplier.FocusLink> focusLinks = recipeTypeData.getFocusLinks(recipe);
		if (focusLinks != null) {
			return focusLinks;
		}
		SoftReference<List<RecipeIngredientSupplier.FocusLink>> big = bigLinks.get(recipe);
		if (big != null) {
			focusLinks = big.get();
			if (focusLinks != null) {
				return focusLinks;
			}
		}
		RecipeIngredientSupplier ingredientSupplier = IngredientSupplierHelper.getIngredientSupplier(
			recipe,
			recipeTypeData.getRecipeCategory(),
			ingredientManager,
			recipeMaps.keySet()
		);
		focusLinks = ingredientSupplier.getFocusLinks();
		if (big != null) {
			bigLinks.put(recipe, new SoftReference<>(List.copyOf(focusLinks)));
		}
		return focusLinks;
	}

	public <T> Stream<Consumer<IIngredientAcceptor<?>>> getRecipeCatalystGroups(RecipeType<T> recipeType, boolean includeHidden) {
		Stream<Consumer<IIngredientAcceptor<?>>> catalysts = recipeTypeDataMap.get(recipeType)
			.getRecipeCategoryCatalysts()
			.stream();
		if (!includeHidden) {
			catalysts = catalysts.filter(c -> getRecipeCatalystIngredients(c, false).findAny().isPresent());
		}
		return catalysts;
	}

	public Stream<ITypedIngredient<?>> getRecipeCatalystIngredients(Consumer<IIngredientAcceptor<?>> catalystGroup, boolean includeHidden) {
		Stream<ITypedIngredient<?>> ingredients = resolveRecipeCatalyst(catalystGroup);
		if (!includeHidden) {
			ingredients = ingredients.filter(this::isRecipeCatalystVisible);
		}
		return ingredients;
	}

	private Stream<ITypedIngredient<?>> resolveRecipeCatalyst(Consumer<IIngredientAcceptor<?>> catalystGroup) {
		SimpleIngredientAcceptor acceptor = new SimpleIngredientAcceptor(ingredientManager);
		catalystGroup.accept(acceptor);
		return acceptor.getAllIngredients().stream().map(ingredientManager::normalizeTypedIngredient);
	}

	private boolean isRecipeCatalystVisible(ITypedIngredient<?> ingredient) {
		return ingredientVisibility.isIngredientVisible(ingredient, UidContext.Recipe);
	}

	@Override
	public <V> void onIngredientVisibilityChanged(ITypedIngredient<V> ingredient, boolean visible) {
		if (!visible) {
			anyRecipeIngredientHidden = true;
		}
		recipeCategoriesVisibleCache = null;
	}

	@Override
	public <V> void onIngredientsVisibilityChanged(Collection<ITypedIngredient<V>> ingredients, Collection<UidContext> contexts, boolean visible) {
		if (contexts.contains(UidContext.Recipe)) {
			if (!visible) {
				anyRecipeIngredientHidden = true;
			}
			recipeCategoriesVisibleCache = null;
		}
	}

	private boolean isRecipeTypeHidden(RecipeType<?> recipeType) {
		return hiddenRecipeTypes.contains(recipeType) || !getRecipeCategorySortingSnapshot().isVisible(recipeType);
	}

	private RecipeCategorySortingConfig.Snapshot getRecipeCategorySortingSnapshot() {
		RecipeCategorySortingConfig.Snapshot snapshot = this.recipeCategorySortingSnapshot;
		if (snapshot == null) {
			snapshot = this.recipeCategorySortingConfig.getSnapshot(this.recipeTypes);
			this.recipeCategorySortingSnapshot = snapshot;
		}
		return snapshot;
	}

	private void onRecipeCategorySortingConfigChanged() {
		this.recipeCategorySortingSnapshot = null;
		this.recipeCategoriesVisibleCache = null;
	}

	public void onRuntimeStopped() {
		HostStarter.clearActiveRecipeManagerHooks();
		this.removeRecipeCategorySortingConfigChangeListener.run();
	}

	public <T> void hideRecipes(RecipeType<T> recipeType, Collection<T> recipes) {
		RecipeTypeData<T> recipeTypeData = recipeTypeDataMap.get(recipeType);
		boolean changed;
		synchronized (recipeTypeData) {
			changed = recipeTypeData.getHiddenRecipes().addAll(recipes);
		}
		recipeCategoriesVisibleCache = null;
		if (changed) {
			HostStarter.recipesHidden();
		}
	}

	public <T> void unhideRecipes(RecipeType<T> recipeType, Collection<T> recipes) {
		RecipeTypeData<T> recipeTypeData = recipeTypeDataMap.get(recipeType);
		boolean changed;
		synchronized (recipeTypeData) {
			changed = recipeTypeData.getHiddenRecipes().removeAll(recipes);
		}
		recipeCategoriesVisibleCache = null;
		if (changed) {
			HostStarter.recipesUnhidden();
		}
	}

	public void hideRecipeCategory(RecipeType<?> recipeType) {
		boolean changed = hiddenRecipeTypes.add(recipeType);
		recipeCategoriesVisibleCache = null;
		if (changed) {
			HostStarter.recipesHidden();
		}
	}

	public void unhideRecipeCategory(RecipeType<?> recipeType) {
		recipeTypeDataMap.validate(recipeType);
		boolean changed = hiddenRecipeTypes.remove(recipeType);
		recipeCategoriesVisibleCache = null;
		if (changed) {
			HostStarter.recipesUnhidden();
		}
	}

	public <T> Optional<RecipeType<T>> getRecipeType(ResourceLocation recipeUid, Class<? extends T> recipeClass) {
		return recipeTypeDataMap.getType(recipeUid, recipeClass);
	}

	public Optional<RecipeType<?>> getRecipeType(ResourceLocation recipeUid) {
		return recipeTypeDataMap.getType(recipeUid);
	}

	@SuppressWarnings("unchecked")
	public <T> List<IRecipeCategoryDecorator<T>> getRecipeCategoryDecorators(RecipeType<T> recipeType) {
		return (List<IRecipeCategoryDecorator<T>>) (List<?>) this.recipeCategoryDecorators.get(recipeType);
	}

	public void compact() {
		synchronized (recipeMaps) {
			this.recipeMaps.values().forEach(RecipeMap::compact);
		}
	}

	public boolean isRecipeCatalyst(RecipeType<?> recipeType, IFocus<?> focus) {
		RecipeMap recipeMap = recipeMaps.get(focus.getRole());
		return recipeMap != null && recipeMap.isCatalystForRecipeCategory(recipeType, focus.getTypedValue());
	}
}
