package codechicken.nei;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Filters of the Collapsible Groups mod's group files (and of the KubeJS groups written for it), compiled once into
 * small node trees that can answer for an item without the game: the item is described by a {@link Probe}.
 *
 * Supported filter nodes: {@code any}, {@code all}, {@code not}, an item by id, tag or namespace, the item path
 * starting, ending or containing a text, an item's block in a block tag, and (1.20.1 only) a stack, tag subset or tag
 * path compared with SNBT. Fluid and chemical nodes, and the 1.21+ data component nodes, never match an item.
 */
public final class CgGroups {

    public static final String ITEM = "item";

    /** What a filter asks about one item. */
    public interface Probe {

        /** {@code item}, {@code fluid} or a JEI ingredient type (a Mekanism chemical's class name). */
        String kind();

        /** The registry id of an item or fluid, the uid of another ingredient. */
        String id();

        boolean tag(String tag);

        boolean blockTag(String tag);

        boolean exactStack(String snbt);

        boolean nbtSubset(String snbt);

        boolean nbtPath(String path, String snbt);
    }

    public interface Node {

        boolean test(Probe p);

        /** The item ids this node is exactly, or null when it is more than a plain list of ids. */
        default Set<String> ids() {
            return null;
        }
    }

    /** A group read from a file or made by a script. */
    public record Def(String id, String name, Node node) {}

    /** Thrown for a node this port can't judge inside a {@code not}: the group is left out rather than inverted. */
    public static final class Unsupported extends RuntimeException {

        Unsupported(String what) {
            super(what, null, false, false);
        }
    }

    private static final Node NEVER = p -> false;

    private CgGroups() {}

    // ---- building nodes ----

    /** The key the id lookup map uses for an ingredient of this kind and id. */
    public static String key(String kind, String id) {
        return kind + "|" + id;
    }

    public static Node id(String id) {
        return id(ITEM, id);
    }

    public static Node id(String kind, String id) {
        final Set<String> one = Set.of(key(kind, id));
        return new Node() {

            @Override
            public boolean test(Probe p) {
                return id.equals(p.id()) && kind.equals(p.kind());
            }

            @Override
            public Set<String> ids() {
                return one;
            }
        };
    }

    public static Node tag(String tag) {
        return tag(ITEM, tag);
    }

    public static Node tag(String kind, String tag) {
        return p -> kind.equals(p.kind()) && p.tag(tag);
    }

    public static Node any(List<Node> nodes) {
        final Node[] n = nodes.toArray(new Node[0]);
        Set<String> all = new HashSet<>();
        for (Node node : n) {
            final Set<String> ids = node.ids();
            if (ids == null) {
                all = null;
                break;
            }
            all.addAll(ids);
        }
        final Set<String> idsOfAll = all == null || all.isEmpty() ? null : Set.copyOf(all);
        return new Node() {

            @Override
            public boolean test(Probe p) {
                for (Node x : n) if (x.test(p)) return true;
                return false;
            }

            @Override
            public Set<String> ids() {
                return idsOfAll;
            }
        };
    }

    public static Node all(List<Node> nodes) {
        final Node[] n = nodes.toArray(new Node[0]);
        return p -> {
            for (Node x : n) if (!x.test(p)) return false;
            return n.length > 0;
        };
    }

    public static Node not(Node node) {
        return p -> !node.test(p);
    }

    // ---- reading a filter from JSON ----

    /** Compiles a group file's {@code filter}. Returns null for a filter this port can't judge. */
    public static Node compile(JsonElement filter) {
        try {
            return node(filter, false);
        } catch (Unsupported | IllegalStateException | ClassCastException | UnsupportedOperationException e) {
            return null;
        }
    }

