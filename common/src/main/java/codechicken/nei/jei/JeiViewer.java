package codechicken.nei.jei;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.client.ViewerCalls;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.recipe.RecipeView;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.helpers.IJeiHelpers;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.runtime.IBookmarkOverlay;
import mezz.jei.api.runtime.IIngredientFilter;
import mezz.jei.api.runtime.IIngredientListOverlay;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IRecipesGui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

/**
 * What JEI's GUI would answer when a mod calls JEI's runtime, answered by NEI's screens instead. NEI turns JEI's GUI off,
 * so without these JEI hands mods empty stand-ins and their "show recipes", search sync and list queries do nothing
 * (with JEI installed as well as without it). Registered in {@link NEIJeiPlugin#registerRuntime}. Thin adapters: the work
 * is done by {@link ViewerCalls} and NEI's API.
 */
final class JeiViewer {

    private JeiViewer() {}

    /** JEI's recipes screen: NEI's recipe window. */
    static final class RecipesGui implements IRecipesGui {

        private final IIngredientManager ingredients;

        RecipesGui(IIngredientManager ingredients) {
            this.ingredients = ingredients;
        }

        // JEI 31.25 made these abstract; NEI's window shows its own recipes, so a plugin sees no JEI layouts
        @Override
        public boolean isOpen() {
            return ViewerCalls.recipeWindowScreen().isPresent();
        }

        @Override
        public List<IFocus<?>> getFocuses() {
            return List.of();
        }

        @Override
        public List<IRecipeCategory<?>> getRecipeCategories() {
            return List.of();
        }

        @Override
        public Optional<IRecipeCategory<?>> getSelectedRecipeCategory() {
            return Optional.empty();
        }

        @Override
        public boolean setRecipeCategory(IRecipeType<?> type) {
            return false;
        }

        @Override
        public int getPageIndex() {
            return 0;
        }

        @Override
        public int getPageCount() {
            return 1;
        }

        @Override
        public List<mezz.jei.api.gui.IRecipeLayoutDrawable<?>> getVisibleRecipeLayouts() {
            return List.of();
        }

        /** The first focus NEI can look up: a result shows its recipes, anything else (an ingredient, a machine) its uses. */
        @Override
        public void show(List<IFocus<?>> focuses) {
            for (IFocus<?> focus : focuses) {
                final ItemStack stack = asStack(focus.getTypedValue());
                if (stack.isEmpty()) continue;
                ViewerCalls.showItem(stack, focus.getRole() != RecipeIngredientRole.OUTPUT);
                return;
            }
        }

        /** Every recipe of these types, as NEI's {@code openRecipeGui(handlerId)} (a machine's recipe area, a mod's button). */
        @Override
        public void showTypes(List<IRecipeType<?>> types) {
            final List<RecipeView> views = new ArrayList<>();
            for (IRecipeType<?> type : types) views.addAll(NEIJeiPlugin.viewsOf(type));
            if (!ViewerCalls.showViews(views)) {
                NotEnoughItems.LOGGER.info("NEI has no recipes of {} to show", types.stream().map(t -> t.getUid().toString()).toList());
            }
        }

        /** These recipes of a category and no others. When none of them has an item to show, the focus is looked up instead. */
        @Override
        public <T> void showRecipes(IRecipeCategory<T> category, List<T> recipes, List<IFocus<?>> focuses) {
            final List<RecipeView> views = NEIJeiPlugin.viewsOf(category, recipes);
            ItemStack about = ItemStack.EMPTY;
            boolean uses = false;
            for (IFocus<?> focus : focuses) {
                about = asStack(focus.getTypedValue());
                uses = focus.getRole() != RecipeIngredientRole.OUTPUT;
                if (!about.isEmpty()) break;
            }
            if (!views.isEmpty()) ViewerCalls.showViews(views, about, uses);
            else if (!focuses.isEmpty()) show(focuses);
            else NotEnoughItems.LOGGER.info("NEI has none of the {} recipes of {} to show", recipes.size(), category.getRecipeType().getUid());
        }

