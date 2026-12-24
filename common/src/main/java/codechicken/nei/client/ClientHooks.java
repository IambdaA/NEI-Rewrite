package codechicken.nei.client;

import com.mojang.blaze3d.vertex.PoseStack;

import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.api.API;
import codechicken.nei.item.FluidDisplay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.phys.Vec3;

/**
 * The one door from the mod loaders into the client code. Each loader module listens for its own events (NeoForge's event
 * bus, Fabric API callbacks, a few mixins) and calls these methods; nothing in here knows which loader it is.
 * Methods that return {@code boolean} return true to cancel the event.
 */
public final class ClientHooks {

    private ClientHooks() {}

    /** Reads the config and registers what NEI itself adds to the API; the loader then lets other mods register. */
    public static void setup() {
        NEIConfig.SPEC.load(NotEnoughItems.platform().configDir().resolve("notenoughitems-client.json"));
        NEIConfig.GAME_LANGUAGE = () -> net.minecraft.client.Minecraft.getInstance().getLanguageManager().getSelected();
        // the fluid display items (JEI bridge) get a subset of their own
        API.addSubset("Fluids", entry -> FluidDisplay.is(entry.stack));
    }

    /** End of a client tick. */
    public static void tick() {
        codechicken.nei.recipe.RecipeIndex.prewarm();
        Toolbar.onTick();
        ReleaseNotice.onTick();
        TerminalSearchSync.onTick();
        AutoCraft.onTick();
        NetworkPull.onTick();
        Magnet.onTick();
        VillagerTrades.onTick();
        MobOverlay.onTick();
        CreativePlus.onTick();
        HighlightTips.onTick();
        codechicken.nei.ItemList.preload();
        codechicken.nei.ItemList.prepareTooltips();
        codechicken.nei.ApiEvents.onTick(ViewerCalls::hovered);
        codechicken.nei.ApiEvents.treeTick(ApiHooks::treeGroup);
        InventorySearch.onTick();
        // a language change or resource reload makes a new Language: names and tooltip text are made again
        final Object language = net.minecraft.locale.Language.getInstance();
        if (lastLanguage != null && language != lastLanguage) codechicken.nei.ItemList.refresh();
        lastLanguage = language;
        // leaving a world: write the queued saves (bookmarks, favorites ...) before the next world loads its own files
        final boolean inWorld = net.minecraft.client.Minecraft.getInstance().level != null;
        if (wasInWorld && !inWorld) codechicken.nei.SafeFile.flush();
        wasInWorld = inWorld;
    }

    private static boolean wasInWorld;
    private static Object lastLanguage;

    public static void screenInit(Screen screen) {
        NEIClientEvents.onInit(ScreenEv.init(screen));
    }

    /** The mouse and frame time of the latest {@link #renderPre}: NeoForge's Background event does not carry them. */
    private static int frameMouseX;
    private static int frameMouseY;
    private static float framePartial;

    /** Before a screen draws; true skips drawing it. */
    public static boolean renderPre(Screen screen, GuiGraphics g, int mx, int my, float partialTick) {
        frameMouseX = mx;
        frameMouseY = my;
        framePartial = partialTick;
        final ScreenEv e = ScreenEv.render(screen, g, mx, my, partialTick);
        NEIClientEvents.onRenderPre(e);
        return e.isCanceled();
    }

    /**
     * Right after the screen's dimmed background, before it draws slots, tooltips, potion effects and the carried item:
     * NEI's panels are drawn here so those end up over them (NeoForge {@code ContainerScreenEvent.Render.Background}, which JEI
     * uses for its own panels; a mixin on Fabric).
     */
    public static void renderBackground(Screen screen, GuiGraphics g) {
        renderBackground(screen, g, frameMouseX, frameMouseY, framePartial);
    }

