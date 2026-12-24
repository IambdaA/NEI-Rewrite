package codechicken.nei;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;


/**
 * Client config, shown by the wrench button as NeoForge's settings screen with one sub screen per NEI options group.
 * Colours are written as {@code #AARRGGBB}. Generated layout: keep names in step with {@code lang/en_us.json}.
 */
public final class NEIConfig {

    private static final Cfg.Builder BUILDER = new Cfg.Builder();
    private static final Pattern COLOR = Pattern.compile("#[0-9A-Fa-f]{8}");

    public enum Kind {
        BOOL, INT, COLOR,
        /** NEI's cheat mode button: Recipe / Utility / Cheat Mode ({@link NEIConfig#cheatMode()}); its value is {@link NEIConfig#CHEAT_ENABLED}. */
        MODE,
        /** NEI's OptionStringSet: a row of icon buttons that switch the entries of a comma separated string on and off ({@link #SET_ITEMS}). */
        SET,
        /** A whole number 0 .. n - 1 shown as a button that cycles through named choices ({@link #CHOICES}). */
        CHOICE,
        /** A text field for a string ({@link Cfg.StringValue}): NEI's OptionTextField. */
        TEXT,
        /** A button that does something when clicked ({@link #ACTIONS}); it says {@link #STUB_TEXT} (NEI's Dump buttons). */
        ACTION,
        /** An NEI option NEI Rewrite has no feature for: a greyed out button that says {@link #STUB_TEXT} and does nothing. */
        STUB,
        /** The same as a greyed out text field (a number when the option's max is above 0). */
        STUB_FIELD
    }

    /** The language key of what the greyed out button or field of a {@link Kind#STUB} / {@link Kind#STUB_FIELD} option says (NEI's default). */
    public static final Map<Option, String> STUB_TEXT = new java.util.concurrent.ConcurrentHashMap<>();

    /** What the button of a {@link Kind#ACTION} row does. */
    public static final Map<Option, Runnable> ACTIONS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Rows that only show when this mod is installed. */
    public static final Map<Option, String> NEEDS_MOD = new java.util.HashMap<>();

    /** An {@link Kind#ACTION} row's mode button (NEI's DataDumper mode: CSV / NBT / Json ...): its value and the names. */
    public static final Map<Option, Cfg.IntValue> ACTION_MODES = new java.util.HashMap<>();
    public static final Map<Option, String[]> ACTION_MODE_NAMES = new java.util.HashMap<>();
    /** An {@link Kind#ACTION} row's second button, left of the Dump button (NEI's Combined next to Separate), and its text. */
    public static final Map<Option, Runnable> ACTIONS_LEFT = new java.util.HashMap<>();
    public static final Map<Option, String> ACTION_LEFT_TEXT = new java.util.HashMap<>();
    /** An {@link Kind#ACTION} row with the icon size button (the Item Panel's PNG mode), left of its mode button. */
    public static final Map<Option, Cfg.IntValue> ACTION_RES = new java.util.HashMap<>();

    /** The language keys of the names of the choices of a {@link Kind#CHOICE} option, by its value. */
    public static final Map<Cfg.ConfigValue<?>, String[]> CHOICES = new java.util.HashMap<>();

    /** What happens after the settings screen changed an option (NEI's {@code OptionToggleButton#onClick} overrides). */
    public static final Map<Cfg.ConfigValue<?>, Runnable> AFTER_CHANGE = new java.util.HashMap<>();

    /** Options the settings screen greys out while the condition holds (NEI's {@code Option#isEnabled}). */
    public static final Map<Cfg.ConfigValue<?>, java.util.function.BooleanSupplier> DISABLED_WHEN = new java.util.HashMap<>();

    /** The entries of a {@link Kind#SET} option as {@code {key, language key of the tooltip name}}, in button order. */
    public static final Map<Cfg.ConfigValue<?>, String[][]> SET_ITEMS = new java.util.HashMap<>();

    /** The language keys of NEI's three modes (inventory.cheatmode 0, 1, 2). */
    public static final String[] MODE_NAMES = { "nei.options.mode_recipe", "nei.options.mode_utility", "nei.options.mode_cheat" };

    /** The language keys of the button texts of a {@link Kind#BOOL} option as {@code {on, off}}; without an entry the button says Yes / No. */
    public static final Map<Cfg.ConfigValue<?>, String[]> BOOL_TEXT = new java.util.HashMap<>();

    /**
     * One option as the settings screen shows it. {@code section} is the page it is on, as a dotted path in NEI's own tree
     * ({@code inventory.bookmarks}); a record without a value only makes the page appear in its parent's list. An empty
     * {@code labelKey} gives a button over the whole row (NEI's options without a prefix).
     */
    public record Option(String section, String labelKey, String tipKey, Cfg.ConfigValue<?> value, Kind kind, int min,
            int max) {

        /** The label, translated when it is drawn; empty for an option without a label. */
        public String labelText() {
            return labelKey.isEmpty() ? "" : Lang.get(labelKey);
        }

        /** The tooltip text, translated when it is drawn. */
        public String tipText() {
            return tipKey.isEmpty() ? "" : Lang.get(tipKey);
        }
    }

    /** Section id to the language key of its name, in screen order ({@link #sectionName}). */
    public static final Map<String, String> SECTIONS = new LinkedHashMap<>();
    public static final List<Option> OPTIONS = new java.util.concurrent.CopyOnWriteArrayList<>(); // mods add dumps while they load

    /** The translated name of a section, or {@code fallback} when it has none. */
    public static String sectionName(String id, String fallback) {
        final String key = SECTIONS.get(id);
        return key == null ? fallback : Lang.get(key);
    }

    public static final Cfg.BooleanValue PANEL_ENABLED = BUILDER
            .comment("Show the item panel, bookmarks and the other NEI panels next to container screens.")
            .define("panelEnabled", true);

    public static final Cfg.BooleanValue CHEAT_ENABLED = BUILDER
            .comment("A plain click on a list item gives it and Shift + click opens recipes (as NEI in cheat mode). Needs creative mode, cheats or operator permission.")
            .define("cheatEnabled", true);

    public static final Cfg.BooleanValue TOOLBAR_IN_SURVIVAL = BUILDER
            .comment("Show the toolbar (time, weather, heal ...) in survival mode too. It is always shown in creative mode. Needs cheats or operator permission.")
            .define("toolbarInSurvival", false);

    public static final Cfg.BooleanValue AUTOCRAFT = BUILDER
            .comment("Autocrafting: with a crafting grid open, Shift + the craft key over a bookmarked recipe, crafting chain group or a recipe of the recipe window crafts it.")
            .define("autocrafting", true);

    public static final Cfg.BooleanValue IGNORE_POTION_OVERLAP = BUILDER
            .comment("Ignore overlap with the potion effect boxes next to the inventory: the item panels no longer leave out the slots under them (NEI: inventory.bookmarks.ignorePotionOverlap).")
            .define("ignorePotionOverlap", false);

    public static final Cfg.BooleanValue MOVE_SIDEBAR_BUTTONS = BUILDER
            .comment("Move the sidebar buttons of FTB Library (quests, teams, chunk map) from the top left corner to the strip left of the inventory, as GTNH's ServerUtilities does. They stay in the corner when something else is there.")
            .define("moveSidebarButtons", true);

    /** NEI's "creative+" mode: the creative inventory key opens the extended inventory. Set by the gamemode button. */
    /** NEI's magnet mode (toolbar button): dropped items drift to you. Needs NEI Rewrite on the server. */
    public static final Cfg.BooleanValue MAGNET = BUILDER
            .comment("Magnet mode (set by the toolbar button): dropped items near you drift to you. Needs NEI Rewrite on the server.")
            .define("magnet", false);

    public static final Cfg.BooleanValue CREATIVE_PLUS = BUILDER
            .comment("Creative+ mode (set by the gamemode button): in creative mode the inventory key opens the extended creative inventory. Needs NEI Rewrite on the server.")
            .define("creativePlus", false);

    public static final Cfg.StringValue ITEM_SORT = BUILDER
            .comment("The order the item list is sorted in: comma separated keys (minecraft, mod, id, default, name), each deciding when the ones before it tie. Changed in the Item Panel Sorting settings.")
            .define("itemSort", codechicken.nei.item.SortOrder.DEFAULT);

    public static final Cfg.BooleanValue SHOW_NON_ITEM_INGREDIENTS = BUILDER
            .comment("Lists JEI's ingredients that are neither items nor fluids (Productive Bees' bees, Mekanism's chemicals ...) in the item list, after the items of their mod.")
            .define("showNonItemIngredients", true);

    public static final Cfg.StringValue UTILITIES = BUILDER
            .comment("NEI's inventory.utilities: the toolbar features Utility Mode shows (time, rain, heal, delete, magnet, gamemode, enchant, potion, item), comma separated. Changed in Inventory > Utilities.")
            .define("utilities", "delete, magnet");

    public static final Cfg.StringValue GAMEMODES = BUILDER
            .comment("NEI's inventory.gamemodes: the gamemodes the gamemode button cycles through besides survival (creative, creative+, adventure), comma separated. Changed in Inventory > Gamemodes.")
            .define("gamemodes", "creative, creative+, adventure");

    public static final Cfg.BooleanValue LOAD_LIST_BEFORE_WORLD = BUILDER
            .comment("Make the item list while the world loads, so the item panel is ready the moment you join. The world takes longer to open, a lot longer in a big pack. Off: the list is made in small parts in the first seconds after you join.")
            .define("loadListBeforeWorld", false);

    public static final Cfg.BooleanValue SHOW_HOTKEYS = BUILDER
            .comment("NEI's inventory.showHotkeys: holding Alt over an item shows the list of its hotkeys.")
            .define("showHotkeys", true);

    public static final Cfg.BooleanValue HOTKEYS_HELP_TEXT = BUILDER
            .comment("NEI's inventory.hotkeysHelpText: item tooltips end with \"Hold ALT for hotkeys\".")
            .define("hotkeysHelpText", true);

    /** 0 NTNH-Approximate, 1 GTNH-Modernity, 2 Vanilla ({@link #CHOICES}). NEI takes the look from the resource pack's button texture. */
    public static final Cfg.IntValue UI_STYLE = BUILDER
            .comment("Look of the buttons: 0 NTNH-Approximate (slate buttons that approximate the look of the NTNH pack), 1 GTNH-Modernity (the dark buttons of Modernity-GTNH), 2 Vanilla (classic grey).")
            .defineInRange("uiStyle", 2, 0, 2);

    // ---- Collapsible Items ----
    public static final Cfg.BooleanValue BOOKMARKS_WORLD = BUILDER
            .comment("Keep separate bookmarks for each world / server (a new world starts with the global bookmarks).")
            .define("bookmarksWorldSpecific", false);

    public static final Cfg.BooleanValue FAVORITES_WORLD = BUILDER
            .comment("Keep separate favorite recipes for each world / server (a new world starts with the global ones).")
            .define("favoritesWorldSpecific", false);

    static {
        BUILDER.comment("Groups similar items (spawn eggs, music discs ...) into one slot of the item list. Alt + click a group opens it; the G button opens all.").push("collapsible");
    }

    public static final Cfg.BooleanValue COLLAPSIBLE_ENABLED = BUILDER
            .comment("Group similar items into one slot of the item list.")
            .define("collapsibleItems", true);

