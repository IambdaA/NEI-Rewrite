package codechicken.nei.smoketest;

import com.mojang.blaze3d.platform.Window;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * NEI Rewrite's test driver, loader-neutral half (26.x). Never shipped with the mod: the Fabric dev run ("smokeTest") and the
 * loader modules' smoketest jars (for test copies of Prism instances) wrap it in a small entry class.
 *
 * <p>Runs the commands of {@code -Dnei.smoketest.script} or {@code <game dir>/nei-smoketest/script.txt}, then lines appended
 * to {@code nei-smoketest/commands.txt} while the game runs. Results go to {@code nei-smoketest/out.log} and the game log
 * with the prefix {@code [NEI-SMOKE]}. Coordinates are GUI-scaled, like a screen's mouse coordinates. See smoketest/README.md.
 */
public final class SmokeCore {

    private static final Logger LOG = LoggerFactory.getLogger("NEI-SMOKE");
    private static final String WORLD = "neitest";

    /** Keys held by {@code press}; vanilla's own key checks see them through InputConstantsMixin. */
    public static final java.util.Set<Integer> HELD = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static int[] FAKE_WIDGET;

    private final Deque<String> queue = new ArrayDeque<>();
    private Path dir, commands, out;
    private long commandsRead;
    private int waitTicks;
    private boolean holdForList = true;
    private int holdTicks;
    private int indexWaitTicks;

    /** RecipeIndex.ready(), read by reflection like the driver's other NEI calls; true where the method is missing. */
    private static boolean recipeIndexReady() {
        try {
            return (Boolean) Class.forName("codechicken.nei.recipe.RecipeIndex").getMethod("ready").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }
    /** ItemList.isLoaded(), by reflection; true where the method is missing. */
    private static boolean itemListLoaded() {
        try {
            return (Boolean) Class.forName("codechicken.nei.ItemList").getMethod("isLoaded").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }
    private boolean waitingForWorld, started;
    private int errors;
    private int passes, fails;
    /** Keys held by {@code press}: with Ctrl or Alt down a letter key types no character. */
    private final java.util.Set<Integer> down = new java.util.HashSet<>();
    private String section = "";
    private final Expect expect = new Expect(() -> Minecraft.getInstance().gui.screen());
    private int menuTicks;
    /** The last position the test moved the mouse to (GUI-scaled), put back before keys and screenshots: on Wayland the
     * real cursor cannot be moved, and its own events would otherwise move the game's mouse back between ticks. */
    /** The script's mouse in GUI units, for probes (26.4's mouse handler has no position getters). */
    static volatile double scriptX = -1, scriptY = -1;
    /** Frames kept by {@code snap}, as rows of pixels, and the result of the last {@code snapdiff}. */
    private final java.util.Map<String, int[][]> snaps = new java.util.concurrent.ConcurrentHashMap<>();
    static volatile int snapDiff = -1;
    /** What {@code clicktaken} found. */
    static volatile String clickTaken = "";

    private static int[][] pixels(com.mojang.blaze3d.platform.NativeImage image) {
        final int[][] rows = new int[image.getHeight()][image.getWidth()];
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < rows[y].length; x++) {
                rows[y][x] = image.getPixel(x, y);
            }
        }
        return rows;
    }
    private double lastX = -1, lastY = -1, lastRx = -1, lastRy = -1; // the script's mouse in GUI units and in window pixels
    private final Perf perf;
    private boolean missingStarted;

    public SmokeCore() {
        dir = Path.of("nei-smoketest").toAbsolutePath(); // the game directory is the working directory (Prism, dev runs)
        commands = dir.resolve("commands.txt");
        out = dir.resolve("out.log");
        try {
            Files.createDirectories(dir.resolve("shots"));
            Files.writeString(out, "");
            Files.writeString(commands, "");
            Path script = dir.resolve("script.txt");
            String prop = System.getProperty("nei.smoketest.script");
            if (prop != null && !prop.isBlank()) script = Path.of(prop);
            if (Files.exists(script)) queue.addAll(Files.readAllLines(script));
        } catch (IOException e) {
            throw new RuntimeException("NEI smoke test: cannot set up " + dir, e);
        }
        perf = new Perf(dir, this::report, () -> Minecraft.getInstance().gui.screen());
        report("driver loaded, commands file " + commands);
    }

    /** The stand-in for another mod's widget ({@code fakewidget}) to add to a container screen being set up, or null. */
    public net.minecraft.client.gui.components.Button fakeWidget(Screen screen) {
        int[] f = FAKE_WIDGET;
        if (f == null || !(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)) return null;
        return net.minecraft.client.gui.components.Button.builder(net.minecraft.network.chat.Component.literal("FAKE"),
                b -> report("fake widget clicked")).bounds(f[0], f[1], f[2], f[3]).build();
    }

    private int respawnTicks;

    /**
     * Respawns a dead player. No screen opens over the death screen, so one zombie failed every check after it, and the
     * world was saved with the dead player, which kept every later run waiting for its first screen to close.
     */
    private boolean respawning(Minecraft mc) {
        if (respawnTicks > 0) {
            respawnTicks--;
            return true;
        }
        if (mc.player == null || !mc.player.isDeadOrDying()) return false;
        report("DIED at " + mc.player.blockPosition().toShortString() + ", respawned");
        mc.player.respawn();
        respawnTicks = 40;
        return true;
    }

