package codechicken.nei.recipe;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Shares equal values and equal lists while recipes are read, so a big pack doesn't keep one copy of the same stack, or
 * of the same tag's list of stacks, per recipe. One instance per read; drop it afterwards. Safe for several threads.
 * The values it hands out are shared by many recipes, so nothing may change them.
 */
public final class Interner<T> {

    private final ConcurrentHashMap<Object, T> values = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Same, List<T>> lists = new ConcurrentHashMap<>();

    /** The value already made for this key, else the one {@code make} gives (e.g. a copy), kept for this key from now on. */
    public T value(Object key, Supplier<T> make) {
        final T had = values.get(key);
        return had != null ? had : values.computeIfAbsent(key, k -> make.get());
    }

    /** One shared immutable list per sequence of the same objects (by identity), so pass values from {@link #value}. */
    public List<T> list(List<T> items) {
        if (items.isEmpty()) return List.of();
        final List<T> had = lists.get(new Same(items));
        if (had != null) return had;
        final List<T> copy = List.copyOf(items);
        final List<T> raced = lists.putIfAbsent(new Same(copy), copy);
        return raced == null ? copy : raced;
    }

    public int values() {
        return values.size();
    }

    public int lists() {
        return lists.size();
    }

    /** A list key that compares its elements by identity. */
    private static final class Same {

        private final List<?> items;
        private final int hash;

        Same(List<?> items) {
            this.items = items;
            int h = 1;
            for (Object o : items) h = 31 * h + System.identityHashCode(o);
            hash = h;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Same other) || other.hash != hash || other.items.size() != items.size()) return false;
            for (int i = 0; i < items.size(); i++) if (items.get(i) != other.items.get(i)) return false;
            return true;
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
