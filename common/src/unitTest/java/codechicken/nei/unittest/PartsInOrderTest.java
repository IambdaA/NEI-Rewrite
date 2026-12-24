package codechicken.nei.unittest;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import codechicken.nei.jei.PartsInOrder;

/** A job done in parts on several threads: every index once, results in order, null when a part fails. */
final class PartsInOrderTest {

    private PartsInOrderTest() {}

    private static List<Integer> flat(List<List<Integer>> parts) {
        final List<Integer> out = new ArrayList<>();
        for (List<Integer> part : parts) out.addAll(part);
        return out;
    }

    private static List<Integer> upTo(int count) {
        final List<Integer> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(i);
        return out;
    }

    static void run(Check c) {
        for (int count : new int[] { 0, 1, 15, 16, 17, 1000 }) {
            for (int threads : new int[] { 1, 2, 8 }) {
                final List<List<Integer>> parts = PartsInOrder.run("test", count, 16, threads, (from, to) -> {
                    final List<Integer> part = new ArrayList<>();
                    for (int i = from; i < to; i++) {
                        part.add(i);
                        if (i % 97 == 0) Thread.sleep(1); // parts end in another order than they start
                    }
                    return part;
                });
                c.eq(count + " in steps of 16 on " + threads + " threads", upTo(count), flat(parts));
            }
        }

        final Set<Thread> seen = ConcurrentHashMap.newKeySet();
        final CountDownLatch four = new CountDownLatch(4);
        final List<Boolean> met = PartsInOrder.run("test", 4, 1, 4, (from, to) -> {
            seen.add(Thread.currentThread());
            four.countDown();
            return four.await(10, TimeUnit.SECONDS);
        });
        c.eq("four parts run at the same time on four threads", List.of(true, true, true, true), met);
        c.eq("threads used", 4, seen.size());
        c.isTrue("the calling thread works too", seen.contains(Thread.currentThread()));
        c.isTrue("no thread is left running", seen.stream().noneMatch(t -> t != Thread.currentThread() && t.isAlive()));

        c.isTrue("a part that throws gives null", PartsInOrder.run("test", 100, 1, 4, (from, to) -> {
            if (from == 50) throw new IllegalStateException("part 50");
            return from;
        }) == null);
        c.isTrue("an error gives null too", PartsInOrder.run("test", 100, 1, 4, (from, to) -> {
            if (from == 99) throw new NoClassDefFoundError("part 99");
            return from;
        }) == null);

        final boolean[] stopped = new boolean[1];
        final Thread caller = new Thread(() -> {
            stopped[0] = PartsInOrder.run("test", 1000, 1, 4, (from, to) -> {
                Thread.sleep(20);
                return from;
            }) == null;
        });
        caller.start();
        try {
            Thread.sleep(100);
            caller.interrupt();
            caller.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        c.isTrue("an interrupted caller gets null soon", !caller.isAlive() && stopped[0]);
    }
}
