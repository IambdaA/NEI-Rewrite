package codechicken.nei.jei;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

import codechicken.nei.NotEnoughItems;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.material.Fluid;

/**
 * The "light read" of a JEI recipe: {@code category.setRecipe} runs once against a builder of NEI's own that only keeps what
 * the recipe index needs (each input and output slot's role and options as NEI's display stacks, its tooltip callbacks and
 * whether it has a custom renderer). JEI's own builder also makes a copy of every ingredient, a widget per slot and the
 * layout around them, which was two thirds of NEI's recipe reading time in All the Mods 9 Expert. JEI's layout is still
 * made, on the first draw, by {@code JeiDrawn}.
 *
 * <p>The builder is a proxy, so that one class fits the builder interfaces of every JEI version. A method it does not
 * know that could change a slot's ingredients makes the recipe {@link Unsupported}: that recipe is then read the full way,
 * and a category where this keeps happening is read the full way from then on.
 */
final class LightRead {

    static final int MAX_OPTIONS = 100;
    /** The same for a page's invisible ingredients, which are only looked up. */
    private static final int MAX_UNSEEN = 1000;

    private LightRead() {}

    /** The light builder can't tell what this recipe has: read it with JEI's own layout. */
    static final class Unsupported extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Unsupported(String why) {
            super(why, null, false, false);
        }
    }

    /** One input, output or (on a tag page) render-only slot as the recipe's category described it. */
    static final class Slot {
        final RecipeIngredientRole role;
        /** the page's invisible ingredients: lookups count them, nothing shows them */
        final boolean unseen;
        /** the options as NEI's stacks (at most {@link #MAX_OPTIONS}), shared stacks of the read */
        final List<ItemStack> options = new ArrayList<>();
        /** what was added, for the slot view the tooltip callbacks get: ITypedIngredient, or {type, ingredient} */
        private final List<Object> raw = new ArrayList<>();
        /** IRecipeSlotRichTooltipCallback or the older IRecipeSlotTooltipCallback, in the order they were added */
        List<Object> callbacks;
        /** the category drew the slot with its own renderer: its tooltip can say more than the callbacks */
        boolean customRenderer;
        /** the category drew the slot with a fluid renderer, whose tooltip names the amount */
        boolean fluidRenderer;
        String name;
        private IRecipeSlotView view;

        Slot(RecipeIngredientRole role, boolean unseen) {
            this.role = role;
            this.unseen = unseen;
        }

        private boolean full() {
            return options.size() >= (unseen ? MAX_UNSEEN : MAX_OPTIONS);
        }

        /** Tooltip callbacks the slot has. */
        boolean hasCallbacks() {
            return callbacks != null && !callbacks.isEmpty();
        }

        /** The lines the slot's callbacks add to an empty tooltip, or null when one of them failed. */
        List<net.minecraft.network.chat.Component> callbackLines(IIngredientManager ingredients) {
            if (!hasCallbacks()) return List.of();
            return ChanceDetect.linesOf(callbacks, view(ingredients));
        }

        private IRecipeSlotView view(IIngredientManager ingredients) {
            if (view == null) view = slotView(this, ingredients);
            return view;
        }
    }

    // ---- what the light read did, for the log ----

    /** What one category's light read has done; the category state is shared by every thread that reads it. */
    static final class Cat {
        /** 0: not measured yet, 1: use the light read, 2: read the full way */
        volatile int state;
        int width;
        int height;
        int pad;
        String offReason;
        final AtomicInteger light = new AtomicInteger();
        final AtomicInteger full = new AtomicInteger();
        final AtomicInteger sinceLight = new AtomicInteger();
        final AtomicInteger noView = new AtomicInteger();
        volatile String firstNoView;
        final ConcurrentHashMap<String, LongAdder> reasons = new ConcurrentHashMap<>();
    }

    private static final ConcurrentHashMap<IRecipeCategory<?>, Cat> CATS = new ConcurrentHashMap<>();

    static Cat cat(IRecipeCategory<?> category) {
        return CATS.computeIfAbsent(category, c -> new Cat());
    }

    static void reset() {
        CATS.clear();
    }

    /** Every category with how many recipes it read each way, for the summary line. */
    static java.util.Map<IRecipeCategory<?>, Cat> cats() {
        return CATS;
    }

    // ---- the builder ----

    /** What {@code setRecipe} described: the slots NEI reads, in the order the category added them. */
    static <T> List<Slot> record(IRecipeCategory<T> category, T recipe, IFocusGroup focus, IIngredientManager ingredients,
            boolean tags, long bucket) {
        return record(category, recipe, focus, new State(ingredients, tags, bucket, false));
    }

    /** Only the page's invisible ingredients, for a recipe read with JEI's layout, which does not name them. */
    static <T> List<Slot> unseen(IRecipeCategory<T> category, T recipe, IFocusGroup focus, IIngredientManager ingredients, long bucket) {
        return record(category, recipe, focus, new State(ingredients, false, bucket, true));
    }

    private static <T> List<Slot> record(IRecipeCategory<T> category, T recipe, IFocusGroup focus, State state) {
        final List<Slot> slots = new ArrayList<>();
        final IRecipeLayoutBuilder builder = (IRecipeLayoutBuilder) Proxy.newProxyInstance(IRecipeLayoutBuilder.class.getClassLoader(),
                new Class<?>[] { IRecipeLayoutBuilder.class }, new LayoutHandler(state, slots));
        category.setRecipe(builder, recipe, focus);
        slots.removeIf(s -> s.options.isEmpty());
        return slots;
    }

    /** {@code onlyUnseen}: keep the invisible ingredients and let every other call pass, known or not. */
    private record State(IIngredientManager ingredients, boolean tags, long bucket, boolean onlyUnseen) {}

    private static final class LayoutHandler implements InvocationHandler {
        private final State state;
        private final List<Slot> slots;

        LayoutHandler(State state, List<Slot> slots) {
            this.state = state;
            this.slots = slots;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "addInputSlot":
                    return slot(RecipeIngredientRole.INPUT, false);
                case "addOutputSlot":
                    return slot(RecipeIngredientRole.OUTPUT, false);
                case "addSlot", "addSlotToWidget":
                    return slot((RecipeIngredientRole) args[0], false);
                case "addInvisibleIngredients":
                    return slot((RecipeIngredientRole) args[0], true);
                case "moveRecipeTransferButton", "setShapeless":
                    return null;
                case "createFocusLink":
                    if (state.onlyUnseen()) return null;
                    // JEI lines up the options of linked slots (a recipe that gives one output per input option): not copied here
                    throw new Unsupported("focus link");
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "NEI light recipe layout builder";
                default:
                    if (state.onlyUnseen()) return method.getReturnType().isAssignableFrom(IRecipeSlotBuilder.class) ? sink() : null;
                    throw new Unsupported("builder method " + method.getName());
            }
        }

        private Object slot(RecipeIngredientRole role, boolean unseen) {
            final boolean wanted = role == RecipeIngredientRole.INPUT || role == RecipeIngredientRole.OUTPUT
                    || !unseen && state.tags() && role == RecipeIngredientRole.RENDER_ONLY;
            if (!wanted || !unseen && state.onlyUnseen()) return sink();
            final Slot slot = new Slot(role, unseen);
            slots.add(slot);
            return builder(new SlotHandler(state, slot));
        }

        private Object sink() {
            return builder(new SlotHandler(state, null));
        }
    }

    private static Object builder(SlotHandler handler) {
        final Object proxy = Proxy.newProxyInstance(IRecipeSlotBuilder.class.getClassLoader(), new Class<?>[] { IRecipeSlotBuilder.class },
                handler);
        handler.self = proxy;
        return proxy;
    }

    /** One slot builder; {@code slot} is null for a slot NEI doesn't read (a catalyst, a render-only slot): its adds are dropped. */
    private static final class SlotHandler implements InvocationHandler {
        private final State state;
        private final Slot slot;
        Object self;

        SlotHandler(State state, Slot slot) {
            this.state = state;
            this.slot = slot;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            final String name = method.getName();
            switch (name) {
                case "addIngredients":
                    if (args.length == 2) addAll((IIngredientType<?>) args[0], (List<?>) args[1]);
                    else addIngredient((Ingredient) args[0]);
                    return self;
                case "addIngredient":
                    add((IIngredientType<?>) args[0], args[1]);
                    return self;
                case "addIngredientsUnsafe":
                    for (Object o : (List<?>) args[0]) add(null, o);
                    return self;
                case "addTypedIngredient":
                    addTyped((ITypedIngredient<?>) args[0]);
                    return self;
                case "addTypedIngredients":
                    for (Object o : (List<?>) args[0]) addTyped((ITypedIngredient<?>) o);
                    return self;
                case "addOptionalTypedIngredients":
                    for (Object o : (List<?>) args[0]) ((Optional<?>) o).ifPresent(t -> addTyped((ITypedIngredient<?>) t));
                    return self;
                case "addItemStack":
                    add(null, args[0]);
                    return self;
                case "addItemStacks":
                    for (Object o : (List<?>) args[0]) add(null, o);
                    return self;
                case "addItemLike":
                    if (slot != null) add(null, new ItemStack((ItemLike) args[0]));
                    return self;
                case "addFluidStack":
                    addFluid(args);
                    return self;
                case "add": // JEI 26: one overloaded name
                    addNew(args);
                    return self;
                case "addTooltipCallback", "addRichTooltipCallback":
                    if (slot != null) {
                        if (slot.callbacks == null) slot.callbacks = new ArrayList<>(2);
                        slot.callbacks.add(args[0]);
                    }
                    return self;
                case "setCustomRenderer":
                    if (slot != null) slot.customRenderer = true;
                    return self;
                case "setSlotName":
                    if (slot != null) slot.name = (String) args[0];
                    return self;
                case "setFluidRenderer":
                    if (slot != null) slot.fluidRenderer = true;
                    return self;
                case "setStandardSlotBackground", "setOutputSlotBackground", "setBackground", "setOverlay",
                        "setHoverPadding", "setPosition":
                    return self;
                case "getWidth", "getHeight":
                    return 16;
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "NEI light recipe slot builder";
                default:
                    if (state.onlyUnseen()) return method.getReturnType().isInstance(self) ? self : null;
                    throw new Unsupported("slot builder method " + name);
            }
        }

        /** JEI 26's {@code add(...)}: a stack, an item, a fluid, a vanilla ingredient, an ingredient of a type; slot displays are not read. */
        private void addNew(Object[] args) {
            if (slot == null) return;
            final Object first = args[0];
            if (first instanceof ItemStack stack) add(null, stack);
            else if (first instanceof ItemLike item) add(null, new ItemStack(item));
            else if (first instanceof Fluid) addFluid(args);
            else if (first instanceof Ingredient ingredient) addIngredient(ingredient);
            else if (first instanceof ITypedIngredient<?> typed) addTyped(typed);
            else if (first instanceof IIngredientType<?> type && args.length == 2 && !(args[1] instanceof Ingredient)
                    && !args[1].getClass().getName().contains("SlotDisplay")) add(type, args[1]);
            else throw new Unsupported("add(" + first.getClass().getSimpleName() + ")");
        }

        private void addAll(IIngredientType<?> type, List<?> list) {
            if (slot == null) return;
            for (Object o : list) add(type, o);
        }

        private void addIngredient(Ingredient ingredient) {
            if (slot == null) return;
            ingredient.items().forEach(holder -> add(null, new ItemStack(holder)));
        }

        private void addFluid(Object[] args) {
            if (slot == null) return;
            final Fluid fluid = (Fluid) args[0];
            final long bucket = state.bucket();
            final long amount = args.length > 1 && args[1] instanceof Long n ? n : bucket;
            if (slot.full()) return;
            if (amount <= 0 || fluid == net.minecraft.world.level.material.Fluids.EMPTY) return; // an empty fluid stack: invalid to JEI
            // the loader's own unit to millibuckets, as the platform's fluidAmount does (Fabric: droplets / 81)
            final long mb = bucket == 1000 ? amount : Math.max(1, amount * 1000 / bucket);
            final ItemStack stack = NEIJeiPlugin.lightFluid(fluid, mb);
            if (stack.isEmpty()) return;
            slot.options.add(stack);
            slot.raw.add(new Object[] { fluid, amount });
        }

        private void addTyped(ITypedIngredient<?> typed) {
            if (slot == null || slot.full()) return;
            final ItemStack stack = NEIJeiPlugin.asStack(typed);
            if (stack.isEmpty()) return;
            slot.options.add(stack);
            slot.raw.add(typed);
        }

        private void add(IIngredientType<?> type, Object ingredient) {
            if (slot == null || slot.full() || ingredient == null) return;
            final ItemStack stack = NEIJeiPlugin.lightStack(ingredient, type, state.ingredients());
            if (stack.isEmpty()) return;
            slot.options.add(stack);
            slot.raw.add(new Object[] { type, ingredient });
        }
    }

    // ---- the slot view the tooltip callbacks are given ----

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static IRecipeSlotView slotView(Slot slot, IIngredientManager ingredients) {
        final java.util.function.Supplier<List<ITypedIngredient<?>>> typed = new java.util.function.Supplier<>() {
            private List<ITypedIngredient<?>> list;

            @Override
            public List<ITypedIngredient<?>> get() {
                if (list == null) {
                    final List<ITypedIngredient<?>> out = new ArrayList<>();
                    for (Object o : slot.raw) {
                        if (o instanceof ITypedIngredient<?> t) {
                            out.add(t);
                        } else if (o instanceof Object[] pair) {
                            IIngredientType type = (IIngredientType) pair[0];
                            final Object value = pair[1] instanceof Fluid fluid ? null : pair[1];
                            if (value == null) continue; // a fluid added by id: callbacks read it from the recipe, not from the slot
                            if (type == null) type = ingredients.getIngredientType(value);
                            ingredients.createTypedIngredient(type, value).ifPresent(t -> out.add((ITypedIngredient<?>) t));
                        }
                    }
                    list = List.copyOf(out);
                }
                return list;
            }
        };
        return (IRecipeSlotView) Proxy.newProxyInstance(IRecipeSlotView.class.getClassLoader(), new Class<?>[] { IRecipeSlotView.class },
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getRole":
                            return slot.role;
                        case "getAllIngredients", "getDisplayedIngredients":
                            return typed.get().stream();
                        case "getAllIngredientsList":
                            return typed.get();
                        case "getDisplayedIngredient":
                            if (args == null || args.length == 0) {
                                return typed.get().isEmpty() ? Optional.empty() : Optional.of(typed.get().get(0));
                            }
                            for (ITypedIngredient<?> t : typed.get()) {
                                if (t.getType() == args[0]) return Optional.of(t.getIngredient());
                            }
                            return Optional.empty();
                        case "getDisplayedItemStack":
                            for (ITypedIngredient<?> t : typed.get()) {
                                if (t.getIngredient() instanceof ItemStack stack) return Optional.of(stack);
                            }
                            return Optional.empty();
                        case "getItemStacks":
                            return typed.get().stream().map(t -> (Object) t.getIngredient()).filter(i -> i instanceof ItemStack)
                                    .map(i -> (ItemStack) i);
                        case "getIngredients":
                            return typed.get().stream().filter(t -> t.getType() == args[0]).map(t -> (Object) t.getIngredient());
                        case "isEmpty":
                            return slot.options.isEmpty();
                        case "getTagKey":
                            return Optional.empty();
                        case "getSlotName":
                            return Optional.ofNullable(slot.name);
                        case "drawHighlight":
                            return null;
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "NEI light recipe slot view";
                        default:
                            throw new Unsupported("slot view method " + method.getName());
                    }
                });
    }

    /** Logs a category's switch to the full read once. */
    static void off(IRecipeCategory<?> category, Cat cat, String reason) {
        synchronized (cat) {
            if (cat.state == 2) return;
            cat.state = 2;
            cat.offReason = reason;
        }
        NotEnoughItems.LOGGER.info("NEI light read: JEI category {} is read with JEI's layout ({})", category.getRecipeType().getUid(),
                reason);
    }
}
