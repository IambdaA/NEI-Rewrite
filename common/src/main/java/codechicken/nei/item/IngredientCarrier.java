package codechicken.nei.item;

import java.util.function.Function;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/**
 * The stack that stands for a JEI ingredient that is neither an item nor a fluid (a Mekanism chemical): a glass bottle
 * whose custom data holds the ingredient id ({@link IngredientIds}), named for the ingredient, with its amount in
 * millibuckets as the count, as the fluid display items have. Every id function of {@link FluidDisplay} understands it,
 * so recipes, bookmarks and chains handle it like a fluid (bees, Tinkers' modifiers and the other types that aren't amounts are counted like items instead). It exists only on the client and is never given to anyone.
 */
public final class IngredientCarrier {

    static final String KEY = "nei_ingredient";
    private static volatile Function<String, String> namer = id -> null;

    private IngredientCarrier() {}

    /** The JEI bridge tells how JEI names an ingredient id (null while JEI is not ready). */
    public static void setNamer(Function<String, String> f) {
        namer = f == null ? id -> null : f;
    }

    private static volatile java.util.function.Supplier<java.util.List<ItemStack>> lister = java.util.List::of;
    private static volatile Function<String, java.util.List<String>> tagger = id -> java.util.List.of();

    /**
     * The JEI bridge tells which ingredients JEI lists that are neither items nor fluids (one carrier each, for the item
     * list) and what tags an ingredient has. Null for none (JEI not ready).
     */
    public static void setSource(java.util.function.Supplier<java.util.List<ItemStack>> all, Function<String, java.util.List<String>> tags) {
        lister = all == null ? java.util.List::of : all;
        tagger = tags == null ? id -> java.util.List.of() : tags;
    }

    /** One carrier (count 1) of every ingredient JEI lists that is neither an item nor a fluid. Client thread. */
    public static java.util.List<ItemStack> listed() {
        try {
            return lister.get();
        } catch (RuntimeException | LinkageError e) {
            return java.util.List.of();
        }
    }

    /** The tag ids JEI gives for a carrier's ingredient (a chemical's tags), empty for none. */
    public static java.util.List<String> tagsOf(ItemStack stack) {
        final String id = ingredientIdOf(stack);
        if (id == null) return java.util.List.of();
        try {
            return tagger.apply(id);
        } catch (RuntimeException | LinkageError e) {
            return java.util.List.of();
        }
    }

    /** The ingredient's own uid without the type ({@code beeingredient:productivebees:diamond}), or null for another stack. */
    public static String uidOf(ItemStack stack) {
        final String[] parts = IngredientIds.split(ingredientIdOf(stack));
        return parts == null ? null : parts[1];
    }

    /** The ingredient id a stack carries, or null for any other stack. */
    public static String ingredientIdOf(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Items.GLASS_BOTTLE)) return null;
        final CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        if (!data.contains(KEY)) return null;
        @SuppressWarnings("deprecation")
        final String id = data.getUnsafe().getString(KEY);
        return IngredientIds.isId(id) ? id : null;
    }

    public static boolean is(ItemStack stack) {
        return ingredientIdOf(stack) != null;
    }

    /** Is this a carrier of an ingredient measured in millibuckets (a chemical, not a bee)? */
    public static boolean isMeasured(ItemStack stack) {
        final String[] parts = IngredientIds.split(ingredientIdOf(stack));
        return parts != null && !IngredientIds.isCountedType(parts[0]);
    }

    /** A carrier of this ingredient id with this amount of millibuckets, or empty when the id is no ingredient id. */
    public static ItemStack of(String ingredientId, long millibuckets) {
        final String[] parts = IngredientIds.split(ingredientId);
        if (parts == null) return ItemStack.EMPTY;
        final ItemStack stack = new ItemStack(Items.GLASS_BOTTLE);
        final CompoundTag tag = new CompoundTag();
        tag.putString(KEY, ingredientId);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        String name = null;
        try {
            name = namer.apply(ingredientId);
        } catch (RuntimeException | LinkageError e) {
            // a mod's broken name: the id stands in
        }
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name == null || name.isBlank() ? parts[1] : name)
                .withStyle(s -> s.withItalic(false)));
        if (millibuckets > 1) stack.setCount((int) Math.min(Integer.MAX_VALUE, millibuckets)); // a bee's number for a bee
        return stack;
    }

    /** The carrier a carrier id ({@link IngredientIds#carrierId}) stands for, or empty. */
    public static ItemStack ofCarrierId(String carrierId) {
        final String id = IngredientIds.ingredientIdOf(carrierId);
        return id == null ? ItemStack.EMPTY : of(id, 1);
    }

    /** The mod that owns the ingredient (from its uid or its type). */
    public static String namespaceOf(ItemStack stack) {
        return IngredientIds.namespaceOf(ingredientIdOf(stack));
    }

    public static Item item() {
        return Items.GLASS_BOTTLE;
    }
}
