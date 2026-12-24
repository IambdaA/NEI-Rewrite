package codechicken.nei.jei;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Does a long job in parts on several threads and gives the results back in the order of the parts. */
public final class PartsInOrder {

    private PartsInOrder() {}

    /** One part of the job: the indices from {@code from} (included) to {@code to} (excluded). */
    public interface Part<R> {

        R make(int from, int to) throws Throwable;
    }

    /**
     * The results for 0 to {@code count - 1} in steps of {@code step}, or null when a part threw or this thread was
     * interrupted: the caller then does the whole job its own way. This thread works on the parts too, next to
     * {@code threads - 1} others, and returns when all of them have stopped.
     */
    public static <R> List<R> run(String name, int count, int step, int threads, Part<R> part) {
        final int parts = (count + step - 1) / step;
        @SuppressWarnings("unchecked")
        final R[] results = (R[]) new Object[parts];
        final AtomicInteger next = new AtomicInteger();
        final AtomicInteger made = new AtomicInteger();
        final Runnable work = () -> {
            for (int i = next.getAndIncrement(); i < parts; i = next.getAndIncrement()) {
                try {
                    results[i] = part.make(i * step, Math.min(count, (i + 1) * step));
                } catch (Throwable e) {
                    next.set(parts); // nobody starts another part; the caller meets the same error on its own thread
                    return;
                }
                made.incrementAndGet();
            }
        };
        final List<Thread> others = new ArrayList<>();
        for (int t = 1; t < Math.min(threads, parts); t++) {
            final Thread thread = new Thread(work, name + " " + t);
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            thread.setContextClassLoader(Thread.currentThread().getContextClassLoader());
            try {
                thread.start();
            } catch (OutOfMemoryError e) {
                break; // the system gives no more threads: those that run do the job
            }
            others.add(thread);
        }
        boolean interrupted = false;
        try {
            work.run();
        } finally {
            for (Thread thread : others) {
                while (true) {
                    try {
                        thread.join(); // also makes what it wrote to results visible here
                        break;
                    } catch (InterruptedException e) {
                        interrupted = true;
                        next.set(parts);
                    }
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        if (made.get() != parts) return null;
        final List<R> out = new ArrayList<>(parts);
        for (R result : results) out.add(result);
        return out;
    }
}
