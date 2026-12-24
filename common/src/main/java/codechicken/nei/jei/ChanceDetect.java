package codechicken.nei.jei;

import java.util.List;
import java.util.Map;
import java.util.Set;

import codechicken.nei.NotEnoughItems;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * Which recipe outputs drop only sometimes. A slot is chanced when one of its tooltip lines is a chance line (the
 * addon's rule: Create, Farmer's Delight, GregTech's boosted lines, Thermal, or any "chance" key whose first number is
 * below 100). The chance itself is the first number of a listed key, as a percentage; any other chance line says "chanced"
 * without a number. GregTech's and Create's recipes are read exactly by {@link codechicken.nei.recipe.Facts} before this
 * runs (GregTech draws its chance with its own widgets, so its tooltips often show nothing).
 */
final class ChanceDetect {

    private static final Set<String> CHANCE_KEYS = Set.of("create.recipe.processing.chance", "jei.farmersdelight.chance",
            "gtceu.gui.content.chance_no_boost", "gtceu.gui.content.chance_no_boost_logic", "gtceu.gui.content.chance_base",
            "gtceu.gui.content.chance_base_logic", "info.cofh.chance", "info.cofh.chance_additional");
    /** Keys with "chance" in them that are not a drop chance: a miner's weight. */
    private static final Set<String> NOT_DROP = Set.of("occultism.jei.miner.chance");

    private ChanceDetect() {}

    /**
     * The chance the slot's tooltip says: 1 for none, a number below 1 for a chance line with a percentage, NaN for a chance
     * line without one. Chance lines come from the tooltip callbacks the recipe category put on
     * the slot, so only those run, on an empty tooltip ({@link #callbackLines}). The item's own tooltip, with every mod's
     * tooltip event and JEI's tag lookup, was half of NEI's recipe reading time in All the Mods 9 Expert. When the
     * callbacks can't be used that way, the whole tooltip is read as before. A problem reading it counts the slot as certain.
     */
    @SuppressWarnings("deprecation")
    static float tooltipRate(IRecipeSlotView slot) {
        if (!(slot instanceof IRecipeSlotDrawable drawable)) return 1f;
        final List<Component> extra = callbackLines(slot);
        if (extra != null) return rateIn(extra);
        try {
            return rateIn(codechicken.nei.client.Tooltips.offThread(drawable::getTooltip));
        } catch (RuntimeException | LinkageError e) {
            NotEnoughItems.LOGGER.debug("Could not read the tooltip of a recipe slot; its output counts as certain", e);
        }
        return 1f;
    }

