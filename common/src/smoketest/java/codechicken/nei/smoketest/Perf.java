package codechicken.nei.smoketest;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * The {@code perf} commands: each measurement prints {@code PERF <name> <value> <unit>} and adds that line to
 * {@code nei-smoketest/perf.txt}, which tools/prism-tests/perf-compare.py checks against a baseline. Lower is better for
 * every metric. NEI is called by reflection, like the driver's other calls.
 * <p>Frame times are sampled once per tick (the last frame's render time): {@code perf frames 300} takes three windows
 * of 300 frames (45 s) and reports the median of the windows' averages and of their 99th percentiles, so one stall
 * doesn't decide the result.
 */
final class Perf {

    private static final long SEARCH_TIMEOUT_NS = 10_000_000_000L;
    private static final long INDEX_TIMEOUT_NS = 120_000_000_000L;

    private final Path file;
    private final Consumer<String> report;
    private final Supplier<Screen> screen;

    // perf frames: one frame time per tick
    private long[] frames;
    private int frameCount, settle;
    private boolean oldVsync;
    private int oldLimit;

    // perf index: rebuilds left, the current one's start, the watcher's finish time (0 while building)
    private int rebuildsLeft;
    private long rebuildStart;
    private volatile long rebuildEnd;
    private final List<Long> rebuilds = new ArrayList<>();

    // perf join: the window from the player joining the world to the recipe viewer being ready (+5 s), measured by
    // observe() on every tick; tick gaps over 100 ms are main-thread stalls
    private boolean joinOn, joinDone, joinWanted;
    private long joinStart, joinEnd, lastTick, maxGap, stallSum;

    // perf index with EMI: EmiReloadManager.reload() rebuilds everything; the watcher notes when it is loaded again
    private boolean emiReload;

    Perf(Path dir, Consumer<String> report, Supplier<Screen> screen) {
        this.file = dir.resolve("perf.txt");
        this.report = report;
        this.screen = screen;
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
        }
    }

    /** True while a measurement spans several ticks; the driver runs no command meanwhile. */
    boolean busy() {
        return frames != null || rebuildsLeft > 0 || joinWanted;
    }

    void start(String[] a, Minecraft mc) throws Exception {
        switch (a[1]) {
            case "frames" -> { // perf frames <ticks per window>
                // vsync and the frame cap off while sampling: with vsync on, some GL drivers wait inside the next
                // frame's draw calls, so the wait would count as render time (seen on 1.20.1)
                oldVsync = mc.options.enableVsync().get();
                oldLimit = mc.options.framerateLimit().get();
                mc.options.enableVsync().set(false);
                mc.options.framerateLimit().set(260); // 260 = unlimited
                frames = new long[3 * Integer.parseInt(a[2])];
                frameCount = 0;
                settle = 20;
            }
            case "search" -> {
                if (emi()) searchEmi();
                else search();
            }
            case "open" -> {
                if (emi()) openEmi(mc);
                else open();
            }
            case "focus" -> focus(a[2]); // perf focus <itemId>
            case "join" -> { // perf join: waits for the window observe() measures, then reports it
                joinWanted = true;
                if (joinDone) finishJoin();
            }
            case "counts" -> counts();
            case "index" -> { // perf index <rebuilds>
                emiReload = emi();
                if (!emiReload) jeiRead();
                rebuilds.clear();
                rebuildsLeft = Integer.parseInt(a[2]);
                rebuild();
            }
            case "heap" -> {
                System.gc();
                Thread.sleep(200);
                System.gc();
                final Runtime rt = Runtime.getRuntime();
                result("heap_used", (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0), "MB");
            }
            default -> throw new IllegalArgumentException("unknown perf command " + a[1]);
        }
    }

    void tick(Minecraft mc) throws Exception {
        if (joinWanted) {
            if (joinDone) finishJoin();
            return;
        }
        if (frames != null) {
            if (settle > 0) {
                settle--;
                return;
            }
            // getFrameTimeNs is the last frame's render time up to the buffer swap: the frame cap and vsync wait are not in it
            frames[frameCount++] = mc.getFrameTimeNs();
            if (frameCount == frames.length) {
                final long[] f = frames;
                frames = null;
                mc.options.enableVsync().set(oldVsync);
                mc.options.framerateLimit().set(oldLimit);
                final int n = f.length / 3;
                final List<Long> avg = new ArrayList<>(), p99 = new ArrayList<>();
                for (int w = 0; w < 3; w++) {
                    final long[] win = Arrays.copyOfRange(f, w * n, (w + 1) * n);
                    Arrays.sort(win);
                    avg.add((long) Arrays.stream(win).average().orElse(0));
                    p99.add(win[Math.min(n - 1, (int) Math.ceil(n * 0.99) - 1)]);
                }
                result("frame_avg", median(avg) / 1e6, "ms");
                result("frame_p99", median(p99) / 1e6, "ms");
            }
            return;
        }
        if (rebuildsLeft > 0) {
            final long end = rebuildEnd;
            if (end == 0) {
                if (System.nanoTime() - rebuildStart > INDEX_TIMEOUT_NS) {
                    rebuildsLeft = 0;
                    throw new IllegalStateException("recipe index not rebuilt after 120 s");
                }
                return;
            }
            rebuilds.add(end - rebuildStart);
            if (--rebuildsLeft > 0) rebuild();
            else result(emiReload ? "emi_reload" : "index_build", median(rebuilds) / 1e6, "ms");
        }
    }

    /** Drops NEI's recipe index; it is built again from the next tick. A watcher thread notes when it is ready. */
    private void rebuild() throws Exception {
        if (emiReload) {
            rebuildEmi();
            return;
        }
        final Class<?> index = Class.forName("codechicken.nei.recipe.RecipeIndex");
        final Method ready = index.getMethod("ready");
        rebuildEnd = 0;
        rebuildStart = System.nanoTime();
        index.getMethod("invalidate").invoke(null);
        final Thread watcher = new Thread(() -> {
            try {
                while (!(Boolean) ready.invoke(null)) {
                    if (System.nanoTime() - rebuildStart > INDEX_TIMEOUT_NS) return;
                    Thread.sleep(1);
                }
                rebuildEnd = System.nanoTime();
            } catch (ReflectiveOperationException | InterruptedException ignored) {
            }
        }, "NEI perf index watcher");
        watcher.setDaemon(true);
        watcher.start();
    }

    /** The time of NEI's read of JEI's recipes at world load, from its own log line (the rebuilds reuse that read). */
    private void jeiRead() throws IOException {
        final Path log = Path.of("logs", "latest.log");
        if (!Files.exists(log)) return;
        final java.util.regex.Pattern line = java.util.regex.Pattern.compile("NEI read \\d+ recipes in \\d+ categories from JEI in (\\d+) ms");
        String ms = null;
        try (var lines = Files.lines(log, java.nio.charset.StandardCharsets.ISO_8859_1)) {
            for (String l : (Iterable<String>) lines::iterator) {
                final var m = line.matcher(l);
                if (m.find()) ms = m.group(1);
            }
        }
        if (ms != null) result("jei_read", Double.parseDouble(ms), "ms");
    }

    /** Five fixed searches, each the median of 5: from updateFilter to the filtered list being replaced. */
    private void search() throws Exception {
        final Class<?> list = Class.forName("codechicken.nei.ItemList");
        final Method update = list.getMethod("updateFilter", String.class);
        final Method filtered = list.getMethod("getFiltered");
        // make every tooltip's search text now, so #diamond times the search and not the preparing
        Method prepare = null;
        for (Object e : (List<?>) list.getMethod("all").invoke(null)) {
            if (prepare == null) prepare = e.getClass().getMethod("prepareTooltip");
            prepare.invoke(e);
        }
        final String[][] queries = {
                { "search_name", "iron" },
                { "search_mod", "@minecraft" },
                { "search_tag", "$minecraft:logs" },
                { "search_tooltip", "#diamond" },
                { "search_regex", "iron.*ingot" } };
        for (int pass = 0; pass < 2; pass++) for (String[] q : queries) {
            final List<Long> times = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                final Object before = filtered.invoke(null);
                final long start = System.nanoTime();
                update.invoke(null, q[1]);
                while (filtered.invoke(null) == before) {
                    if (System.nanoTime() - start > SEARCH_TIMEOUT_NS) throw new IllegalStateException("search '" + q[1] + "' took over 10 s");
                    Thread.onSpinWait();
                }
                times.add(System.nanoTime() - start);
            }
            if (pass == 1) result(q[0], median(times) / 1e6, "ms"); // the first pass only warms the search up
        }
    }

    /** Opens the uses of the iron ingot 5 times (a new recipe window each time) and keeps the median. */
    private void open() throws Exception {
        final Class<?> events = Class.forName("codechicken.nei.client.NEIClientEvents");
        final Method open = events.getDeclaredMethod("openRecipes", Screen.class, Item.class, boolean.class);
        open.setAccessible(true);
        final Field overlay = events.getDeclaredField("overlay");
        overlay.setAccessible(true);
        final Screen s = screen.get();
        if (s == null) throw new IllegalStateException("perf open needs an open screen");
        final List<Long> times = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            overlay.set(null, null);
            final long start = System.nanoTime();
            open.invoke(null, s, Items.IRON_INGOT, true);
            times.add(System.nanoTime() - start);
            if (overlay.get(null) == null) throw new IllegalStateException("no recipe window opened for the iron ingot's uses");
        }
        result("recipe_open", median(times) / 1e6, "ms");
    }


    /**
     * perf focus <itemId>: how long the lookups of the item take that go to JEI with a focus (its recipes, then its uses),
     * the first time each: what the client thread waits for when the item's recipes are opened.
     */
    private void focus(String itemId) throws Exception {
        final Object entry = Class.forName("codechicken.nei.ItemList").getMethod("find", String.class).invoke(null, itemId);
        if (entry == null) throw new IllegalStateException("no item " + itemId);
        final Object stack = entry.getClass().getField("stack").get(entry);
        final Method find = Class.forName("codechicken.nei.recipe.FocusRecipes")
                .getMethod("find", net.minecraft.world.item.ItemStack.class, boolean.class, boolean.class);
        long start = System.nanoTime();
        final int recipes = ((List<?>) find.invoke(null, stack, false, false)).size();
        result("focus_recipes", (System.nanoTime() - start) / 1e6, "ms");
        start = System.nanoTime();
        final int uses = ((List<?>) find.invoke(null, stack, true, true)).size();
        result("focus_uses", (System.nanoTime() - start) / 1e6, "ms");
        report.accept("PERFINFO focus " + itemId + ": " + recipes + " recipes and " + uses + " uses only JEI's focus lookup gives");
    }

    private static boolean emi() {
        try {
            Class.forName("dev.emi.emi.search.EmiSearch");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** False in a run with JEI alone (NO_NEI=1 of prism-run.sh): then JEI's runtime is what the join measurement waits for. */
    private static boolean nei() {
        try {
            Class.forName("codechicken.nei.recipe.RecipeIndex", false, Perf.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** Called at the start of every client tick (by the driver). */
    void observe(Minecraft mc) {
        final long now = System.nanoTime();
        if (!joinOn && !joinDone) {
            if (mc.level != null && mc.player != null) {
                joinOn = true;
                joinStart = lastTick = now;
                report.accept("PLAYER_IN"); // the log's time stamps: tools/load-bench/report.py
            }
            return;
        }
        if (!joinOn) return;
        final long gap = now - lastTick;
        lastTick = now;
        maxGap = Math.max(maxGap, gap);
        if (gap > 100_000_000L) stallSum += gap - 50_000_000L;
        if (joinEnd == 0 && viewerReady()) {
            joinEnd = now;
            report.accept("VIEWER_READY");
        }
        if (joinEnd != 0 && now - joinEnd > 5_000_000_000L) {
            joinOn = false;
            joinDone = true;
        }
    }

    private static boolean viewerReady() {
        try {
            if (emi()) return (Boolean) Class.forName("dev.emi.emi.runtime.EmiReloadManager").getMethod("isLoaded").invoke(null);
            if (!nei()) return Class.forName("mezz.jei.common.Internal").getMethod("getOptionalJeiRuntime").invoke(null) instanceof java.util.Optional<?> o && o.isPresent();
            return (Boolean) Class.forName("codechicken.nei.recipe.RecipeIndex").getMethod("ready").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private void finishJoin() {
        joinWanted = false;
        result("join_ready", (joinEnd - joinStart) / 1e6, "ms");
        result("join_stall_max", Math.max(0, maxGap - 50_000_000L) / 1e6, "ms");
        result("join_stall_total", stallSum / 1e6, "ms");
    }

    private void counts() throws Exception {
        if (emi()) {
            final Class<?> api = Class.forName("dev.emi.emi.api.EmiApi");
            final Object manager = api.getMethod("getRecipeManager").invoke(null);
            report.accept("COUNT items " + ((List<?>) api.getMethod("getIndexStacks").invoke(null)).size());
            report.accept("COUNT recipes " + ((List<?>) Class.forName("dev.emi.emi.api.recipe.EmiRecipeManager").getMethod("getRecipes").invoke(manager)).size());
        } else {
            report.accept("COUNT items " + ((List<?>) Class.forName("codechicken.nei.ItemList").getMethod("all").invoke(null)).size());
            report.accept("COUNT recipes " + Class.forName("codechicken.nei.recipe.RecipeIndex").getMethod("totalViews").invoke(null));
        }
    }

    private void rebuildEmi() throws Exception {
        final Class<?> manager = Class.forName("dev.emi.emi.runtime.EmiReloadManager");
        final Method loaded = manager.getMethod("isLoaded");
        rebuildEnd = 0;
        rebuildStart = System.nanoTime();
        manager.getMethod("reload").invoke(null);
        final Thread watcher = new Thread(() -> {
            try {
                Thread.sleep(20);
                while (!(Boolean) loaded.invoke(null)) {
                    if (System.nanoTime() - rebuildStart > INDEX_TIMEOUT_NS) return;
                    Thread.sleep(1);
                }
                rebuildEnd = System.nanoTime();
            } catch (ReflectiveOperationException | InterruptedException ignored) {
            }
        }, "EMI perf reload watcher");
        watcher.setDaemon(true);
        watcher.start();
    }

    /** The same five searches through EMI: EmiSearch.search starts a worker thread that replaces EmiSearch.stacks. */
    private void searchEmi() throws Exception {
        final Class<?> search = Class.forName("dev.emi.emi.search.EmiSearch");
        final Method start = search.getMethod("search", String.class);
        final Field stacks = search.getField("stacks");
        final String[][] queries = {
                { "search_name", "iron" },
                { "search_mod", "@minecraft" },
                { "search_tag", "#minecraft:logs" },
                { "search_tooltip", "$diamond" },
                { "search_regex", "/iron.*ingot/" } };
        for (int pass = 0; pass < 2; pass++) for (String[] q : queries) {
            final List<Long> times = new ArrayList<>();
            int size = 0;
            for (int i = 0; i < 5; i++) {
                final Object before = stacks.get(null);
                final long t0 = System.nanoTime();
                start.invoke(null, q[1]);
                while (stacks.get(null) == before) {
                    if (System.nanoTime() - t0 > SEARCH_TIMEOUT_NS) throw new IllegalStateException("EMI search '" + q[1] + "' took over 10 s");
                    Thread.onSpinWait();
                }
                times.add(System.nanoTime() - t0);
                size = ((List<?>) stacks.get(null)).size();
            }
            if (pass == 1) {
                result(q[0], median(times) / 1e6, "ms");
                report.accept("COUNT " + q[0] + " results " + size);
            }
        }
        start.invoke(null, ""); // an empty query puts the whole list back
    }

    /** Opens the uses of the iron ingot 5 times through EMI's own API and keeps the median of the calls. */
    private void openEmi(Minecraft mc) throws Exception {
        final Class<?> api = Class.forName("dev.emi.emi.api.EmiApi");
        final Class<?> stackClass = Class.forName("dev.emi.emi.api.stack.EmiStack");
        // found by parameter type: Fabric's runtime names differ from the names this code is compiled with
        Method of = null;
        for (Method m : stackClass.getMethods()) {
            if (m.getName().equals("of") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(Items.IRON_INGOT)) of = m;
        }
        if (of == null) throw new IllegalStateException("no EmiStack.of(Item)");
        final Object ingot = of.invoke(null, Items.IRON_INGOT);
        final Method uses = api.getMethod("displayUses", Class.forName("dev.emi.emi.api.stack.EmiIngredient"));
        final Screen s = screen.get();
        if (s == null) throw new IllegalStateException("perf open needs an open screen");
        final List<Long> times = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            mc.gui.setScreen(s);
            final long start = System.nanoTime();
            uses.invoke(null, ingot);
            times.add(System.nanoTime() - start);
            final Screen now = screen.get();
            if (now == null || !now.getClass().getName().contains("RecipeScreen")) throw new IllegalStateException("EMI opened no recipe screen for the iron ingot's uses");
        }
        result("recipe_open", median(times) / 1e6, "ms");
    }

    private static double median(List<Long> values) {
        final long[] v = values.stream().mapToLong(Long::longValue).sorted().toArray();
        return v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2.0;
    }

    private void result(String name, double value, String unit) {
        final String line = String.format(Locale.ROOT, "PERF %s %.2f %s", name, value, unit);
        report.accept(line);
        try {
            Files.writeString(file, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }
}
