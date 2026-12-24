package codechicken.nei.jei;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import codechicken.nei.NotEnoughItems;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * The slots of a GregTech machine recipe (GTCEu's JEI recipe object {@code GTRecipeWrapper}) read straight from its
 * {@code GTRecipe}, for the light read ({@link LightRead}). GTCEu's category builds a whole LDLib widget tree for every
 * recipe just so {@code setRecipe} can walk it for its slots, which was a third of the time NEI spent reading JEI's recipes
 * in All the Mods 9 Expert. Items come first, then fluids, then the programmed circuit, for the inputs and then the outputs
 * (the order of GTCEu's own recipe screen). Anything else in a recipe (another capability with contents, a field that
 * is not where this reads it) is {@link LightRead.Unsupported}: that recipe is read with JEI's layout.
 */
final class GtRead {

    private static final String WRAPPER = "com.gregtechceu.gtceu.integration.jei.recipe.GTRecipeWrapper";

    private GtRead() {}

    /** The reflection handles, found once from the wrapper's class; null while unknown, {@link #NONE} once they can't be had. */
    private record Handles(Field recipe, Field inputs, Field outputs, Field content, Field value, Method items, Method stacks) {}

    private static final Handles NONE = new Handles(null, null, null, null, null, null, null);
    private static volatile Handles handles;
    private static final Map<Class<?>, java.util.Optional<Method>> STACKS_METHOD = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether this JEI recipe object is a GregTech recipe this class can read. */
    static boolean handles(Object recipe) {
        return recipe != null && recipe.getClass().getName().equals(WRAPPER) && handlesOf(recipe) != NONE;
    }

    private static Handles handlesOf(Object wrapper) {
        Handles h = handles;
        if (h != null) return h;
        try {
            final Field recipe = wrapper.getClass().getField("recipe");
            final Class<?> gt = recipe.getType();
            final Field inputs = gt.getField("inputs");
            final Field outputs = gt.getField("outputs");
            final Class<?> contentClass = Class.forName("com.gregtechceu.gtceu.api.recipe.content.Content", false, gt.getClassLoader());
            final Field content = contentClass.getField("content");
            h = new Handles(recipe, inputs, outputs, content, null, null, null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.info("NEI light read: GregTech's recipes can't be read directly ({}); they use JEI's layout", e.toString());
            h = NONE;
        }
        handles = h;
        return h;
    }

    /** The input and output slots of a GregTech recipe, in the order of its recipe screen. */
    static List<LightRead.Slot> slots(Object wrapper, IIngredientManager ingredients) {
        final Handles h = handlesOf(wrapper);
        if (h == NONE) throw new LightRead.Unsupported("GregTech reflection");
        final List<LightRead.Slot> out = new ArrayList<>();
        try {
            final Object gt = h.recipe().get(wrapper);
            side((Map<?, ?>) h.inputs().get(gt), RecipeIngredientRole.INPUT, h, ingredients, out);
            side((Map<?, ?>) h.outputs().get(gt), RecipeIngredientRole.OUTPUT, h, ingredients, out);
        } catch (IllegalAccessException e) {
            throw new LightRead.Unsupported("GregTech field access");
        }
        return out;
    }

    private static void side(Map<?, ?> contents, RecipeIngredientRole role, Handles h, IIngredientManager ingredients,
            List<LightRead.Slot> out) throws IllegalAccessException {
        List<?> items = List.of();
        List<?> fluids = List.of();
        for (Map.Entry<?, ?> entry : contents.entrySet()) {
            final List<?> list = (List<?>) entry.getValue();
            if (list == null || list.isEmpty()) continue;
            final String cap = entry.getKey().getClass().getSimpleName();
            if (cap.equals("ItemRecipeCapability")) items = list;
            else if (cap.equals("FluidRecipeCapability")) fluids = list;
            else throw new LightRead.Unsupported("GregTech capability " + cap);
        }
        final List<LightRead.Slot> circuits = new ArrayList<>();
        for (Object content : items) {
            final LightRead.Slot slot = slot(role, h.content().get(content), ingredients);
            if (slot == null) continue;
            if (circuit(slot)) circuits.add(slot);
            else out.add(slot);
        }
        for (Object content : fluids) {
            final LightRead.Slot slot = slot(role, h.content().get(content), ingredients);
            if (slot != null) out.add(slot);
        }
        out.addAll(circuits);
    }

    private static boolean circuit(LightRead.Slot slot) {
        return role(slot) == RecipeIngredientRole.INPUT && slot.options.size() > 0
                && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(slot.options.get(0).getItem()).toString()
                        .equals("gtceu:programmed_circuit");
    }

    private static RecipeIngredientRole role(LightRead.Slot slot) {
        return slot.role;
    }

    /** One content as a slot: its items or fluid stacks as options. Null when it has none. */
    private static LightRead.Slot slot(RecipeIngredientRole role, Object value, IIngredientManager ingredients) {
        if (value == null) return null;
        final LightRead.Slot slot = new LightRead.Slot(role, false);
        slot.customRenderer = true; // as GregTech's slots draw themselves: the chance comes from GregTech's own flags
        if (value instanceof Ingredient ingredient) {
            for (ItemStack stack : itemsOf(ingredient)) add(slot, stack, ingredients);
        } else {
            final Object stacks;
            try {
                final Class<?> cls = value.getClass();
                java.util.Optional<Method> m = STACKS_METHOD.get(cls);
                if (m == null) {
                    try {
                        m = java.util.Optional.of(cls.getMethod("getStacks"));
                    } catch (NoSuchMethodException e) {
                        m = java.util.Optional.empty();
                    }
                    STACKS_METHOD.put(cls, m);
                }
                if (m.isEmpty()) throw new LightRead.Unsupported("GregTech content " + cls.getSimpleName());
                stacks = m.get().invoke(value);
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new LightRead.Unsupported("GregTech content " + value.getClass().getSimpleName());
            }
            if (!(stacks instanceof Object[] array)) throw new LightRead.Unsupported("GregTech content " + value.getClass().getSimpleName());
            for (Object fluidStack : array) add(slot, fluidStack, ingredients);
        }
        return slot.options.isEmpty() ? null : slot;
    }

    private static void add(LightRead.Slot slot, Object ingredient, IIngredientManager ingredients) {
        if (slot.options.size() >= LightRead.MAX_OPTIONS) return;
        final ItemStack stack = NEIJeiPlugin.lightStack(ingredient, null, ingredients);
        if (!stack.isEmpty()) slot.options.add(stack);
    }

    private static ItemStack[] itemsOf(Ingredient ingredient) {
        return ingredient.items().map(ItemStack::new).toArray(ItemStack[]::new);
    }
}
