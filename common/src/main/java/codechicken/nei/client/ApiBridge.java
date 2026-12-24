package codechicken.nei.client;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import codechicken.nei.Bookmarks;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.api.BookmarkGroup;
import codechicken.nei.api.RecipeButton;
import codechicken.nei.api.RecipeId;
import codechicken.nei.api.RecipeInfo;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.ChainMath;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.recipe.RecipeIndex;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * What {@code codechicken.nei.api.API} does with recipes, recipe buttons and bookmarks. The API class only forwards here:
 * recipe ids are {@link RecipeBookmarks#key} (the key the bookmarks and favorites save), the open recipe window is the
 * one the JEI bridge reads through {@link ViewerCalls}, and the bookmarks are read from {@link Bookmarks} as they are.
 * Client thread only.
 */
public final class ApiBridge {

    private ApiBridge() {}

    // ---- recipe ids and views ----

    /** The id of a recipe: its key plus the registry id of its first result. */
    public static RecipeId idOf(RecipeView view) {
        final List<BookmarkGrid.RecipeItem> results = RecipeBookmarks.results(view, null);
        return new RecipeId(results.isEmpty() ? "" : results.get(0).id(), RecipeBookmarks.key(view));
    }

    private static final Map<RecipeView, RecipeInfo> INFOS = new IdentityHashMap<>();
    private static int infosRevision = -1;

    /** The read-only view of a recipe. Kept per recipe until the recipes reload, so asking every frame is cheap. */
    public static RecipeInfo info(RecipeView view) {
        if (infosRevision != RecipeIndex.revision() || INFOS.size() > 2000) {
            INFOS.clear();
            infosRevision = RecipeIndex.revision();
        }
        return INFOS.computeIfAbsent(view, ApiBridge::makeInfo);
    }

    private static RecipeInfo makeInfo(RecipeView view) {
        final List<List<ItemStack>> inputs = new ArrayList<>();
        final List<ItemStack> outputs = new ArrayList<>();
        final List<RecipeInfo.Fact> inputFacts = new ArrayList<>();
        final List<RecipeInfo.Fact> outputFacts = new ArrayList<>();
        for (SlotView slot : view.slots()) {
            if (slot.options().isEmpty()) continue;
            final RecipeInfo.Fact fact = new RecipeInfo.Fact(slot.output() ? slot.chance() : 1f, slot.consumed(), slot.remainder().copy());
            if (slot.output()) {
                outputs.add(slot.options().get(0).copy());
                outputFacts.add(fact);
            } else {
                inputFacts.add(fact);
                final List<ItemStack> options = new ArrayList<>();
                for (ItemStack s : slot.options()) options.add(s.copy());
                inputs.add(List.copyOf(options));
            }
        }
        final List<ItemStack> catalysts = new ArrayList<>();
        for (ItemStack s : view.stations()) catalysts.add(s.copy());
        if (catalysts.isEmpty() && !view.station().isEmpty()) catalysts.add(view.station().copy());
        if (catalysts.isEmpty()) for (ItemStack s : codechicken.nei.api.API.catalystsFor(view.title())) catalysts.add(s.copy());
        return new RecipeInfo(idOf(view), RecipeView.displayTitle(view.title()), List.copyOf(inputs), List.copyOf(outputs),
                List.copyOf(catalysts), List.copyOf(inputFacts), List.copyOf(outputFacts),
                // JEI's crafting recipes that NEI has no view of its own for go into NEI's two crafting tabs
                view.crafting() != RecipeView.Crafting.NONE || view.title().equals("Shaped Crafting") || view.title().equals("Shapeless Crafting"));
    }

    /** The recipe with this id, or null when it is gone or the recipes are not loaded yet. */
    public static RecipeView find(RecipeId id) {
        if (!id.item().isEmpty()) {
            final RecipeView quick = RecipeBookmarks.resolve(id.item(), id.key());
            if (quick != null) return quick;
        }
        // no result to start from (or it moved): look through every recipe
        for (RecipeView v : RecipeIndex.allViews()) if (RecipeBookmarks.key(v).equals(id.key())) return v;
        return null;
    }

    /** The recipe with this id as {@code API.findRecipe} gives it: empty when it is gone or the recipes are not loaded yet. */
    public static Optional<RecipeInfo> findRecipe(RecipeId id) {
        if (!RecipeIndex.ready()) return Optional.empty();
        final RecipeView view = find(id);
        return view == null ? Optional.empty() : Optional.of(info(view));
    }

    /** True when more than one recipe of the id's result has the id's key (two recipes NEI cannot tell apart). */
    static boolean ambiguous(RecipeId id) {
        if (id.item().isEmpty()) return false;
        final ItemEntry entry = codechicken.nei.ItemList.find(id.item());
        if (entry == null) return false;
        int found = 0;
        for (RecipeView v : RecipeIndex.recipesFor(entry.stack.getItem())) {
            if (RecipeBookmarks.key(v).equals(id.key()) && ++found > 1) return true;
        }
        return false;
    }

    /** The input slots of a recipe in the order of {@link RecipeInfo#inputs()}. */
    static List<SlotView> inputSlots(RecipeView view) {
        final List<SlotView> out = new ArrayList<>();
        for (SlotView slot : view.slots()) if (!slot.output() && !slot.options().isEmpty()) out.add(slot);
        return out;
    }

    /**
     * Which alternative each input of the recipe shows now: in the open recipe window, what it shows (its clock for NEI's
     * grid, the JEI layout's slots for the rest); elsewhere, what NEI's one second cycle shows at this moment.
     */
    public static codechicken.nei.api.RecipeSelection currentSelection(RecipeInfo recipe) {
        if (recipe == null || !RecipeIndex.ready()) return codechicken.nei.api.RecipeSelection.FIRST;
        final RecipeView view = find(recipe.id());
        if (view == null) return codechicken.nei.api.RecipeSelection.FIRST;
        final List<SlotView> inputs = inputSlots(view);
        final int[] picks = new int[inputs.size()];
        final List<ItemStack> shown;
        if (view.drawn() != null) {
            final List<List<ItemStack>> lists = new ArrayList<>(inputs.size());
            for (SlotView s : inputs) lists.add(s.options());
            RecipeOverlay.unfocus(view.drawn());
            shown = view.drawn().shown(lists);
        } else {
            shown = null;
        }
        final RecipeOverlay open = ViewerCalls.recipeWindow();
        final Long peeked = open == null ? null : open.clockPeek(view);
        final long clock = peeked != null ? peeked : System.currentTimeMillis();
        for (int i = 0; i < inputs.size(); i++) {
            final List<ItemStack> options = inputs.get(i).options();
            if (options.size() < 2) continue;
            if (shown != null) {
                final ItemStack now = shown.get(i);
                if (now.isEmpty()) continue;
                final String id = codechicken.nei.item.FluidDisplay.idOf(now);
                for (int o = 0; o < options.size(); o++) {
                    if (codechicken.nei.item.FluidDisplay.idOf(options.get(o)).equals(id)) {
                        picks[i] = o;
                        break;
                    }
                }
            } else {
                picks[i] = (int) ((clock / 1000) % options.size()); // RecipeOverlay.current
            }
        }
        return codechicken.nei.api.RecipeSelection.of(picks);
    }

    /** {@code API.createRecipeDrawing}. */
    public static codechicken.nei.api.RecipeDrawing createDrawing(RecipeId id, codechicken.nei.api.RecipeSelection selection) {
        return new RecipeDrawingImpl(id, selection);
    }

    /** Opens the recipe window on exactly this recipe. False when the recipe no longer exists or no screen can show it. */
    public static boolean openRecipe(RecipeId id) {
        final RecipeView view = find(id);
        return view != null && ViewerCalls.showViews(List.of(view));
    }

    public static Optional<RecipeInfo> hoveredRecipe() {
        final RecipeOverlay open = ViewerCalls.recipeWindow();
        final RecipeView view = open == null ? null : open.hoveredRecipe();
        return view == null ? Optional.empty() : Optional.of(info(view));
    }

    public static List<RecipeInfo> visibleRecipes() {
        final RecipeOverlay open = ViewerCalls.recipeWindow();
        if (open == null) return List.of();
        final List<RecipeInfo> out = new ArrayList<>();
        for (RecipeView v : open.visibleRecipes()) out.add(info(v));
        return out;
    }

    // ---- recipe buttons ----

    private static final List<RecipeButton> BUTTONS = new CopyOnWriteArrayList<>();

    public static Runnable addButton(RecipeButton button) {
        BUTTONS.add(button);
        return () -> BUTTONS.remove(button);
    }

    static List<RecipeButton> buttons() {
        return BUTTONS;
    }

    public static Runnable addBarButton(codechicken.nei.api.BarButton button) {
        return BarButtons.add(button);
    }

    private static final List<codechicken.nei.api.ItemClick> CLICKS = new CopyOnWriteArrayList<>();
    private static final java.util.Set<codechicken.nei.api.ItemClick> CLICKS_WARNED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static Runnable addClick(codechicken.nei.api.ItemClick handler) {
        CLICKS.add(handler);
        return () -> CLICKS.remove(handler);
    }

    /** Whether a mod handled this click on a panel's item. */
    static boolean itemClicked(net.minecraft.client.gui.screens.Screen screen, ItemStack stack, codechicken.nei.api.Hovered.Where where, int button) {
        if (CLICKS.isEmpty()) return false;
        final codechicken.nei.api.Hovered item = new codechicken.nei.api.Hovered(stack, where);
        for (codechicken.nei.api.ItemClick handler : CLICKS) {
            try {
                if (handler.onClick(screen, item, button)) return true;
            } catch (RuntimeException | LinkageError e) {
                if (CLICKS_WARNED.add(handler)) {
                    NotEnoughItems.LOGGER.warn("A click handler from {} failed: {}", handler.getClass().getName(), e.toString());
                }
            }
        }
        return false;
    }

    private static final List<codechicken.nei.api.TooltipLines> TOOLTIPS = new CopyOnWriteArrayList<>();
    private static final java.util.Set<codechicken.nei.api.TooltipLines> TOOLTIP_WARNED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static Runnable addTooltip(codechicken.nei.api.TooltipLines provider) {
        TOOLTIPS.add(provider);
        return () -> TOOLTIPS.remove(provider);
    }

    /** What other mods add to the tooltip of this stack ({@code fluid} when it stands for one, else null). */
    static List<Component> tooltipLines(ItemStack stack, net.minecraft.world.level.material.Fluid fluid) {
        if (TOOLTIPS.isEmpty()) return List.of();
        final List<Component> lines = new ArrayList<>();
        for (codechicken.nei.api.TooltipLines provider : TOOLTIPS) {
            try {
                provider.addLines(stack, fluid, line -> {
                    if (line != null) lines.add(line);
                });
            } catch (RuntimeException | LinkageError e) {
                if (TOOLTIP_WARNED.add(provider)) {
                    NotEnoughItems.LOGGER.warn("Tooltip lines from {} failed: {}", provider.getClass().getName(), e.toString());
                }
            }
        }
        return lines;
    }

    private static final List<codechicken.nei.api.SlotMarks> MARKS = new CopyOnWriteArrayList<>();
    private static final java.util.Set<codechicken.nei.api.SlotMarks> MARKS_WARNED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static Runnable addMarks(codechicken.nei.api.SlotMarks marks) {
        MARKS.add(marks);
        return () -> MARKS.remove(marks);
    }

    /** Whether a mod draws marks, and the player has them on. */
    static boolean hasMarks() {
        return !MARKS.isEmpty() && codechicken.nei.NEIConfig.PRESENCE_OVERLAY.getAsInt() > 0;
    }

    /** Where NEI's 8 x 8 presence icon goes in a 16 x 16 item at {@code at}: the icon position option, 0 top left .. 3 bottom right, 4 centre. */
    static int markX(int at) {
        final int corner = codechicken.nei.NEIConfig.PRESENCE_ICON_POSITION.getAsInt();
        return corner == 4 ? at + 4 : corner % 2 == 0 ? at : at + 8;
    }

    static int markY(int at) {
        final int corner = codechicken.nei.NEIConfig.PRESENCE_ICON_POSITION.getAsInt();
        return corner == 4 ? at + 4 : corner < 2 ? at : at + 8;
    }

    /** Lets the mods mark input {@code input} of the recipe, whose 16 x 16 item is at (x, y). True when one did. */
    static boolean mark(net.minecraft.client.gui.GuiGraphics g, RecipeInfo recipe, int input, ItemStack stack, int x, int y) {
        final codechicken.nei.api.SlotMarks.Slot slot = new codechicken.nei.api.SlotMarks.Slot(recipe, input, stack, x, y,
                codechicken.nei.NEIConfig.PRESENCE_OVERLAY.getAsInt() >= 2 ? codechicken.nei.api.SlotMarks.Style.BACKGROUND
                        : codechicken.nei.api.SlotMarks.Style.ICON,
                markX(x), markY(y),
                // JEI's form never marks what you have
                codechicken.nei.NEIConfig.PRESENCE_OVERLAY.getAsInt() != 3 && codechicken.nei.NEIConfig.PRESENCE_HIGHLIGHT_PRESENT.get());
        for (codechicken.nei.api.SlotMarks marks : MARKS) {
            g.pose().pushPose();
            g.pose().translate(0f, 0f, Gfx.TEXT_Z); // over the items, under the tooltips
            try {
                if (marks.draw(g, slot)) return true;
            } catch (RuntimeException | LinkageError e) {
                if (MARKS_WARNED.add(marks)) {
                    NotEnoughItems.LOGGER.warn("Slot marks from {} failed: {}", marks.getClass().getName(), e.toString());
                }
            } finally {
                g.pose().popPose();
            }
        }
        return false;
    }

    private static final java.util.Set<RecipeButton> WARNED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private static void failed(RecipeButton button, RuntimeException e) {
        if (WARNED.add(button)) NotEnoughItems.LOGGER.warn("A recipe button from {} failed: {}", button.getClass().getName(), e.toString());
    }

    /** What a button shows on a recipe now: a texture, or an item when that is null. */
    record ButtonLook(RecipeButton.Texture texture, ItemStack icon, boolean enabled) {}

    /** The look of a button for a recipe, or null when it does not show (or its mod's code failed). */
    static ButtonLook buttonLook(RecipeButton button, RecipeInfo info, boolean hovered) {
        try {
            if (!button.shows(info)) return null;
            final RecipeButton.Texture texture = button.texture(info, hovered);
            final ItemStack icon = texture != null ? ItemStack.EMPTY : button.icon(info);
            if (texture == null && (icon == null || icon.isEmpty())) return null;
            return new ButtonLook(texture, icon, button.enabled(info));
        } catch (RuntimeException e) {
            failed(button, e);
            return null;
        }
    }

    static List<Component> buttonTooltip(RecipeButton button, RecipeInfo info) {
        try {
            final List<Component> lines = button.tooltip(info);
            return lines == null ? List.of() : lines;
        } catch (RuntimeException e) {
            failed(button, e);
            return List.of();
        }
    }

    static void buttonClick(RecipeButton button, RecipeInfo info, int mouseButton) {
        try {
            if (button.enabled(info)) button.onClick(info, mouseButton);
        } catch (RuntimeException e) {
            failed(button, e);
        }
    }

    // ---- bookmarks ----

    /** Every group on every page. Reads what the bookmarks hold now; nothing is made or changed. */
    public static List<BookmarkGroup> bookmarkGroups() {
        final List<BookmarkGroup> out = new ArrayList<>();
        final List<BookmarkGrid> pages = Bookmarks.pages();
        for (int page = 0; page < pages.size(); page++) {
            final BookmarkGrid grid = pages.get(page);
            final Map<Integer, List<BookmarkGrid.Item>> byGroup = new LinkedHashMap<>();
            for (BookmarkGrid.Item item : grid.items) byGroup.computeIfAbsent(item.groupId, k -> new ArrayList<>()).add(item);
            for (Map.Entry<Integer, List<BookmarkGrid.Item>> e : byGroup.entrySet()) {
                final BookmarkGrid.Group group = grid.groups.get(e.getKey());
                final boolean crafting = group != null && group.crafting;
                final List<BookmarkGroup.Item> items = new ArrayList<>();
                final List<BookmarkGroup.Step> steps = new ArrayList<>();
                final Map<String, String> resultOf = new LinkedHashMap<>(); // recipe key -> a result's item id
                for (BookmarkGrid.Item i : e.getValue()) if (i.type == 1 && i.recipeId != null) resultOf.putIfAbsent(i.recipeId, i.id);
                final java.util.Set<String> stepped = new java.util.HashSet<>();
                for (BookmarkGrid.Item i : e.getValue()) {
                    final ItemEntry entry = BookmarkStacks.entry(i);
                    if (entry == null) continue;
                    RecipeId recipe = null;
                    if (i.type != 0 && i.recipeId != null) {
                        try {
                            recipe = new RecipeId(resultOf.getOrDefault(i.recipeId, ""), i.recipeId);
                        } catch (IllegalArgumentException bad) {
                            recipe = null; // a hand-edited key with spaces
                        }
                    }
                    final BookmarkGroup.Role role = i.type == 1 ? BookmarkGroup.Role.RESULT
                            : i.type == 2 ? BookmarkGroup.Role.INGREDIENT : BookmarkGroup.Role.PLAIN;
                    final ItemStack stack = entry.stack.copy();
                    items.add(new BookmarkGroup.Item(stack, i.amount, role, recipe, i.recipeId == null ? 1 : i.factor, i.chanced,
                            !i.catalyst, alternatives(i, stack)));
                    final ChainMath.Calc calc = crafting && recipe != null ? grid.calc.get(i) : null;
                    if (calc != null && stepped.add(i.recipeId)) steps.add(new BookmarkGroup.Step(recipe, calc.multiplier));
                }
                final List<RecipeId> collapsed = new ArrayList<>();
                if (crafting) {
                    for (String key : group.collapsedRecipes) {
                        try {
                            if (resultOf.containsKey(key)) collapsed.add(new RecipeId(resultOf.get(key), key));
                        } catch (IllegalArgumentException bad) {
                            // a hand-edited key with spaces, as above
                        }
                    }
                }
                out.add(new BookmarkGroup(page, e.getKey(), "", crafting, group != null && group.todo, List.copyOf(items),
                        List.copyOf(steps), List.copyOf(collapsed)));
            }
        }
        return out;
    }

    /** Every item the bookmark's slot accepts, the bookmark's own first. */
    private static List<ItemStack> alternatives(BookmarkGrid.Item item, ItemStack own) {
        if (item.options == null || item.options.size() < 2) return List.of(own.copy());
        final List<ItemStack> out = new ArrayList<>();
        out.add(own.copy());
        for (String id : item.options) {
            final ItemEntry entry = id.equals(item.id) ? null : codechicken.nei.ItemList.find(id);
            if (entry != null) out.add(entry.stack.copy());
        }
        return List.copyOf(out);
    }

    /** {@code API.solveChain}: the group's recipes worked out with this stock. Empty when there is no such group. */
    public static Optional<codechicken.nei.api.ChainPlan> solveChain(codechicken.nei.api.BookmarkGroupId id, List<ItemStack> stock) {
        final List<BookmarkGrid> pages = Bookmarks.pages();
        if (id.page() < 0 || id.page() >= pages.size()) return Optional.empty();
        final List<BookmarkGrid.Item> items = pages.get(id.page()).groupItems(id.id());
        if (items.isEmpty()) return Optional.empty();

        final java.util.Set<String> made = codechicken.nei.bookmark.ChainStock.made(items);
        final List<String> ids = new ArrayList<>();
        for (BookmarkGrid.Item i : items) ids.addAll(i.optionSet());
        final Map<net.minecraft.world.item.Item, String> buckets = BookmarkPanel.bucketsOf(ids);
        final Map<String, Long> have = new LinkedHashMap<>();
        for (ItemStack s : stock) {
            if (s == null || s.isEmpty()) continue;
            final String fluid = buckets.get(s.getItem());
            final String stackId = fluid != null ? fluid : codechicken.nei.item.FluidDisplay.idOf(s);
            final int wear = fluid != null || made.contains(stackId) ? -1 : BookmarkPanel.toolWear(stackId);
            final long each = fluid != null ? 1000 : wear < 0 ? 1 : wear == 0 ? Integer.MAX_VALUE
                    : (s.getMaxDamage() - s.getDamageValue() + wear - 1) / wear; // a tool: the crafts it still does
            have.merge(stackId, each * s.getCount(), Long::sum);
        }

        final var plan = codechicken.nei.bookmark.ChainStock.solve(items, have);
        final Map<String, String> resultOf = new java.util.HashMap<>();
        for (BookmarkGrid.Item i : items) if (i.type == 1 && i.recipeId != null) resultOf.putIfAbsent(i.recipeId, i.id);
        final List<BookmarkGroup.Step> steps = new ArrayList<>();
        plan.runs().forEach((key, runs) -> {
            try {
                steps.add(new BookmarkGroup.Step(new RecipeId(resultOf.getOrDefault(key, ""), key), runs));
            } catch (IllegalArgumentException bad) {
                // a hand-edited key with spaces
            }
        });
        return Optional.of(new codechicken.nei.api.ChainPlan(List.copyOf(steps), amounts(plan.missing()), amounts(plan.used()),
                amounts(plan.outputs()), amounts(plan.remainders())));
    }

    private static List<codechicken.nei.api.ChainPlan.Amount> amounts(Map<String, Long> byId) {
        final List<codechicken.nei.api.ChainPlan.Amount> out = new ArrayList<>();
        byId.forEach((id, n) -> {
            final ItemEntry entry = codechicken.nei.ItemList.find(id);
            if (entry != null) out.add(new codechicken.nei.api.ChainPlan.Amount(entry.stack.copy(), n));
        });
        return List.copyOf(out);
    }

    /** {@code API.fluidId}: the registry id of the fluid a display stack stands for. */
    public static Optional<String> fluidId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return Optional.empty();
        final var fluid = codechicken.nei.item.FluidDisplay.fluidOf(stack);
        return fluid == null ? Optional.empty()
                : Optional.of(net.minecraft.core.registries.BuiltInRegistries.FLUID.getKey(fluid).toString());
    }
}
