package codechicken.nei.jei;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.recipe.Facts;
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
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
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
        final java.util.Map<net.minecraft.world.item.Item, Boolean> hasSubtypes = new java.util.concurrent.ConcurrentHashMap<>();
        return stack -> {
            // an item without a subtype interpreter has no subtype (JEI's own check, a lookup by item): the recipe index asks
            // this for every stack with components, and the uid below costs more
            final net.minecraft.world.item.Item item = stack.getItem();
            Boolean known = hasSubtypes.get(item);
            if (known == null) {
                known = helper.hasSubtypes(stack);
                hasSubtypes.put(item, known);
            }
            if (!known) return "";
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

    /** NEI's panels answer JEI's "ingredient under the mouse" on every screen ({@link JeiViewer.UnderMouse}). */
    @Override
    public void registerGuiHandlers(mezz.jei.api.registration.IGuiHandlerRegistration registration) {
        registration.addGlobalGuiHandler(new JeiViewer.UnderMouse(registration.getJeiHelpers().getIngredientManager()));
    }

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
        final List<Component> lines = codechicken.nei.client.Tooltips.offThread(() -> runtime.getIngredientManager()
                .getIngredientRenderer(helper.getFluidIngredientType())
                .getTooltip(ingredient, advanced ? net.minecraft.world.item.TooltipFlag.ADVANCED : net.minecraft.world.item.TooltipFlag.NORMAL));
        return lines.size() <= 1 ? List.of() : lines.subList(1, lines.size());
    }

    /** The runtime for {@link #coverage}; null while there is none. */
    private static volatile IJeiRuntime coverageRuntime;

    /** JEI's key mappings, or null while there is no runtime. */
    static mezz.jei.api.runtime.IJeiKeyMappings keyMappings() {
        final IJeiRuntime runtime = coverageRuntime;
        return runtime == null ? null : runtime.getKeyMappings();
    }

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
                final List<RecipeView> views = readViews(recipe);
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
            if (!readViews(recipe).isEmpty()) continue; // NEI shows it (read from JEI, or its own view of that recipe)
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
        // R, U and the bookmark key over what a mod's screen shows without a slot. Mods answer JEI in screen coordinates.
        codechicken.nei.client.ScreenIngredients.setProvider((screen, mx, my) -> runtime.getScreenHelper()
                .getClickableIngredientUnderMouse(screen, mx, my).findFirst()
                .map(found -> displayStack(found.getTypedIngredient())).orElse(ItemStack.EMPTY));
        // the areas that mods (FTB Quests' sidebar, ...) tell JEI to keep free: NEI's panels keep away from them too
        codechicken.nei.client.GuiAreas.setProvider(screen -> runtime.getScreenHelper().getGuiExclusionAreas(screen)
                .map(r -> new int[] { r.getX(), r.getY(), r.getWidth(), r.getHeight() }).toList());
        // a dragged stack goes to the ghost targets of the screen (JEI's filter slots), as NEI's drag does
        codechicken.nei.client.GhostTargets.setHandler((screen, mx, my, stack) -> GhostDrops.drop(runtime, screen, mx, my, stack));
        // read when the recipe index builds on its own thread, from the next tick on: JEI makes its runtime reachable
        // only after every plugin got it here (NEI's own host hands it to other mods' plugins later; the read shows its
        // recipes without them, and finish() goes through them again once they have it)
        RecipeSources.setNextTick(SOURCE, () -> {
            List<RecipeView> views = cache;
            if (views == null) {
                cache = views = read(runtime);
                codechicken.nei.recipe.RecipeCache.writeLater(views);
                // only now: the finish pass replaces the cache, and must not do that before the line above has set it
                final Runnable finish = finishAfterRead;
                finishAfterRead = null;
                if (finish != null) {
                    finishing = true;
                    startFinish(() -> {
                        try {
                            finish.run();
                        } finally {
                            finishing = false;
                        }
                    });
                }
            }
            return views;
        }, true);
        RecipeSources.setGameIds(view -> lookups.gameIds().get(view));
        RecipeSources.setLastTabs(view -> lookups.lastTabs().contains(view));
        RecipeSources.setTypeIds(NEIJeiPlugin::typeIdOf);
        FOCUS_META.clear();
        FIRST_FAILURE.clear();
        SLOW_LOGGED.clear();
        if (focusProvider != null) codechicken.nei.recipe.FocusRecipes.clear(focusProvider);
        focusProvider = (stack, uses, catalysts) -> focusViews(runtime, stack, uses, catalysts);
        codechicken.nei.recipe.FocusRecipes.set(focusProvider);
    }

    @Override
    public void onRuntimeUnavailable() {
        coverageRuntime = null;
        CHANGED.clear();
        lightOn = false;
        LightRead.reset();
        cache = null;
        fluidRuntime = null;
        dropLookups();
        if (hider != null) hider.clear();
        hider = null;
        FluidDisplay.setListSubtypes(null);
        JeiViewer.setHelpers(null);
        codechicken.nei.client.ClickAreas.clearProvider();
        codechicken.nei.client.ScreenIngredients.clearProvider();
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
    /** Optional hooks into NEI's built-in JEI host (null when upstream JEI is installed). */
    private static final java.lang.reflect.Method HOST_SET_EXTERNAL_FOCUS;
    private static final java.lang.reflect.Method HOST_SET_READING_RECIPES;
    private static final java.lang.reflect.Method HOST_BEGIN_READ;
    private static final java.lang.reflect.Method HOST_MARK_READ_FAILED;
    private static final java.lang.reflect.Method HOST_AWAIT_RUNTIME_SENT;
    private static final java.lang.reflect.Method HOST_RUNTIME_SENT_PENDING;
    private static final java.lang.reflect.Method HOST_READ_DONE;
    private static final java.lang.reflect.Method HOST_ADDED_TYPES;
    private static final java.lang.reflect.Method HOST_ADDED_TYPES_READ;
    private static final java.lang.reflect.Method HOST_RECIPE_HIDDEN;

    static {
        java.lang.reflect.Method hidden = null;
        try {
            hidden = Class.forName("codechicken.nei.jeihost.HostStarter").getMethod("recipeHiddenByIngredients", Object.class, Object.class);
        } catch (ReflectiveOperationException | LinkageError e) {
            // upstream JEI, which leaves such recipes out of its lookups
        }
        HOST_RECIPE_HIDDEN = hidden;
    }

    /**
     * NEI's host hands out a recipe whose ingredients are all hidden while NEI reads (JEI leaves it out), and JEI then
     * makes no layout of it. True for such a recipe: it has nothing to show, and is not a broken one.
     */
    private static boolean hostRecipeHidden(Object category, Object recipe) {
        if (HOST_RECIPE_HIDDEN != null) {
            try {
                return Boolean.TRUE.equals(HOST_RECIPE_HIDDEN.invoke(null, category, recipe));
            } catch (ReflectiveOperationException | RuntimeException e) {
                // go on without it
            }
        }
        return false;
    }

    static {
        java.lang.reflect.Method ext = null, reading = null, begin = null, failed = null, await = null, pending = null, done = null,
                added = null, addedRead = null;
        try {
            final Class<?> host = Class.forName("codechicken.nei.jeihost.HostStarter");
            ext = host.getMethod("setExternalFocusOnly", boolean.class);
            reading = host.getMethod("setReadingRecipes", boolean.class);
            begin = host.getMethod("beginRecipeRead");
            failed = host.getMethod("markReadFailed", String.class);
            await = host.getMethod("awaitRuntimeSent", long.class);
            pending = host.getMethod("runtimeSentPending");
            done = host.getMethod("recipeReadDone");
            added = host.getMethod("addedTypesSinceRead");
            addedRead = host.getMethod("addedTypesRead");
        } catch (ReflectiveOperationException | LinkageError e) {
            // upstream JEI is running instead of NEI's built-in host
        }
        HOST_SET_EXTERNAL_FOCUS = ext;
        HOST_SET_READING_RECIPES = reading;
        HOST_BEGIN_READ = begin;
        HOST_MARK_READ_FAILED = failed;
        HOST_AWAIT_RUNTIME_SENT = await;
        HOST_RUNTIME_SENT_PENDING = pending;
        HOST_READ_DONE = done;
        HOST_ADDED_TYPES = added;
        HOST_ADDED_TYPES_READ = addedRead;
    }

    /**
     * The ids of the recipe types that got recipes since the read began (NEI's host), taken before NEI lists them again.
     * Null when the host can't say: every type is then listed again.
     */
    @SuppressWarnings("unchecked")
    private static Set<String> hostAddedTypes() {
        if (HOST_ADDED_TYPES != null) {
            try {
                if (HOST_ADDED_TYPES.invoke(null) instanceof Set<?> types) return (Set<String>) types;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // go on without it
            }
        }
        return null;
    }

    /** Tells NEI's host that NEI's recipes now include the ones added since the read began. */
    private static void hostAddedTypesRead() {
        if (HOST_ADDED_TYPES_READ != null) {
            try {
                HOST_ADDED_TYPES_READ.invoke(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // ignore
            }
        }
    }

    /** True while other mods' plugins still wait for JEI's runtime (NEI's host hands it to them after its lookup index). */
    private static boolean hostRuntimeSentPending() {
        if (HOST_RUNTIME_SENT_PENDING != null) {
            try {
                return Boolean.TRUE.equals(HOST_RUNTIME_SENT_PENDING.invoke(null));
            } catch (ReflectiveOperationException | RuntimeException e) {
                // go on without it
            }
        }
        return false;
    }

    private static void hostRecipeReadDone() {
        if (HOST_READ_DONE != null) {
            try {
                HOST_READ_DONE.invoke(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // ignore
            }
        }
    }

    /**
     * NEI's host gives the runtime to other mods' plugins after NEI's read, and some of them hide recipes there. Waits
     * until every plugin has the runtime, then answers what happened since the read began: 0 nothing, 1 recipes or
     * recipe types were hidden, 2 some were made visible again, 3 recipes were added (and some may have been hidden).
     * Always 0 with JEI installed, whose plugins all had the runtime before the read.
     */
    private static int hostAwaitRuntimeSent() {
        if (HOST_AWAIT_RUNTIME_SENT != null) {
            try {
                if (HOST_AWAIT_RUNTIME_SENT.invoke(null, 600_000L) instanceof Integer change) return change;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // go on without it
            }
        }
        return 0;
    }

    /** The recipes JEI shows now (by identity) and the ids of their recipe types, asked the way the read asks. */
    private static Object[] visibleNow(IRecipeManager manager) {
        final Set<Object> recipes = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final Set<String> types = new java.util.HashSet<>();
        // without the host's reading flag: this has to leave out the recipes whose ingredients were hidden since the read
        for (IRecipeCategory<?> category : manager.createRecipeCategoryLookup().get().toList()) {
            types.add(category.getRecipeType().getUid().toString());
            manager.createRecipeLookup(category.getRecipeType()).get().forEach(recipes::add);
        }
        return new Object[] { recipes, types };
    }

    private static void hostSetExternalFocusOnly(boolean externalOnly) {
        if (HOST_SET_EXTERNAL_FOCUS != null) {
            try {
                HOST_SET_EXTERNAL_FOCUS.invoke(null, externalOnly);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // ignore
            }
        }
    }

    private static void hostSetReadingRecipes(boolean reading) {
        if (HOST_SET_READING_RECIPES != null) {
            try {
                HOST_SET_READING_RECIPES.invoke(null, reading);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // ignore
            }
        }
    }

    private static void hostBeginRecipeRead() {
        if (HOST_BEGIN_READ != null) {
            try {
                HOST_BEGIN_READ.invoke(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // ignore
            }
        }
    }

    private static void hostMarkReadFailed(String categoryUid) {
        if (HOST_MARK_READ_FAILED != null) {
            try {
                HOST_MARK_READ_FAILED.invoke(null, categoryUid);
            } catch (ReflectiveOperationException | RuntimeException e) {
                // ignore
            }
        }
    }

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
        final List<IRecipeCategory<?>> categories;
        hostSetExternalFocusOnly(true);
        try {
            categories = manager.createRecipeCategoryLookup().limitFocus(focuses).get().toList();
        } finally {
            hostSetExternalFocusOnly(false);
        }
        for (IRecipeCategory<?> category : categories) {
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
        final JeiShared<T> shared = new JeiShared<>(manager, runtime.getIngredientManager(), runtime.getRecipeTransferManager(), category,
                noFocus);
        int failedInARow = 0;
        for (T recipe : manager.createRecipeLookup(category.getRecipeType()).limitFocus(focuses).get().toList()) {
            // as the index read does: the same object, or (types NEI draws itself) a game recipe NEI drew
            if (maps.byRecipe().containsKey(recipe) || meta.covered() && RecipeSources.ownHas(gameRecipeId(recipe))) continue;
            if (budget[0]-- <= 0) return;
            final Object result = layOut(shared, recipe, meta);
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

    /** The titles of {@link #lookups}' recipes to their category ids, made when first asked for. */
    private record TypeIds(Lookups from, java.util.Map<String, String> byTitle) {}

    private static volatile TypeIds typeIds = new TypeIds(Lookups.EMPTY, java.util.Map.of());

    /**
     * The id of the JEI category whose recipes are in the tab with this title, or null. Of two categories with one title,
     * which share a tab, the first id in the alphabet. The types NEI draws itself are left out: their tabs are NEI's.
     */
    private static String typeIdOf(String title) {
        final Lookups now = lookups;
        TypeIds ids = typeIds;
        if (ids.from() != now) {
            final java.util.Map<String, String> byTitle = new java.util.HashMap<>();
            for (var e : now.byType().entrySet()) {
                if (NEI_COVERS.contains(e.getKey())) continue;
                String last = null; // a category's recipes nearly always share one title
                for (RecipeView v : e.getValue()) {
                    if (v.title().equals(last)) continue;
                    last = v.title();
                    byTitle.merge(last, e.getKey(), (a, b) -> a.compareTo(b) <= 0 ? a : b);
                }
            }
            typeIds = ids = new TypeIds(now, byTitle);
        }
        return ids.byTitle().get(title);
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

    private static synchronized void dropLookups() {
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
        List<RecipeView> fromJei = maps.byType().get(uid);
        final IJeiRuntime runtime = coverageRuntime;
        if (runtime != null && CHANGED.containsKey(uid)) { // a mod just hid or added some: the background pass is still to come
            fromJei = null;
            for (IRecipeCategory<?> category : runtime.getRecipeManager().createRecipeCategoryLookup().get().toList()) {
                if (category.getRecipeType().getUid().toString().equals(uid)) {
                    fromJei = viewsNow(runtime, category, maps, new java.util.IdentityHashMap<>(), new java.util.IdentityHashMap<>());
                }
            }
        }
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

    /** The views the index has of a JEI recipe object: read from JEI, or NEI's own of a game recipe it draws itself. */
    private static List<RecipeView> readViews(Object recipe) {
        final RecipeView view = lookups.byRecipe().get(recipe);
        if (view != null) return List.of(view);
        return ownViews(gameRecipeId(recipe));
    }

    /** NEI's own views of the game's recipe with this id; none before the index is built. */
    private static List<RecipeView> ownViews(Object id) {
        if (id == null || !codechicken.nei.recipe.RecipeIndex.ready()) return List.of();
        return codechicken.nei.recipe.RecipeIndex.viewsOfRecipe((ResourceLocation) id);
    }

    /**
     * The views of these recipes of a JEI category, in their order: the ones NEI read from JEI, for a recipe of the
     * game's list that NEI draws itself (crafting, furnaces ...) the views NEI made from it, and for any other (one that
     * was never added to JEI, say) a view made now. Empty when none of them has an item to show.
     */
    static <T> List<RecipeView> viewsOf(IRecipeCategory<T> category, List<T> recipes) {
        final IJeiRuntime runtime = coverageRuntime;
        if (runtime == null) return List.of();
        codechicken.nei.recipe.RecipeIndex.allViews(); // builds the index (and the lookups) if needed
        final java.util.Map<Object, RecipeView> byRecipe = lookups.byRecipe();
        final IRecipeManager manager = runtime.getRecipeManager();
        final Meta meta = FOCUS_META.computeIfAbsent(category, c -> Meta.of(manager, c));
        final JeiShared<T> shared = new JeiShared<>(manager, runtime.getIngredientManager(), runtime.getRecipeTransferManager(), category,
                runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup());
        final List<RecipeView> out = new ArrayList<>();
        int budget = FOCUS_MAX_LAYOUTS;
        for (T recipe : recipes) {
            final RecipeView known = byRecipe.get(recipe);
            if (known != null && drawnBy(known, category)) {
                out.add(known);
                continue;
            }
            final List<RecipeView> own = meta.covered() ? ownViews(gameRecipeId(recipe)) : List.of();
            out.addAll(own);
            if (!own.isEmpty()) continue;
            if (budget-- > 0 && layOut(shared, recipe, meta) instanceof RecipeView view) out.add(view);
        }
        if (budget < 0) {
            NotEnoughItems.LOGGER.warn("NEI was asked to show {} recipes of {} that JEI doesn't list; it shows {} of them",
                    FOCUS_MAX_LAYOUTS - budget, category.getRecipeType().getUid(), FOCUS_MAX_LAYOUTS);
        }
        return out;
    }

    /** Whether the view is this category's: one recipe object can be in two categories. */
    private static boolean drawnBy(RecipeView view, IRecipeCategory<?> category) {
        return view.drawn() instanceof JeiDrawn<?> drawn && drawn.shared.category() == category;
    }

    // ---- recipes a mod hides, shows or adds while the game runs ----

    /** The JEI recipe types changed since NEI last went through them, each with the number of its last change. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> CHANGED = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger CHANGES = new java.util.concurrent.atomic.AtomicInteger();
    private static final long CHANGE_QUIET_MS = 250;
    private static volatile long changedAt;
    private static boolean changeThread;
    /** True while {@link #finish} may still replace what the first read made: the changes wait for it. */
    private static volatile boolean finishing;

    /** JEI's recipe manager hid, showed or added recipes of a type (RecipeManagerMixin). Any thread. */
    public static void recipesChanged(String uid) {
        CHANGED.put(uid, CHANGES.incrementAndGet());
        changedAt = System.currentTimeMillis();
        synchronized (CHANGED) {
            if (changeThread) return;
            changeThread = true;
        }
        final Thread thread = new Thread(NEIJeiPlugin::followChanges, "NEI recipe changes");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        thread.setContextClassLoader(Thread.currentThread().getContextClassLoader());
        thread.start();
    }

    /** A read that began after this many changes has them all in it. */
    private static void changesRead(int number) {
        CHANGED.values().removeIf(changed -> changed <= number);
    }

    /** Waits until the changes stop coming and NEI's first read is through, then takes them in. */
    private static void followChanges() {
        try {
            while (true) {
                synchronized (CHANGED) {
                    if (CHANGED.isEmpty()) {
                        changeThread = false;
                        return;
                    }
                }
                Thread.sleep(CHANGE_QUIET_MS);
                final IJeiRuntime runtime = coverageRuntime;
                if (runtime == null || cache == null || finishing || System.currentTimeMillis() - changedAt < CHANGE_QUIET_MS) continue;
                final int seen = CHANGES.get();
                try {
                    takeChanges(runtime);
                } catch (RuntimeException | LinkageError | StackOverflowError e) {
                    NotEnoughItems.LOGGER.warn("NEI could not take in the recipes a mod hid or added: {}", e.toString());
                    changesRead(seen);
                }
            }
        } catch (InterruptedException e) {
            synchronized (CHANGED) {
                changeThread = false;
            }
        }
    }

    /** Goes through the changed types again. The recipes NEI has a view of keep it; the other types stay as they are. */
    private static void takeChanges(IJeiRuntime runtime) {
        final long start = System.currentTimeMillis();
        final int generation;
        final List<RecipeView> before;
        final Lookups maps;
        synchronized (NEIJeiPlugin.class) {
            generation = LOOKUP_GENERATION.get();
            before = cache;
            maps = lookups;
        }
        final java.util.Map<String, Integer> changes = new java.util.HashMap<>(CHANGED);
        if (before == null || changes.isEmpty()) return;
        final java.util.Map<String, List<RecipeView>> byType = new java.util.HashMap<>(maps.byType());
        byType.keySet().removeAll(changes.keySet());
        final java.util.Map<Object, RecipeView> byRecipe = new java.util.IdentityHashMap<>(maps.byRecipe());
        final java.util.Map<RecipeView, Object> gameIds = new java.util.IdentityHashMap<>(maps.gameIds());
        final Set<RecipeView> lastTabs = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        lastTabs.addAll(maps.lastTabs());
        final List<RecipeView> out = new ArrayList<>(before.size() + 16);
        for (IRecipeCategory<?> category : runtime.getRecipeManager().createRecipeCategoryLookup().get().toList()) {
            final String uid = category.getRecipeType().getUid().toString();
            if (!changes.containsKey(uid)) {
                out.addAll(byType.getOrDefault(uid, List.of()));
                continue;
            }
            final List<RecipeView> now = viewsNow(runtime, category, maps, byRecipe, gameIds);
            if (uid.startsWith("minecraft:tag_recipes/")) lastTabs.addAll(now);
            byType.put(uid, now);
            out.addAll(now);
        }
        final boolean same = sameViews(out, before);
        synchronized (NEIJeiPlugin.class) {
            if (generation != LOOKUP_GENERATION.get() || cache != before) return; // read again meanwhile: the next round looks again
            if (!same) {
                lookups = new Lookups(byType, byRecipe, gameIds, lastTabs);
                cache = out;
            }
            changes.forEach(CHANGED::remove); // a type that changed once more since stays for the next round
        }
        if (same) return;
        codechicken.nei.recipe.RecipeCache.writeLater(out);
        net.minecraft.client.Minecraft.getInstance().execute(codechicken.nei.recipe.RecipeIndex::invalidateKeeping);
        NotEnoughItems.LOGGER.info("NEI took in the recipes mods hid or added in {} JEI categories: {} recipes now, {} before ({} ms)", changes.size(),
                out.size(), before.size(), System.currentTimeMillis() - start);
    }

    /** The views of the recipes JEI lists in a category now: the known ones, and new ones for the rest. */
    private static <T> List<RecipeView> viewsNow(IJeiRuntime runtime, IRecipeCategory<T> category, Lookups maps,
            java.util.Map<Object, RecipeView> byRecipe, java.util.Map<RecipeView, Object> gameIds) {
        final CategoryRead<T> read = new CategoryRead<>(runtime.getRecipeManager(), runtime.getIngredientManager(),
                runtime.getRecipeTransferManager(), category, runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup(),
                NEI_COVERS.contains(category.getRecipeType().getUid().toString()));
        read.takeKnown(maps.byRecipe());
        final List<RecipeView> out = new ArrayList<>(read.recipes.size());
        read.collect(out, false, byRecipe, gameIds, null, false);
        return List.copyOf(out);
    }

    private static List<RecipeView> read(IJeiRuntime runtime) {
        final int generation = LOOKUP_GENERATION.get();
        final IRecipeManager manager = runtime.getRecipeManager();
        final IIngredientManager ingredients = runtime.getIngredientManager();
        final IRecipeTransferManager transfers = runtime.getRecipeTransferManager();
        final IFocusGroup noFocus = runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup();
        final long start = System.currentTimeMillis();
        lightOn = lightEnabled();
        LightRead.reset();
        if (lightOn) {
            try {
                lightBucket = Math.max(1, runtime.getJeiHelpers().getPlatformFluidHelper().bucketVolume());
            } catch (RuntimeException | LinkageError e) {
                lightBucket = 1000;
            }
        }
        fluidSlots.set(0);
        otherSlots.set(0);
        MISSED.clear();
        CARRIED.clear();
        DROPPED.clear();
        final codechicken.nei.recipe.Interner<ItemStack> shared = new codechicken.nei.recipe.Interner<>();
        sharing = shared;
        finishAfterRead = null;
        try {
            return read(runtime, generation, manager, ingredients, transfers, noFocus, start, shared);
        } finally {
            if (sharing == shared) sharing = null;
        }
    }

    /** Set while the read runs a second time because hidden recipes became visible during the first (index thread only). */
    private static boolean readAgainForShown;
    /** Set by a read that showed its recipes before every plugin had the runtime: what is left to do then (index thread only). */
    private static Runnable finishAfterRead;

    private static List<RecipeView> read(IJeiRuntime runtime, int generation, IRecipeManager manager, IIngredientManager ingredients,
            IRecipeTransferManager transfers, IFocusGroup noFocus, long start, codechicken.nei.recipe.Interner<ItemStack> shared) {
        final int changesBefore = CHANGES.get();
        hostBeginRecipeRead();
        final List<CategoryRead<?>> reads = new ArrayList<>();
        int totalRecipes = 0;
        final int threads = readThreads();
        try {
            hostSetReadingRecipes(true);
            try {
                for (IRecipeCategory<?> category : manager.createRecipeCategoryLookup().get().toList()) {
                    // for the types NEI draws itself, only JEI's recipes NEI made no view of (JEI's samples, mods' own classes)
                    final boolean covered = NEI_COVERS.contains(category.getRecipeType().getUid().toString());
                    try {
                        final CategoryRead<?> cr = categoryRead(manager, ingredients, transfers, category, noFocus, covered);
                        reads.add(cr);
                        totalRecipes += cr.recipes.size();
                    } catch (RuntimeException | LinkageError e) {
                        NotEnoughItems.LOGGER.warn("NEI could not read JEI category {}: {}", category.getRecipeType().getUid(),
                                e.toString());
                    }
                }
            } finally {
                hostSetReadingRecipes(false);
            }
            ModCaches.fill(); // caches only one thread may fill (GregTech's material lookup), filled on the game thread
            codechicken.nei.client.Tooltips.takeOffThreadReads();
            readAll(reads, threads);
        } finally {
            hostRecipeReadDone(); // NEI's host builds JEI's lookup index after the read, so the two do not share the processor
        }
        final Collected collected;
        if (hostRuntimeSentPending()) {
            // NEI's host: other mods' plugins get the runtime when JEI's lookup index is built, and in a big pack that takes
            // as long as the read did. Show what was read now. The finish pass then leaves out what those plugins hid and
            // reads again what failed without them
            collected = collectAll(reads, threads, totalRecipes, null, null, false);
            final int total = totalRecipes;
            final List<RecipeView> shown = collected.out;
            final boolean failed = collected.failed;
            finishAfterRead = () -> finish(manager, ingredients, transfers, noFocus, generation, reads, threads, total, shown,
                    failed, shared);
        } else {
            // other mods' plugins got the runtime while this read ran (NEI's host): leave out what they hid there
            final int hideChange = hostAwaitRuntimeSent();
            if (hideChange >= 2 && !readAgainForShown) {
                NotEnoughItems.LOGGER.info("NEI reads JEI's recipes again: a mod added recipes or made hidden ones visible while NEI read them");
                readAgainForShown = true;
                try {
                    return read(runtime, generation, manager, ingredients, transfers, noFocus, start, shared);
                } finally {
                    readAgainForShown = false;
                }
            }
            final Object[] visible = hideChange != 0 ? visibleNow(manager) : null;
            collected = collectAll(reads, threads, totalRecipes, visible == null ? null : (Set<?>) visible[0],
                    visible == null ? null : (Set<?>) visible[1], true);
        }
        if (generation == LOOKUP_GENERATION.get()) {
            lookups = collected.lookups;
            changesRead(changesBefore);
        }
        NotEnoughItems.LOGGER.info("NEI read {} recipes in {} categories from JEI in {} ms, {} threads", collected.out.size(),
                collected.categories, System.currentTimeMillis() - start, threads);
        if (collected.readAgain > 0) {
            NotEnoughItems.LOGGER.warn("NEI read {} JEI recipes again on one thread: they failed while several threads were reading. "
                    + "If recipes are missing, start the game with -Dnei.recipeReadThreads=1", collected.readAgain);
        }
        if (lightOn) logLight();
        NotEnoughItems.LOGGER.info("NEI JEI bridge: {} fluid ingredients became display items, {} others (chemicals ...) carriers; not converted: {}",
                fluidSlots.get(), otherSlots.get(), new java.util.TreeMap<>(MISSED));
        NotEnoughItems.LOGGER.info("NEI JEI bridge: the recipes share {} stacks and {} option lists", shared.values(), shared.lists());
        NotEnoughItems.LOGGER.info("NEI JEI bridge: {} item tooltips read during the read, one at a time", codechicken.nei.client.Tooltips.takeOffThreadReads());
        return collected.out;
    }

    /** The views of one pass over the categories' results, and the lookup tables that go with them. */
    private record Collected(List<RecipeView> out, Lookups lookups, int categories, int readAgain, boolean failed) {}

    /**
     * Goes through every category's results in JEI's order. {@code visibleRecipes} and {@code visibleTypes}, when given,
     * are what JEI shows now: the rest was hidden after it was read and is left out.
     */
    private static Collected collectAll(List<CategoryRead<?>> reads, int threads, int totalRecipes, Set<?> visibleRecipes,
            Set<?> visibleTypes, boolean tellHost) {
        final java.util.Map<String, List<RecipeView>> byType = new java.util.HashMap<>();
        final java.util.Map<RecipeView, Object> gameIds = new java.util.IdentityHashMap<>();
        final java.util.Set<RecipeView> lastTabs = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final List<RecipeView> out = new ArrayList<>(totalRecipes);
        final java.util.Map<Object, RecipeView> byRecipe = totalRecipes > 64
                ? new java.util.IdentityHashMap<>(totalRecipes)
                : new java.util.IdentityHashMap<>();
        int categories = 0;
        int readAgain = 0;
        boolean failed = false;
        for (CategoryRead<?> read : reads) {
            try {
                if (visibleTypes != null && !visibleTypes.contains(read.category.getRecipeType().getUid().toString())) continue;
                final int before = out.size();
                readAgain += read.collect(out, threads > 1, byRecipe, gameIds, visibleRecipes, tellHost);
                failed |= read.failed;
                if (read.meta.tags()) lastTabs.addAll(out.subList(before, out.size()));
                if (out.size() > before) categories++;
                byType.put(read.category.getRecipeType().getUid().toString(), List.copyOf(out.subList(before, out.size())));
            } catch (RuntimeException | LinkageError e) {
                failed = true;
                NotEnoughItems.LOGGER.warn("NEI could not read JEI category {}: {}", read.category.getRecipeType().getUid(),
                        e.toString());
            }
        }
        return new Collected(out, new Lookups(byType, byRecipe, gameIds, lastTabs), categories, readAgain, failed);
    }

    private static void startFinish(Runnable finish) {
        final Thread thread = new Thread(finish, "NEI recipe finish");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        thread.setContextClassLoader(Thread.currentThread().getContextClassLoader());
        thread.start();
    }

    /**
     * The second half of a read that showed its recipes before other mods' plugins had the runtime (NEI's host). Waits for
     * them on its own thread, then goes through the results again if they hid or added recipes or a recipe could not be
     * read without them, and has the index built again when that changed anything. Until then the first result answers.
     */
    private static void finish(IRecipeManager manager, IIngredientManager ingredients, IRecipeTransferManager transfers,
            IFocusGroup noFocus, int generation, List<CategoryRead<?>> firstReads, int threads, int totalRecipes,
            List<RecipeView> shown, boolean failed, codechicken.nei.recipe.Interner<ItemStack> shared) {
        try {
            int change;
            do { // the wait gives up after ten minutes; a huge pack's lookup index may need longer
                change = hostAwaitRuntimeSent();
            } while (hostRuntimeSentPending() && generation == LOOKUP_GENERATION.get());
            final int changesBefore = CHANGES.get();
            synchronized (NEIJeiPlugin.class) {
                if (generation != LOOKUP_GENERATION.get() || cache != shown) return; // JEI stopped, or was read again
                if (change == 2) {
                    NotEnoughItems.LOGGER.info("NEI reads JEI's recipes again: a mod made hidden recipes visible after NEI read them");
                    cache = null;
                    net.minecraft.client.Minecraft.getInstance().execute(codechicken.nei.recipe.RecipeIndex::invalidateKeeping);
                    return;
                }
            }
            if (change == 0 && !failed) return;
            final long start = System.currentTimeMillis();
            List<CategoryRead<?>> reads = firstReads;
            final boolean[] addedListed = { false };
            if (change == 3) {
                // a plugin added recipes when it got the runtime (NTM's arc furnace does). What is read stays, and the
                // pass below reads the new ones: reading a huge pack a second time took as long as the first time
                reads = withAdded(manager, ingredients, transfers, noFocus, firstReads, addedListed);
                totalRecipes = 0;
                for (CategoryRead<?> read : reads) totalRecipes += read.recipes.size();
            }
            final Object[] visible = change != 0 ? visibleNow(manager) : null;
            final boolean share = sharing == null; // recipes read again here share their stacks with the first pass
            if (share) sharing = shared;
            final Collected collected;
            try {
                collected = collectAll(reads, threads, totalRecipes, visible == null ? null : (Set<?>) visible[0],
                        visible == null ? null : (Set<?>) visible[1], true);
            } finally {
                if (share && sharing == shared) sharing = null;
            }
            if (sameViews(collected.out, shown)) {
                if (addedListed[0]) hostAddedTypesRead();
                if (change != 0) changesRead(changesBefore);
                return;
            }
            synchronized (NEIJeiPlugin.class) {
                if (generation != LOOKUP_GENERATION.get() || cache != shown) return;
                lookups = collected.lookups;
                cache = collected.out;
                if (change != 0) changesRead(changesBefore);
            }
            if (addedListed[0]) hostAddedTypesRead();
            codechicken.nei.recipe.RecipeCache.writeLater(collected.out);
            net.minecraft.client.Minecraft.getInstance().execute(codechicken.nei.recipe.RecipeIndex::invalidateKeeping);
            NotEnoughItems.LOGGER.info("NEI went through JEI's recipes again after every plugin had JEI's runtime: {} recipes in {} categories now, {} recipes before ({} ms)",
                    collected.out.size(), collected.categories, shown.size(), System.currentTimeMillis() - start);
        } catch (RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.warn("NEI could not go through JEI's recipes again after every plugin had JEI's runtime: {}", e.toString());
        }
    }

    /**
     * The categories as JEI lists them now, for a pass after a mod added recipes. A category without new recipes is the
     * one that was read. One with new recipes keeps what was read of it, and {@link CategoryRead#collect} reads the rest.
     * {@code allListed[0]} is set when every category with new recipes could be listed.
     */
    private static List<CategoryRead<?>> withAdded(IRecipeManager manager, IIngredientManager ingredients,
            IRecipeTransferManager transfers, IFocusGroup noFocus, List<CategoryRead<?>> reads, boolean[] allListed) {
        final java.util.Map<IRecipeCategory<?>, CategoryRead<?>> read = new java.util.IdentityHashMap<>();
        for (CategoryRead<?> r : reads) read.put(r.category, r);
        final Set<String> added = hostAddedTypes();
        final List<CategoryRead<?>> out = new ArrayList<>(reads.size() + 8);
        boolean all = true;
        hostSetReadingRecipes(true);
        try {
            for (IRecipeCategory<?> category : manager.createRecipeCategoryLookup().get().toList()) {
                final String uid = category.getRecipeType().getUid().toString();
                final CategoryRead<?> before = read.get(category);
                if (before != null && added != null && !added.contains(uid)) {
                    out.add(before);
                    continue;
                }
                try {
                    out.add(categoryReadAfter(manager, ingredients, transfers, category, noFocus, NEI_COVERS.contains(uid), before));
                } catch (RuntimeException | LinkageError e) {
                    NotEnoughItems.LOGGER.warn("NEI could not read JEI category {}: {}", uid, e.toString());
                    if (before != null) out.add(before);
                    all = false; // the host keeps answering lookups for the added recipes itself
                }
            }
        } finally {
            hostSetReadingRecipes(false);
        }
        allListed[0] = all;
        return out;
    }

    @SuppressWarnings("unchecked")
    private static <T> CategoryRead<?> categoryReadAfter(IRecipeManager manager, IIngredientManager ingredients,
            IRecipeTransferManager transfers, IRecipeCategory<T> category, IFocusGroup noFocus, boolean covered,
            CategoryRead<?> before) {
        final CategoryRead<T> now = new CategoryRead<>(manager, ingredients, transfers, category, noFocus, covered);
        if (before == null) return now;
        // named by the host, but the list is the one that was read: nothing was added after all
        return now.takeResults((CategoryRead<T>) before) ? before : now;
    }

    private static boolean sameViews(List<RecipeView> a, List<RecipeView> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != b.get(i)) return false;
        }
        return true;
    }

    /** One line for the totals of the light read and one for each category that read recipes the full way. */
    private static void logLight() {
        long light = 0;
        long full = 0;
        final List<String> lines = new ArrayList<>();
        for (var e : LightRead.cats().entrySet()) {
            final LightRead.Cat cat = e.getValue();
            light += cat.light.get();
            full += cat.full.get();
            if (cat.full.get() > 0) {
                lines.add(e.getKey().getRecipeType().getUid() + ": " + cat.light.get() + " light, " + cat.full.get() + " full"
                        + (cat.offReason != null ? " (" + cat.offReason + ")" : "") + (cat.reasons.isEmpty() ? "" : " " + cat.reasons));
            }
            if (cat.noView.get() > 0) {
                lines.add(e.getKey().getRecipeType().getUid() + ": " + cat.noView.get() + " without a view, first " + cat.firstNoView);
            }
        }
        NotEnoughItems.LOGGER.info("NEI light read: {} recipes read without JEI's layout, {} with it", light, full);
        java.util.Collections.sort(lines);
        for (String line : lines) NotEnoughItems.LOGGER.info("NEI light read: {}", line);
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
            thread.setPriority(Thread.NORM_PRIORITY - 1); // as the index thread: frames come first where the system honours it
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
        /** no layout because the recipe's ingredients are hidden (NEI's host says so): nothing to show now, read again by a later pass */
        private static final Object HIDDEN = new Object();

        final IRecipeCategory<T> category;
        final List<T> recipes;
        private final JeiShared<T> shared;
        final Meta meta;
        private final Object[] results;
        /** The first recipe at which a batch counted GIVE_UP_AFTER failures in a row: no recipe after it is used. */
        private final java.util.concurrent.atomic.AtomicInteger lastNeeded = new java.util.concurrent.atomic.AtomicInteger(Integer.MAX_VALUE);
        /** Whether the last {@link #collect} met a recipe that could not be read, or one whose ingredients are hidden. */
        boolean failed;

        CategoryRead(IRecipeManager manager, IIngredientManager ingredients, IRecipeTransferManager transfers,
                IRecipeCategory<T> category, IFocusGroup noFocus, boolean covered) {
            this.shared = new JeiShared<>(manager, ingredients, transfers, category, noFocus);
            this.category = category;
            this.meta = Meta.of(manager, category);
            final var all = manager.createRecipeLookup(category.getRecipeType()).get();
            this.recipes = covered ? all.filter(r -> !RecipeSources.ownHas(gameRecipeId(r))).toList() : all.toList();
            this.results = new Object[recipes.size()];
        }

        boolean gaveUp() {
            return lastNeeded.get() != Integer.MAX_VALUE;
        }

        /**
         * Takes what {@code before} made of the recipes this category still has: recipes were added to it since. True
         * when the two have the same recipes, so {@code before} can stand for this one.
         */
        boolean takeResults(CategoryRead<T> before) {
            final int had = before.recipes.size();
            int same = 0; // new recipes come after the old ones, so the lists usually begin the same
            while (same < had && same < recipes.size() && before.recipes.get(same) == recipes.get(same)) {
                results[same] = before.results[same];
                same++;
            }
            if (same == had) return had == recipes.size();
            final java.util.Map<Object, Object> made = new java.util.IdentityHashMap<>();
            final Object twice = new Object(); // a recipe the list holds twice is read again: each place has a view of its own
            for (int i = same; i < had; i++) {
                final Object result = before.results[i];
                if (made.putIfAbsent(before.recipes.get(i), result == null ? twice : result) != null) made.put(before.recipes.get(i), twice);
            }
            for (int i = same; i < recipes.size(); i++) {
                final Object result = made.get(recipes.get(i));
                results[i] = result == twice ? null : result;
            }
            return false;
        }

        /** Takes the views NEI already has of this category's recipes. One the list holds twice is read again: each place has its own view. */
        void takeKnown(java.util.Map<Object, RecipeView> known) {
            final Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (int i = 0; i < results.length; i++) {
                final RecipeView view = known.get(recipes.get(i));
                if (view != null && seen.add(view) && drawnBy(view, category)) results[i] = view;
            }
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
            return layOut(shared, recipe, meta);
        }

        /**
         * Adds this category's views to {@code out} in JEI's order and records them in {@code byRecipe}. Returns how many recipes
         * failed on a reader thread but were read here. {@code visible}, when given, holds the recipes JEI still shows (by
         * identity): the others were hidden while they were read and are left out.
         */
        int collect(List<RecipeView> out, boolean threaded, java.util.Map<Object, RecipeView> byRecipe,
                java.util.Map<RecipeView, Object> gameIds, Set<?> visible, boolean tellHost) {
            int readAgain = 0;
            int failedInARow = 0;
            boolean anyFailed = false;
            boolean anyHidden = false;
            for (int i = 0; i < recipes.size(); i++) {
                // A JEI whose category throws for every recipe (15.59's grindstone in a big pack) logs a long error for
                // each one; 14000 of them filled the log past a million lines. Give up on the category.
                if (failedInARow == GIVE_UP_AFTER) {
                    NotEnoughItems.LOGGER.warn("NEI stopped reading JEI category {}: {} recipes in a row could not be laid out; {} of its {} recipes left out. {}",
                            category.getRecipeType().getUid(), GIVE_UP_AFTER, recipes.size() - i, recipes.size(),
                            FIRST_FAILURE.getOrDefault(category, ""));
                    break;
                }
                if (visible != null && !visible.contains(recipes.get(i))) continue;
                Object result = results[i];
                // a hidden recipe is asked about again by the pass that follows other plugins getting the runtime: one of
                // them may have made its ingredients visible
                if (result == null || threaded && (result == FAILED || result == VIEW_FAILED) || tellHost && result == HIDDEN) {
                    final Object again = read(recipes.get(i));
                    if (result != null && again != FAILED && again != VIEW_FAILED) readAgain++;
                    result = again;
                    results[i] = again; // a later pass (finish) takes the same view, and tries a failed one once more
                }
                if (result == FAILED) {
                    failedInARow++;
                    anyFailed = true;
                } else if (result == VIEW_FAILED) {
                    failedInARow = 1;
                    anyFailed = true;
                } else {
                    failedInARow = 0;
                    if (result == HIDDEN) anyHidden = true;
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
            failed = anyFailed || anyHidden; // either way a later pass has something to ask again
            // not from a first pass that a finish pass follows: that one knows which recipes are hidden, and telling the
            // host makes it index the category at once, which would wait for the index being built in the background
            if (anyFailed && tellHost) hostMarkReadFailed(category.getRecipeType().getUid().toString());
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
    private static <T> Object layOut(JeiShared<T> shared, T recipe, Meta meta) {
        if (lightOn) {
            final Object light = lightOut(shared, recipe, meta);
            if (light != null) return light;
        }
        return fullLayOut(shared, recipe, meta);
    }

    /** The first recipe of each category that JEI made no layout of, for the log line when NEI gives up on the category. */
    private static final java.util.Map<IRecipeCategory<?>, String> FIRST_FAILURE = new java.util.concurrent.ConcurrentHashMap<>();

    private static void noteFailure(IRecipeCategory<?> category, Object recipe, Throwable thrown) {
        if (FIRST_FAILURE.containsKey(category)) return;
        String text;
        try {
            text = String.valueOf(recipe);
        } catch (RuntimeException | LinkageError e) {
            text = recipe.getClass().getName();
        }
        if (text.length() > 600) text = text.substring(0, 600) + "...";
        FIRST_FAILURE.putIfAbsent(category, (thrown != null ? thrown.toString()
                : "JEI made no layout (it logged an error, or every ingredient of the recipe is hidden)") + ", first for " + text);
    }

    private static <T> Object fullLayOut(JeiShared<T> shared, T recipe, Meta meta) {
        final IRecipeLayoutDrawable<T> layout;
        try {
            layout = shared.manager().createRecipeLayoutDrawable(shared.category(), recipe, shared.focus()).orElse(null);
        } catch (RuntimeException | LinkageError e) {
            noteFailure(shared.category(), recipe, e);
            return CategoryRead.FAILED; // a broken recipe of a mod must not hide the rest
        }
        if (layout == null) {
            if (hostRecipeHidden(shared.category(), recipe)) return CategoryRead.HIDDEN;
            noteFailure(shared.category(), recipe, null);
            return CategoryRead.FAILED;
        }
        try {
            final var area = layout.getRectWithBorder();
            final int pad = (area.getWidth() - layout.getRect().getWidth()) / 2; // JEI's border, 4 or 0
            final String tab = meta.title() != null ? meta.title() : shaped(recipe) ? "Shaped Crafting" : "Shapeless Crafting";
            final JeiDrawn<T> drawn = new JeiDrawn<>(shared, recipe, area.getWidth(), area.getHeight(), pad);
            final RecipeView view = view(tab, meta.station(), meta.stations(), layout.getRecipeSlotsView().getSlotViews(), recipe,
                    drawn, meta.tags());
            // JEI lays the page out and draws it, so it is shown (Tetra's module pages, Tinkers' stat pages: no slot that holds an item)
            if (view == null) return slotless(shared, recipe, tab, meta, drawn);
            List<SlotView> unseen = List.of();
            try {
                unseen = unseen(LightRead.unseen(shared.category(), recipe, shared.focus(), shared.ingredients(), lightBucket));
            } catch (RuntimeException | LinkageError e) {
                NotEnoughItems.LOGGER.debug("Invisible ingredients of a {} page: {}", shared.category().getRecipeType().getUid(), e.toString());
            }
            return unseen.isEmpty() ? view : new RecipeView(view.title(), view.station(), view.slots(), view.info(), view.crafting(),
                    view.drawn(), view.stations(), unseen);
        } catch (RuntimeException | LinkageError e) {
            return CategoryRead.VIEW_FAILED;
        }
    }

    /**
     * A page JEI draws that has no slot with an item in it. Its items are the ones JEI's lookups know it by (invisible
     * ingredients count), so R and U on them find the page; it is drawn by the category as every other page.
     */
    private static <T> RecipeView slotless(JeiShared<T> shared, T recipe, String tab, Meta meta, JeiDrawn<T> drawn) {
        final List<SlotView> out = new ArrayList<>(4);
        try {
            final var supplier = shared.manager().getRecipeIngredients(shared.category(), recipe);
            int inputs = 0;
            for (ITypedIngredient<?> typed : supplier.getIngredients(RecipeIngredientRole.INPUT)) {
                if (inputs >= MAX_INPUTS) break;
                final ItemStack stack = asStack(typed);
                if (stack.isEmpty()) continue;
                out.add(new SlotView(inputs % 3, inputs / 3, share(List.of(stack)), false, true));
                inputs++;
            }
            int outputs = 0;
            for (ITypedIngredient<?> typed : supplier.getIngredients(RecipeIngredientRole.OUTPUT)) {
                if (outputs >= OUTPUT_ROWS.length) break;
                final ItemStack stack = asStack(typed);
                if (stack.isEmpty()) continue;
                out.add(new SlotView(5, OUTPUT_ROWS[outputs++], share(List.of(stack)), true, true));
            }
        } catch (RuntimeException | LinkageError e) {
            out.clear(); // the page is shown without them
        }
        return new RecipeView(tab, meta.station(), List.copyOf(out), "", RecipeView.Crafting.NONE, drawn, meta.stations());
    }

    // ---- the light read (option recipeLightRead, see LightRead): setRecipe against a builder of NEI's own ----

    /** Whether the read that is running (or ran last) uses the light read; decided when a read starts. */
    private static volatile boolean lightOn;
    /** GregTech's recipes read straight from the GTRecipe ({@link GtRead}); {@code -Dnei.lightReadGt=false} turns it off. */
    private static final boolean lightGt = Boolean.parseBoolean(System.getProperty("nei.lightReadGt", "true"));
    /** One bucket in the loader's fluid unit (1000, or 81000 on Fabric), read from JEI when a read starts. */
    private static volatile long lightBucket = 1000;

    /** NEI's option recipeLightRead, or {@code -Dnei.recipeLightRead=<true|false>} over it. */
    static boolean lightEnabled() {
        final String property = System.getProperty("nei.recipeLightRead");
        return property != null ? Boolean.parseBoolean(property) : codechicken.nei.NEIConfig.RECIPE_LIGHT_READ.getAsBoolean();
    }

    /**
     * One JEI recipe as NEI's view without JEI's layout: null when this recipe has to be read the full way (the category
     * is read with JEI's layout, or the light builder met something it can't answer for). Otherwise the view or
     * {@link CategoryRead#NO_VIEW}.
     */
    private static <T> Object lightOut(JeiShared<T> shared, T recipe, Meta meta) {
        final IRecipeCategory<T> category = shared.category();
        final LightRead.Cat cat = LightRead.cat(category);
        if (cat.state == 2) {
            cat.full.incrementAndGet();
            return null;
        }
        if (cat.state == 0 && !calibrate(shared, recipe, cat)) {
            cat.full.incrementAndGet();
            return null;
        }
        if (cat.state != 1) {
            cat.full.incrementAndGet();
            return null;
        }
        try {
            final List<LightRead.Slot> slots = lightGt && GtRead.handles(recipe) ? GtRead.slots(recipe, shared.ingredients())
                    : LightRead.record(category, recipe, shared.focus(), shared.ingredients(), meta.tags(), lightBucket);
            final String tab = meta.title() != null ? meta.title() : shaped(recipe) ? "Shaped Crafting" : "Shapeless Crafting";
            final RecipeView view = lightView(tab, meta.station(), meta.stations(), slots, recipe,
                    new JeiDrawn<>(shared, recipe, cat.width, cat.height, cat.pad), meta.tags(), shared.ingredients());
            if (view == null) {
                // no items to show: let JEI's own layout decide, the same as with the option off
                if (cat.noView.incrementAndGet() == 1) cat.firstNoView = recipe.getClass().getName() + " " + slots.size() + " slots";
                cat.full.incrementAndGet();
                return null;
            }
            cat.light.incrementAndGet();
            return view;
        } catch (LightRead.Unsupported e) {
            lightFallback(category, cat, e.getMessage());
        } catch (RuntimeException | LinkageError e) {
            lightFallback(category, cat, e.getClass().getSimpleName());
        }
        return null;
    }

    private static void lightFallback(IRecipeCategory<?> category, LightRead.Cat cat, String reason) {
        final int full = cat.full.incrementAndGet();
        cat.reasons.computeIfAbsent(String.valueOf(reason), k -> new java.util.concurrent.atomic.LongAdder()).increment();
        if (full >= 20 && full > 3L * cat.light.get()) LightRead.off(category, cat, "light read gave up on " + full + " recipes: " + cat.reasons.keySet());
    }

    /**
     * Makes JEI's real layout of one recipe of the category, once, to find out how big a recipe of the category is drawn
     * (the light read has no layout to ask): the category's width and height plus JEI's border. A category whose layout
     * is another size than its width and height say is read the full way. False when no layout came out.
     */
    private static <T> boolean calibrate(JeiShared<T> shared, T recipe, LightRead.Cat cat) {
        synchronized (cat) {
            if (cat.state != 0) return cat.state == 1;
            final IRecipeCategory<T> category = shared.category();
            try {
                final IRecipeLayoutDrawable<T> layout = shared.manager().createRecipeLayoutDrawable(category, recipe, shared.focus())
                        .orElse(null);
                if (layout == null) {
                    if (cat.sinceLight.incrementAndGet() >= 3) LightRead.off(category, cat, "JEI made no layout of its first recipes");
                    return false;
                }
                final var area = layout.getRectWithBorder();
                final var rect = layout.getRect();
                final int pad = (area.getWidth() - rect.getWidth()) / 2;
                if (rect.getWidth() != category.getWidth() || rect.getHeight() != category.getHeight()
                        || area.getWidth() != rect.getWidth() + 2 * pad || area.getHeight() != rect.getHeight() + 2 * pad) {
                    LightRead.off(category, cat, "its layout is " + rect.getWidth() + "x" + rect.getHeight() + " but the category says "
                            + category.getWidth() + "x" + category.getHeight());
                    return false;
                }
                cat.width = area.getWidth();
                cat.height = area.getHeight();
                cat.pad = pad;
                cat.state = 1;
                return true;
            } catch (RuntimeException | LinkageError e) {
                if (cat.sinceLight.incrementAndGet() >= 3) LightRead.off(category, cat, "JEI could not lay out its first recipes: " + e);
                return false;
            }
        }
    }

    /** What the light builder kept of one recipe as NEI's view: the same rules as {@link #view}, for slots of {@link LightRead}. */
    private static RecipeView lightView(String title, ItemStack station, List<ItemStack> stations, List<LightRead.Slot> slots,
            Object recipe, RecipeView.Drawn drawn, boolean renderOnlyInputs, IIngredientManager ingredients) {
        final List<SlotView> out = new ArrayList<>(slots.size());
        final Facts.Matcher facts = Facts.matcher(recipe);
        int inputs = 0;
        int outputs = 0;
        for (LightRead.Slot slot : slots) {
            if (slot.unseen) continue;
            final boolean output = slot.role == RecipeIngredientRole.OUTPUT;
            List<ItemStack> options = List.copyOf(slot.options);
            final int slotAmount = lightAmount(slot, options, ingredients);
            if (slotAmount > 0) {
                final List<ItemStack> scaled = new ArrayList<>(options.size());
                for (int i = 0, n = options.size(); i < n; i++) {
                    final ItemStack s = share(options.get(i), slotAmount);
                    FluidDisplay.markFluid(s);
                    scaled.add(s);
                }
                options = scaled;
            }
            options = share(options);
            if (output) {
                SlotView view = new SlotView(5, OUTPUT_ROWS[Math.min(outputs++, OUTPUT_ROWS.length - 1)], options, true, true);
                final SlotView known = facts.apply(view);
                if (known != view) {
                    view = known;
                } else {
                    // the full read looks at the whole tooltip when the category drew the slot itself
                    if (slot.customRenderer) throw new LightRead.Unsupported("custom renderer on an output");
                    final List<Component> lines = slot.callbackLines(ingredients);
                    if (lines == null) throw new LightRead.Unsupported("tooltip callback failed");
                    view = view.withFacts(ChanceDetect.rateIn(lines), true, null);
                }
                out.add(view);
            } else {
                out.add(facts.apply(new SlotView(Math.min(inputs, MAX_INPUTS - 1) % 3, Math.min(inputs, MAX_INPUTS - 1) / 3,
                        options, false, true)));
                inputs++;
            }
        }
        if (out.isEmpty()) return null;
        return new RecipeView(title, station, List.copyOf(out), "", RecipeView.Crafting.NONE, drawn, stations, unseen(slots));
    }

    /** The invisible ingredients among these slots, for the lookups. */
    private static List<SlotView> unseen(List<LightRead.Slot> slots) {
        List<SlotView> out = null;
        for (LightRead.Slot slot : slots) {
            if (!slot.unseen) continue;
            if (out == null) out = new ArrayList<>(2);
            out.add(SlotView.unseen(share(slot.options), slot.role == RecipeIngredientRole.OUTPUT));
        }
        return out == null ? List.of() : List.copyOf(out);
    }

    /** {@link #slotAmount} for a light slot: the amount a fluid-as-item's tooltip callback names. */
    @SuppressWarnings("deprecation")
    private static int lightAmount(LightRead.Slot slot, List<ItemStack> options, IIngredientManager ingredients) {
        final ItemStack first = options.get(0);
        // the same tests as slotAmount, the dear one (the item's name as text) last
        if (first.getCount() > 1 || !first.hasTag()) return 0;
        if (FluidDisplay.subtypeOf(first).isEmpty() || !FluidDisplay.namedLikeFluid(first)) return 0;
        // the full read asks the slot's whole tooltip: only the callbacks' lines are known here
        if (slot.customRenderer || !slot.hasCallbacks()) throw new LightRead.Unsupported("fluid item amount from the tooltip");
        final List<Component> lines = slot.callbackLines(ingredients);
        if (lines == null) throw new LightRead.Unsupported("tooltip callback failed");
        final int amount = FluidDisplay.amountIn(lines);
        // the full read also saw the slot's own tooltip (a fluid renderer's amount): when the callbacks say none, ask JEI's layout
        if (amount == 0 && slot.fluidRenderer) throw new LightRead.Unsupported("fluid item amount not in the callbacks");
        return amount;
    }

    /** A stack's display item as the light read makes it: items as in {@link #asStack}, fluids as their display item, the rest typed first. */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    static ItemStack lightStack(Object ingredient, mezz.jei.api.ingredients.IIngredientType<?> type, IIngredientManager ingredients) {
        if (ingredient instanceof ItemStack stack) {
            // JEI's own validity check of an item, whose failure makes JEI refuse the whole recipe
            try {
                if (!ingredients.getIngredientHelper(VanillaTypes.ITEM_STACK).isValidIngredient(stack)) return ItemStack.EMPTY;
            } catch (RuntimeException e) {
                throw new LightRead.Unsupported("item validity check threw " + e.getClass().getSimpleName());
            }
            final int amount = FluidDisplay.itemFluidAmount(stack);
            return shareRebuilt(stack, amount > 0 ? amount : stack.getCount());
        }
        try {
            final mezz.jei.api.ingredients.IIngredientType t = type != null ? type : ingredients.getIngredientType(ingredient);
            // JEI drops what its type's helper calls invalid when it takes an ingredient for display
            if (!ingredients.getIngredientHelper(t).isValidIngredient(ingredient)) return ItemStack.EMPTY;
            final net.minecraft.world.level.material.Fluid fluid = fluidOf(ingredient);
            if (fluid != null) return lightFluid(fluid, NotEnoughItems.platform().fluidAmount(ingredient));
            final var typed = ingredients.createTypedIngredient(t, ingredient);
            return typed.isPresent() ? asStack((ITypedIngredient<?>) typed.get()) : ItemStack.EMPTY;
        } catch (RuntimeException e) {
            return ItemStack.EMPTY;
        }
    }

    /** A fluid as its display item with this many millibuckets. */
    static ItemStack lightFluid(net.minecraft.world.level.material.Fluid fluid, long millibuckets) {
        final ItemStack stack = FluidDisplay.stackOf(fluid, millibuckets);
        if (stack.isEmpty()) missed("fluid without display item: " + fluid);
        else fluidSlots.incrementAndGet();
        return stack.isEmpty() ? stack : share(stack, stack.getCount());
    }

    /** An item as itself, a fluid as its display item (so fluids are looked up like items), anything else as nothing. */
    static ItemStack asStack(ITypedIngredient<?> typed) {
        final Object ingredient = typed.getIngredient();
        if (ingredient instanceof ItemStack stack) {
            if (stack.isEmpty()) return ItemStack.EMPTY;
            final int amount = FluidDisplay.itemFluidAmount(stack); // a fluid that is an item: the amount is its count
            return share(stack, amount > 0 ? amount : stack.getCount());
        }
        final net.minecraft.world.level.material.Fluid fluid = fluidOf(ingredient);
        if (fluid != null) return lightFluid(fluid, NotEnoughItems.platform().fluidAmount(ingredient));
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

    /**
     * {@link #share} for a stack straight from a recipe: JEI makes its own stack of every ingredient (a new stack of the item
     * and a copy of the tag), and mods hook the stack's constructor to add default tags (Ender Chests' owner, Tinkers'
     * damage), so the stacks JEI hands NEI have those tags. Where the shared stack is new it is built the same way.
     */
    private static ItemStack shareRebuilt(ItemStack stack, int count) {
        final codechicken.nei.recipe.Interner<ItemStack> in = sharing;
        final Object key = new SharedKey(stack.getItem(), count, stack.getTag());
        return in == null ? rebuilt(stack, count) : in.value(key, () -> rebuilt(stack, count));
    }

    private static ItemStack rebuilt(ItemStack stack, int count) {
        final ItemStack made = new ItemStack(stack.getItem(), count);
        if (stack.getTag() != null) made.setTag(stack.getTag().copy());
        return made;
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
        // cheap checks first (same order as lightAmount): avoids calling getHoverName() on millions of plain slots
        if (first.getCount() > 1 || FluidDisplay.is(first) || !first.hasTag()) return 0;
        if (FluidDisplay.subtypeOf(first).isEmpty() || !FluidDisplay.namedLikeFluid(first)) return 0;
        if (!(slot instanceof IRecipeSlotDrawable drawable)) return 0;
        try {
            return FluidDisplay.amountIn(codechicken.nei.client.Tooltips.offThread(drawable::getTooltip));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static RecipeView view(String title, ItemStack station, List<ItemStack> stations, List<IRecipeSlotView> slots,
            Object recipe, RecipeView.Drawn drawn, boolean renderOnlyInputs) {
        final List<SlotView> out = new ArrayList<>(slots.size());
        final Facts.Matcher facts = Facts.matcher(recipe);
        int inputs = 0;
        int outputs = 0;
        boolean anyItem = false;

        for (int si = 0, sn = slots.size(); si < sn; si++) {
            final IRecipeSlotView slot = slots.get(si);
            final RecipeIngredientRole role = slot.getRole();
            // the machine icon in the arrow is a crafting station / render-only slot: drawn by the layout, not an input.
            // A tag page shows the tag's items in render-only slots: they are its inputs, so each item's uses list it
            final boolean input = role == RecipeIngredientRole.INPUT || renderOnlyInputs && role == RecipeIngredientRole.RENDER_ONLY;
            // GregTech draws an input a craft leaves in the machine (a programmed circuit, a mold) as a catalyst slot. Such a
            // slot is an ingredient only when the recipe's own facts name its item as a kept input; any other catalyst slot
            // is the machine.
            final boolean kept = !input && role == RecipeIngredientRole.CATALYST && facts != Facts.NONE;
            if (!input && !kept && role != RecipeIngredientRole.OUTPUT) continue;
            final boolean output = role == RecipeIngredientRole.OUTPUT;
            ItemStack firstOpt = null;
            List<ItemStack> multiOpts = null;
            final var it = slot.getAllIngredients().iterator();
            while (it.hasNext()) {
                final ItemStack s = asStack(it.next());
                if (s.isEmpty()) continue;
                if (firstOpt == null) {
                    firstOpt = s;
                } else {
                    if (multiOpts == null) {
                        multiOpts = new ArrayList<>(4);
                        multiOpts.add(firstOpt);
                    }
                    multiOpts.add(s);
                    if (multiOpts.size() >= MAX_OPTIONS) break;
                }
            }
            if (firstOpt == null) continue; // an ingredient without an id (energy ...): the layout draws it
            List<ItemStack> options = multiOpts != null ? multiOpts : List.of(firstOpt);
            if (kept) {
                final SlotView plain = new SlotView(Math.min(inputs, MAX_INPUTS - 1) % 3, Math.min(inputs, MAX_INPUTS - 1) / 3,
                        share(options), false, true);
                final SlotView known = facts.apply(plain);
                if (known == plain || known.consumed()) continue;
                out.add(known);
                inputs++;
                anyItem = true;
                continue;
            }
            anyItem = true;
            final int slotAmount = slotAmount(slot, options);
            if (slotAmount > 0) {
                // the shared stacks never change: the amount makes other ones
                if (options.size() == 1) {
                    final ItemStack s = share(options.get(0), slotAmount);
                    FluidDisplay.markFluid(s);
                    options = List.of(s);
                } else {
                    final List<ItemStack> scaled = new ArrayList<>(options.size());
                    for (int i = 0, n = options.size(); i < n; i++) {
                        final ItemStack s = share(options.get(i), slotAmount);
                        FluidDisplay.markFluid(s);
                        scaled.add(s);
                    }
                    options = scaled;
                }
            }
            options = share(options);

            // grid positions only matter to lookups and the transfer; extra slots share the last cell
            if (output) {
                // a result that drops only sometimes: the recipe's mod says (GregTech, Create, a registered provider), else the tooltip
                SlotView view = new SlotView(5, OUTPUT_ROWS[Math.min(outputs++, OUTPUT_ROWS.length - 1)], options, true, true);
                final SlotView known = facts.apply(view);
                view = known != view ? known : view.withFacts(ChanceDetect.tooltipRate(slot), true, null);
                out.add(view);
            }
            else {
                out.add(facts.apply(new SlotView(Math.min(inputs, MAX_INPUTS - 1) % 3, Math.min(inputs, MAX_INPUTS - 1) / 3,
                        options, false, true)));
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

        /** JEI's crafting category, or null while it has none. */
        @SuppressWarnings("unchecked")
        private IRecipeCategory<net.minecraft.world.item.crafting.CraftingRecipe> category() {
            if (category == null) {
                category = (IRecipeCategory<net.minecraft.world.item.crafting.CraftingRecipe>) runtime.getRecipeManager()
                        .createRecipeCategoryLookup().limitTypes(List.of(RecipeTypes.CRAFTING)).get().findFirst().orElse(null);
            }
            return category;
        }

        private AbstractContainerMenu gridMenu;
        private codechicken.nei.recipe.CraftingBridge.Grid grid;
        private long gridAt;
        private boolean gridFailed;

        /** Asked every frame, so read a few times a second: a mod's menu can open and close its grid. */
        @Override
        public codechicken.nei.recipe.CraftingBridge.Grid grid(AbstractContainerMenu menu) {
            final long now = System.currentTimeMillis();
            if (menu != gridMenu || now - gridAt >= 250) {
                gridMenu = menu;
                gridAt = now;
                grid = null;
                try {
                    grid = readGrid(menu);
                } catch (RuntimeException | LinkageError | ReflectiveOperationException e) {
                    if (!gridFailed) NotEnoughItems.LOGGER.warn("NEI could not read a crafting grid from JEI: {}", e.toString());
                    gridFailed = true;
                }
            }
            return grid;
        }

        /**
         * The slots a mod registered with JEI for crafting in this menu ({@code IRecipeTransferInfo}). JEI has no call that
         * gives them back, so they are read from its basic transfer handler. A handler a mod wrote itself says nothing
         * about slots, and the menus NEI's server crafts at keep their own way.
         */
        private codechicken.nei.recipe.CraftingBridge.Grid readGrid(AbstractContainerMenu menu) throws ReflectiveOperationException {
            if (codechicken.nei.net.CraftServer.isModdedCrafting(menu) || category() == null) return null;
            final Player player = Minecraft.getInstance().player;
            if (player == null) return null;
            final Object handler = runtime.getRecipeTransferManager().getRecipeTransferHandler(menu, category()).orElse(null);
            Class<?> type = handler == null ? null : handler.getClass();
            while (type != null && !type.getName().equals("mezz.jei.library.transfer.BasicRecipeTransferHandler")) {
                type = type.getSuperclass();
            }
            if (type == null) return null;

            final var recipe = runtime.getRecipeManager().createRecipeLookup(RecipeTypes.CRAFTING).get().findFirst().orElse(null);
            if (recipe == null) return null;
            List<?> slots = null;
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (field.getType() != mezz.jei.api.recipe.transfer.IRecipeTransferInfo.class) continue;
                field.setAccessible(true);
                @SuppressWarnings("unchecked")
                final var info = (mezz.jei.api.recipe.transfer.IRecipeTransferInfo<AbstractContainerMenu, Object>) field.get(handler);
                if (info.canHandle(menu, recipe)) slots = info.getRecipeSlots(menu, recipe);
            }
            if (slots == null || slots.size() != 9 && slots.size() != 4) return null;

            final int[] cells = slots.stream().mapToInt(s -> ((Slot) s).index).toArray();
            for (int cell : cells) if (cell < 0 || cell >= menu.slots.size()) return null;
            int result = -1;
            for (Slot slot : menu.slots) {
                // the crafter's result only shows what redstone would make, so it can't be taken
                if ((slot instanceof ResultSlot || slot.container instanceof ResultContainer)
                        ) {
                    result = slot.index;
                    break;
                }
            }
            final int side = slots.size() == 9 ? 3 : 2;
            return new codechicken.nei.recipe.CraftingBridge.Grid(result, side, side, cells);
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
            if (category() == null) return null;

            final var focuses = runtime.getJeiHelpers().getFocusFactory();
            final IFocusGroup noFocus = focuses.getEmptyFocusGroup();
            final var candidates = manager.createRecipeLookup(RecipeTypes.CRAFTING)
                    .limitFocus(List.of(focuses.createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, result))).get()
                    .toList();
            for (var recipe : candidates) {
                final var layout = manager.createRecipeLayoutDrawable(category(), recipe, noFocus);
                if (layout.isEmpty()) continue;
                final List<String> theirs = new ArrayList<>();
                for (IRecipeSlotView slot : layout.get().getRecipeSlotsView().getSlotViews(RecipeIngredientRole.INPUT)) {
                    final List<String> ids = slot.getIngredients(VanillaTypes.ITEM_STACK).map(Bridge::idOf).toList();
                    if (!ids.isEmpty()) theirs.add(signature(ids, ids.size() >= MAX_OPTIONS));
                }
                java.util.Collections.sort(theirs);
                if (theirs.equals(mine)) {
                    return new JeiDrawn<>(new JeiShared<>(manager, runtime.getIngredientManager(), runtime.getRecipeTransferManager(),
                            category(), noFocus), recipe, 0, 0, 0);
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

    /** What every recipe of a JEI category shares when it is drawn: one of these per category, not per recipe. */
    private record JeiShared<T>(IRecipeManager manager, IIngredientManager ingredients, IRecipeTransferManager transfers,
            IRecipeCategory<T> category, IFocusGroup focus) {}

    private static final Set<String> CALLBACK_FAILED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** The list of callbacks in JEI's slot class. JEI has no way to ask for them: its own tooltip mixes them with its other lines. */
    private static final java.util.Map<Class<?>, java.util.Optional<java.lang.reflect.Field>> CALLBACK_FIELDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<?> slotCallbacks(IRecipeSlotDrawable slot) {
        final var field = CALLBACK_FIELDS.computeIfAbsent(slot.getClass(), type -> {
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                try {
                    final java.lang.reflect.Field f = c.getDeclaredField("tooltipCallbacks");
                    f.setAccessible(true);
                    return java.util.Optional.of(f);
                } catch (NoSuchFieldException e) {
                    // its superclass may have it
                } catch (RuntimeException e) {
                    break;
                }
            }
            NotEnoughItems.LOGGER.warn("NEI can't read the slot tooltips of recipe categories from this JEI ({})", type.getName());
            return java.util.Optional.empty();
        });
        try {
            return field.isPresent() && field.get().get(slot) instanceof List<?> list ? list : List.of();
        } catch (IllegalAccessException e) {
            return List.of();
        }
    }

    /** A recipe drawn by JEI's own layout; the layout is made on first draw (thousands exist, few are ever shown). */
    private static final class JeiDrawn<T> implements RecipeView.Drawn {

        private final JeiShared<T> shared;
        private final T recipe;
        private final int width;
        private final int height;
        private final int pad;
        private IRecipeLayoutDrawable<T> layout;
        private long lastTick;
        /** A copy made by {@link #pinned}: its slots show what was chosen and it never ticks, so nothing cycles. */
        private boolean frozen;
        /** The lookup the layout is made for, or null. One field: there is one of these objects per recipe. */
        private Lookup lookup;

        private record Lookup(ItemStack stack, boolean uses, IFocusGroup focus) {}

        JeiDrawn(JeiShared<T> shared, T recipe, int width, int height, int pad) {
            this.shared = shared;
            this.recipe = recipe;
            this.width = width;
            this.height = height;
            this.pad = pad;
        }

        /**
         * The layout's slots that hold these inputs, one per entry (null where none does). A slot matches an entry when
         * it holds the same number of stacks and starts with the same one; each slot is used once, in the layout's order,
         * so two slots with the same stacks (planks in a shaped recipe) go to the two entries in turn.
         */
        private static IRecipeSlotDrawable[] match(IRecipeLayoutDrawable<?> l, List<List<ItemStack>> inputs) {
            final IRecipeSlotDrawable[] out = new IRecipeSlotDrawable[inputs.size()];
            final List<IRecipeSlotDrawable> free = new ArrayList<>();
            for (IRecipeSlotView slot : l.getRecipeSlotsView().getSlotViews()) {
                if (slot.getRole() != RecipeIngredientRole.OUTPUT && slot instanceof IRecipeSlotDrawable d) free.add(d);
            }
            for (int i = 0; i < inputs.size(); i++) {
                final List<ItemStack> options = inputs.get(i);
                if (options.isEmpty()) continue;
                final String first = FluidDisplay.idOf(options.get(0));
                for (int f = 0; f < free.size(); f++) {
                    final List<ITypedIngredient<?>> all = free.get(f).getAllIngredients().toList();
                    if (all.size() == options.size() && !all.isEmpty() && FluidDisplay.idOf(displayStack(all.get(0))).equals(first)) {
                        out[i] = free.remove(f);
                        break;
                    }
                }
            }
            // a category may leave stacks out of a slot for the lookup's focus: a slot with only some of the entry's
            for (int i = 0; i < out.length && !free.isEmpty(); i++) {
                if (out[i] != null || inputs.get(i).size() < 2) continue;
                final java.util.Set<String> options = new java.util.HashSet<>();
                for (ItemStack o : inputs.get(i)) options.add(FluidDisplay.idOf(o));
                for (int f = 0; f < free.size(); f++) {
                    final List<ITypedIngredient<?>> all = free.get(f).getAllIngredients().toList();
                    if (!all.isEmpty() && all.size() < options.size()
                            && all.stream().allMatch(t -> options.contains(FluidDisplay.idOf(displayStack(t))))) {
                        out[i] = free.remove(f);
                        break;
                    }
                }
            }
            return out;
        }

        @Override
        public List<ItemStack> shown(List<List<ItemStack>> inputs) {
            try {
                final var l = layout();
                if (l == null) return null;
                final IRecipeSlotDrawable[] slots = match(l, inputs);
                final List<ItemStack> out = new ArrayList<>(slots.length);
                for (IRecipeSlotDrawable slot : slots) {
                    out.add(slot == null ? ItemStack.EMPTY : slot.getDisplayedIngredient().map(NEIJeiPlugin::displayStack).orElse(ItemStack.EMPTY));
                }
                return out;
            } catch (RuntimeException | LinkageError e) {
                return null;
            }
        }

        @Override
        @SuppressWarnings({ "deprecation", "removal" }) // getRect: gone from JEI's API after 1.21.1
        public List<Placed> placed(List<List<ItemStack>> inputs) {
            if (!live()) return List.of();
            try {
                final var origin = layout.getRect();
                final IRecipeSlotDrawable[] slots = match(layout, inputs);
                final List<Placed> out = new ArrayList<>(slots.length);
                for (int i = 0; i < slots.length; i++) {
                    if (slots[i] == null) {
                        out.add(null);
                        continue;
                    }
                    final ItemStack now = slots[i].getDisplayedIngredient().map(NEIJeiPlugin::displayStack).orElse(ItemStack.EMPTY);
                    final var area = slots[i].getRect();
                    out.add(new Placed(now.isEmpty() ? inputs.get(i).get(0) : now, origin.getX() + area.getX() + area.getWidth() - 16,
                            origin.getY() + area.getY() + area.getHeight() - 16));
                }
                return out;
            } catch (RuntimeException | LinkageError e) {
                return List.of();
            }
        }

        @Override
        public RecipeView.Drawn pinned(List<List<ItemStack>> inputs, List<ItemStack> chosen) {
            final JeiDrawn<T> copy = new JeiDrawn<>(shared, recipe, width, height, pad);
            copy.frozen = true;
            try {
                final var l = copy.layout();
                if (l == null) return null;
                final IRecipeSlotDrawable[] slots = match(l, inputs);
                final java.util.Set<IRecipeSlotDrawable> done = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                for (int i = 0; i < slots.length; i++) {
                    if (slots[i] == null || i >= chosen.size()) continue;
                    final String wanted = FluidDisplay.idOf(chosen.get(i));
                    final ITypedIngredient<?> pick = slots[i].getAllIngredients()
                            .filter(t -> FluidDisplay.idOf(displayStack(t)).equals(wanted)).findFirst().orElse(null);
                    if (pick != null) {
                        slots[i].createDisplayOverrides().addTypedIngredient(pick);
                        done.add(slots[i]);
                    }
                }
                // JEI starts every slot's cycle at a random place: pin each other slot with a choice to its first stack
                for (IRecipeSlotView slot : l.getRecipeSlotsView().getSlotViews()) {
                    if (!(slot instanceof IRecipeSlotDrawable d) || done.contains(d)) continue;
                    final List<ITypedIngredient<?>> all = d.getAllIngredients().limit(2).toList();
                    if (all.size() > 1) d.createDisplayOverrides().addTypedIngredient(all.get(0));
                }
                return copy;
            } catch (RuntimeException | LinkageError e) { // a JEI from before display overrides
                NotEnoughItems.LOGGER.debug("Cannot pin the slots of a JEI recipe: {}", e.toString());
                return null;
            }
        }

        @Override
        public void place(int x, int y) {
            final var l = layout();
            if (l != null) l.setPosition(x + pad, y + pad);
        }

        @Override
        public void focus(ItemStack stack, boolean uses) {
            if (stack.isEmpty() ? lookup == null : lookup != null && lookup.stack() == stack && lookup.uses() == uses) return;
            final boolean plain = lookup == null || lookup.focus() == null;
            IFocusGroup group = null;
            try {
                if (!stack.isEmpty()) group = JeiViewer.focusGroup(shared.ingredients(), stack, uses);
            } catch (RuntimeException | LinkageError e) {
                NotEnoughItems.LOGGER.debug("No JEI focus for {}: {}", FluidDisplay.idOf(stack), e.toString());
            }
            lookup = stack.isEmpty() ? null : new Lookup(stack, uses, group);
            if (plain && group == null) return; // the layout has no focus and needs none
            layout = null;
            slotAmounts = null;
            checkedMenu = null;
        }

        /**
         * Whether the layout can be asked anything. While the world closes, frames are still drawn with the recipe window
         * open, and a category may read JEI's runtime, which throws once it is gone.
         */
        private boolean live() {
            return layout != null && coverageRuntime != null;
        }

        /** The layout, made on first use; null without a JEI runtime. */
        private IRecipeLayoutDrawable<T> layout() {
            if (coverageRuntime == null) return null;
            if (layout == null) {
                final IFocusGroup focus = lookup == null || lookup.focus() == null ? shared.focus() : lookup.focus();
                layout = shared.manager().createRecipeLayoutDrawable(shared.category(), recipe, focus).orElse(null);
            }
            return layout;
        }

        @Override
        public int width() {
            return width;
        }

        @Override
        public int border() {
            return pad;
        }

        /** The recipe's own height when its category implements NEI's RecipeHeight (asked once, here), else -1. */
        private int ownHeight = Integer.MIN_VALUE;

        @SuppressWarnings("unchecked")
        private int own() {
            if (ownHeight == Integer.MIN_VALUE) {
                ownHeight = -1;
                if (shared.category() instanceof codechicken.nei.api.RecipeHeight<?> heights) {
                    try {
                        final int h = ((codechicken.nei.api.RecipeHeight<T>) heights).recipeHeight(recipe);
                        if (h > 0) ownHeight = h + 2 * pad;
                    } catch (RuntimeException | LinkageError e) {
                        NotEnoughItems.LOGGER.warn("Recipe height of {} failed: {}", shared.category().getClass().getName(), e.toString());
                    }
                }
            }
            return ownHeight;
        }

        @Override
        public int height() {
            final int own = own();
            return own > 0 ? own : height;
        }

        @Override
        public boolean ownHeight() {
            return shared.category() instanceof codechicken.nei.api.RecipeHeight<?>;
        }

        @Override
        public void draw(GuiGraphics g, int x, int y, int mx, int my) {
            final var l = layout();
            if (l == null) return;
            l.setPosition(x + pad, y + pad); // the rect JEI positions is inside its border
            final long now = System.currentTimeMillis();
            if (!frozen && now - lastTick >= 50) { // JEI ticks 20 times a second
                lastTick = now;
                l.tick();
            }
            final int own = own();
            if (own > 0 && own < height) {
                // a recipe shorter than its category (RecipeHeight): JEI draws the category's whole box, so draw the body
                // cut at the recipe's height, then the box's bottom edge moved up to meet it
                final int edge = Math.max(1, pad);
                g.enableScissor(x, y, x + width, y + own - edge);
                l.drawRecipe(g, mx, my);
                drawAmounts(g, l);
                g.disableScissor();
                l.setPosition(x + pad, y + pad - (height - own));
                g.enableScissor(x, y + own - edge, x + width, y + own);
                l.drawRecipe(g, -10000, -10000);
                g.disableScissor();
                l.setPosition(x + pad, y + pad); // the mouse is looked up where the recipe really is
                return;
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
                return shared.category().getIcon();
            } catch (RuntimeException | LinkageError e) {
                return null;
            }
        }

        /** Made when the recipe is first drawn: an empty map for each of a million recipes took 380 MB. */
        private java.util.Map<IRecipeSlotView, Integer> slotAmounts;

        /** What a fluid slot holds in millibuckets (read once: tooltips are not cheap), 0 when unknown or not a fluid. */
        @SuppressWarnings("deprecation")
        private int amountOf(IRecipeSlotView slot) {
            if (slotAmounts == null) slotAmounts = new java.util.IdentityHashMap<>(8);
            return slotAmounts.computeIfAbsent(slot, s -> {
                if (s.getSlotName().orElse("").endsWith("nei:no_amount")) return 0; // the category asked for none (docs/api.md)
                final var shown = s.getDisplayedIngredient();
                if (shown.isEmpty()) return 0;
                final Object ingredient = shown.get().getIngredient();
                if (ingredient instanceof ItemStack stack) {
                    final int own = FluidDisplay.itemFluidAmount(stack);
                    if (own > 0) return own;
                    if (stack.hasTag() && !FluidDisplay.subtypeOf(stack).isEmpty()
                            && FluidDisplay.namedLikeFluid(stack) && s instanceof IRecipeSlotDrawable drawable) {
                        return FluidDisplay.amountIn(codechicken.nei.client.Tooltips.offThread(drawable::getTooltip));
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
            if (!live()) return List.of();
            return layout.getSlotUnderMouse(mx, my).map(s -> slotTooltip(s.slot())).orElse(List.of());
        }

        /** The slot's own tooltip. */
        @SuppressWarnings("deprecation")
        private List<Component> slotTooltip(IRecipeSlotDrawable slot) {
            return new ArrayList<>(codechicken.nei.client.Tooltips.offThread(slot::getTooltip));
        }

        /** The item under the mouse; a fluid is its display item, so fluids can be looked up (R / U) like items. */
        @Override
        public ItemStack itemAt(int mx, int my) {
            if (!live()) return ItemStack.EMPTY;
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
            if (!live()) return;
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
            if (live()) layout.drawOverlays(g, mx, my);
        }

        @Override
        public boolean contains(int mx, int my) {
            if (!live() || !layout.isMouseOver(mx, my)) return false;
            // JEI's layout has its category's height: what is below a shorter recipe (RecipeHeight) is the next one's
            final int own = own();
            return own <= 0 || own >= height || my < layout.getRect().getY() - pad + own;
        }

        /** JEI's own handling of the wheel over its layout: a tag page's item grid scrolls. Screen coordinates. */
        @Override
        public boolean scrolled(double mx, double my, double scrollY) {
            if (!live()) return false;
            try {
                return layout.getInputHandler().handleMouseScrolled(mx, my, scrollY);
            } catch (RuntimeException | LinkageError e) { // a JEI 15 from before its input handlers
                return false;
            }
        }

        /** The handlers the category added to the recipe (JEI's addInputHandler), under the rules of JEI's own window. */
        @Override
        public boolean input(double mx, double my, Input input, boolean simulate) {
            if (!live()) return false;
            try {
                return OldInput.handle(layout, recipe, mx, my, new JeiInput(input, simulate));
            } catch (RuntimeException | LinkageError e) {
                noteCallback("input handler", e);
                return false;
            }
        }

        /** The scroll bar of a JEI widget follows the mouse. */
        @Override
        public void dragged(double mx, double my, Input input, double dx, double dy) {
            if (!live()) return;
            try {
                layout.getInputHandler().handleMouseDragged(mx, my, input.key(), dx, dy);
            } catch (RuntimeException | LinkageError e) {
                noteCallback("input handler", e);
            }
        }

        /** The slot tooltip callbacks of the category (JEI's addRichTooltipCallback, and the older addTooltipCallback). */
        @Override
        public SlotLines slotTooltip(int mx, int my, List<Component> lines) {
            if (!live()) return new SlotLines(lines, false);
            try {
                final var under = layout.getSlotUnderMouse(mx, my);
                if (under.isEmpty()) return new SlotLines(lines, false);
                final IRecipeSlotDrawable slot = under.get().slot();
                final List<?> callbacks = slotCallbacks(slot);
                if (callbacks.isEmpty()) return new SlotLines(lines, false);
                final JeiTooltipLines tooltip = new JeiTooltipLines(lines);
                for (Object callback : callbacks) {
                    if (callback instanceof mezz.jei.api.gui.ingredient.IRecipeSlotRichTooltipCallback rich) rich.onRichTooltip(slot, tooltip);
                }
                return new SlotLines(tooltip.lines(), tooltip.cleared());
            } catch (RuntimeException | LinkageError e) {
                noteCallback("slot tooltip", e);
                return new SlotLines(lines, false);
            }
        }

        private void noteCallback(String what, Throwable e) {
            final String uid = shared.category().getRecipeType().getUid().toString();
            if (CALLBACK_FAILED.add(uid + what)) NotEnoughItems.LOGGER.warn("The {} of JEI category {} failed: {}", what, uid, e.toString());
        }

        // JEI's recipe transfer: the handler a mod registered for its machine's menu moves the items.
        private AbstractContainerMenu checkedMenu;
        private long checkedAt;
        private Transfer checked = Transfer.NONE;

        @Override
        public Object recipeObject() {
            return recipe;
        }

        private java.util.Optional<IRecipeTransferHandler<AbstractContainerMenu, T>> handler(AbstractContainerMenu menu) {
            return shared.transfers().getRecipeTransferHandler(menu, shared.category());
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