    public static final Cfg.BooleanValue COLLAPSIBLE_CUSTOM_NAME = BUILDER
            .comment("Show the group's own name instead of the first item's name while a group is collapsed.")
            .define("collapsibleItemsCustomName", true);

    public static final Cfg.StringValue COLLAPSIBLE_EXPANDED_COLOR = BUILDER
            .comment("Background colour of an open group, as #AARRGGBB (alpha, red, green, blue in hex).")
            .define("collapsibleExpandedColor", "#335555EE", o -> o instanceof String s && COLOR.matcher(s).matches());

    public static final Cfg.StringValue COLLAPSIBLE_COLLAPSED_COLOR = BUILDER
            .comment("Background colour of a closed group, as #AARRGGBB (alpha, red, green, blue in hex).")
            .define("collapsibleCollapsedColor", "#335555EE", o -> o instanceof String s && COLOR.matcher(s).matches());

    static {
        BUILDER.pop();
    }

    // ---- Craftables Panel ----
    static {
        BUILDER.comment("What you can craft from your inventory, shown above the history panel.").push("craftables");
    }

    public static final Cfg.BooleanValue CRAFTABLES_ENABLED = BUILDER
            .comment("Show what you can craft from your inventory (crafting table and inventory grid recipes).")
            .define("craftablesPanel", false);

    /** 0 Off, 1 Icon, 2 Highlight, 3 JEI. NEI's {@code inventory.guirecipe.itemPresenceOverlay}; 1 is NEI's default, 3 is ours. */
    public static final Cfg.IntValue PRESENCE_OVERLAY = BUILDER
            .comment("Ingredients on the \"+\" button's recipe while the mouse is on it: 0 Off, 1 Icon (a cross / tick in the corner of the slot), 2 Highlight (red / green slot), 3 JEI (missing slots red, as in JEI).")
            .defineInRange("itemPresenceOverlay", 1, 0, 3);

    /** 0 top left, 1 top right, 2 bottom left, 3 bottom right, 4 centre. GTNH's {@code inventory.guirecipe.itemPresenceIconPosition}. */
    public static final Cfg.IntValue PRESENCE_ICON_POSITION = BUILDER
            .comment("Where the Icon form of the item overlay puts its tick or cross in the slot: 0 top left, 1 top right, 2 bottom left, 3 bottom right, 4 centre.")
            .defineInRange("itemPresenceIconPosition", 3, 0, 4);

    public static final Cfg.BooleanValue FLUID_MB_ONLY = BUILDER
            .comment("Show fluid amounts always in millibuckets (2500mB) instead of buckets from 1000 on (2.5B). Off by default.")
            .define("fluidAmountsInMillibuckets", false);

    public static final Cfg.BooleanValue FAVORITE_ANY_RESULT = BUILDER
            .comment("A favorite recipe also counts for its other results: a recipe tree finds a favorite recipe of an ingredient even if the recipe was favorited under another result (an oil refinery recipe makes several fluids). NEI only knows the first result.")
            .define("favoriteAnyResult", false);

    public static final Cfg.BooleanValue FAVORITE_WHEEL = BUILDER
            .comment("NEI's way of choosing the result a favorite is for: the mouse wheel over the heart changes it. Off by default (see favoriteAnyResult).")
            .define("favoriteWheel", false);

    public static final Cfg.BooleanValue PRESENCE_HIGHLIGHT_PRESENT = BUILDER
            .comment("Also mark the ingredients you have (green / tick), not only the missing ones.")
            .define("slotHighlightPresent", true);

    public static final Cfg.IntValue MOB_RANGE = BUILDER
            .comment("How far around you the mob spawn overlay (F7) reaches sideways, in blocks. GTNH's NEI uses 32 (8 to 64).")
            .defineInRange("mobOverlayRange", 32, 8, 64);

    public static final Cfg.IntValue MOB_RANGE_VERTICAL = BUILDER
            .comment("How far above and below you the mob spawn overlay (F7) reaches, in blocks. GTNH's NEI uses 16 (4 to 64).")
            .defineInRange("mobOverlayVerticalRange", 16, 4, 64);

    /** 0 X, 1 Connected, 2 Square. GTNH's {@code world.overlays.mobOverlayStyle} (its Pufferfish sticker is not here). */
    public static final Cfg.IntValue MOB_STYLE = BUILDER
            .comment("The mark on each block of the mob spawn overlay: 0 X, 1 Connected (a light tint with an outline around each area), 2 Square.")
            .defineInRange("mobOverlayStyle", 1, 0, 2);

    public static final Cfg.IntValue CRAFTABLES_ROWS = BUILDER
            .comment("How many rows the craftables panel may use.")
            .defineInRange("craftablesRows", 2, 1, 5);

    public static final Cfg.BooleanValue CRAFTABLES_FAVORITES_ONLY = BUILDER
            .comment("Only show recipes you marked as favorite (the heart).")
            .define("craftablesFavoritesOnly", false);

    public static final Cfg.StringValue CRAFTABLES_COLOR = BUILDER
            .comment("Colour of the dashed line above the panel, as #AARRGGBB.")
            .define("craftablesColor", "#EE555555", o -> o instanceof String s && COLOR.matcher(s).matches());

    static {
        BUILDER.pop();
    }

    // ---- History Panel ----
    static {
        BUILDER.comment("The items whose recipes or uses you looked up, under the item list.").push("history");
    }

    public static final Cfg.BooleanValue HISTORY_ENABLED = BUILDER
            .comment("Show the history panel under the item list.")
            .define("historyEnabled", true);

    public static final Cfg.StringValue HISTORY_COLOR = BUILDER
            .comment("Colour of the dashed line above the panel, as #AARRGGBB.")
            .define("historyColor", "#EE555555", o -> o instanceof String s && COLOR.matcher(s).matches());

    public static final Cfg.IntValue HISTORY_ROWS = BUILDER
            .comment("How many rows the history panel may use.")
            .defineInRange("historyRows", 2, 1, 5);

    public static final Cfg.BooleanValue HISTORY_SAVE = BUILDER
            .comment("Keep the history between sessions (see the world specific option).")
            .define("historySave", false);

    public static final Cfg.BooleanValue HISTORY_WORLD = BUILDER
            .comment("Keep a separate saved history for each world / server.")
            .define("historyWorldSpecific", true);

    static {
        BUILDER.pop();
    }

    // ---- Subsets Widget ----
    static {
        BUILDER.comment("The Subsets dropdown above the inventory.").push("subsets");
    }

    public static final Cfg.BooleanValue SUBSETS_ENABLED = BUILDER
            .comment("Show the Subsets dropdown above the inventory.")
            .define("subsetsEnabled", true);

    public static final Cfg.BooleanValue SUBSETS_ON_TOP = BUILDER
            .comment("On: the Subsets bar at the top centre. Off: a button left of the search field.")
            .define("subsetsOnTop", true);

    static {
        BUILDER.pop();
    }

    // ---- Search ----
    static {
        BUILDER.comment("How the item search reads the text (NEI's inventory.search options).").push("search");
    }

    /** 0 Plain, 1 Extended (? and * wildcards, r/regex/), 2 Regex, 3 Extended+ (expressions). */
    public static final Cfg.IntValue SEARCH_PATTERN_MODE = BUILDER
            .comment("Search mode: 0 Plain, 1 Extended (? one character, * anything, r/regex/), 2 Regex, 3 Extended+ (expressions with | - { } quotes and /regex/).")
            .defineInRange("patternMode", 2, 0, 3);

    /** 0 AND, 1 Space, 2 AND-X. */
    public static final Cfg.IntValue SEARCH_SPACE_MODE = BUILDER
            .comment("Space works like: 0 AND (every word must match), 1 Space (a space is part of the text), 2 AND-X (every word must match within the same kind of text).")
            .defineInRange("spaceMode", 0, 0, 2);

    public static final Cfg.IntValue SEARCH_MOD_MODE = BUILDER
            .comment("Search mode for mod names (prefix @): 0 Always, 1 Prefix, 2 Never.")
            .defineInRange("modNameSearchMode", 1, 0, 2);

    public static final Cfg.IntValue SEARCH_TOOLTIP_MODE = BUILDER
            .comment("Search mode for tooltips (prefix #): 0 Always, 1 Prefix, 2 Never.")
            .defineInRange("tooltipSearchMode", 1, 0, 2);

    public static final Cfg.IntValue SEARCH_ID_MODE = BUILDER
            .comment("Search mode for resource ids (prefix &): 0 Always, 1 Prefix, 2 Never.")
            .defineInRange("identifierSearchMode", 1, 0, 2);

    public static final Cfg.IntValue SEARCH_TAG_MODE = BUILDER
            .comment("Search mode for item tags (prefix $): 0 Always, 1 Prefix, 2 Never.")
            .defineInRange("tagSearchMode", 1, 0, 2);

    public static final Cfg.IntValue SEARCH_SUBSET_MODE = BUILDER
            .comment("Search mode for item subsets (prefix %): 0 Always, 1 Prefix, 2 Never. With Prefix, Shift + click in the Subsets menu searches.")
            .defineInRange("subsetsSearchMode", 1, 0, 2);

    public static final Cfg.BooleanValue SEARCH_QUOTE_DROP = BUILDER
            .comment("Put quotes around an item name with spaces when it is sent to the search (Shift + click on an item of the Subsets menu).")
            .define("quoteDropItemName", true);

    public static final Cfg.IntValue SEARCH_PINYIN = BUILDER
            .comment("Find Chinese item names by typing pinyin without tones, whole or first letters only: 0 Auto (when the game's language is Chinese), 1 Yes, 2 No.")
            .defineInRange("pinyin", 0, 0, 2);

    public static final Cfg.BooleanValue SYNC_TERMINAL_SEARCH = BUILDER
            .comment("Keep the item search and the search field of a storage terminal (AE2, Refined Storage, Tom's Simple Storage) the same, as AE2's \"sync with JEI\" does.")
            .define("syncTerminalSearch", true);

    static {
        BUILDER.pop();
    }

    // ---- Item Quantity Widget ----
    static {
        BUILDER.comment("The - / + field under the item list.").push("quantity");
    }

    public static final Cfg.BooleanValue QUANTITY_SHOW = BUILDER
            .comment("Show the quantity field under the item list: how many items a click on a list item gives.")
            .define("showItemQuantity", true);

    public static final Cfg.IntValue QUANTITY = BUILDER
            .comment("How many items a click on a list item gives (0 = one stack). The field under the item list changes this too.")
            .defineInRange("itemQuantity", 0, 0, 999999999);

    static {
        BUILDER.pop();
    }

    // ---- Item Zoom Panel ----
    static {
        BUILDER.comment("Shows the hovered item enlarged beside the window.").push("itemzoom");
    }

    public static final Cfg.BooleanValue ZOOM_ENABLED = BUILDER
            .comment("Show the hovered item enlarged beside the window. Shift + the toggle key switches it.")
            .define("itemZoomEnabled", true);

    public static final Cfg.BooleanValue ZOOM_NEI_ONLY = BUILDER
            .comment("Zoom only items of the item list, history and bookmark panels.")
            .define("itemZoomNeiOnly", false);

