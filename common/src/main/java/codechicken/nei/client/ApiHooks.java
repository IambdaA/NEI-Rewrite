package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import codechicken.nei.Bookmarks;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.api.BookmarkEffect;
import codechicken.nei.api.BookmarkGroupId;
import codechicken.nei.api.CraftingGrid;
import codechicken.nei.api.Hotkey;
import codechicken.nei.api.ItemAction;
import codechicken.nei.api.PanelAction;
import codechicken.nei.api.PullKey;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkLayout;
import codechicken.nei.recipe.CraftingBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * What mods registered through {@code codechicken.nei.api.API} that NEI's own code asks about while it runs: item zoom
 * switched off for a screen, other live screens, items to count as owned, the pull key, extra hotkey lines, scroll and
 * delete listeners. Code of a mod that throws is logged once and skipped. Client thread only.
 */
public final class ApiHooks {

    private ApiHooks() {}

    private static final Set<Object> WARNED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private static void failed(String what, Object from, Throwable e) {
        if (WARNED.add(from)) NotEnoughItems.LOGGER.warn("{} from {} failed: {}", what, from.getClass().getName(), e.toString());
    }

    private static <T> Runnable add(List<T> list, T value) {
        list.add(value);
        return () -> list.remove(value);
    }

    /** The screen the game shows now, or null. */
    static Screen current() {
        return Minecraft.getInstance().screen;
    }

    // ---- item zoom ----

    private static final List<Predicate<Screen>> NO_ZOOM = new CopyOnWriteArrayList<>();

    public static Runnable addNoZoom(Predicate<Screen> when) {
        return add(NO_ZOOM, when);
    }

    static boolean zoomOff(Screen screen) {
        for (Predicate<Screen> when : NO_ZOOM) {
            try {
                if (when.test(screen)) return true;
            } catch (RuntimeException | LinkageError e) {
                failed("An item zoom condition", when, e);
            }
        }
        return false;
    }

    // ---- live screens ----

    private static final List<Supplier<? extends Collection<? extends Screen>>> LIVE = new CopyOnWriteArrayList<>();

    public static Runnable addLiveScreens(Supplier<? extends Collection<? extends Screen>> screens) {
        return add(LIVE, screens);
    }

    /** The screens other mods keep running beside the game's own. */
    private static List<Screen> others() {
        if (LIVE.isEmpty()) return List.of();
        final List<Screen> out = new ArrayList<>();
        for (Supplier<? extends Collection<? extends Screen>> s : LIVE) {
            try {
                final Collection<? extends Screen> screens = s.get();
                if (screens != null) for (Screen screen : screens) if (screen != null) out.add(screen);
            } catch (RuntimeException | LinkageError e) {
                failed("The list of live screens", s, e);
            }
        }
        return out;
    }

    /** Whether this screen is the open one, or one a mod keeps running beside it. */
    static boolean live(Screen screen) {
        return screen != null && (current() == screen || others().contains(screen));
    }

    /** The open screen if it passes, else the first live screen of a mod that does, else null. */
    static Screen firstLive(Predicate<Screen> wanted) {
        final Screen open = current();
        if (open != null && wanted.test(open)) return open;
        for (Screen screen : others()) if (wanted.test(screen)) return screen;
        return null;
    }

    // ---- items that count as owned ----

    private static final List<Supplier<List<ItemStack>>> AVAILABLE = new CopyOnWriteArrayList<>();

    public static Runnable addAvailable(Supplier<List<ItemStack>> items) {
        return add(AVAILABLE, items);
    }

    /** What mods hold for the player outside the inventory. The stacks are the mods' own: read them, don't change them. */
    static List<ItemStack> available() {
        if (AVAILABLE.isEmpty()) return List.of();
        final List<ItemStack> out = new ArrayList<>();
        for (Supplier<List<ItemStack>> s : AVAILABLE) {
            try {
                final List<ItemStack> items = s.get();
                if (items != null) for (ItemStack stack : items) if (stack != null && !stack.isEmpty()) out.add(stack);
            } catch (RuntimeException | LinkageError e) {
                failed("The list of available items", s, e);
            }
        }
        return out;
    }

