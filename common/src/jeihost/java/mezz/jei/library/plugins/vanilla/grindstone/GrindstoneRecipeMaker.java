package mezz.jei.library.plugins.vanilla.grindstone;

import codechicken.nei.jeihost.FakeMenus;
import codechicken.nei.jeihost.LazyStacks;
import codechicken.nei.jeihost.VanillaRecipeWork;
import mezz.jei.api.recipe.vanilla.IJeiGrindstoneRecipe;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.common.platform.IPlatformRecipeHelper;
import mezz.jei.common.util.ErrorUtil;
import mezz.jei.common.util.RegistryUtil;
import mezz.jei.library.util.ResourceLocationUtil;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * NEI's copy of JEI 15.75's class (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), used in NEI's JEI
 * host in place of JEI's own. Two changes, with the same recipes in the same order: {@link #getDisenchantRecipes}
 * filters the enchantable items once before the enchantment loop, instead of making {@code new ItemStack(item)} and
 * asking {@code isEnchantable()} for every pair of enchantment and item (10 million stacks in a large pack). And the
 * recipes are made on several threads, each with a fake grindstone of its own ({@link VanillaRecipeWork}): on one thread
 * they took 23 seconds in a pack with 200,000 items.
 */
public final class GrindstoneRecipeMaker {
	private static final Logger LOGGER = LogManager.getLogger();

	public static List<IJeiGrindstoneRecipe> getGrindstoneRecipes(IIngredientManager ingredientManager, IPlatformRecipeHelper recipeHelper) {
		GrindstoneMenu fakeMenu = GrindstoneHelper.getFakeGrindstoneMenu();
		if (fakeMenu == null) {
			return List.of();
		}
		return getGrindstoneRecipes(ingredientManager, recipeHelper, fakeMenu);
	}

	public static List<IJeiGrindstoneRecipe> getGrindstoneRecipes(
		IIngredientManager ingredientManager,
		IPlatformRecipeHelper recipeHelper,
		GrindstoneMenu fakeMenu
	) {
		// the thread that asked keeps JEI's own fake grindstone, every other thread makes one for itself
		Thread asking = Thread.currentThread();
		Supplier<GrindstoneMenu> menus = () -> Thread.currentThread() == asking ? fakeMenu : FakeMenus.grindstone();
		List<IJeiGrindstoneRecipe> recipes = Stream.concat(
			getRepairRecipes(recipeHelper, ingredientManager, menus),
			getDisenchantRecipes(recipeHelper, menus)
		).toList();
		if (VanillaRecipeWork.check()) {
			check(recipes, ingredientManager, recipeHelper, fakeMenu);
		}
		return recipes;
	}

	/** {@code -Dnei.vanillaRecipeCheck=true}: makes the recipes once more on one thread and logs whether they are the same. */
	private static void check(List<IJeiGrindstoneRecipe> made, IIngredientManager ingredientManager, IPlatformRecipeHelper recipeHelper, GrindstoneMenu fakeMenu) {
		long start = System.currentTimeMillis();
		Supplier<GrindstoneMenu> menus = () -> fakeMenu;
		List<IJeiGrindstoneRecipe> serial = VanillaRecipeWork.onOneThread(() -> Stream.concat(
			getRepairRecipes(recipeHelper, ingredientManager, menus),
			getDisenchantRecipes(recipeHelper, menus)
		).toList());
		int different = made.size() == serial.size() ? 0 : Math.abs(made.size() - serial.size());
		for (int i = 0; i < Math.min(made.size(), serial.size()); i++) {
			IJeiGrindstoneRecipe a = serial.get(i);
			IJeiGrindstoneRecipe b = made.get(i);
			if (!sameStacks(a.getTopInputs(), b.getTopInputs()) || !sameStacks(a.getBottomInputs(), b.getBottomInputs())
				|| !sameStacks(a.getOutputs(), b.getOutputs()) || !Objects.equals(a.getUid(), b.getUid())) {
				if (different++ < 3) {
					LOGGER.info("NEI grindstone check: recipe {} ({}) differs: top {}, bottom {}, result {}", i, a.getUid(),
						firstDifference(a.getTopInputs(), b.getTopInputs()), firstDifference(a.getBottomInputs(), b.getBottomInputs()),
						firstDifference(a.getOutputs(), b.getOutputs()));
				}
			}
		}
		LOGGER.info("NEI grindstone check: {} recipes made again on one thread in {} ms, {} different", serial.size(),
			System.currentTimeMillis() - start, different);
	}

