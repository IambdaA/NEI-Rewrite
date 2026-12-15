package codechicken.nei.unittest;

import java.util.ArrayList;
import java.util.List;

import codechicken.nei.item.Preset;
import codechicken.nei.item.PresetFile;

/** The presets file: header lines with the settings, item lines after each one. */
final class PresetFileTest {

    private PresetFileTest() {}

    static void run(Check c) {
        readsPresets(c);
        modes(c);
        damagedHeaderKeepsItems(c);
        emptyPresetsAreDropped(c);
        itemsBeforeAnyHeader(c);
        writesHeaderAndItems(c);
        writeThenReadIsTheSame(c);
    }

    private static void readsPresets(Check c) {
        final List<Preset> presets = PresetFile.parse(List.of(
                "; {\"name\":\"Tools\",\"enabled\":true,\"mode\":\"HIDE\"}",
                "minecraft:stone",
                "  minecraft:dirt  ",
                "",
                "; {\"name\":\"Food\",\"enabled\":false,\"mode\":\"SUBSET\"}",
                "minecraft:apple"));
        c.eq("read: two presets", 2, presets.size());
        c.eq("read: first name", "Tools", presets.get(0).name);
        c.eq("read: first enabled", true, presets.get(0).enabled);
        c.eq("read: first items, trimmed, in order", List.of("minecraft:stone", "minecraft:dirt"),
                new ArrayList<>(presets.get(0).items));
        c.eq("read: second enabled", false, presets.get(1).enabled);
        c.eq("read: second mode", Preset.Mode.SUBSET, presets.get(1).mode);
        c.eq("read: second items", List.of("minecraft:apple"), new ArrayList<>(presets.get(1).items));
    }

    private static void modes(Check c) {
        c.eq("mode: GROUP is read", Preset.Mode.GROUP,
                PresetFile.parse(List.of("; {\"name\":\"G\",\"mode\":\"GROUP\"}", "x")).get(0).mode);
        c.eq("mode: an unknown mode keeps HIDE", Preset.Mode.HIDE,
                PresetFile.parse(List.of("; {\"name\":\"U\",\"mode\":\"NOPE\"}", "x")).get(0).mode);
        c.eq("mode: a header without a mode is HIDE", Preset.Mode.HIDE,
                PresetFile.parse(List.of("; {\"name\":\"N\"}", "x")).get(0).mode);
    }

    /** A damaged header line is skipped; its items join the preset before it, as NEI does. */
    private static void damagedHeaderKeepsItems(Check c) {
        final List<Preset> presets = PresetFile.parse(List.of(
                "; {\"name\":\"A\"}", "a", "; {broken", "b"));
        c.eq("damaged header: still one preset", 1, presets.size());
        c.eq("damaged header: its items join the preset", List.of("a", "b"), new ArrayList<>(presets.get(0).items));
    }

    private static void emptyPresetsAreDropped(Check c) {
        final List<Preset> presets = PresetFile.parse(List.of(
                "; {\"name\":\"Empty\"}", "; {\"name\":\"Full\"}", "x"));
        c.eq("empty preset: only the one with items is kept", 1, presets.size());
        c.eq("empty preset: the kept one", "Full", presets.get(0).name);
    }

    private static void itemsBeforeAnyHeader(Check c) {
        final List<Preset> presets = PresetFile.parse(List.of("minecraft:stone"));
        c.eq("no header: one preset", 1, presets.size());
        c.eq("no header: default name", "", presets.get(0).name);
        c.eq("no header: enabled by default", true, presets.get(0).enabled);
    }

    private static void writesHeaderAndItems(Check c) {
        final Preset p = new Preset();
        p.name = "Tools";
        p.enabled = true;
        p.mode = Preset.Mode.HIDE;
        p.items.add("minecraft:stone");
        c.eq("write: header then items",
                List.of("; {\"name\":\"Tools\",\"enabled\":true,\"mode\":\"HIDE\"}", "minecraft:stone"),
                PresetFile.lines(List.of(p)));
    }

    private static void writeThenReadIsTheSame(Check c) {
        final Preset quoted = new Preset();
        quoted.name = "a\"b";
        quoted.enabled = false;
        quoted.mode = Preset.Mode.REMOVE;
        quoted.items.add("minecraft:stone");
        final Preset group = new Preset();
        group.name = "Group";
        group.mode = Preset.Mode.GROUP;
        group.items.add("minecraft:dirt");
        group.items.add("minecraft:apple");

        final List<String> written = PresetFile.lines(List.of(quoted, group));
        final List<Preset> read = PresetFile.parse(written);
        c.eq("round trip: the same number of presets", 2, read.size());
        c.eq("round trip: a quote in the name", "a\"b", read.get(0).name);
        c.eq("round trip: enabled", false, read.get(0).enabled);
        c.eq("round trip: mode", Preset.Mode.REMOVE, read.get(0).mode);
        c.eq("round trip: items of the group", List.of("minecraft:dirt", "minecraft:apple"),
                new ArrayList<>(read.get(1).items));
        c.eq("round trip: writing again gives the same lines", written, PresetFile.lines(read));
    }
}
