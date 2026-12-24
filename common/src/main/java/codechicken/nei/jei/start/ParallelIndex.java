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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import codechicken.nei.NEIConfig;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.library.focus.FocusGroup;
import mezz.jei.library.gui.recipes.supplier.builder.IngredientSupplierBuilder;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.library.ingredients.RecipeIngredientSupplier;
import mezz.jei.library.recipes.collect.RecipeTypeData;
import mezz.jei.library.recipes.collect.RecipeTypeDataMap;
import mezz.jei.library.util.IngredientSupplierHelper;

/**
 * Builds JEI's recipe index on several threads, while NEI loads JEI in the background or while JEI loads on the game
 * thread (installed JEI versions that NEI can't start in the background).
 *
 * For every recipe it adds, JEI runs the category's setRecipe once to learn the recipe's ingredients, and files the
 * recipe under each of them. In All the Mods 9 Expert that took about 38% of JEI's 30 s of recipe registration, on one
 * thread. NEI's recipe reader already runs the same setRecipe calls on several threads. Here,
 * RecipeManagerInternalMixin calls {@link #prepare} at the start of each addRecipes call on the thread JEI loads on: the
 * ingredient lists of a big batch are worked out on NEI's threads first, then JEI adds the recipes one by one in its
 * own order, taking each list from {@link #supplier} instead of working it out again. A recipe whose list failed on
 * another thread is worked out again on JEI's thread, where JEI logs the error as usual.
 *
 * The thread count is NEI's option Recipe Reading Threads (or {@code -Dnei.recipeReadThreads}); 1 turns this off.
 */
public final class ParallelIndex {
	private static final String LOADER_THREAD = "NEI JEI loader";
	/** Smaller batches are not worth handing to other threads. */
	private static final int MIN_RECIPES = 256;
	private static final int CHUNK = 64;

	/** The ingredient lists worked out for the addRecipes call running on this thread, by recipe. */
	private static final ThreadLocal<Map<Object, RecipeIngredientSupplier>> READY = new ThreadLocal<>();

	/** How long the game thread waits for one batch before it gives up on the other threads. */
	private static final long GAME_THREAD_WAIT_NANOS = 30_000_000_000L;
	private static volatile boolean gameThreadOff;

	private static ExecutorService pool;
	private static int poolThreads;

	private ParallelIndex() {}

	/** At the start of RecipeManagerInternal.addRecipes. */
	public static <T> void prepare(RecipeTypeDataMap dataMap, RecipeType<T> type, List<T> recipes, IIngredientManager ingredientManager, Set<RecipeIngredientRole> roles) {
		READY.remove();
		if (recipes == null || recipes.size() < MIN_RECIPES) {
			return;
		}
		// NEI's loader thread (or its parallel plugin workers), or the game thread when JEI loads there (installed JEI
		// versions NEI can't start in the background): the game thread waits for the batch, with a time limit in case a recipe's code waits for it
		boolean onGameThread = !Thread.currentThread().getName().startsWith(LOADER_THREAD);
		if (onGameThread && (gameThreadOff || !net.minecraft.client.Minecraft.getInstance().isSameThread())) {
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
		RecipeIngredientSupplier[] made = new RecipeIngredientSupplier[size];
		ExecutorService executor = pool(threads);
		List<Future<?>> parts = new ArrayList<>();
		for (int start = 0; start < size; start += CHUNK) {
			int from = start;
			int to = Math.min(size, start + CHUNK);
			parts.add(executor.submit(() -> {
				for (int i = from; i < to; i++) {
					made[i] = make(category, hidden, batch[i], ingredientManager, roles);
				}
			}));
		}
		long deadline = System.nanoTime() + GAME_THREAD_WAIT_NANOS;
		for (Future<?> part : parts) {
			try {
				if (onGameThread) {
					part.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
				} else {
					part.get();
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			} catch (ExecutionException e) {
				// what that part did not make is made on this thread
			} catch (TimeoutException e) {
				// a recipe waits for the game thread, which waits here: JEI works the batch out alone, as it does
				// without NEI, and so does every later batch on this thread
				gameThreadOff = true;
				for (Future<?> p : parts) {
					p.cancel(false);
				}
				codechicken.nei.NotEnoughItems.LOGGER.warn("NEI: JEI's {} recipes took over {} s on NEI's threads; JEI indexes its recipes on the game thread alone from now on",
					type.getUid(), GAME_THREAD_WAIT_NANOS / 1_000_000_000L);
				return;
			}
		}
		Map<Object, RecipeIngredientSupplier> ready = new IdentityHashMap<>(size);
		for (int i = 0; i < size; i++) {
			if (made[i] != null) {
				ready.put(batch[i], made[i]);
			}
		}
		READY.set(ready);
	}

	@SuppressWarnings("unchecked")
	private static <T> RecipeIngredientSupplier make(IRecipeCategory<T> category, Set<T> hidden, Object recipe, IIngredientManager ingredientManager, Set<RecipeIngredientRole> roles) {
		try {
			T typed = (T) recipe;
			if (typed == null || hidden.contains(typed) || !category.isHandled(typed)) {
				return null;
			}
			IngredientSupplierBuilder builder = new IngredientSupplierBuilder(ingredientManager, roles);
			category.setRecipe(builder, typed, FocusGroup.EMPTY);
			return builder.buildIngredientSupplier();
		} catch (RuntimeException | LinkageError e) {
			return null;
		}
	}

	/** In place of JEI's IngredientSupplierHelper.getIngredientSupplier inside RecipeManagerInternal.addRecipe. */
	public static <T> RecipeIngredientSupplier supplier(T recipe, IRecipeCategory<T> category, IIngredientManager ingredientManager, Set<RecipeIngredientRole> roles) {
		Map<Object, RecipeIngredientSupplier> ready = READY.get();
		if (ready != null) {
			RecipeIngredientSupplier supplier = ready.get(recipe);
			if (supplier != null) {
				return supplier;
			}
		}
		return IngredientSupplierHelper.getIngredientSupplier(recipe, category, ingredientManager, roles);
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
