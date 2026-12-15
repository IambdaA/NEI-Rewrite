package codechicken.nei.unittest;

import codechicken.nei.client.CraftRamp;

/** The autocraft speed ramp: slow start, easing near the cap, halving on a recipe change. */
final class CraftRampTest {

    private CraftRampTest() {}

    static void run(Check c) {
        final long ms = 1_000_000L;
        CraftRamp r = new CraftRamp();
        r.recipe("a");
        c.eq("the first call earns nothing", 0, r.available(0));
        int first = 0;
        long t = 0;
        for (int i = 0; i < 10; i++) {
            t += 100 * ms;
            final int n = r.available(t);
            c.eq("at most 2 crafts per 100 ms in the first second", true, n <= 2);
            first += n;
            r.spend(n);
        }
        c.eq("the first second makes a handful of crafts", true, first >= 8 && first <= 14);
        for (int i = 0; i < 1000; i++) {
            t += 100 * ms;
            r.spend(r.available(t));
        }
        c.eq("the rate reaches the cap", true, r.rate() > 255.9);
        t += 100 * ms;
        final int capped = r.available(t);
        c.eq("a tick at the cap earns 25 or 26 crafts", true, capped >= 25 && capped <= 26);
        r.spend(capped);
        r.recipe("b");
        c.eq("a recipe change halves the rate", true, Math.abs(r.rate() - 128) < 0.5);
        c.eq("the same recipe keeps the rate", true, Math.abs(rateAfterSame(r) - 128) < 1);
        t += 20_000 * ms;
        c.eq("a long pause earns one batch at most", CraftRamp.MAX_BATCH, r.available(t));
    }

    private static double rateAfterSame(CraftRamp r) {
        r.recipe("b");
        return r.rate();
    }
}