        @Override
        public <T> Optional<T> getIngredientUnderMouse(IIngredientType<T> type) {
            return Optional.ofNullable(ingredientAs(ingredients, ViewerCalls.recipeWindowHovered(), type));
        }

        @Override
        public Optional<Screen> getParentScreen() {
            return ViewerCalls.recipeWindowScreen();
        }

        /** An item as itself; a fluid as NEI's display item for it (fluids are looked up like items in NEI). */
        private ItemStack asStack(ITypedIngredient<?> typed) {
            final Object ingredient = typed.getIngredient();
            if (ingredient instanceof ItemStack stack) return stack;
            final net.minecraft.world.level.material.Fluid fluid = NotEnoughItems.platform().fluidOf(ingredient);
            if (fluid != null) return FluidDisplay.stackOf(fluid, 1);
            return IngredientCarriers.of(typed);
        }
    }

    /** JEI's ingredient list search: NEI's item search. */
    static final class Filter implements IIngredientFilter {

        @Override
        public void setFilterText(String text) {
            ViewerCalls.setSearchText(text);
        }

        @Override
        public String getFilterText() {
            return ViewerCalls.searchText();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> List<T> getFilteredIngredients(IIngredientType<T> type) {
            return type == VanillaTypes.ITEM_STACK ? (List<T>) ViewerCalls.searchResults() : List.of();
        }
    }

    /** JEI's ingredient list: NEI's item panel. */
    static final class ListOverlay implements IIngredientListOverlay {

        private final IIngredientManager ingredients;

        ListOverlay(IIngredientManager ingredients) {
            this.ingredients = ingredients;
        }

        // JEI 31.25 made these abstract; NEI's panel has no rectangle, page or button for a plugin to read
        @Override
        public boolean hasRoom() {
            return true;
        }

        @Override
        public net.minecraft.client.gui.navigation.ScreenRectangle getBounds() {
            return net.minecraft.client.gui.navigation.ScreenRectangle.empty();
        }

        @Override
        public net.minecraft.client.gui.navigation.ScreenRectangle getGridBounds() {
            return net.minecraft.client.gui.navigation.ScreenRectangle.empty();
        }

        @Override
        public int getPageIndex() {
            return 0;
        }

        @Override
        public int getPageCount() {
            return 1;
        }

        @Override
        public mezz.jei.api.gui.buttons.ButtonSnapshot getNextButton() {
            return new mezz.jei.api.gui.buttons.ButtonSnapshot(net.minecraft.client.gui.navigation.ScreenRectangle.empty(), false, false);
        }

        @Override
        public mezz.jei.api.gui.buttons.ButtonSnapshot getBackButton() {
            return new mezz.jei.api.gui.buttons.ButtonSnapshot(net.minecraft.client.gui.navigation.ScreenRectangle.empty(), false, false);
        }

        @Override
        public Optional<ITypedIngredient<?>> getIngredientUnderMouse() {
            return typed(ingredients, ViewerCalls.itemPanelHovered());
        }

        @Override
        public <T> T getIngredientUnderMouse(IIngredientType<T> type) {
            return ingredientAs(ingredients, ViewerCalls.itemPanelHovered(), type);
        }

        @Override
        public boolean isListDisplayed() {
            return ViewerCalls.itemPanelShown();
        }

        @Override
        public boolean hasKeyboardFocus() {
            return ViewerCalls.searchFocused();
        }

        @Override
        public <T> List<T> getVisibleIngredients(IIngredientType<T> type) {
            final List<T> out = new ArrayList<>();
            for (ItemStack stack : ViewerCalls.itemPanelPage()) {
                final T value = ingredientAs(ingredients, stack, type);
                if (value != null) out.add(value);
            }
            return out;
        }
    }

    /** JEI's bookmark list: NEI's bookmark panel. */
    static final class BookmarkOverlay implements IBookmarkOverlay {

        private final IIngredientManager ingredients;

        BookmarkOverlay(IIngredientManager ingredients) {
            this.ingredients = ingredients;
        }

