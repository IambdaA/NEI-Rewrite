package codechicken.nei;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Calls into mods NEI is not built against (storage terminals, GregTech machines). Every failure is a null or a false. */
public final class Reflect {

    private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();
    /** Fields by class and name; empty for a class that has none, so the class walk and its exceptions happen once. */
    private static final Map<String, Optional<Field>> FIELDS = new ConcurrentHashMap<>();

    private Reflect() {}

    /** Whether the object's class, or one it extends, has this name. */
    public static boolean is(Object o, String className) {
        for (Class<?> c = o == null ? null : o.getClass(); c != null; c = c.getSuperclass()) {
            if (c.getName().equals(className)) return true;
        }
        return false;
    }

    private static Method method(Class<?> owner, String name, int args) {
        final String key = owner.getName() + '#' + name + '#' + args;
        Method found = METHODS.get(key);
        if (found != null) return found;
        for (Method m : owner.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args && !m.isBridge()) {
                m.trySetAccessible(); // a public method of a class that is not public itself
                METHODS.put(key, m);
                return m;
            }
        }
        return null;
    }

    public static Object call(Object target, String name, Object... args) {
        final Method m = method(target.getClass(), name, args.length);
        if (m == null) return null;
        try {
            return m.invoke(target, args);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** As {@link #call}, for a method that returns nothing: true when it ran. */
    public static boolean run(Object target, String name, Object... args) {
        final Method m = method(target.getClass(), name, args.length);
        if (m == null) return false;
        try {
            m.invoke(target, args);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** A field's value, whatever its access, looked for in the class and the ones it extends. */
    public static Object field(Object target, String name) {
        final Optional<Field> field = FIELDS.computeIfAbsent(target.getClass().getName() + '#' + name,
                key -> find(target.getClass(), name));
        try {
            return field.isPresent() ? field.get().get(target) : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Optional<Field> find(Class<?> owner, String name) {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            try {
                final Field f = c.getDeclaredField(name);
                return f.trySetAccessible() ? Optional.of(f) : Optional.empty();
            } catch (NoSuchFieldException e) {
                continue;
            } catch (RuntimeException e) {
                break;
            }
        }
        return Optional.empty();
    }

    /**
     * As {@link #call}, for a method with several forms of the same length: the first whose parameter types take these
     * arguments. An enum parameter also takes a constant's name. Null when none fits or it fails.
     */
    public static Object overload(Object target, String name, Object... args) {
        next: for (Method m : target.getClass().getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length || m.isBridge()) continue;
            final Object[] passed = args.clone();
            final Class<?>[] types = m.getParameterTypes();
            for (int i = 0; i < types.length; i++) {
                if (types[i].isEnum() && passed[i] instanceof String wanted) {
                    for (Object constant : types[i].getEnumConstants()) {
                        if (((Enum<?>) constant).name().equals(wanted)) passed[i] = constant;
                    }
                }
                final Class<?> boxed = types[i] == int.class ? Integer.class : types[i] == boolean.class ? Boolean.class : types[i];
                if (!boxed.isInstance(passed[i])) continue next;
            }
            try {
                m.trySetAccessible();
                return m.invoke(target, passed);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    /** A static method of a class of the mod that owns {@code context}. */
    public static Object callStatic(Object context, String className, String name, Object... args) {
        try {
            for (Method m : Class.forName(className, false, context.getClass().getClassLoader()).getMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == args.length) return m.invoke(null, args);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        return null;
    }

    /** A new object of a class of the mod that owns {@code context}, through its constructor with that many arguments. */
    public static Object create(Object context, String className, Object... args) {
        try {
            for (var constructor : Class.forName(className, false, context.getClass().getClassLoader()).getConstructors()) {
                if (constructor.getParameterCount() == args.length) return constructor.newInstance(args);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        return null;
    }

    /** An enum constant (or a static field) of a class of the mod that owns {@code context}. */
    public static Object constant(Object context, String className, String name) {
        try {
            return Class.forName(className, false, context.getClass().getClassLoader()).getField(name).get(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
