package mezz.jei.common.ingredients.itemStacks;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredientTypeWithSubtypes;
import mezz.jei.api.ingredients.ITypedIngredient;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.level.ItemLike;

import java.time.Duration;
import java.util.Optional;

/**
 * NEI's copy of JEI 30.47's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), used in NEI's JEI
 * host in place of JEI's own. The only change: {@link #CACHE} uses 16 concurrency stripes, a bounded size of 16,384,
 * and a 10-second expiration instead of {@code concurrencyLevel(1)} with a 1-second expiration, eliminating global
 * lock contention and expiry thrashing across NEI's parallel plugin loader and recipe reader threads.
 */
public abstract class TypedItemStack implements ITypedIngredient<ItemStack> {
	private static final LoadingCache<TypedItemStack, ItemStack> CACHE = CacheBuilder.newBuilder()
		.expireAfterAccess(Duration.ofSeconds(10))
		.maximumSize(16384)
		.concurrencyLevel(16)
		.build(new CacheLoader<>() {
			@Override
			public ItemStack load(TypedItemStack key) {
				return key.createItemStackUncached();
			}
		});

	public static ITypedIngredient<ItemStack> create(ItemStack ingredient) {
		if (ingredient.getCount() == 1) {
			return NormalizedTypedItemStack.create(ingredient.typeHolder(), ingredient.getComponentsPatch());
		}
		return new FullTypedItemStack(ingredient.typeHolder(), ingredient.getComponentsPatch(), ingredient.getCount());
	}

	public static ITypedIngredient<ItemStack> create(ItemStackTemplate ingredient) {
		if (ingredient.count() == 1) {
			return NormalizedTypedItemStack.create(ingredient.typeHolder(), ingredient.components());
		}
		return new FullTypedItemStack(ingredient.typeHolder(), ingredient.components(), ingredient.count());
	}

	public static ITypedIngredient<ItemStack> create(ItemLike itemLike) {
		Item item = itemLike.asItem();
		Holder<Item> itemHolder = item.builtInRegistryHolder();
		return new NormalizedTypedItem(itemHolder);
	}


	@Override
	public final ItemStack getIngredient() {
		return CACHE.getUnchecked(this);
	}

	@Override
	public abstract TypedItemStack normalize(IIngredientHelper<ItemStack> ingredientHelper);

	@Override
	public final Optional<ItemStack> getItemStack() {
		return Optional.of(getIngredient());
	}

	@Override
	public final <B> B getBaseIngredient(IIngredientTypeWithSubtypes<B, ItemStack> ingredientType) {
		Item item = getItem();
		Class<? extends B> ingredientBaseClass = ingredientType.getIngredientBaseClass();
		return ingredientBaseClass.cast(item);
	}

	@Override
	public final IIngredientType<ItemStack> getType() {
		return VanillaTypes.ITEM_STACK;
	}


	protected abstract Item getItem();

	protected abstract ItemStack createItemStackUncached();
}
