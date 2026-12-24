package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import codechicken.nei.Bookmarks;
import codechicken.nei.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

/**
 * The hotkey lines NEI adds under a tooltip's name while Alt is held, as "key - what it does". {@link ItemTooltip} puts
 * them into the tooltip it draws.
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

    /** The lines of the last tooltip drawn with Alt held, as "title|key - text|..." (read by the test driver). */
    static String lastBox = "";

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

    /** The hotkey lines of the item under the mouse as of the last frame ({@code API.getHotkeys}); none with the list switched off. */
    public static List<codechicken.nei.api.Hotkey> hotkeys() {
        if (!codechicken.nei.NEIConfig.SHOW_HOTKEYS.getAsBoolean() || !NEIClientEvents.active(ApiHooks.current())) return List.of();
        final net.minecraft.client.gui.screens.Screen screen = ApiHooks.current();
        ItemStack stack = ItemTooltip.shown();
        Where where = ItemTooltip.shownWhere();
        if (stack.isEmpty() && NEIClientEvents.overlayFor(screen) == null
                && !MouseInput.covers(screen, NEIClientEvents.lastMouseX, NEIClientEvents.lastMouseY)) {
            stack = PanelLayout.hoveredStack(screen); // a container slot, whose tooltip is the game's own until Alt is held
            where = Where.SLOT;
        }
        if (stack.isEmpty()) return List.of();
        final List<codechicken.nei.api.Hotkey> out = new ArrayList<>();
        for (Line line : itemLines(stack, where)) out.add(new codechicken.nei.api.Hotkey(line.key(), line.text()));
        return out;
    }

    /**
     * NEI's {@code GuiContainerManager.collectHotkeyTips}: one line for each action, with all of its keys, the shortest
     * keys first.
     */
    private static List<Component> tips(List<Line> lines) {
        final Map<String, String> byKey = new LinkedHashMap<>();
        for (Line line : lines) byKey.put(line.key(), line.text());
        final Map<String, List<String>> byText = new LinkedHashMap<>();
        byKey.forEach((key, text) -> byText.computeIfAbsent(text, t -> new ArrayList<>()).add(key));
        final Comparator<String> shortestFirst = Comparator.<String>comparingInt(String::length).thenComparing(Comparator.naturalOrder());
        byText.values().forEach(keys -> keys.sort(shortestFirst));
        final List<Map.Entry<String, List<String>>> sorted = new ArrayList<>(byText.entrySet());
        sorted.sort(Comparator.comparing(entry -> String.join("/", entry.getValue()), shortestFirst));

        final List<Component> out = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : sorted) {
            final MutableComponent line = Component.empty();
            for (String key : entry.getValue()) {
                if (!line.getSiblings().isEmpty()) line.append(Component.literal(" / ").withStyle(ChatFormatting.DARK_GRAY));
                line.append(Component.literal(key).withStyle(ChatFormatting.GOLD));
            }
            line.append(Component.literal(" - ").withStyle(ChatFormatting.DARK_GRAY));
            out.add(line.append(Component.literal(entry.getKey()).withStyle(ChatFormatting.GRAY)));
        }
        return out;
    }

    static List<Component> itemTips(ItemStack stack, Where where) {
        return tips(itemLines(stack, where));
    }

    private static List<Line> itemLines(ItemStack stack, Where where) {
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
        return lines;
    }

    /**
     * Help for the thin group strip beside the bookmarks. Wording and order follow NEI's {@code BookmarkPanel#handleHotkeys} and
     * the group lines of {@code ShortcutInputHandler#handleHotkeys}. Ctrl + LMB does what LMB does, as in NEI.
     */
    static List<Component> stripTips(int mx, int my, boolean inGroup, boolean crafting, boolean header) {
        final List<Line> lines = new ArrayList<>();
        if (header) { // the page label: the default group, without the drag and shortcut lines of a real group
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_scroll"), Lang.get("nei.hotkeys.change_quantity")));
            lines.add(new Line(Lang.get("nei.hotkeys.ctrl_alt_scroll"), Lang.get("nei.hotkeys.change_quantity_multiplier")));
            lines.add(new Line(Lang.get("nei.hotkeys.lmb"), Lang.get("nei.hotkeys.toggle_group_mode")));
            lines.add(new Line(Lang.get("nei.hotkeys.rmb"), Lang.get("nei.hotkeys.toggle_chain")));
            pullLines(lines);
            lines.add(new Line(Lang.get("nei.hotkeys.alt_lmb"), Lang.get("nei.hotkeys.toggle_collapse")));
            modLines(lines, mx, my);
            return tips(lines);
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
            modLines(lines, mx, my);
        }
        return tips(lines);
    }

    /** Help for the favorite (heart) button of a recipe (NEI's {@code GuiFavoriteButton#handleHotkeys}). */
    static List<Component> subsetTips() {
        final List<Line> lines = new ArrayList<>();
        lines.add(new Line(Lang.get("nei.hotkeys.double_lmb"), Lang.get("nei.hotkeys.show_only_subset")));
        if (SubsetMenu.searchByClick()) lines.add(new Line(Lang.get("nei.hotkeys.shift_lmb"), Lang.get("nei.hotkeys.search_subset")));
        lines.add(new Line(Lang.get("nei.hotkeys.lmb"), Lang.get("nei.hotkeys.show_subset")));
        lines.add(new Line(Lang.get("nei.hotkeys.rmb"), Lang.get("nei.hotkeys.hide_subset")));
        return tips(lines);
    }

    static List<Component> heartTips(boolean severalResults) {
        final List<Line> lines = new ArrayList<>();
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.BOOKMARK)), Lang.get("nei.hotkeys.save_tree")));
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.OPEN_TREE)), Lang.get("nei.hotkeys.open_tree")));
        if (severalResults) lines.add(new Line(Lang.get("nei.hotkeys.mouse_wheel"), Lang.get("nei.hotkeys.change_favorite"))); // NEI: recipe.favorite.change_result_index
        return tips(lines);
    }

    /** GTNH's {@code GuiOverlayButton#handleHotkeys}: what the clicks and keys over a recipe's "+" do. */
    static List<Component> overlayTips(ItemTooltip.Overlay overlay) {
        final List<Line> lines = new ArrayList<>();
        final boolean fills = overlay.usable() && !overlay.blocked() && overlay.missing().isEmpty();
        final String all = Lang.get("nei.hotkeys.fill_grid");
        final String once = Lang.get("nei.hotkeys.fill_grid_once");
        if (overlay.requireShift()) {
            if (overlay.usable()) lines.add(new Line(Lang.get("nei.hotkeys.lmb"), Lang.get("nei.hotkeys.overlay_recipe")));
            if (fills) {
                lines.add(new Line(shift(Lang.get("nei.hotkeys.lmb")), all));
                if (overlay.grid()) lines.add(new Line(shiftCtrl(Lang.get("nei.hotkeys.lmb")), once));
            }
        } else if (fills) {
            // a modded screen's or JEI's handler moves one set on a click and as many as it can with Shift
            lines.add(new Line(Lang.get("nei.hotkeys.lmb"), overlay.grid() ? all : once));
            lines.add(new Line(overlay.grid() ? ctrl(Lang.get("nei.hotkeys.lmb")) : shift(Lang.get("nei.hotkeys.lmb")),
                    overlay.grid() ? once : all));
        }
        lines.add(new Line(shift(NEIKeys.name(NEIKeys.BOOKMARK)), Lang.get("nei.hotkeys.save_with_recipe")));
        lines.add(new Line(shiftCtrl(NEIKeys.name(NEIKeys.BOOKMARK)), Lang.get("nei.hotkeys.save_with_recipe_count")));
        if (!NEIKeys.CHAT_LINK.isUnbound()) {
            lines.add(new Line(shiftCtrl(NEIKeys.name(NEIKeys.CHAT_LINK)), Lang.get("nei.hotkeys.send_recipe")));
        }
        return tips(lines);
    }

    /** What other mods do with the group under the mouse ({@code API.addGroupHotkeys}). */
    private static void modLines(List<Line> lines, int mx, int my) {
        for (codechicken.nei.api.Hotkey key : ApiHooks.groupHotkeys(mx, my)) lines.add(new Line(key.keys(), key.text()));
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
}
