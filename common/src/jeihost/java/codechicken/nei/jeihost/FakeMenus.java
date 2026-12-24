package codechicken.nei.jeihost;

import net.minecraft.client.Minecraft;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;

/**
 * The fake anvils and grindstones of {@link VanillaRecipeWork}'s threads. A menu tells its player's screen about every
 * changed slot after each result; nobody looks at these, so they leave that out, except for {@link #setUp}.
 */
public final class FakeMenus {
	/** The result slot, after the two inputs in both menus. */
	private static final int RESULT = 2;

	private FakeMenus() {}

	public static AnvilMenu anvil() {
		return new AnvilMenu(0, inventory()) {
			@Override
			public void broadcastChanges() {}
		};
	}

	public static GrindstoneMenu grindstone() {
		return new GrindstoneMenu(0, inventory()) {
			@Override
			public void broadcastChanges() {}
		};
	}

	private static Inventory inventory() {
		return new Inventory(Objects.requireNonNull(Minecraft.getInstance().player));
	}

	/**
	 * Puts a stack in an input slot, and the menu works out its result once. {@link Slot#set} makes it do that twice with
	 * the same inputs: its container reports the change when it takes the stack, and then the slot reports it again.
	 */
	public static void put(AbstractContainerMenu menu, int index, ItemStack stack) {
		clearResult(menu);
		setUp(stack);
		Slot slot = menu.slots.get(index);
		if (slot.container instanceof SimpleContainer container) {
			container.setItem(slot.getContainerSlot(), stack);
		} else {
			slot.set(stack);
		}
	}

	/**
	 * Empties the result slot. A mod can refuse a pair (Botania does for its spell cloth), and Forge then leaves the slot
	 * alone, so it would still hold what the menu made before from other items.
	 */
	public static void clearResult(AbstractContainerMenu menu) {
		menu.slots.get(RESULT).container.setItem(0, ItemStack.EMPTY);
	}

	/**
	 * Forge sets a stack's capabilities up when somebody first asks for them, and some items write to their tag then
	 * (Occultism's miners add their mining time). JEI's menus ask when they compare the slots with what the player's
	 * screen has, so the result they give has those tags too. Comparing a stack with itself asks without a copy.
	 */
	public static void setUp(ItemStack stack) {
		if (!stack.isEmpty()) {
			ItemStack.isSameItemSameTags(stack, stack);
		}
	}

	/**
	 * What the grindstone gives for these two stacks. JEI's {@code getGrindstoneResult} has the menu work it out five
	 * times: twice for each slot and once more at the end.
	 */
	public static ItemStack grind(GrindstoneMenu menu, ItemStack top, ItemStack bottom) {
		put(menu, 0, top.copy());
		if (!bottom.isEmpty() || !menu.slots.get(1).getItem().isEmpty()) {
			put(menu, 1, bottom.copy());
		}
		return menu.slots.get(RESULT).getItem().copy();
	}
}