    public static final Cfg.BooleanValue ZOOM_ONLY_SOLID = BUILDER
            .comment("Zoom only blocks that are solid.")
            .define("itemZoomOnlySolid", false);

    public static final Cfg.IntValue ZOOM_SIDE = BUILDER
            .comment("Where to show the item when both sides are free: 0 = the side whose panel has fewer items, 1 = left, 2 = right.")
            .defineInRange("itemZoomPreferredSide", 0, 0, 2);

    public static final Cfg.BooleanValue ZOOM_HELP = BUILDER
            .comment("Show the toggle key below the zoomed item.")
            .define("itemZoomHelpText", true);

    public static final Cfg.IntValue ZOOM_AMOUNT = BUILDER
            .comment("How much of the free side area the item fills, in thousandths. The zoom in / out keys change this too.")
            .defineInRange("itemZoomAmount", 500, 0, 1000);

    public static final Cfg.BooleanValue ZOOM_SHOW_NAME = BUILDER
            .comment("Show the item's name below the zoomed item.")
            .define("itemZoomShowName", true);

    public static final Cfg.StringValue ZOOM_NAME_COLOR = BUILDER
            .comment("Colour of the item name, as #AARRGGBB.")
            .define("itemZoomNameColor", "#FFFFFFFF", o -> o instanceof String s && COLOR.matcher(s).matches());

    static {
        BUILDER.pop();
    }

    // ---- Mouse Wheel Transfer ----
    static {
        BUILDER.comment("The wheel over a slot of a container moves single items.").push("transfer");
    }

    public static final Cfg.BooleanValue WHEEL_TRANSFER = BUILDER
            .comment("Wheel over an item slot: wheel down moves one item out (as Shift + click would), wheel up pulls one in.")
            .define("mouseWheelTransfer", true);

    public static final Cfg.BooleanValue WHEEL_TRANSFER_INVERT = BUILDER
            .comment("Swap the two wheel directions.")
            .define("mouseWheelTransferInvert", false);

    static {
        BUILDER.pop();
    }

    // ---- Highlight Tooltips ----
    static {
        BUILDER.comment("A box with the name of the block you look at.").push("highlight");
    }

    public static final Cfg.BooleanValue HUD_ENABLED = BUILDER
            .comment("Show the name of the block you look at, with its item, in a box on the screen. A key (numpad 0) switches it.")
            .define("highlightTips", false);

    public static final Cfg.IntValue HUD_X = BUILDER
            .comment("0 = left edge, 10000 = right edge.")
            .defineInRange("highlightTipsX", 5000, 0, 10000);

    public static final Cfg.IntValue HUD_Y = BUILDER
            .comment("0 = top edge, 10000 = bottom edge.")
            .defineInRange("highlightTipsY", 100, 0, 10000);

    static {
        BUILDER.pop();
    }

    // ---- NEI options that were greyed out rows before: each has a feature now; the defaults are NEI's ----
    public static final Cfg.BooleanValue BOOKMARKS_ENABLED = BUILDER
            .comment("NEI's inventory.bookmarks.enabled: show the bookmarks panel (the book button and the bookmark.hide key switch it).")
            .define("bookmarksEnabled", true);

    public static final Cfg.BooleanValue FAVORITES_ENABLED = BUILDER
            .comment("NEI's inventory.favorites.enabled: the favorites (the heart buttons of the recipe window and the recipe trees' use of them).")
            .define("favoritesEnabled", true);

    public static final Cfg.BooleanValue TREE_ZOOM_NO_CTRL = BUILDER
            .comment("NEI's inventory.bookmarks.craftingTreeZoomWithoutModifier: zoom the crafting tree with the mouse wheel without holding Ctrl.")
            .define("craftingTreeZoomWithoutModifier", false);

    // What the crafting tree's toolbar was left at; every tree opens with it. No rows in the options: the toolbar sets them.
    public static final Cfg.BooleanValue TREE_INVENTORY_SNAPSHOT = BUILDER
            .comment("NEI's craftingTree.useInventorySnapshot: the crafting tree counts what the player has. Its toolbar button sets this.")
            .define("craftingTreeUseInventorySnapshot", false);
    public static final Cfg.IntValue TREE_COLLAPSE_MODE = BUILDER
            .comment("NEI's craftingTree.collapseMode: 0 everything open, 1 boxes with nothing left to craft closed, 2 all closed. Its toolbar button sets this.")
            .defineInRange("craftingTreeCollapseMode", 0, 0, 2);
    public static final Cfg.BooleanValue TREE_STATS_VISIBLE = BUILDER
            .comment("NEI's craftingTree.statsVisible: the crafting tree shows its totals. Its toolbar button sets this.")
            .define("craftingTreeStatsVisible", true);
    public static final Cfg.IntValue TREE_STATS_SECTIONS = BUILDER
            .comment("NEI's craftingTree.statsSections: which parts of the totals show, one bit for each in the order of the menu. The menu sets this.")
            .defineInRange("craftingTreeStatsSections", 127, 0, 127);

    public static final Cfg.BooleanValue SEARCH_CENTERED = BUILDER
            .comment("NEI's inventory.search.widgetPosition: true = the search field at the bottom centre of the screen, false = under the item list, left of the quantity field.")
            .define("searchWidgetCentered", true);

    public static final Cfg.BooleanValue SEARCH_HIDE_UNTIL = BUILDER
            .comment("NEI's inventory.search.hideUntilSearching: the item list stays empty until something is typed into the search field.")
            .define("hideItemsUntilSearching", false);

    /** 0 No, 1 Yes, 2 Extended ({@link #CHOICES}). */
    public static final Cfg.IntValue SEARCH_AUTOFOCUS = BUILDER
            .comment("NEI's inventory.search.widgetAutofocus: focus the search field when the inventory opens, until the mouse moves unless typing started first. 0 No, 1 Yes, 2 Extended (the inventory key does not type).")
            .defineInRange("searchWidgetAutofocus", 0, 0, 2);

    public static final Cfg.BooleanValue SEARCH_OLD_FORMAT = BUILDER
            .comment("NEI's inventory.search.format: true = the old format (a space is part of the text, % searches mod names and @ subsets, names always search mods), false = the extended format. Changing it in the settings also resets the search modes as NEI does.")
            .define("searchOldFormat", false);

    public static final Cfg.BooleanValue FAVORITE_GENERATE = BUILDER
            .comment("NEI's inventory.favorites.generateSingleRecipeFavorites: an item that exactly one recipe makes counts as having that recipe as favorite (recipe trees use it when you favorited none).")
            .define("generateSingleRecipeFavorites", false);

    public static final Cfg.IntValue FAVORITE_DEPTH = BUILDER
            .comment("NEI's inventory.favorites.depth: how many levels of sub-recipes a recipe tree made from a favorite (Shift + the bookmark key on the heart) goes down.")
            .defineInRange("favoritesDepth", 9, 0, 100);

    public static final Cfg.BooleanValue RELEASE_NOTICE = BUILDER
            .comment("After joining a world, a chat message asks to report issues of this release on GitHub (its link turns it off).")
            .define("releaseNotice", true);

    public static final Cfg.BooleanValue JEI_NOTICE = BUILDER
            .comment("After joining a world with JEI installed, a chat message says that NEI can load JEI plugins without JEI (its link turns it off).")
            .define("jeiNotice", true);

    public static final Cfg.BooleanValue JEI_BACKGROUND_START = BUILDER
            .comment("On: JEI's recipes load on a separate thread after you join a world, so the game keeps running while they load. It works with the JEI built into NEI (used when JEI isn't installed) and with an installed JEI that starts like JEI 15.75, the one All the Mods 9 Expert 0.8 ships. Off: JEI's own way, the game waits for them. Turn it off if a mod's recipes go missing. Counts from the next world you join.")
            .define("jeiBackgroundStart", true);

    public static final Cfg.IntValue RECIPE_READ_THREADS = BUILDER
            .comment("How many threads NEI uses to read JEI's recipes after you join a world. 0: automatic, half of your processor's threads and at most 8, so the game keeps the rest. 1: one at a time, as NEI 1.3 did; try it if a mod's recipes go missing. Counts from the next world you join.")
            .defineInRange("recipeReadThreads", 0, 0, 64);

    public static final Cfg.BooleanValue RECIPE_CACHE = BUILDER
            .comment("On: NEI keeps a copy of the recipes it read from JEI in the game folder (cache/nei) and, when you join the same world again, lets you search and look up recipes from that copy while JEI is still loading. JEI's own read then replaces it. A changed mod list, script or config file makes NEI ignore the copy. Counts from the next world you join.")
            .define("recipeCache", false);

    public static final Cfg.BooleanValue RECIPE_LIGHT_READ = BUILDER
            .comment("On: NEI reads JEI's recipes without building JEI's recipe layout of each one (only what the recipe index needs). Faster joins in big packs; a recipe's layout is still made by JEI the first time you open it. A category the shortcut can't read is read the old way. Counts from the next world you join.")
            .define("recipeLightRead", false);

    // ---- Commands (NEI's command.*): what the toolbar sends; a template that does not start with / turns its button off ----
    public static final Cfg.StringValue COMMAND_GAMEMODE = BUILDER
            .comment("NEI's command.creative: {0} = survival, creative or adventure, {1} = player.")
            .define("commandGamemode", "/gamemode {0} {1}");

    public static final Cfg.StringValue COMMAND_ITEM = BUILDER
            .comment("NEI's command.item: {0} = player, {1} = id, {2} = amount, {3} = damage (always 0), {4} = the item's components as [key=value,...], {5} = id again (NEI: name).")
            .define("commandItem", "/give {0} {1}{4} {2}");

    public static final Cfg.StringValue COMMAND_TIME = BUILDER
            .comment("NEI's command.time: {0} = the world time to set (the next dawn, noon, dusk or midnight).")
            .define("commandTime", "/time set {0}");

    public static final Cfg.StringValue COMMAND_RAIN = BUILDER
            .comment("NEI's command.rain: {0} = 1 to turn rain on, 0 to turn it off, {1} = rain or clear.")
            .define("commandRain", "/weather {1}");

    public static final Cfg.StringValue COMMAND_HEAL = BUILDER
            .comment("NEI's command.heal: {0} = player. Several commands may be separated by ; (here: health, then food).")
            .define("commandHeal", "/effect give {0} minecraft:instant_health 1 4; /effect give {0} minecraft:saturation 1 20");

    /** NEI's {@code sendCommand}: fills {@code {0}, {1} ...} into the template and runs each ;-separated command (none if empty). */
    public static void runCommand(Cfg.StringValue template, Object... args) {
        final String text = template.get();
        if (text == null || text.isBlank()) return;
        for (String part : text.split(";")) { // split the template first: an argument (item components) may hold a ;
            String cmd = part.trim();
            for (int i = 0; i < args.length; i++) cmd = cmd.replace("{" + i + "}", String.valueOf(args[i]));
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            if (!cmd.isEmpty()) NEIActions.command(cmd);
        }
    }

    /** NEI's {@code canPerformAction} without a server mod: the command template must start with {@code /}. */
    public static boolean commandSet(Cfg.StringValue template) {
        final String text = template.get();
        return text != null && text.trim().startsWith("/");
    }

