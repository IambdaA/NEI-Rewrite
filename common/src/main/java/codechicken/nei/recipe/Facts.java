package codechicken.nei.recipe;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.api.RecipeFacts;
import codechicken.nei.api.RecipeFactsProvider;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;

/**
 * What the recipe's own mod knows that a stack list can't say: result chances, inputs a craft does not use up, what it
 * leaves behind. {@link #of} collects them for one recipe object (the one a JEI category was built on): first the
 * providers mods registered through {@code API.addRecipeFactsProvider}, then NEI's own readers for GregTech (its
 * {@code Content} chance, maxChance and not-consumed inputs, read exactly) and Create (its {@code ProcessingOutput}
 * chances and a deployer's kept held item). {@link #apply} puts them on the slot views. A recipe none of them knows keeps
 * what the tooltip check found, and a recipe they know only in part keeps that for the rest.
 */
public final class Facts {

    private static final String GT_RECIPE = "com.gregtechceu.gtceu.api.recipe.GTRecipe";
    private static final String GT_WRAPPER = "com.gregtechceu.gtceu.integration.jei.recipe.GTRecipeWrapper";
    private static final String CREATE_RECIPE = "com.simibubi.create.content.processing.recipe.ProcessingRecipe";
    private static final String CREATE_APPLICATION = "com.simibubi.create.content.kinetics.deployer.ItemApplicationRecipe";
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    /** {@code -Dnei.recipeFacts=false} turns every reader off (providers and NEI's own): slots keep what their tooltips say. */
    private static volatile boolean enabled = !"false".equalsIgnoreCase(System.getProperty("nei.recipeFacts"));

    /** Switches the readers on or off for the rest of the session (for tests that compare both). */
    public static void setEnabled(boolean on) {
        enabled = on;
    }

    private static final List<RecipeFactsProvider> PROVIDERS = new CopyOnWriteArrayList<>();

    private enum Kind { NONE, HOLDER, GT_RECIPE, GT_WRAPPER, CREATE, CREATE_APP }

    private static final Map<Class<?>, Kind> KINDS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Class<?>, Map<String, java.util.Optional<Method>>> METHODS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Class<?>, Map<String, java.lang.reflect.Field>> FIELDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Kind kindOf(Class<?> type) {
        Kind k = KINDS.get(type);
        if (k != null) return k;
        final String name = type.getName();
        if (type.getSimpleName().equals("RecipeHolder")) k = Kind.HOLDER;
        else if (name.equals(GT_RECIPE)) k = Kind.GT_RECIPE;
        else if (name.equals(GT_WRAPPER)) k = Kind.GT_WRAPPER;
        else if (isApplication(type)) k = Kind.CREATE_APP;
        else if (isCreate(type)) k = Kind.CREATE;
        else k = Kind.NONE;
        KINDS.put(type, k);
        return k;
    }

    private static java.lang.reflect.Field field(Class<?> type, String name) throws NoSuchFieldException {
        final Map<String, java.lang.reflect.Field> byName = FIELDS.computeIfAbsent(type, k -> new java.util.concurrent.ConcurrentHashMap<>());
        java.lang.reflect.Field f = byName.get(name);
        if (f == null) {
            f = type.getField(name);
            byName.put(name, f);
        }
        return f;
    }

    private Facts() {}

    /**
     * One stack's facts, by NEI's id of the stack ({@link FluidDisplay#idOf}).
     *
     * @param input     true for an input, false for a result
     * @param amount    the stack's count (a fluid's millibuckets)
     * @param chance    a result's chance, 1 for always
     * @param consumed  an input's: false when a craft leaves it
     * @param remainder an input's leftover, or empty
     */
    public record Entry(String id, long amount, boolean input, float chance, boolean consumed, ItemStack remainder) {}

    public static Runnable addProvider(RecipeFactsProvider provider) {
        PROVIDERS.add(provider);
        return () -> PROVIDERS.remove(provider);
    }

    /** The facts of this recipe object; empty when nothing knows it. Never throws. */
    public static List<Entry> of(Object recipe) {
        if (recipe == null || !enabled) return List.of();
        for (RecipeFactsProvider provider : PROVIDERS) {
            try {
                final RecipeFacts facts = provider.facts(recipe);
                if (facts == null) continue;
                final List<Entry> out = new ArrayList<>();
                for (RecipeFacts.Entry e : facts.inputs()) add(out, true, e);
                for (RecipeFacts.Entry e : facts.outputs()) add(out, false, e);
                return out;
            } catch (RuntimeException | LinkageError e) {
                if (WARNED.compareAndSet(false, true)) {
                    NotEnoughItems.LOGGER.warn("A recipe facts provider ({}) failed; its facts for that recipe are skipped", provider.getClass().getName(), e);
                }
            }
        }
        recipe = unwrap(recipe);
        final Kind kind = kindOf(recipe.getClass());
        if (kind == Kind.GT_RECIPE || kind == Kind.GT_WRAPPER) return gregTech(recipe, kind == Kind.GT_WRAPPER);
        if (kind == Kind.CREATE || kind == Kind.CREATE_APP) return create(recipe, kind == Kind.CREATE_APP);
        return List.of();
    }

