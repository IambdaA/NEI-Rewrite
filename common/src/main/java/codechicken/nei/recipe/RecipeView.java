package codechicken.nei.recipe;

import java.util.List;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/**
 * A recipe reduced to what the lookup screen draws: a title, a list of slots on a grid of 18px cells, and an info
 * line. Built once from the synced recipe data so the screen never touches recipe classes.
 *
 * @param title   usually the name of the crafting station, e.g. "Crafting Table"
 * @param station the station's icon, may be empty
 * @param slots   input and output slots; a slot with several options cycles through them (tags, fuels)
 * @param info    extra text such as smelting time and experience, may be empty
 * @param crafting whether this is a crafting-table recipe that can be transferred into a crafting grid
 * @param drawn   how it draws itself, or null for NEI's own grid drawing
 * @param stations every block that can make this recipe (shown in the station column; the "uses" of such a block lists them)
 * @param unseen  items the page is found by but does not show ({@link SlotView#unseen}); they are no ingredients
 */
public record RecipeView(String title, ItemStack station, List<SlotView> slots, String info, Crafting crafting,
        Drawn drawn, List<ItemStack> stations, List<SlotView> unseen) {

    public RecipeView(String title, ItemStack station, List<SlotView> slots, String info, Crafting crafting, Drawn drawn,
            List<ItemStack> stations) {
        this(title, station, slots, info, crafting, drawn, stations, List.of());
    }

    public RecipeView(String title, ItemStack station, List<SlotView> slots, String info, Crafting crafting) {
        this(title, station, slots, info, crafting, null, List.of());
    }

    /**
     * The tab title as drawn: NEI's own English titles are kept as stored (catalysts and tabs match on that text) and
     * translated here; any other title (a mod's, a station's name) is shown as it is.
     */
    public static String displayTitle(String title) {
        return switch (title) {
            case "Shaped Crafting" -> codechicken.nei.Lang.get("nei.recipe.title_shaped");
            case "Shapeless Crafting" -> codechicken.nei.Lang.get("nei.recipe.title_shapeless");
            case "Stonecutting" -> codechicken.nei.Lang.get("nei.recipe.title_stonecutting");
            case "Smithing" -> codechicken.nei.Lang.get("nei.recipe.title_smithing");
            case "Recipe" -> codechicken.nei.Lang.get("nei.recipe.title_default");
            // NEI calls the furnace's page Smelting. Our title is the station's name in the player's language.
            default -> title.equals(net.minecraft.network.chat.Component.translatable("block.minecraft.furnace").getString())
                    ? codechicken.nei.Lang.get("nei.recipe.title_smelting") : title;
        };
    }

    /**
     * A recipe that draws itself (a modded machine's JEI layout: frame, arrow, fluids, energy text). The window gives it
     * the room it asks for and calls these every frame; {@code slots} still describe its items for lookups and bookmarks.
     * Plain interface so nothing here loads JEI classes.
     */
    public interface Drawn {

        /** A key or mouse button with the modifier bits, and from 26.1 on the game's own event ({@code InputWithModifiers}). */
        record Input(com.mojang.blaze3d.platform.InputConstants.Key key, int modifiers, Object event) {}

        /** The tooltip lines of the slot under the mouse (fluids etc.), empty if none. */
        List<net.minecraft.network.chat.Component> tooltip(int mx, int my);

        /** Size including its border. */
        int width();

        int height();

        /** Draws the recipe with its top-left corner at (x, y). */
        void draw(GuiGraphicsExtractor g, int x, int y, int mx, int my);

        /**
         * What the page was opened for, told before it is drawn: the recipes ({@code uses} false) or uses of this stack,
         * empty for no lookup. A JEI category lays its recipe out for it.
         */
        default void focus(ItemStack stack, boolean uses) {}

        /** The item stack under the mouse as of the last draw, or empty. */
        ItemStack itemAt(int mx, int my);

        /** Tooltips of what the mouse is over (fluids, bars); items are left to NEI's own tooltip. */
        void overlays(GuiGraphicsExtractor g, int mx, int my);

        boolean contains(int mx, int my);

        /** How far the drawn border sticks out of the recipe's own area on each side (JEI's: 4 or 0). */
        default int border() {
            return 0;
        }

        /** The mouse wheel over the recipe (a scrolling list in it, such as a tag's items). True if the recipe used it. */
        default boolean scrolled(double mx, double my, double scrollY) {
            return false;
        }

        /**
         * A mouse button or key pressed over the recipe, for the input handlers its category added. True if one used it.
         * As in JEI, a mouse press asks with {@code simulate} first, and the handler acts when the button is let go.
         */
        default boolean input(double mx, double my, Input input, boolean simulate) {
            return false;
        }

        /** The mouse moved with the button down whose press {@link #input} took. */
        default void dragged(double mx, double my, Input input, double dx, double dy) {}

        /** A slot's tooltip; with {@code only} the category cleared it first, so nothing else goes in. */
        record SlotLines(List<net.minecraft.network.chat.Component> lines, boolean only) {}

        /** The tooltip of the item slot under the mouse with the lines the recipe's category adds to it; {@code lines} as they are when there are none. */
        default SlotLines slotTooltip(int mx, int my, List<net.minecraft.network.chat.Component> lines) {
            return new SlotLines(lines, false);
        }

        /** Whether {@link #drawIcon} has a picture: JEI's icon of the recipe's category. */
        default boolean hasIcon() {
            return false;
        }

        /** Draws the category's icon in a 16 x 16 box at (x, y), as JEI's tab does; false when there is none. */
        default boolean drawIcon(GuiGraphicsExtractor g, int x, int y) {
            return false;
        }

        /** Marks the slot that holds this result (the favorite button's chosen result); nothing by default. Call after {@link #draw}. */
        default void highlightResult(GuiGraphicsExtractor g, ItemStack result, int color) {}

        /**
         * What each of these input slots shows right now, matched to the layout's slots by their stacks: one stack per
         * entry, empty where no slot matched. Null when the layout cannot say.
         */
        default List<ItemStack> shown(List<List<ItemStack>> inputs) {
            return null;
        }

        /** What an input slot shows, and where its 16 x 16 item is on the screen (the bottom right of a larger slot). */
        record Placed(ItemStack stack, int x, int y) {}

        /** Where each of these input slots was last drawn, matched as in {@link #shown}: null where no slot matched. */
        default List<Placed> placed(List<List<ItemStack>> inputs) {
            return List.of();
        }

        /**
         * A copy with its own layout that shows {@code chosen} in the slots holding {@code inputs} (one entry each) and the
         * first stack in every other slot, and never cycles. Null when the layout cannot be copied.
         */
        default Drawn pinned(List<List<ItemStack>> inputs, List<ItemStack> chosen) {
            return null;
        }

        /**
         * True when this recipe has a height of its own that can differ from the other recipes of its type
         * ({@code API RecipeHeight}): the recipe window then gives each recipe its own cell height.
         */
        default boolean ownHeight() {
            return false;
        }

        /** Moves the layout so (x, y) is its top-left corner without drawing it: {@link #itemAt} then answers for there. */
        default void place(int x, int y) {}

        /** The recipe object this draws (JEI's), or null: filling a machine reads the recipe's id from it. */
        default Object recipeObject() {
            return null;
        }

        /** Whether a "+" can place this recipe into the open screen's menu: none, possible, or known to be impossible right now. */
        enum Transfer {
            NONE, OK, BLOCKED
        }

        /** JEI's recipe transfer: whether the open menu has a handler for this recipe (checked at most a few times a second). */
        default Transfer transferState(net.minecraft.world.inventory.AbstractContainerMenu menu) {
            return Transfer.NONE;
        }

        /** Places the recipe's ingredients into the open menu ({@code max}: as many sets as possible). Null on success, else why not. */
        default String transfer(net.minecraft.world.inventory.AbstractContainerMenu menu, net.minecraft.world.entity.player.Player player,
                boolean max) {
            return codechicken.nei.Lang.get("nei.transfer.cannot_place");
        }
    }

    /** Shaped recipes keep their slot positions; shapeless ones fill the grid in order. */
    public enum Crafting {
        NONE, SHAPED, SHAPELESS
    }

    /**
     * @param gx        column on the recipe grid
     * @param gy        row on the recipe grid
     * @param options   every stack this slot can show (never empty)
     * @param output    true for result slots
     * @param indexed   false for slots that should not make the recipe show up in "uses" (fuel slots list hundreds of items)
     * @param chance    for a result: how likely it drops, 1 for always, below 1 for a chance ({@link #UNKNOWN_CHANCE} when it
     *                  drops only sometimes and the recipe's mod does not say how often). Always 1 for an input.
     * @param consumed  for an input: false when a craft does not use it up (a programmed circuit, a mold, a lens)
     * @param remainder for an input: what a craft leaves behind in its place (a bucket), or empty
     */
    public record SlotView(int gx, int gy, List<ItemStack> options, boolean output, boolean indexed, float chance, boolean consumed,
            ItemStack remainder) {

        /** A result that drops only sometimes, with no chance known. */
        public static final float UNKNOWN_CHANCE = Float.NaN;

        public SlotView(int gx, int gy, List<ItemStack> options, boolean output, boolean indexed) {
            this(gx, gy, options, output, indexed, 1f, true, ItemStack.EMPTY);
        }

        /** Items a JEI page belongs to without showing them (its invisible ingredients): R and U find the page by them. */
        public static SlotView unseen(List<ItemStack> options, boolean output) {
            return new SlotView(0, 0, options, output, true);
        }

        /** @param chanced true for a result that drops only with a chance below 100% (its chance unknown) */
        public SlotView(int gx, int gy, List<ItemStack> options, boolean output, boolean indexed, boolean chanced) {
            this(gx, gy, options, output, indexed, chanced ? UNKNOWN_CHANCE : 1f, true, ItemStack.EMPTY);
        }

        /** True for a result that drops only with a chance below 100% (never counted by the crafting chain). */
        public boolean chanced() {
            return !(chance >= 1f);
        }

        /** Whether the chance is a number (not {@link #UNKNOWN_CHANCE}). */
        public boolean chanceKnown() {
            return !Float.isNaN(chance);
        }

        /** The same slot with other facts. */
        public SlotView withFacts(float chance, boolean consumed, ItemStack remainder) {
            return new SlotView(gx, gy, options, output, indexed, chance, consumed, remainder == null ? ItemStack.EMPTY : remainder);
        }
    }
}
