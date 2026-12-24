package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CampfireCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

/**
 * Turns a vanilla recipe into a {@link RecipeView}.
 *
 * Only the five vanilla shapes (crafting shaped / shapeless, smelting-style cooking, stonecutting, smithing) are read;
 * a modded machine's own recipe type is left to the JEI bridge or a mod's {@code API.registerRecipeSource}.
 */
final class RecipeConverter {

    private static final int OUT_X = 5;
    private static final int OUT_Y = 1;
    private static final int MAX_OPTIONS = 100;

    private record StackKey(Item item, int count, net.minecraft.nbt.CompoundTag tag) {}

    private static volatile Interner<ItemStack> interner;

    /** The fuel slot's stacks for the registries they were made for: getFuel() builds its whole map on every call. */
    private static volatile Object fuelsFor;

    /**
     * What fits the template, base and addition slot of each smithing recipe, kept from one index build to the next: a
     * recipe that names none of its stacks is tried with every item of the game, seconds of work in a big pack. Index
     * thread only.
     */
    private static final java.util.Map<Recipe<?>, List<List<ItemStack>>> FITTING = new java.util.IdentityHashMap<>();
    /** The recipe list and the JEI load {@link #FITTING} is for: new recipes or tags always bring a new one of either. */
    private static java.lang.ref.WeakReference<List<Recipe<?>>> fittingRecipes = new java.lang.ref.WeakReference<>(null);
    private static int fittingLoad;

    private static void keepFitting(List<Recipe<?>> recipes) {
        final int load = RecipeSources.loads();
        if (recipes == fittingRecipes.get() && load == fittingLoad) return;
        FITTING.clear();
        fittingRecipes = new java.lang.ref.WeakReference<>(recipes); // only the smithing recipes outlive their world, in FITTING
        fittingLoad = load;
    }

    /** Index thread, while JEI loads: finds what fits the smithing recipes, so that the index build has it already. */
    static void readAhead(List<Recipe<?>> recipes, java.util.function.BooleanSupplier current) {
        if (!current.getAsBoolean()) return; // it waited behind a build, and what is kept is for newer recipes
        keepFitting(recipes);
        for (Recipe<?> recipe : recipes) {
            if (!current.getAsBoolean()) return; // another world, other recipes, or JEI starts over
            if (!(recipe instanceof SmithingRecipe smithing)) continue;
            try {
                fitting(smithing);
            } catch (RuntimeException | LinkageError e) {
                // the index build tries it again and reports it
            }
        }
    }

    /** A new index build: the fuels are read again once (a /reload can change them), and the last world's are let go. */
    static void newBuild(List<Recipe<?>> recipes) {
        keepFitting(recipes);
        fuelsFor = null;
        fuels = List.of();
        interner = new Interner<>();
    }

    /** Releases build-scoped interning tables once vanilla recipe conversion finishes. */
    static void endBuild() {
        interner = null;
    }

    private static ItemStack share(ItemStack stack) {
        final Interner<ItemStack> in = interner;
        if (in == null || stack.isEmpty()) return stack;
        final StackKey key = new StackKey(stack.getItem(), stack.getCount(), stack.getTag());
        return in.value(key, stack::copy);
    }

    private static List<ItemStack> shareList(List<ItemStack> list) {
        final Interner<ItemStack> in = interner;
        return in == null ? list : in.list(list);
    }
    private static volatile List<ItemStack> fuels = List.of();

    /** One stack of every item, made once: a slot that no stack of its recipe fits is tried with each (smithing). */
    private static volatile List<ItemStack> everyItem;

    private static List<ItemStack> everyItem() {
        List<ItemStack> all = everyItem;
        if (all == null || all.size() != BuiltInRegistries.ITEM.size()) {
            final List<ItemStack> made = new ArrayList<>();
            for (Item item : BuiltInRegistries.ITEM) made.add(new ItemStack(item));
            everyItem = all = List.copyOf(made);
        }
        return all;
    }

    private static List<ItemStack> fuels(RegistryAccess access) {
        if (fuelsFor == access) return fuels;
        final List<ItemStack> made = new ArrayList<>();
        for (var fuel : AbstractFurnaceBlockEntity.getFuel().keySet()) {
            made.add(new ItemStack(fuel));
            if (made.size() >= MAX_OPTIONS) break;
        }
        fuels = List.copyOf(made);
        fuelsFor = access;
        return fuels;
    }

    private RecipeConverter() {}

