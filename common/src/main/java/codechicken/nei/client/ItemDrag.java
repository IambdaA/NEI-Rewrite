package codechicken.nei.client;

import codechicken.nei.NEIActions;
import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.item.Stacks;
import codechicken.nei.net.CheatPackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * NEI's middle-click drag ({@code PanelWidget#handleClick} with button 2, {@code handleDraggedClick}, {@code postDraw}): a
 * middle click on a panel item hangs a stack on the mouse, not on the vanilla cursor, and the next presses put it somewhere
 * ({@code NEIClientEvents#dragPressed}). This class keeps the stack and its screen, draws it, and cheats it into a slot.
 */
public final class ItemDrag {

    private static ItemStack dragged = ItemStack.EMPTY;
    private static Screen screen;

    private ItemDrag() {}

    /** The stack on the mouse, or EMPTY when no drag runs. */
    public static ItemStack dragged() {
        return dragged;
    }

    static boolean active() {
        return !dragged.isEmpty();
    }

    /** Starts a drag of {@code stack} on this screen. As in NEI, nothing starts while the cursor holds a stack. */
    static void start(Screen current, ItemStack stack) {
        if (stack.isEmpty() || !(current instanceof AbstractContainerScreen<?> container)) return;
        if (!container.getMenu().getCarried().isEmpty()) return;
        dragged = stack.copy();
        screen = current;
    }

    static void end() {
        dragged = ItemStack.EMPTY;
        screen = null;
    }

    /** A drag belongs to the screen it started on: a different screen (the old one closed) ends it. */
    static void endUnless(Screen current) {
        if (active() && current != screen) end();
    }

    /** The stack under the mouse, centred on it (NEI's {@code drawItem(mousex - 8, mousey - 8)}). */
    static void render(GuiGraphics g, int mx, int my) {
        if (active()) drawStack(g, dragged, mx, my);
    }

    /** A stack on the cursor, with its count. */
    static void drawStack(GuiGraphics g, ItemStack stack, int mx, int my) {
        if (stack.isEmpty()) return;
        Draw.stack(g, stack, mx - 8, my - 8);
        Gfx.decorations(g, Minecraft.getInstance().font, stack, mx - 8, my - 8);
    }

    /**
     * NEI's {@code CheatItemHandler} for a press on a container slot: the slot takes the dragged amount (a left press) or one
     * (a right press), up to the slot's and the item's limit, counted only over the same item; a different item is replaced. Returns false when cheating
     * is not allowed here, which ends the drag. Creative: the player's own slots, through the game mode, as the creative
     * screen does; server: the cheat packet, which the server accepts within the same limits.
     */
    static boolean dropInto(AbstractContainerScreen<?> container, Slot slot, int button) {
        if (!NEIConfig.CHEAT_ENABLED.getAsBoolean()) return false;
        final boolean creative = container instanceof CreativeModeInventoryScreen;
        if (!creative && !Deleting.server()) return false;

        if (codechicken.nei.item.IngredientCarrier.is(dragged)) return false; // a chemical is no item to give
        ItemStack given = dragged;
        if (FluidDisplay.is(dragged)) { // a fluid gives its bucket, as the item panel's cheat click does
            final ItemStack bucket = NEIActions.bucketOf(dragged);
            if (bucket.isEmpty()) return false;
            given = Stacks.withCount(bucket, dragged.getCount());
        }
        if (creative && !playerSlot(slot)) return true; // the creative picker's slots take nothing
        if (!slot.mayPlace(given)) return true;

        final ItemStack current = slot.getItem();

        // NEI's CheatItemHandler: a different item in the slot is replaced, so it counts as empty
        final int contents = current.isEmpty() || ItemStack.isSameItemSameTags(given, current) ? current.getCount() : 0;
        final int add = button == 0 ? given.getCount() : 1;
        final int total = Math.min(contents + add, Math.min(slot.getMaxStackSize(given), given.getMaxStackSize()));
        if (total <= contents) return true;

        final ItemStack placed = Stacks.withCount(given, total);
        if (creative) {
            // the player's inventory: hotbar 0-8 is menu 36-44, main 9-35 is the same number (vanilla's InventoryMenu)
            final var player = Minecraft.getInstance().player;
            final int index = slot.getContainerSlot();
            final int menuIndex = index < 9 ? index + 36 : index;
            player.inventoryMenu.getSlot(menuIndex).set(placed);
            Minecraft.getInstance().gameMode.handleCreativeModeItemAdd(placed, menuIndex);
        } else {
            final AbstractContainerMenu menu = container.getMenu();
            final int index = menu.slots.indexOf(slot);
            if (index < 0) return true;
            slot.set(placed);
            NotEnoughItems.platform().sendToServer(new CheatPackets.SetSlot(index, placed));
        }

        ApiHooks.did(codechicken.nei.api.ItemAction.Type.GIVE, Stacks.withCount(given, total - contents));

        final int left = dragged.getCount() - (total - contents);
        if (left <= 0) end();
        else dragged = Stacks.withCount(dragged, left);
        return true;
    }

    /** One of the player's inventory slots (its container is the player's Inventory, slots 0-35). */
    private static boolean playerSlot(Slot slot) {
        final var player = Minecraft.getInstance().player;
        return player != null && slot.container == player.getInventory() && slot.getContainerSlot() >= 0
                && slot.getContainerSlot() <= 35;
    }
}
