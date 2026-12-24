package codechicken.nei.smoketest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.helpers.IPlatformFluidHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/**
 * The driver's own JEI plugin: it calls JEI's runtime the way other mods do (show recipes, set the search, ask what is
 * under the mouse, take items out of the list), so a script can check what NEI does with those calls, with JEI installed
 * and with NEI hosting JEI's plugins. Only reached through reflection from {@link SmokeCore} and {@link Expect}, so the
 * driver still loads where JEI's API is missing.
 */
@JeiPlugin
public final class JeiProbe implements IModPlugin {

    static IJeiRuntime runtime;

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath("nei_smoketest", "probe");
    }

    @Override
    public void registerCategories(mezz.jei.api.registration.IRecipeCategoryRegistration registration) {
        HeightsCategory.registerCategory(registration);
        SlotlessCategory.registerCategory(registration);
        TallCategory.registerCategory(registration);
    }

    @Override
    public void registerRecipes(mezz.jei.api.registration.IRecipeRegistration registration) {
        HeightsCategory.registerRecipes(registration);
        SlotlessCategory.registerRecipes(registration);
        TallCategory.registerRecipes(registration);
    }

    /** A dispenser's nine slots as a crafting grid, as a mod registers its own grid with JEI (section 92). */
    @Override
    public void registerRecipeTransferHandlers(mezz.jei.api.registration.IRecipeTransferRegistration registration) {
        registration.addRecipeTransferHandler(net.minecraft.world.inventory.DispenserMenu.class,
                net.minecraft.world.inventory.MenuType.GENERIC_3x3, mezz.jei.api.constants.RecipeTypes.CRAFTING, 0, 9, 9, 36);
    }

    /** {@code jei box}: an item the open screen shows without a slot, 10 x 10 around this point; null for none. */
    private static ItemStack boxItem;
    private static net.minecraft.client.renderer.Rect2i box;

    @Override
    public void registerGuiHandlers(mezz.jei.api.registration.IGuiHandlerRegistration registration) {
        registration.addGlobalGuiHandler(new mezz.jei.api.gui.handlers.IGlobalGuiHandler() {
            @Override
            public Optional<mezz.jei.api.runtime.IClickableIngredient<?>> getClickableIngredientUnderMouse(double x, double y) {
                if (boxItem == null || runtime == null || !box.contains((int) x, (int) y)) return Optional.empty();
                return Optional.ofNullable(runtime.getIngredientManager()
                        .createClickableIngredient(VanillaTypes.ITEM_STACK, boxItem, box, true).orElse(null));
            }
        });
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
    }

    /**
     * {@code jei <what> ...}: one call into JEI's runtime. Returns the line to report.
     * <ul>
     * <li>{@code show <id> recipes|uses}: {@code IRecipesGui.show} with an output (recipes) or input (uses) focus. The id
     * is an item, or {@code fluid:<id>} for a fluid.</li>
     * <li>{@code types <uid>[,<uid>...]}: {@code IRecipesGui.showTypes}.</li>
     * <li>{@code recipes <uid> [n]}: {@code IRecipesGui.showRecipes} with the first n (default 2) recipes of the type.</li>
     * <li>{@code filter <text>}: {@code IIngredientFilter.setFilterText} (the rest of the line, may be empty).</li>
     * <li>{@code hide|unhide <id>}: {@code IIngredientManager.removeIngredientsAtRuntime} / {@code addIngredientsAtRuntime}.</li>
     * <li>{@code lookup <uid> [<id> recipes|uses]}: how many recipes JEI's recipe manager gives for the type (with a
     * focus: only those), which counts what recipe manager plugins add.</li>
     * <li>{@code categories <id> recipes|uses}: the categories JEI finds for that focus.</li>
     * </ul>
     */
    public static String command(String line) throws ReflectiveOperationException {
        final IJeiRuntime rt = runtime;
        if (rt == null) return "jei: no runtime";
        final String[] a = line.trim().split(" ", 3);
        switch (a[0]) {
            case "show" -> {
                final IFocus<?> focus = focus(rt, a[1], a.length > 2 ? a[2] : "recipes");
                if (focus == null) return "jei show: unknown " + a[1];
                rt.getRecipesGui().show(List.of(focus));
                return "jei show " + a[1] + " " + (a.length > 2 ? a[2] : "recipes");
            }
            case "box" -> { // box <item id>|off: that item under the mouse for getClickableIngredientUnderMouse, where no slot is
                boxItem = a[1].equals("off") ? null : stack(a[1]);
                box = new net.minecraft.client.renderer.Rect2i((int) SmokeCore.scriptX - 5, (int) SmokeCore.scriptY - 5, 10, 10);
                return "jei " + line;
            }
            case "types" -> {
                final List<RecipeType<?>> types = new ArrayList<>();
                for (String uid : a[1].split(",")) {
                    final Optional<RecipeType<?>> type = recipeType(rt, uid);
                    if (type.isEmpty()) return "jei types: unknown type " + uid;
                    types.add(type.get());
                }
                rt.getRecipesGui().showTypes(types);
                return "jei types " + a[1];
            }
            case "recipes" -> {
                final Optional<RecipeType<?>> type = recipeType(rt, a[1]);
                if (type.isEmpty()) return "jei recipes: unknown type " + a[1];
                return showRecipes(rt, type.get(), a.length > 2 ? Integer.parseInt(a[2].trim()) : 2);
            }
            case "one", "hiderecipe", "unhiderecipe" -> { // one|hiderecipe|unhiderecipe <uid> <index>: showRecipes, hideRecipes, unhideRecipes with one recipe
                final Optional<RecipeType<?>> type = recipeType(rt, a[1]);
                if (type.isEmpty()) return "jei " + a[0] + ": unknown type " + a[1];
                return oneRecipe(rt, type.get(), a[0], Integer.parseInt(a[2].trim()));
            }
            case "newrecipe" -> { // newrecipe: showRecipes with a recipe of the heights category that was never registered
                rt.getRecipesGui().showRecipes(rt.getRecipeManager().getRecipeCategory(HeightsCategory.TYPE), List.of(40), List.of());
                return "jei newrecipe";
            }
            case "focused" -> { // focused <item id> recipes|uses: showRecipes of the heights category with a focus on the item
                final var focus = rt.getJeiHelpers().getFocusFactory().createFocus(a[2].trim().equals("uses") ? RecipeIngredientRole.INPUT
                        : RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, stack(a[1]));
                rt.getRecipesGui().showRecipes(rt.getRecipeManager().getRecipeCategory(HeightsCategory.TYPE), List.of(24), List.of(focus));
                return "jei focused " + a[1] + " " + a[2];
            }
            case "addrecipe" -> { // addrecipe <height>: IRecipeManager.addRecipes to the heights category
                rt.getRecipeManager().addRecipes(HeightsCategory.TYPE, List.of(Integer.valueOf(a[1])));
                return "jei addrecipe " + a[1];
            }
            case "filter" -> {
                final String text = line.trim().length() > 6 ? line.trim().substring(7) : "";
                rt.getIngredientFilter().setFilterText(text);
                return "jei filter '" + text + "'";
            }
            case "hide", "unhide" -> {
                final ItemStack stack = stack(a[1]);
                if (stack.isEmpty()) return "jei " + a[0] + ": unknown item " + a[1];
                if (a[0].equals("hide")) rt.getIngredientManager().removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, List.of(stack));
                else rt.getIngredientManager().addIngredientsAtRuntime(VanillaTypes.ITEM_STACK, List.of(stack));
                return "jei " + a[0] + " " + a[1];
            }
            case "lookup" -> {
                final Optional<RecipeType<?>> type = recipeType(rt, a[1]);
                if (type.isEmpty()) return "jei lookup: unknown type " + a[1];
                final String[] rest = a.length > 2 ? a[2].trim().split(" ") : new String[0];
                final IFocus<?> focus = rest.length > 0 ? focus(rt, rest[0], rest.length > 1 ? rest[1] : "recipes") : null;
                return "jei lookup " + line.trim().substring(7) + " = " + count(rt, type.get(), focus);
            }
            case "compare" -> { // per recipe type: JEI's recipe count (hidden ones left out) against the recipes NEI shows for it
                final java.lang.reflect.Method views = Class.forName("codechicken.nei.jei.NEIJeiPlugin").getDeclaredMethod("viewsOf", RecipeType.class);
                views.setAccessible(true);
                final StringBuilder differ = new StringBuilder();
                int same = 0, other = 0;
                for (IRecipeCategory<?> c : rt.getRecipeManager().createRecipeCategoryLookup().get().toList()) {
                    final long jei = count(rt, c.getRecipeType(), null);
                    final int nei = ((List<?>) views.invoke(null, c.getRecipeType())).size();
                    if (jei == nei) same++;
                    else {
                        other++;
                        differ.append(' ').append(c.getRecipeType().getUid()).append(" jei=").append(jei).append(" nei=").append(nei).append(';');
                    }
                }
                return "jei compare: " + same + " types agree, " + other + " differ:" + differ;
            }
            case "categories" -> {
                final IFocus<?> focus = focus(rt, a[1], a.length > 2 ? a[2] : "recipes");
                if (focus == null) return "jei categories: unknown " + a[1];
                return "jei categories " + a[1] + " = " + rt.getRecipeManager().createRecipeCategoryLookup().limitFocus(List.of(focus))
                        .get().map(c -> c.getRecipeType().getUid().toString()).collect(Collectors.joining(","));
            }
            default -> {
                return "jei: unknown call " + a[0];
            }
        }
    }

    /**
     * {@code jei:<what>}: what JEI's runtime answers. {@code runtime} (yes / no), {@code adapters} (the class names of the
     * recipes screen, filter, list and bookmark overlays), {@code filter} (the search text), {@code filtered} (items the
     * search finds), {@code visible} (items on the list's page), {@code listed} (list shown), {@code focused} (search has
     * keyboard focus), {@code under} / {@code bookmarkunder} / {@code recipeunder} (the ingredient under the mouse in the
     * list, the bookmarks, the recipes screen: its id or "none"), {@code parent} (the recipes screen's parent screen kind), {@code screenunder} (JEI's ingredient under the mouse on
     * any screen: its id or "none").
     */
    public static String probe(String what) {
        final IJeiRuntime rt = runtime;
        if (rt == null) return "no runtime";
        return switch (what) {
            case "runtime" -> "yes";
            case "adapters" -> simple(rt.getRecipesGui()) + "," + simple(rt.getIngredientFilter()) + ","
                    + simple(rt.getIngredientListOverlay()) + "," + simple(rt.getBookmarkOverlay());
            case "filter" -> rt.getIngredientFilter().getFilterText();
            case "filtered" -> String.valueOf(rt.getIngredientFilter().getFilteredIngredients(VanillaTypes.ITEM_STACK).size());
            case "visible" -> String.valueOf(rt.getIngredientListOverlay().getVisibleIngredients(VanillaTypes.ITEM_STACK).size());
            case "listed" -> String.valueOf(rt.getIngredientListOverlay().isListDisplayed());
            case "focused" -> String.valueOf(rt.getIngredientListOverlay().hasKeyboardFocus());
            case "under" -> id(rt.getIngredientListOverlay().getIngredientUnderMouse());
            case "bookmarkunder" -> id(rt.getBookmarkOverlay().getIngredientUnderMouse());
            case "recipeunder" -> rt.getRecipesGui().getIngredientUnderMouse(VanillaTypes.ITEM_STACK)
                    .map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).orElse("none");
            case "parent" -> rt.getRecipesGui().getParentScreen().map(JeiProbe::kind).orElse("none");
            case "screenunder" -> screenUnder(rt);
            default -> "unknown jei probe " + what;
        };
    }

    private static <T> String showRecipes(IJeiRuntime rt, RecipeType<T> type, int n) {
        final IRecipeCategory<T> category = rt.getRecipeManager().getRecipeCategory(type);
        final List<T> recipes = rt.getRecipeManager().createRecipeLookup(type).get().limit(n).toList();
        rt.getRecipesGui().showRecipes(category, recipes, List.of());
        return "jei recipes " + type.getUid() + " (" + recipes.size() + ")";
    }

    private static List<?> hidden = List.of();

    private static <T> String oneRecipe(IJeiRuntime rt, RecipeType<T> type, String what, int index) {
        if (what.equals("unhiderecipe")) {
            @SuppressWarnings("unchecked")
            final List<T> back = (List<T>) hidden;
            rt.getRecipeManager().unhideRecipes(type, back);
            return "jei unhiderecipe " + back;
        }
        final List<T> recipes = rt.getRecipeManager().createRecipeLookup(type).get().skip(index).limit(1).toList();
        if (what.equals("one")) rt.getRecipesGui().showRecipes(rt.getRecipeManager().getRecipeCategory(type), recipes, List.of());
        else {
            hidden = recipes;
            rt.getRecipeManager().hideRecipes(type, recipes);
        }
        return "jei " + what + " " + type.getUid() + " " + recipes;
    }

    private static <T> long count(IJeiRuntime rt, RecipeType<T> type, IFocus<?> focus) {
        var lookup = rt.getRecipeManager().createRecipeLookup(type);
        if (focus != null) lookup = lookup.limitFocus(List.of(focus));
        return lookup.get().count();
    }

    /** An output (recipes) or input (uses) focus on an item, or on a fluid for {@code fluid:<id>}. Null if unknown. */
    private static IFocus<?> focus(IJeiRuntime rt, String id, String mode) {
        final RecipeIngredientRole role = mode.trim().equals("uses") ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT;
        if (id.startsWith("fluid:")) {
            final Optional<Fluid> fluid = BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(id.substring(6)));
            return fluid.map(f -> fluidFocus(rt, rt.getJeiHelpers().getPlatformFluidHelper(), f, role)).orElse(null);
        }
        final ItemStack stack = stack(id);
        return stack.isEmpty() ? null : rt.getJeiHelpers().getFocusFactory().createFocus(role, VanillaTypes.ITEM_STACK, stack);
    }

    private static <F> IFocus<F> fluidFocus(IJeiRuntime rt, IPlatformFluidHelper<F> fluids, Fluid fluid, RecipeIngredientRole role) {
        return rt.getJeiHelpers().getFocusFactory().createFocus(role, fluids.getFluidIngredientType(),
                fluids.create(fluid.builtInRegistryHolder(), fluids.bucketVolume()));
    }

    private static ItemStack stack(String id) {
        final Optional<Item> item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id));
        return item.map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** JEI's "ingredient under the mouse" for the open screen, at the mouse (what a mod's own key handler asks). */
    private static String screenUnder(IJeiRuntime rt) {
        final net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        final Screen open = mc.screen;
        if (open == null) return "none";
        final var window = mc.getWindow();
        final double x = mc.mouseHandler.xpos() * window.getGuiScaledWidth() / window.getScreenWidth();
        final double y = mc.mouseHandler.ypos() * window.getGuiScaledHeight() / window.getScreenHeight();
        return id(rt.getScreenHelper().getClickableIngredientUnderMouse(open, x, y).findFirst()
                .map(c -> (ITypedIngredient<?>) c.getTypedIngredient()));
    }

    private static String id(Optional<ITypedIngredient<?>> typed) {
        if (typed.isEmpty()) return "none";
        final Optional<ItemStack> stack = typed.get().getItemStack();
        if (stack.isPresent()) return BuiltInRegistries.ITEM.getKey(stack.get().getItem()).toString();
        return "fluid:" + typed.get().getIngredient(runtime.getJeiHelpers().getPlatformFluidHelper().getFluidIngredientType())
                .map(f -> BuiltInRegistries.FLUID.getKey(fluidOf(f)).toString()).orElse(typed.get().getType().getUid());
    }

    /** The fluid of a loader's fluid ingredient, read by NEI's own platform code. */
    private static Fluid fluidOf(Object ingredient) {
        try {
            final Object platform = Class.forName("codechicken.nei.NotEnoughItems").getMethod("platform").invoke(null);
            final Object fluid = Class.forName("codechicken.nei.Platform").getMethod("fluidOf", Object.class).invoke(platform, ingredient);
            return fluid instanceof Fluid f ? f : net.minecraft.world.level.material.Fluids.EMPTY;
        } catch (ReflectiveOperationException e) {
            return net.minecraft.world.level.material.Fluids.EMPTY;
        }
    }

    private static String simple(Object o) {
        final String name = o.getClass().getName();
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static String kind(Screen s) {
        return s instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen ? "inventory"
                : s instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> ? "container" : simple(s);
    }

    /**
     * A recipe type by its uid as JEI 30 names it. JEI 15 and 19 call the furnace's type {@code minecraft:furnace}, which
     * JEI 30 calls {@code minecraft:smelting}: the scripts use the newer name.
     */
    private static Optional<RecipeType<?>> recipeType(IJeiRuntime rt, String uid) {
        final Optional<RecipeType<?>> type = rt.getRecipeManager().getRecipeType(ResourceLocation.parse(uid));
        if (type.isEmpty() && uid.equals("minecraft:smelting")) return Optional.of(mezz.jei.api.constants.RecipeTypes.SMELTING);
        return type;
    }
}
