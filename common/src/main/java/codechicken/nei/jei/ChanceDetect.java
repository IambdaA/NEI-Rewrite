package codechicken.nei.jei;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.item.FluidDisplay;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;

/**
 * Which recipe outputs drop only sometimes. A slot is chanced when one of its tooltip lines is a chance line (the
 * addon's rule: Create, Farmer's Delight, GregTech's boosted lines, Thermal, or any "chance" key whose first number is
 * below 100), and a GregTech recipe is read exactly through {@code Content.isChanced()} by reflection (GregTech draws its
 * chance with its own widgets, so its tooltips often show nothing).
 */
final class ChanceDetect {

    private static final Set<String> CHANCE_KEYS = Set.of("create.recipe.processing.chance", "jei.farmersdelight.chance",
            "gtceu.gui.content.chance_no_boost", "gtceu.gui.content.chance_no_boost_logic", "gtceu.gui.content.chance_base",
            "gtceu.gui.content.chance_base_logic", "info.cofh.chance", "info.cofh.chance_additional");
    /** Keys with "chance" in them that are not a drop chance: a miner's weight. */
    private static final Set<String> NOT_DROP = Set.of("occultism.jei.miner.chance");

    private static final String GT_RECIPE = "com.gregtechceu.gtceu.api.recipe.GTRecipe";
    private static final String GT_WRAPPER = "com.gregtechceu.gtceu.integration.jei.recipe.GTRecipeWrapper";
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    private ChanceDetect() {}

    /** One GregTech output stack: the NEI id of its item or fluid, its amount, and whether it drops only sometimes. */
    record Entry(String id, long amount, boolean chanced) {}

    /**
     * Whether the slot's tooltip has a chance line. Chance lines come from the tooltip callbacks the recipe category put on
     * the slot, so only those run, on an empty tooltip ({@link #callbackLines}). The item's own tooltip, with every mod's
     * tooltip event and JEI's tag lookup, was half of NEI's recipe reading time in All the Mods 9 Expert. When the
     * callbacks can't be used that way, the whole tooltip is read as before. A problem reading it counts the slot as certain.
     */
    @SuppressWarnings("deprecation")
    static boolean tooltipChanced(IRecipeSlotView slot) {
        if (!(slot instanceof IRecipeSlotDrawable drawable)) return false;
        final List<Component> extra = callbackLines(slot);
        if (extra != null) {
            for (Component line : extra) if (chanceLine(line)) return true;
            return false;
        }
        try {
            for (Component line : codechicken.nei.client.Tooltips.offThread(drawable::getTooltip)) if (chanceLine(line)) return true;
        } catch (RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.debug("Could not read the tooltip of a recipe slot; its output counts as certain", e);
        }
        return false;
    }

    /** JEI's recipe slot fields: its tooltip callbacks, and its own renderers (null when the slot class has none). */
    private record SlotFields(java.lang.reflect.Field callbacks, java.lang.reflect.Field renderers) {}

