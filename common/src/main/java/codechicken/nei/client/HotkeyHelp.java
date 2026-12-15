package codechicken.nei.client;

import java.util.ArrayList;
import java.util.List;

import codechicken.nei.Bookmarks;
import codechicken.nei.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The "hold Alt over an item to see its hotkeys" box. While Alt is held it replaces the item's normal tooltip, with
 * the item's name on the first line, so the two never fight over the same screen space.
 */
final class HotkeyHelp {

    /** Where the hovered item is, which decides which hotkeys apply. */
    enum Where {
        LIST, BOOKMARK, RECIPE, SLOT,
        /** An icon row of the Item Subsets menu. */
        SUBSET,
        /** A box of the crafting tree window; {@code TREE_ROOT} is a root, whose recipe can be scaled. */
        TREE, TREE_ROOT
    }

    private static boolean altDown;
    private static boolean shiftDown;
    private static boolean ctrlDown;

    private HotkeyHelp() {}

    static boolean isAltDown() {
        return altDown;
    }

    /** Alt held and the hotkey list switched on (NEI's inventory.showHotkeys): the help box shows instead of the tooltip. */
    static boolean helpDown() {
        return altDown && codechicken.nei.NEIConfig.SHOW_HOTKEYS.getAsBoolean();
    }

    static boolean isShiftDown() {
        return shiftDown;
    }

    static boolean isCtrlDown() {
        return ctrlDown;
    }

    /** Forget modifier state, e.g. when a screen opens (a release may have happened while no screen was listening). */
    static void reset() {
        altDown = false;
        shiftDown = false;
        ctrlDown = false;
    }

    /** Called for every key press and release on a container screen so modifier state stays current. */
    static void track(int glfwKey, boolean pressed) {
        if (glfwKey == GLFW.GLFW_KEY_LEFT_ALT || glfwKey == GLFW.GLFW_KEY_RIGHT_ALT) altDown = pressed; // left / right alt
        if (glfwKey == GLFW.GLFW_KEY_LEFT_SHIFT || glfwKey == GLFW.GLFW_KEY_RIGHT_SHIFT) shiftDown = pressed; // left / right shift
        if (glfwKey == GLFW.GLFW_KEY_LEFT_CONTROL || glfwKey == GLFW.GLFW_KEY_RIGHT_CONTROL) ctrlDown = pressed; // left / right control
    }

    private static String shift(String key) {
        return Lang.get("nei.hotkeys.with_shift", key);
    }

    private static String ctrl(String key) {
        return Lang.get("nei.hotkeys.with_ctrl", key);
    }

    private static String ctrlShift(String key) {
        return Lang.get("nei.hotkeys.with_ctrl_shift", key);
    }

    private static String shiftCtrl(String key) {
        return Lang.get("nei.hotkeys.with_shift_ctrl", key);
    }

    static String favoriteKeyName() {
        return shift(NEIKeys.name(NEIKeys.FAVORITE_ITEM));
    }

    /** Set by the recipe window each frame: the item under the mouse is a result of its recipe. */
    static boolean recipeResult;

    private record Line(String key, String text) {}

    /** The last box drawn, as "title|key: text|..." (read by the test driver). */
    static String lastBox = "";

    /**
     * Draws the help box if Alt is held. Returns true if it did, in which case the caller skips its own tooltip.
     */
    /** Set by the bookmark panel for the slot it asks help for: 0 item, 1 recipe result, 2 ingredient. */
    static int slotType;
    /** True if the hovered result is the only result of its recipe. */
    static boolean slotOnlyResult;
    /** The recipe the hovered bookmark remembers, or null (the fill lines use it before the item's favorite). */
    static String slotRecipeId;
    /** True if Alt + click does something on the hovered bookmark: expands its collapsed group or folds its recipe. */
    static boolean slotAltToggle;
    /** Set by the item list for a hovered collapsible group: how many items it has (0 = not a group). */
    static int listGroupSize;
    static boolean listGroupExpanded;