    /** NEI's tools.dump.itempanel mode: 0 CSV, 1 NBT, 2 Json, 3 PNG (the icons). */
    public static final Cfg.IntValue DUMP_ITEMPANEL_MODE = BUILDER
            .comment("NEI's Item Panel dump format (Tools > Data Dumps): 0 CSV, 1 NBT, 2 Json, 3 PNG icons.")
            .defineInRange("dumpItemPanelMode", 0, 0, 3);

    /** NEI's tools.dump.itempanel.res: the PNG icon size is 16 << this many pixels (see ItemIconDumper.res). */
    public static final Cfg.IntValue DUMP_ICON_RES = BUILDER
            .comment("NEI's Item Panel PNG icon size (Tools > Data Dumps): the icon is 16 << this many pixels.")
            .defineInRange("dumpIconResolution", 0, 0, 12);

    /** NEI's tools.dump.handlers mode: 0 CSV, 1 Json. */
    public static final Cfg.IntValue DUMP_HANDLERS_MODE = BUILDER
            .comment("NEI's NEI Handlers dump format (Tools > Data Dumps): 0 CSV, 1 Json.")
            .defineInRange("dumpHandlersMode", 0, 0, 1);

    // ---- panel scale, fluid tooltips, overlays, panel positions ----
    public static final Cfg.IntValue ITEM_PANEL_SCALE = BUILDER
            .comment("NEI's inventory.itempanelScale: the size of the slots of the item, bookmark, history and craftables panels, in percent (100 = 18 px).")
            .defineInRange("itemPanelScale", 100, 1, 1000);

    public static final Cfg.BooleanValue FLUID_TEMPERATURE = BUILDER
            .comment("NEI's inventory.tooltip.showFluidTemperature: a fluid's tooltip shows its temperature.")
            .define("showFluidTemperature", true);

    public static final Cfg.BooleanValue FLUID_STATE = BUILDER
            .comment("NEI's inventory.tooltip.showFluidState: a fluid's tooltip shows whether it is a liquid or a gas.")
            .define("showFluidState", true);

    public static final Cfg.BooleanValue OVERLAYS_LOCK = BUILDER
            .comment("NEI's world.overlays.lock: the mob spawn overlay stays on when you change dimension or world.")
            .define("lockOverlays", true);

    /** One panel's four edges (NEI's world.panels.*): each edge's distance from its side, in hundred-thousandths of the free area. */
    public record PanelEdges(Cfg.IntValue left, Cfg.IntValue top, Cfg.IntValue right, Cfg.IntValue bottom) {

        /** NEI's {@code calculateBounds}: the paddings in pixels for a free area of this size. */
        public int[] pixels(int w, int h) {
            return new int[] { (int) Math.ceil(w * left.getAsInt() / 100000.0), (int) Math.ceil(h * top.getAsInt() / 100000.0),
                    (int) Math.ceil(w * right.getAsInt() / 100000.0), (int) Math.ceil(h * bottom.getAsInt() / 100000.0) };
        }
    }

    private static Cfg.IntValue edge(String panel, String side) {
        return BUILDER.comment("NEI's world.panels." + panel + "." + side + ": set in World > Panels Settings (0 - 100000).")
                .defineInRange("panels." + panel + "." + side, 0, 0, 100000);
    }

    public static final PanelEdges PANEL_BOOKMARKS = new PanelEdges(edge("bookmarks", "left"), edge("bookmarks", "top"),
            edge("bookmarks", "right"), edge("bookmarks", "bottom"));
    public static final PanelEdges PANEL_ITEMS = new PanelEdges(edge("items", "left"), edge("items", "top"),
            edge("items", "right"), edge("items", "bottom"));

    // ---- Bookmarks Panel and Favorites (NEI's inventory.bookmarks.* / inventory.favorites.*) ----
    public static final Cfg.BooleanValue HIGHLIGHT_CHAIN_ITEMS = BUILDER
            .comment("In a chest or another storage NEI can pull from, colour the slots holding items that a bookmarked crafting chain needs.")
            .define("highlightChainItems", false);
    public static final Cfg.StringValue HIGHLIGHT_CHAIN_COLOR = BUILDER
            .comment("Colour of Highlight Chain Items, as #AARRGGBB.")
            .define("highlightChainColor", "#6000C0FF", o -> o instanceof String s && COLOR.matcher(s).matches());
    public static final Cfg.BooleanValue BOOKMARKS_ANIMATION = BUILDER
            .comment("NEI's inventory.bookmarks.animation: a new bookmark pops up from the middle of its slot (REI style).")
            .define("bookmarksAnimation", true);

    /** 0 None, 1 In Horizontal View, 2 In Vertical View, 3 Always ({@link #CHOICES}). */
    public static final Cfg.IntValue BOOKMARK_RECIPE_TOOLTIPS = BUILDER
            .comment("NEI's inventory.bookmarks.recipeTooltipsMode: a bookmarked recipe's result shows the recipe in its tooltip. 0 None, 1 in normal groups, 2 in todo list groups, 3 always.")
            .defineInRange("recipeTooltipsMode", 1, 0, 3);

    /** 0 None, 1 Text, 2 Background ({@link #CHOICES}). */
    public static final Cfg.IntValue BOOKMARK_MARKER = BUILDER
            .comment("NEI's inventory.bookmarks.showRecipeMarkerMode: how a bookmark that remembers its recipe is marked. 0 None, 1 Text (an R in the corner), 2 Background (light blue).")
            .defineInRange("showRecipeMarkerMode", 0, 0, 2);

    public static final Cfg.IntValue BOOKMARK_VERTICAL_ROWS = BUILDER
            .comment("NEI's inventory.bookmarks.maxVerticalTooltipRows: in a crafting chain group's tooltip, a list with one item per row and its name may have this many rows (0: always the grid).")
            .defineInRange("maxVerticalTooltipRows", 12, 0, 50);

    public static final Cfg.StringValue BOOKMARK_MARKER_COLOR = BUILDER
            .comment("NEI's inventory.bookmarks.recipeMarkerColor: colour of the R marker and the xN of a bookmarked recipe, as #AARRGGBB.")
            .define("recipeMarkerColor", "#FFADADAD", o -> o instanceof String s && COLOR.matcher(s).matches());

    public static final Cfg.BooleanValue BOOKMARK_HANDLER_ICON = BUILDER
            .comment("NEI's inventory.bookmarks.showRecipeHandlerIcon: a bookmarked recipe's result carries the small icon of its recipe type.")
            .define("showRecipeHandlerIcon", false);

    public static final Cfg.BooleanValue BOOKMARK_ITEMS_WITH_RECIPE = BUILDER
            .comment("NEI's inventory.bookmarks.bookmarkItemsWithRecipe: an item bookmarked from the recipe window remembers the recipe it was in.")
            .define("bookmarkItemsWithRecipe", true);

    public static final Cfg.BooleanValue BOOKMARK_RECIPE_WITH_COUNT = BUILDER
            .comment("NEI's inventory.bookmarks.bookmarkRecipeWithCount: Shift + the bookmark key over a recipe keeps its amounts (as Ctrl + Shift does).")
            .define("bookmarkRecipeWithCount", false);

    public static final Cfg.BooleanValue FAVORITE_TOOLTIP_PANEL = BUILDER
            .comment("NEI's inventory.favorites.showRecipeTooltipInPanel: an item of the item list with a favorite recipe shows that recipe in its tooltip.")
            .define("showRecipeTooltipInPanel", true);

    public static final Cfg.BooleanValue FAVORITE_TOOLTIP_GUI = BUILDER
            .comment("NEI's inventory.favorites.showRecipeTooltipInGui: in the recipe window, a machine with a favorite recipe shows that recipe in its tooltip.")
            .define("showRecipeTooltipInGui", false);

    // ---- Recipes GUI (NEI's inventory.guirecipe.*) ----
    public static final Cfg.BooleanValue RECIPE_JEI_TABS = BUILDER
            .comment("NEI's inventory.guirecipe.jeiStyleTabs: show the recipe type tabs above the recipe window.")
            .define("jeiStyleTabs", true);

    /** 0 None, 1 Grid, 2 Scroll ({@link #CHOICES}). */
    public static final Cfg.IntValue RECIPE_CATALYSTS = BUILDER
            .comment("NEI's inventory.guirecipe.jeiStyleRecipeCatalyst: the machines column left of the recipe window. 0 None, 1 Grid (more columns when needed), 2 Scroll (one column with a scroll bar).")
            .defineInRange("jeiStyleRecipeCatalyst", 1, 0, 2);

    public static final Cfg.BooleanValue RECIPE_FAVORITES_FIRST = BUILDER
            .comment("GTNH NEI's recipe options button (heart): in the recipe window, favorite recipes come first.")
            .define("recipesFavoritesFirst", false);

    public static final Cfg.BooleanValue RECIPE_CRAFTABLE_FIRST = BUILDER
            .comment("GTNH NEI's recipe options button (plus): in the recipe window, recipes you can craft from your inventory come first.")
            .define("recipesCraftableFirst", false);

    public static final Cfg.BooleanValue RECIPE_CYCLED_TOOLTIP = BUILDER
            .comment("NEI's inventory.guirecipe.cycledIngredientsTooltip: the tooltip of an ingredient with alternatives lists them (\"Accepts following\").")
            .define("cycledIngredientsTooltip", true);

    public static final Cfg.BooleanValue RECIPE_CREATIVE_TABS = BUILDER
            .comment("NEI's inventory.guirecipe.creativeTabStyle: true = the recipe type tabs look like the creative inventory's tabs, false = JEI style tabs.")
            .define("creativeTabStyle", false);

    public static final Cfg.BooleanValue RECIPE_INFINITE_SCROLL = BUILDER
            .comment("NEI's inventory.guirecipe.infiniteScroll: all recipes of a type in one list that the wheel and a scroll bar move, instead of pages.")
            .define("infiniteScroll", false);

    public static final Cfg.IntValue RECIPE_MAX_HEIGHT = BUILDER
            .comment("NEI's inventory.guirecipe.maxHeight: how tall the recipe window may get, in GUI pixels.")
            .defineInRange("recipeMaxHeight", 370, 166, 4000);

    public static final Cfg.BooleanValue RECIPE_SHIFT_OVERLAY = BUILDER
            .comment("NEI's inventory.guirecipe.shiftOverlayRecipe: a click on a crafting recipe's + only shows its items faded in the crafting grid; Shift + click moves the items. Off (the default here; NEI's is on): a click moves the items, Ctrl + click one set.")
            .define("shiftOverlayRecipe", false);

    public static final Cfg.BooleanValue RECIPE_SCROLL_PAGES = BUILDER
            .comment("NEI's inventory.guirecipe.scrollPages: the wheel over the recipes turns the pages (over the page row it always does).")
            .define("scrollPages", true);

    public static final Cfg.BooleanValue RECIPE_FREEZE_CYCLE = BUILDER
            .comment("NEI's inventory.guirecipe.freezeCycleOnHover: a recipe stops cycling its ingredients while the mouse is on one of its items or buttons (Shift always stops it).")
            .define("freezeCycleOnHover", false);

    public static final Cfg.BooleanValue RECIPE_HANDLER_INFO = BUILDER
            .comment("NEI's inventory.guirecipe.handlerInfo: Shift + D in the recipe window shows a box with what is known about the recipe type.")
            .define("handlerInfo", false);

