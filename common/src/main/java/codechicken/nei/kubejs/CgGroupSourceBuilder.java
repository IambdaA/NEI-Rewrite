package codechicken.nei.kubejs;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import codechicken.nei.CgGroups;
import codechicken.nei.CgGroups.Node;

/** The builder of one source of groups, with the method names of the Collapsible Groups mod's own. */
public final class CgGroupSourceBuilder {

    private final List<CgGroups.Def> groups = new ArrayList<>();

    List<CgGroups.Def> groups() {
        return groups;
    }

    // ---- groups ----

    public CgGroupSourceBuilder add(String id, String name, Object filter) {
        final Node node = asNode(filter);
        if (node != null) groups.add(new CgGroups.Def(id, name, node));
        return this;
    }

    public CgGroupSourceBuilder ingredient(String id, String name, Object filter) {
        return add(id, name, filter);
    }

    public CgGroupSourceBuilder item(String id, String name, String itemId) {
        return add(id, name, itemId(itemId));
    }

    public CgGroupSourceBuilder itemTag(String id, String name, String tag) {
        return add(id, name, itemTag(tag));
    }

    public CgGroupSourceBuilder fluid(String id, String name, String fluidId) {
        return add(id, name, fluidId(fluidId));
    }

    // ---- filters ----

    public Node itemId(String id) {
        return CgGroups.id(id);
    }

    public Node itemTag(String tag) {
        return CgGroups.tag(tag.startsWith("#") ? tag.substring(1) : tag);
    }

    public Node fluidId(String id) {
        return CgGroups.id("fluid", id);
    }

    public Node fluidTag(String tag) {
        return CgGroups.tag("fluid", tag.startsWith("#") ? tag.substring(1) : tag);
    }

    public Node nbt(String snbt) {
        return p -> p.nbtSubset(snbt);
    }

    public Node nbtPath(String path, String snbt) {
        return p -> p.nbtPath(path, snbt);
    }

    public Node any(Object filters) {
        return CgGroups.any(nodes(filters));
    }

    public Node all(Object filters) {
        return CgGroups.all(nodes(filters));
    }

    public Node not(Node filter) {
        return CgGroups.not(filter);
    }

    // ---- what a script hands over ----

    private static List<Node> nodes(Object filters) {
        final List<Node> out = new ArrayList<>();
        final Object value = unwrap(filters);
        if (value instanceof Iterable<?> it) {
            for (Object o : it) addNode(out, o);
        } else if (value instanceof Object[] array) {
            for (Object o : array) addNode(out, o);
        } else {
            addNode(out, value);
        }
        return out;
    }

    private static void addNode(List<Node> out, Object o) {
        final Node n = asNode(o);
        if (n != null) out.add(n);
    }

    private static Node asNode(Object o) {
        final Object value = unwrap(o);
        if (value instanceof Node n) return n;
        if (value instanceof String s) return CgGroups.id(s); // a plain string is an item id
        return null;
    }

    /** Rhino hands Java objects over wrapped (and a list's elements too); {@code unwrap()} gives the object back. */
    private static Object unwrap(Object o) {
        if (o == null || o instanceof Node || o instanceof Iterable<?> || o instanceof Object[] || o instanceof CharSequence) {
            return o instanceof CharSequence ? o.toString() : o;
        }
        try {
            final Method m = o.getClass().getMethod("unwrap");
            return m.invoke(o);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return o;
        }
    }
}
