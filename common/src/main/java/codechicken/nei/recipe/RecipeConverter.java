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

    /** The fuel slot's stacks for the registries they were made for: getFuel() builds its whole map on every call. */
    private static volatile Object fuelsFor;

    /** A new index build: the fuels are read again once (a /reload can change them), and the last world's are let go. */
    static void newBuild() {
        fuelsFor = null;
        fuels = List.of();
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
            final List<ItemStack> candidates = ingredientStacks(recipe);
            addMatching(slots, 0, 1, smithing::isTemplateIngredient, candidates);
            addMatching(slots, 1, 1, smithing::isBaseIngredient, candidates);
            addMatching(slots, 2, 1, smithing::isAdditionIngredient, candidates);
        } else {
            return null;
        }

        final ItemStack result = recipe.getResultItem(access);
        if (result == null || result.isEmpty()) return null;
        slots.add(new SlotView(OUT_X, OUT_Y, List.of(result.copy()), true, true));

        final ItemStack station = recipe.getToastSymbol();
        // Cooking recipes cover smelting, blasting, smoking and campfires, so they are named by their station.
        final String stationName = station.isEmpty() ? null : station.getHoverName().getString();
        final String title = fixedTitle != null ? fixedTitle : stationName != null ? stationName : "Recipe";

        return new RecipeView(title, station, List.copyOf(slots), info, crafting);
    }

    private static void addMatching(List<SlotView> slots, int gx, int gy, Predicate<ItemStack> fits, List<ItemStack> candidates) {
        final List<ItemStack> options = new ArrayList<>();
        for (ItemStack stack : candidates) {
            if (fits.test(stack) && options.stream().noneMatch(o -> ItemStack.isSameItemSameTags(o, stack))) options.add(stack.copy());
            if (options.size() >= MAX_OPTIONS) break;
        }
        if (options.isEmpty()) {
            for (ItemStack stack : everyItem()) {
                if (fits.test(stack)) options.add(stack.copy());
                if (options.size() >= MAX_OPTIONS) break;
            }
        }
        if (!options.isEmpty()) slots.add(new SlotView(gx, gy, options, false, true));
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
            if (!stack.isEmpty()) options.add(stack);
            if (options.size() >= MAX_OPTIONS) break;
        }
        if (options.isEmpty()) return false;
        slots.add(new SlotView(gx, gy, options, output, indexed));
        return true;
    }
}