    /**
     * The lines these tooltip callbacks add to an empty tooltip, or null when one of them fails or isn't a callback type
     * this JEI has. For the light read ({@link LightRead}), whose slots keep the callbacks they were given.
     */
    static List<Component> linesOf(List<?> callbacks, IRecipeSlotView view) {
        try {
            final List<Component> lines = new java.util.ArrayList<>();
            final mezz.jei.api.gui.builder.ITooltipBuilder builder = tooltipBuilder(lines);
            for (Object callback : callbacks) {
                if (callback instanceof mezz.jei.api.gui.ingredient.IRecipeSlotRichTooltipCallback rich) {
                    rich.onRichTooltip(view, builder);
                } else if (callback instanceof mezz.jei.api.gui.ingredient.IRecipeSlotTooltipCallback legacy) {
                    legacy.onRichTooltip(view, builder);
                } else {
                    return null;
                }
            }
            return lines;
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** The chance these tooltip lines say: 1 for no chance line, else as {@link #tooltipRate}. */
    static float rateIn(List<Component> lines) {
        for (Component line : lines) {
            final float rate = lineRate(line);
            if (rate < 1f || Float.isNaN(rate)) return rate;
        }
        return 1f;
    }

    /** JEI's recipe slot fields: its tooltip callbacks, and its own renderers (null when the slot class has none). */
    private record SlotFields(java.lang.reflect.Field callbacks, java.lang.reflect.Field renderers) {}

    private static final Map<Class<?>, java.util.Optional<SlotFields>> SLOT_FIELDS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Class<?>, java.util.Optional<java.lang.reflect.Field>> OVERRIDES_MAP_FIELD = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Class<?>, java.util.Optional<java.lang.reflect.Field>> DELEGATE_FIELD = new java.util.concurrent.ConcurrentHashMap<>();
    private static final String JEI_FLUID_TANK_RENDERER = "mezz.jei.library.render.FluidTankRenderer";
    private static final String JEI_DECORATING_RENDERER = "mezz.jei.common.ingredients.DecoratingIngredientRenderer";

    /**
     * The lines the slot's tooltip callbacks add to an empty tooltip, or null to read the whole tooltip instead: when the
     * slot isn't JEI's own kind (its callback list is found by type, so JEI versions that rename it still work), when
     * the category gave the slot its own custom renderer (JEI's built-in FluidTankRenderer never adds drop-chance lines,
     * so standard fluid slots stay on the fast callback path instead of serializing on Tooltips.offThread), or when a
     * callback fails without the item's lines in front of it.
     */
    private static List<Component> callbackLines(IRecipeSlotView slot) {
        final SlotFields fields = SLOT_FIELDS.computeIfAbsent(slot.getClass(), ChanceDetect::slotFields).orElse(null);
        if (fields == null) return null;
        try {
            if (fields.renderers() != null) {
                final Object ro = fields.renderers().get(slot);
                if (ro != null && !onlyBuiltInFluidRenderers(ro)) return null;
            }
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

    /** True if RendererOverrides holds only JEI's exact built-in FluidTankRenderer (which never emits drop-chance lines). */
    private static boolean onlyBuiltInFluidRenderers(Object rendererOverrides) {
        final java.lang.reflect.Field mapField = OVERRIDES_MAP_FIELD
                .computeIfAbsent(rendererOverrides.getClass(), ChanceDetect::findMapField).orElse(null);
        if (mapField == null) return false;
        try {
            final Map<?, ?> overrides = (Map<?, ?>) mapField.get(rendererOverrides);
            if (overrides == null) return false;
            for (Object renderer : overrides.values()) {
                if (renderer == null) continue;
                Object actual = renderer;
                if (JEI_DECORATING_RENDERER.equals(actual.getClass().getName())) {
                    final java.lang.reflect.Field del = DELEGATE_FIELD
                            .computeIfAbsent(actual.getClass(), ChanceDetect::findDelegateField).orElse(null);
                    if (del == null) return false;
                    actual = del.get(actual);
                    if (actual == null) return false;
                }
                if (!JEI_FLUID_TANK_RENDERER.equals(actual.getClass().getName())) return false;
            }
            return true;
        } catch (RuntimeException | IllegalAccessException e) {
            return false;
        }
    }

    private static java.util.Optional<java.lang.reflect.Field> findMapField(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && Map.class.isAssignableFrom(field.getType())) {
                    try {
                        field.setAccessible(true);
                        return java.util.Optional.of(field);
                    } catch (RuntimeException e) {
                        return java.util.Optional.empty();
                    }
                }
            }
        }
        return java.util.Optional.empty();
    }

    private static java.util.Optional<java.lang.reflect.Field> findDelegateField(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())
                        && mezz.jei.api.ingredients.IIngredientRenderer.class.isAssignableFrom(field.getType())) {
                    try {
                        field.setAccessible(true);
                        return java.util.Optional.of(field);
                    } catch (RuntimeException e) {
                        return java.util.Optional.empty();
                    }
                }
            }
        }
        return java.util.Optional.empty();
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

    private static final java.lang.reflect.Constructor<?> TOOLTIP_BUILDER_CTOR = initTooltipBuilderCtor();

    private static java.lang.reflect.Constructor<?> initTooltipBuilderCtor() {
        try {
            final Object sample = java.lang.reflect.Proxy.newProxyInstance(
                    mezz.jei.api.gui.builder.ITooltipBuilder.class.getClassLoader(),
                    new Class<?>[] { mezz.jei.api.gui.builder.ITooltipBuilder.class },
                    (p, m, a) -> null);
            return sample.getClass().getConstructor(java.lang.reflect.InvocationHandler.class);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /**
     * A tooltip builder that keeps the text lines added to it. A proxy, so that it fits the builder of every JEI version;
     * the old-style callbacks JEI wraps read the lines back through toLegacyToComponents and swap them with removeAll.
     */
    private static mezz.jei.api.gui.builder.ITooltipBuilder tooltipBuilder(List<Component> lines) {
        final java.lang.reflect.InvocationHandler handler = (proxy, method, args) -> {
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
        };
        if (TOOLTIP_BUILDER_CTOR != null) {
            try {
                return (mezz.jei.api.gui.builder.ITooltipBuilder) TOOLTIP_BUILDER_CTOR.newInstance(handler);
            } catch (ReflectiveOperationException e) {
                // fall back to Proxy.newProxyInstance
            }
        }
        return (mezz.jei.api.gui.builder.ITooltipBuilder) java.lang.reflect.Proxy.newProxyInstance(
                mezz.jei.api.gui.builder.ITooltipBuilder.class.getClassLoader(),
                new Class<?>[] { mezz.jei.api.gui.builder.ITooltipBuilder.class }, handler);
    }

    /** The chance a line says (see {@link #tooltipRate}); 1 when the line, with its siblings, has no chance in it. */
    private static float lineRate(Component line) {
        if (line == null) return 1f;
        if (line.getContents() instanceof TranslatableContents text) {
            final float rate = chanceRate(text);
            if (rate < 1f || Float.isNaN(rate)) return rate;
        }
        for (Component sibling : line.getSiblings()) {
            final float rate = lineRate(sibling);
            if (rate < 1f || Float.isNaN(rate)) return rate;
        }
        return 1f;
    }

    /**
     * The chance of a chance line: 1 when it is none, the first number as a fraction for a listed key, NaN when a chance
     * line has no usable number (or a key not listed, whose number's unit is not known).
     */
    static float chanceRate(TranslatableContents text) {
        final String key = text.getKey();
        final boolean listed = CHANCE_KEYS.contains(key) || key.startsWith("gtceu.gui.content.chance_boosted");
        if (!listed && (!key.contains("chance") || key.endsWith("_nc") || NOT_DROP.contains(key))) return 1f;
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
        if (listed ? number != null && number >= 100 : number == null || number >= 100) return 1f;
        if (!listed || number == null || number <= 0) return Float.NaN;
        return (float) (number / 100);
    }
}
