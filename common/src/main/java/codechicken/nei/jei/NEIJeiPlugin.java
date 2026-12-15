package codechicken.nei.jei;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.recipe.RecipeSources;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.transfer.IRecipeTransferManager;
import mezz.jei.api.registration.IRuntimeRegistration;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Reads every recipe JEI has registered (all mods' machines) and hands them to NEI as {@link RecipeView}s. JEI finds this
 * class itself ({@link JeiPlugin}); nothing else in NEI refers to it, so NEI runs fine without JEI.
 *
 * Each recipe draws itself with JEI's own layout ({@link RecipeView.Drawn}): frame, arrow, fluids, energy text, exactly as
 * JEI shows it. The item slots are still listed in the view (inputs row by row, outputs in a column) so lookups, "uses",
 * bookmarks and the recipe search work; the machine icon (crafting station / render-only slots) is not an input.
 * JEI's own GUI is turned off: NEI is the GUI.
 * shortcut: a layout wider than the window (176) is not scaled; upgrade if a category looks cut off.
 */
@JeiPlugin
public final class NEIJeiPlugin implements IModPlugin {

    private static final String SOURCE = "jei";
    private static final int MAX_OPTIONS = 100;
    private static final int MAX_INPUTS = 9;
    private static final int[] OUTPUT_ROWS = { 1, 0, 2 };

    /**
     * The types NEI already reads from the synced recipes. JEI's fuel pages and information pages are read from JEI: they are
     * what NEI's FuelRecipeHandler (fuels with burn times) and InformationHandler (item descriptions) show.
     */
    private static final Set<String> NEI_COVERS = Set.of("minecraft:crafting", "minecraft:smelting", "minecraft:blasting",
            "minecraft:smoking", "minecraft:campfire_cooking", "minecraft:stonecutting", "minecraft:smithing");

    private static volatile List<RecipeView> cache;
    private static Bridge bridge;

    @Override
    public ResourceLocation getPluginUid() {
        return new ResourceLocation(NotEnoughItems.MODID, "jei_bridge");
    }

    /**
     * JEI has started; its recipes come in onRuntimeAvailable, which can be much later when NEI's host loads JEI in the
     * background. Until then NEI's recipe index waits instead of being built twice. Where this JEI can, its own GUI is
     * turned off too ({@link JeiGui#disable}).
     */
    @Override
    public void configureJei(mezz.jei.api.runtime.IJeiFeatures features) {
        JeiGui.disable(features);
        RecipeSources.expect(SOURCE);
    }

    /** Set once the running JEI turns out not to have {@code getUid} (added in a later JEI 15.x than the oldest we accept). */
    private static volatile boolean noGetUid;

    /**
     * JEI's own subtype identity of a stack (what its {@code getUid} says besides the item): the fluid of an NTM fluid icon,
     * the enchantment of a book. JEI answers a list of {@code [item, subtype data]}; no data means a plain stack.
     */
    private static java.util.function.Function<ItemStack, String> subtypeReader(IIngredientManager ingredients) {
        return subtypeReader(ingredients, mezz.jei.api.ingredients.subtypes.UidContext.Recipe);
    }

    /** The same, as JEI's recipe context ({@code Recipe}) or its ingredient list ({@code Ingredient}) tells stacks apart. */
    private static java.util.function.Function<ItemStack, String> subtypeReader(IIngredientManager ingredients,
            mezz.jei.api.ingredients.subtypes.UidContext context) {
        final var helper = ingredients.getIngredientHelper(mezz.jei.api.constants.VanillaTypes.ITEM_STACK);
        return stack -> {
            // an item without a subtype interpreter has no subtype (JEI's own check, a lookup by item): the recipe index asks
            // this for every stack with components, and the uid below costs more
            if (!helper.hasSubtypes(stack)) return "";
            Object uid;
            if (noGetUid) {
                uid = helper.getUniqueId(stack, context);
            } else {
                try {
                    uid = helper.getUid(stack, context);
                } catch (NoSuchMethodError e) { // JEI before getUid (ATM9's 15.20.0): only the unique id string
                    noGetUid = true;
                    uid = helper.getUniqueId(stack, context);
                }
            }
            if (uid instanceof List<?> list) return list.size() > 1 && list.get(1) != null ? String.valueOf(list.get(1)) : "";
            if (uid instanceof String text) { // an older JEI answers its unique id: "<registry id>:<subtype info>"
                final String registry = FluidDisplay.idOf(stack.getItem());
                return text.length() > registry.length() + 1 && text.startsWith(registry + ":") ? text.substring(registry.length() + 1) : "";
            }
            return "";
        };
    }

    /**
     * JEI's GUI is turned off (JeiGui, in onRuntimeAvailable), so JEI would hand mods empty stand-ins for its recipes screen,
     * search and lists. NEI's screens answer instead ({@link JeiViewer}), with JEI installed or not. This runs on every plugin
     * before any plugin gets the runtime, so the listener below also sees the items mods hide in their onRuntimeAvailable.
     */
    @Override
    public void registerRuntime(IRuntimeRegistration registration) {
        final IIngredientManager ingredients = registration.getIngredientManager();
        JeiViewer.setHelpers(registration.getJeiHelpers());
        FluidDisplay.setSubtypes(subtypeReader(ingredients));
        // what mods hide is told apart as JEI's list does
        FluidDisplay.setListSubtypes(subtypeReader(ingredients, mezz.jei.api.ingredients.subtypes.UidContext.Ingredient));
        registration.setRecipesGui(new JeiViewer.RecipesGui(ingredients));
        registration.setIngredientFilter(new JeiViewer.Filter());
        registration.setIngredientListOverlay(new JeiViewer.ListOverlay(ingredients));
        registration.setBookmarkOverlay(new JeiViewer.BookmarkOverlay(ingredients));
        if (hider != null) hider.clear();
        hider = new JeiViewer.Hider();
        ingredients.registerIngredientListener(hider);
    }

    private static JeiViewer.Hider hider;

    private static IJeiRuntime fluidRuntime;

    /**
     * The lines JEI's fluid renderer gives a fluid's tooltip, without the name (Forge 1.20.1 and Fabric have no loader event for fluid tooltips;
     * mods that describe their fluids do it for JEI). Empty without JEI's runtime.
     */
    public static List<Component> fluidTooltip(net.minecraft.world.level.material.Fluid fluid, boolean advanced) {
        final IJeiRuntime runtime = fluidRuntime;
        if (runtime == null) return List.of();
        return fluidTooltip(runtime, runtime.getJeiHelpers().getPlatformFluidHelper(), fluid, advanced);
    }

    private static <T> List<Component> fluidTooltip(IJeiRuntime runtime, mezz.jei.api.helpers.IPlatformFluidHelper<T> helper,
            net.minecraft.world.level.material.Fluid fluid, boolean advanced) {
        final T ingredient = helper.create(fluid, helper.bucketVolume());
        final List<Component> lines = runtime.getIngredientManager().getIngredientRenderer(helper.getFluidIngredientType())
                .getTooltip(ingredient, advanced ? net.minecraft.world.item.TooltipFlag.ADVANCED : net.minecraft.world.item.TooltipFlag.NORMAL);
        return lines.size() <= 1 ? List.of() : lines.subList(1, lines.size());
    }

    /** The runtime for {@link #coverage}; null while there is none. */
    private static volatile IJeiRuntime coverageRuntime;

    /**
     * For the test driver's JEI coverage check: one line per JEI recipe category, {@code uid<TAB>NEI's count<TAB>JEI's
     * count<TAB>read} for a type NEI reads from JEI, or {@code nei} for one NEI draws itself ({@link #NEI_COVERS}).
     * Empty without a runtime or before the recipe index is built. Client thread.
     */
    public static List<String> coverage() {
        final IJeiRuntime runtime = coverageRuntime;
        if (runtime == null || !codechicken.nei.recipe.RecipeIndex.ready()) return List.of();
        final IRecipeManager manager = runtime.getRecipeManager();
        final List<String> out = new ArrayList<>();
        for (IRecipeCategory<?> category : manager.createRecipeCategoryLookup().get().toList()) {
            final String uid = category.getRecipeType().getUid().toString();
            final long jei = manager.createRecipeLookup(category.getRecipeType()).get().count();
            final int nei = viewsOf(category.getRecipeType()).size();
            out.add(uid + "\t" + nei + "\t" + jei + "\t" + (NEI_COVERS.contains(uid) ? "nei" : "read"));
        }
        return out;
    }

    /**
     * For the test driver: compares what NEI's recipe window shows for a stack with JEI's lookup of the same stack (as
     * output for recipes, as input for uses). {@code OK} when every JEI recipe is among the shown ones, else {@code GAP}.
     * Per category with a difference: {@code uid missing=<n> extra=<n> of <JEI's count>}. Extra recipes don't make a gap: a
     * slot with the plain item matches every variant (as in GTNH NEI), where JEI 15 lists it only for the plain item.
     */
    public static String focusCoverage(ItemStack stack, boolean uses, List<RecipeView> shown) {
        final IJeiRuntime runtime = coverageRuntime;
        if (runtime == null || !codechicken.nei.recipe.RecipeIndex.ready()) return "no JEI runtime or no recipe index";
        final IRecipeManager manager = runtime.getRecipeManager();
        final var focus = List.of(runtime.getJeiHelpers().getFocusFactory()
                .createFocus(uses ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, stack));
        final java.util.Set<RecipeView> shownSet = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        shownSet.addAll(shown);
        final java.util.Set<RecipeView> allJei = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int jei = 0;
        boolean gap = false;
        final StringBuilder detail = new StringBuilder();
        for (IRecipeCategory<?> category : manager.createRecipeCategoryLookup().limitFocus(focus).get().toList()) {
            final String uid = category.getRecipeType().getUid().toString();
            final List<?> recipes = manager.createRecipeLookup(category.getRecipeType()).limitFocus(focus).get().toList();
            final java.util.Set<RecipeView> jeiViews = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            int missing = 0;
            for (Object recipe : recipes) {
                final List<RecipeView> views = viewsOf(List.of(recipe));
                jeiViews.addAll(views);
                allJei.addAll(views);
                if (views.stream().noneMatch(shownSet::contains)) missing++;
            }
            int extra = 0;
            if (!NEI_COVERS.contains(uid)) {
                for (RecipeView v : viewsOf(category.getRecipeType())) if (shownSet.contains(v) && !jeiViews.contains(v)) extra++;
            }
            jei += recipes.size();
            if (missing > 0) gap = true;
            if (missing > 0 || extra > 0) {
                detail.append(' ').append(uid).append(" missing=").append(missing).append(" extra=").append(extra)
                        .append(" of ").append(recipes.size());
            }
        }
        // the shown recipes no JEI recipe of the lookup matches, for the report (NEI's own views of a type it draws included)
        int listed = 0;
        for (RecipeView v : shown) {
            if (allJei.contains(v) || listed++ >= 4) continue;
            detail.append(" | not in JEI's lookup: ").append(v.title()).append(':');
            for (RecipeView.SlotView slot : v.slots()) {
                for (ItemStack o : slot.options()) {
                    if (o.getItem() != stack.getItem()) continue;
                    detail.append(slot.output() ? " out " : " in ").append(FluidDisplay.idOf(o))
                            .append('/').append(codechicken.nei.recipe.RecipeIndex.variantOf(o));
                    break;
                }
            }
        }
        return (gap ? "GAP" : "OK") + " jei=" + jei + " shown=" + shown.size() + detail;
    }

    /**
     * For the test driver's coverage report: JEI's recipes of one category that NEI has no view of, one line each:
     * {@code class<TAB>the game's recipe id or -<TAB>why}. Changes nothing. Client thread.
     */
    public static List<String> missing(String uid) {
        final IJeiRuntime runtime = coverageRuntime;
        if (runtime == null || !codechicken.nei.recipe.RecipeIndex.ready()) return List.of();
        for (IRecipeCategory<?> category : runtime.getRecipeManager().createRecipeCategoryLookup().get().toList()) {
            if (category.getRecipeType().getUid().toString().equals(uid)) return missing(runtime, category, uid);
        }
        return List.of();
    }

    private static <T> List<String> missing(IJeiRuntime runtime, IRecipeCategory<T> category, String uid) {
        final IRecipeManager manager = runtime.getRecipeManager();
        final IFocusGroup noFocus = runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup();
        final boolean mine = NEI_COVERS.contains(uid);
        final List<String> out = new ArrayList<>();
        for (T recipe : manager.createRecipeLookup(category.getRecipeType()).get().toList()) {
            if (!viewsOf(List.of(recipe)).isEmpty()) continue; // NEI shows it (read from JEI, or its own view of that recipe)
            String id = "-";
            String cls = recipe.getClass().getName();
            if (recipe instanceof net.minecraft.world.item.crafting.Recipe<?> r) id = String.valueOf(r.getId());
            String layout;
            try {
                layout = manager.createRecipeLayoutDrawable(category, recipe, noFocus).isPresent() ? "layout ok" : "no layout";
            } catch (RuntimeException | LinkageError e) {
                layout = "layout threw " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            final String why = mine ? ("-".equals(id) ? "JEI-made, no game recipe" : "game recipe, no NEI view") : "not read by NEI";
            out.add(cls + "\t" + id + "\t" + why + ", " + layout);
        }
        return out;
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        coverageRuntime = runtime;
        fluidRuntime = runtime;
        cache = null;
        dropLookups();
        JeiGui.hide(runtime.getScreenHelper()); // NEI draws the item list, bookmarks and recipe window (JEI 15 has no API for turning its GUI off)
        bridge = new Bridge(runtime);
        IngredientCarriers.install(runtime);
        FluidDisplay.setScanner(() -> runtime.getIngredientManager().getAllIngredients(mezz.jei.api.constants.VanillaTypes.ITEM_STACK));
        FluidDisplay.setSubtypes(subtypeReader(runtime.getIngredientManager()));
        // NEI's recipe transfer rects: the recipe click areas mods register with JEI (a machine's arrow). JEI's areas and
        // the mouse position it matches them against are relative to the container's corner.
        final var focusFactory = runtime.getJeiHelpers().getFocusFactory();
        codechicken.nei.client.ClickAreas.setProvider((screen, mx, my) -> runtime.getScreenHelper()
                .getGuiClickableArea(screen, mx - codechicken.nei.client.ClickAreas.originX(screen),
                        my - codechicken.nei.client.ClickAreas.originY(screen)).findFirst()
                .map(area -> new codechicken.nei.client.ClickAreas.Area(
                        codechicken.nei.client.ClickAreas.originX(screen) + area.getArea().getX(),
                        codechicken.nei.client.ClickAreas.originY(screen) + area.getArea().getY(),
                        area.getArea().getWidth(), area.getArea().getHeight(),
                        () -> area.onClick(focusFactory, runtime.getRecipesGui())))
                .orElse(null));
        codechicken.nei.recipe.CraftingBridge.set(bridge);
        // the areas that mods (FTB Quests' sidebar, ...) tell JEI to keep free: NEI's panels keep away from them too
        codechicken.nei.client.GuiAreas.setProvider(screen -> runtime.getScreenHelper().getGuiExclusionAreas(screen)
                .map(r -> new int[] { r.getX(), r.getY(), r.getWidth(), r.getHeight() }).toList());
        // a dragged stack goes to the ghost targets of the screen (JEI's filter slots), as NEI's drag does
        codechicken.nei.client.GhostTargets.setHandler((screen, mx, my, stack) -> GhostDrops.drop(runtime, screen, mx, my, stack));
        // read when the recipe index builds on its own thread, from the next tick on: JEI makes its runtime reachable
        // only after every plugin got it here
        RecipeSources.setNextTick(SOURCE, () -> {
            List<RecipeView> views = cache;
            if (views == null) {
                cache = views = read(runtime);
                codechicken.nei.recipe.RecipeCache.writeLater(views);
            }
            return views;
        }, true);
        RecipeSources.setGameIds(view -> lookups.gameIds().get(view));
        RecipeSources.setLastTabs(view -> lookups.lastTabs().contains(view));
        FOCUS_META.clear();
        SLOW_LOGGED.clear();
        if (focusProvider != null) codechicken.nei.recipe.FocusRecipes.clear(focusProvider);
        focusProvider = (stack, uses, catalysts) -> focusViews(runtime, stack, uses, catalysts);
        codechicken.nei.recipe.FocusRecipes.set(focusProvider);
    }

    @Override
    public void onRuntimeUnavailable() {
        coverageRuntime = null;
        cache = null;
        fluidRuntime = null;
        dropLookups();
        if (hider != null) hider.clear();
        hider = null;
        FluidDisplay.setListSubtypes(null);
        JeiViewer.setHelpers(null);
        codechicken.nei.client.ClickAreas.clearProvider();
        if (bridge != null) codechicken.nei.recipe.CraftingBridge.clear(bridge);
        bridge = null;
        IngredientCarriers.uninstall();
        codechicken.nei.client.GuiAreas.clearProvider();
        codechicken.nei.client.GhostTargets.clearHandler();
        RecipeSources.remove(SOURCE);
        if (focusProvider != null) codechicken.nei.recipe.FocusRecipes.clear(focusProvider);
        focusProvider = null;
        FOCUS_META.clear();
    }

    private static codechicken.nei.recipe.FocusRecipes.Provider focusProvider;
    /**
     * What the categories a focus lookup met share, until the runtime changes. Filled on the client thread; cleared when
     * the runtime comes or goes, which NEI's JEI host does on its loading thread.
     */
    private static final java.util.Map<IRecipeCategory<?>, Meta> FOCUS_META = new java.util.concurrent.ConcurrentHashMap<>();
    /** Categories whose focus lookup took longer than {@link #FOCUS_SLOW_MS}, logged once each. */
    private static final java.util.Set<String> SLOW_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final long FOCUS_SLOW_MS = 50;
    /**
     * At most this many JEI recipes are laid out in one focus lookup. Recipes the index read are skipped without a layout;
     * the rest are the focus-only ones plus any JEI couldn't lay out when the index was read, tried again here.
     */
    private static final int FOCUS_MAX_LAYOUTS = 256;

    /**
     * The recipes ({@code uses} false) or uses of a stack that JEI makes only for a lookup of it (recipe manager plugins:
     * AE2's facades, NTM's crafting rows), the way JEI's own window asks: the stack as output, or as input and (with
     * {@code catalysts}) as the machine. Recipes the index already has are left out: the ones NEI read from JEI (the same
     * object) and the game recipes NEI drew itself (the same id). Null while JEI's recipes aren't read. Client thread.
     */
    private static List<RecipeView> focusViews(IJeiRuntime runtime, ItemStack stack, boolean uses, boolean catalysts) {
        final Lookups maps = lookups;
        if (maps == Lookups.EMPTY) return null; // JEI's recipes aren't read yet
        final IRecipeManager manager = runtime.getRecipeManager();
        final var factory = runtime.getJeiHelpers().getFocusFactory();
        final List<mezz.jei.api.recipe.IFocus<ItemStack>> focuses = new ArrayList<>();
        if (!uses) {
            focuses.add(factory.createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, stack));
        } else {
            focuses.add(factory.createFocus(RecipeIngredientRole.INPUT, VanillaTypes.ITEM_STACK, stack));
            if (catalysts) focuses.add(factory.createFocus(RecipeIngredientRole.CATALYST, VanillaTypes.ITEM_STACK, stack));
        }
        final IFocusGroup noFocus = factory.getEmptyFocusGroup();
        final List<RecipeView> out = new ArrayList<>();
        final int[] budget = { FOCUS_MAX_LAYOUTS };
        for (IRecipeCategory<?> category : manager.createRecipeCategoryLookup().limitFocus(focuses).get().toList()) {
            final long start = System.nanoTime();
            final String uid = category.getRecipeType().getUid().toString();
            try {
                focusCategory(runtime, manager, category, focuses, noFocus, maps, out, budget);
            } catch (RuntimeException | LinkageError e) {
                NotEnoughItems.LOGGER.debug("NEI focus lookup in JEI category {} failed: {}", uid, e.toString());
            }
            final long ms = (System.nanoTime() - start) / 1_000_000;
            if (ms > FOCUS_SLOW_MS && SLOW_LOGGED.add(uid)) {
                NotEnoughItems.LOGGER.debug("NEI focus lookup in JEI category {} took {} ms", uid, ms);
            }
            if (budget[0] <= 0) break;
        }
        return out;
    }

    private static <T> void focusCategory(IJeiRuntime runtime, IRecipeManager manager, IRecipeCategory<T> category,
            List<? extends mezz.jei.api.recipe.IFocus<?>> focuses, IFocusGroup noFocus, Lookups maps, List<RecipeView> out,
            int[] budget) {
        final Meta meta = FOCUS_META.computeIfAbsent(category, c -> Meta.of(manager, c));
        if (meta.tags()) return; // the index reads every tag page
        int failedInARow = 0;
        for (T recipe : manager.createRecipeLookup(category.getRecipeType()).limitFocus(focuses).get().toList()) {
            // as the index read does: the same object, or (types NEI draws itself) a game recipe NEI drew
            if (maps.byRecipe().containsKey(recipe) || meta.covered() && RecipeSources.ownHas(gameRecipeId(recipe))) continue;
            if (budget[0]-- <= 0) return;
            final Object result = layOut(manager, runtime.getIngredientManager(), runtime.getRecipeTransferManager(), category,
                    recipe, noFocus, meta);
            if (result instanceof RecipeView view) {
                out.add(view);
                failedInARow = 0;
            } else if ((result == CategoryRead.FAILED || result == CategoryRead.VIEW_FAILED) && ++failedInARow == GIVE_UP_AFTER) {
                return;
            }
        }
    }

    /**
     * The recipes read from JEI, by JEI recipe type id and by JEI recipe object, and for the types NEI draws itself each
     * view's game recipe id ({@link #NO_ID} without one), and the views of JEI's tag pages. {@link #read} builds the maps on the index thread and publishes
     * them together in one write, so the client thread sees the old set or the new one and never one that is being filled
     * or cleared. Readers take {@link #lookups} once and use that.
     */
    private record Lookups(java.util.Map<String, List<RecipeView>> byType, java.util.Map<Object, RecipeView> byRecipe,
            java.util.Map<RecipeView, Object> gameIds, java.util.Set<RecipeView> lastTabs) {

        static final Lookups EMPTY = new Lookups(java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.Set.of());
    }

    /** The game recipe id of a JEI recipe that is none of the game's recipes. */
    private static final Object NO_ID = new Object();

    /** The game's id of a JEI recipe object that is one of the game's recipes, else null. */
    private static Object gameRecipeId(Object recipe) {
        return recipe instanceof net.minecraft.world.item.crafting.Recipe<?> r ? r.getId() : null;
    }

    /**
     * NEI shows shaped and shapeless crafting in two tabs. A JEI crafting recipe counts as shaped when it is the game's
     * shaped recipe, implements the loaders' IShapedRecipe, or its class name says Shaped (JEI's and mods' own classes).
     */
    private static boolean shaped(Object recipe) {
        final Object value = recipe;
        if (value instanceof net.minecraft.world.item.crafting.ShapedRecipe) return true;
        for (Class<?> c = value.getClass(); c != null; c = c.getSuperclass()) {
            for (Class<?> i : c.getInterfaces()) if (i.getSimpleName().equals("IShapedRecipe")) return true;
        }
        final String name = value.getClass().getSimpleName();
        return name.contains("Shaped") && !name.contains("Shapeless");
    }

    private static volatile Lookups lookups = Lookups.EMPTY;
    /** Changes when the runtime comes or goes: a read started before that doesn't publish its maps. */
    private static final java.util.concurrent.atomic.AtomicInteger LOOKUP_GENERATION = new java.util.concurrent.atomic.AtomicInteger();

    private static void dropLookups() {
        LOOKUP_GENERATION.incrementAndGet();
        lookups = Lookups.EMPTY;
    }

    /**
     * Every recipe NEI shows of a JEI recipe type: the ones read from JEI, or for the vanilla types NEI reads itself
     * ({@link #NEI_COVERS}) NEI's own (crafting = shaped and shapeless crafting; a furnace type = recipes of that block).
     */
    static List<RecipeView> viewsOf(mezz.jei.api.recipe.RecipeType<?> type) {
        final List<RecipeView> all = codechicken.nei.recipe.RecipeIndex.allViews(); // builds the index (and the lookups) if needed
        // the index is built on its own thread, which publishes the lookups: read them only once it is done
        if (!codechicken.nei.recipe.RecipeIndex.ready()) return List.of();
        final Lookups maps = lookups;
        final String uid = type.getUid().toString();
        final List<RecipeView> fromJei = maps.byType().get(uid);
        if (fromJei != null && !NEI_COVERS.contains(uid)) return fromJei;
        final java.util.function.Predicate<RecipeView> mine = switch (uid) {
            case "minecraft:crafting" -> v -> v.crafting() != RecipeView.Crafting.NONE;
            case "minecraft:smelting" -> v -> v.station().is(net.minecraft.world.item.Items.FURNACE);
            case "minecraft:blasting" -> v -> v.station().is(net.minecraft.world.item.Items.BLAST_FURNACE);
            case "minecraft:smoking" -> v -> v.station().is(net.minecraft.world.item.Items.SMOKER);
            case "minecraft:campfire_cooking" -> v -> v.station().is(net.minecraft.world.item.Items.CAMPFIRE)
                    || v.station().is(net.minecraft.world.item.Items.SOUL_CAMPFIRE);
            case "minecraft:stonecutting" -> v -> v.station().is(net.minecraft.world.item.Items.STONECUTTER);
            case "minecraft:smithing" -> v -> v.station().is(net.minecraft.world.item.Items.SMITHING_TABLE);
            default -> null;
        };
        if (mine == null) return List.of();
        final java.util.Set<RecipeView> jei = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        jei.addAll(maps.byRecipe().values());
        final List<RecipeView> own = all.stream().filter(v -> !jei.contains(v) && mine.test(v)).toList();
        if (fromJei == null || fromJei.isEmpty()) return own;
        // then JEI's recipes of the type that NEI has no view of, where the index kept them (as in NEI's tab: after its own)
        final java.util.Set<RecipeView> indexed = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        indexed.addAll(all);
        final List<RecipeView> out = new ArrayList<>(own);
        for (RecipeView v : fromJei) if (indexed.contains(v)) out.add(v);
        return out;
    }

    /**
     * The views of these JEI recipe objects: the ones NEI read from JEI, and for a recipe of the game's list that NEI
     * draws itself (crafting, furnaces ...) the views NEI made from it.
     */
    static <T> List<RecipeView> viewsOf(List<T> recipes) {
        codechicken.nei.recipe.RecipeIndex.allViews(); // builds the index (and the lookups) if needed
        if (!codechicken.nei.recipe.RecipeIndex.ready()) return List.of();
        final java.util.Map<Object, RecipeView> byRecipe = lookups.byRecipe();
        final List<RecipeView> out = new ArrayList<>();
        for (T recipe : recipes) {
            final RecipeView view = byRecipe.get(recipe);
            if (view != null) out.add(view);
            else if (recipe instanceof net.minecraft.world.item.crafting.Recipe<?> r) {
                out.addAll(codechicken.nei.recipe.RecipeIndex.viewsOfRecipe(r.getId()));
            }
        }
        return out;
    }

    private static List<RecipeView> read(IJeiRuntime runtime) {
        final int generation = LOOKUP_GENERATION.get();
        final java.util.Map<String, List<RecipeView>> byType = new java.util.HashMap<>();
        final java.util.Map<Object, RecipeView> byRecipe = new java.util.IdentityHashMap<>();
        final java.util.Map<RecipeView, Object> gameIds = new java.util.IdentityHashMap<>();
        final java.util.Set<RecipeView> lastTabs = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final IRecipeManager manager = runtime.getRecipeManager();
        final IIngredientManager ingredients = runtime.getIngredientManager();
        final IRecipeTransferManager transfers = runtime.getRecipeTransferManager();
        final IFocusGroup noFocus = runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup();
        final long start = System.currentTimeMillis();
        fluidSlots.set(0);
        otherSlots.set(0);
        MISSED.clear();
        CARRIED.clear();
        DROPPED.clear();
        final codechicken.nei.recipe.Interner<ItemStack> shared = new codechicken.nei.recipe.Interner<>();
        sharing = shared;
        try {
            return read(runtime, generation, byType, byRecipe, gameIds, lastTabs, manager, ingredients, transfers, noFocus, start, shared);
        } finally {
            if (sharing == shared) sharing = null;
        }
    }

    private static List<RecipeView> read(IJeiRuntime runtime, int generation, java.util.Map<String, List<RecipeView>> byType,
            java.util.Map<Object, RecipeView> byRecipe, java.util.Map<RecipeView, Object> gameIds, java.util.Set<RecipeView> lastTabs,
            IRecipeManager manager, IIngredientManager ingredients, IRecipeTransferManager transfers, IFocusGroup noFocus,
            long start, codechicken.nei.recipe.Interner<ItemStack> shared) {
        final List<CategoryRead<?>> reads = new ArrayList<>();
        for (IRecipeCategory<?> category : manager.createRecipeCategoryLookup().get().toList()) {
            // for the types NEI draws itself, only JEI's recipes NEI made no view of (JEI's samples, mods' own classes)
            final boolean covered = NEI_COVERS.contains(category.getRecipeType().getUid().toString());
            try {
                reads.add(categoryRead(manager, ingredients, transfers, category, noFocus, covered));
            } catch (RuntimeException | LinkageError e) {
                NotEnoughItems.LOGGER.warn("NEI could not read JEI category {}: {}", category.getRecipeType().getUid(),
                        e.toString());
            }
        }
        final int threads = readThreads();
        ModCaches.fill(); // caches only one thread may fill (GregTech's material lookup), filled on the game thread
        codechicken.nei.client.Tooltips.takeOffThreadReads();
        readAll(reads, threads);

        final List<RecipeView> out = new ArrayList<>();
        int categories = 0;
        int readAgain = 0;
        for (CategoryRead<?> read : reads) {
            try {
                final int before = out.size();
                readAgain += read.collect(out, threads > 1, byRecipe, gameIds);
                if (read.meta.tags()) lastTabs.addAll(out.subList(before, out.size()));
                if (out.size() > before) categories++;
                byType.put(read.category.getRecipeType().getUid().toString(), List.copyOf(out.subList(before, out.size())));
            } catch (RuntimeException | LinkageError e) {
                NotEnoughItems.LOGGER.warn("NEI could not read JEI category {}: {}", read.category.getRecipeType().getUid(),
                        e.toString());
            }
        }
        if (generation == LOOKUP_GENERATION.get()) lookups = new Lookups(byType, byRecipe, gameIds, lastTabs);
        NotEnoughItems.LOGGER.info("NEI read {} recipes in {} categories from JEI in {} ms, {} threads", out.size(), categories,
                System.currentTimeMillis() - start, threads);
        if (readAgain > 0) {
            NotEnoughItems.LOGGER.warn("NEI read {} JEI recipes again on one thread: they failed while several threads were reading. "
                    + "If recipes are missing, start the game with -Dnei.recipeReadThreads=1", readAgain);
        }
        NotEnoughItems.LOGGER.info("NEI JEI bridge: {} fluid ingredients became display items, {} others (chemicals ...) carriers; not converted: {}",
                fluidSlots.get(), otherSlots.get(), new java.util.TreeMap<>(MISSED));
        NotEnoughItems.LOGGER.info("NEI JEI bridge: the recipes share {} stacks and {} option lists", shared.values(), shared.lists());
        NotEnoughItems.LOGGER.info("NEI JEI bridge: {} item tooltips read during the read, one at a time", codechicken.nei.client.Tooltips.takeOffThreadReads());
        return out;
    }

    private static final int GIVE_UP_AFTER = 10;
    private static final int BATCH = 256;

    /**
     * How many threads read JEI's recipes: NEI's option recipeReadThreads, or {@code -Dnei.recipeReadThreads=<n>} over it.
     * 1 reads them one after another on the index thread, as NEI 1.3 did. 0 (the default) is half the processor's threads,
     * at most 8, so the game keeps the rest.
     */
    private static int readThreads() {
        final Integer property = Integer.getInteger("nei.recipeReadThreads");
        final int set = property != null ? property : codechicken.nei.NEIConfig.RECIPE_READ_THREADS.getAsInt();
        if (set > 0) return set;
        return Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
    }

    /**
     * Reads the recipes of every category, in batches of {@link #BATCH} spread over {@code threads} threads. Each category's
     * first batch is read before its others, so a category that fails on every recipe gives up after its first failures
     * (and JEI logs those only) instead of failing in all of its batches at once.
     */
    private static void readAll(List<CategoryRead<?>> reads, int threads) {
        if (threads <= 1) {
            for (CategoryRead<?> read : reads) read.readBatch(0, read.recipes.size());
            return;
        }
        final ClassLoader loader = Thread.currentThread().getContextClassLoader();
        final java.util.concurrent.atomic.AtomicInteger made = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads, task -> {
            final Thread thread = new Thread(task, "NEI recipe reader " + made.incrementAndGet());
            thread.setDaemon(true);
            thread.setContextClassLoader(loader);
            return thread;
        });
        try {
            final List<Runnable> first = new ArrayList<>();
            for (CategoryRead<?> read : reads) {
                final int size = read.recipes.size();
                if (size > 0) first.add(() -> read.readBatch(0, Math.min(BATCH, size)));
            }
            if (!runAll(pool, first)) return;
            final List<Runnable> rest = new ArrayList<>();
            for (CategoryRead<?> read : reads) {
                final int size = read.recipes.size();
                if (read.gaveUp()) continue;
                for (int from = BATCH; from < size; from += BATCH) {
                    final int f = from;
                    rest.add(() -> read.readBatch(f, Math.min(f + BATCH, size)));
                }
            }
            runAll(pool, rest);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Runs the tasks on the pool and waits for all of them; false when this thread was interrupted. */
    private static boolean runAll(java.util.concurrent.ExecutorService pool, List<Runnable> tasks) {
        final List<java.util.concurrent.Future<?>> futures = new ArrayList<>(tasks.size());
        for (Runnable task : tasks) futures.add(pool.submit(task));
        for (java.util.concurrent.Future<?> future : futures) {
            try {
                future.get();
            } catch (java.util.concurrent.ExecutionException e) {
                // readBatch catches what one recipe throws. Anything that gets here leaves the rest of that batch unread,
                // and collect() reads those recipes on the index thread
                NotEnoughItems.LOGGER.warn("NEI's recipe reader thread failed: {}", String.valueOf(e.getCause()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private static <T> CategoryRead<T> categoryRead(IRecipeManager manager, IIngredientManager ingredients,
            IRecipeTransferManager transfers, IRecipeCategory<T> category, IFocusGroup noFocus, boolean covered) {
        return new CategoryRead<>(manager, ingredients, transfers, category, noFocus, covered);
    }

    /**
     * One JEI category: its recipes, and what each one turned into. Batches of it can be read on several threads at once;
     * {@link #collect} then goes through the results in JEI's order with the rules of reading them one by one, so the
     * views and their order do not depend on the threads. A recipe that failed on a reader thread is read once more on the
     * index thread before it counts as failed, in case a mod's code does not expect two threads at once.
     */
    private static final class CategoryRead<T> {
        /** JEI could not lay the recipe out, or laying it out threw */
        private static final Object FAILED = new Object();
        /** laid out, but making NEI's view of it threw */
        private static final Object VIEW_FAILED = new Object();
        /** laid out, but it has no item slots: nothing to show */
        private static final Object NO_VIEW = new Object();

        final IRecipeCategory<T> category;
        final List<T> recipes;
        private final IRecipeManager manager;
        private final IIngredientManager ingredients;
        private final IRecipeTransferManager transfers;
        private final IFocusGroup noFocus;
        final Meta meta;
        private final Object[] results;
        /** The first recipe at which a batch counted GIVE_UP_AFTER failures in a row: no recipe after it is used. */
        private final java.util.concurrent.atomic.AtomicInteger lastNeeded = new java.util.concurrent.atomic.AtomicInteger(Integer.MAX_VALUE);

        CategoryRead(IRecipeManager manager, IIngredientManager ingredients, IRecipeTransferManager transfers,
                IRecipeCategory<T> category, IFocusGroup noFocus, boolean covered) {
            this.manager = manager;
            this.ingredients = ingredients;
            this.transfers = transfers;
            this.category = category;
            this.noFocus = noFocus;
            this.meta = Meta.of(manager, category);
            final var all = manager.createRecipeLookup(category.getRecipeType()).get();
            this.recipes = covered ? all.filter(r -> !RecipeSources.ownHas(gameRecipeId(r))).toList() : all.toList();
            this.results = new Object[recipes.size()];
        }

        boolean gaveUp() {
            return lastNeeded.get() != Integer.MAX_VALUE;
        }

        void readBatch(int from, int to) {
            int failedInARow = 0;
            for (int i = from; i < to && i <= lastNeeded.get(); i++) {
                final Object result = read(recipes.get(i));
                results[i] = result;
                failedInARow = result == FAILED ? failedInARow + 1 : result == VIEW_FAILED ? 1 : 0;
                if (failedInARow == GIVE_UP_AFTER) {
                    lastNeeded.accumulateAndGet(i, Math::min);
                    return;
                }
            }
        }

        private Object read(T recipe) {
            return layOut(manager, ingredients, transfers, category, recipe, noFocus, meta);
        }

        /**
         * Adds this category's views to {@code out} in JEI's order and records them in {@code byRecipe}. Returns how many recipes
         * failed on a reader thread but were read here.
         */
        int collect(List<RecipeView> out, boolean threaded, java.util.Map<Object, RecipeView> byRecipe,
                java.util.Map<RecipeView, Object> gameIds) {
            int readAgain = 0;
            int failedInARow = 0;
            for (int i = 0; i < recipes.size(); i++) {
                // A JEI whose category throws for every recipe (15.59's grindstone in a big pack) logs a long error for
                // each one; 14000 of them filled the log past a million lines. Give up on the category.
                if (failedInARow == GIVE_UP_AFTER) {
                    NotEnoughItems.LOGGER.warn("NEI stopped reading JEI category {}: {} recipes in a row could not be laid out; {} of its {} recipes left out",
                            category.getRecipeType().getUid(), GIVE_UP_AFTER, recipes.size() - i, recipes.size());
                    break;
                }
                Object result = results[i];
                if (result == null || threaded && (result == FAILED || result == VIEW_FAILED)) {
                    final Object again = read(recipes.get(i));
                    if (result != null && again != FAILED && again != VIEW_FAILED) readAgain++;
                    result = again;
                }
                if (result == FAILED) {
                    failedInARow++;
                } else if (result == VIEW_FAILED) {
                    failedInARow = 1;
                } else {
                    failedInARow = 0;
                    if (result instanceof RecipeView view) {
                        out.add(view);
                        byRecipe.put(recipes.get(i), view);
                        if (meta.covered()) {
                            final Object id = gameRecipeId(recipes.get(i));
                            gameIds.put(view, id != null ? id : NO_ID);
                        }
                    }
                }
            }
            return readAgain;
        }
    }

    /**
     * What every recipe of a JEI category shares in NEI: its tab title (null for crafting, which is shaped or shapeless per
     * recipe), its machines, whether NEI draws the type itself ({@link #NEI_COVERS}), and whether it is one of JEI's tag
     * pages, whose items are drawn in render-only slots and count as the recipe's inputs.
     */
    private record Meta(String title, ItemStack station, List<ItemStack> stations, boolean covered, boolean tags) {

        static Meta of(IRecipeManager manager, IRecipeCategory<?> category) {
            final String uid = category.getRecipeType().getUid().toString();
            final boolean covered = NEI_COVERS.contains(uid);
            final List<ItemStack> stations = manager.createRecipeCatalystLookup(category.getRecipeType()).getItemStack()
                    .filter(s -> !s.isEmpty()).map(ItemStack::copy).toList();
            final ItemStack station = stations.isEmpty() ? ItemStack.EMPTY : stations.get(0);
            // NEI's tab names for its own recipes of these types (RecipeConverter): the furnaces are named by their block
            final String title = !covered ? category.getTitle().getString() : switch (uid) {
                case "minecraft:crafting" -> null; // shaped or shapeless, per recipe
                case "minecraft:stonecutting" -> "Stonecutting";
                case "minecraft:smithing" -> "Smithing";
                default -> station.isEmpty() ? category.getTitle().getString() : station.getHoverName().getString();
            };
            return new Meta(title, station, stations, covered, uid.startsWith("minecraft:tag_recipes/"));
        }
    }

    /**
     * One JEI recipe as NEI's view: {@link CategoryRead#FAILED} when JEI can't lay it out, {@link CategoryRead#VIEW_FAILED}
     * when making the view threw, {@link CategoryRead#NO_VIEW} when it has no items to show.
     */
    private static <T> Object layOut(IRecipeManager manager, IIngredientManager ingredients, IRecipeTransferManager transfers,
            IRecipeCategory<T> category, T recipe, IFocusGroup noFocus, Meta meta) {
        final IRecipeLayoutDrawable<T> layout;
        try {
            layout = manager.createRecipeLayoutDrawable(category, recipe, noFocus).orElse(null);
        } catch (RuntimeException | LinkageError e) {
            return CategoryRead.FAILED; // a broken recipe of a mod must not hide the rest
        }
        if (layout == null) return CategoryRead.FAILED;
        try {
            final var area = layout.getRectWithBorder();
            final int pad = (area.getWidth() - layout.getRect().getWidth()) / 2; // JEI's border, 4 or 0
            final String tab = meta.title() != null ? meta.title() : shaped(recipe) ? "Shaped Crafting" : "Shapeless Crafting";
            final RecipeView view = view(tab, meta.station(), meta.stations(), layout.getRecipeSlotsView().getSlotViews(), recipe,
                    new JeiDrawn<>(manager, ingredients, transfers, category, recipe, noFocus, area.getWidth(), area.getHeight(), pad),
                    meta.tags());
            return view != null ? view : CategoryRead.NO_VIEW;
        } catch (RuntimeException | LinkageError e) {
            return CategoryRead.VIEW_FAILED;
        }
    }

    /** An item as itself, a fluid as its display item (so fluids are looked up like items), anything else as nothing. */
    private static ItemStack asStack(ITypedIngredient<?> typed) {
        final Object ingredient = typed.getIngredient();
        if (ingredient instanceof ItemStack stack) {
            if (stack.isEmpty()) return ItemStack.EMPTY;
            final int amount = FluidDisplay.itemFluidAmount(stack); // a fluid that is an item: the amount is its count
            return share(stack, amount > 0 ? amount : stack.getCount());
        }
        final net.minecraft.world.level.material.Fluid fluid = fluidOf(ingredient);
        if (fluid != null) {
            final ItemStack stack = FluidDisplay.stackOf(fluid, NotEnoughItems.platform().fluidAmount(ingredient));
            if (stack.isEmpty()) missed("fluid without display item: " + fluid);
            else fluidSlots.incrementAndGet();
            return stack.isEmpty() ? stack : share(stack, stack.getCount());
        }
        final ItemStack other = IngredientCarriers.of(typed); // a chemical, gas ...: a carrier counted in mB
        if (!other.isEmpty()) {
            otherSlots.incrementAndGet();
            CARRIED.computeIfAbsent(typed.getType().getUid(), k -> new java.util.concurrent.atomic.LongAdder()).increment();
            return share(other, other.getCount());
        }
        missed(ingredient.getClass().getName());
        DROPPED.computeIfAbsent(typed.getType().getUid(), k -> new java.util.concurrent.atomic.LongAdder()).increment();
        return ItemStack.EMPTY;
    }

    private static net.minecraft.world.level.material.Fluid fluidOf(Object ingredient) {
        return NotEnoughItems.platform().fluidOf(ingredient); // the loaders have their own fluid ingredient classes
    }

    /**
     * Shares the stacks of the recipes NEI reads from JEI (review finding 7): while a read runs, every recipe slot that
     * shows the same item, count and NBT/components gets one stack, and every slot with the same options one list.
     * ATM9 kept about 8 million stacks before, most of them copies of the same few. The shared stacks belong to NEI (a
     * copy, never JEI's own), and nothing may change them after the read: code that needs another count copies first.
     */
    private static volatile codechicken.nei.recipe.Interner<ItemStack> sharing;

    /** {@code stack} with this count as a stack of NEI's own: the shared one while a read runs, else a new copy. */
    private static ItemStack share(ItemStack stack, int count) {
        final codechicken.nei.recipe.Interner<ItemStack> in = sharing;
        if (in == null) return withCount(stack, count);
        final Object key = new SharedKey(stack.getItem(), count, stack.getTag());
        return in.value(key, () -> withCount(stack, count));
    }

    /** The options of one slot as an immutable list: the shared list while a read runs. */
    private static List<ItemStack> share(List<ItemStack> options) {
        final codechicken.nei.recipe.Interner<ItemStack> in = sharing;
        return in == null ? List.copyOf(options) : in.list(options);
    }

    private static ItemStack withCount(ItemStack stack, int count) {
        final ItemStack copy = stack.copy();
        copy.setCount(count);
        return copy;
    }

    /** What makes two display stacks the same: item, count and NBT (1.20.1) or the component patch. */
    private record SharedKey(net.minecraft.world.item.Item item, int count, Object data) {}

    /** Like {@link #asStack} but without the diagnostics counters (called while drawing). */
    private static ItemStack displayStack(ITypedIngredient<?> typed) {
        final Object ingredient = typed.getIngredient();
        if (ingredient instanceof ItemStack stack) return stack;
        final net.minecraft.world.level.material.Fluid fluid = fluidOf(ingredient);
        return fluid == null ? IngredientCarriers.of(typed)
                : FluidDisplay.stackOf(fluid, NotEnoughItems.platform().fluidAmount(ingredient));
    }

    // diagnostics for the log: what could not be turned into an item, and how many fluid ingredients were (counted
    // from several threads)
    private static final java.util.concurrent.atomic.AtomicInteger fluidSlots = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger otherSlots = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.Map<String, Integer> MISSED = new java.util.concurrent.ConcurrentHashMap<>();
    // per JEI ingredient type uid, for the inventory: recipe slots read as carriers, and slots dropped
    private static final java.util.Map<String, java.util.concurrent.atomic.LongAdder> CARRIED = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, java.util.concurrent.atomic.LongAdder> DROPPED = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * For the test driver: every ingredient type JEI has, one line each, {@code uid<TAB>class<TAB>ingredients<TAB>how NEI
     * shows it<TAB>recipe slots read as carriers<TAB>slots dropped<TAB>odd names<TAB>in the item list}. The slot counts are
     * from the last read; fluids dropped for want of a display item are counted together on the fluid lines. Client thread.
     */
    public static List<String> ingredientTypes() {
        final IJeiRuntime runtime = coverageRuntime;
        if (runtime == null) return List.of();
        final java.util.Map<String, Integer> listed = new java.util.HashMap<>();
        for (ItemStack carrier : codechicken.nei.item.IngredientCarrier.listed()) {
            final String[] parts = codechicken.nei.item.IngredientIds.split(codechicken.nei.item.IngredientCarrier.ingredientIdOf(carrier));
            if (parts != null) listed.merge(parts[0], 1, Integer::sum);
        }
        int fluidMissed = 0;
        for (var e : MISSED.entrySet()) if (e.getKey().startsWith("fluid without display item")) fluidMissed += e.getValue();
        final List<String> out = new ArrayList<>();
        for (var type : runtime.getIngredientManager().getRegisteredIngredientTypes()) {
            String row;
            try {
                final IngredientCarriers.Handling how = IngredientCarriers.handling(runtime, type);
                final String uid = type.getUid();
                final boolean carrier = how == IngredientCarriers.Handling.CARRIER_COUNTED || how == IngredientCarriers.Handling.CARRIER_MB;
                row = uid + "\t" + type.getIngredientClass().getName() + "\t" + runtime.getIngredientManager().getAllIngredients(type).size()
                        + "\t" + how.name().toLowerCase(java.util.Locale.ROOT)
                        + "\t" + count(CARRIED, uid)
                        + "\t" + (count(DROPPED, uid) + (how == IngredientCarriers.Handling.FLUID ? fluidMissed : 0))
                        + "\t" + (how == IngredientCarriers.Handling.ITEM ? "-" : String.valueOf(IngredientCarriers.oddNames(runtime, type)))
                        + "\t" + (carrier ? listed.getOrDefault(uid, 0) : 0);
            } catch (RuntimeException | LinkageError e) {
                row = type.getUid() + "\t?\t?\tfailed: " + e;
            }
            out.add(row);
        }
        return out;
    }

    private static long count(java.util.Map<String, java.util.concurrent.atomic.LongAdder> map, String uid) {
        final var n = map.get(uid);
        return n == null ? 0 : n.sum();
    }

    private static void missed(String what) {
        MISSED.merge(what, 1, Integer::sum);
    }

    /**
     * The amount of a slot that holds fluids-as-items without an amount of their own (the category adds it to the slot's
     * tooltip instead): "100mB" in the slot's tooltip lines. 0 when the slot is no such slot or says nothing.
     */
    @SuppressWarnings("deprecation")
    private static int slotAmount(IRecipeSlotView slot, List<ItemStack> options) {
        final ItemStack first = options.get(0);
        if (!FluidDisplay.namedLikeFluid(first)) return 0;
        if (first.getCount() > 1 || !first.hasTag() || FluidDisplay.subtypeOf(first).isEmpty()) return 0;
        if (!(slot instanceof IRecipeSlotDrawable drawable)) return 0;
        try {
            return FluidDisplay.amountIn(codechicken.nei.client.Tooltips.offThread(drawable::getTooltip));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static RecipeView view(String title, ItemStack station, List<ItemStack> stations, List<IRecipeSlotView> slots,
            Object recipe, RecipeView.Drawn drawn, boolean renderOnlyInputs) {
        final List<SlotView> out = new ArrayList<>();
        final List<ChanceDetect.Entry> gtOutputs = ChanceDetect.gregTech(recipe);
        int inputs = 0;
        int outputs = 0;
        boolean anyItem = false;

        for (IRecipeSlotView slot : slots) {
            final RecipeIngredientRole role = slot.getRole();
            // the machine icon in the arrow is a crafting station / render-only slot: drawn by the layout, not an input.
            // A tag page shows the tag's items in render-only slots: they are its inputs, so each item's uses list it
            final boolean input = role == RecipeIngredientRole.INPUT || renderOnlyInputs && role == RecipeIngredientRole.RENDER_ONLY;
            if (!input && role != RecipeIngredientRole.OUTPUT) continue;
            final boolean output = role == RecipeIngredientRole.OUTPUT;
            List<ItemStack> options = slot.getAllIngredients().map(NEIJeiPlugin::asStack)
                    .filter(s -> !s.isEmpty()).limit(MAX_OPTIONS).toList();

            if (options.isEmpty()) continue; // an ingredient without an id (energy ...): the layout draws it
            anyItem = true;
            final int slotAmount = slotAmount(slot, options);
            if (slotAmount > 0) {
                // the shared stacks never change: the amount makes other ones
                options = options.stream().map(o -> share(o, slotAmount)).toList();
                options.forEach(FluidDisplay::markFluid);
            }
            options = share(options);

            // grid positions only matter to lookups and the transfer; extra slots share the last cell
            if (output) {
                // a result that drops only sometimes: GregTech's own flag when it is a GregTech recipe, else the tooltip
                Boolean chanced = gtOutputs.isEmpty() ? null
                        : ChanceDetect.resolve(gtOutputs, FluidDisplay.idOf(options.get(0)), options.get(0).getCount());
                if (chanced == null) chanced = ChanceDetect.tooltipChanced(slot);
                out.add(new SlotView(5, OUTPUT_ROWS[Math.min(outputs++, OUTPUT_ROWS.length - 1)], options, true, true, chanced));
            }
            else {
                out.add(new SlotView(Math.min(inputs, MAX_INPUTS - 1) % 3, Math.min(inputs, MAX_INPUTS - 1) / 3, options,
                        false, true));
                inputs++;
            }
        }
        if (!anyItem) return null;

        return new RecipeView(title, station, List.copyOf(out), "", RecipeView.Crafting.NONE, drawn, stations);
    }

    /**
     * NEI's vanilla crafting recipes are not read from JEI, so they have no JEI recipe object. To let a mod's crafting
     * screen place one, the JEI crafting recipe that makes the same result from the same ingredients is looked up and
     * its transfer handling reused ({@link JeiDrawn}).
     */
    private static final class Bridge implements codechicken.nei.recipe.CraftingBridge.Provider {

        private final IJeiRuntime runtime;
        private final java.util.Map<RecipeView, RecipeView.Drawn> matches = new java.util.IdentityHashMap<>();
        private IRecipeCategory<net.minecraft.world.item.crafting.CraftingRecipe> category;

        Bridge(IJeiRuntime runtime) {
            this.runtime = runtime;
        }

        @Override
        public RecipeView.Drawn.Transfer state(AbstractContainerMenu menu, RecipeView view) {
            final RecipeView.Drawn d = find(view);
            return d == null ? RecipeView.Drawn.Transfer.NONE : d.transferState(menu);
        }

        @Override
        public String transfer(AbstractContainerMenu menu, Player player, RecipeView view, boolean max) {
            final RecipeView.Drawn d = find(view);
            return d == null ? "This recipe cannot be placed here" : d.transfer(menu, player, max);
        }

        private RecipeView.Drawn find(RecipeView view) {
            if (matches.containsKey(view)) return matches.get(view);
            RecipeView.Drawn found = null;
            try {
                found = search(view);
            } catch (RuntimeException | LinkageError e) {
                NotEnoughItems.LOGGER.warn("NEI could not match a crafting recipe to JEI: {}", e.toString());
            }
            if (matches.size() > 512) matches.clear();
            matches.put(view, found);
            return found;
        }

        @SuppressWarnings("unchecked")
        private RecipeView.Drawn search(RecipeView view) {
            ItemStack result = ItemStack.EMPTY;
            final List<String> mine = new ArrayList<>();
            for (SlotView slot : view.slots()) {
                if (slot.output()) {
                    if (result.isEmpty() && !slot.options().isEmpty()) result = slot.options().get(0);
                } else if (!slot.options().isEmpty()) {
                    mine.add(signature(slot.options().stream().map(s -> idOf(s)).toList(), slot.options().size() >= MAX_OPTIONS));
                }
            }
            if (result.isEmpty()) return null;
            java.util.Collections.sort(mine);

            final IRecipeManager manager = runtime.getRecipeManager();
            if (category == null) {
                category = (IRecipeCategory<net.minecraft.world.item.crafting.CraftingRecipe>) manager
                        .createRecipeCategoryLookup().limitTypes(List.of(RecipeTypes.CRAFTING)).get().findFirst().orElse(null);
            }
            if (category == null) return null;

            final var focuses = runtime.getJeiHelpers().getFocusFactory();
            final IFocusGroup noFocus = focuses.getEmptyFocusGroup();
            final var candidates = manager.createRecipeLookup(RecipeTypes.CRAFTING)
                    .limitFocus(List.of(focuses.createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, result))).get()
                    .toList();
            for (var recipe : candidates) {
                final var layout = manager.createRecipeLayoutDrawable(category, recipe, noFocus);
                if (layout.isEmpty()) continue;
                final List<String> theirs = new ArrayList<>();
                for (IRecipeSlotView slot : layout.get().getRecipeSlotsView().getSlotViews(RecipeIngredientRole.INPUT)) {
                    final List<String> ids = slot.getIngredients(VanillaTypes.ITEM_STACK).map(Bridge::idOf).toList();
                    if (!ids.isEmpty()) theirs.add(signature(ids, ids.size() >= MAX_OPTIONS));
                }
                java.util.Collections.sort(theirs);
                if (theirs.equals(mine)) {
                    return new JeiDrawn<>(manager, runtime.getIngredientManager(), runtime.getRecipeTransferManager(), category,
                            recipe, noFocus, 0, 0, 0);
                }
            }
            return null;
        }

        private static String idOf(ItemStack stack) {
            return FluidDisplay.idOf(stack.getItem());
        }

        /** A slot's options as text, in a fixed order; very large tags (capped on one side only) become one word. */
        private static String signature(List<String> ids, boolean big) {
            if (big) return "BIG";
            return ids.stream().distinct().sorted().collect(java.util.stream.Collectors.joining(","));
        }
    }

    /** A recipe drawn by JEI's own layout; the layout is made on first draw (thousands exist, few are ever shown). */
    private static final class JeiDrawn<T> implements RecipeView.Drawn {

        private final IRecipeManager manager;
        private final IIngredientManager ingredients;
        private final IRecipeTransferManager transfers;
        private final IRecipeCategory<T> category;
        private final T recipe;
        private final IFocusGroup focus;
        private final int width;
        private final int height;
        private final int pad;
        private IRecipeLayoutDrawable<T> layout;
        private long lastTick;

        JeiDrawn(IRecipeManager manager, IIngredientManager ingredients, IRecipeTransferManager transfers, IRecipeCategory<T> category, T recipe, IFocusGroup focus, int width, int height,
                int pad) {
            this.manager = manager;
            this.ingredients = ingredients;
            this.transfers = transfers;
            this.category = category;
            this.recipe = recipe;
            this.focus = focus;
            this.width = width;
            this.height = height;
            this.pad = pad;
        }

        private IRecipeLayoutDrawable<T> layout() {
            if (layout == null) layout = manager.createRecipeLayoutDrawable(category, recipe, focus).orElse(null);
            return layout;
        }

        @Override
        public int width() {
            return width;
        }

        @Override
        public int height() {
            return height;
        }

        @Override
        public void draw(GuiGraphics g, int x, int y, int mx, int my) {
            final var l = layout();
            if (l == null) return;
            l.setPosition(x + pad, y + pad); // the rect JEI positions is inside its border
            final long now = System.currentTimeMillis();
            if (now - lastTick >= 50) { // JEI ticks 20 times a second
                lastTick = now;
                l.tick();
            }
            l.drawRecipe(g, mx, my);
            drawAmounts(g, l);
        }

        @Override
        public boolean hasIcon() {
            return icon() != null;
        }

        @Override
        public boolean drawIcon(GuiGraphics g, int x, int y) {
            final mezz.jei.api.gui.drawable.IDrawable icon = icon();
            if (icon == null) return false;
            try {
                icon.draw(g, x + (16 - icon.getWidth()) / 2, y + (16 - icon.getHeight()) / 2);
                return true;
            } catch (RuntimeException | LinkageError e) {
                return false;
            }
        }

        /** The category's own icon (JEI draws it on the category's tab), or null. */
        private mezz.jei.api.gui.drawable.IDrawable icon() {
            try {
                return category.getIcon();
            } catch (RuntimeException | LinkageError e) {
                return null;
            }
        }

        private final java.util.Map<IRecipeSlotView, Integer> slotAmounts = new java.util.IdentityHashMap<>();

        /** What a fluid slot holds in millibuckets (read once: tooltips are not cheap), 0 when unknown or not a fluid. */
        @SuppressWarnings("deprecation")
        private int amountOf(IRecipeSlotView slot) {
            return slotAmounts.computeIfAbsent(slot, s -> {
                final var shown = s.getDisplayedIngredient();
                if (shown.isEmpty()) return 0;
                final Object ingredient = shown.get().getIngredient();
                if (ingredient instanceof ItemStack stack) {
                    final int own = FluidDisplay.itemFluidAmount(stack);
                    if (own > 0) return own;
                    if (stack.hasTag() && !FluidDisplay.subtypeOf(stack).isEmpty()
                            && FluidDisplay.namedLikeFluid(stack) && s instanceof IRecipeSlotDrawable drawable) {
                        return FluidDisplay.amountIn(drawable.getTooltip());
                    }
                    return 0;
                }
                return fluidOf(ingredient) != null ? (int) Math.max(0, NotEnoughItems.platform().fluidAmount(ingredient)) : 0;
            });
        }

        /** The amount of every fluid slot, small in its corner (JEI shows it only in the tooltip). */
        private void drawAmounts(GuiGraphics g, IRecipeLayoutDrawable<T> l) {
            final var origin = l.getRect();
            final var font = Minecraft.getInstance().font;
            g.pose().pushPose();
            g.pose().translate(origin.getX(), origin.getY(), 0f);
            for (IRecipeSlotView slot : l.getRecipeSlotsView().getSlotViews()) {
                if (!(slot instanceof IRecipeSlotDrawable drawable)) continue;
                final int amount = amountOf(slot);
                if (amount < 1) continue;
                final String text = FluidDisplay.amountLabel(amount);
                // the area includes the slot's background, whose rectangle may start at the origin: only its far edges are used
                final var area = drawable.getAreaIncludingBackground();
                final float right = area.getX() + area.getWidth() - 1;
                final float bottom = area.getY() + area.getHeight() - 1;
                g.pose().pushPose();
                g.pose().translate(right - font.width(text) * 0.5f, bottom - 4.5f, 0f);
                g.pose().scale(0.5f, 0.5f, 1f);
                codechicken.nei.client.Gfx.text(g, font, Component.literal(text), 0, 0, 0xFFFFFFFF, true);
                g.pose().popPose();
            }
            g.pose().popPose();
        }

        @Override
        @SuppressWarnings("deprecation") // the legacy list is plain components, which NEI's tooltip can draw
        public List<Component> tooltip(int mx, int my) {
            if (layout == null) return List.of();
            return layout.getSlotUnderMouse(mx, my).map(s -> withMod(s.slot())).orElse(List.of());
        }

        /** The slot's tooltip plus the owning mod's name in blue italics, the way NEI ends item tooltips. */
        @SuppressWarnings("deprecation")
        private List<Component> withMod(IRecipeSlotDrawable slot) {
            final List<Component> lines = new ArrayList<>(slot.getTooltip());
            slot.getDisplayedIngredient().ifPresent(typed -> {
                final String ns = modId(typed);
                final String mod = NotEnoughItems.platform().modName(ns);
                lines.add(Component.literal(mod).withStyle(st -> st.withColor(0x5555FF).withItalic(true)));
            });
            return lines;
        }

        private <V> String modId(ITypedIngredient<V> typed) {
            return ingredients.getIngredientHelper(typed.getType()).getDisplayModId(typed.getIngredient());
        }

        /** The item under the mouse; a fluid is its display item, so fluids can be looked up (R / U) like items. */
        @Override
        public ItemStack itemAt(int mx, int my) {
            if (layout == null) return ItemStack.EMPTY;
            final var slot = layout.getSlotUnderMouse(mx, my);
            if (slot.isPresent()) {
                final var shown = slot.get().slot().getDisplayedIngredient();
                if (shown.isPresent()) {
                    final ItemStack stack = displayStack(shown.get());
                    if (!stack.isEmpty()) return stack;
                }
            }
            return layout.getItemStackUnderMouse(mx, my).orElse(ItemStack.EMPTY);
        }

        @Override
        public void highlightResult(GuiGraphics g, ItemStack result, int color) {
            if (layout == null) return;
            // JEI's slot rects are relative to the layout: translate to its origin first, as JEI's own showError does
            final var origin = layout.getRect();
            // idOf, not getItem(): NTM draws every fluid with one item (hbm:fluid_icon), told apart by component
            final String wanted = FluidDisplay.idOf(result);
            g.pose().pushPose();
            g.pose().translate(origin.getX(), origin.getY(), 0f);
            for (IRecipeSlotView slot : layout.getRecipeSlotsView().getSlotViews(RecipeIngredientRole.OUTPUT)) {
                if (slot.getAllIngredients().anyMatch(t -> FluidDisplay.idOf(displayStack(t)).equals(wanted))) slot.drawHighlight(g, color);
            }
            g.pose().popPose();
        }

        @Override
        public void overlays(GuiGraphics g, int mx, int my) {
            if (layout != null) layout.drawOverlays(g, mx, my);
        }

        @Override
        public boolean contains(int mx, int my) {
            return layout != null && layout.isMouseOver(mx, my);
        }

        /** JEI's own handling of the wheel over its layout: a tag page's item grid scrolls. Screen coordinates. */
        @Override
        public boolean scrolled(double mx, double my, double scrollY) {
            if (layout == null) return false;
            try {
                return layout.getInputHandler().handleMouseScrolled(mx, my, scrollY);
            } catch (RuntimeException | LinkageError e) { // a JEI 15 from before its input handlers
                return false;
            }
        }

        // JEI's recipe transfer: the handler a mod registered for its machine's menu moves the items.
        private AbstractContainerMenu checkedMenu;
        private long checkedAt;
        private Transfer checked = Transfer.NONE;

        private java.util.Optional<IRecipeTransferHandler<AbstractContainerMenu, T>> handler(AbstractContainerMenu menu) {
            return transfers.getRecipeTransferHandler(menu, category);
        }

        @Override
        @SuppressWarnings("deprecation") // the six argument transferRecipe is the one every handler implements
        public Transfer transferState(AbstractContainerMenu menu) {
            final long now = System.currentTimeMillis();
            if (menu == checkedMenu && now - checkedAt < 250) return checked;
            checkedMenu = menu;
            checkedAt = now;
            try {
                final var handler = handler(menu);
                final Player player = Minecraft.getInstance().player;
                if (handler.isEmpty() || player == null || layout() == null) return checked = Transfer.NONE;
                final IRecipeTransferError error = handler.get().transferRecipe(menu, recipe, layout().getRecipeSlotsView(), player,
                        false, false);
                return checked = error == null || error.getType().allowsTransfer ? Transfer.OK : Transfer.BLOCKED;
            } catch (RuntimeException | LinkageError e) {
                return checked = Transfer.NONE;
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public String transfer(AbstractContainerMenu menu, Player player, boolean max) {
            try {
                final var handler = handler(menu);
                if (handler.isEmpty()) return "This recipe cannot be placed here";
                if (layout() == null) return "Could not place the recipe";
                final var slots = layout().getRecipeSlotsView();
                IRecipeTransferError error = handler.get().transferRecipe(menu, recipe, slots, player, max, false);
                if (error != null && !error.getType().allowsTransfer) return message(error);
                error = handler.get().transferRecipe(menu, recipe, slots, player, max, true);
                return error == null ? null : message(error);
            } catch (RuntimeException | LinkageError e) {
                NotEnoughItems.LOGGER.warn("JEI recipe transfer failed: {}", e.toString());
                return "Could not place the recipe";
            }
        }

        private static String message(IRecipeTransferError error) {
            return error.getType() == IRecipeTransferError.Type.USER_FACING ? "Missing ingredients or no room" : "This recipe cannot be placed here";
        }
    }
}
