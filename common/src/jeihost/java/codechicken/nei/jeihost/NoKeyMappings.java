package codechicken.nei.jeihost;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;

import com.mojang.blaze3d.platform.InputConstants;

import mezz.jei.api.runtime.IJeiKeyMapping;
import mezz.jei.common.input.IInternalKeyMappings;
import mezz.jei.common.input.keys.IJeiKeyMappingInternal;
import mezz.jei.common.input.keys.IJeiKeyMappingWithExtraModifiers;
import net.minecraft.network.chat.Component;

/**
 * JEI's key mappings when NEI runs JEI's library itself: NEI has its own keys, so every JEI key is unbound and never
 * matches. The recipe and uses keys are objects of their own, because NEI's recipe window answers for those two with
 * NEI's keys ({@code JeiInput}). Nothing is registered with Minecraft, so no JEI keys show in the Controls screen.
 */
public final class NoKeyMappings {

    private NoKeyMappings() {}

    public static IInternalKeyMappings create() {
        final ClassLoader loader = NoKeyMappings.class.getClassLoader();
        final Object unbound = key(loader);
        final Object recipe = key(loader);
        final Object uses = key(loader);
        return (IInternalKeyMappings) Proxy.newProxyInstance(loader, new Class<?>[] { IInternalKeyMappings.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getShowRecipe" -> recipe;
                    case "getShowUses" -> uses;
                    default -> answer(proxy, method, args, unbound);
                });
    }

    /** An unbound key; a method that returns a key gives the same one back. */
    private static Object key(ClassLoader loader) {
        return Proxy.newProxyInstance(loader,
                new Class<?>[] { IJeiKeyMapping.class, IJeiKeyMappingWithExtraModifiers.class, IJeiKeyMappingInternal.class },
                (proxy, method, args) -> answer(proxy, method, args, proxy));
    }

    /** The answer of an unbound key (or of the set of keys) to any method: no, nothing, the unbound key itself. */
    private static Object answer(Object proxy, Method method, Object[] args, Object unbound) {
        final Class<?> type = method.getReturnType();
        switch (method.getName()) {
            case "equals": return proxy == args[0];
            case "hashCode": return System.identityHashCode(proxy);
            case "toString": return "NEI: unbound JEI key";
            default: break;
        }
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == List.class) return List.of();
        if (type == Optional.class) return Optional.empty();
        if (type == Component.class) return Component.empty();
        if (type == InputConstants.Key.class) return InputConstants.UNKNOWN;
        if (type.isInstance(unbound)) return unbound;
        return null; // KeyMapping and void
    }
}
