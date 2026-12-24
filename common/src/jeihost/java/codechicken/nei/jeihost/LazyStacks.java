package codechicken.nei.jeihost;

import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.AbstractList;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The enchanted stacks of JEI's anvil and grindstone recipes, made when they are asked for instead of kept. JEI keeps
 * one stack for every item with every enchantment at every level, three times over (the anvil's result, the
 * grindstone's input and its result): 3.6 million stacks and 2.5 GB in a pack with 200,000 items. A list here keeps
 * what the stacks are made from and makes an equal stack on every {@code get}. An anvil result is only replaced this
 * way after the result the anvil gave has been compared with the one made here.
 * <p>
 * The lists compare and hash by identity: their stacks are new objects every time, and a stack has no hash of its own,
 * so a recipe record that holds such a list keeps one hash for its lifetime, as it does with JEI's lists.
 */
public final class LazyStacks {
	/** {@code -Dnei.lazyRecipeStacks=false} keeps every stack, as JEI does. */
	public static final boolean ENABLED = !"false".equals(System.getProperty("nei.lazyRecipeStacks"));

	private LazyStacks() {}

	private abstract static class Made extends AbstractList<ItemStack> implements RandomAccess {
		@Override
		public final boolean equals(Object other) {
			return other == this;
		}

		@Override
		public final int hashCode() {
			return System.identityHashCode(this);
		}
	}

	/** {@code bases[i].copy()} with the enchantment at this level: what JEI's grindstone recipes put in the top slot. */
	public static List<ItemStack> enchanted(ItemStack[] bases, Enchantment enchantment, int level) {
		return new Made() {
			@Override
			public ItemStack get(int index) {
				ItemStack enchanted = bases[index].copy();
				enchanted.enchant(enchantment, level);
				return enchanted;
			}

			@Override
			public int size() {
				return bases.length;
			}
		};
	}

	/**
	 * What an anvil gives for an item without enchantments and a book: the item with the book's enchantments and the
	 * repair cost of one use. Mods can change the anvil's result, so this is only a guess until it has been compared
	 * with the real one ({@link #anvilResults}).
	 */
	private static ItemStack anvilGuess(ItemStack ingredient, ItemStack book) {
		ItemStack result = ingredient.copy();
		Map<Enchantment, Integer> enchantments = EnchantmentHelper.getEnchantments(book);
		result.setRepairCost(AnvilMenu.calculateIncreasedRepairCost(Math.max(ingredient.getBaseRepairCost(), book.getBaseRepairCost())));
		EnchantmentHelper.setEnchantments(enchantments, result);
		return result;
	}

	/**
	 * A list that makes the anvil's results for the ingredient and each book, or null when one of {@code actual} (what
	 * the anvil gave, one for each book) is not exactly what would be made: JEI's list is kept then.
	 */
	public static List<ItemStack> anvilResults(ItemStack ingredient, List<ItemStack> books, List<ItemStack> actual) {
		if (actual.size() != books.size() || ingredient.isEnchanted()) {
			return null;
		}
		for (int i = 0; i < actual.size(); i++) {
			if (!ItemStack.matches(actual.get(i), anvilGuess(ingredient, books.get(i)))) {
				return null;
			}
		}
		return new Made() {
			@Override
			public ItemStack get(int index) {
				return anvilGuess(ingredient, books.get(index));
			}

			@Override
			public int size() {
				return books.size();
			}
		};
	}

	/** One stack for all equal stacks given to it (same item, count and NBT): the grindstone's results are the same for every enchantment of an item. */
	public static final class Same {
		private record Key(ItemStack stack, int hash) {
			@Override
			public boolean equals(Object other) {
				return other instanceof Key key && key.hash == hash && ItemStack.matches(key.stack, stack);
			}

			@Override
			public int hashCode() {
				return hash;
			}
		}

		private final ConcurrentHashMap<Key, ItemStack> seen = new ConcurrentHashMap<>();

		public ItemStack of(ItemStack stack) {
			if (stack.isEmpty()) {
				return stack;
			}
			int hash = 31 * (31 * System.identityHashCode(stack.getItem()) + stack.getCount()) + (stack.getTag() == null ? 0 : stack.getTag().hashCode());
			ItemStack first = seen.putIfAbsent(new Key(stack, hash), stack);
			return first != null ? first : stack;
		}
	}
}