    static {
    SECTIONS.put("sorting", "nei.options.section.sorting");
    SECTIONS.put("collapsible", "nei.options.section.collapsible");
    SECTIONS.put("history", "nei.options.section.history");
    SECTIONS.put("craftables", "nei.options.section.craftables");
    SECTIONS.put("quantity", "nei.options.section.quantity");
    SECTIONS.put("itemzoom", "nei.options.section.itemzoom");
    SECTIONS.put("transfer", "nei.options.section.transfer");
    SECTIONS.put("highlight", "nei.options.section.highlight");
    SECTIONS.put("subsets", "nei.options.section.subsets");
    SECTIONS.put("search", "nei.options.section.search");
    SECTIONS.put("recipe", "nei.options.section.recipe");
    OPTIONS.add(new Option(null, "nei.options.panel_enabled", "nei.options.panel_enabled.tip", PANEL_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.cheat_enabled", "nei.options.cheat_enabled.tip", CHEAT_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.toolbar_in_survival", "nei.options.toolbar_in_survival.tip", TOOLBAR_IN_SURVIVAL, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("collapsible", "nei.options.collapsible_enabled", "nei.options.collapsible_enabled.tip", COLLAPSIBLE_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("collapsible", "nei.options.collapsible_custom_name", "nei.options.collapsible_custom_name.tip", COLLAPSIBLE_CUSTOM_NAME, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("collapsible", "nei.options.collapsible_expanded_color", "nei.options.collapsible_expanded_color.tip", COLLAPSIBLE_EXPANDED_COLOR, Kind.COLOR, 0, 0));
    OPTIONS.add(new Option("collapsible", "nei.options.collapsible_collapsed_color", "nei.options.collapsible_collapsed_color.tip", COLLAPSIBLE_COLLAPSED_COLOR, Kind.COLOR, 0, 0));
    OPTIONS.add(new Option("history", "nei.options.history_enabled", "nei.options.history_enabled.tip", HISTORY_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("history", "nei.options.history_color", "nei.options.history_color.tip", HISTORY_COLOR, Kind.COLOR, 0, 0));
    OPTIONS.add(new Option("history", "nei.options.history_rows", "nei.options.history_rows.tip", HISTORY_ROWS, Kind.INT, 1, 5));
    OPTIONS.add(new Option(null, "nei.options.bookmarks_world", "nei.options.bookmarks_world.tip", BOOKMARKS_WORLD, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.favorites_world", "nei.options.favorites_world.tip", FAVORITES_WORLD, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.mob_range", "nei.options.mob_range.tip", MOB_RANGE, Kind.INT, 8, 32));
    OPTIONS.add(new Option(null, "nei.options.autocraft", "nei.options.autocraft.tip", AUTOCRAFT, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.ignore_potion_overlap", "nei.options.ignore_potion_overlap.tip", IGNORE_POTION_OVERLAP, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.move_sidebar", "nei.options.move_sidebar.tip", MOVE_SIDEBAR_BUTTONS, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("history", "nei.options.history_save", "nei.options.history_save.tip", HISTORY_SAVE, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("history", "nei.options.history_world", "nei.options.history_world.tip", HISTORY_WORLD, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("subsets", "nei.options.subsets_enabled", "nei.options.subsets_enabled.tip", SUBSETS_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("subsets", "nei.options.subsets_on_top", "nei.options.subsets_on_top.tip", SUBSETS_ON_TOP, Kind.BOOL, 0, 0));
    CHOICES.put(PRESENCE_OVERLAY, new String[] { "nei.options.value.none", "nei.options.value.icon", "nei.options.value.background", "nei.options.value.jei" });
    CHOICES.put(UI_STYLE, new String[] { "nei.options.value.ntnh_approximate", "nei.options.value.gtnh_modernity", "nei.options.value.vanilla" });
    OPTIONS.add(new Option(null, "nei.options.ui_style", "nei.options.ui_style.tip", UI_STYLE, Kind.CHOICE, 0, 2));
    CHOICES.put(SEARCH_PATTERN_MODE, new String[] { "nei.options.value.plain", "nei.options.value.extended", "nei.options.value.regex", "nei.options.value.extendedplus" });
    CHOICES.put(SEARCH_SPACE_MODE, new String[] { "nei.options.value.and", "nei.options.value.space", "nei.options.value.and_x" });
    CHOICES.put(SEARCH_MOD_MODE, new String[] { "nei.options.value.always", "nei.options.value.prefix_at", "nei.options.value.never" });
    CHOICES.put(SEARCH_TOOLTIP_MODE, new String[] { "nei.options.value.always", "nei.options.value.prefix_hash", "nei.options.value.never" });
    CHOICES.put(SEARCH_ID_MODE, new String[] { "nei.options.value.always", "nei.options.value.prefix_amp", "nei.options.value.never" });
    CHOICES.put(SEARCH_TAG_MODE, new String[] { "nei.options.value.always", "nei.options.value.prefix_dollar", "nei.options.value.never" });
    CHOICES.put(SEARCH_SUBSET_MODE, new String[] { "nei.options.value.always", "nei.options.value.prefix_percent", "nei.options.value.never" });
    OPTIONS.add(new Option("search", "nei.options.search_pattern_mode", "nei.options.search_pattern_mode.tip", SEARCH_PATTERN_MODE, Kind.CHOICE, 0, 3));
    OPTIONS.add(new Option("search", "nei.options.search_space_mode", "nei.options.search_space_mode.tip", SEARCH_SPACE_MODE, Kind.CHOICE, 0, 2));
    OPTIONS.add(new Option("search", "nei.options.search_mod_mode", "nei.options.search_mod_mode.tip", SEARCH_MOD_MODE, Kind.CHOICE, 0, 2));
    OPTIONS.add(new Option("search", "nei.options.search_tooltip_mode", "nei.options.search_tooltip_mode.tip", SEARCH_TOOLTIP_MODE, Kind.CHOICE, 0, 2));
    OPTIONS.add(new Option("search", "nei.options.search_id_mode", "nei.options.search_id_mode.tip", SEARCH_ID_MODE, Kind.CHOICE, 0, 2));
    OPTIONS.add(new Option("search", "nei.options.search_tag_mode", "nei.options.search_tag_mode.tip", SEARCH_TAG_MODE, Kind.CHOICE, 0, 2));
    OPTIONS.add(new Option("search", "nei.options.search_subset_mode", "nei.options.search_subset_mode.tip", SEARCH_SUBSET_MODE, Kind.CHOICE, 0, 2));
    OPTIONS.add(new Option("search", "nei.options.sync_terminal_search", "nei.options.sync_terminal_search.tip", SYNC_TERMINAL_SEARCH, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("search", "nei.options.search_quote_drop", "nei.options.search_quote_drop.tip", SEARCH_QUOTE_DROP, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("craftables", "nei.options.craftables_enabled", "nei.options.craftables_enabled.tip", CRAFTABLES_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("craftables", "nei.options.craftables_rows", "nei.options.craftables_rows.tip", CRAFTABLES_ROWS, Kind.INT, 1, 5));
    OPTIONS.add(new Option("recipe", "nei.options.presence_overlay", "nei.options.presence_overlay.tip", PRESENCE_OVERLAY, Kind.CHOICE, 0, 3));
    OPTIONS.add(new Option("recipe", "nei.options.fluid_mb_only", "nei.options.fluid_mb_only.tip", FLUID_MB_ONLY, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("recipe", "nei.options.favorite_any_result", "nei.options.favorite_any_result.tip", FAVORITE_ANY_RESULT, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("recipe", "nei.options.favorite_wheel", "nei.options.favorite_wheel.tip", FAVORITE_WHEEL, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("recipe", "nei.options.presence_highlight_present", "nei.options.presence_highlight_present.tip", PRESENCE_HIGHLIGHT_PRESENT, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("craftables", "nei.options.craftables_favorites_only", "nei.options.craftables_favorites_only.tip", CRAFTABLES_FAVORITES_ONLY, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("craftables", "nei.options.craftables_color", "nei.options.craftables_color.tip", CRAFTABLES_COLOR, Kind.COLOR, 0, 0));
    OPTIONS.add(new Option("quantity", "nei.options.quantity_show", "nei.options.quantity_show.tip", QUANTITY_SHOW, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("quantity", "nei.options.quantity", "nei.options.quantity.tip", QUANTITY, Kind.INT, 0, 999999999));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_enabled", "nei.options.zoom_enabled.tip", ZOOM_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_nei_only", "nei.options.zoom_nei_only.tip", ZOOM_NEI_ONLY, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_only_solid", "nei.options.zoom_only_solid.tip", ZOOM_ONLY_SOLID, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_side", "nei.options.zoom_side.tip", ZOOM_SIDE, Kind.INT, 0, 2));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_help", "nei.options.zoom_help.tip", ZOOM_HELP, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_amount", "nei.options.zoom_amount.tip", ZOOM_AMOUNT, Kind.INT, 0, 1000));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_show_name", "nei.options.zoom_show_name.tip", ZOOM_SHOW_NAME, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("itemzoom", "nei.options.zoom_name_color", "nei.options.zoom_name_color.tip", ZOOM_NAME_COLOR, Kind.COLOR, 0, 0));
    OPTIONS.add(new Option("transfer", "nei.options.wheel_transfer", "nei.options.wheel_transfer.tip", WHEEL_TRANSFER, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("transfer", "nei.options.wheel_transfer_invert", "nei.options.wheel_transfer_invert.tip", WHEEL_TRANSFER_INVERT, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("highlight", "nei.options.hud_enabled", "nei.options.hud_enabled.tip", HUD_ENABLED, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option("highlight", "nei.options.hud_x", "nei.options.hud_x.tip", HUD_X, Kind.INT, 0, 10000));
    OPTIONS.add(new Option("highlight", "nei.options.hud_y", "nei.options.hud_y.tip", HUD_Y, Kind.INT, 0, 10000));
    OPTIONS.add(new Option(null, "nei.options.hotkeys_help_text", "nei.options.hotkeys_help_text.tip", HOTKEYS_HELP_TEXT, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.load_list_before_world", "nei.options.load_list_before_world.tip", LOAD_LIST_BEFORE_WORLD, Kind.BOOL, 0, 0));
    OPTIONS.add(new Option(null, "nei.options.show_hotkeys", "nei.options.show_hotkeys.tip", SHOW_HOTKEYS, Kind.BOOL, 0, 0));
    layoutLikeNei();
    }


    /** The code of the game's language; {@code ClientHooks.setup} connects it (the unit tests have no game to ask). */
    public static java.util.function.Supplier<String> GAME_LANGUAGE = () -> "";

    /** Whether names are also searched by pinyin: as set, or with Auto when the game's language is a Chinese one. */
    public static boolean pinyinSearch() {
        final int mode = SEARCH_PINYIN.getAsInt();
        if (mode != 0) return mode == 1;
        final String language = GAME_LANGUAGE.get();
        return language.startsWith("zh_") || language.equals("lzh");
    }

    /**
     * NEI's Search Format button: Old Format sets the space mode to Space, the mod name, tooltip, id and tag modes to Always
     * and the subset mode to Prefix (with {@code %} and {@code @} swapped); Extended sets AND, Prefix for the mod name, Always
     * for tooltips, ids and tags, Prefix for subsets.
     */
    static void applySearchFormat() {
        final boolean old = SEARCH_OLD_FORMAT.getAsBoolean();
        SEARCH_SPACE_MODE.set(old ? 1 : 0);
        SEARCH_MOD_MODE.set(old ? 0 : 1);
        SEARCH_TOOLTIP_MODE.set(0);
        SEARCH_ID_MODE.set(0);
        SEARCH_TAG_MODE.set(0);
        SEARCH_SUBSET_MODE.set(1);
        codechicken.nei.ItemList.refilter();
    }

    // ---- NEI's option tree ----

    private static Option original(List<Option> old, Cfg.ConfigValue<?> value) {
        for (Option o : old) if (o.value() == value) return o;
        return null;
    }

    /** Puts an option on a page with NEI's label and button texts ({@code on} / {@code off} for a yes-no option, or null). */
    private static void put(List<Option> old, String path, Cfg.ConfigValue<?> value, String label, String on, String off) {
        put(old, path, value, label, on, off, null);
    }

    private static void put(List<Option> old, String path, Cfg.ConfigValue<?> value, String label, String on, String off,
            Kind kind) {
        final Option o = original(old, value);
        if (o == null) return;
        old.remove(o);
        OPTIONS.add(new Option(path, label, o.tipKey(), value, kind != null ? kind : o.kind(), o.min(), o.max()));
        if (on != null) BOOL_TEXT.put(value, new String[] { on, off });
    }

    /** A row of an option that has no old entry: NEI's label, {@code on} / {@code off} for a yes-no button (or null). */
    private static void row(String path, String label, String tip, Cfg.ConfigValue<?> value, Kind kind, int min, int max,
            String on, String off) {
        OPTIONS.add(new Option(path, label, tip, value, kind, min, max));
        if (on != null) BOOL_TEXT.put(value, new String[] { on, off });
    }

    private static void bool(String path, String label, String tip, Cfg.BooleanValue value, String on, String off) {
        row(path, label, tip, value, Kind.BOOL, 0, 0, on, off);
    }

    private static void choice(String path, String label, String tip, Cfg.IntValue value, String... names) {
        CHOICES.put(value, names);
        row(path, label, tip, value, Kind.CHOICE, 0, names.length - 1, null, null);
    }

    private static void number(String path, String label, String tip, Cfg.IntValue value, int min, int max) {
        row(path, label, tip, value, Kind.INT, min, max, null, null);
    }

    private static void text(String path, String label, String tip, Cfg.StringValue value) {
        row(path, label, tip, value, Kind.TEXT, 0, 0, null, null);
    }

    private static void color(String path, String label, String tip, Cfg.StringValue value) {
        row(path, label, tip, value, Kind.COLOR, 0, 0, null, null);
    }

    /**
     * A row for an NEI option NEI Rewrite has no feature for: shown greyed out, with NEI's default as its text, so the
     * options screen can be compared with NEI's page by page. {@code label}, {@code text} and {@code tip} are language keys; {@code text} is what the button (or field) says.
     */
    private static void stub(String path, String label, String text, String tip) {
        stub(path, label, text, tip, Kind.STUB, 0);
    }

    /** A greyed out text field; {@code max} is the biggest number it takes (0 for a text). */
    private static void stubField(String path, String label, String text, String tip, int max) {
        stub(path, label, text, tip, Kind.STUB_FIELD, max);
    }

    private static void stub(String path, String label, String text, String tip, Kind kind, int max) {
        final Option o = new Option(path, label, tip, null, kind, 0, max);
        OPTIONS.add(o);
        STUB_TEXT.put(o, text);
    }

    /**
     * Arranges the options as NEI's options screen does: Inventory, World, Commands and Tools on the first screen, the pages
     * inside them in the order NEI adds them, NEI's labels and button texts ({@code nei.options.*} of its lang file). An option
     * NEI has and NEI Rewrite has no feature for is a greyed out row ({@link #stub}). Options NEI does not have sit at the end
     * of the page they belong to. Left out on purpose: Item IDs, Grid Rendering Cache Mode / FPS, Optimize computation for GUI
     * overlap, Item Untranslator.
     */
    private static void layoutLikeNei() {
        final List<Option> old = new ArrayList<>(OPTIONS);
        OPTIONS.clear();
        SECTIONS.clear();
        SECTIONS.put("inventory", "nei.options.section.inventory");
        SECTIONS.put("inventory.itemsort", "nei.options.section.inventory_itemsort");
        SECTIONS.put("inventory.search", "nei.options.section.inventory_search");
        SECTIONS.put("inventory.bookmarks", "nei.options.section.inventory_bookmarks");
        SECTIONS.put("inventory.guirecipe", "nei.options.section.inventory_guirecipe");
        SECTIONS.put("inventory.subsets", "nei.options.section.inventory_subsets");
        SECTIONS.put("inventory.history", "nei.options.section.inventory_history");
        SECTIONS.put("inventory.craftables", "nei.options.section.inventory_craftables");
        SECTIONS.put("inventory.collapsibleItems", "nei.options.section.inventory_collapsibleitems");
        SECTIONS.put("inventory.itemzoom", "nei.options.section.inventory_itemzoom");
        SECTIONS.put("inventory.favorites", "nei.options.section.inventory_favorites");
        SECTIONS.put("inventory.tooltip", "nei.options.section.inventory_tooltip");
        SECTIONS.put("world", "nei.options.section.world");
        SECTIONS.put("world.highlight_tips", "nei.options.section.world_highlight_tips");
        SECTIONS.put("world.panels", "nei.options.section.world_panels");
        SECTIONS.put("world.presets", "nei.options.section.world_presets");
        SECTIONS.put("world.overlays", "nei.options.section.world_overlays");
        SECTIONS.put("command", "nei.options.section.command");
        SECTIONS.put("tools", "nei.options.section.tools");
        SECTIONS.put("tools.dump", "nei.options.section.tools_dump");

        final String inv = "inventory";
        put(old, inv, PANEL_ENABLED, "nei.options.panel_enabled", "nei.options.value.nei_enabled", "nei.options.value.nei_disabled");
        old.remove(original(old, CHEAT_ENABLED));
        old.remove(original(old, TOOLBAR_IN_SURVIVAL));
        OPTIONS.add(new Option(inv, "", "nei.options.cheat_mode.tip", CHEAT_ENABLED, Kind.MODE, 0, 0));
        SET_ITEMS.put(UTILITIES, new String[][] { { "time", "nei.options.value.time" }, { "rain", "nei.options.value.rain" }, { "heal", "nei.options.value.heal" },
                { "delete", "nei.options.value.delete" }, { "magnet", "nei.options.value.magnet" }, { "gamemode", "nei.options.value.gamemode" }, { "enchant", "nei.options.value.enchanting" },
                { "potion", "nei.options.value.potions" }, { "item", "nei.options.value.items" } });
        SET_ITEMS.put(GAMEMODES, new String[][] { { "creative", "nei.options.value.creative" }, { "creative+", "nei.options.value.creativeplus" },
                { "adventure", "nei.options.value.adventure" } });
        OPTIONS.add(new Option(inv, "nei.options.utilities", "nei.options.utilities.tip", UTILITIES, Kind.SET, 0, 0));
        OPTIONS.add(new Option(inv, "nei.options.gamemodes", "nei.options.gamemodes.tip", GAMEMODES, Kind.SET, 0, 0));
        bool(inv, "nei.options.show_non_item_ingredients", "nei.options.show_non_item_ingredients.tip", SHOW_NON_ITEM_INGREDIENTS,
                "nei.options.value.yes", "nei.options.value.no");
        AFTER_CHANGE.put(SHOW_NON_ITEM_INGREDIENTS, () -> codechicken.nei.ItemList.carriersChanged());
        OPTIONS.add(new Option("inventory.itemsort", "", "", null, Kind.BOOL, 0, 0)); // the sorter page, after the modes

        final String search = "inventory.search";
        bool(search, "nei.options.search_centered", "nei.options.search_centered.tip", SEARCH_CENTERED, "nei.options.value.center", "nei.options.value.right");
        bool(search, "nei.options.search_hide_until", "nei.options.search_hide_until.tip", SEARCH_HIDE_UNTIL, "nei.options.value.yes", "nei.options.value.no");
        AFTER_CHANGE.put(SEARCH_HIDE_UNTIL, () -> codechicken.nei.ItemList.refilter());
        choice(search, "nei.options.search_autofocus", "nei.options.search_autofocus.tip", SEARCH_AUTOFOCUS, "nei.options.value.no", "nei.options.value.yes", "nei.options.value.extended");
        put(old, search, SEARCH_PATTERN_MODE, "nei.options.search_pattern_mode", null, null);
        put(old, search, SEARCH_QUOTE_DROP, "nei.options.search_quote_drop", null, null);
        bool(search, "nei.options.search_old_format", "nei.options.search_old_format.tip", SEARCH_OLD_FORMAT, "nei.options.value.old_format", "nei.options.value.extended");
        AFTER_CHANGE.put(SEARCH_OLD_FORMAT, NEIConfig::applySearchFormat);
        put(old, search, SEARCH_SPACE_MODE, "nei.options.search_space_mode", null, null);
        put(old, search, SEARCH_MOD_MODE, "nei.options.search_mod_mode", null, null);
        put(old, search, SEARCH_TOOLTIP_MODE, "nei.options.search_tooltip_mode", null, null);
        put(old, search, SEARCH_ID_MODE, "nei.options.search_id_mode", null, null);
        put(old, search, SEARCH_TAG_MODE, "nei.options.search_tag_mode", null, null); // NEI: OreDict Search
        put(old, search, SEARCH_SUBSET_MODE, "nei.options.search_subset_mode", null, null);
        choice(search, "nei.options.search_pinyin", "nei.options.search_pinyin.tip", SEARCH_PINYIN, "nei.options.value.auto", "nei.options.value.yes", "nei.options.value.no");
        AFTER_CHANGE.put(SEARCH_PINYIN, () -> codechicken.nei.ItemList.refilter());
        put(old, search, SYNC_TERMINAL_SEARCH, "nei.options.sync_terminal_search", null, null);
        for (Cfg.ConfigValue<?> v : List.of(SEARCH_SPACE_MODE, SEARCH_MOD_MODE, SEARCH_TOOLTIP_MODE, SEARCH_ID_MODE,
                SEARCH_TAG_MODE, SEARCH_SUBSET_MODE)) {
            DISABLED_WHEN.put(v, SEARCH_OLD_FORMAT::getAsBoolean); // NEI: only with the extended format
        }

        final String bookmarks = "inventory.bookmarks";
        bool(bookmarks, "nei.options.bookmarks_enabled", "nei.options.bookmarks_enabled.tip", BOOKMARKS_ENABLED, "nei.options.value.visible", "nei.options.value.hidden");
        put(old, bookmarks, BOOKMARKS_WORLD, "nei.options.bookmarks_world", null, null);
        bool(bookmarks, "nei.options.highlight_chain_items", "nei.options.highlight_chain_items.tip", HIGHLIGHT_CHAIN_ITEMS, "nei.options.value.yes", "nei.options.value.no");
        color(bookmarks, "nei.options.highlight_chain_color", "nei.options.highlight_chain_color.tip", HIGHLIGHT_CHAIN_COLOR);
        bool(bookmarks, "nei.options.bookmarks_animation", "nei.options.bookmarks_animation.tip", BOOKMARKS_ANIMATION, "nei.options.value.yes", "nei.options.value.no");
        choice(bookmarks, "nei.options.bookmark_recipe_tooltips", "nei.options.bookmark_recipe_tooltips.tip", BOOKMARK_RECIPE_TOOLTIPS, "nei.options.value.none", "nei.options.value.in_horizontal_view", "nei.options.value.in_vertical_view", "nei.options.value.always");
        choice(bookmarks, "nei.options.bookmark_marker", "nei.options.bookmark_marker.tip", BOOKMARK_MARKER, "nei.options.value.none", "nei.options.value.text", "nei.options.value.background");
        number(bookmarks, "nei.options.bookmark_vertical_rows", "nei.options.bookmark_vertical_rows.tip", BOOKMARK_VERTICAL_ROWS, 0, 50);
        color(bookmarks, "nei.options.bookmark_marker_color", "nei.options.bookmark_marker_color.tip", BOOKMARK_MARKER_COLOR);
        bool(bookmarks, "nei.options.bookmark_handler_icon", "nei.options.bookmark_handler_icon.tip", BOOKMARK_HANDLER_ICON, "nei.options.value.yes", "nei.options.value.no");
        put(old, bookmarks, IGNORE_POTION_OVERLAP, "nei.options.ignore_potion_overlap", null, null);
        put(old, bookmarks, MOVE_SIDEBAR_BUTTONS, "nei.options.move_sidebar", null, null);
        bool(bookmarks, "nei.options.bookmark_items_with_recipe", "nei.options.bookmark_items_with_recipe.tip", BOOKMARK_ITEMS_WITH_RECIPE, "nei.options.value.yes", "nei.options.value.no");
        bool(bookmarks, "nei.options.bookmark_recipe_with_count", "nei.options.bookmark_recipe_with_count.tip", BOOKMARK_RECIPE_WITH_COUNT, "nei.options.value.yes", "nei.options.value.no");
        bool(bookmarks, "nei.options.tree_zoom_no_ctrl", "nei.options.tree_zoom_no_ctrl.tip", TREE_ZOOM_NO_CTRL, "nei.options.value.yes", "nei.options.value.no");

        final String recipe = "inventory.guirecipe";
        bool(recipe, "nei.options.recipe_jei_tabs", "nei.options.recipe_jei_tabs.tip", RECIPE_JEI_TABS, "nei.options.value.yes", "nei.options.value.no_weirdo");
        choice(recipe, "nei.options.recipe_catalysts", "nei.options.recipe_catalysts.tip", RECIPE_CATALYSTS, "nei.options.value.none", "nei.options.value.grid", "nei.options.value.scroll");
        bool(recipe, "nei.options.recipe_cycled_tooltip", "nei.options.recipe_cycled_tooltip.tip", RECIPE_CYCLED_TOOLTIP, "nei.options.value.show", "nei.options.value.hide");
        bool(recipe, "nei.options.recipe_creative_tabs", "nei.options.recipe_creative_tabs.tip", RECIPE_CREATIVE_TABS, "nei.options.value.creative", "nei.options.value.jei");
        put(old, recipe, PRESENCE_OVERLAY, "nei.options.presence_overlay", null, null);
        put(old, recipe, PRESENCE_HIGHLIGHT_PRESENT, "nei.options.presence_highlight_present", null, null);
        choice(recipe, "nei.options.presence_icon_position", "nei.options.presence_icon_position.tip", PRESENCE_ICON_POSITION, "nei.options.value.top_left", "nei.options.value.top_right", "nei.options.value.bottom_left", "nei.options.value.bottom_right", "nei.options.value.center_pos");
        bool(recipe, "nei.options.recipe_infinite_scroll", "nei.options.recipe_infinite_scroll.tip", RECIPE_INFINITE_SCROLL, "nei.options.value.yes", "nei.options.value.no");
        number(recipe, "nei.options.recipe_max_height", "nei.options.recipe_max_height.tip", RECIPE_MAX_HEIGHT, 166, 4000);
        bool(recipe, "nei.options.recipe_shift_overlay", "nei.options.recipe_shift_overlay.tip", RECIPE_SHIFT_OVERLAY, "nei.options.value.yes", "nei.options.value.no");
        bool(recipe, "nei.options.recipe_scroll_pages", "nei.options.recipe_scroll_pages.tip", RECIPE_SCROLL_PAGES, "nei.options.value.enabled", "nei.options.value.disabled");
        bool(recipe, "nei.options.recipe_freeze_cycle", "nei.options.recipe_freeze_cycle.tip", RECIPE_FREEZE_CYCLE, "nei.options.value.yes", "nei.options.value.no");
        bool(recipe, "nei.options.recipe_handler_info", "nei.options.recipe_handler_info.tip", RECIPE_HANDLER_INFO, "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, recipe, FLUID_MB_ONLY, "nei.options.fluid_mb_only", null, null);

        put(old, "inventory.subsets", SUBSETS_ENABLED, "nei.options.subsets_enabled", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, "inventory.subsets", SUBSETS_ON_TOP, "nei.options.subsets_on_top", "nei.options.value.top", "nei.options.value.bottom");

        final String history = "inventory.history";
        put(old, history, HISTORY_ENABLED, "nei.options.history_enabled", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, history, HISTORY_COLOR, "nei.options.history_color", null, null);
        put(old, history, HISTORY_ROWS, "nei.options.history_rows", null, null);
        put(old, history, HISTORY_WORLD, "nei.options.history_world", null, null);
        put(old, history, HISTORY_SAVE, "nei.options.history_save", "nei.options.value.enabled", "nei.options.value.disabled");

        final String craft = "inventory.craftables";
        put(old, craft, CRAFTABLES_ENABLED, "nei.options.craftables_enabled", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, craft, CRAFTABLES_COLOR, "nei.options.craftables_color", null, null);
        put(old, craft, CRAFTABLES_ROWS, "nei.options.craftables_rows", null, null);
        put(old, craft, CRAFTABLES_FAVORITES_ONLY, "nei.options.craftables_favorites_only", null, null);

        final String collapse = "inventory.collapsibleItems";
        put(old, collapse, COLLAPSIBLE_ENABLED, "nei.options.collapsible_enabled", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, collapse, COLLAPSIBLE_CUSTOM_NAME, "nei.options.collapsible_custom_name", null, null);
        put(old, collapse, COLLAPSIBLE_EXPANDED_COLOR, "nei.options.collapsible_expanded_color", null, null);
        put(old, collapse, COLLAPSIBLE_COLLAPSED_COLOR, "nei.options.collapsible_collapsed_color", null, null);

        // the Collapsible Groups mod's own editor, from the same page
        final Option groupsEditor = new Option(collapse, "nei.options.collapsible_groups_editor",
                "nei.options.collapsible_groups_editor.tip", null, Kind.ACTION, 0, 0);
        OPTIONS.add(groupsEditor);
        STUB_TEXT.put(groupsEditor, "nei.options.value.open");
        NEEDS_MOD.put(groupsEditor, "collapsible_groups");
        ACTIONS.put(groupsEditor, () -> codechicken.nei.client.CgEditor.open());

        final String zoom = "inventory.itemzoom";
        put(old, zoom, ZOOM_ENABLED, "nei.options.zoom_enabled", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, zoom, ZOOM_NEI_ONLY, "nei.options.zoom_nei_only", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, zoom, ZOOM_ONLY_SOLID, "nei.options.zoom_only_solid", "nei.options.value.enabled", "nei.options.value.disabled");
        CHOICES.put(ZOOM_SIDE, new String[] { "nei.options.value.auto", "nei.options.value.left", "nei.options.value.right" });
        put(old, zoom, ZOOM_SIDE, "nei.options.zoom_side", null, null, Kind.CHOICE);
        put(old, zoom, ZOOM_HELP, "nei.options.zoom_help", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, zoom, ZOOM_AMOUNT, "nei.options.zoom_amount", null, null);
        put(old, zoom, ZOOM_SHOW_NAME, "nei.options.zoom_show_name", "nei.options.value.show", "nei.options.value.hide");
        put(old, zoom, ZOOM_NAME_COLOR, "nei.options.zoom_name_color", null, null);

        // NEI adds the favorites page after the item zoom page
        final String fav = "inventory.favorites";
        bool(fav, "nei.options.favorites_enabled", "nei.options.favorites_enabled.tip", FAVORITES_ENABLED, "nei.options.value.visible", "nei.options.value.hidden");
        put(old, fav, FAVORITES_WORLD, "nei.options.favorites_world", null, null);
        bool(fav, "nei.options.favorite_tooltip_panel", "nei.options.favorite_tooltip_panel.tip", FAVORITE_TOOLTIP_PANEL, "nei.options.value.yes", "nei.options.value.no");
        bool(fav, "nei.options.favorite_tooltip_gui", "nei.options.favorite_tooltip_gui.tip", FAVORITE_TOOLTIP_GUI, "nei.options.value.yes", "nei.options.value.no");
        bool(fav, "nei.options.favorite_generate", "nei.options.favorite_generate.tip", FAVORITE_GENERATE, "nei.options.value.yes", "nei.options.value.no");
        number(fav, "nei.options.favorite_depth", "nei.options.favorite_depth.tip", FAVORITE_DEPTH, 0, 100);
        put(old, fav, FAVORITE_ANY_RESULT, "nei.options.favorite_any_result", null, null);
        put(old, fav, FAVORITE_WHEEL, "nei.options.favorite_wheel", null, null);

        final String tooltip = "inventory.tooltip";
        bool(tooltip, "nei.options.fluid_temperature", "nei.options.fluid_temperature.tip", FLUID_TEMPERATURE, "nei.options.value.yes", "nei.options.value.no");
        bool(tooltip, "nei.options.fluid_state", "nei.options.fluid_state.tip", FLUID_STATE, "nei.options.value.yes", "nei.options.value.no");

        // then the plain options, in NEI's order. NEI's wheel options read "Disable ..." (False = on); ours is the positive
        // form of the same key, so the texts are swapped and the screen reads like NEI's
        number(inv, "nei.options.item_panel_scale", "nei.options.item_panel_scale.tip", ITEM_PANEL_SCALE, 1, 1000);
        put(old, inv, WHEEL_TRANSFER, "nei.options.wheel_transfer", "nei.options.value.false", "nei.options.value.true");
        put(old, inv, WHEEL_TRANSFER_INVERT, "nei.options.wheel_transfer_invert", "nei.options.value.true", "nei.options.value.false");
        put(old, inv, HOTKEYS_HELP_TEXT, "nei.options.hotkeys_help_text", null, null);
        put(old, inv, LOAD_LIST_BEFORE_WORLD, "nei.options.load_list_before_world", null, null);
        put(old, inv, SHOW_HOTKEYS, "nei.options.show_hotkeys", null, null);
        put(old, inv, QUANTITY_SHOW, "nei.options.quantity_show", null, null);
        old.remove(original(old, QUANTITY)); // NEI has no such row: the field under the item list sets it
        put(old, inv, AUTOCRAFT, "nei.options.autocraft", "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, inv, UI_STYLE, "nei.options.ui_style", null, null);
        bool(inv, "nei.options.release_notice", "nei.options.release_notice.tip", RELEASE_NOTICE, "nei.options.value.shown", "nei.options.value.hidden");
        bool(inv, "nei.options.jei_notice", "nei.options.jei_notice.tip", JEI_NOTICE, "nei.options.value.shown", "nei.options.value.hidden");

        // the world page: Highlight Tooltips opens its own screen (drag the sample), Presets List opens the presets window
        OPTIONS.add(new Option("world.highlight_tips", "", "", null, Kind.BOOL, 0, 0));
        OPTIONS.add(new Option("world.panels", "", "", null, Kind.BOOL, 0, 0)); // opens NEI's GuiPanelSettings
        OPTIONS.add(new Option("world.presets", "", "", null, Kind.BOOL, 0, 0));
        bool("world.overlays", "nei.options.overlays_lock", "nei.options.overlays_lock.tip", OVERLAYS_LOCK, "nei.options.value.enabled", "nei.options.value.disabled");
        put(old, "world", MOB_RANGE, "nei.options.mob_range", null, null);
        number("world.overlays", "nei.options.mob_range_vertical", "nei.options.mob_range_vertical.tip", MOB_RANGE_VERTICAL, 4, 64);
        choice("world.overlays", "nei.options.mob_style", "nei.options.mob_style.tip", MOB_STYLE, "nei.options.value.x", "nei.options.value.connected", "nei.options.value.square");
        old.remove(original(old, HUD_ENABLED));
        old.remove(original(old, HUD_X));
        old.remove(original(old, HUD_Y));

        // NEI's Commands and Tools pages (a server's command, as NEI would send it, and 1.7.10 handler files)
        final String cmd = "command";
        text(cmd, "nei.options.command_gamemode", "nei.options.command_gamemode.tip", COMMAND_GAMEMODE);
        text(cmd, "nei.options.command_item", "nei.options.command_item.tip", COMMAND_ITEM);
        text(cmd, "nei.options.command_time", "nei.options.command_time.tip", COMMAND_TIME);
        text(cmd, "nei.options.command_rain", "nei.options.command_rain.tip", COMMAND_RAIN);
        text(cmd, "nei.options.command_heal", "nei.options.command_heal.tip", COMMAND_HEAL);
        stub("tools", "nei.options.load_handlers", "nei.options.value.jar", "nei.options.load_handlers.tip");
        stub("tools", "nei.options.load_catalysts", "nei.options.value.jar", "nei.options.load_catalysts.tip");
        bool("tools", "nei.options.jei_background_start", "nei.options.jei_background_start.tip_1_20_1", JEI_BACKGROUND_START, "nei.options.value.yes", "nei.options.value.no");
        number("tools", "nei.options.recipe_read_threads", "nei.options.recipe_read_threads.tip", RECIPE_READ_THREADS, 0, 64);
        bool("tools", "nei.options.recipe_cache", "nei.options.recipe_cache.tip", RECIPE_CACHE, "nei.options.value.yes", "nei.options.value.no");
        bool("tools", "nei.options.recipe_light_read", "nei.options.recipe_light_read.tip", RECIPE_LIGHT_READ, "nei.options.value.yes", "nei.options.value.no");
        final String dump = "tools.dump";
        for (String name : new String[] { "Item", "Block", "Potion", "Enchantment", "Biome", "Item Panel", "NEI Handlers" }) {
            final String id = "nei.options.dump." + name.toLowerCase().replace(' ', '_');
            final Option o = new Option(dump, id, id + ".tip", null, Kind.ACTION, 0, 0);
            OPTIONS.add(o);
            STUB_TEXT.put(o, "nei.options.value.dump");
            final Cfg.IntValue mode = name.equals("Item Panel") ? DUMP_ITEMPANEL_MODE : name.equals("NEI Handlers") ? DUMP_HANDLERS_MODE : null;
            if (mode != null) { // NEI's mode button (the ID dumps' Used / Free / All has no meaning without numeric ids)
                ACTION_MODES.put(o, mode);
                ACTION_MODE_NAMES.put(o, mode == DUMP_ITEMPANEL_MODE ? new String[] { "CSV", "NBT", "Json", "PNG" } : new String[] { "CSV", "Json" });
            }
            if (mode == DUMP_ITEMPANEL_MODE) ACTION_RES.put(o, DUMP_ICON_RES); // NEI's size button, shown in PNG mode
            ACTIONS.put(o, () -> {
                final int m = mode == null ? 0 : mode.getAsInt();
                if (mode == DUMP_ITEMPANEL_MODE && m == codechicken.nei.client.ItemIconDumper.PNG) {
                    codechicken.nei.client.ItemIconDumper.start(); // the icons are drawn on screen, not written as a file here
                    return;
                }
                codechicken.nei.client.Dumps.dump(name, dumpFile(name, m), m);
            });
        }

        // NEI's All Handler Recipes: Combined (left button) and Separate (the Dump button), after NEI Handlers
        final Option recipes = new Option(dump, "nei.options.dump.recipes",
                "nei.options.dump.recipes.tip",
                null, Kind.ACTION, 0, 0);
        OPTIONS.add(recipes);
        STUB_TEXT.put(recipes, "nei.options.value.separate");
        ACTION_LEFT_TEXT.put(recipes, "nei.options.value.combined");
        ACTIONS.put(recipes, () -> codechicken.nei.recipe.RecipeJsonWriter.dumpAll(true));
        ACTIONS_LEFT.put(recipes, () -> codechicken.nei.recipe.RecipeJsonWriter.dumpAll(false));

        // on the first screen, after Tools: the issue tracker
        final Option report = new Option(null, "nei.options.report_issues", "nei.options.report_issues.tip",
                null, Kind.ACTION, 0, 0);
        OPTIONS.add(report);
        STUB_TEXT.put(report, "nei.options.value.open_github");
        ACTIONS.put(report, () -> codechicken.nei.client.ReleaseNotice.openIssues()); // a lambda: the client class loads only when clicked

        // the in-game guide, when GuideME is installed
        final Option guide = new Option(null, "nei.options.open_guide", "nei.options.open_guide.tip", null, Kind.ACTION, 0, 0);
        OPTIONS.add(guide);
        STUB_TEXT.put(guide, "nei.options.value.open");
        NEEDS_MOD.put(guide, "guideme");
        ACTIONS.put(guide, () -> codechicken.nei.client.GuideOpen.open());

        // the settings code: copy every setting as one line of text, apply one someone sent
        final Option copyCode = new Option(null, "nei.options.code_copy", "nei.options.code_copy.tip", null, Kind.ACTION, 0, 0);
        OPTIONS.add(copyCode);
        STUB_TEXT.put(copyCode, "nei.options.value.copy");
        ACTIONS.put(copyCode, () -> codechicken.nei.client.SettingsShare.copy());
        final Option pasteCode = new Option(null, "nei.options.code_paste", "nei.options.code_paste.tip", null, Kind.ACTION, 0, 0);
        OPTIONS.add(pasteCode);
        STUB_TEXT.put(pasteCode, "nei.options.value.apply");
        ACTIONS.put(pasteCode, () -> codechicken.nei.client.SettingsShare.paste());

        for (Option o : old) { // an option added later and not placed above still shows up
            OPTIONS.add(new Option(inv, o.labelKey(), o.tipKey(), o.value(), o.kind(), o.min(), o.max()));
        }
    }

    /** A row a mod adds after NEI's own dumps ({@code API.addDataDump}); the returned runnable takes it away again. */
    public static synchronized Runnable addDump(String label, String tip, Runnable write) {
        final Option o = new Option("tools.dump", label, tip, null, Kind.ACTION, 0, 0);
        STUB_TEXT.put(o, "nei.options.value.dump");
        ACTIONS.put(o, write);
        if (!OPTIONS.contains(o)) {
            int at = OPTIONS.size();
            while (at > 0 && !"tools.dump".equals(OPTIONS.get(at - 1).section())) at--;
            OPTIONS.add(at, o);
        }
        return () -> {
            synchronized (NEIConfig.class) {
                if (ACTIONS.get(o) != write) return; // another dump took the name since
                OPTIONS.remove(o);
                ACTIONS.remove(o);
                STUB_TEXT.remove(o);
            }
        };
    }

    /** NEI's dump file names: the option's last name part plus .csv (item.csv, itempanel.csv, handlers.csv ...). */
    private static String dumpFile(String name, int mode) {
        return switch (name) {
            case "Item Panel" -> "itempanel" + (mode == 1 ? ".nbt" : mode == 2 ? ".json" : ".csv");
            case "NEI Handlers" -> "handlers" + (mode == 1 ? ".json" : ".csv");
            default -> name.toLowerCase() + ".csv";
        };
    }

    public static final Cfg.Spec SPEC = BUILDER.build();

    private static long dirtyAt;

    private NEIConfig() {}

    /**
     * NEI's {@code inventory.cheatmode}: 0 Recipe Mode (a click opens recipes), 1 Utility Mode (the toolbar with Delete and
     * Magnet), 2 Cheat Mode (a click gives the item, the whole toolbar). It is kept in the two settings that were there
     * before, so older config files still work: cheat = mode 2, toolbar in survival without cheat = mode 1.
     */
    public static int cheatMode() {
        return CHEAT_ENABLED.getAsBoolean() ? 2 : TOOLBAR_IN_SURVIVAL.getAsBoolean() ? 1 : 0;
    }

    public static void setCheatMode(int mode) {
        final int m = ((mode % 3) + 3) % 3;
        CHEAT_ENABLED.set(m == 2);
        TOOLBAR_IN_SURVIVAL.set(m >= 1);
        changed();
    }

    /** The entries of a comma separated setting, trimmed. */
    public static List<String> entries(Cfg.StringValue value) {
        final List<String> list = new ArrayList<>();
        for (String part : value.get().split(",")) {
            if (!part.isBlank()) list.add(part.trim());
        }
        return list;
    }

    /** NEI's {@code canPerformAction} for the toolbar features: Cheat Mode all of them, Utility Mode the chosen utilities. */
    public static boolean canPerform(String utility) {
        final int mode = cheatMode();
        return mode == 2 || mode == 1 && entries(UTILITIES).contains(utility);
    }

    private record CachedColor(String raw, int argb) {}

    private static final Map<Cfg.StringValue, CachedColor> COLOR_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /** A colour option as an ARGB int; a damaged value gives opaque white. */
    public static int color(Cfg.StringValue option) {
        final String s = option.get();
        if (s == null) return 0xFFFFFFFF;
        final CachedColor hit = COLOR_CACHE.get(option);
        if (hit != null && hit.raw() == s) return hit.argb();
        final int parsed = COLOR.matcher(s).matches() ? (int) Long.parseLong(s.substring(1), 16) : 0xFFFFFFFF;
        COLOR_CACHE.put(option, new CachedColor(s, parsed));
        return parsed;
    }

    /** Settings the keyboard and wheel change fast (zoom, quantity) are written to the file a moment after the last change. */
    public static void changed() {
        dirtyAt = System.currentTimeMillis();
    }

    /** Call every frame: writes the file once changes have stopped for half a second. */
    public static void flush() {
        if (dirtyAt != 0 && System.currentTimeMillis() - dirtyAt > 500) {
            dirtyAt = 0;
            try {
                SPEC.save();
            } catch (RuntimeException e) {
                NotEnoughItems.LOGGER.warn("Could not save the config: {}", e.toString());
            }
        }
    }
}