    static boolean draw(GuiGraphics g, int mx, int my, int sw, int sh, ItemStack stack, Where where) {
        if (!altDown || stack.isEmpty()) return false;

        final boolean bookmarked = Bookmarks.contains(codechicken.nei.item.FluidDisplay.idOf(stack));

        // Wording and order follow NEI's ShortcutInputHandler#handleHotkeys and its lang file. Only actions this port
        // has are listed.
        final List<Line> lines = new ArrayList<>();
        if (where == Where.SUBSET) {
            // NEI's SubsetWidget#handleHotkeys for a hovered item
            if (codechicken.nei.NEIConfig.CHEAT_ENABLED.getAsBoolean()) lines.add(new Line(Lang.get("nei.hotkeys.ctrl_lmb"), Lang.get("nei.hotkeys.give_item")));
            if (SubsetMenu.searchByClick()) lines.add(new Line(Lang.get("nei.hotkeys.shift_lmb"), Lang.get("nei.hotkeys.search_item")));
            lines.add(new Line(Lang.get("nei.hotkeys.lmb"), Lang.get("nei.hotkeys.show_item")));
            lines.add(new Line(Lang.get("nei.hotkeys.rmb"), Lang.get("nei.hotkeys.hide_item")));
        }
        if (where == Where.LIST && listGroupSize > 1) {
            lines.add(new Line(Lang.get("nei.hotkeys.alt_lmb"), Lang.get(listGroupExpanded ? "nei.hotkeys.collapse_group" : "nei.hotkeys.expand_group", listGroupSize)));
        }
        if (where == Where.BOOKMARK) {
            // As in NEI: plain items only say "Remove Item"; recipe slots offer "Remove Recipe" with Shift
            final String key = NEIKeys.name(NEIKeys.BOOKMARK);
            if (slotType == 0) {
                lines.add(new Line(key, Lang.get("nei.hotkeys.remove_item")));
            } else if (slotType == 2 || !slotOnlyResult) {
                lines.add(new Line(key, Lang.get("nei.hotkeys.remove_item")));
                lines.add(new Line(shift(key), Lang.get("nei.hotkeys.remove_recipe")));
            } else {
                lines.add(new Line(key, Lang.get("nei.hotkeys.remove_recipe")));
            }
        } else if (where == Where.TREE || where == Where.TREE_ROOT) {
            // the tree window (NEI's GuiCraftingTree#handleHotkeys, then the shortcut handler's item lines)
            if (where == Where.TREE_ROOT) {
                lines.add(new Line(Lang.get("nei.hotkeys.ctrl_scroll"), Lang.get("nei.hotkeys.change_quantity")));
                lines.add(new Line(Lang.get("nei.hotkeys.ctrl_alt_scroll"), Lang.get("nei.hotkeys.change_quantity_multiplier")));
            }
            final String key = NEIKeys.name(NEIKeys.BOOKMARK);
            lines.add(new Line(key, Lang.get("nei.hotkeys.add_bookmark")));
            lines.add(new Line(ctrl(key), Lang.get("nei.hotkeys.add_bookmark_count")));
        } else {
            // NEI always offers "Add Bookmark" outside the bookmark panel, then the count / recipe variants
            final String key = NEIKeys.name(NEIKeys.BOOKMARK);
            lines.add(new Line(key, Lang.get("nei.hotkeys.add_bookmark")));
            lines.add(new Line(ctrl(key), Lang.get("nei.hotkeys.add_bookmark_count")));
            if (where == Where.LIST && hasFavoriteTree(stack)) {
                lines.add(new Line(shift(NEIKeys.name(NEIKeys.FAVORITE)), Lang.get("nei.hotkeys.save_tree")));
            }
            if (where == Where.LIST) chatLine(lines, Lang.get("nei.hotkeys.chat_item"));
            if (where == Where.RECIPE) {
                lines.add(new Line(ctrlShift(key), Lang.get("nei.hotkeys.add_bookmark_recipe_count")));
                lines.add(new Line(shift(key), Lang.get("nei.hotkeys.add_bookmark_recipe")));
                fillLines(lines, stack, null);
                craftLines(lines);
                chatLine(lines, Lang.get("nei.hotkeys.chat_item"));
                lines.add(new Line(ctrlShift(NEIKeys.name(NEIKeys.CHAT_LINK)), Lang.get("nei.hotkeys.chat_recipe")));
                if (recipeResult) lines.add(new Line(shift(NEIKeys.name(NEIKeys.FAVORITE_ITEM)), Lang.get("nei.hotkeys.favorite_recipe_result")));
            }
        }
        if (where == Where.BOOKMARK) {
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_scroll"), Lang.get("nei.hotkeys.change_quantity")));
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_alt_scroll"), Lang.get("nei.hotkeys.change_quantity_multiplier")));
            chatLine(lines, Lang.get(slotType == 0 ? "nei.hotkeys.chat_item" : "nei.hotkeys.chat_recipe"));
            pullLines(lines);
            if (slotType != 2) fillLines(lines, stack, slotRecipeId);
            if (slotType != 2 && slotType != 0) craftLines(lines);
            lines.add(new Line(Lang.get("nei.hotkeys.shift_lmb_drag"), Lang.get("nei.hotkeys.move_position")));
            if (slotAltToggle) lines.add(new Line(Lang.get("nei.hotkeys.alt_lmb"), Lang.get("nei.hotkeys.toggle_collapse")));
        }
        lines.add(new Line(NEIKeys.name(NEIKeys.RECIPE), Lang.get("nei.hotkeys.recipe_make")));
        lines.add(new Line(NEIKeys.name(NEIKeys.USAGE), Lang.get("nei.hotkeys.recipe_use")));
        if (TerminalSearchSync.isTerminal(net.minecraft.client.Minecraft.getInstance().screen)) {
            lines.add(new Line(NEIKeys.name(NEIKeys.TERMINAL_NAME), Lang.get("nei.hotkeys.terminal_search")));
        }
        // As in NEI: the three copy lines follow the recipe / uses lines everywhere (oredict is "tags" here)
        lines.add(new Line(ctrl(NEIKeys.name(NEIKeys.COPY_NAME)), Lang.get("nei.hotkeys.copy_name")));
        lines.add(new Line(ctrl(NEIKeys.name(NEIKeys.COPY_TAGS)), Lang.get("nei.hotkeys.copy_tags")));
        lines.add(new Line(ctrl(NEIKeys.name(NEIKeys.COPY_ID)), Lang.get("nei.hotkeys.copy_id")));
        if (where == Where.LIST || where == Where.SLOT) fillLines(lines, stack, null);
        if (where != Where.SLOT && where != Where.SUBSET) {
            // As in NEI: while cheating a plain click gives the item, so recipes / uses move to Shift + click
            final boolean cheating = where != Where.RECIPE && where != Where.TREE && where != Where.TREE_ROOT
                    && codechicken.nei.NEIConfig.CHEAT_ENABLED.getAsBoolean();
            lines.add(new Line(Lang.get(cheating ? "nei.hotkeys.shift_lmb" : "nei.hotkeys.lmb"), Lang.get("nei.hotkeys.recipe_make")));
            lines.add(new Line(Lang.get(cheating ? "nei.hotkeys.shift_rmb" : "nei.hotkeys.rmb"), Lang.get("nei.hotkeys.recipe_use")));
        }

        box(g, mx, my, sw, sh, stack.getHoverName().getString(), lines, ItemTooltip.extraLines(stack));
        return true;
    }

