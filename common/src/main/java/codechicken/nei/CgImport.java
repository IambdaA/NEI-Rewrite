package codechicken.nei;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Brings the groups of the Collapsible Groups mod into NEI's collapsible items: its group files from
 * {@code config/collapsiblegroups/groups}, the groups KubeJS scripts registered for it, and the default groups in the
 * mod's jar when that jar is still in {@code mods} (renamed {@code .disabled} is fine), minus the groups its editor
 * switched off. The mod can also load next to NEI (with JEI 15.74 or newer, which NEI's built-in JEI is on 1.20.1);
 * NEI's options then have a button for its editor ({@code CgEditor}).
 */
public final class CgImport {

    private static final String JAR_GROUPS = "assets/collapsible_groups/groups/";
    private static final Map<String, List<CgGroups.Def>> SCRIPTED = new LinkedHashMap<>();
    /** The switches the mod's editor saves for single groups ({@code enabled_overrides.json}); only "off" matters here. */
    private static Set<String> switchedOff = Set.of();

    private CgImport() {}

    /** A KubeJS source's groups; a script that runs again replaces its earlier groups. */
    public static synchronized void setScripted(String source, List<CgGroups.Def> defs) {
        SCRIPTED.put(source, List.copyOf(defs));
    }

    /** Adds the groups after the ones already in {@code out}: config files, then scripts, then the jar's defaults. */
    static void load(List<Collapsible.Group> out) {
        final Platform platform = NotEnoughItems.platform();
        final Path config = platform.configDir();
        final Set<String> seen = new HashSet<>();
        int count = 0;
        try {
            CgGroups.setLang(readLang(config));
        } catch (IOException | RuntimeException e) {
            NotEnoughItems.LOGGER.debug("Could not read Collapsible Groups' language files: {}", e.toString());
        }
        switchedOff = readSwitchedOff(config);
        if (platform.isModLoaded("kubejs")) collectScripted();
        try {
            count += addDefs(readConfigGroups(config.resolve("collapsiblegroups").resolve("groups")), "", seen, out);
            final List<CgGroups.Def> scripted = new ArrayList<>();
            synchronized (CgImport.class) {
                for (var e : SCRIPTED.entrySet()) {
                    for (CgGroups.Def d : e.getValue()) scripted.add(new CgGroups.Def(e.getKey() + ":" + d.id(), d.name(), d.node()));
                }
            }
            count += addDefs(scripted, "", seen, out);
            count += addDefs(readJarDefaults(config), "", seen, out);
        } catch (RuntimeException | IOException e) {
            NotEnoughItems.LOGGER.warn("Could not import Collapsible Groups' groups: {}", e.toString());
        }
        if (count > 0) NotEnoughItems.LOGGER.info("Imported {} Collapsible Groups groups into the collapsible items", count);
    }

    /** KubeJS client scripts that use the mod's {@code CGEvents.groups}: the version's own bridge runs them, where there is one. */
    private static void collectScripted() {
        try {
            Class.forName("codechicken.nei.kubejs.CgKubeJsBridge").getMethod("collect").invoke(null);
        } catch (ClassNotFoundException e) {
            // no bridge for this Minecraft version
        } catch (ReflectiveOperationException | LinkageError e) {
            NotEnoughItems.LOGGER.warn("Could not run KubeJS collapsible group scripts: {}", e.toString());
        }
    }

    private static int addDefs(List<CgGroups.Def> defs, String prefix, Set<String> seen, List<Collapsible.Group> out) {
        int n = 0;
        for (CgGroups.Def d : defs) {
            if (switchedOff.contains(d.id())) continue; // turned off in the mod's editor
            if (!seen.add(d.id())) continue; // a config file with the same id beats the jar's default
            final CgGroups.Node node = d.node();
            final Collapsible.Group g = new Collapsible.Group("cg:" + prefix + d.id(), e -> node.test(CgProbe.of(e)));
            g.name = d.name();
            g.ids = node.ids();
            out.add(g);
            n++;
        }
        return n;
    }

    private static Set<String> readSwitchedOff(Path config) {
        final Path file = config.resolve("collapsiblegroups").resolve("enabled_overrides.json");
        final Set<String> off = new HashSet<>();
        if (!Files.isRegularFile(file)) return off;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            final JsonObject overrides = JsonParser.parseReader(r).getAsJsonObject().getAsJsonObject("overrides");
            if (overrides != null) {
                for (var e : overrides.entrySet()) {
                    if (e.getValue().isJsonPrimitive() && !e.getValue().getAsBoolean()) off.add(e.getKey());
                }
            }
        } catch (IOException | RuntimeException e) {
            NotEnoughItems.LOGGER.debug("Could not read Collapsible Groups' switches: {}", e.toString());
        }
        return off;
    }

    private static List<CgGroups.Def> readConfigGroups(Path dir) throws IOException {
        final List<CgGroups.Def> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        final List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> s = Files.newDirectoryStream(dir, "*.json")) {
            for (Path p : s) files.add(p);
        }
        files.sort(null);
        for (Path p : files) {
            try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                final CgGroups.Def d = CgGroups.def(JsonParser.parseReader(r).getAsJsonObject());
                if (d != null) out.add(d);
            } catch (RuntimeException | IOException e) {
                NotEnoughItems.LOGGER.debug("Skipped Collapsible Groups file {}: {}", p.getFileName(), e.toString());
            }
        }
        return out;
    }

    /** Group names in en_us: the jar's file, then the config folder's (its own wording wins). */
    private static Map<String, String> readLang(Path config) throws IOException {
        final Map<String, String> out = new java.util.HashMap<>();
        final Path jar = findJar(config.resolveSibling("mods"));
        if (jar != null) {
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                final ZipEntry e = zip.getEntry("assets/collapsible_groups/lang/en_us.json");
                if (e != null) {
                    try (Reader r = new java.io.InputStreamReader(zip.getInputStream(e), StandardCharsets.UTF_8)) {
                        readStrings(JsonParser.parseReader(r).getAsJsonObject(), out);
                    }
                }
            }
        }
        final Path file = config.resolve("collapsiblegroups").resolve("lang").resolve("en_us.json");
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                readStrings(JsonParser.parseReader(r).getAsJsonObject(), out);
            }
        }
        return out;
    }

    private static void readStrings(JsonObject o, Map<String, String> out) {
        for (var e : o.entrySet()) if (e.getValue().isJsonPrimitive()) out.put(e.getKey(), e.getValue().getAsString());
    }

    private static Path findJar(Path modsDir) throws IOException {
        if (!Files.isDirectory(modsDir)) return null;
        try (DirectoryStream<Path> s = Files.newDirectoryStream(modsDir, "*collapsible_groups*")) {
            for (Path p : s) {
                final String n = p.getFileName().toString();
                if (n.endsWith(".jar") || n.endsWith(".jar.disabled")) return p;
            }
        }
        return null;
    }

    private static List<CgGroups.Def> readJarDefaults(Path config) throws IOException {
        final List<CgGroups.Def> out = new ArrayList<>();
        final Path jar = findJar(config.resolveSibling("mods"));
        if (jar == null) return out;

        boolean enabled = true;
        final Set<String> disabled = new HashSet<>();
        final Path toml = config.resolve("collapsiblegroups").resolve("collapsiblegroups.toml");
        if (Files.isRegularFile(toml)) {
            final String text = Files.readString(toml, StandardCharsets.UTF_8);
            final int at = text.indexOf("[defaultGroups]");
            if (at >= 0) {
                final int end = text.indexOf("\n[", at + 1);
                final String section = text.substring(at, end < 0 ? text.length() : end);
                if (Pattern.compile("(?m)^\\s*enabled\\s*=\\s*false").matcher(section).find()) enabled = false;
                final Matcher m = Pattern.compile("disabledCategories\\s*=\\s*\\[([^\\]]*)\\]").matcher(section);
                if (m.find()) {
                    final Matcher q = Pattern.compile("\"([^\"]*)\"").matcher(m.group(1));
                    while (q.find()) disabled.add(q.group(1));
                }
            }
        }
        if (!enabled) return out;

        try (ZipFile zip = new ZipFile(jar.toFile())) {
            final Map<String, Boolean> categoryOk = new LinkedHashMap<>();
            final var entries = zip.entries();
            while (entries.hasMoreElements()) {
                final ZipEntry e = entries.nextElement();
                final String name = e.getName();
                if (e.isDirectory() || !name.startsWith(JAR_GROUPS) || !name.endsWith(".json") || name.endsWith("/metadata.json")) continue;
                final String category = name.substring(JAR_GROUPS.length(), name.indexOf('/', JAR_GROUPS.length()));
                final boolean ok = categoryOk.computeIfAbsent(category, c -> !disabled.contains(c) && categoryRequirementMet(zip, c));
                if (!ok) continue;
                try (Reader r = new java.io.InputStreamReader(zip.getInputStream(e), StandardCharsets.UTF_8)) {
                    final CgGroups.Def d = CgGroups.def(JsonParser.parseReader(r).getAsJsonObject());
                    if (d != null) out.add(d);
                } catch (RuntimeException ex) {
                    NotEnoughItems.LOGGER.debug("Skipped Collapsible Groups default {}: {}", name, ex.toString());
                }
            }
        }
        return out;
    }

    /** A category folder's {@code metadata.json} may name the mods whose items its groups are about. */
    private static boolean categoryRequirementMet(ZipFile zip, String category) {
        final ZipEntry meta = zip.getEntry(JAR_GROUPS + category + "/metadata.json");
        if (meta == null) return true;
        try (Reader r = new java.io.InputStreamReader(zip.getInputStream(meta), StandardCharsets.UTF_8)) {
            final JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
            return !o.has("requirement") || requirement(o.get("requirement"));
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    private static boolean requirement(JsonElement el) {
        final JsonObject o = el.getAsJsonObject();
        final Predicate<JsonElement> one = x -> requirement(x);
        if (o.has("mod")) return NotEnoughItems.platform().isModLoaded(o.get("mod").getAsString());
        if (o.has("any")) return o.getAsJsonArray("any").asList().stream().anyMatch(one);
        if (o.has("all")) return o.getAsJsonArray("all").asList().stream().allMatch(one);
        return true;
    }
}
