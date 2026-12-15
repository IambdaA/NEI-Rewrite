package codechicken.nei.unittest;

import java.util.Set;

import com.google.gson.JsonParser;

import codechicken.nei.CgGroups;

/** Collapsible Groups' filter files: each node kind, nesting, ids for the lookup map and the nodes left out. */
final class CgGroupsTest {

    private CgGroupsTest() {}

    private static CgGroups.Probe item(String id, String... tags) {
        return probe("item", id, tags);
    }

    private static CgGroups.Probe probe(String kind, String id, String... tags) {
        final Set<String> t = Set.of(tags);
        return new CgGroups.Probe() {

            public String kind() {
                return kind;
            }

            public String id() {
                return id;
            }

            public boolean tag(String x) {
                return t.contains(x);
            }

            public boolean blockTag(String x) {
                return x.equals("a:b") && id.endsWith("_planks");
            }

            public boolean exactStack(String s) {
                return false;
            }

            public boolean nbtSubset(String s) {
                return false;
            }

            public boolean nbtPath(String p, String s) {
                return false;
            }
        };
    }

    private static CgGroups.Node node(String json) {
        return CgGroups.compile(JsonParser.parseString(json));
    }

    static void run(Check c) {
        final var wool = node("{\"all\":[{\"type\":\"item\",\"tag\":\"minecraft:wool\"},{\"type\":\"item\",\"namespace\":\"minecraft\"}]}");
        c.isTrue("cg: all of tag and namespace", wool.test(item("minecraft:red_wool", "minecraft:wool")));
        c.isFalse("cg: all fails on the namespace", wool.test(item("create:red_wool", "minecraft:wool")));
        c.eq("cg: all has no id list", null, wool.ids());

        final var ids = node("{\"any\":[{\"type\":\"item\",\"id\":\"a:x\"},{\"type\":\"item\",\"id\":\"a:y\"}]}");
        c.eq("cg: any of ids is an id list", Set.of("item|a:x", "item|a:y"), ids.ids());
        c.isTrue("cg: any matches an id", ids.test(item("a:y")));
        c.isFalse("cg: any misses another id", ids.test(item("a:z")));
        c.eq("cg: any with a tag is no id list", null, node("{\"any\":[{\"type\":\"item\",\"id\":\"a:x\"},{\"type\":\"item\",\"tag\":\"t:u\"}]}").ids());

        c.isTrue("cg: path starts with", node("{\"item_path_starts_with\":\"upgrade_\"}").test(item("m:upgrade_speed")));
        c.isFalse("cg: path starts with ignores the namespace", node("{\"item_path_starts_with\":\"upgrade_\"}").test(item("upgrade_m:speed")));
        c.isTrue("cg: path ends with", node("{\"item_path_ends_with\":\"_glazed_terracotta\"}").test(item("minecraft:red_glazed_terracotta")));
        c.isTrue("cg: path contains", node("{\"item_path_contains\":\"_wrench_\"}").test(item("m:iron_wrench_tip")));
        c.isTrue("cg: block tag", node("{\"block_tag\":\"a:b\"}").test(item("m:oak_planks")));

        final var not = node("{\"all\":[{\"type\":\"item\",\"namespace\":\"m\"},{\"not\":{\"type\":\"item\",\"id\":\"m:skip\"}}]}");
        c.isTrue("cg: not keeps the others", not.test(item("m:keep")));
        c.isFalse("cg: not leaves the item out", not.test(item("m:skip")));

        final var fluid = node("{\"any\":[{\"type\":\"fluid\",\"id\":\"m:water\"},{\"type\":\"item\",\"id\":\"m:bucket\"}]}");
        c.isTrue("cg: an item node matches its item", fluid.test(item("m:bucket")));
        c.isTrue("cg: a fluid node matches the fluid", fluid.test(probe("fluid", "m:water")));
        c.isFalse("cg: a fluid node does not match an item of the same id", fluid.test(item("m:water")));
        c.isFalse("cg: an item node does not match a fluid of the same id", fluid.test(probe("fluid", "m:bucket")));
        c.eq("cg: ids of both kinds make an id list", Set.of("fluid|m:water", "item|m:bucket"), fluid.ids());
        final var gas = node("{\"type\":\"mekanism.api.chemical.gas.GasStack\",\"id\":\"mekanism:hydrogen\"}");
        c.isTrue("cg: a chemical type matches its ingredient", gas.test(probe("mekanism.api.chemical.gas.GasStack", "mekanism:hydrogen")));
        c.isFalse("cg: a chemical type does not match another type", gas.test(probe("mekanism.api.chemical.slurry.SlurryStack", "mekanism:hydrogen")));
        c.isTrue("cg: a fluid tag", node("{\"type\":\"fluid\",\"tag\":\"forge:liquid\"}").test(probe("fluid", "m:water", "forge:liquid")));
        c.isFalse("cg: a path filter ignores fluids", node("{\"item_path_starts_with\":\"w\"}").test(probe("fluid", "m:water")));

        final var def = CgGroups.def(JsonParser.parseString("{\"id\":\"g\",\"name\":{\"translate\":\"k\",\"fallback\":\"Gs\"},\"enabled\":true,\"filter\":{\"type\":\"item\",\"id\":\"a:x\"}}").getAsJsonObject());
        c.eq("cg: group name is the fallback", "Gs", def.name());
        c.eq("cg: a disabled group is left out", null, CgGroups.def(JsonParser.parseString("{\"id\":\"g\",\"enabled\":false,\"filter\":{\"type\":\"item\",\"id\":\"a:x\"}}").getAsJsonObject()));
    }
}
