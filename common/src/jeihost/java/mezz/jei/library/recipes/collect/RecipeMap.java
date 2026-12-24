package mezz.jei.library.recipes.collect;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientSupplier;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredientTypeWithSubtypes;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.UnmodifiableView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * NEI's copy of JEI 15.75's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), used in NEI's JEI
 * host in place of JEI's own.
 * <p>
 * Changes:
 * <ol>
 * <li>{@link #addRecipe} avoids allocating a temporary {@code IngredientUidIndex} (and its nested HashMaps and
 * MatchBuckets records) on every recipe and role.</li>
 * <li>{@code ingredientUidToCategoryMap} and {@code categoryCatalystUidToRecipeCategoryMap} store singleton
 * {@link RecipeType} entries directly without {@code MatchBuckets} or {@code ObjectOpenHashSet} wrappers.</li>
 * <li>Exposes {@link #compact(RecipeType)} so each lazily indexed category trims its backing arrays immediately.</li>
 * <li>The uid of an item stack whose item has no subtypes is the item, taken from the typed stack without making the
 * stack ({@link #uidOf}).</li>
 * </ol>
 */
public class RecipeMap {
	private final RecipeIngredientTable recipeTable = new RecipeIngredientTable();
	private final Map<IIngredientType<?>, Object2ObjectOpenHashMap<Object, Object>> ingredientUidToCategoryMap = new HashMap<>(4);
	private final Map<IIngredientType<?>, Object2ObjectOpenHashMap<Object, Object>> categoryCatalystUidToRecipeCategoryMap = new HashMap<>(4);
	private final IIngredientManager ingredientManager;
	private final RecipeIngredientRole role;

	public RecipeMap(IIngredientManager ingredientManager, RecipeIngredientRole role) {
		this.ingredientManager = ingredientManager;
		this.role = role;
	}

	public <T> Stream<RecipeType<?>> getRecipeTypes(ITypedIngredient<T> ingredient) {
		IIngredientType<T> ingredientType = ingredient.getType();
		Object uid = getIngredientUid(ingredient);
		Object recipeTypes = lookupCategoryEntry(ingredientUidToCategoryMap, ingredientType, uid);
		Object catalystRecipeTypes = lookupCategoryEntry(categoryCatalystUidToRecipeCategoryMap, ingredientType, uid);
		if (recipeTypes == null && catalystRecipeTypes == null) {
			return Stream.empty();
		}
		if (catalystRecipeTypes == null) {
			return streamCategoryEntry(recipeTypes);
		}
		if (recipeTypes == null) {
			return streamCategoryEntry(catalystRecipeTypes);
		}
		return Stream.concat(streamCategoryEntry(recipeTypes), streamCategoryEntry(catalystRecipeTypes));
	}

	public <T> void addCatalystForCategory(RecipeType<?> recipeType, ITypedIngredient<T> ingredient) {
		IIngredientType<T> ingredientType = ingredient.getType();
		Object uid = getIngredientUid(ingredient);
		addCategoryEntry(categoryCatalystUidToRecipeCategoryMap, ingredientType, uid, recipeType);
	}

	@UnmodifiableView
	public <T> List<T> getRecipes(RecipeType<T> recipeType, ITypedIngredient<?> ingredient) {
		return getRecipes(recipeType, ingredient.getType(), ingredient);
	}

	public <T> boolean isCatalystForRecipeCategory(RecipeType<T> recipeType, ITypedIngredient<?> ingredient) {
		return isCatalystForRecipeCategory(recipeType, ingredient.getType(), ingredient);
	}

	private <T, I> List<T> getRecipes(RecipeType<T> recipeType, IIngredientType<I> ingredientType, ITypedIngredient<?> ingredient) {
		ITypedIngredient<I> typedIngredient = ingredient.cast(ingredientType);
		if (typedIngredient == null) {
			return List.of();
		}
		Object uid = getIngredientUid(typedIngredient);
		return recipeTable.get(recipeType, ingredientType, uid);
	}

	@SuppressWarnings("unchecked")
	private <T, I> boolean isCatalystForRecipeCategory(RecipeType<T> recipeType, IIngredientType<I> ingredientType, ITypedIngredient<?> ingredient) {
		ITypedIngredient<I> typedIngredient = ingredient.cast(ingredientType);
		if (typedIngredient == null) {
			return false;
		}
		Object exactUid = getIngredientUid(typedIngredient);
		Object entry = lookupCategoryEntry(categoryCatalystUidToRecipeCategoryMap, ingredientType, exactUid);
		if (entry == null) {
			return false;
		}
		if (entry instanceof RecipeType<?> single) {
			return single.equals(recipeType);
		}
		return ((Set<RecipeType<?>>) entry).contains(recipeType);
	}

	public <T> void addRecipe(RecipeType<T> recipeType, T recipe, IIngredientSupplier ingredientSupplier) {
		List<ITypedIngredient<?>> ingredients = ingredientSupplier.getIngredients(this.role);
		int count = ingredients.size();
		if (count == 0) {
			return;
		}
		if (count == 1) {
			ITypedIngredient<?> ingredient = ingredients.get(0);
			IIngredientType<?> type = ingredient.getType();
			Object uid = getIngredientUid(ingredient);
			addExactEntry(recipeType, recipe, type, uid);
			return;
		}
		if (count <= 16) {
			IIngredientType<?>[] seenTypes = new IIngredientType<?>[count];
			Object[] seenUids = new Object[count];
			int seen = 0;
			IIngredientType<?> lastType = null;
			IIngredientHelper<?> lastHelper = null;
			for (int i = 0; i < count; i++) {
				ITypedIngredient<?> ingredient = ingredients.get(i);
				IIngredientType<?> type = ingredient.getType();
				if (type != lastType) {
					lastType = type;
					lastHelper = ingredientManager.getIngredientHelper(type);
				}
				Object uid = uidOf(type, lastHelper, ingredient);
				boolean dup = false;
				for (int j = 0; j < seen; j++) {
					if ((seenTypes[j] == type || seenTypes[j].equals(type)) && Objects.equals(seenUids[j], uid)) {
						dup = true;
						break;
					}
				}
				if (!dup) {
					seenTypes[seen] = type;
					seenUids[seen] = uid;
					seen++;
					addExactEntry(recipeType, recipe, type, uid);
				}
			}
			return;
		}

		// Large ingredient list (e.g., tag slots): fast single-type set when homogeneous, HashMap when mixed
		IIngredientType<?> firstType = ingredients.get(0).getType();
		IIngredientType<?> lastType = firstType;
		IIngredientHelper<?> lastHelper = ingredientManager.getIngredientHelper(firstType);
		ObjectOpenHashSet<Object> firstSet = new ObjectOpenHashSet<>(Math.min(count, 64));
		Map<IIngredientType<?>, ObjectOpenHashSet<Object>> extraSets = null;

		for (int i = 0; i < count; i++) {
			ITypedIngredient<?> ingredient = ingredients.get(i);
			IIngredientType<?> type = ingredient.getType();
			if (type != lastType) {
				lastType = type;
				lastHelper = ingredientManager.getIngredientHelper(type);
			}
			Object uid = uidOf(type, lastHelper, ingredient);
			ObjectOpenHashSet<Object> set;
			if (type == firstType || firstType.equals(type)) {
				set = firstSet;
			} else {
				if (extraSets == null) {
					extraSets = new HashMap<>(4);
				}
				set = extraSets.computeIfAbsent(type, k -> new ObjectOpenHashSet<>());
			}
			if (set.add(uid)) {
				addExactEntry(recipeType, recipe, type, uid);
			}
		}
	}

	private <T> void addExactEntry(RecipeType<T> recipeType, T recipe, IIngredientType<?> ingredientType, Object uid) {
		addCategoryEntry(ingredientUidToCategoryMap, ingredientType, uid, recipeType);
		recipeTable.addExact(recipe, recipeType, ingredientType, uid);
	}

	@SuppressWarnings("unchecked")
	private static void addCategoryEntry(
		Map<IIngredientType<?>, Object2ObjectOpenHashMap<Object, Object>> map,
		IIngredientType<?> ingredientType,
		Object uid,
		RecipeType<?> recipeType
	) {
		Object2ObjectOpenHashMap<Object, Object> row = map.get(ingredientType);
		if (row == null) {
			row = new Object2ObjectOpenHashMap<>();
			map.put(ingredientType, row);
			row.put(uid, recipeType);
			return;
		}
		Object existing = row.get(uid);
		if (existing == null) {
			row.put(uid, recipeType);
		} else if (existing instanceof RecipeType<?> single) {
			if (!single.equals(recipeType)) {
				ObjectOpenHashSet<RecipeType<?>> set = new ObjectOpenHashSet<>(2);
				set.add(single);
				set.add(recipeType);
				row.put(uid, set);
			}
		} else {
			((Set<RecipeType<?>>) existing).add(recipeType);
		}
	}

	private static Object lookupCategoryEntry(
		Map<IIngredientType<?>, Object2ObjectOpenHashMap<Object, Object>> map,
		IIngredientType<?> ingredientType,
		Object uid
	) {
		Object2ObjectOpenHashMap<Object, Object> row = map.get(ingredientType);
		return row != null ? row.get(uid) : null;
	}

	@SuppressWarnings("unchecked")
	private static Stream<RecipeType<?>> streamCategoryEntry(Object entry) {
		if (entry instanceof RecipeType<?> single) {
			return Stream.of(single);
		}
		return ((Set<RecipeType<?>>) entry).stream();
	}

	public void compact(RecipeType<?> recipeType) {
		recipeTable.compact(recipeType);
	}

	public void compact() {
		recipeTable.compact();
		for (Object2ObjectOpenHashMap<Object, Object> row : ingredientUidToCategoryMap.values()) {
			row.trim();
		}
		for (Object2ObjectOpenHashMap<Object, Object> row : categoryCatalystUidToRecipeCategoryMap.values()) {
			row.trim();
		}
	}

	private <T> Object getIngredientUid(ITypedIngredient<T> typedIngredient) {
		IIngredientType<T> type = typedIngredient.getType();
		IIngredientHelper<T> ingredientHelper = ingredientManager.getIngredientHelper(type);
		return uidOf(type, ingredientHelper, typedIngredient);
	}

	/** Whether an item has a subtype interpreter, by item: JEI asks its interpreter map with the stack's item and nothing else. */
	private final Map<Object, Boolean> itemHasSubtypes = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * The uid of {@link #getIngredientUidUnchecked}, but an item stack of an item without subtypes is not made for it:
	 * its uid is the item, which the typed stack knows. Making the stack copies its NBT, a quarter of the time the
	 * lookup index of a big pack took.
	 */
	private Object uidOf(IIngredientType<?> type, IIngredientHelper<?> helper, ITypedIngredient<?> ingredient) {
		if (type == VanillaTypes.ITEM_STACK) {
			@SuppressWarnings("unchecked")
			Object item = ((ITypedIngredient<ItemStack>) ingredient).getBaseIngredient(VanillaTypes.ITEM_STACK);
			Boolean has = itemHasSubtypes.get(item);
			if (has == null) {
				@SuppressWarnings("unchecked")
				IIngredientHelper<ItemStack> itemHelper = (IIngredientHelper<ItemStack>) helper;
				has = itemHelper.hasSubtypes((ItemStack) ingredient.getIngredient());
				itemHasSubtypes.put(item, has);
			}
			if (!has) {
				return item;
			}
		}
		return getIngredientUidUnchecked(type, helper, ingredient.getIngredient());
	}

	@SuppressWarnings("unchecked")
	private static <T> Object getIngredientUidUnchecked(IIngredientType<?> type, IIngredientHelper<?> helper, Object ingredient) {
		IIngredientHelper<T> h = (IIngredientHelper<T>) helper;
		T ing = (T) ingredient;
		if (type instanceof IIngredientTypeWithSubtypes<?, ?> subtypes) {
			if (!h.hasSubtypes(ing)) {
				return ((IIngredientTypeWithSubtypes<?, T>) subtypes).getBase(ing);
			}
		}
		return h.getUid(ing, UidContext.Recipe);
	}
}
