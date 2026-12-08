package codechicken.nei.jei.start;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import codechicken.nei.NEIConfig;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.library.focus.FocusGroup;
import mezz.jei.library.gui.recipes.supplier.builder.IngredientSupplierBuilder;
import mezz.jei.library.ingredients.IIngredientSupplier;
import mezz.jei.library.recipes.collect.RecipeTypeData;
import mezz.jei.library.recipes.collect.RecipeTypeDataMap;
import mezz.jei.library.util.IngredientSupplierHelper;

/**
 * Builds JEI's recipe index on several threads while NEI loads JEI in the background.
 *
 * For every recipe it adds, JEI runs the category's setRecipe once to learn the recipe's ingredients, and files the
 * recipe under each of them. In All the Mods 9 Expert that took about 38% of JEI's 30 s of recipe registration, on one
 * thread. NEI's recipe reader already runs the same setRecipe calls on several threads. Here,
 * RecipeManagerInternalMixin calls {@link #prepare} at the start of each addRecipes call on NEI's loader thread: the
 * ingredient lists of a big batch are worked out on NEI's threads first, then JEI adds the recipes one by one in its
 * own order, taking each list from {@link #supplier} instead of working it out again. A recipe whose list failed on
 * another thread is worked out again on the loader thread, where JEI logs the error as usual.
 *
 * The thread count is NEI's option Recipe Reading Threads (or {@code -Dnei.recipeReadThreads}); 1 turns this off.
 */
public final class ParallelIndex {
	private static final String LOADER_THREAD = "NEI JEI loader";
	/** Smaller batches are not worth handing to other threads. */
	private static final int MIN_RECIPES = 256;
	private static final int CHUNK = 64;

	/** The ingredient lists worked out for the addRecipes call running on this thread, by recipe. */
	private static final ThreadLocal<Map<Object, IIngredientSupplier>> READY = new ThreadLocal<>();

	private static ExecutorService pool;
	private static int poolThreads;

	private ParallelIndex() {}

	/** At the start of RecipeManagerInternal.addRecipes. */
	public static <T> void prepare(RecipeTypeDataMap dataMap, RecipeType<T> type, List<T> recipes, IIngredientManager ingredientManager) {
		READY.remove();
		if (recipes == null || recipes.size() < MIN_RECIPES || !LOADER_THREAD.equals(Thread.currentThread().getName())) {
			return;
		}
		int threads = threads();
		if (threads <= 1) {
			return;
		}
		RecipeTypeData<T> data = dataMap.get(type);
		IRecipeCategory<T> category = data.getRecipeCategory();
		Set<T> hidden = data.getHiddenRecipes();

		int size = recipes.size();
		Object[] batch = recipes.toArray();
		IIngredientSupplier[] made = new IIngredientSupplier[size];
		ExecutorService executor = pool(threads);
		List<Future<?>> parts = new ArrayList<>();
		for (int start = 0; start < size; start += CHUNK) {
			int from = start;
			int to = Math.min(size, start + CHUNK);
			parts.add(executor.submit(() -> {
				for (int i = from; i < to; i++) {
					made[i] = make(category, hidden, batch[i], ingredientManager);
				}
			}));
		}
		for (Future<?> part : parts) {
			try {
				part.get();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			} catch (ExecutionException e) {
				// what that part did not make is made on this thread
			}
		}
		Map<Object, IIngredientSupplier> ready = new IdentityHashMap<>(size);
		for (int i = 0; i < size; i++) {
			if (made[i] != null) {
				ready.put(batch[i], made[i]);
			}
		}
		READY.set(ready);
	}

	@SuppressWarnings("unchecked")
	private static <T> IIngredientSupplier make(IRecipeCategory<T> category, Set<T> hidden, Object recipe, IIngredientManager ingredientManager) {
		try {
			T typed = (T) recipe;
			if (typed == null || hidden.contains(typed) || !category.isHandled(typed)) {
				return null;
			}
			IngredientSupplierBuilder builder = new IngredientSupplierBuilder(ingredientManager);
			category.setRecipe(builder, typed, FocusGroup.EMPTY);
			return builder.buildIngredientSupplier();
		} catch (RuntimeException | LinkageError e) {
			return null;
		}
	}

	/** In place of JEI's IngredientSupplierHelper.getIngredientSupplier inside RecipeManagerInternal.addRecipe. */
	public static <T> IIngredientSupplier supplier(T recipe, IRecipeCategory<T> category, IIngredientManager ingredientManager) {
		Map<Object, IIngredientSupplier> ready = READY.get();
		if (ready != null) {
			IIngredientSupplier supplier = ready.get(recipe);
			if (supplier != null) {
				return supplier;
			}
		}
		return IngredientSupplierHelper.getIngredientSupplier(recipe, category, ingredientManager);
	}

	/** At the end of RecipeManagerInternal.addRecipes. */
	public static void done() {
		READY.remove();
	}

	/** NEI's option Recipe Reading Threads: 0 is half of the processor's threads, at most 8. */
	private static int threads() {
		Integer property = Integer.getInteger("nei.recipeReadThreads");
		int set = property != null ? property : NEIConfig.RECIPE_READ_THREADS.getAsInt();
		if (set > 0) {
			return set;
		}
		return Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
	}

	private static synchronized ExecutorService pool(int threads) {
		if (pool == null || poolThreads != threads) {
			if (pool != null) {
				pool.shutdown();
			}
			AtomicInteger made = new AtomicInteger();
			pool = Executors.newFixedThreadPool(threads, task -> {
				Thread thread = new Thread(task, "NEI JEI indexer " + made.incrementAndGet());
				thread.setDaemon(true);
				return thread;
			});
			poolThreads = threads;
		}
		return pool;
	}
}