    /** Call at the end of every client tick. */
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        perf.observe(mc);
        // A late cursor event of the real X pointer (GLFW, gamescope) can put the game's mouse somewhere else after a move:
        // put it back before the frame, so NEI's hover sees where the script pointed. (1.21.1 and older have other
        // method names per loader, and 26.4's mouse handler has no position getters, so the move is repeated without looking.)
        if (started && lastX >= 0) {
            try {
                move(mc, lastX, lastY);
            } catch (ReflectiveOperationException e) {
                // the move command reports its own errors
            }
        }
        if (!started) {
            // a modpack may replace the title screen: any menu with no world, stable for 2 seconds
            if (!mc.isGameLoadFinished() || mc.level != null || mc.gui.screen() == null) {
                menuTicks = 0;
                return;
            }
            if (++menuTicks < 40) return;
            started = true;
            report("READY title screen (" + mc.gui.screen().getClass().getName() + ")");
        }
        pollCommandsFile();
        if (respawning(mc)) return;
        if (waitingForWorld) {
            if (mc.player == null || mc.level == null || mc.gui.screen() != null) return;
            waitingForWorld = false;
            waitTicks = 40; // let chunks and NEI's item list settle
            report("IN_WORLD " + WORLD);
            return;
        }
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }
        // A screen that shows the item panel makes the list in parts now, and the checks after it expect it made
        // (listhold off: the loading bar test).
        if (holdForList && !itemListLoaded() && mc.player != null && holdTicks++ < 6000) return;
        holdTicks = 0;
        if (perf.busy()) {
            try {
                perf.tick(mc);
            } catch (Throwable t) {
                errors++;
                report("ERROR in perf: " + t);
            }
            return;
        }
        // NEI builds its recipe index in the background once a world is open: no command runs until it is ready (at
        // most 3 minutes per wait). Without a world there is no index to wait for, so "world" runs at once.
        if (!queue.isEmpty() && mc.level != null && !recipeIndexReady()) {
            if (++indexWaitTicks == 3600) report("WARN recipe index still not ready after 3 minutes, going on");
            if (indexWaitTicks < 3600) return;
        } else {
            indexWaitTicks = 0;
        }
        // one command per tick so screens can open and lay out between steps
        while (!queue.isEmpty()) {
            String line = queue.poll().strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            try {
                run(mc, line);
            } catch (Throwable t) {
                errors++;
                StringWriter sw = new StringWriter();
                t.printStackTrace(new PrintWriter(sw));
                report("ERROR in '" + line + "': " + sw);
            }
            break;
        }
    }

    private void run(Minecraft mc, String line) throws Exception {
        String[] a = line.split("\\s+");
        Window w = mc.getWindow();
        if (lastX >= 0 && List.of("key", "press", "release", "type", "shot", "areas", "scroll").contains(a[0].toLowerCase(Locale.ROOT))) {
            move(mc, lastX, lastY);
        }
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "world" -> {
                if (mc.getLevelSource().levelExists(WORLD)) {
                    mc.createWorldOpenFlows().openWorld(WORLD, () -> mc.gui.setScreen(new TitleScreen()));
                } else {
                    LevelSettings settings = new LevelSettings(WORLD, GameType.CREATIVE,
                            LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(12345L, false, false),
                            WorldPresets::createNormalWorldDimensions, new TitleScreen());
                }
                waitingForWorld = true;
                report("opening world " + WORLD);
            }
            case "leave" -> { // leave: closes the world with whatever screen is open, as a server closing the connection does
                mc.level.disconnect(net.minecraft.network.chat.Component.literal("leave"));
                report("left the world");
            }
            case "wait" -> waitTicks = Integer.parseInt(a[1]);
            case "listhold" -> holdForList = !"off".equals(a[1]);
            case "inv" -> {
                mc.gui.setScreen(new InventoryScreen(mc.player));
                waitTicks = 5;
                report("opened inventory");
            }
            case "close" -> { // as Esc does: a container screen tells the server its menu closed
                if (mc.gui.screen() != null) mc.gui.screen().onClose();
                else mc.gui.setScreen(null);
                report("closed screen");
            }
            case "screen" -> {
                Screen s = mc.gui.screen();
                report("SCREEN " + (s == null ? "none" : s.getClass().getName()) + " gui=" + w.getGuiScaledWidth() + "x"
                        + w.getGuiScaledHeight() + " scale=" + w.getGuiScale());
            }
            case "carried" -> { // the cursor stack and the player's inventory item count, to check give / delete clicks
                int inv = 0;
                for (var st : mc.player.getInventory().getNonEquipmentItems()) inv += st.getCount();
                var carried = (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> cs
                        ? cs.getMenu() : mc.player.containerMenu).getCarried(); // 1.20.1's creative screen has its own menu
                report("CARRIED " + (carried.isEmpty() ? "empty" : carried.getCount() + "x " + carried.getItem()) + " inv=" + inv);
            }
            case "use" -> { // right-click what the player looks at (opens a block placed in front of the player)
                method(Minecraft.class, "startUseItem").invoke(mc);
                waitTicks = 10;
                report("used " + (mc.hitResult == null ? "nothing" : mc.hitResult.getType()));
            }
            case "move" -> move(mc, Double.parseDouble(a[1]), Double.parseDouble(a[2]));
            case "moveby" -> move(mc, lastX + Double.parseDouble(a[1]), lastY + Double.parseDouble(a[2])); // moveby dx dy: from where the mouse is
            case "click" -> { // click x y [left|right|middle] [mods]: moves there now, presses on the next tick (as a hand would)
                move(mc, Double.parseDouble(a[1]), Double.parseDouble(a[2]));
                queue.addFirst("clicknow" + line.substring(line.indexOf(' ')));
            }
            case "clicknow" -> {
                move(mc, Double.parseDouble(a[1]), Double.parseDouble(a[2]));
                int button = a.length > 3 ? switch (a[3]) {
                    case "right" -> GLFW.GLFW_MOUSE_BUTTON_RIGHT;
                    case "middle" -> GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
                    default -> GLFW.GLFW_MOUSE_BUTTON_LEFT;
                } : GLFW.GLFW_MOUSE_BUTTON_LEFT;
                int mods = mods(a, 4);
                Method onButton = method(mc.mouseHandler.getClass(), "onButton", long.class, MouseButtonInfo.class, int.class);
                onButton.invoke(mc.mouseHandler, w.handle(), new MouseButtonInfo(button, mods), GLFW.GLFW_PRESS);
                onButton.invoke(mc.mouseHandler, w.handle(), new MouseButtonInfo(button, mods), GLFW.GLFW_RELEASE);
                report("clicked " + a[1] + "," + a[2]);
            }
            case "drag" -> {
                // drag x1 y1 x2 y2: press, move in 10 steps one tick apart (the game sends drag events once per frame),
                // release. Runs as mousedown / move / mouseup steps put at the front of the queue.
                double x1 = Double.parseDouble(a[1]), y1 = Double.parseDouble(a[2]);
                double x2 = Double.parseDouble(a[3]), y2 = Double.parseDouble(a[4]);
                java.util.List<String> steps = new java.util.ArrayList<>();
                steps.add("mousedown " + x1 + " " + y1);
                for (int i = 1; i <= 10; i++) steps.add("move " + (x1 + (x2 - x1) * i / 10) + " " + (y1 + (y2 - y1) * i / 10));
                steps.add("mouseup " + x2 + " " + y2);
                for (int i = steps.size() - 1; i >= 0; i--) queue.addFirst(steps.get(i));
            }
            case "mousedown", "mouseup" -> { // mousedown <x> <y> [button]: 0 left, 1 right, 2 middle
                // the game numbers the buttons another way from 26.3 on
                final int mouseButton = switch (a.length > 3 ? Integer.parseInt(a[3]) : 0) {
                    case 1 -> GLFW.GLFW_MOUSE_BUTTON_RIGHT;
                    case 2 -> GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
                    default -> GLFW.GLFW_MOUSE_BUTTON_LEFT;
                };
                move(mc, Double.parseDouble(a[1]), Double.parseDouble(a[2]));
                method(mc.mouseHandler.getClass(), "onButton", long.class, MouseButtonInfo.class, int.class).invoke(
                        mc.mouseHandler, w.handle(), new MouseButtonInfo(mouseButton, 0),
                        a[0].equalsIgnoreCase("mousedown") ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE);
                report(a[0] + " " + a[1] + "," + a[2]);
            }
            case "clicktaken" -> { // clicktaken [button]: what API.takesClick says of a click here, then whether NEI took it: api:clicktaken is "yes yes" or "no no"
                final Object said = ApiProbe.probe("takes" + (a.length > 1 ? a[1] : "0"));
                run(mc, "mousedown " + lastX + " " + lastY + (a.length > 1 ? " " + a[1] : ""));
                final java.lang.reflect.Field took = Class.forName("codechicken.nei.client.MouseInput").getDeclaredField("swallowRelease");
                took.setAccessible(true);
                clickTaken = ((Boolean) said ? "yes" : "no") + (took.getBoolean(null) ? " yes" : " no");
                run(mc, "mouseup " + lastX + " " + lastY + (a.length > 1 ? " " + a[1] : ""));
                report("CLICKTAKEN said and took: " + clickTaken);
            }
            case "press", "release" -> {
                // press/release a key without the other half: holds a modifier (shift, ctrl, alt) for later steps
                boolean press = a[0].equalsIgnoreCase("press");
                if (press) down.add(keyCode(a[1])); else down.remove(keyCode(a[1]));
                int key = keyCode(a[1]);
                if (press) HELD.add(key); else HELD.remove(key);
                method(mc.keyboardHandler.getClass(), "keyPress", long.class, int.class, KeyEvent.class).invoke(
                        mc.keyboardHandler, w.handle(), press ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE,
                        new KeyEvent(key, GLFW.glfwGetKeyScancode(key), 0, false));
                report((press ? "holding " : "released ") + a[1]);
            }
            case "fakewidget" -> {
                // fakewidget x y w h | off: a button on every container screen, standing in for another mod's sidebar
                FAKE_WIDGET = a[1].equals("off") ? null : new int[] {Integer.parseInt(a[1]), Integer.parseInt(a[2]),
                        Integer.parseInt(a[3]), Integer.parseInt(a[4])};
                report("fake widget " + (FAKE_WIDGET == null ? "off" : String.join(" ", a[1], a[2], a[3], a[4]))
                        + " (reopen the screen)");
            }
            case "scroll" -> {
                if (a[1].equals("here")) a = new String[] {a[0], String.valueOf(lastX), String.valueOf(lastY), a[2]}; // scroll here <amount>
                move(mc, Double.parseDouble(a[1]), Double.parseDouble(a[2]));
                method(mc.mouseHandler.getClass(), "onScroll", long.class, double.class, double.class)
                        .invoke(mc.mouseHandler, w.handle(), 0.0, Double.parseDouble(a[3]));
                report("scrolled " + a[3]);
            }
            case "key" -> {
                int mods = mods(a, 2);
                int key = keyCode(a[1]);
                Method keyPress = method(mc.keyboardHandler.getClass(), "keyPress", long.class, int.class, KeyEvent.class);
                KeyEvent ev = new KeyEvent(key, GLFW.glfwGetKeyScancode(key), mods, false);
                keyPress.invoke(mc.keyboardHandler, w.handle(), GLFW.GLFW_PRESS, ev);
                keyPress.invoke(mc.keyboardHandler, w.handle(), GLFW.GLFW_RELEASE, ev);
                boolean ctrlAlt = (mods & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_ALT)) != 0 || down.contains(GLFW.GLFW_KEY_LEFT_CONTROL)
                        || down.contains(GLFW.GLFW_KEY_LEFT_ALT);
                if (a[1].length() == 1 && Character.isLetterOrDigit(a[1].charAt(0)) && !ctrlAlt) {
                    boolean shift = (mods & GLFW.GLFW_MOD_SHIFT) != 0 || down.contains(GLFW.GLFW_KEY_LEFT_SHIFT);
                    queue.addFirst("type " + (shift ? a[1].toUpperCase(Locale.ROOT) : a[1].toLowerCase(Locale.ROOT))); // the character GLFW sends after the key
                }
                report("pressed " + a[1]);
            }
            case "type" -> {
                String text = line.substring(line.indexOf(' ') + 1);
                Method charTyped = method(mc.keyboardHandler.getClass(), "charTyped", long.class, CharacterEvent.class);
                text.codePoints().forEach(cp -> {
                    try {
                        charTyped.invoke(mc.keyboardHandler, w.handle(), new CharacterEvent(cp));
                    } catch (ReflectiveOperationException e) {
                        throw new RuntimeException(e);
                    }
                });
                report("typed '" + text + "'");
            }
            case "cmd" -> {
                String c = line.substring(line.indexOf(' ') + 1);
                mc.player.connection.sendCommand(c.startsWith("/") ? c.substring(1) : c);
                waitTicks = 5;
                report("command " + c);
            }
            case "shot" -> {
                String name = a.length > 1 ? a[1] : "shot";
                Path file = dir.resolve("shots").resolve(name + ".png");
                Files.deleteIfExists(file);
                Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
                    try (image) {
                        image.writeToFile(file);
                        report("SHOT " + file);
                    } catch (IOException e) {
                        errors++;
                        report("ERROR screenshot " + file + ": " + e);
                    }
                });
            }
            case "snap" -> { // snap <name>: keeps the frame in memory for snapdiff
                final String name = a[1];
                Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
                    try (image) {
                        snaps.put(name, pixels(image));
                    }
                });
            }
            case "snapdiff" -> { // snapdiff <a> <b> <here|search> <dx> <dy> <w> <h>: how many percent of the pixels differ in that GUI rectangle, for api:snapdiff
                double x = lastX, y = lastY;
                if (a[3].equals("search")) { // from the middle of NEI's search field
                    final java.lang.reflect.Field box = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredField("searchBox");
                    box.setAccessible(true);
                    final var field = (net.minecraft.client.gui.components.EditBox) box.get(null);
                    x = field.getX() + field.getWidth() / 2;
                    y = field.getY() + field.getHeight() / 2;
                }
                final int[][] one = snaps.get(a[1]), two = snaps.get(a[2]);
                final double scale = mc.getWindow().getGuiScale();
                final int x0 = (int) ((x + Integer.parseInt(a[4])) * scale), y0 = (int) ((y + Integer.parseInt(a[5])) * scale);
                final int dw = (int) (Integer.parseInt(a[6]) * scale), dh = (int) (Integer.parseInt(a[7]) * scale);
                int differ = 0;
                for (int py = y0; py < y0 + dh; py++) for (int px = x0; px < x0 + dw; px++) if (one[py][px] != two[py][px]) differ++;
                snapDiff = differ * 100 / (dw * dh);
                report("SNAPDIFF " + snapDiff + "% of " + dw + "x" + dh + " at " + x0 + "," + y0);
            }
            case "areas" -> {
                // the areas of other mods / widgets NEI's panels keep clear of this frame (GuiAreas.current())
                Method current = method(Class.forName("codechicken.nei.client.GuiAreas"), "current");
                @SuppressWarnings("unchecked")
                List<int[]> areas = (List<int[]>) current.invoke(null);
                StringBuilder sb = new StringBuilder("AREAS " + areas.size());
                for (int[] r : areas) sb.append(" [").append(r[0]).append(',').append(r[1]).append(' ').append(r[2]).append('x').append(r[3]).append(']');
                report(sb.toString());
            }
            case "clickpath", "movepath" -> { // clickpath <x path> <y path> <dx> <dy> [right|left] [mods]: click a spot NEI recorded
                double x = Double.parseDouble(String.valueOf(expect.path(a[1]))) + Double.parseDouble(a[3]);
                double y = Double.parseDouble(String.valueOf(expect.path(a[2]))) + Double.parseDouble(a[4]);
                if (a[0].equalsIgnoreCase("movepath")) move(mc, x, y);
                else {
                    StringBuilder c = new StringBuilder("click " + x + " " + y);
                    for (int i = 5; i < a.length; i++) c.append(' ').append(a[i]);
                    queue.addFirst(c.toString());
                }
            }
            case "toolbar" -> { // toolbar <name> [n]: runs the n-th (from 0) toolbar button of that name (delete, rain, gamemode, magnet, time, heal)
                Method buttons = Class.forName("codechicken.nei.client.Toolbar").getDeclaredMethod("buttons",
                        net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class);
                buttons.setAccessible(true);
                int want = a.length > 2 ? Integer.parseInt(a[2]) : 0, seen = 0;
                boolean done = false;
                for (Object b : (List<?>) buttons.invoke(null, mc.gui.screen())) {
                    Method name = b.getClass().getDeclaredMethod("name");
                    name.setAccessible(true);
                    if (!a[1].equals(name.invoke(b)) || seen++ != want) continue;
                    Method action = b.getClass().getDeclaredMethod("action");
                    action.setAccessible(true);
                    ((Runnable) action.invoke(b)).run();
                    done = true;
                    break;
                }
                if (!done) {
                    errors++;
                    report("ERROR toolbar: no button " + a[1] + (a.length > 2 ? " " + a[2] : ""));
                } else report("toolbar " + a[1]);
            }
            case "presets" -> { // presets: opens the presets window over the open screen (the bar button is gone; the options screen does the same)
                Method open = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredMethod("openPresets",
                        net.minecraft.client.gui.screens.Screen.class);
                open.invoke(null, mc.gui.screen());
            }
            case "clickbottom" -> { // clickbottom <x> <distance from the bottom> [right] [mods]: NEI's bottom-left buttons
                StringBuilder c = new StringBuilder("click " + a[1] + " " + ((mc.gui.screen()).height - Double.parseDouble(a[2])));
                for (int i = 3; i < a.length; i++) c.append(' ').append(a[i]);
                queue.addFirst(c.toString());
            }
            case "clickwindow" -> { // clickwindow <dx> <dy> [right] [mods]: a click relative to the container window's top-left corner
                Screen sc = mc.gui.screen();
                if (!(sc instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> c)) throw new IllegalStateException("no container screen");
                int left = intField(c, "leftPos", "f_97735_", "field_2776"), top = intField(c, "topPos", "f_97736_", "field_2800");
                StringBuilder cl = new StringBuilder("click " + (left + Double.parseDouble(a[1])) + " " + (top + Double.parseDouble(a[2])));
                for (int i = 3; i < a.length; i++) cl.append(' ').append(a[i]);
                queue.addFirst(cl.toString());
            }
            case "recipebook" -> { // recipebook open|closed: clicks the inventory's recipe book button unless the book already is
                Screen sc = mc.gui.screen();
                if (!(sc instanceof InventoryScreen inventory)) throw new IllegalStateException("not the inventory");
                // an open book moves the window (176 wide) right of the middle
                boolean isOpen = intField(inventory, "leftPos", "f_97735_", "field_2776") > (sc.width - 176) / 2;
                if (isOpen != a[1].equalsIgnoreCase("open")) queue.addFirst("clickwindow 114 70");
            }
            case "section" -> { // section <name>: names the checks that follow
                section = line.substring(line.indexOf(' ') + 1);
                report("SECTION " + section);
            }
            case "expect" -> { // expect <value> <op> <expected ...>: see Expect
                String[] e = line.split("\\s+", 4);
                String expected = e.length > 3 ? e[3] : "";
                String got;
                try {
                    got = expect.value(e[1]);
                } catch (Throwable t) {
                    got = "ERROR " + (t instanceof java.lang.reflect.InvocationTargetException ite ? ite.getCause() : t);
                }
                String bad;
                try {
                    bad = got.startsWith("ERROR ") ? got : expect.check(got, e[2], expected);
                } catch (RuntimeException ex) {
                    bad = got + " (" + ex.getMessage() + ")";
                }
                String what = section + ": " + e[1] + " " + e[2] + " " + expected;
                if (bad == null) {
                    passes++;
                    report("PASS " + what);
                } else {
                    fails++;
                    report("FAIL " + what + "  -> got: " + (bad.length() > 300 ? bad.substring(0, 300) + "..." : bad));
                }
            }
            case "call" -> { // call <path>: runs a method of NEI's classes (setting up a test)
                Object r = expect.path(line.substring(line.indexOf(' ') + 1));
                report("called " + a[1] + " = " + r);
            }
            case "chatmark" -> {
                expect.chatMark();
                report("chat mark");
            }
            case "cheatmode" -> { // cheatmode <0 recipe | 1 utility | 2 cheat>: NEI's wrench mode (each instance has its own config)
                Class.forName("codechicken.nei.NEIConfig").getMethod("setCheatMode", int.class).invoke(null, Integer.parseInt(a[1]));
                report("cheat mode " + a[1]);
            }
            case "search" -> { // put text into NEI's item search (works on any GUI size)
                String text = line.indexOf(' ') < 0 ? "" : line.substring(line.indexOf(' ') + 1);
                Method set = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredMethod("searchFor", String.class);
                set.setAccessible(true);
                set.invoke(null, text);
                report("searched '" + text + "'");
            }
            case "finditem" -> { // finditem [ITEMS|BOOKMARKS|HISTORY|CRAFTABLES] <name>: move the mouse onto that panel's entry with that name (exact, else containing)
                String rest = line.substring(line.indexOf(' ') + 1);
                String panelName = "ITEMS";
                boolean anyX = false;
                for (String pn : new String[] {"ITEMS", "BOOKMARKS", "HISTORY", "CRAFTABLES"}) {
                    if (rest.startsWith(pn + " ")) {
                        panelName = pn;
                        rest = rest.substring(pn.length() + 1);
                        anyX = true;
                    }
                }
                String want = rest.toLowerCase(Locale.ROOT);
                java.lang.reflect.Field f = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredField(panelName);
                f.setAccessible(true);
                Object panel = f.get(null);
                Method entryAt = panel.getClass().getMethod("entryAt", double.class, double.class);
                Screen sc = mc.gui.screen();
                double[] exact = null, partial = null;
                String exactName = null, partialName = null;
                for (int y = 2; y < sc.height && exact == null; y += 4) {
                    for (int x = anyX ? 1 : sc.width / 2; x < sc.width && exact == null; x += 4) {
                        Object e = entryAt.invoke(panel, (double) x, (double) y);
                        if (e == null) continue;
                        net.minecraft.world.item.ItemStack st = (net.minecraft.world.item.ItemStack) e.getClass().getField("stack").get(e);
                        String name = st.getHoverName().getString();
                        if (name.toLowerCase(Locale.ROOT).equals(want)) { exact = new double[] {x, y}; exactName = name; }
                        else if (partial == null && name.toLowerCase(Locale.ROOT).contains(want)) { partial = new double[] {x, y}; partialName = name; }
                    }
                }
                double[] at = exact != null ? exact : partial;
                if (at == null) {
                    errors++;
                    report("ERROR finditem: no '" + want + "' in " + panelName);
                } else {
                    // the middle of that slot: step to its edges
                    double x0 = at[0], x1 = at[0], y0 = at[1], y1 = at[1];
                    Object here = entryAt.invoke(panel, at[0], at[1]);
                    while (x0 > 0 && entryAt.invoke(panel, x0 - 1, at[1]) == here) x0--;
                    while (entryAt.invoke(panel, x1 + 1, at[1]) == here) x1++;
                    while (y0 > 0 && entryAt.invoke(panel, at[0], y0 - 1) == here) y0--;
                    while (entryAt.invoke(panel, at[0], y1 + 1) == here) y1++;
                    move(mc, Math.floor((x0 + x1) / 2), Math.floor((y0 + y1) / 2));
                    report("FOUND '" + (exact != null ? exactName : partialName) + "' at " + (int) lastX + "," + (int) lastY);
                }
            }
            case "clickhere" -> { // clickhere [right|middle]: click where the mouse is (after finditem); middle starts an item drag
                queue.addFirst("click " + lastX + " " + lastY + (a.length > 1 ? " " + a[1] : ""));
            }
            case "clicksearch" -> { // clicksearch [right|middle]: click the middle of NEI's search field (e.g. to drop a dragged item on it)
                final java.lang.reflect.Field box = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredField("searchBox");
                box.setAccessible(true);
                final net.minecraft.client.gui.components.EditBox field = (net.minecraft.client.gui.components.EditBox) box.get(null);
                if (field == null) throw new IllegalStateException("no search field");
                queue.addFirst("click " + (field.getX() + field.getWidth() / 2) + " " + (field.getY() + field.getHeight() / 2)
                        + (a.length > 1 ? " " + a[1] : ""));
            }
            case "clickinv", "moveinv" -> { // clickinv <player inventory slot> [right]: 0-8 hotbar, 9-35 main inventory, on any container screen
                int want = Integer.parseInt(a[1]);
                Screen sc = mc.gui.screen();
                if (!(sc instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> c)) throw new IllegalStateException("no container screen");
                int left = intField(c, "leftPos", "f_97735_", "field_2776"), top = intField(c, "topPos", "f_97736_", "field_2800");
                net.minecraft.world.inventory.Slot found = null;
                for (net.minecraft.world.inventory.Slot sl : c.getMenu().slots) {
                    if (sl.container == mc.player.getInventory() && sl.getContainerSlot() == want && sl.isActive()) found = sl;
                }
                if (found == null) throw new IllegalStateException("no inventory slot " + want + " on this screen");
                queue.addFirst((a[0].equalsIgnoreCase("moveinv") ? "move " : "click ") + (left + found.x + 8) + " " + (top + found.y + 8)
                        + (a.length > 2 && a[0].equalsIgnoreCase("clickinv") ? " " + a[2] : ""));
            }
            case "clickgui" -> { // clickgui <dx> <dy> [right]: a point of the container screen's own panel, on any window size
                Screen sc = mc.gui.screen();
                if (!(sc instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> c)) throw new IllegalStateException("no container screen");
                queue.addFirst("click " + (intField(c, "leftPos", "f_97735_", "field_2776") + Integer.parseInt(a[1])) + " "
                        + (intField(c, "topPos", "f_97736_", "field_2800") + Integer.parseInt(a[2]))
                        + (a.length > 3 ? " " + a[3] : ""));
            }
            case "log" -> report("NOTE " + line.substring(line.indexOf(' ') + 1));
            case "probe" -> report("PROBE " + a[1] + " = " + expect.value(a[1])); // logs a probe's value
            case "recipes", "favor" -> {
                // recipes <itemId>: logs the item's recipes (index, tab, ingredient ids)
                // favor <itemId> <tab text> [ingredient text[|another ...]]: makes the first recipe of that tab (using an
                // ingredient whose id is the text, or contains it when the text has no ':'; with |, the first text that such
                // a recipe uses wins) the item's favorite, as the heart would
                final Object entry = Class.forName("codechicken.nei.ItemList").getMethod("find", String.class).invoke(null, a[1]);
                if (entry == null) throw new IllegalStateException("no item " + a[1]);
                final net.minecraft.world.item.ItemStack st = (net.minecraft.world.item.ItemStack) entry.getClass().getField("stack").get(entry);
                final List<?> views = (List<?>) Class.forName("codechicken.nei.recipe.RecipeIndex")
                        .getMethod("recipesFor", net.minecraft.world.item.Item.class).invoke(null, st.getItem());
                final Method idOf = Class.forName("codechicken.nei.item.FluidDisplay").getMethod("idOf", net.minecraft.world.item.ItemStack.class);
                final String tabWant = a.length > 2 ? a[2].replace('_', ' ').toLowerCase(Locale.ROOT) : "";
                final String ingWant = a.length > 3 ? a[3].toLowerCase(Locale.ROOT) : null;
                final String[] ingWants = ingWant == null ? null : ingWant.split("\\|");
                Object chosen = null;
                int chosenRank = Integer.MAX_VALUE;
                final StringBuilder b = new StringBuilder("RECIPES " + a[1] + " " + views.size() + ":");
                for (int i = 0; i < views.size(); i++) {
                    final Object v = views.get(i);
                    final String title = String.valueOf(v.getClass().getMethod("title").invoke(v));
                    final StringBuilder ings = new StringBuilder();
                    int rank = ingWants == null ? 0 : Integer.MAX_VALUE; // the first wanted text this recipe uses
                    for (Object slot : (List<?>) v.getClass().getMethod("slots").invoke(v)) {
                        if ((Boolean) slot.getClass().getMethod("output").invoke(slot)) continue;
                        final List<?> opts = (List<?>) slot.getClass().getMethod("options").invoke(slot);
                        if (opts.isEmpty()) continue;
                        final net.minecraft.world.item.ItemStack o = (net.minecraft.world.item.ItemStack) opts.get(0);
                        final String oid = String.valueOf(idOf.invoke(null, o));
                        ings.append(' ').append(o.getCount()).append('x').append(oid);
                        for (Object any : opts) {
                            if (ingWants == null) continue;
                            final String anyId = String.valueOf(idOf.invoke(null, any)).toLowerCase(Locale.ROOT);
                            for (int k = 0; k < ingWants.length && k < rank; k++) {
                                // a full id must match exactly: minecraft:bone must not pick bone_block's recipe
                                final String want = ingWants[k];
                                if (want.indexOf(':') >= 0 ? anyId.equals(want) : anyId.contains(want)) rank = k;
                            }
                        }
                    }
                    if (a[0].equals("recipes")) b.append(" [").append(i).append(' ').append(title).append(':').append(ings).append(']');
                    if (rank < chosenRank && title.toLowerCase(Locale.ROOT).contains(tabWant)) {
                        chosen = v;
                        chosenRank = rank;
                    }
                }
                if (a[0].equals("recipes")) {
                    report(b.toString());
                } else if (chosen == null) {
                    errors++;
                    report("ERROR favor: no '" + tabWant + "' recipe" + (ingWant == null ? "" : " with " + ingWant) + " for " + a[1]);
                } else {
                    final Method key = Class.forName("codechicken.nei.client.RecipeBookmarks")
                            .getDeclaredMethod("key", Class.forName("codechicken.nei.recipe.RecipeView"));
                    key.setAccessible(true);
                    Class.forName("codechicken.nei.Favorites").getMethod("set", String.class, String.class).invoke(null, a[1], key.invoke(null, chosen));
                    report("favorite " + a[1] + " = " + chosen.getClass().getMethod("title").invoke(chosen));
                }
            }
            case "bookmarkrecipes" -> { // bookmarkrecipes <n> [mod id]: bookmarks the first n items (of that mod) that have a recipe, each with its first recipe
                final int want = Integer.parseInt(a[1]);
                final String mod = a.length > 2 ? a[2] : null;
                final Method key = Class.forName("codechicken.nei.client.RecipeBookmarks")
                        .getDeclaredMethod("key", Class.forName("codechicken.nei.recipe.RecipeView"));
                key.setAccessible(true);
                final Method recipesFor = Class.forName("codechicken.nei.recipe.RecipeIndex").getMethod("recipesFor", net.minecraft.world.item.Item.class);
                final Method toggle = Class.forName("codechicken.nei.Bookmarks").getMethod("toggle", String.class, String.class, boolean.class);
                int n = 0;
                for (Object entry : (List<?>) Class.forName("codechicken.nei.ItemList").getMethod("all").invoke(null)) {
                    if (n >= want) break;
                    if (mod != null && !mod.equals(entry.getClass().getField("modId").get(entry))) continue;
                    final net.minecraft.world.item.ItemStack st = (net.minecraft.world.item.ItemStack) entry.getClass().getField("stack").get(entry);
                    final List<?> views = (List<?>) recipesFor.invoke(null, st.getItem());
                    if (views.isEmpty()) continue;
                    toggle.invoke(null, entry.getClass().getField("registryId").get(entry), key.invoke(null, views.get(0)), false);
                    n++;
                }
                report("bookmarked " + n + " items with a recipe");
            }
            case "bookmarkchance" -> { // bookmarkchance <item id>: bookmarks (as Ctrl + Shift + bookmark key does) the first recipe of the item with a chanced and a certain result
                final Object entry = Class.forName("codechicken.nei.ItemList").getMethod("find", String.class).invoke(null, a[1]);
                if (entry == null) throw new IllegalStateException("no item " + a[1]);
                final net.minecraft.world.item.ItemStack st = (net.minecraft.world.item.ItemStack) entry.getClass().getField("stack").get(entry);
                final Class<?> viewClass = Class.forName("codechicken.nei.recipe.RecipeView");
                final Class<?> rb = Class.forName("codechicken.nei.client.RecipeBookmarks");
                final Method key = rb.getDeclaredMethod("key", viewClass);
                final Method results = rb.getDeclaredMethod("results", viewClass, net.minecraft.world.item.ItemStack.class);
                final Method ingredients = rb.getDeclaredMethod("ingredients", viewClass, java.util.Map.class);
                key.setAccessible(true);
                results.setAccessible(true);
                ingredients.setAccessible(true);
                Object chosen = null;
                for (Object v : (List<?>) Class.forName("codechicken.nei.recipe.RecipeIndex").getMethod("recipesFor", net.minecraft.world.item.Item.class).invoke(null, st.getItem())) {
                    boolean chanced = false;
                    boolean certain = false;
                    for (Object slot : (List<?>) viewClass.getMethod("slots").invoke(v)) {
                        if (!(Boolean) slot.getClass().getMethod("output").invoke(slot)) continue;
                        if ((Boolean) slot.getClass().getMethod("chanced").invoke(slot)) chanced = true;
                        else certain = true;
                    }
                    if (chanced && certain) {
                        chosen = v;
                        break;
                    }
                }
                if (chosen == null) {
                    errors++;
                    report("ERROR bookmarkchance: no recipe of " + a[1] + " with a chanced and a certain result");
                } else {
                    Class.forName("codechicken.nei.Bookmarks").getMethod("toggleRecipe", String.class, List.class, List.class, boolean.class)
                            .invoke(null, key.invoke(null, chosen), results.invoke(null, chosen, null), ingredients.invoke(null, chosen, java.util.Map.of()), true);
                    report("bookmarked a recipe of " + a[1] + ": " + viewClass.getMethod("title").invoke(chosen));
                }
            }
            case "requiresuses" -> { // requiresuses <itemId>: the rest of the section is skipped unless NEI finds uses of that item
                final Object found = Class.forName("codechicken.nei.ItemList").getMethod("find", String.class).invoke(null, a[1]);
                boolean ok = false;
                if (found != null) {
                    final Object stack = found.getClass().getField("stack").get(found);
                    final Method any = Class.forName("codechicken.nei.client.RecipeOverlay").getDeclaredMethod("anyRecipes",
                            net.minecraft.world.item.Item.class, boolean.class);
                    any.setAccessible(true);
                    ok = (Boolean) any.invoke(null, ((net.minecraft.world.item.ItemStack) stack).getItem(), true);
                }
                if (!ok) skipSection(line);
            }
            case "requires", "unless" -> {
                // requires <itemId> [modname text | !modname text]: without that item (its mod), or when its mod's name does
                // (not) contain the text, the rest of the section is skipped. unless <itemId>: skipped when the item exists.
                final Object found = Class.forName("codechicken.nei.ItemList").getMethod("find", String.class).invoke(null, a[1]);
                boolean ok = a[0].equals("unless") ? found == null : found != null;
                if (ok && found != null && a.length > 2) {
                    final String cond = line.substring(line.indexOf(a[1]) + a[1].length()).strip();
                    final boolean not = cond.startsWith("!");
                    final String text = (not ? cond.substring(1) : cond).toLowerCase(Locale.ROOT);
                    final String mod = String.valueOf(found.getClass().getField("modName").get(found)).toLowerCase(Locale.ROOT);
                    ok = mod.contains(text) != not;
                }
                if (!ok) skipSection(line);
            }
            case "movearea" -> { // movearea: the mouse onto the middle of the open container's recipe click area (a machine's arrow)
                Screen sc = mc.gui.screen();
                if (!(sc instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> c)) throw new IllegalStateException("no container screen");
                final int left = intField(c, "leftPos", "f_97735_", "field_2776"), top = intField(c, "topPos", "f_97736_", "field_2800");
                final int gw = intField(c, "imageWidth", "f_97726_", "field_2792"), gh = intField(c, "imageHeight", "f_97727_", "field_2779");
                final Method at = Class.forName("codechicken.nei.client.ClickAreas").getDeclaredMethod("at",
                        net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class, double.class, double.class);
                at.setAccessible(true);
                Object area = null;
                for (int y = top; y < top + gh && area == null; y += 2) {
                    for (int x = left; x < left + gw && area == null; x += 2) area = at.invoke(null, c, (double) x, (double) y);
                }
                if (area == null) throw new IllegalStateException("no recipe click area on this screen");
                final int ax = intField(area, "x"), ay = intField(area, "y"), aw = intField(area, "w"), ah = intField(area, "h");
                queue.addFirst("move " + (ax + aw / 2) + " " + (ay + ah / 2));
                report("recipe click area " + ax + "," + ay + " " + aw + "x" + ah);
            }
            case "jei" -> { // jei <call> ...: a mod's call into JEI's runtime, made by the driver's JEI plugin (JeiProbe)
                final Object r = Class.forName("codechicken.nei.smoketest.JeiProbe").getMethod("command", String.class)
                        .invoke(null, line.substring(line.indexOf(' ') + 1));
                report(String.valueOf(r));
            }
            case "api" -> { // api <call> ...: what a mod using NEI's public API does (see ApiProbe)
                final Object r = Class.forName("codechicken.nei.smoketest.ApiProbe").getMethod("command", String.class)
                        .invoke(null, line.substring(line.indexOf(' ') + 1));
                report(String.valueOf(r));
            }
            case "requiresclass" -> {
                // requiresclass <class>[|<class>...]: the rest of the section is skipped unless one of these classes exists
                // (e.g. a mod's JEI plugin, which not every version of the mod has)
                boolean found = false;
                for (String name : a[1].split("\\|")) {
                    try {
                        Class.forName(name, false, SmokeCore.class.getClassLoader());
                        found = true;
                        break;
                    } catch (ClassNotFoundException | LinkageError e) {
                        // not this one
                    }
                }
                if (!found) skipSection(line);
            }
            case "findslot" -> { // findslot [N:]<name>: move the mouse onto the recipe window's (Nth) slot showing that item (exact name, else containing)
                String want = line.substring(line.indexOf(' ') + 1).toLowerCase(Locale.ROOT);
                int nth = 1;
                final int colon = want.indexOf(':');
                if (colon > 0 && want.substring(0, colon).chars().allMatch(Character::isDigit)) {
                    nth = Integer.parseInt(want.substring(0, colon));
                    want = want.substring(colon + 1);
                }
                final int[] found = new int[1];
                final int[] at = slotAt(want, nth, found);
                final int page = (Integer) expect.path("NEIClientEvents.overlay.page");
                if (at != null) {
                    move(mc, at[0], at[1]);
                    report("SLOT '" + want + "' at " + (int) lastX + "," + (int) lastY);
                } else if (page + 1 < (Integer) expect.path("NEIClientEvents.overlay.pageCount()")) {
                    // fewer such slots on this page (a small window fits fewer recipes): count on on the next page
                    queue.addFirst("findslot " + (nth - found[0]) + ":" + want);
                    queue.addFirst("wait 10");
                    queue.addFirst("key right");
                    report("FINDSLOT " + found[0] + " of " + nth + " '" + want + "' on page " + (page + 1) + ", next page");
                } else {
                    errors++;
                    report("ERROR findslot: no '" + want + "' (" + nth + ") in the recipe window");
                }
            }
            case "scrolluntil" -> { // scrolluntil <path> <text> <max> [n]: scroll where the mouse is until the path's value contains the text
                final int max = Integer.parseInt(a[3]);
                final int done = a.length > 4 ? Integer.parseInt(a[4]) : 0;
                final String raw = String.valueOf(expect.value(a[1]));
                final String v = raw + " " + Expect.nameOf(raw); // an id also matches by its item's name
                if (v.toLowerCase(Locale.ROOT).contains(a[2].replace('_', ' ').toLowerCase(Locale.ROOT))) {
                    report("SCROLLED to " + a[2] + " after " + done);
                } else if (done >= max) {
                    errors++;
                    report("ERROR scrolluntil: " + a[1] + " never contained " + a[2] + " (last " + v + ")");
                } else {
                    queue.addFirst("scrolluntil " + a[1] + " " + a[2] + " " + max + " " + (done + 1));
                    queue.addFirst("wait 2");
                    queue.addFirst("scroll here -1");
                }
            }
            case "givechain" -> { // givechain <*text|@name|id> [n]: /give n (default 1) of the newest chain's ingredient that matches
                final String id = Expect.key(java.util.List.of(chainIds()), a[1]);
                queue.addFirst("cmd give @s " + id + " " + (a.length > 2 ? a[2] : "1"));
            }
            case "givemissing" -> { // givemissing: /give every item the newest crafting chain's Shift view lists as missing (not fluids)
                final String all = String.valueOf(expect.value("chain"));
                final int at = all.indexOf("missing={");
                if (at < 0) throw new IllegalStateException("no crafting chain: " + all);
                final int m = all.indexOf("machine={");
                final String machine = m < 0 ? "" : all.substring(m + 9, all.indexOf('}', m));
                final String missingPart = all.substring(at + 9, all.indexOf('}', at));
                final String body = machine.isEmpty() ? missingPart : missingPart.isEmpty() ? machine : missingPart + ", " + machine;
                final int t = all.indexOf("tools=[");
                final List<String> tools = t < 0 ? List.of() : List.of(all.substring(t + 7, all.indexOf(']', t)).split(", "));
                int given = 0;
                for (String part : body.isEmpty() ? new String[0] : body.split(", ")) {
                    final int eq = part.lastIndexOf('=');
                    final String id = part.substring(0, eq);
                    long n = Long.parseLong(part.substring(eq + 1));
                    if (tools.contains(id)) n = 1; // a tool's number is the durability the chain takes: one tool
                    if (id.startsWith("notenoughitems:fluid/") || id.indexOf('~') >= 0) {
                        report("not given (fluid or subtype): " + part);
                        continue;
                    }
                    queue.addFirst("wait 2");
                    queue.addFirst("cmd give @s " + id + " " + n);
                    given++;
                }
                report("giving " + given + " missing items");
            }
            case "waituntil" -> { // waituntil <path> <text> <max checks>: waits (5 ticks a check) until the path's value contains the text
                final int max = Integer.parseInt(a[3]);
                final int done = a.length > 4 ? Integer.parseInt(a[4]) : 0;
                final String v = String.valueOf(expect.value(a[1]));
                if (v.toLowerCase(Locale.ROOT).contains(a[2].toLowerCase(Locale.ROOT))) {
                    report("WAITED for " + a[1] + " " + a[2] + ": " + done * 5 + " ticks");
                } else if (done >= max) {
                    report("gave up waiting for " + a[1] + " " + a[2] + " (last " + v + ")");
                } else {
                    queue.addFirst("waituntil " + a[1] + " " + a[2] + " " + max + " " + (done + 1));
                    queue.addFirst("wait 5");
                }
            }
            case "listitems" -> { // listitems [max]: logs the item list's filtered entries (name and id)
                final int max = a.length > 1 ? Integer.parseInt(a[1]) : 40;
                final List<?> list = (List<?>) expect.path("ItemList.getFiltered()");
                final StringBuilder b = new StringBuilder("ITEMS " + list.size() + ":");
                for (int i = 0; i < Math.min(max, list.size()); i++) {
                    final Object e = list.get(i);
                    b.append(" [").append(e.getClass().getField("name").get(e)).append(" = ")
                            .append(e.getClass().getField("registryId").get(e)).append(']');
                }
                report(b.toString());
            }
            case "tab" -> { // tab <text>: the recipe window's tab whose title contains the text
                final String want = line.substring(line.indexOf(' ') + 1).toLowerCase(Locale.ROOT);
                final Object overlay = expect.path("NEIClientEvents.overlay");
                if (overlay == null) throw new IllegalStateException("no recipe window");
                final List<?> groups = (List<?>) expect.path("NEIClientEvents.overlay.groups");
                int found = -1;
                for (int i = 0; i < groups.size() && found < 0; i++) {
                    final Object g = groups.get(i);
                    final Method titleOf = g.getClass().getDeclaredMethod("title");
                    titleOf.setAccessible(true);
                    final String title = String.valueOf(titleOf.invoke(g));
                    if (title.toLowerCase(Locale.ROOT).contains(want)) found = i;
                }
                if (found < 0) {
                    errors++;
                    report("ERROR tab: no '" + want + "' tab");
                } else {
                    final Method select = overlay.getClass().getDeclaredMethod("selectTab", int.class);
                    select.setAccessible(true);
                    select.invoke(overlay, found);
                    report("tab " + found + " '" + want + "'");
                }
            }
            case "jeigap" -> jeiGap(); // per JEI category NEI's count vs JEI's: see jeiGap
            case "jeimissing" -> { // jeimissing <uid>: JEI's recipes of that category NEI has no view of, to jei-missing.txt
                @SuppressWarnings("unchecked")
                final List<String> rows = (List<String>) Class.forName("codechicken.nei.jei.NEIJeiPlugin")
                        .getMethod("missing", String.class).invoke(null, a[1]);
                final Path f = dir.resolve("jei-missing.txt");
                if (!missingStarted) Files.deleteIfExists(f);
                missingStarted = true;
                final List<String> lines = new java.util.ArrayList<>();
                for (String r : rows) lines.add(a[1] + "\t" + r);
                Files.write(f, lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                report("jeimissing " + a[1] + ": " + rows.size() + " recipes without an NEI view");
            }
            case "jeitypes" -> { // every JEI ingredient type and how NEI shows it, to jei-types.txt (see NEIJeiPlugin.ingredientTypes)
                @SuppressWarnings("unchecked")
                final List<String> rows = (List<String>) Class.forName("codechicken.nei.jei.NEIJeiPlugin")
                        .getMethod("ingredientTypes").invoke(null);
                final List<String> lines = new java.util.ArrayList<>();
                lines.add("uid\tclass\tingredients\thandling\tcarried slots\tdropped slots\todd names\tin item list");
                lines.addAll(rows);
                Files.write(dir.resolve("jei-types.txt"), lines, StandardCharsets.UTF_8);
                report("jeitypes: " + rows.size() + " ingredient types");
            }
            case "perf" -> perf.start(a, mc); // perf frames <ticks> | search | open | index <rebuilds> | heap: see Perf
            case "quit" -> {
                report("QUIT errors=" + errors + " passes=" + passes + " fails=" + fails);
                mc.stop();
            }
            default -> {
                errors++;
                report("ERROR unknown command '" + line + "'");
            }
        }
    }

    /** The ids the newest chain's ingredient list names. */
    private String[] chainIds() throws Exception {
        final String all = String.valueOf(expect.value("chain"));
        final int at = all.indexOf(" in={");
        if (at < 0) return new String[0];
        final String body = all.substring(at + 5, all.indexOf('}', at));
        final String[] parts = body.isEmpty() ? new String[0] : body.split(", ");
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].substring(0, parts[i].lastIndexOf('='));
        return parts;
    }

    /**
     * The middle of the recipe window's nth slot showing an item named {@code want} (exact names first, then names
     * containing it), or null with {@code found[0]} = how many such slots the page has. Recipes NEI draws keep their slot
     * areas in slotHits. Recipes drawn by their JEI layout keep none, so each layout is asked which item lies under points
     * of its area; there one slot per recipe counts.
     */
    private int[] slotAt(String want, int nth, int[] found) throws Exception {
        final Object overlay = expect.path("NEIClientEvents.overlay");
        final int left = (Integer) reflectField(overlay.getClass(), overlay, "left");
        final int windowWidth = (Integer) reflectField(overlay.getClass(), null, "W");
        final Class<?> drawn = Class.forName("codechicken.nei.recipe.RecipeView$Drawn");
        final Method itemAt = drawn.getMethod("itemAt", int.class, int.class);
        for (boolean exact : new boolean[] {true, false}) {
            int n = 0;
            for (Object h : (List<?>) expect.path("NEIClientEvents.overlay.slotHits")) {
                final int[] v = new int[4];
                final String[] names = {"x", "y", "w", "h"};
                for (int i = 0; i < 4; i++) v[i] = (Integer) reflectCall(h, names[i]);
                if (v[2] <= 1) continue; // the mouse marker of a JEI layout, not a slot area
                if (named((net.minecraft.world.item.ItemStack) reflectCall(h, "stack"), want, exact) && ++n == nth) {
                    return new int[] {v[0] + Math.max(1, v[2] / 2), v[1] + Math.max(1, v[3] / 2)};
                }
            }
            for (Object heart : (List<?>) expect.path("NEIClientEvents.overlay.heartHits")) {
                final Object d = reflectCall(reflectCall(heart, "view"), "drawn");
                if (d == null) continue;
                final int w = (Integer) drawn.getMethod("width").invoke(d);
                final int hgt = (Integer) drawn.getMethod("height").invoke(d);
                final int x0 = Math.max(left + 2, left + (windowWidth - w) / 2);
                final int y0 = (Integer) reflectCall(heart, "y") - 2; // the heart sits 2 below the recipe's top
                scan:
                for (int py = y0; py < y0 + hgt; py += 2) {
                    for (int px = x0; px < x0 + w; px += 2) {
                        final net.minecraft.world.item.ItemStack s = (net.minecraft.world.item.ItemStack) itemAt.invoke(d, px, py);
                        if (s.isEmpty() || !named(s, want, exact)) continue;
                        if (++n < nth) break scan; // one slot per recipe
                        // the first point found is near the slot's top-left corner: aim at its middle if that is the same slot
                        final net.minecraft.world.item.ItemStack mid = (net.minecraft.world.item.ItemStack) itemAt.invoke(d, px + 7, py + 7);
                        return !mid.isEmpty() && named(mid, want, exact) ? new int[] {px + 7, py + 7} : new int[] {px + 1, py + 1};
                    }
                }
            }
            found[0] = n;
            if (n > 0) return null; // exact names win over names that only contain the text
        }
        return null;
    }

    private static boolean named(net.minecraft.world.item.ItemStack stack, String want, boolean exact) {
        final String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
        return exact ? name.equals(want) : name.contains(want);
    }

    /** Calls a no-argument method by name, private ones included (records' accessors, NEI's private types). */
    private static Object reflectCall(Object o, String name) throws ReflectiveOperationException {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                final Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(o);
            } catch (NoSuchMethodException e) {
                // look in the superclass
            }
        }
        final Method m = o.getClass().getMethod(name);
        m.setAccessible(true);
        return m.invoke(o);
    }

    private static Object reflectField(Class<?> c, Object o, String name) throws ReflectiveOperationException {
        final java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private void move(Minecraft mc, double gx, double gy) throws ReflectiveOperationException {
        Window w = mc.getWindow();
        lastX = gx;
        lastY = gy;
        scriptX = gx;
        scriptY = gy;
        double rx = gx * w.getScreenWidth() / w.getGuiScaledWidth();
        double ry = gy * w.getScreenHeight() / w.getGuiScaledHeight();
        lastRx = rx;
        lastRy = ry;
        // The real cursor is not moved: in a headless gamescope smaller than the game window (Prism's default window, 1600 x 900,
        // against a 854 x 480 output) a warp comes back as another position and moves the game's mouse (2026-12-11).
        method(mc.mouseHandler.getClass(), "onMove", long.class, double.class, double.class, double.class, double.class)
                .invoke(mc.mouseHandler, w.handle(), rx, ry, 0.0, 0.0); // SDL events carry the relative move too
    }

    private static Method method(Class<?> owner, String name, Class<?>... params) throws NoSuchMethodException {
        // NEI's mixins may subclass nothing here, but walk up just in case
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException(owner.getName() + "." + name);
    }

    /** A field of a screen class by its Mojang, SRG or intermediary name. */
    private static int intField(Object obj, String... names) throws ReflectiveOperationException {
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            for (String n : names) {
                try {
                    java.lang.reflect.Field f = c.getDeclaredField(n);
                    f.setAccessible(true);
                    return f.getInt(obj);
                } catch (NoSuchFieldException ignored) {
                }
            }
        }
        throw new NoSuchFieldException(names[0]);
    }

    private static int mods(String[] a, int from) {
        int mods = 0;
        for (int i = from; i < a.length; i++) mods |= switch (a[i]) {
            case "shift" -> GLFW.GLFW_MOD_SHIFT;
            case "ctrl" -> GLFW.GLFW_MOD_CONTROL;
            case "alt" -> GLFW.GLFW_MOD_ALT;
            default -> throw new IllegalArgumentException("unknown modifier " + a[i]);
        };
        return mods;
    }

    private static int keyCode(String name) {
        String n = name.toUpperCase(Locale.ROOT);
        return switch (n) {
            case "ESC", "ESCAPE" -> GLFW.GLFW_KEY_ESCAPE;
            case "ENTER", "RETURN" -> GLFW.GLFW_KEY_ENTER;
            case "BACKSPACE" -> GLFW.GLFW_KEY_BACKSPACE;
            case "TAB" -> GLFW.GLFW_KEY_TAB;
            case "SPACE" -> GLFW.GLFW_KEY_SPACE;
            case "DELETE" -> GLFW.GLFW_KEY_DELETE;
            case "SHIFT" -> GLFW.GLFW_KEY_LEFT_SHIFT;
            case "CTRL", "CONTROL" -> GLFW.GLFW_KEY_LEFT_CONTROL;
            case "ALT" -> GLFW.GLFW_KEY_LEFT_ALT;
            case "UP" -> GLFW.GLFW_KEY_UP;
            case "DOWN" -> GLFW.GLFW_KEY_DOWN;
            case "LEFT" -> GLFW.GLFW_KEY_LEFT;
            case "RIGHT" -> GLFW.GLFW_KEY_RIGHT;
            case "PAGEUP" -> GLFW.GLFW_KEY_PAGE_UP;
            case "PAGEDOWN" -> GLFW.GLFW_KEY_PAGE_DOWN;
            case "HOME" -> GLFW.GLFW_KEY_HOME;
            case "KP0" -> GLFW.GLFW_KEY_KP_0;
            case "F7" -> GLFW.GLFW_KEY_F7;
            case "END" -> GLFW.GLFW_KEY_END;
            default -> {
                if (n.length() == 1 && n.charAt(0) >= 'A' && n.charAt(0) <= 'Z') yield GLFW.GLFW_KEY_A + (n.charAt(0) - 'A');
                if (n.length() == 1 && n.charAt(0) >= '0' && n.charAt(0) <= '9') yield n.charAt(0) == '0' ? GLFW.GLFW_KEY_0 : GLFW.GLFW_KEY_1 + (n.charAt(0) - '1'); // SDL scancodes put 0 after 9
                if (n.matches("F([1-9]|1[0-2])")) yield GLFW.GLFW_KEY_F1 + Integer.parseInt(n.substring(1)) - 1;
                throw new IllegalArgumentException("unknown key " + name);
            }
        };
    }

    private void pollCommandsFile() {
        try {
            long size = Files.size(commands);
            if (size <= commandsRead) return;
            byte[] all = Files.readAllBytes(commands);
            String fresh = new String(all, (int) commandsRead, all.length - (int) commandsRead, StandardCharsets.UTF_8);
            int lastNl = fresh.lastIndexOf('\n');
            if (lastNl < 0) return; // wait for a complete line
            commandsRead += fresh.substring(0, lastNl + 1).getBytes(StandardCharsets.UTF_8).length;
            queue.addAll(List.of(fresh.substring(0, lastNl).split("\n")));
        } catch (IOException e) {
            LOG.warn("[NEI-SMOKE] cannot read {}: {}", commands, e.toString());
        }
    }

    /**
     * Writes NEI's and JEI's recipe count per JEI category to {@code nei-smoketest/jei-gap.txt} (uid, NEI, JEI, read|nei;
     * tools/prism-tests/gap-list.py reads it) and fails for each category where NEI has fewer recipes than JEI, unless
     * {@code nei-smoketest/jei-gap-known.txt} lists its uid with a gap at least this big ("uid max reason"; prism-run.sh
     * copies the instance's docs/jei-gap/known-<instance>.txt there).
     */
    private void jeiGap() throws Exception {
        final List<String> rows;
        try {
            @SuppressWarnings("unchecked")
            final List<String> r = (List<String>) Class.forName("codechicken.nei.jei.NEIJeiPlugin").getMethod("coverage").invoke(null);
            rows = r;
        } catch (ClassNotFoundException | NoSuchMethodException | LinkageError e) {
            report("SKIP jeigap: " + e);
            return;
        }
        Files.write(dir.resolve("jei-gap.txt"), rows, StandardCharsets.UTF_8);
        if (rows.isEmpty()) {
            errors++;
            report("ERROR jeigap: no JEI runtime or no recipe index");
            return;
        }
        final java.util.Map<String, Long> known = new java.util.HashMap<>(); // uid -> the biggest gap allowed
        final Path knownFile = dir.resolve("jei-gap-known.txt");
        if (Files.exists(knownFile)) {
            for (String l : Files.readAllLines(knownFile, StandardCharsets.UTF_8)) {
                final String t = l.strip();
                if (t.isEmpty() || t.startsWith("#")) continue;
                final String[] w = t.split("\\s+");
                known.put(w[0], w.length > 1 && w[1].matches("\\d+") ? Long.parseLong(w[1]) : 0L);
            }
        } else {
            report("NOTE jeigap: no jei-gap-known.txt, every gap fails");
        }
        int gaps = 0, fresh = 0;
        for (String row : rows) {
            final String[] c = row.split("\t");
            final long nei = Long.parseLong(c[1]), jei = Long.parseLong(c[2]);
            if (nei >= jei) continue;
            gaps++;
            if (known.containsKey(c[0]) && jei - nei <= known.get(c[0])) continue;
            fresh++;
            fails++;
            report("FAIL " + section + ": " + c[0] + " has as many recipes in NEI as in JEI (" + c[3] + (known.containsKey(c[0]) ? ", known gap up to " + known.get(c[0]) : "")
                    + ")  -> got: NEI " + nei + ", JEI " + jei);
        }
        if (fresh == 0) {
            passes++;
            report("PASS " + section + ": no JEI category has fewer recipes in NEI than in JEI, apart from jei-gap-known.txt ("
                    + rows.size() + " categories, " + gaps + " known gaps)");
        }
    }

    /** Drops the rest of the current section (up to the next {@code section} or {@code quit}), for requires / unless. */
    private void skipSection(String line) {
        int dropped = 0;
        while (!queue.isEmpty() && !queue.peek().strip().startsWith("section ") && !queue.peek().strip().equals("quit")) {
            queue.poll();
            dropped++;
        }
        report("SKIP the rest of the section: " + line + " (" + dropped + " lines)");
    }

    private synchronized void report(String msg) {
        LOG.info("[NEI-SMOKE] {}", msg);
        try {
            Files.writeString(out, msg + "\n", StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }
}
