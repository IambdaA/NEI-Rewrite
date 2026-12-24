package codechicken.nei.jei;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.client.CarrierRenderer;
import codechicken.nei.item.IngredientCarrier;
import codechicken.nei.item.IngredientIds;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * JEI ingredients that are neither items nor fluids (Mekanism's chemicals ...) as {@link IngredientCarrier} stacks: the
 * id is built from JEI's type uid and the ingredient's own uid, the amount in millibuckets is the count, and the carrier is
 * drawn and described by JEI's renderer for its type. Looking an id up again (a bookmark after a restart) walks the
 * ingredients JEI has of that type once.
 */
final class IngredientCarriers {

    private record Ref<V>(IIngredientType<V> type, V value, String name) {}

    private static final Map<String, Ref<?>> REFS = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, Ref<?>>> BY_TYPE = new ConcurrentHashMap<>();
    private static final Map<String, IDrawable> DRAWABLES = new ConcurrentHashMap<>();
    private static final Map<String, String> NAMES = new ConcurrentHashMap<>();
    private static final Map<Class<?>, java.util.Optional<Method>> GETTERS = new ConcurrentHashMap<>();
    private static volatile IJeiRuntime runtime;
    private static volatile boolean warned;
    private static volatile List<ItemStack> LISTED;

    private IngredientCarriers() {}

    static void install(IJeiRuntime rt) {
        uninstall();
        runtime = rt;
        codechicken.nei.ItemList.forgetSubtyped(); // entries made before JEI knew the names
        IngredientCarrier.setNamer(IngredientCarriers::nameOf);
        IngredientIds.setModCheck(NotEnoughItems.platform()::isModLoaded);
        IngredientCarrier.setSource(IngredientCarriers::listed, IngredientCarriers::tags);
        // the item list adds JEI's bees, chemicals ... on the client thread (their names come from JEI's tooltips)
        net.minecraft.client.Minecraft.getInstance().execute(codechicken.nei.ItemList::carriersChanged);
        CarrierRenderer.set(new CarrierRenderer.Impl() {

            @Override
            public boolean draw(net.minecraft.client.gui.GuiGraphics g, String id, int x, int y) {
                return IngredientCarriers.draw(g, id, x, y);
            }

            @Override
            public List<Component> tooltip(String id, long millibuckets) {
                return IngredientCarriers.tooltip(id, millibuckets);
            }
        });
    }

    static void uninstall() {
        runtime = null;
        REFS.clear();
        BY_TYPE.clear();
        DRAWABLES.clear();
        NAMES.clear();
        LISTED = null;
        IngredientCarrier.setNamer(null);
        IngredientCarrier.setSource(null, null);
        CarrierRenderer.set(null);
    }

    /** The carrier of a JEI ingredient (its amount in millibuckets as the count, a bee's number), or empty for an item or a fluid. */
    static ItemStack of(ITypedIngredient<?> typed) {
        final IJeiRuntime rt = runtime;
        if (rt == null) return ItemStack.EMPTY;
        try {
            return ofTyped(rt, typed);
        } catch (RuntimeException | LinkageError e) {
            warnOnce("ingredient", e);
            return ItemStack.EMPTY;
        }
    }

    private static <V> ItemStack ofTyped(IJeiRuntime rt, ITypedIngredient<V> typed) {
        return ofValue(rt, typed.getType(), typed.getIngredient());
    }

    private static <V> ItemStack ofValue(IJeiRuntime rt, IIngredientType<V> type, V value) {
        if (value == null || type == VanillaTypes.ITEM_STACK) return ItemStack.EMPTY;
        final IIngredientHelper<V> helper = rt.getIngredientManager().getIngredientHelper(type);
        final String id = idFor(helper, type, value);
        if (id == null) return ItemStack.EMPTY;
        REFS.putIfAbsent(id, new Ref<>(type, value, helper.getDisplayName(value)));
        final long jei = jeiAmount(helper, value);
        // a bee is counted like an item; a chemical in millibuckets like a fluid
        return IngredientCarrier.of(id, IngredientIds.isCountedType(type.getUid()) ? IngredientIds.count(jei)
                : IngredientIds.amount(jei, ownAmount(value)));
    }

    private static <V> String idFor(IIngredientHelper<V> helper, IIngredientType<V> type, V value) {
        return IngredientIds.makeId(type.getUid(), String.valueOf(helper.getUniqueId(helper.normalizeIngredient(helper.copyIngredient(value)),
                UidContext.Ingredient)));
    }

    /** JEI's amount of an ingredient; 0 on a JEI from before IIngredientHelper#getAmount (the ingredient's own is read then). */
    private static <V> long jeiAmount(IIngredientHelper<V> helper, V value) {
        try {
            return helper.getAmount(value);
        } catch (NoSuchMethodError e) {
            return 0;
        }
    }

    /** The ingredient's own {@code getAmount()} (Mekanism's chemical stacks have one), or null. */
    private static Number ownAmount(Object value) {
        final java.util.Optional<Method> getter = GETTERS.computeIfAbsent(value.getClass(), c -> {
            try {
                final Method m = c.getMethod("getAmount");
                return Number.class.isAssignableFrom(boxed(m.getReturnType())) ? java.util.Optional.of(m) : java.util.Optional.empty();
            } catch (ReflectiveOperationException | RuntimeException e) {
                return java.util.Optional.empty();
            }
        });
        if (getter.isEmpty()) return null;
        try {
            return (Number) getter.get().invoke(value);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Class<?> boxed(Class<?> c) {
        if (c == long.class) return Long.class;
        if (c == int.class) return Integer.class;
        return c;
    }

    // ------------------------------------------------------------ the item list's carriers

    /** How NEI shows one of JEI's ingredient types. */
    enum Handling { ITEM, FLUID, CARRIER_COUNTED, CARRIER_MB, DROPPED, EMPTY }

    /** How NEI shows this type of JEI ingredient, judged from its first ingredient. */
    static <V> Handling handling(IJeiRuntime rt, IIngredientType<V> type) {
        if (type == VanillaTypes.ITEM_STACK) return Handling.ITEM;
        final java.util.Iterator<V> all = rt.getIngredientManager().getAllIngredients(type).iterator();
        if (!all.hasNext()) return Handling.EMPTY;
        final V first = all.next();
        if (first instanceof ItemStack) return Handling.ITEM;
        if (NotEnoughItems.platform().fluidOf(first) != null) return Handling.FLUID;
        try {
            if (ofValue(rt, type, first).isEmpty()) return Handling.DROPPED;
        } catch (RuntimeException | LinkageError e) {
            return Handling.DROPPED;
        }
        return IngredientIds.isCountedType(type.getUid()) ? Handling.CARRIER_COUNTED : Handling.CARRIER_MB;
    }

    /**
     * One carrier (count 1) of every ingredient JEI lists that is neither an item nor a fluid, in JEI's order: the item
     * list's bees, chemicals ... Made once per JEI runtime, on the client thread (the names come from JEI's tooltips).
     */
    private static List<ItemStack> listed() {
        List<ItemStack> out = LISTED;
        if (out != null) return out;
        final IJeiRuntime rt = runtime;
        if (rt == null) return List.of();
        final List<ItemStack> list = new ArrayList<>();
        for (IIngredientType<?> type : rt.getIngredientManager().getRegisteredIngredientTypes()) {
            try {
                final Handling h = handling(rt, type);
                if (h == Handling.CARRIER_COUNTED || h == Handling.CARRIER_MB) listType(rt, type, list);
            } catch (RuntimeException | LinkageError e) {
                warnOnce("ingredient list", e);
            }
        }
        LISTED = out = List.copyOf(list);
        return out;
    }

    private static <V> void listType(IJeiRuntime rt, IIngredientType<V> type, List<ItemStack> out) {
        final java.util.Set<String> seen = new java.util.HashSet<>();
        for (V value : rt.getIngredientManager().getAllIngredients(type)) {
            final ItemStack carrier = ofValue(rt, type, value);
            if (carrier.isEmpty()) continue;
            if (seen.add(IngredientCarrier.ingredientIdOf(carrier))) {
                carrier.setCount(1);
                out.add(carrier);
            }
        }
    }

    /** The tag ids JEI's helper gives for an ingredient id (a chemical's tags). */
    private static List<String> tags(String id) {
        final IJeiRuntime rt = runtime;
        final Ref<?> ref = rt == null ? null : resolve(id);
        return ref == null ? List.of() : tagsOf(rt.getIngredientManager(), ref);
    }

    private static <V> List<String> tagsOf(IIngredientManager manager, Ref<V> ref) {
        return manager.getIngredientHelper(ref.type()).getTagStream(ref.value()).map(Object::toString).toList();
    }

    private static boolean isOddName(String name) {
        return name == null || name.isBlank() || name.contains("translation{") || name.contains("literal{")
                || name.contains("empty[");
    }

    /** How many of a type's ingredients have a name a mod made wrongly ("translation{key=...}"). */
    static <V> int oddNames(IJeiRuntime rt, IIngredientType<V> type) {
        final IIngredientHelper<V> helper = rt.getIngredientManager().getIngredientHelper(type);
        int odd = 0;
        for (V value : rt.getIngredientManager().getAllIngredients(type)) {
            try {
                if (isOddName(helper.getDisplayName(value))) odd++;
            } catch (RuntimeException | LinkageError e) {
                odd++;
            }
        }
        return odd;
    }

    // ------------------------------------------------------------ from an id back to JEI's ingredient

    private static Ref<?> resolve(String id) {
        final Ref<?> known = REFS.get(id);
        if (known != null) return known;
        final IJeiRuntime rt = runtime;
        final String[] parts = IngredientIds.split(id);
        if (rt == null || parts == null) return null;
        try {
            Map<String, Ref<?>> ofType = BY_TYPE.get(parts[0]);
            if (ofType == null) { // not under a map lock: indexing walks all of JEI's ingredients of the type
                ofType = index(rt, parts[0]);
                if (!ofType.isEmpty()) BY_TYPE.put(parts[0], ofType); // an empty one (JEI not ready) is asked for again
            }
            final Ref<?> ref = ofType.get(id);
            if (ref != null) REFS.putIfAbsent(id, ref);
            return ref;
        } catch (RuntimeException | LinkageError e) {
            warnOnce("lookup", e);
            return null;
        }
    }

    /** Every ingredient JEI has of one type, by ingredient id: the way back from a saved id (JEI 30 has no lookup by uid). */
    private static Map<String, Ref<?>> index(IJeiRuntime rt, String typeUid) {
        final Map<String, Ref<?>> out = new HashMap<>();
        final IIngredientManager manager = rt.getIngredientManager();
        final var type = manager.getIngredientTypeForUid(typeUid);
        if (type.isPresent()) indexType(manager, type.get(), out);
        return out;
    }

    private static <V> void indexType(IIngredientManager manager, IIngredientType<V> type, Map<String, Ref<?>> out) {
        final IIngredientHelper<V> helper = manager.getIngredientHelper(type);
        for (V value : manager.getAllIngredients(type)) {
            final String id = idFor(helper, type, value);
            if (id != null) out.putIfAbsent(id, new Ref<>(type, value, helper.getDisplayName(value)));
        }
    }

    /** JEI's own typed ingredient for a carrier, or null. */
    static ITypedIngredient<?> typedOf(IJeiRuntime rt, ItemStack stack) {
        return typedOf(rt.getIngredientManager(), stack);
    }

    static ITypedIngredient<?> typedOf(IIngredientManager manager, ItemStack stack) {
        final String id = IngredientCarrier.ingredientIdOf(stack);
        final Ref<?> ref = id == null ? null : resolve(id);
        return ref == null ? null : typedOf(manager, ref);
    }

    @SuppressWarnings("deprecation")
    private static <V> ITypedIngredient<V> typedOf(IIngredientManager manager, Ref<V> ref) {
        return manager.createTypedIngredient(ref.type(), ref.value()).orElse(null);
    }

    /**
     * The name a carrier shows: the first line of JEI's tooltip for it, which is what a player sees in JEI. The helper's
     * display name is only the fallback: Productive Bees' gives "translation{key='entity.productivebees.diamond_bee'...}"
     * for its bees. The tooltip is asked for on the game thread only (another mod's tooltip code); a carrier made on a
     * recipe-reading thread takes the helper's name, and its tooltip still comes from JEI.
     */
    private static String nameOf(String id) {
        final Ref<?> ref = resolve(id);
        if (ref == null) return null;
        final String known = NAMES.get(id);
        if (known != null) return known;
        String name = ref.name();
        // Fast path: when JEI's helper already returns a clean display name, skip invoking full renderer tooltips
        // synchronously on the client thread (which took 40+ seconds on packs with thousands of non-item ingredients).
        if (!isOddName(name)) {
            NAMES.put(id, name);
            return name;
        }
        final IJeiRuntime rt = runtime;
        if (rt == null || !net.minecraft.client.Minecraft.getInstance().isSameThread()) return name;
        try {
            final List<Component> lines = tooltipOf(rt.getIngredientManager(), ref, 1);
            if (!lines.isEmpty() && !lines.get(0).getString().isBlank()) name = lines.get(0).getString();
        } catch (RuntimeException | LinkageError e) {
            warnOnce("tooltip", e);
        }
        NAMES.put(id, name);
        return name;
    }

    // ------------------------------------------------------------ drawing and tooltips

    private static boolean draw(net.minecraft.client.gui.GuiGraphics g, String id, int x, int y) {
        final IJeiRuntime rt = runtime;
        if (rt == null) return false;
        IDrawable drawable = DRAWABLES.get(id);
        if (drawable == null) {
            final Ref<?> ref = resolve(id);
            if (ref == null) return false;
            drawable = drawable(rt, ref);
            if (drawable == null) return false;
            DRAWABLES.put(id, drawable);
        }
        // an item's box is 16 x 16: a differently sized picture stays in the middle of it
        drawable.draw(g, x + (16 - drawable.getWidth()) / 2, y + (16 - drawable.getHeight()) / 2);
        return true;
    }

    private static <V> IDrawable drawable(IJeiRuntime rt, Ref<V> ref) {
        return rt.getJeiHelpers().getGuiHelper().createDrawableIngredient(ref.type(), ref.value());
    }

    private static List<Component> tooltip(String id, long millibuckets) {
        final IJeiRuntime rt = runtime;
        final Ref<?> ref = rt == null ? null : resolve(id);
        return ref == null ? null : tooltipOf(rt.getIngredientManager(), ref, millibuckets);
    }

    private static <V> List<Component> tooltipOf(IIngredientManager manager, Ref<V> ref, long millibuckets) {
        final V copy = manager.getIngredientHelper(ref.type()).copyWithAmount(ref.value(), millibuckets);
        final TooltipFlag flag = codechicken.nei.client.Tooltips.flag(codechicken.nei.client.Tooltips.advanced());
        return new ArrayList<>(manager.getIngredientRenderer(ref.type()).getTooltip(copy, flag));
    }

    private static void warnOnce(String what, Throwable e) {
        if (warned) return;
        warned = true;
        NotEnoughItems.LOGGER.warn("NEI could not handle a JEI {} of another ingredient type: {}", what, e.toString());
    }
}