    /**
     * What the open container holds apart from the player's own inventory, by the crafting tree's rule: every slot the
     * player can take from, except crafting results. Nothing for the creative inventory, whose tabs are no storage.
     */
    static List<ItemStack> openStorage() {
        if (!(current() instanceof AbstractContainerScreen<?> screen) || screen instanceof CreativeModeInventoryScreen) return List.of();
        final var player = Minecraft.getInstance().player;
        final List<ItemStack> out = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            final ItemStack stack = slot.getItem();
            if (stack.isEmpty() || slot.container instanceof Inventory || slot instanceof ResultSlot
                    || player != null && !slot.mayPickup(player)) continue;
            out.add(stack);
        }
        return out;
    }

    // ---- bookmark groups ----

    /** The group whose strip (or page label, the default group) is at this point, or null. */
    static BookmarkGroupId groupAt(double x, double y) {
        if (!NEIClientEvents.bookmarksVisible()) return null;
        final int group = NEIClientEvents.BOOKMARKS.hoveredGroup(x, y);
        if (group >= 0) return new BookmarkGroupId(Bookmarks.activeIndex(), group);
        return NEIClientEvents.BOOKMARKS.overHeader(x, y) ? new BookmarkGroupId(Bookmarks.activeIndex(), BookmarkLayout.DEFAULT_GROUP) : null;
    }

    public static Optional<BookmarkGroupId> hoveredGroup() {
        final Screen screen = current();
        if (!NEIClientEvents.active(screen) || NEIClientEvents.peekTree(screen) != null) return Optional.empty();
        return Optional.ofNullable(groupAt(NEIClientEvents.lastMouseX, NEIClientEvents.lastMouseY));
    }

    private static final List<PullKey> PULL = new CopyOnWriteArrayList<>();

    public static Runnable addPullKey(PullKey handler) {
        return add(PULL, handler);
    }

    /** Whether a mod took the pull key over the group under the mouse. */
    static boolean pulled(Screen screen, boolean missingOnly) {
        if (PULL.isEmpty()) return false;
        final BookmarkGroupId group = groupAt(NEIClientEvents.lastMouseX, NEIClientEvents.lastMouseY);
        if (group == null) return false;
        for (PullKey handler : PULL) {
            try {
                if (handler.onPull(screen, group, missingOnly)) return true;
            } catch (RuntimeException | LinkageError e) {
                failed("A pull key handler", handler, e);
            }
        }
        return false;
    }

    private static final List<Function<BookmarkGroupId, List<Hotkey>>> GROUP_KEYS = new CopyOnWriteArrayList<>();

    public static Runnable addGroupHotkeys(Function<BookmarkGroupId, List<Hotkey>> lines) {
        return add(GROUP_KEYS, lines);
    }

    /** {@code API.getHotkeys}. */
    public static List<Hotkey> hotkeys() {
        return HotkeyHelp.hotkeys();
    }

    /** The lines mods add to the hotkey list of the group at this point. */
    static List<Hotkey> groupHotkeys(double x, double y) {
        if (GROUP_KEYS.isEmpty()) return List.of();
        final BookmarkGroupId group = groupAt(x, y);
        if (group == null) return List.of();
        final List<Hotkey> out = new ArrayList<>();
        for (Function<BookmarkGroupId, List<Hotkey>> lines : GROUP_KEYS) {
            try {
                final List<Hotkey> more = lines.apply(group);
                if (more != null) for (Hotkey line : more) if (line != null) out.add(line);
            } catch (RuntimeException | LinkageError e) {
                failed("Group hotkey lines", lines, e);
            }
        }
        return out;
    }

    // ---- the crafting tree ----

    /** The group the open crafting tree shows. */
    public static Optional<BookmarkGroupId> treeGroup() {
        final CraftingTreeOverlay tree = NEIClientEvents.peekTree(current());
        if (tree == null) return Optional.empty();
        final List<BookmarkGrid> pages = Bookmarks.pages();
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i) == tree.grid()) return Optional.of(new BookmarkGroupId(i, tree.groupId()));
        }
        return Optional.empty();
    }

    /** Works the open crafting tree out again. False when none is open. */
    public static boolean refreshTree() {
        final CraftingTreeOverlay tree = NEIClientEvents.peekTree(current());
        if (tree == null) return false;
        tree.refresh();
        return true;
    }

    // ---- scroll and delete ----

    private static final List<Consumer<PanelAction>> ACTIONS = new CopyOnWriteArrayList<>();

    public static Runnable onAction(Consumer<PanelAction> listener) {
        return add(ACTIONS, listener);
    }

    static void did(PanelAction action) {
        for (Consumer<PanelAction> listener : ACTIONS) {
            try {
                listener.accept(action);
            } catch (RuntimeException | LinkageError e) {
                failed("A panel action listener", listener, e);
            }
        }
    }

    // ---- crafting grids of other mods ----

    private static final List<Function<AbstractContainerMenu, CraftingGrid>> GRIDS = new CopyOnWriteArrayList<>();

    public static Runnable addCraftingGrid(Function<AbstractContainerMenu, CraftingGrid> grid) {
        return add(GRIDS, grid);
    }

    /** The grid a mod declared for this menu, or null. One that does not fit the menu's slots is left out. */
    static CraftingBridge.Grid craftingGrid(AbstractContainerMenu menu) {
        for (Function<AbstractContainerMenu, CraftingGrid> provider : GRIDS) {
            try {
                final CraftingGrid g = provider.apply(menu);
                if (g == null) continue;
                final int slots = menu.slots.size();
                if (g.width() < 1 || g.height() < 1 || g.first() < 0 || g.result() < 0 || g.result() >= slots
                        || g.first() + (long) g.width() * g.height() > slots) {
                    failed("A crafting grid", provider, new IllegalArgumentException(g + " does not fit " + slots + " slots"));
                    continue;
                }
                return CraftingBridge.Grid.rows(g.result(), g.first(), g.width(), g.height());
            } catch (RuntimeException | LinkageError e) {
                failed("A crafting grid", provider, e);
            }
        }
        return null;
    }

    // ---- effects over new bookmarks ----

    private static final List<BookmarkEffect> EFFECTS = new CopyOnWriteArrayList<>();

    public static Runnable addBookmarkEffect(BookmarkEffect effect) {
        return add(EFFECTS, effect);
    }

    static boolean hasBookmarkEffects() {
        return !EFFECTS.isEmpty();
    }

    static void drawBookmarkEffects(net.minecraft.client.gui.GuiGraphics g, ItemStack stack, int x, int y, int size, long age) {
        for (BookmarkEffect effect : EFFECTS) {
            g.pose().pushPose();
            g.pose().translate(0f, 0f, Gfx.TEXT_Z + 1); // over the items and their amounts, under the tooltips
            try {
                effect.draw(g, stack, x, y, size, age);
            } catch (RuntimeException | LinkageError e) {
                failed("A bookmark effect", effect, e);
            } finally {
                g.pose().popPose();
            }
        }
    }

    // ---- give, copy and favorite ----

    private static final List<Consumer<ItemAction>> ITEM_ACTIONS = new CopyOnWriteArrayList<>();

    public static Runnable onItemAction(Consumer<ItemAction> listener) {
        return add(ITEM_ACTIONS, listener);
    }

    public static void did(ItemAction.Type type, ItemStack stack) {
        for (Consumer<ItemAction> listener : ITEM_ACTIONS) {
            try {
                listener.accept(new ItemAction(type, stack.copy()));
            } catch (RuntimeException | LinkageError e) {
                failed("An item action listener", listener, e);
            }
        }
    }
}
