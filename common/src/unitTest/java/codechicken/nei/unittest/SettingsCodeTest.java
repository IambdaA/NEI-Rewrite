package codechicken.nei.unittest;

import codechicken.nei.SettingsCode;
import java.util.ArrayList;
import java.util.List;

/** The settings code: round trip, damage, other mod's prefix, newer format, unknown names, odd values. */
final class SettingsCodeTest {

    private SettingsCodeTest() {}

    private static final class S implements SettingsCode.Setting {

        final String key;
        String value;
        final int max;

        S(String key, String value, int max) {
            this.key = key;
            this.value = value;
            this.max = max;
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public String text() {
            return value;
        }

        @Override
        public boolean accept(String text) {
            if (max > 0) {
                value = String.valueOf(Math.min(max, Integer.parseInt(text)));
                return true;
            }
            value = text;
            return true;
        }
    }

    static void run(Check c) {
        final List<S> a = new ArrayList<>(List.of(new S("x", "true", 0), new S("n", "7", 10), new S("cmd", "/a b\nc\\d", 0)));
        final String code = SettingsCode.encode(a);
        c.isTrue("prefix", code.startsWith("NEIR1-"));
        final List<S> b = new ArrayList<>(List.of(new S("x", "false", 0), new S("n", "1", 10), new S("cmd", "", 0), new S("other", "keep", 0)));
        final SettingsCode.Decoded d = SettingsCode.decode("  " + code.substring(0, 10) + "\n" + code.substring(10) + " ");
        c.isTrue("decodes with whitespace", d.ok());
        final SettingsCode.Outcome o = SettingsCode.apply(d.values(), b);
        c.eq("applied", 3, o.applied());
        c.eq("bool", "true", b.get(0).value);
        c.eq("int", "7", b.get(1).value);
        c.eq("string with newline and backslash", "/a b\nc\\d", b.get(2).value);
        c.eq("setting the code lacks is untouched", "keep", b.get(3).value);

        final List<S> fewer = new ArrayList<>(List.of(new S("x", "false", 0)));
        c.eq("unknown names skipped", 2, SettingsCode.apply(d.values(), fewer).skipped());
        final List<S> clamp = new ArrayList<>(List.of(new S("n", "1", 3)));
        SettingsCode.apply(d.values(), clamp);
        c.eq("out of range moved in", "3", clamp.get(0).value);

        c.eq("garbage", "nei.settings.code.bad", SettingsCode.decode("hello").error());
        c.eq("null", "nei.settings.code.bad", SettingsCode.decode(null).error());
        c.eq("cut short", "nei.settings.code.damaged", SettingsCode.decode(code.substring(0, code.length() - 3) + "000").error());
        c.eq("other mod", "nei.settings.code.other_mod", SettingsCode.decode("NEIA1-eD0x-1").error());
        c.eq("newer format", "nei.settings.code.newer", SettingsCode.decode("NEIR2-eD0x-1").error());
        // a code saved from this release must keep applying
        final SettingsCode.Decoded saved = SettingsCode.decode("NEIR1-eD10cnVlCm49Nwo-" + Long.toHexString(crc("x=true\nn=7\n")));
        c.isTrue("saved code decodes", saved.ok());
        c.eq("saved code values", "7", saved.values().get("n"));
    }

    private static long crc(String s) {
        final java.util.zip.CRC32 k = new java.util.zip.CRC32();
        k.update(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return k.getValue();
    }
}
