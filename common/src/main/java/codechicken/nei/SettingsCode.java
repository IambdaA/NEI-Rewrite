package codechicken.nei;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * The text a player copies to share their settings: {@code NEIR1-<base64url of "key=value" lines>-<crc32 in hex>}. It is
 * the same envelope NEI Features for JEI uses (prefix {@code NEIA}); the prefix differs because the two mods name
 * their settings differently, so a code from one is refused by the other with a clear message instead of half
 * applying.
 *
 * Settings travel by name, so a code from an older or newer version still works: a name this version doesn't know is
 * skipped, a value that doesn't parse is skipped, a number outside its range is moved into it. Only a code with a
 * format number newer than this version's is refused. Plain Java; nothing here touches the game.
 */
public final class SettingsCode {

    /** Bump only when the payload stops being {@code key=value} lines. */
    public static final int FORMAT = 1;

    private static final String PREFIX = "NEIR";

    private SettingsCode() {}

    /** One setting as the code sees it: its name, its text, and a way to take a text (false when it is no good). */
    public interface Setting {

        String key();

        String text();

        boolean accept(String text);
    }

    public record Outcome(int applied, int skipped) {}

    /** The decoded values, or {@code error} (a language key) when the code is not usable. */
    public record Decoded(Map<String, String> values, String error) {

        public boolean ok() {
            return error == null;
        }
    }

    public static String encode(List<? extends Setting> settings) {
        final StringBuilder payload = new StringBuilder();
        for (Setting s : settings) payload.append(s.key()).append('=').append(escape(s.text())).append('\n');
        return encode(payload.toString());
    }

    static String encode(String payload) {
        final byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        final CRC32 crc = new CRC32();
        crc.update(bytes);
        return PREFIX + FORMAT + "-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) + "-"
                + Long.toHexString(crc.getValue());
    }

    /** Reads a code. Spaces and line breaks around and inside it (a pasted wrapped line) are ignored. */
    public static Decoded decode(String code) {
        if (code == null) return fail("nei.settings.code.bad");
        final String c = code.replaceAll("\\s+", "");
        if (c.startsWith("NEIA")) return fail("nei.settings.code.other_mod");
        final int first = c.indexOf('-');
        final int last = c.lastIndexOf('-');
        if (!c.startsWith(PREFIX) || first < 0 || last <= first) return fail("nei.settings.code.bad");
        final int format;
        try {
            format = Integer.parseInt(c.substring(PREFIX.length(), first));
        } catch (NumberFormatException e) {
            return fail("nei.settings.code.bad");
        }
        if (format > FORMAT) return fail("nei.settings.code.newer");
        if (format < 1) return fail("nei.settings.code.bad");
        final byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(c.substring(first + 1, last));
        } catch (IllegalArgumentException e) {
            return fail("nei.settings.code.bad");
        }
        final CRC32 crc = new CRC32();
        crc.update(bytes);
        if (!Long.toHexString(crc.getValue()).equalsIgnoreCase(c.substring(last + 1))) {
            return fail("nei.settings.code.damaged");
        }
        final Map<String, String> out = new LinkedHashMap<>();
        for (String line : new String(bytes, StandardCharsets.UTF_8).split("\n")) {
            final int eq = line.indexOf('=');
            if (eq <= 0) continue;
            out.put(line.substring(0, eq).trim(), unescape(line.substring(eq + 1)));
        }
        return new Decoded(out, null);
    }

    /** Puts the decoded values into the settings this version has; the rest counts as skipped. */
    public static Outcome apply(Map<String, String> values, List<? extends Setting> settings) {
        final Map<String, Setting> byKey = new LinkedHashMap<>();
        for (Setting s : settings) byKey.put(s.key(), s);
        int applied = 0;
        int skipped = 0;
        for (Map.Entry<String, String> e : values.entrySet()) {
            final Setting s = byKey.get(e.getKey());
            boolean ok;
            try {
                ok = s != null && s.accept(e.getValue());
            } catch (RuntimeException ex) {
                ok = false;
            }
            if (ok) applied++;
            else skipped++;
        }
        return new Outcome(applied, skipped);
    }

    /** A line break or backslash inside a value must not split the line. */
    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "");
    }

    static String unescape(String s) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            final char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                final char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n);
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }

    private static Decoded fail(String key) {
        return new Decoded(Map.of(), key);
    }
}
