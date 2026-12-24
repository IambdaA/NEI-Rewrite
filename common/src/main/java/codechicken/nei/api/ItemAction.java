package codechicken.nei.api;

import net.minecraft.world.item.ItemStack;

/**
 * Something the player did with an item in NEI ({@link API#onItemAction}).
 *
 * @param stack a copy of the item, with the count NEI used; empty when NEI no longer lists the item
 */
public record ItemAction(Type type, ItemStack stack) {

    public enum Type {
        /**
         * NEI gave the item: a click on a listed item in cheat mode, or the missing items of a crafting chain. On a
         * server NEI only sends the give command, which the server may refuse.
         */
        GIVE,
        /** A middle click copied the item from one of NEI's panels onto the cursor, for a ghost or filter slot. */
        COPY,
        /** The player marked a recipe of the item (the heart) or the item itself (Shift + F) as a favorite. */
        FAVORITE,
        /** The player took that mark away. */
        UNFAVORITE
    }
}