    /** 1.21 keeps a recipe in a holder next to its id: the recipe inside, else the object itself. */
    private static Object unwrap(Object recipe) {
        if (recipe != null && kindOf(recipe.getClass()) == Kind.HOLDER) {
            try {
                final Object inner = call(recipe, "value");
                if (inner != null) return inner;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // keep the holder
            }
        }
        return recipe;
    }

    private static void add(List<Entry> out, boolean input, RecipeFacts.Entry e) {
        if (e.stack().isEmpty()) return;
        final float chance = e.chance() > 0 && e.chance() <= 1 ? e.chance() : 1f;
        out.add(new Entry(FluidDisplay.idOf(e.stack()), e.stack().getCount(), input, input ? 1f : chance, !input || e.consumed(), input ? e.remainder() : ItemStack.EMPTY));
    }

    /**
     * Puts one recipe's facts on its slots, one slot after another in the recipe's order. A slot takes the facts that name
     * its stack: an entry with the same id and, when the recipe lists the same item more than once with different facts,
     * the one with the same count, else (same item and count twice) the one in the same place among the entries of that
     * item. GregTech lists its contents in an order its slots don't follow, so for GregTech the second case keeps the safe
     * side instead (a result that may not drop, an input that is used up).
     */
    public static final class Matcher {

        private final List<Entry> facts;
        private final boolean ordered;
        private final Map<String, Integer> seen = new java.util.HashMap<>();

        Matcher(List<Entry> facts, boolean ordered) {
            this.facts = facts;
            this.ordered = ordered;
        }

        /** The slot with its facts, or the slot itself (the same object) when no entry names its stack. */
        public SlotView apply(SlotView slot) {
            if (facts.isEmpty() || slot.options().isEmpty() || slot.options().get(0).isEmpty()) return slot;
            final ItemStack first = slot.options().get(0);
            final String id = FluidDisplay.idOf(first);
            final long amount = first.getCount();
            final List<Entry> same = new ArrayList<>();
            for (Entry e : facts) if (e.input() != slot.output() && e.id().equals(id)) same.add(e);
            if (same.isEmpty()) return slot;
            final int place = seen.merge((slot.output() ? "o" : "i") + id, 1, Integer::sum) - 1;
            Entry pick = same.get(0);
            boolean differ = false;
            for (Entry e : same) if (e.chance() != pick.chance() || e.consumed() != pick.consumed()) differ = true;
            if (differ) {
                Entry byAmount = null;
                int sameAmount = 0;
                for (Entry e : same) {
                    if (e.amount() == amount) {
                        byAmount = e;
                        sameAmount++;
                    }
                }
                if (sameAmount == 1) pick = byAmount;
                else if (ordered) pick = same.get(Math.min(place, same.size() - 1));
                else return slot.withFacts(slot.output() ? SlotView.UNKNOWN_CHANCE : 1f, true, ItemStack.EMPTY);
            }
            return slot.withFacts(pick.chance(), pick.consumed(), pick.remainder());
        }
    }

    /** The matcher for a recipe object's facts ({@link #of}); matches nothing when nothing knows the recipe. */
    public static Matcher matcher(Object recipe) {
        final List<Entry> facts = of(recipe);
        if (facts.isEmpty()) return NONE;
        final Object plain = unwrap(recipe);
        final Kind kind = plain == null ? Kind.NONE : kindOf(plain.getClass());
        return new Matcher(facts, kind != Kind.GT_RECIPE && kind != Kind.GT_WRAPPER);
    }

    /** The matcher of a recipe nothing knows facts of: {@link Matcher#apply} gives every slot back as it is. */
    public static final Matcher NONE = new Matcher(List.of(), true);

    // ---- GregTech ----

    private static List<Entry> gregTech(Object recipe, boolean wrapped) {
        try {
            final Object gt = wrapped ? field(recipe.getClass(), "recipe").get(recipe) : recipe;
            final Class<?> gtClass = gt.getClass();
            final List<Entry> result = new ArrayList<>();
            gtSide((Map<?, ?>) field(gtClass, "inputs").get(gt), true, result);
            gtSide((Map<?, ?>) field(gtClass, "outputs").get(gt), false, result);
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            if (WARNED.compareAndSet(false, true)) {
                NotEnoughItems.LOGGER.warn("Could not read GregTech's chances and kept inputs; its slots use the tooltip lines", e);
            }
            return List.of();
        }
    }