        @Override
        public boolean isListDisplayed() {
            return false; // NEI's bookmark panel is not JEI's list
        }

        // JEI 31.25 made these abstract; NEI's panel has no rectangle, page or button for a plugin to read
        @Override
        public boolean hasRoom() {
            return true;
        }

        @Override
        public net.minecraft.client.gui.navigation.ScreenRectangle getBounds() {
            return net.minecraft.client.gui.navigation.ScreenRectangle.empty();
        }

        @Override
        public net.minecraft.client.gui.navigation.ScreenRectangle getGridBounds() {
            return net.minecraft.client.gui.navigation.ScreenRectangle.empty();
        }

        @Override
        public int getPageIndex() {
            return 0;
        }

        @Override
        public int getPageCount() {
            return 1;
        }

        @Override
        public mezz.jei.api.gui.buttons.ButtonSnapshot getNextButton() {
            return new mezz.jei.api.gui.buttons.ButtonSnapshot(net.minecraft.client.gui.navigation.ScreenRectangle.empty(), false, false);
        }

        @Override
        public mezz.jei.api.gui.buttons.ButtonSnapshot getBackButton() {
            return new mezz.jei.api.gui.buttons.ButtonSnapshot(net.minecraft.client.gui.navigation.ScreenRectangle.empty(), false, false);
        }

        @Override
        public Optional<ITypedIngredient<?>> getIngredientUnderMouse() {
            return typed(ingredients, ViewerCalls.bookmarkPanelHovered());
        }

        @Override
        public <T> T getIngredientUnderMouse(IIngredientType<T> type) {
            return ingredientAs(ingredients, ViewerCalls.bookmarkPanelHovered(), type);
        }
    }

    /**
     * JEI's "ingredient under the mouse" for any screen ({@code IScreenHelper.getClickableIngredientUnderMouse}, which
     * mods use for their own keys): finds what NEI's recipe window, crafting tree and panels show there, besides the
     * container slots JEI finds itself.
     */
    static final class UnderMouse implements mezz.jei.api.gui.handlers.IGlobalGuiHandler {

        private final IIngredientManager ingredients;

        UnderMouse(IIngredientManager ingredients) {
            this.ingredients = ingredients;
        }

        @Override
        public Optional<? extends mezz.jei.api.runtime.IClickableIngredient<?>> getClickableIngredientUnderMouse(
                mezz.jei.api.gui.builder.IClickableIngredientFactory factory, double mouseX, double mouseY) {
            final ItemStack stack = ViewerCalls.neiHovered();
            if (stack.isEmpty()) return Optional.empty();
            // the box is the slot's size around the mouse: JEI only uses it to highlight the ingredient
            return typed(ingredients, stack).flatMap(t -> clickable(factory, t, (int) mouseX - 8, (int) mouseY - 8));
        }

        private static <T> Optional<mezz.jei.api.runtime.IClickableIngredient<?>> clickable(
                mezz.jei.api.gui.builder.IClickableIngredientFactory factory, ITypedIngredient<T> typed, int x, int y) {
            return factory.createBuilder(typed).buildWithArea(x, y, 16, 16).map(c -> c);
        }
    }

    /**
     * Items a mod takes out of JEI's list while the game runs (AE2's debug tools, NTM's hidden items) leave NEI's item
     * panel, and come back when the mod adds them again. What this hid is shown again when the runtime goes away. The
     * work is done on the client thread (where NEI's item list is filtered), whichever thread the mod called JEI on.
     */
    static final class Hider implements IIngredientManager.IIngredientListener {

        private final java.util.Set<ItemStack> hidden = net.minecraft.world.item.ItemStackLinkedSet.createTypeAndComponentsSet();

        @Override
        public <V> void onIngredientsAdded(IIngredientHelper<V> helper, Collection<ITypedIngredient<V>> added) {
            final List<ItemStack> stacks = stacks(added);
            if (stacks.isEmpty()) return;
            onClient(() -> {
                for (int i = 0, n = stacks.size(); i < n; i++) hidden.remove(stacks.get(i));
                codechicken.nei.api.API.unhideItems(stacks);
            });
        }

