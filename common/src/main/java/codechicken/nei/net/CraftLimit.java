package codechicken.nei.net;

/** The rate limit of craft requests: per player at most one per tick and {@link #PER_SECOND} per second. Plain Java. */
public final class CraftLimit {

    public static final int PER_SECOND = 40;

    private CraftLimit() {}

    /** A fresh state: last tick with a request, first tick of the current second, requests in it. */
    public static long[] fresh(long tick) {
        return new long[] { -1, tick, 0 };
    }

    /** Counts a request at {@code tick} and says whether it may run; {@code state} is changed. */
    public static boolean allow(long[] state, long tick) {
        // a tick counter that went back belongs to another server run
        if (tick < state[0] || tick < state[1] || tick - state[1] >= 20) {
            state[0] = -1;
            state[1] = tick;
            state[2] = 0;
        }
        if (state[0] == tick || state[2] >= PER_SECOND) return false;
        state[0] = tick;
        state[2]++;
        return true;
    }
}
