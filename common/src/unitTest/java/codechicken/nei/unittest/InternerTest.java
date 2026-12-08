package codechicken.nei.unittest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import codechicken.nei.recipe.Interner;

/** The stack and option-list sharing of a JEI read: equal keys give one value, the same values in order give one list. */
final class InternerTest {

    private InternerTest() {}

    /** A stand-in for a stack: a new object per call, like a copy. */
    private static final class Thing {

        final String name;

        Thing(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static void run(Check c) {
        final Interner<Thing> in = new Interner<>();
        final AtomicInteger made = new AtomicInteger();

        final Thing plate1 = in.value("plate x1", () -> { made.incrementAndGet(); return new Thing("plate"); });
        final Thing plate1Again = in.value("plate x1", () -> { made.incrementAndGet(); return new Thing("plate"); });
        final Thing plate2 = in.value("plate x2", () -> { made.incrementAndGet(); return new Thing("plate"); });
        c.isTrue("same key gives the same object", plate1 == plate1Again);
        c.isTrue("another key gives another object", plate1 != plate2);
        c.eq("a value is made once per key", 2, made.get());
        c.eq("values kept", 2, in.values());

        final Thing ingot = in.value("ingot", () -> new Thing("ingot"));
        final List<Thing> tagA = in.list(new ArrayList<>(List.of(plate1, ingot)));
        final List<Thing> tagB = in.list(List.of(plate1Again, ingot));
        c.isTrue("the same values in the same order give one list", tagA == tagB);
        c.isTrue("another order gives another list", in.list(List.of(ingot, plate1)) != tagA);
        c.isTrue("an equal-looking but different object gives another list",
                in.list(List.of(new Thing("plate"), ingot)) != tagA);
        c.isTrue("a shorter list is another list", in.list(List.of(plate1)) != tagA);
        c.eq("lists kept", 4, in.lists());
        c.eq("an empty list stays empty and is not kept", 0, in.list(List.of()).size());
        c.eq("lists kept after the empty one", 4, in.lists());

        boolean immutable = false;
        try {
            tagA.add(ingot);
        } catch (UnsupportedOperationException e) {
            immutable = true;
        }
        c.isTrue("a shared list can't be changed", immutable);

        final List<Thing> source = new ArrayList<>(List.of(plate2, ingot));
        final List<Thing> shared = in.list(source);
        source.set(0, ingot);
        c.eq("changing the caller's list afterwards doesn't change the shared one", "plate", shared.get(0).name);

        // several threads asking for the same key get one object
        final Interner<Thing> parallel = new Interner<>();
        final List<Thing> got = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            final Thread thread = new Thread(() -> {
                for (int i = 0; i < 1000; i++) got.add(parallel.value("k" + (i % 10), () -> new Thing("x")));
            });
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        c.eq("8 threads, 10 keys: 10 values", 10, parallel.values());
        final java.util.Set<Thing> distinct = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        distinct.addAll(got);
        c.eq("8 threads, 10 keys: 10 distinct objects handed out", 10, distinct.size());
    }
}
