package codechicken.nei.unittest;

import java.util.Optional;

import codechicken.nei.item.TextHistory;

/** The search box history: Up goes to older searches, Down to newer ones. */
final class TextHistoryTest {

    private TextHistoryTest() {}

    static void run(Check c) {
        final TextHistory h = new TextHistory();
        c.isFalse("empty text is not kept", h.add(""));
        c.isTrue("text is kept", h.add("a"));
        h.add("b");
        h.add("c");

        c.eq("up from the newest goes to the one before", Optional.of("b"), h.previous("c"));
        c.eq("up again goes further back", Optional.of("a"), h.previous("b"));
        c.eq("up from the oldest goes nowhere", Optional.empty(), h.previous("a"));
        c.eq("down from the oldest goes to the next", Optional.of("b"), h.next("a"));
        c.eq("down past the newest gives the empty text", Optional.of(""), h.next("c"));
        c.eq("down from a text not in the history goes nowhere", Optional.empty(), h.next("zzz"));

        h.add("a");
        c.eq("a repeated text moves to the newest place", Optional.of("c"), h.previous("a"));

        final TextHistory fresh = new TextHistory();
        fresh.add("x");
        fresh.add("y");
        c.eq("up from a text not in the history adds it and goes back one", Optional.of("y"),
                fresh.previous("zz"));
        c.eq("down brings the added text back", Optional.of("zz"), fresh.next("y"));

        c.eq("up on an empty history goes nowhere", Optional.empty(), new TextHistory().previous(""));

        final TextHistory full = new TextHistory();
        for (int i = 0; i <= 100; i++) full.add("s" + i);
        c.eq("history keeps 100: the oldest is gone", Optional.empty(), full.previous("s1"));
        c.eq("history keeps 100: the second oldest is there", Optional.of("s1"), full.previous("s2"));
        c.eq("history keeps 100: the dropped text is not found", Optional.empty(), full.next("s0"));
    }
}