    /**
     * Help for the thin group strip beside the bookmarks. Wording and order follow NEI's {@code BookmarkPanel#handleHotkeys} and
     * the group lines of {@code ShortcutInputHandler#handleHotkeys}. Ctrl + LMB does what LMB does, as in NEI.
     */
    static void drawStrip(GuiGraphics g, int mx, int my, int sw, int sh, boolean inGroup, boolean crafting, boolean header) {
        final List<Line> lines = new ArrayList<>();
        if (header) { // the page label: the default group, without the drag and shortcut lines of a real group
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_scroll"), Lang.get("nei.hotkeys.change_quantity")));
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_alt_scroll"), Lang.get("nei.hotkeys.change_quantity_multiplier")));
            lines.add(new Line(Lang.get("nei.hotkeys.lmb"), Lang.get("nei.hotkeys.toggle_group_mode")));
            lines.add(new Line(Lang.get("nei.hotkeys.rmb"), Lang.get("nei.hotkeys.toggle_chain")));
            pullLines(lines);
            lines.add(new Line(Lang.get("nei.hotkeys.alt_lmb"), Lang.get("nei.hotkeys.toggle_collapse")));
            box(g, mx, my, sw, sh, Lang.get("nei.hotkeys.title_group"), lines, List.of());
            return;
        }
        lines.add(new Line(Lang.get("nei.hotkeys.lmb_drag"), Lang.get("nei.hotkeys.create_group")));
        if (inGroup) {
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_scroll"), Lang.get("nei.hotkeys.change_quantity")));
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_alt_scroll"), Lang.get("nei.hotkeys.change_quantity_multiplier")));
            lines.add(new Line(Lang.get("nei.hotkeys.rmb_drag"), Lang.get("nei.hotkeys.remove_group_drag")));
            lines.add(new Line(Lang.get("nei.hotkeys.lmb"), Lang.get("nei.hotkeys.toggle_group_mode")));
            lines.add(new Line(Lang.get("nei.hotkeys.rmb"), Lang.get("nei.hotkeys.toggle_chain")));
            lines.add(new Line(shift(NEIKeys.name(NEIKeys.REMOVE_GROUP)), Lang.get("nei.hotkeys.remove_group")));
            chatLine(lines, Lang.get("nei.hotkeys.chat_group"));
            pullLines(lines);
            if (crafting) craftLines(lines);
            // not in NEI: Cheat Mode gives what the chain still lacks of its ingredients
            if (crafting && codechicken.nei.NEIConfig.CHEAT_ENABLED.getAsBoolean() && !NEIKeys.GIVE_MISSING.isUnbound()) {
                lines.add(new Line(NEIKeys.name(NEIKeys.GIVE_MISSING), Lang.get("nei.hotkeys.give_missing")));
            }
            lines.add(new Line(Lang.get("nei.hotkeys.shift_lmb_drag"), Lang.get("nei.hotkeys.move_position")));
            lines.add(new Line(Lang.get("nei.hotkeys.alt_lmb"), Lang.get("nei.hotkeys.toggle_collapse")));
            if (crafting) lines.add(new Line(NEIKeys.name(NEIKeys.OPEN_TREE), Lang.get("nei.hotkeys.open_tree")));
        }
        box(g, mx, my, sw, sh, Lang.get("nei.hotkeys.title_group"), lines, List.of());
    }