    private static final Map<Class<?>, java.util.Optional<SlotFields>> SLOT_FIELDS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The lines the slot's tooltip callbacks add to an empty tooltip, or null to read the whole tooltip instead: when the
     * slot isn't JEI's own kind (its callback list is found by type, so JEI versions that rename it still work), when
     * the category gave the slot its own renderer (that renderer's tooltip could carry the chance), or when a callback
     * fails without the item's lines in front of it.
     */
    private static List<Component> callbackLines(IRecipeSlotView slot) {
        final SlotFields fields = SLOT_FIELDS.computeIfAbsent(slot.getClass(), ChanceDetect::slotFields).orElse(null);
        if (fields == null) return null;
        try {
            if (fields.renderers() != null && fields.renderers().get(slot) != null) return null;
            final List<?> callbacks = (List<?>) fields.callbacks().get(slot);
            if (callbacks == null) return null;
            final List<Component> lines = new java.util.ArrayList<>();
            if (callbacks.isEmpty()) return lines;
            final mezz.jei.api.gui.builder.ITooltipBuilder builder = tooltipBuilder(lines);
            for (Object callback : callbacks) {
                ((mezz.jei.api.gui.ingredient.IRecipeSlotRichTooltipCallback) callback).onRichTooltip(slot, builder);
            }
            return lines;
        } catch (RuntimeException | LinkageError | IllegalAccessException e) {
            return null;
        }
    }

    private static java.util.Optional<SlotFields> slotFields(Class<?> type) {
        java.lang.reflect.Field callbacks = null;
        java.lang.reflect.Field renderers = null;
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                if (callbacks == null && List.class.isAssignableFrom(field.getType())
                        && field.getGenericType() instanceof java.lang.reflect.ParameterizedType list
                        && list.getActualTypeArguments()[0] == mezz.jei.api.gui.ingredient.IRecipeSlotRichTooltipCallback.class) {
                    callbacks = field;
                } else if (renderers == null && field.getType().getSimpleName().equals("RendererOverrides")) {
                    renderers = field;
                }
            }
        }
        if (callbacks == null) return java.util.Optional.empty();
        try {
            callbacks.setAccessible(true);
            if (renderers != null) renderers.setAccessible(true);
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new SlotFields(callbacks, renderers));
    }

    /**
     * A tooltip builder that keeps the text lines added to it. A proxy, so that it fits the builder of every JEI version;
     * the old-style callbacks JEI wraps read the lines back through toLegacyToComponents and swap them with removeAll.
     */
    private static mezz.jei.api.gui.builder.ITooltipBuilder tooltipBuilder(List<Component> lines) {
        return (mezz.jei.api.gui.builder.ITooltipBuilder) java.lang.reflect.Proxy.newProxyInstance(
                mezz.jei.api.gui.builder.ITooltipBuilder.class.getClassLoader(),
                new Class<?>[] { mezz.jei.api.gui.builder.ITooltipBuilder.class }, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "add" -> {
                            if (args[0] instanceof Component line) lines.add(line);
                            return null;
                        }
                        case "addAll" -> {
                            for (Object o : (java.util.Collection<?>) args[0]) if (o instanceof Component line) lines.add(line);
                            return null;
                        }
                        case "toLegacyToComponents" -> {
                            return new java.util.ArrayList<>(lines);
                        }
                        case "removeAll" -> {
                            lines.removeAll((java.util.Collection<?>) args[0]);
                            return null;
                        }
                        case "clear" -> {
                            lines.clear();
                            return null;
                        }
                        case "getLines" -> {
                            return new java.util.ArrayList<>();
                        }
                        case "equals" -> {
                            return proxy == args[0];
                        }
                        case "hashCode" -> {
                            return System.identityHashCode(proxy);
                        }
                        case "toString" -> {
                            return "NEI chance check tooltip";
                        }
                        default -> {
                            final Class<?> type = method.getReturnType();
                            if (type == boolean.class) return false;
                            if (type.isPrimitive() && type != void.class) return java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(type, 1), 0);
                            return null;
                        }
                    }
                });
    }

    private static boolean chanceLine(Component line) {
        if (line == null) return false;
        if (line.getContents() instanceof TranslatableContents text && chanceKey(text)) return true;
        for (Component sibling : line.getSiblings()) if (chanceLine(sibling)) return true;
        return false;
    }

    static boolean chanceKey(TranslatableContents text) {
        final String key = text.getKey();
        final boolean listed = CHANCE_KEYS.contains(key) || key.startsWith("gtceu.gui.content.chance_boosted");
        if (!listed && (!key.contains("chance") || key.endsWith("_nc") || NOT_DROP.contains(key))) return false;
        Double number = null;
        for (Object arg : text.getArgs()) {
            if (arg instanceof Number n) number = n.doubleValue();
            else if (arg instanceof String s) {
                try {
                    number = Double.parseDouble(s.replace("%", "").replace(",", "").trim());
                } catch (NumberFormatException e) {
                    // not a number: look at the next argument
                }
            } else if (arg instanceof Component c) {
                try {
                    number = Double.parseDouble(c.getString().replace("%", "").replace(",", "").trim());
                } catch (NumberFormatException e) {
                    // not a number
                }
            }
            if (number != null) break;
        }
        // a listed key means a drop below 100% unless its number says 100; any other key needs a number below 100
        return listed ? number == null || number < 100 : number != null && number < 100;
    }

    /**
     * The flag of one output with this id and amount, from GregTech's own outputs: all with that id the same flag gives it;
     * mixed, the one output with this amount gives it, else chanced (over-crafting is the safe side). Null when GregTech
     * lists no output of that id.
     */
    static Boolean resolve(List<Entry> gt, String id, long amount) {
        boolean any = false;
        boolean anyChanced = false;
        boolean anyCertain = false;
        Boolean byAmount = null;
        int sameAmount = 0;
        for (Entry e : gt) {
            if (!e.id().equals(id)) continue;
            any = true;
            if (e.chanced()) anyChanced = true;
            else anyCertain = true;
            if (e.amount() == amount) {
                byAmount = e.chanced();
                sameAmount++;
            }
        }
        if (!any) return null;
        if (!(anyChanced && anyCertain)) return anyChanced;
        return sameAmount == 1 ? byAmount : Boolean.TRUE;
    }

    /** GregTech's outputs of the recipe object behind a JEI layout; empty for any other recipe or when reading fails. */
    static List<Entry> gregTech(Object recipe) {
        if (recipe == null) return List.of();
        try {
            Object gt = recipe;
            final String name = recipe.getClass().getName();
            if (name.equals(GT_WRAPPER)) gt = recipe.getClass().getField("recipe").get(recipe);
            else if (!name.equals(GT_RECIPE)) return List.of();
            final List<Entry> result = new java.util.ArrayList<>();
            final Map<?, ?> outputs = (Map<?, ?>) gt.getClass().getField("outputs").get(gt);
            for (Map.Entry<?, ?> entry : outputs.entrySet()) {
                final String cap = entry.getKey().getClass().getSimpleName();
                if (!cap.equals("ItemRecipeCapability") && !cap.equals("FluidRecipeCapability")) continue;
                for (Object content : (Iterable<?>) entry.getValue()) {
                    final boolean chanced = (Boolean) content.getClass().getMethod("isChanced").invoke(content);
                    final Object value = content.getClass().getField("content").get(content);
                    if (value == null) continue;
                    if ((value instanceof Ingredient ingredient ? itemsOf(ingredient) : call(value, "getItems")) instanceof ItemStack[] stacks) {
                        for (ItemStack stack : stacks) {
                            if (!stack.isEmpty()) result.add(new Entry(FluidDisplay.idOf(stack), stack.getCount(), chanced));
                        }
                    } else if (call(value, "getStacks") instanceof Object[] fluidStacks) {
                        for (Object fluidStack : fluidStacks) {
                            final Fluid fluid = (Fluid) call(fluidStack, "getFluid");
                            final Object count = call(fluidStack, "getAmount");
                            final long amount = count instanceof Number n ? n.longValue() : 0;
                            if (fluid == null || amount <= 0) continue;
                            final ItemStack carrier = FluidDisplay.stackOf(fluid, amount);
                            if (!carrier.isEmpty()) result.add(new Entry(FluidDisplay.idOf(carrier), amount, chanced));
                        }
                    }
                }
            }
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            if (WARNED.compareAndSet(false, true)) {
                NotEnoughItems.LOGGER.warn("Could not read GregTech's chanced outputs; their slots use the tooltip lines", e);
            }
            return List.of();
        }
    }

    /** A vanilla ingredient's stacks (this version has no getItems: its items are holders). */
    private static ItemStack[] itemsOf(Ingredient ingredient) {
        return ingredient.items().map(ItemStack::new).toArray(ItemStack[]::new);
    }

    /** The result of the public no-argument method, or null when the object has no such method. */
    private static Object call(Object target, String name) throws ReflectiveOperationException {
        final Method m;
        try {
            m = target.getClass().getMethod(name);
        } catch (NoSuchMethodException e) {
            return null;
        }
        return m.invoke(target);
    }
}
