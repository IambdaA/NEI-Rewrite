package codechicken.nei.unittest;

import java.util.List;

import codechicken.nei.net.CraftLimit;
import codechicken.nei.net.CraftPackets.Reason;
import codechicken.nei.net.ServerConfig;

/** Server-side autocrafting: the rate limit, the time limit's file and the wire order of the reasons. */
final class CraftServerTest {

    private CraftServerTest() {}

    static void run(Check c) {
        rateLimit(c);
        config(c);
        reasons(c);
    }

    private static void rateLimit(Check c) {
        long[] state = CraftLimit.fresh(100);
        c.eq("the first request of a tick runs", true, CraftLimit.allow(state, 100));
        c.eq("a second request in the same tick is refused", false, CraftLimit.allow(state, 100));
        c.eq("the next tick runs", true, CraftLimit.allow(state, 101));
        int ran = 2;
        for (long t = 102; t < 120; t++) if (CraftLimit.allow(state, t)) ran++;
        c.eq("one request per tick for a second: 20 ticks, 20 requests", 20, ran);
        c.eq("a new second starts again", true, CraftLimit.allow(state, 125));
        // 40 per second cannot be reached with one per tick; a state that already used the quota is refused
        long[] full = new long[] { 50, 40, CraftLimit.PER_SECOND };
        c.eq("the quota of the second is used up", false, CraftLimit.allow(full, 55));
        c.eq("a tick counter that went back starts fresh", true, CraftLimit.allow(full, 5));
    }

    private static void config(Check c) {
        c.eq("no line: no limit", 0, ServerConfig.parse(List.of("# a comment")));
        c.eq("a value", 25, ServerConfig.parse(List.of("# c", "autocraftMillisPerTick = 25")));
        c.eq("a value over the range is cut", 1000, ServerConfig.parse(List.of("autocraftMillisPerTick = 5000")));
        c.eq("a negative value is cut", 0, ServerConfig.parse(List.of("autocraftMillisPerTick = -4")));
        c.eq("an invalid value is no limit", 0, ServerConfig.parse(List.of("autocraftMillisPerTick = fast")));
        c.eq("another key is not the limit", 0, ServerConfig.parse(List.of("other = 9")));
    }

    private static void reasons(Check c) {
        c.eq("the reasons keep their wire order", "DONE,MISSING_INGREDIENT,RESULT_CHANGED,INVENTORY_FULL,UNSUPPORTED_MENU,BAD_RECIPE,BUSY,ERROR",
                String.join(",", java.util.Arrays.stream(Reason.values()).map(Enum::name).toList()));
    }
}
