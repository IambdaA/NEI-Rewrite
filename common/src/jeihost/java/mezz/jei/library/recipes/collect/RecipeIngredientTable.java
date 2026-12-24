package mezz.jei.library.recipes.collect;

import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.recipe.RecipeType;
import org.jetbrains.annotations.UnmodifiableView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * NEI's copy of JEI 15.75's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), used in NEI's JEI
 * host in place of JEI's own. Adds {@link #compact(RecipeType)} so each lazily indexed category trims its backing
 * buckets immediately after indexing.
 */
public class RecipeIngredientTable {
	private final Map<RecipeType<?>, IngredientToRecipesMap<?>> map = new HashMap<>();

	public <V> void addExact(V recipe, RecipeType<V> recipeType, IIngredientType<?> ingredientType, Object uid) {
		@SuppressWarnings("unchecked")
		IngredientToRecipesMap<V> ingredientToRecipesMap = (IngredientToRecipesMap<V>) this.map.computeIfAbsent(recipeType, k -> new IngredientToRecipesMap<>());
		ingredientToRecipesMap.addExact(recipe, ingredientType, uid);
	}

	@UnmodifiableView
	public <V> List<V> get(RecipeType<V> recipeType, IIngredientType<?> ingredientType, Object uid) {
		@SuppressWarnings("unchecked")
		IngredientToRecipesMap<V> ingredientToRecipesMap = (IngredientToRecipesMap<V>) this.map.get(recipeType);
		if (ingredientToRecipesMap == null) {
			return List.of();
		}
		return ingredientToRecipesMap.get(ingredientType, uid);
	}

	public void compact(RecipeType<?> recipeType) {
		IngredientToRecipesMap<?> ingredientToRecipesMap = this.map.get(recipeType);
		if (ingredientToRecipesMap != null) {
			ingredientToRecipesMap.compact();
		}
	}

	public void compact() {
		map.values().forEach(IngredientToRecipesMap::compact);
	}
}