    /** Returns null if the recipe is not one of the readable shapes or has no displayable result. */
    static RecipeView convert(Recipe<?> recipe, RegistryAccess access) {
        final List<SlotView> slots = new ArrayList<>();
        String info = "";
        String fixedTitle = null;
        RecipeView.Crafting crafting = RecipeView.Crafting.NONE;

        if (recipe instanceof ShapedRecipe shaped) {
            fixedTitle = "Shaped Crafting";
            crafting = RecipeView.Crafting.SHAPED;
            final int w = Math.max(1, shaped.getWidth());
            final List<Ingredient> in = shaped.getIngredients();
            for (int i = 0; i < in.size(); i++) add(slots, i % w, i / w, in.get(i), false, true);
        } else if (recipe instanceof ShapelessRecipe shapeless) {
            fixedTitle = "Shapeless Crafting";
            crafting = RecipeView.Crafting.SHAPELESS;
            final List<Ingredient> in = shapeless.getIngredients();
            for (int i = 0; i < Math.min(9, in.size()); i++) add(slots, i % 3, i / 3, in.get(i), false, true);
        } else if (recipe instanceof AbstractCookingRecipe cooking) {
            if (!cooking.getIngredients().isEmpty()) add(slots, 1, 0, cooking.getIngredients().get(0), false, true);
            if (!(cooking instanceof CampfireCookingRecipe)) {
                final List<ItemStack> fuels = fuels(access);
                if (!fuels.isEmpty()) slots.add(new SlotView(1, 2, fuels, false, false)); // fuels are not "uses" of a recipe
            }
            info = String.format(Locale.ROOT, "%.1fs, %.2f xp", cooking.getCookingTime() / 20f, cooking.getExperience());
        } else if (recipe instanceof StonecutterRecipe cutter) {
            fixedTitle = "Stonecutting";
            if (!cutter.getIngredients().isEmpty()) add(slots, 1, 1, cutter.getIngredients().get(0), false, true);
        } else if (recipe instanceof SmithingRecipe smithing) {
            // 1.20.1 hides the three slots; the recipe only answers whether a stack fits (the slots are the matching items).
            // The stacks tried are those of the recipe's own ingredients (vanilla's and most mods' smithing recipes keep
            // them in fields). Trying every item in the game took 13 s in All the Mods 9 Expert, so that is only done for
            // a slot none of them fits.
            fixedTitle = "Smithing";
            final List<List<ItemStack>> fitting = fitting(smithing);
            for (int i = 0; i < 3; i++) {
                final List<ItemStack> options = new ArrayList<>();
                for (ItemStack stack : fitting.get(i)) options.add(share(stack));
                if (!options.isEmpty()) slots.add(new SlotView(i, 1, shareList(options), false, true));
            }
        } else {
            return null;
        }

        final ItemStack result = recipe.getResultItem(access);
        if (result == null || result.isEmpty()) return null;
        slots.add(new SlotView(OUT_X, OUT_Y, shareList(List.of(share(result))), true, true));

        final ItemStack station = recipe.getToastSymbol();
        // Cooking recipes cover smelting, blasting, smoking and campfires, so they are named by their station.
        final String title = fixedTitle != null ? fixedTitle : !station.isEmpty() ? station.getHoverName().getString() : "Recipe";

        return new RecipeView(title, station, List.copyOf(slots), info, crafting);
    }

    /** The stacks that fit the template, base and addition slot of a smithing recipe. */
    private static List<List<ItemStack>> fitting(SmithingRecipe smithing) {
        List<List<ItemStack>> known = FITTING.get(smithing);
        if (known == null) {
            final List<ItemStack> candidates = ingredientStacks(smithing);
            known = List.of(matching(smithing::isTemplateIngredient, candidates), matching(smithing::isBaseIngredient, candidates),
                    matching(smithing::isAdditionIngredient, candidates));
            FITTING.put(smithing, known);
        }
        return known;
    }

    private static List<ItemStack> matching(Predicate<ItemStack> fits, List<ItemStack> candidates) {
        final List<ItemStack> options = new ArrayList<>();
        for (ItemStack stack : candidates) {
            if (fits.test(stack)) {
                boolean dup = false;
                for (int i = 0, n = options.size(); i < n; i++) {
                    if (ItemStack.isSameItemSameTags(options.get(i), stack)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) options.add(stack);
            }
            if (options.size() >= MAX_OPTIONS) break;
        }
        if (options.isEmpty()) {
            for (ItemStack stack : everyItem()) {
                if (fits.test(stack)) options.add(stack);
                if (options.size() >= MAX_OPTIONS) break;
            }
        }
        return options;
    }

    private static final java.util.Map<Class<?>, List<java.lang.reflect.Field>> INGREDIENT_FIELDS = new java.util.concurrent.ConcurrentHashMap<>();

    /** The stacks of every Ingredient the recipe keeps in a field (its class and the classes above it), in field order. */
    private static List<ItemStack> ingredientStacks(Recipe<?> recipe) {
        final List<ItemStack> out = new ArrayList<>();
        try {
            for (java.lang.reflect.Field field : INGREDIENT_FIELDS.computeIfAbsent(recipe.getClass(), RecipeConverter::ingredientFields)) {
                if (field.get(recipe) instanceof Ingredient ingredient) {
                    for (ItemStack stack : ingredient.getItems()) if (!stack.isEmpty()) out.add(stack);
                }
            }
        } catch (IllegalAccessException | RuntimeException e) {
            return List.of(); // every slot is then matched against all items
        }
        return out;
    }

    private static List<java.lang.reflect.Field> ingredientFields(Class<?> type) {
        final List<java.lang.reflect.Field> out = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType() != Ingredient.class) continue;
                try {
                    field.setAccessible(true);
                    out.add(field);
                } catch (RuntimeException e) {
                    return List.of();
                }
            }
        }
        return out;
    }

    private static boolean add(List<SlotView> slots, int gx, int gy, Ingredient ingredient, boolean output, boolean indexed) {
        if (ingredient == null || ingredient.isEmpty()) return false;
        final List<ItemStack> options = new ArrayList<>();
        for (ItemStack stack : ingredient.getItems()) {
            if (!stack.isEmpty()) options.add(share(stack));
            if (options.size() >= MAX_OPTIONS) break;
        }
        if (options.isEmpty()) return false;
        slots.add(new SlotView(gx, gy, shareList(options), output, indexed));
        return true;
    }
}