    /** Help for the favorite (heart) button of a recipe (NEI's {@code GuiFavoriteButton#handleHotkeys}). */
    static void drawSubset(GuiGraphics g, int mx, int my, int sw, int sh, String name) {
        final List<Line> lines = new ArrayList<>();
        lines.add(new Line(Lang.get("nei.hotkeys.double_lmb"), Lang.get("nei.hotkeys.show_only_subset")));
        if (SubsetMenu.searchByClick()) lines.add(new Line(Lang.get("nei.hotkeys.shift_lmb"), Lang.get("nei.hotkeys.search_subset")));
        lines.add(new Line(Lang.get("nei.hotkeys.lmb"), Lang.get("nei.hotkeys.show_subset")));
        lines.add(new Line(Lang.get("nei.hotkeys.rmb"), Lang.get("nei.hotkeys.hide_subset")));
        box(g, mx, my, sw, sh, name, lines, List.of());
    }

    static void drawHeart(GuiGraphics g, int mx, int my, int sw, int sh, boolean severalResults) {
        final List<Line> lines = new ArrayList<>();
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.BOOKMARK)), Lang.get("nei.hotkeys.save_tree")));
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.OPEN_TREE)), Lang.get("nei.hotkeys.open_tree")));
        if (severalResults) lines.add(new Line(Lang.get("nei.hotkeys.mouse_wheel"), Lang.get("nei.hotkeys.change_favorite"))); // NEI: recipe.favorite.change_result_index
        box(g, mx, my, sw, sh, Lang.get("nei.hotkeys.title_favorite"), lines, List.of());
    }

    private static void chatLine(List<Line> lines, String text) {
        lines.add(new Line(ctrl(NEIKeys.name(NEIKeys.CHAT_LINK)), text));
    }

    /** NEI lists the pull keys only while the open screen is a container it can pull from. */
    private static void pullLines(List<Line> lines) {
        if (!ContainerPull.available(Minecraft.getInstance().screen)) return;
        lines.add(new Line(NEIKeys.name(NEIKeys.PULL_ITEMS), Lang.get("nei.hotkeys.pull_all")));
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.PULL_ITEMS)), Lang.get("nei.hotkeys.pull_missing")));
    }

    /**
     * NEI's {@code gui.overlay} lines: Shift + key fills the open crafting grid with the recipe the bookmark remembers, else the
     * item's favorite recipe; listed when that recipe fits the grid.
     */
    private static void fillLines(List<Line> lines, ItemStack stack, String recipeKey) {
        if (NEIKeys.OVERLAY.isUnbound()
                || !(Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen)) {
            return;
        }
        final String id = codechicken.nei.item.FluidDisplay.idOf(stack);
        final String key = recipeKey != null ? recipeKey : RecipeBookmarks.favoriteKeyFor(id);
        final codechicken.nei.recipe.RecipeView view = key == null ? null : RecipeBookmarks.resolveCached(id, key);
        if (view == null || !RecipeTransfer.canTransfer(screen, view)) return;
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.OVERLAY)), Lang.get("nei.hotkeys.fill_grid")));
        lines.add(new Line(shiftCtrl(NEIKeys.name(NEIKeys.OVERLAY)), Lang.get("nei.hotkeys.fill_grid_quantity")));
    }

    /** The item has a favorite recipe whose tree Shift + the favorite key saves (NEI: recipe.favorite.bookmark_recipe). */
    private static boolean hasFavoriteTree(ItemStack stack) {
        final String key = RecipeBookmarks.favoriteKeyFor(codechicken.nei.item.FluidDisplay.idOf(stack));
        return key != null && !key.startsWith(RecipeBookmarks.FAV_ITEM);
    }

    /** NEI lists the craft keys for recipes while autocrafting is on. */
    private static void craftLines(List<Line> lines) {
        if (!AutoCraft.enabled()) return;
        lines.add(new Line(shiftCtrl(NEIKeys.name(NEIKeys.CRAFT_ITEMS)), Lang.get("nei.hotkeys.craft_missing")));
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.CRAFT_ITEMS)), Lang.get("nei.hotkeys.craft_items")));
    }

    /**
     * One box like NEI's tooltip with the hotkeys on: the name, the hotkey lines, then {@code extra}, the item's own
     * further lines (enchantments, lore ...).
     */
    private static void box(GuiGraphics g, int mx, int my, int sw, int sh, String name, List<Line> lines,
            List<Component> extra) {
        final Font font = Minecraft.getInstance().font;
        int width = font.width(name);
        for (Line l : lines) width = Math.max(width, font.width(l.key()) + 8 + font.width(l.text()));
        for (Component c : extra) width = Math.max(width, font.width(c));
        final int height = 12 + (lines.size() + extra.size()) * 10;

        int x = mx + 12;
        int y = my - 12;
        if (x + width + 8 > sw) x = Math.max(4, mx - width - 16);
        if (y + height + 8 > sh) y = Math.max(4, sh - height - 8);

        Gfx.fill(g, x - 3, y - 3, x + width + 3, y + height + 3, 0xF0100010);
        Gfx.fill(g, x - 3, y - 3, x + width + 3, y - 2, 0xFF5000FF);
        Gfx.fill(g, x - 3, y + height + 2, x + width + 3, y + height + 3, 0xFF28007F);
        Gfx.fill(g, x - 3, y - 2, x - 2, y + height + 2, 0xFF3C00BF);
        Gfx.fill(g, x + width + 2, y - 2, x + width + 3, y + height + 2, 0xFF3C00BF);

        final StringBuilder drawn = new StringBuilder(name);
        for (Line l : lines) drawn.append('|').append(l.key()).append(": ").append(l.text());
        lastBox = drawn.toString();
        Gfx.text(g, font, Component.literal(name), x, y, 0xFFFFFFFF, true);
        int ty = y + 12;
        for (Line l : lines) {
            Gfx.text(g, font, Component.literal(l.key()), x, ty, 0xFFFFFF55, false);
            Gfx.text(g, font, Component.literal(l.text()), x + font.width(l.key()) + 8, ty, 0xFFAAAAAA, false);
            ty += 10;
        }
        for (Component c : extra) {
            Gfx.text(g, font, c, x, ty, 0xFFFFFFFF, true);
            ty += 10;
        }
    }
}