        @Override
        public <V> void onIngredientsRemoved(IIngredientHelper<V> helper, Collection<ITypedIngredient<V>> removed) {
            final List<ItemStack> stacks = stacks(removed);
            if (stacks.isEmpty()) return;
            onClient(() -> {
                hidden.addAll(stacks);
                codechicken.nei.api.API.hideItems(stacks);
                NotEnoughItems.LOGGER.info("NEI hid {} items that a mod removed from JEI's list", stacks.size());
            });
        }

        void clear() {
            onClient(() -> {
                codechicken.nei.api.API.unhideItems(hidden);
                hidden.clear();
            });
        }

        /** Now when on the client thread, else queued to it. */
        private static void onClient(Runnable work) {
            final net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.isSameThread()) work.run();
            else mc.execute(work);
        }

        private static <V> List<ItemStack> stacks(Collection<ITypedIngredient<V>> typed) {
            final List<ItemStack> out = new ArrayList<>();
            for (ITypedIngredient<V> t : typed) t.getItemStack().ifPresent(out::add);
            return out;
        }
    }

    /** A panel stack as JEI's ingredient: an item, or for NEI's fluid display items the fluid. */
    private static Optional<ITypedIngredient<?>> typed(IIngredientManager ingredients, ItemStack stack) {
        if (stack.isEmpty()) return Optional.empty();
        if (jeiHelpers != null && FluidDisplay.is(stack)) {
            final net.minecraft.world.level.material.Fluid fluid = FluidDisplay.fluidOf(stack);
            if (fluid != null) return fluidTyped(ingredients, jeiHelpers.getPlatformFluidHelper(), fluid);
        }
        if (codechicken.nei.item.IngredientCarrier.is(stack)) return Optional.ofNullable(IngredientCarriers.typedOf(ingredients, stack));
        return ingredients.createTypedIngredient(VanillaTypes.ITEM_STACK, stack).map(t -> t);
    }

    /**
     * The focus JEI's own window gives a page opened with a lookup of this stack: a result for recipes, an ingredient or
     * a machine for uses. Null when the stack is nothing JEI knows.
     */
    static mezz.jei.api.recipe.IFocusGroup focusGroup(IIngredientManager ingredients, ItemStack stack, boolean uses) {
        if (jeiHelpers == null) return null;
        final ITypedIngredient<?> typed = typed(ingredients, stack).orElse(null);
        if (typed == null) return null;
        final var factory = jeiHelpers.getFocusFactory();
        final RecipeIngredientRole machine = RecipeIngredientRole.CRAFTING_STATION;
        final List<IFocus<?>> focuses = uses
                ? List.of(factory.createFocus(RecipeIngredientRole.INPUT, typed), factory.createFocus(machine, typed))
                : List.of(factory.createFocus(RecipeIngredientRole.OUTPUT, typed));
        return factory.createFocusGroup(focuses);
    }

    /** The loader's fluid ingredient (one bucket) for a fluid NEI shows as a display item. */
    private static <F> Optional<ITypedIngredient<?>> fluidTyped(IIngredientManager ingredients,
            mezz.jei.api.helpers.IPlatformFluidHelper<F> fluids, net.minecraft.world.level.material.Fluid fluid) {
        return ingredients.createTypedIngredient(fluids.getFluidIngredientType(),
                fluids.create(fluid.builtInRegistryHolder(), fluids.bucketVolume())).map(t -> t);
    }

    /** A panel stack as an ingredient of the asked type, or null. */
    private static <T> T ingredientAs(IIngredientManager ingredients, ItemStack stack, IIngredientType<T> type) {
        return typed(ingredients, stack).flatMap(t -> t.getIngredient(type)).orElse(null);
    }

    private static IJeiHelpers jeiHelpers;

    static void setHelpers(IJeiHelpers helpers) {
        jeiHelpers = helpers;
    }
}