    private static Node node(JsonElement el, boolean negated) {
        final JsonObject o = el.getAsJsonObject();
        if (o.has("any")) return any(list(o.getAsJsonArray("any"), negated));
        if (o.has("all")) return all(list(o.getAsJsonArray("all"), negated));
        if (o.has("not")) return not(node(o.get("not"), true));
        if (o.has("item_path_starts_with")) {
            final String s = o.get("item_path_starts_with").getAsString();
            return p -> ITEM.equals(p.kind()) && path(p.id()).startsWith(s);
        }
        if (o.has("item_path_ends_with")) {
            final String s = o.get("item_path_ends_with").getAsString();
            return p -> ITEM.equals(p.kind()) && path(p.id()).endsWith(s);
        }
        if (o.has("item_path_contains")) {
            final String s = o.get("item_path_contains").getAsString();
            return p -> ITEM.equals(p.kind()) && path(p.id()).contains(s);
        }
        if (o.has("block_tag")) {
            final String s = o.get("block_tag").getAsString();
            return p -> p.blockTag(s);
        }
        final String type = o.has("type") ? o.get("type").getAsString() : ITEM;
        if (o.has("id")) return id(type, o.get("id").getAsString());
        if (o.has("tag")) return tag(type, o.get("tag").getAsString());
        if (o.has("namespace")) {
            final String ns = o.get("namespace").getAsString();
            return p -> type.equals(p.kind()) && p.id().startsWith(ns + ":");
        }
        if (o.has("stack")) {
            final String snbt = data(o.get("stack"));
            final String stackId = stackId(snbt);
            // most items are not this stack's item: say no before the stack is compared
            return p -> type.equals(p.kind()) && (stackId == null || stackId.equals(p.id())) && p.exactStack(snbt);
        }
        if (o.has("nbt_path")) {
            final String path = o.get("nbt_path").getAsString();
            final String snbt = data(o.get("value"));
            return p -> type.equals(p.kind()) && p.nbtPath(path, snbt);
        }
        if (o.has("nbt")) {
            final String snbt = data(o.get("nbt"));
            return p -> type.equals(p.kind()) && p.nbtSubset(snbt);
        }
        return unsupported("filter " + o, negated);
    }

    private static Node unsupported(String what, boolean negated) {
        if (negated) throw new Unsupported(what);
        return NEVER;
    }

    /** Names the mod's language files give: {@code translate} keys of group names. Set before the groups are read. */
    private static volatile java.util.Map<String, String> lang = java.util.Map.of();

    public static void setLang(java.util.Map<String, String> map) {
        lang = map;
    }

    private static List<Node> list(JsonArray array, boolean negated) {
        final List<Node> out = new ArrayList<>();
        for (JsonElement e : array) out.add(node(e, negated));
        return out;
    }

    private static String data(JsonElement el) {
        if (el.isJsonPrimitive()) return el.getAsString();
        return el.getAsJsonObject().get("data").getAsString();
    }

    private static final java.util.regex.Pattern STACK_ID = java.util.regex.Pattern.compile("^\\s*\\{[^{}]*?\\bid\\s*:\\s*\"([^\"]+)\"");

    /** The item id a stack's SNBT names, null when it can't be read. */
    static String stackId(String snbt) {
        final java.util.regex.Matcher m = STACK_ID.matcher(snbt);
        return m.find() ? m.group(1) : null;
    }

    private static String path(String id) {
        return id.substring(id.indexOf(':') + 1);
    }

    /** A group's name: {@code "text"}, {@code {"fallback": ..}} or {@code {"text": ..}}. */
    public static String name(JsonElement el, String fallbackId) {
        try {
            if (el != null && el.isJsonPrimitive()) return el.getAsString();
            if (el != null && el.isJsonObject()) {
                final JsonObject o = el.getAsJsonObject();
                if (o.has("translate") && lang.containsKey(o.get("translate").getAsString())) return lang.get(o.get("translate").getAsString());
                if (o.has("fallback")) return o.get("fallback").getAsString();
                if (o.has("text")) return o.get("text").getAsString();
            }
        } catch (RuntimeException ignored) {
            // falls through to the id
        }
        return fallbackId;
    }

    public static Def def(JsonObject file) {
        if (file.has("enabled") && !file.get("enabled").getAsBoolean()) return null;
        if (!file.has("id") || !file.has("filter")) return null;
        final String id = file.get("id").getAsString();
        final Node node = compile(file.get("filter"));
        return node == null ? null : new Def(id, name(file.get("name"), id), node);
    }
}
