package codechicken.nei.jei;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import codechicken.nei.NotEnoughItems;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

/**
 * Makes Create's spout recipes on several threads. Create tries every fluid on every item that holds fluids, one after
 * another: 35 of the 45 seconds in which a pack with 200,000 items and 1,800 fluids registered its recipes. Each item is
 * tried on its own, so here Create's own method runs once for every few items, with an ingredient manager that lists
 * only those, and the recipes go on in the order of the items. They are the ones Create makes, in the same order.
 * <p>
 * Should a mod's fluid container fail next to another thread, Create makes all of them again on one thread, as it does
 * without NEI. {@code -Dnei.vanillaRecipeThreads=1} turns this off, {@code -Dnei.vanillaRecipeCheck=true} compares.
 */
public final class SpoutRecipes {

    private static final String METHOD = "consumeRecipes";
    private static final int STEP = 16;
    /** With fewer items the threads cost more than they save. */
    private static final int FEW_ITEMS = 2000;
    /** Set on a thread while Create's method runs for a part of the items. */
    private static final ThreadLocal<Boolean> PART = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private SpoutRecipes() {}

    private static int threads() {
        final Integer set = Integer.getInteger("nei.vanillaRecipeThreads");
        if (set != null && set > 0) return set;
        return Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
    }

    /** True when {@code out} got every recipe; false when Create has to make them itself. {@code create}: a lookup in its category class. */
    public static boolean make(MethodHandles.Lookup create, Consumer<Object> out, IIngredientManager manager) {
        // On the client thread (a JEI that loads there) nothing is split: a mod's code on another thread may wait for it
        if (PART.get() || threads() <= 1 || Minecraft.getInstance().isSameThread()) return false;
        final List<ItemStack> items = new ArrayList<>(manager.getAllIngredients(VanillaTypes.ITEM_STACK));
        if (items.size() < FEW_ITEMS) return false;
        final MethodHandle method;
        try {
            method = create.findStatic(create.lookupClass(), METHOD, MethodType.methodType(void.class, Consumer.class, IIngredientManager.class));
        } catch (ReflectiveOperationException e) {
            return false;
        }
        final long start = System.nanoTime();
        final List<List<Object>> made = PartsInOrder.run("NEI JEI spout recipes", items.size(), STEP, threads(),
                (from, to) -> part(method, manager, items.subList(from, to)));
        if (made == null) {
            NotEnoughItems.LOGGER.warn("NEI could not make Create's spout recipes on several threads, so Create makes them on one");
            return false;
        }
        int count = 0;
        for (List<Object> part : made) count += part.size();
        NotEnoughItems.LOGGER.info("NEI made Create's {} spout recipes in {} ms on {} threads", count,
                (System.nanoTime() - start) / 1_000_000, threads());
        if (Boolean.getBoolean("nei.vanillaRecipeCheck")) check(method, manager, made);
        for (List<Object> part : made) part.forEach(out);
        return true;
    }

    private static List<Object> part(MethodHandle method, IIngredientManager manager, List<ItemStack> items) throws Throwable {
        final List<Object> out = new ArrayList<>();
        final Listing listing = new Listing(manager, items);
        final IIngredientManager some = (IIngredientManager) Proxy.newProxyInstance(IIngredientManager.class.getClassLoader(),
                new Class<?>[] { IIngredientManager.class }, listing);
        final Consumer<Object> add = out::add;
        PART.set(Boolean.TRUE);
        try {
            method.invoke(add, some);
        } finally {
            PART.remove();
        }
        // a Create that gets its items some other way would make all recipes in every part
        if (!listing.asked) throw new IllegalStateException("Create did not ask for the items");
        return out;
    }

    /** JEI's ingredient manager with a part of the items. */
    private static final class Listing implements java.lang.reflect.InvocationHandler {

        private final IIngredientManager manager;
        private final List<ItemStack> items;
        boolean asked;

        Listing(IIngredientManager manager, List<ItemStack> items) {
            this.manager = manager;
            this.items = items;
        }

        @Override
        public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) throws Throwable {
            final int given = args == null ? 0 : args.length;
            if (given == 1 && args[0] == VanillaTypes.ITEM_STACK && method.getName().equals("getAllIngredients")
                    || given == 0 && method.getName().equals("getAllItemStacks")) {
                asked = true;
                return items;
            }
            try {
                return method.invoke(manager, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }

    /** Lets Create make the recipes on this thread as well and logs whether both are the same, in the same order. */
    private static void check(MethodHandle method, IIngredientManager manager, List<List<Object>> made) {
        final List<Object> threaded = new ArrayList<>();
        for (List<Object> part : made) threaded.addAll(part);
        final List<Object> alone = new ArrayList<>();
        final Consumer<Object> add = alone::add;
        PART.set(Boolean.TRUE);
        final long start = System.nanoTime();
        try {
            method.invoke(add, manager);
        } catch (Throwable e) {
            NotEnoughItems.LOGGER.error("NEI spout recipe check: Create threw on one thread", e);
            return;
        } finally {
            PART.remove();
        }
        int different = 0;
        for (int i = 0; i < Math.min(threaded.size(), alone.size()); i++) {
            if (!same(threaded.get(i), alone.get(i)) && different++ < 5) {
                NotEnoughItems.LOGGER.warn("NEI spout recipe check: recipe {} is {} on several threads and {} on one", i, threaded.get(i), alone.get(i));
            }
        }
        NotEnoughItems.LOGGER.info("NEI spout recipe check: {} recipes on several threads, {} on one ({} ms), {} different", threaded.size(),
                alone.size(), (System.nanoTime() - start) / 1_000_000, different);
    }

    /** The fluid a Create recipe takes with its amount: as text for Create's own ingredient, else NeoForge's, which has an equals. */
    private static Object fluid(Object recipe) {
        try {
            final Object first = ((List<?>) recipe.getClass().getMethod("getFluidIngredients").invoke(recipe)).get(0);
            try {
                return first.getClass().getMethod("getRequiredAmount").invoke(first) + " of " + ((List<?>) first.getClass()
                        .getMethod("getMatchingFluidStacks").invoke(first)).stream().map(SpoutRecipes::nbt).toList();
            } catch (NoSuchMethodException e) {
                return first;
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String nbt(Object stack) {
        try {
            final var tag = new net.minecraft.nbt.CompoundTag();
            stack.getClass().getMethod("writeToNBT", tag.getClass()).invoke(stack, tag);
            return tag.toString();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The same id, fluid, input and result; false for anything that is no recipe with those. */
    private static boolean same(Object a, Object b) {
        final var access = Minecraft.getInstance().level.registryAccess();
        return a instanceof net.minecraft.world.item.crafting.Recipe<?> x && b instanceof net.minecraft.world.item.crafting.Recipe<?> y
                && x.getId().equals(y.getId()) && fluid(x).equals(fluid(y)) && ItemStack.matches(x.getResultItem(access), y.getResultItem(access))
                && ItemStack.matches(x.getIngredients().get(0).getItems()[0], y.getIngredients().get(0).getItems()[0]);
    }
}