    private static void gtSide(Map<?, ?> contents, boolean input, List<Entry> result) throws ReflectiveOperationException {
        for (Map.Entry<?, ?> entry : contents.entrySet()) {
            final String cap = entry.getKey().getClass().getSimpleName();
            if (!cap.equals("ItemRecipeCapability") && !cap.equals("FluidRecipeCapability")) continue;
            for (Object content : (Iterable<?>) entry.getValue()) {
                final Class<?> type = content.getClass();
                final int chance = field(type, "chance").getInt(content);
                final int max = field(type, "maxChance").getInt(content);
                final Object value = field(type, "content").get(content);
                if (value == null) continue;
                // GregTech: chance 0 on an input is "not consumed"; on a result, 0 or a full chance is a sure drop
                final boolean consumed = !input || chance != 0;
                final float rate = !input && chance > 0 && max > 0 && chance < max ? (float) chance / max : 1f;
                if ((value instanceof Ingredient ingredient ? itemsOf(ingredient) : call(value, "getItems")) instanceof ItemStack[] stacks) {
                    for (ItemStack stack : stacks) {
                        if (!stack.isEmpty()) result.add(new Entry(FluidDisplay.idOf(stack), stack.getCount(), input, rate, consumed, ItemStack.EMPTY));
                    }
                } else if (call(value, "getStacks") instanceof Object[] fluidStacks) {
                    for (Object fluidStack : fluidStacks) {
                        final Fluid fluid = (Fluid) call(fluidStack, "getFluid");
                        final Object count = call(fluidStack, "getAmount");
                        final long amount = count instanceof Number n ? n.longValue() : 0;
                        if (fluid == null || amount <= 0) continue;
                        final String fluidId = FluidDisplay.idOf(fluid);
                        if (fluidId != null) result.add(new Entry(fluidId, amount, input, rate, consumed, ItemStack.EMPTY));
                    }
                }
            }
        }
    }

    // ---- Create ----

    private static boolean isCreate(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) if (c.getName().equals(CREATE_RECIPE)) return true;
        return false;
    }

    private static boolean isApplication(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) if (c.getName().equals(CREATE_APPLICATION)) return true;
        return false;
    }

    /** Create's recipes: each rollable result's chance, and the held item of a deployer recipe that keeps it. */
    private static List<Entry> create(Object recipe, boolean application) {
        try {
            final List<Entry> result = new ArrayList<>();
            if (call(recipe, "getRollableResults") instanceof List<?> outputs) {
                for (Object output : outputs) {
                    final Object stack = call(output, "getStack");
                    final Object chance = call(output, "getChance");
                    if (!(stack instanceof ItemStack s) || s.isEmpty() || !(chance instanceof Number n)) continue;
                    final float rate = n.floatValue();
                    result.add(new Entry(FluidDisplay.idOf(s), s.getCount(), false, rate > 0 && rate < 1 ? rate : 1f, true, ItemStack.EMPTY));
                }
            }
            if (application && Boolean.TRUE.equals(call(recipe, "shouldKeepHeldItem"))
                    && call(recipe, "getRequiredHeldItem") instanceof Ingredient held) {
                for (ItemStack stack : itemsOf(held)) {
                    if (!stack.isEmpty()) result.add(new Entry(FluidDisplay.idOf(stack), stack.getCount(), true, 1f, false, ItemStack.EMPTY));
                }
            }
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            if (WARNED.compareAndSet(false, true)) NotEnoughItems.LOGGER.warn("Could not read Create's chances; its slots use the tooltip lines", e);
            return List.of();
        }
    }

    /** A vanilla ingredient's stacks (this version has no getItems: its items are holders). */
    private static ItemStack[] itemsOf(Ingredient ingredient) {
        return ingredient.items().map(ItemStack::new).toArray(ItemStack[]::new);
    }

    /** The result of the public no-argument method, or null when the object has no such method. */
    private static Object call(Object target, String name) throws ReflectiveOperationException {
        final Class<?> type = target.getClass();
        final Map<String, java.util.Optional<Method>> byName = METHODS.computeIfAbsent(type, k -> new java.util.concurrent.ConcurrentHashMap<>());
        java.util.Optional<Method> found = byName.get(name);
        if (found == null) {
            try {
                found = java.util.Optional.of(type.getMethod(name));
            } catch (NoSuchMethodException e) {
                found = java.util.Optional.empty();
            }
            byName.put(name, found);
        }
        return found.isPresent() ? found.get().invoke(target) : null;
    }
}
