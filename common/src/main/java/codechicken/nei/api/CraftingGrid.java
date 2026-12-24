package codechicken.nei.api;

/**
 * Where the crafting grid of a mod's menu is ({@link API#addCraftingGrid}). The numbers are indexes into
 * {@code menu.slots}.
 *
 * @param result the slot the crafted item appears in
 * @param first  the grid's top left cell; the other cells follow it row by row
 */
public record CraftingGrid(int result, int first, int width, int height) {}
