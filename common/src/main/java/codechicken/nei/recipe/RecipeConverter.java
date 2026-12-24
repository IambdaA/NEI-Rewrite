package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CampfireCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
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

    private record StackKey(net.minecraft.world.item.Item item, int count, net.minecraft.core.component.DataComponentPatch patch) {}

    private static volatile Interner<ItemStack> interner;

    /** The fuel slot's stacks for the registries they were made for: getFuel() builds its whole map on every call. */
    private static volatile Object fuelsFor;

    /** A new index build: the fuels are read again once (a /reload can change them), and the last world's are let go. */
    static void newBuild() {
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
        final StackKey key = new StackKey(stack.getItem(), stack.getCount(), stack.getComponentsPatch());
        return in.value(key, stack::copy);
    }

    private static List<ItemStack> shareList(List<ItemStack> list) {
        final Interner<ItemStack> in = interner;
        return in == null ? list : in.list(list);
    }
    private static volatile List<ItemStack> fuels = List.of();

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
    static RecipeView convert(RecipeHolder<?> holder, RegistryAccess access) {
        final Recipe<?> recipe = holder.value();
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
        } else if (recipe instanceof SmithingTransformRecipe smithing) {
            fixedTitle = "Smithing";
            add(slots, 0, 1, smithing.template, false, true);
            add(slots, 1, 1, smithing.base, false, true);
            add(slots, 2, 1, smithing.addition, false, true);
        } else if (recipe instanceof SmithingTrimRecipe trim) {
            fixedTitle = "Smithing";
            add(slots, 0, 1, trim.template, false, true);
            add(slots, 1, 1, trim.base, false, true);
            add(slots, 2, 1, trim.addition, false, true);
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