    /** Like {@link #renderBackground(Screen, GuiGraphics)} for a loader that knows the mouse (Fabric's mixin). */
    public static void renderBackground(Screen screen, GuiGraphics g, int mx, int my, float partialTick) {
        // the container events come with the pose moved to the window's corner; the panels use screen coordinates
        final PoseStack pose = g.pose();
        final float z = pose.last().pose().m32();
        pose.pushPose();
        pose.setIdentity();
        pose.translate(0, 0, z);
        try {
            NEIClientEvents.onBackground(ScreenEv.render(screen, g, mx, my, partialTick));
        } finally {
            pose.popPose();
        }
    }

    /** Right after the screen drew its slots, before the carried item and the tooltips. The pose may be at the window's corner. */
    public static void renderSlots(Screen screen, GuiGraphics g) {
        final PoseStack pose = g.pose();
        final float z = pose.last().pose().m32();
        pose.pushPose();
        pose.setIdentity();
        pose.translate(0, 0, z);
        InventorySearch.drawSlots(g, screen);
        pose.popPose();
    }

    /** True while the Alt hotkey box stands in for vanilla's slot tooltip; the loader glue then drops the vanilla one. */
    public static boolean suppressVanillaTooltip() {
        return NEIClientEvents.suppressVanillaTooltip();
    }

    /** After a screen drew: NEI's panels, windows and tooltips go on top. */
    public static void renderPost(Screen screen, GuiGraphics g, int mx, int my, float partialTick) {
        final ScreenEv e = ScreenEv.render(screen, g, mx, my, partialTick);
        NEIClientEvents.onRender(e);
        HighlightTips.onScreenFrame(e);
        TreeShot.onFrame(); // the picture is finished now
        ItemIconDumper.onFrame(); // the Item Panel's PNG icons (NEI's GuiItemIconDumper), read back the same way
    }

    public static boolean mousePressed(Screen screen, double mx, double my, int button) {
        final ScreenEv e = ScreenEv.mouse(screen, mx, my, button);
        NEIClientEvents.onMousePressed(e);
        return e.isCanceled();
    }

    public static void mousePressedPost(Screen screen, double mx, double my, int button) {
        NEIClientEvents.onMousePressedPost(ScreenEv.mouse(screen, mx, my, button));
    }

    public static boolean mouseReleased(Screen screen, double mx, double my, int button) {
        final ScreenEv e = ScreenEv.mouse(screen, mx, my, button);
        NEIClientEvents.onMouseReleased(e);
        return e.isCanceled();
    }

    public static boolean mouseScrolled(Screen screen, double mx, double my, double scrollY) {
        final ScreenEv e = ScreenEv.scroll(screen, mx, my, scrollY);
        NEIClientEvents.onMouseScrolled(e);
        return e.isCanceled();
    }

    public static boolean keyPressed(Screen screen, int key, int scan, int modifiers) {
        final ScreenEv e = ScreenEv.key(screen, key, scan, modifiers);
        NEIClientEvents.onKeyPressed(e);
        return e.isCanceled();
    }

    public static void keyReleased(Screen screen, int key, int scan, int modifiers) {
        NEIClientEvents.onKeyReleased(ScreenEv.key(screen, key, scan, modifiers));
    }

    public static boolean charTyped(Screen screen, int codePoint, int modifiers) {
        final ScreenEv e = ScreenEv.chr(screen, codePoint, modifiers);
        NEIClientEvents.onCharTyped(e);
        return e.isCanceled();
    }

    /** A screen is about to open; true cancels it (the creative inventory is replaced by the extended one). */
    public static boolean screenOpening(Screen next) {
        if (CreativePlus.onOpening(next)) return true;
        if (next instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen) codechicken.nei.item.CreativeTabs.fillSearch();
        return false;
    }

    /** The mouse wheel turned with no screen open; true cancels it. */
    public static boolean worldScroll(double dy) {
        return CreativePlus.onScroll(dy);
    }

    /** The in-game HUD was drawn. */
    public static void hud(GuiGraphics g) {
        HighlightTips.onHud(g);
    }

    /** The level was drawn (translucent part done); {@code pose} is rotated by the camera but not moved. */
    public static void renderWorld(PoseStack pose, Vec3 camera) {
        MobOverlay.renderWorld(pose, camera);
    }
}
