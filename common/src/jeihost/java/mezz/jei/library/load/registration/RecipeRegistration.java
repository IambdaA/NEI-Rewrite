package mezz.jei.library.load.registration;

import codechicken.nei.jeihost.HostStarter;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.helpers.IJeiHelpers;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.recipe.vanilla.IJeiIngredientInfoRecipe;
import mezz.jei.api.recipe.vanilla.IVanillaRecipeFactory;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.common.util.ErrorUtil;
import mezz.jei.library.plugins.jei.info.IngredientInfoRecipe;
import mezz.jei.library.recipes.RecipeManagerInternal;
import net.minecraft.network.chat.Component;
import net.minecraft.util.context.ContextMap;

import java.util.ArrayList;
import java.util.List;

/**
 * NEI's JEI host uses this copy of JEI 30.48's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz) in
 * place of JEI's own. It has two changes. While NEI loads JEI in the background, recipes added from any other thread
 * wait until that load is done (see {@link HostStarter#addLater}). Some mods keep this registration and add recipes
 * that the server sends after you join. JEI started on the client thread, so those additions never overlapped with it.
 * And on NEI's loader thread, {@link #getIngredientManager} runs the ingredient manager's client-thread-only calls on
 * the client thread (see {@link HostStarter#forPlugins}).
 */
public class RecipeRegistration implements IRecipeRegistration {
	/**
	 * Per-worker transaction buffer used while {@link mezz.jei.library.load.PluginCaller} runs
	 * {@code "Registering recipes"} in parallel. If a plugin throws mid-registration and is retried
	 * serially, discarding the buffer guarantees zero partial or duplicate recipes are committed.
	 */
	private static final ThreadLocal<List<Runnable>> WORKER_BUFFER = new ThreadLocal<>();

	public static void beginWorkerPlugin() {
		WORKER_BUFFER.set(new ArrayList<>());
	}

	/**
	 * Ends the worker's plugin and hands back what it registered, not added yet. {@link mezz.jei.library.load.PluginCaller}
	 * runs these on the loader thread in the plugins' own order once every worker is done, so that a recipe type several
	 * plugins add to has its recipes in the same order as with JEI's own one-thread start, at every launch.
	 */
	public static List<Runnable> takeWorkerPlugin() {
		List<Runnable> pending = WORKER_BUFFER.get();
		WORKER_BUFFER.remove();
		return pending != null ? pending : List.of();
	}

	public static void abortWorkerPlugin() {
		WORKER_BUFFER.remove();
	}

	private final IJeiHelpers jeiHelpers;
	private final IIngredientManager ingredientManager;
	private final RecipeManagerInternal recipeManager;
	private final ContextMap contextMap;

	public RecipeRegistration(
		IJeiHelpers jeiHelpers,
		IIngredientManager ingredientManager,
		RecipeManagerInternal recipeManager,
		ContextMap contextMap
	) {
		this.jeiHelpers = jeiHelpers;
		this.ingredientManager = ingredientManager;
		this.recipeManager = recipeManager;
		this.contextMap = contextMap;
	}

	@Override
	public IJeiHelpers getJeiHelpers() {
		return jeiHelpers;
	}

	@Override
	public IIngredientManager getIngredientManager() {
		return HostStarter.forPlugins(ingredientManager);
	}

	@Override
	public IVanillaRecipeFactory getVanillaRecipeFactory() {
		return jeiHelpers.getVanillaRecipeFactory();
	}

	@Override
	public ContextMap getContextMap() {
		return contextMap;
	}

	@Override
	public <T> void addRecipes(IRecipeType<T> recipeType, List<T> recipes) {
		ErrorUtil.checkNotNull(recipeType, "recipeType");
		ErrorUtil.checkNotNull(recipes, "recipes");
		ErrorUtil.validateRecipes(recipeType, recipes);
		if (HostStarter.addLater(recipeType, recipes)) {
			return;
		}
		List<Runnable> pending = WORKER_BUFFER.get();
		if (pending != null) {
			List<T> copy = new ArrayList<>(recipes);
			pending.add(() -> {
				synchronized (this.recipeManager) {
					this.recipeManager.addRecipes(recipeType, copy, contextMap);
				}
			});
			return;
		}
		synchronized (this.recipeManager) {
			this.recipeManager.addRecipes(recipeType, recipes, contextMap);
		}
	}

	@Override
	public <T> void addIngredientInfo(T ingredient, IIngredientType<T> ingredientType, Component... descriptionComponents) {
		ErrorUtil.checkNotNull(ingredient, "ingredient");
		ErrorUtil.checkNotNull(ingredientType, "ingredientType");
		ErrorUtil.checkNotEmpty(descriptionComponents, "descriptionComponents");

		addIngredientInfo(List.of(ingredient), ingredientType, descriptionComponents);
	}

	@Override
	public <T> void addIngredientInfo(List<T> ingredients, IIngredientType<T> ingredientType, Component... descriptionComponents) {
		ErrorUtil.checkNotEmpty(ingredients, "ingredients");
		ErrorUtil.checkNotNull(ingredientType, "ingredientType");
		ErrorUtil.checkNotEmpty(descriptionComponents, "descriptionComponents");

		IJeiIngredientInfoRecipe recipe = IngredientInfoRecipe.create(ingredientManager, ingredients, ingredientType, descriptionComponents);
		addRecipes(RecipeTypes.INFORMATION, List.of(recipe));
	}
}
