package codechicken.nei.unittest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * NEI's UI text comes from {@code en_us.json}: no {@code Component.literal("...")} with a letter in the main code unless
 * {@code common/src/unitTest/i18n-allow.txt} lists it, every NEI lang key the code names exists, and a server message's
 * English fallback is the same as en_us.json. Reads the tree's source files (the test runs in the loader's folder).
 */
final class I18nTest {

    private I18nTest() {}

    private static final Pattern LITERAL = Pattern.compile("Component\\.literal\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern CALL_KEY = Pattern.compile(
            "(?:translatable|translatableWithFallback|Lang\\.(?:of|get|server))\\(\\s*\"(nei\\.[^\"]+)\"");
    private static final Pattern KEY_LIKE = Pattern.compile("\"(nei(?:\\.[a-z0-9_]+){2,})\"");
    private static final Pattern SERVER = Pattern.compile(
            "Lang\\.server\\(\\s*\"([^\"]+)\"\\s*,\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    static void run(Check c) {
        try {
            scan(c);
        } catch (IOException e) {
            c.failWith("source files readable", e.toString());
        }
    }

    private static void scan(Check c) throws IOException {
        final Path tree = Path.of(System.getProperty("user.dir")).getParent();
        final Path lang = tree.resolve("common/src/main/resources/assets/notenoughitems/lang/en_us.json");
        if (!Files.exists(lang)) {
            c.failWith("en_us.json found", "not at " + lang);
            return;
        }
        final Map<String, String> keys = new HashMap<>();
        for (var e : com.google.gson.JsonParser.parseString(Files.readString(lang, StandardCharsets.UTF_8))
                .getAsJsonObject().entrySet()) {
            keys.put(e.getKey(), e.getValue().getAsString());
        }
        try (Stream<Path> locales = Files.list(lang.getParent())) {
            for (Path other : locales.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                if (other.equals(lang)) continue;
                for (var e : com.google.gson.JsonParser.parseString(Files.readString(other, StandardCharsets.UTF_8))
                        .getAsJsonObject().entrySet()) {
                    c.isTrue(other.getFileName() + " has no key that en_us.json lacks: " + e.getKey(),
                            keys.containsKey(e.getKey()));
                }
            }
        }
        final List<String[]> allow = new ArrayList<>();
        final Path allowFile = tree.resolve("common/src/unitTest/i18n-allow.txt");
        if (Files.exists(allowFile)) {
            for (String line : Files.readAllLines(allowFile, StandardCharsets.UTF_8)) {
                final int bar = line.indexOf('|');
                if (line.isBlank() || line.startsWith("#") || bar < 0) continue;
                allow.add(new String[] { line.substring(0, bar).trim(), line.substring(bar + 1).trim() });
            }
        }

        int files = 0, literals = 0, named = 0;
        for (String root : List.of("common", "neoforge", "fabric", "forge")) {
            final Path src = tree.resolve(root).resolve("src/main/java");
            if (!Files.isDirectory(src)) continue;
            final List<Path> javas;
            try (Stream<Path> s = Files.walk(src)) {
                javas = s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            }
            for (Path p : javas) {
                files++;
                final String rel = tree.relativize(p).toString().replace('\\', '/');
                final List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    final String line = lines.get(i);
                    final Matcher lit = LITERAL.matcher(line);
                    while (lit.find()) {
                        if (!lit.group(1).matches(".*[A-Za-z].*") || allowed(allow, rel, line)) continue;
                        literals++;
                        c.failWith("no English Component.literal", rel + ":" + (i + 1) + ": " + line.trim());
                    }
                    final Matcher call = CALL_KEY.matcher(line);
                    while (call.find()) {
                        named++;
                        if (!keys.containsKey(call.group(1))) c.failWith("lang key exists", rel + ":" + (i + 1) + ": " + call.group(1));
                    }
                    final Matcher like = KEY_LIKE.matcher(line);
                    while (like.find()) {
                        named++;
                        if (!keys.containsKey(like.group(1))) c.failWith("lang key exists", rel + ":" + (i + 1) + ": " + like.group(1));
                    }
                    final Matcher server = SERVER.matcher(line);
                    while (server.find()) {
                        final String english = server.group(2).replace("\\\"", "\"").replace("\\\\", "\\");
                        c.eq("server fallback matches en_us.json: " + server.group(1), keys.get(server.group(1)), english);
                    }
                }
            }
        }
        c.isTrue("source files found", files > 50);
        c.eq("English literals outside the allow-list", 0, literals);
        c.isTrue("lang keys named in code", named > 0);
    }

    private static boolean allowed(List<String[]> allow, String rel, String line) {
        for (String[] a : allow) if (rel.endsWith(a[0]) && line.contains(a[1])) return true;
        return false;
    }
}