	/** For the check's log line: the first place where two lists differ, and whether the item gives equal stacks at all. */
	private static String firstDifference(List<ItemStack> a, List<ItemStack> b) {
		if (a.size() != b.size()) {
			return a.size() + " and " + b.size() + " stacks";
		}
		for (int i = 0; i < a.size(); i++) {
			ItemStack x = a.get(i);
			ItemStack y = b.get(i);
			if (!ItemStack.matches(x, y)) {
				boolean stable = ItemStack.matches(new ItemStack(x.getItem()), new ItemStack(x.getItem()));
				return "at " + i + ": " + x + x.getTag() + " and " + y + y.getTag() + " (two new stacks of the item are "
					+ (stable ? "equal" : "different") + ", a copy is " + (ItemStack.matches(x, x.copy()) ? "equal" : "different") + ")";
			}
		}
		return "same";
	}

	private static boolean sameStacks(List<ItemStack> a, List<ItemStack> b) {
		if (a.size() != b.size()) {
			return false;
		}
		for (int i = 0; i < a.size(); i++) {
			if (!ItemStack.matches(a.get(i), b.get(i))) {
				return false;
			}
		}
		return true;
	}

	private static Stream<IJeiGrindstoneRecipe> getDisenchantRecipes(IPlatformRecipeHelper recipeHelper, Supplier<GrindstoneMenu> menus) {
		Registry<Enchantment> enchantmentRegistry = RegistryUtil.getRegistry(Registries.ENCHANTMENT);
		Registry<Item> itemRegistry = RegistryUtil.getRegistry(Registries.ITEM);

		List<Enchantment> enchantments = enchantmentRegistry.stream().toList();
		// Pre-filter enchantable items once instead of allocating new ItemStack(item) inside the enchantment loop.
		List<ItemStack> enchantableStacks = new ArrayList<>();
		for (Item item : itemRegistry) {
			ItemStack stack = new ItemStack(item);
			if (stack.isEnchantable()) {
				enchantableStacks.add(stack);
			}
		}

		// the result is the same stack for every enchantment and level of an item: one is kept
		LazyStacks.Same same = new LazyStacks.Same();
		// one enchantment is one piece of work: its recipes for every level
		List<List<IJeiGrindstoneRecipe>> made = VanillaRecipeWork.run("grindstone recipes", enchantments.size(), menus, (index, fakeMenu, strict) -> {
			Enchantment enchantment = enchantments.get(index);
			List<IJeiGrindstoneRecipe> recipes = new ArrayList<>();
			if (enchantment.isCurse()) {
				return recipes;
			}
			ResourceLocation enchantmentId = enchantmentRegistry.getKey(enchantment);
			List<ItemStack> matchingItems = new ArrayList<>();
			for (ItemStack base : enchantableStacks) {
				if (canEnchant(recipeHelper, base, enchantment, enchantmentId, strict)) {
					matchingItems.add(base);
				}
			}
			if (matchingItems.isEmpty()) {
				return recipes;
			}
			int maxLevel = Math.min(enchantment.getMaxLevel(), 10);
			for (int level = 1; level <= maxLevel; level++) {
				List<ItemStack> topInputs = new ArrayList<>(matchingItems.size());
				List<ItemStack> bottomInputs = new ArrayList<>(matchingItems.size());
				List<ItemStack> outputs = new ArrayList<>(matchingItems.size());
				List<ItemStack> bases = new ArrayList<>(matchingItems.size());
				for (ItemStack itemStack : matchingItems) {
					ItemStack enchanted = itemStack.copy();
					enchanted.enchant(enchantment, level);
					ItemStack output = getResult(recipeHelper, fakeMenu, enchanted, ItemStack.EMPTY, strict);
					if (!output.isEmpty()) {
						topInputs.add(enchanted);
						bottomInputs.add(ItemStack.EMPTY);
						outputs.add(LazyStacks.ENABLED ? same.of(output) : output);
						bases.add(itemStack);
					}
				}
				if (LazyStacks.ENABLED && !topInputs.isEmpty()) {
					// the enchanted copies are made again when they are asked for, from the items they were made from
					topInputs = LazyStacks.enchanted(bases.toArray(new ItemStack[0]), enchantment, level);
					bottomInputs = java.util.Collections.nCopies(bases.size(), ItemStack.EMPTY);
				}
				if (!topInputs.isEmpty()) {
					ResourceLocation uid = getDisenchantmentRecipeUid(enchantmentId, level);
					recipes.add(new GrindstoneRecipe(topInputs, bottomInputs, outputs, -1, -1, uid));
				}
			}
			return recipes;
		});
		return made.stream().flatMap(List::stream);
	}

