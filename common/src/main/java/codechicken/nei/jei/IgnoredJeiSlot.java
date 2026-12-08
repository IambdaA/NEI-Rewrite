package codechicken.nei.jei;

import mezz.jei.api.gui.builder.IRecipeSlotBuilder;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Optional;

/**
 * A recipe slot builder that keeps nothing. {@code IngredientSupplierBuilderMixin} hands it out for render-only slots
 * while an older JEI indexes recipes. It is a proxy instead of a class so that it fits every JEI version: a method returns
 * the builder itself when its return type allows, otherwise an empty Optional, false, 0 or null.
 */
public final class IgnoredJeiSlot {
    public static final IRecipeSlotBuilder INSTANCE = (IRecipeSlotBuilder) Proxy.newProxyInstance(
            IRecipeSlotBuilder.class.getClassLoader(), new Class<?>[]{IRecipeSlotBuilder.class}, IgnoredJeiSlot::invoke);

    private IgnoredJeiSlot() {
    }

    private static Object invoke(Object proxy, Method method, Object[] args) {
        if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                default -> "NEI's ignored JEI slot";
            };
        }
        Class<?> type = method.getReturnType();
        if (type.isInstance(proxy)) {
            return proxy;
        }
        if (type == Optional.class) {
            return Optional.empty();
        }
        if (type.isPrimitive() && type != void.class) {
            return Array.get(Array.newInstance(type, 1), 0);
        }
        return null;
    }
}
