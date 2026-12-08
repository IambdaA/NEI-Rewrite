package codechicken.nei.client;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;

import codechicken.nei.ItemList;
import codechicken.nei.Lang;
import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.item.ItemEntry;
import codechicken.nei.recipe.RecipeJsonWriter;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * NEI's Item Panel dump in PNG mode (Tools > Data Dumps): every listed item's icon as a PNG in
 * {@code dumps/itempanel_icons/}, at the size of the icon option ({@link #res()}), on a transparent background.
 *
 * NEI draws the icons into a screen of its own and cuts them out of the screenshot; this does the same with the
 * window's frame. The screen draws one screenful of icons (a grid of square cells) on black, then the same on white; each
 * frame is read back when it is complete ({@link #onFrame}), the two give the cells' transparency ({@link IconMatte}), the
 * cells are written, and the next screenful follows. Escape cancels.
 */
public final class ItemIconDumper {

    /** NEI's WARNING_SIZE: more than 4 items at 2048 pixels, 16 at 1024, 64 at 512 ... needs Shift. */
    static final int WARNING_SIZE = 16_777_216;
    /** The item panel's PNG mode in NEI's dump mode numbers (CSV, NBT, Json, PNG). */
    public static final int PNG = 3;
    private static final String FOLDER = "dumps/itempanel_icons";

    private static Job active;

    private ItemIconDumper() {}

    private static int minAxis() {
        final var window = Minecraft.getInstance().getWindow();
        return Math.min(window.getWidth(), window.getHeight());
    }

    /** NEI's icon size: 16 << index pixels; back to 16 if it is not smaller than the screen's smaller side. */
    public static int res() {
        int i = NEIConfig.DUMP_ICON_RES.getAsInt();
        if (i < 0 || (16 << i) >= minAxis()) {
            NEIConfig.DUMP_ICON_RES.set(0);
            i = 0;
        }
        return 16 << i;
    }

    /** The icon size button's text, e.g. "16x16". */
    public static String resText() {
        final int res = res();
        return res + "x" + res;
    }

    /** NEI's cycle: left click forward, right click backward, through the sizes that fit the screen. */
    public static void cycleRes(int delta) {
        // NEI: floor(log2(smaller side)) - 3 sizes
        final int count = Math.max(1, 31 - Integer.numberOfLeadingZeros(minAxis()) - 3);
        NEIConfig.DUMP_ICON_RES.set(Math.floorMod(NEIConfig.DUMP_ICON_RES.getAsInt() + delta, count));
    }

    static boolean warns(int items, int res) {
        return (long) items * res * res > WARNING_SIZE;
    }

    /** NEI's tooltip of the Dump button in PNG mode when the dump needs Shift; null otherwise. */
    public static List<Component> warningTip() {
        if (NEIConfig.DUMP_ITEMPANEL_MODE.getAsInt() != PNG) return null;
        final int items = ItemList.getFiltered().size();
        final int res = res();
        if (!warns(items, res)) return null;
        return List.of(
                Component.empty().append(Lang.of("nei.icondump.warning").withStyle(ChatFormatting.RED)) // only WARNING is red (NEI: §cWARNING§r)
                        .append(Lang.of("nei.icondump.about_to", items, res + "x" + res)),
                Lang.of("nei.icondump.hold_shift"));
    }

    private static boolean shiftHeld() {
        final var window = Minecraft.getInstance().getWindow();
        return InputConstants.isKeyDown(window.getWindow(), InputConstants.KEY_LSHIFT)
                || InputConstants.isKeyDown(window.getWindow(), InputConstants.KEY_RSHIFT);
    }

    /**
     * Starts the dump of the item list (NEI's ItemPanelDumper.dumpFile in PNG mode). Over the warning size it does
     * nothing unless Shift is held.
     */
    public static void start() {
        if (active != null) return;
        final Minecraft mc = Minecraft.getInstance();
        final List<ItemStack> items = new ArrayList<>();
        for (ItemEntry entry : ItemList.getFiltered()) items.add(entry.stack);
        final int res = res();
        if (warns(items.size(), res) && !shiftHeld()) return;

        final Path dir = mc.gameDirectory.toPath().resolve(FOLDER);
        try {
            Files.createDirectories(dir);
            try (var old = Files.list(dir)) {
                for (Path f : old.toList()) if (Files.isRegularFile(f)) Files.delete(f); // NEI empties the folder first
            }
        } catch (IOException e) {
            NotEnoughItems.LOGGER.error("Cannot empty {}", dir, e);
            say("nei.icondump.failed", String.valueOf(e.getMessage()));
            return;
        }
        if (items.isEmpty()) {
            say("nei.icondump.done", FOLDER);
            return;
        }
        active = new Job(items, res, dir, mc.screen);
        mc.setScreen(new IconScreen());
    }

    private static void say(String key, Object... args) {
        final var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Lang.of(key, args));
    }

    /** One dump: the items, the size, the folder, the screen to return to, and where the frames are. */
    private static final class Job {

        final List<ItemStack> items;
        final int res;
        final Path dir;
        final Screen back;
        int next; // the first item not written yet
        int cols; // the grid of the frame being drawn
        int count; // the items of the frame being drawn
        boolean white; // the frame being drawn has the white background (the black one has been read back)
        int[] overBlack; // the black frame's pixels (ARGB, row by row), until the white one is read back
        int blackW, blackH; // its size
        boolean capture; // a frame has been drawn and waits to be read back

        Job(List<ItemStack> items, int res, Path dir, Screen back) {
            this.items = items;
            this.res = res;
            this.dir = dir;
            this.back = back;
        }

        boolean done() {
            return next >= items.size();
        }
    }

    /** The screen that holds the frame while the icons are drawn (NEI's GuiItemIconDumper). */
    private static final class IconScreen extends Screen {

        IconScreen() {
            super(Lang.of("nei.icondump.title"));
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }

        /** Replaces the whole screen (no background of the world or of the screen behind): black, or white on the second pass. */
        @Override
        public void render(GuiGraphics g, int mx, int my, float partial) {
            final Job job = active;
            if (job == null || job.done()) return;
            final var window = Minecraft.getInstance().getWindow();
            g.fill(0, 0, window.getGuiScaledWidth() + 1, window.getGuiScaledHeight() + 1, job.white ? 0xFFFFFFFF : 0xFF000000);
            final float cell = (float) (job.res / window.getGuiScale()); // a cell in GUI pixels
            final float scale = cell / 16f; // an item is 16 GUI pixels
            job.cols = Math.max(1, window.getWidth() / job.res);
            final int rows = Math.max(1, window.getHeight() / job.res);
            int n = 0;
            for (int i = 0; i < job.cols * rows && job.next + i < job.items.size(); i++) {
                final float x = (i % job.cols) * cell;
                final float y = (i / job.cols) * cell;
                g.pose().pushPose();
                g.pose().translate(x, y, 0f);
                g.pose().scale(scale, scale, 1f);
                g.renderItem(job.items.get(job.next + i), 0, 0);
                g.pose().popPose();
                n++;
            }
            job.count = n;
            job.capture = true;
        }

        @Override
        public void onClose() {
            cancel();
        }
    }

    /**
     * Called by the window after each frame (ClientHooks.renderPost, after TreeShot): reads back a frame with icons. The
     * frame holds the finished screen then, so it is read here and the cells are written at once.
     */
    public static void onFrame() {
        final Job job = active;
        if (job == null || !job.capture) return;
        job.capture = false;
        final RenderTarget main = TreeShot.mainTarget();
        if (main == null) {
            cancel();
            say("nei.icondump.unsupported");
            return;
        }
        final int first = job.next;
        final int count = job.count;
        final NativeImage image = Screenshot.takeScreenshot(main); // 1.20.1 returns the picture (no callback)
        try {
            if (!job.white) { // keep the black frame, draw the same icons on white next
                job.blackW = image.getWidth();
                job.blackH = image.getHeight();
                job.overBlack = new int[job.blackW * job.blackH];
                for (int y = 0; y < job.blackH; y++) {
                    for (int x = 0; x < job.blackW; x++) job.overBlack[y * job.blackW + x] = TreeShot.argb(image, x, y);
                }
                job.white = true;
            } else {
                // the window changed size between the two frames: draw this screenful again
                if (image.getWidth() == job.blackW && image.getHeight() == job.blackH) writeCells(job, image, first, count);
                job.overBlack = null;
                job.white = false;
            }
        } catch (IOException | RuntimeException e) {
            NotEnoughItems.LOGGER.error("Error dumping item icons", e);
            cancel();
            say("nei.icondump.failed", String.valueOf(e.getMessage()));
            return;
        } finally {
            image.close();
        }
        if (job.done()) finish(job);
    }

    /**
     * Cuts each cell out of the two frames (the kept black one and {@code image}, the white one) and writes it as a PNG
     * with its transparency; the first cell is the item at {@code first}.
     */
    private static void writeCells(Job job, NativeImage image, int first, int count) throws IOException {
        final int w = image.getWidth();
        final int h = image.getHeight();
        for (int i = 0; i < count; i++) {
            final int x0 = (i % job.cols) * job.res;
            final int y0 = (i / job.cols) * job.res;
            final BufferedImage out = new BufferedImage(job.res, job.res, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < job.res && y0 + y < h; y++) {
                for (int x = 0; x < job.res && x0 + x < w; x++) {
                    out.setRGB(x, y, IconMatte.unmatte(job.overBlack[(y0 + y) * w + x0 + x], TreeShot.argb(image, x0 + x, y0 + y)));
                }
            }
            final String name = RecipeJsonWriter.cleanFileName(job.items.get(first + i).getHoverName().getString());
            ImageIO.write(out, "png", uniqueFile(job.dir, name).toFile());
        }
        job.next += count;
    }

    /** NEI's naming: name.png, then name_2.png, name_3.png ... for a repeated name. */
    private static Path uniqueFile(Path dir, String name) {
        Path file = dir.resolve(name + ".png");
        for (int i = 2; Files.exists(file); i++) file = dir.resolve(name + "_" + i + ".png");
        return file;
    }

    /** The screen goes back on the next tick: finish runs inside the frame's render pass, which must not change screens. */
    private static void finish(Job job) {
        active = null;
        final Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> mc.setScreen(job.back));
        say("nei.icondump.done", FOLDER);
    }

    private static void cancel() {
        final Job job = active;
        if (job == null) return;
        active = null;
        final Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> mc.setScreen(job.back));
        say("nei.icondump.cancelled");
    }
}