	@Nullable
	private static ResourceLocation getDisenchantmentRecipeUid(@Nullable ResourceLocation enchantmentId, int level) {
		if (enchantmentId == null) {
			return null;
		}
		String levelStr = Integer.toString(level);
		String raw = "/grindstone.disenchantment.%s.%s.%s".formatted(enchantmentId.getNamespace(), enchantmentId.getPath(), levelStr);
		String sanitized = ResourceLocationUtil.sanitizePath(raw);
		return new ResourceLocation("minecraft", sanitized);
	}

	private static boolean canEnchant(
		IPlatformRecipeHelper recipeHelper,
		ItemStack stack,
		Enchantment enchantment,
		@Nullable ResourceLocation enchantmentId,
		boolean strict
	) {
		try {
			return enchantment.canEnchant(stack) && recipeHelper.isItemEnchantable(stack, enchantment);
		} catch (RuntimeException e) {
			if (strict) {
				throw e; // made again on one thread, where the error is logged as JEI logs it
			}
			String itemStackInfo = ErrorUtil.getItemStackInfo(stack);
			LOGGER.error("Failed to check if enchantment {} can be applied to item: {}", enchantmentId, itemStackInfo, e);
			return false;
		}
	}

	private static Stream<IJeiGrindstoneRecipe> getRepairRecipes(
		IPlatformRecipeHelper recipeHelper,
		IIngredientManager ingredientManager,
		Supplier<GrindstoneMenu> menus
	) {
		List<ItemStack> damageable = ingredientManager.getAllItemStacks().stream()
			.filter(ItemStack::isDamageableItem)
			.toList();
		List<IJeiGrindstoneRecipe> made = VanillaRecipeWork.run("grindstone repairs", damageable.size(), menus, (index, fakeMenu, strict) -> {
				ItemStack itemStack = damageable.get(index);
				ItemStack damaged1 = itemStack.copy();
				damaged1.setDamageValue(damaged1.getMaxDamage() * 3 / 4);
				ItemStack damaged2 = damaged1.copy();
				String descriptionId = itemStack.getItem().getDescriptionId();
				String raw = "/grindstone.repair." + descriptionId;
				String sanitized = ResourceLocationUtil.sanitizePath(raw);
				return getGrindstoneRecipe(recipeHelper, fakeMenu, damaged1, damaged2, new ResourceLocation("minecraft", sanitized), strict);
			});
		return made.stream().filter(Objects::nonNull);
	}

	/** One thread's own grindstone works each result out once; the thread that asked does it JEI's way. */
	private static ItemStack getResult(IPlatformRecipeHelper recipeHelper, GrindstoneMenu menu, ItemStack top, ItemStack bottom, boolean strict) {
		return strict ? FakeMenus.grind(menu, top, bottom) : recipeHelper.getGrindstoneResult(menu, top, bottom);
	}

	@Nullable
	private static IJeiGrindstoneRecipe getGrindstoneRecipe(
		IPlatformRecipeHelper recipeHelper,
		GrindstoneMenu fakeMenu,
		ItemStack topInput,
		ItemStack bottomInput,
		@Nullable ResourceLocation uid,
		boolean strict
	) {
		ItemStack output = getResult(recipeHelper, fakeMenu, topInput, bottomInput, strict);
		if (output.isEmpty()) {
			return null;
		}
		return new GrindstoneRecipe(List.of(topInput), List.of(bottomInput), List.of(output), -1, -1, uid);
	}

	public static void clearCache() {
		GrindstoneHelper.clearCache();
	}
}
