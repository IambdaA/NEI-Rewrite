package codechicken.nei.client;

import codechicken.nei.net.CraftPackets.CraftResult;

/** The client end of server-side autocrafting: the server's answer waits here until {@link AutoCraft} takes it on its tick. */
public final class ServerCraft {

    private static volatile CraftResult last;
    /** For the test driver: requests sent, answers got, crafts the server made, and the last answer's reason. */
    public static volatile int sent, answers, made;
    public static volatile String lastReason = "none";

    private ServerCraft() {}

    /** Called on the client thread by the packet handler. */
    public static void onResult(CraftResult result) {
        last = result;
        answers++;
        made += result.crafted();
        lastReason = result.reason().name();
    }

    /** The answer to request {@code id}, once; answers to older requests are dropped. */
    static CraftResult take(int id) {
        final CraftResult result = last;
        if (result == null || result.requestId() != id) return null;
        last = null;
        return result;
    }

    /** For the test driver: the counters back to zero. */
    public static void reset() {
        sent = 0;
        answers = 0;
        made = 0;
        lastReason = "none";
    }

    static void clear() {
        last = null;
    }
}
