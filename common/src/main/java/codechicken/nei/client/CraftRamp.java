package codechicken.nei.client;

import java.util.Objects;

/**
 * The speed ramp of autocrafting (GTNH's {@code CraftRampThrottle}, #987). The craft rate follows a logistic curve from
 * {@link #START_RATE} to {@link #MAX_RATE} crafts a second, and the crafts it earns pile up until a batch takes them.
 * Switching to another recipe halves the rate. No game classes, so a unit test can run it.
 */
public final class CraftRamp {

    public static final double START_RATE = 8D;
    /** Logistic growth rate, per second. */
    public static final double GROWTH = 1D;
    public static final double MAX_RATE = 256D;
    /** The most crafts a batch takes at once, also what a long pause can pile up. */
    public static final int MAX_BATCH = 64;

    private Object recipe;
    private double rate = START_RATE;
    private double accumulated;
    private long last = Long.MIN_VALUE;

    /** The recipe the next crafts belong to; a change of recipe halves the rate (not below the start rate). */
    public void recipe(Object id) {
        if (recipe != null && !Objects.equals(recipe, id)) rate = Math.max(START_RATE, rate / 2);
        recipe = id;
    }

    /** How many crafts the ramp has earned by {@code nowNanos}, at most {@link #MAX_BATCH}. The first call earns none. */
    public int available(long nowNanos) {
        if (last == Long.MIN_VALUE) {
            last = nowNanos;
            return 0;
        }
        final double seconds = Math.max(0, (nowNanos - last) / 1e9);
        last = nowNanos;
        accumulated = Math.min(MAX_BATCH, accumulated + rate * seconds);
        rate = MAX_RATE / (1 + (MAX_RATE / rate - 1) * Math.exp(-GROWTH * seconds));
        return (int) Math.floor(accumulated);
    }

    /** A batch of {@code crafts} used some of what {@link #available} gave. */
    public void spend(int crafts) {
        accumulated = Math.max(0, accumulated - crafts);
    }

    public double rate() {
        return rate;
    }
}
