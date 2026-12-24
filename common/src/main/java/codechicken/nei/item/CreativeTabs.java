package codechicken.nei.item;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;

/**
 * Builds the contents of the creative tabs one tab at a time. The game builds all of them in one call
 * ({@code CreativeModeTabs.tryRebuildTabContents}), which takes seconds in a big pack; {@link codechicken.nei.ItemList}
 * spreads the same work over several ticks with this. On Fabric the game's call still runs at the end, with the tab
 * builds in it skipped by a hook ({@link #builtAlready}); on Forge and NeoForge that call does nothing but build tabs, so
 * the game is only told that they are built.
 */
public final class CreativeTabs {

    private CreativeTabs() {}

    /** The game's note of what the tabs were last built for (a private static field of CreativeModeTabs), or null. */
    private static final Field CACHED = cachedField();

    private static Field cachedField() {
        try {
            Field found = null;
            for (Field f : CreativeModeTabs.class.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == CreativeModeTab.ItemDisplayParameters.class) {
                    if (found != null) return null; // two such fields: this is not the game this was written for
                    found = f;
                }
            }
            if (found != null) found.setAccessible(true);
            return found;
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * Starts a build for what the creative inventory would show the player now. Null when the tabs are built for that
     * already, when there is no world, or when the game's note can't be reached (the caller then lets the game build
     * them in one call).
     */
    public static Build begin() {
        final Minecraft mc = Minecraft.getInstance();
        final var level = mc.level;
        if (CACHED == null || level == null) return null;
        // the creative inventory's own rule, so that it finds the tabs built when it opens
        final boolean hasPermissions = mc.player != null && mc.options.operatorItemsTab().get() && mc.player.canUseGameMasterBlocks();
        final var params = new CreativeModeTab.ItemDisplayParameters(level.enabledFeatures(), hasPermissions, level.registryAccess());
        if (current(params)) return null;
        return new Build(params);
    }

    private static boolean current(CreativeModeTab.ItemDisplayParameters params) {
        try {
            final var cached = (CreativeModeTab.ItemDisplayParameters) CACHED.get(null);
            return cached != null && !cached.needsUpdate(params.enabledFeatures(), params.hasPermissions(), params.holders());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** On Fabric the game's own call has to finish a build (Fabric API numbers the tabs' pages at its end). */
    private static final boolean FABRIC = CreativeTabs.class.getClassLoader().getResource("net/fabricmc/loader/api/FabricLoader.class") != null;

    /** True once a loader's hook has asked {@link #builtAlready}: the game's own call can then finish a build. */
    private static boolean hooked;
    /** The build whose tabs the game's call must not build again. Only set on the client thread, inside that call. */
    private static Build finishing;

    /**
     * Asked by a loader's hook at the start of every tab build. True when the tab was built for the same parameters by
     * the build that is being finished now, so that the game's call only does what it does besides building tabs.
     */
    public static boolean builtAlready(CreativeModeTab tab, CreativeModeTab.ItemDisplayParameters params) {
        hooked = true;
        final Build build = finishing;
        return build != null && build.built.contains(tab)
                && !build.params.needsUpdate(params.enabledFeatures(), params.hasPermissions(), params.holders());
    }

    /**
     * The connection to the world NEI built the tabs for, until the creative inventory opens there. That screen only fills
     * its search when its own request built the tabs, so without {@link #fillSearch} the search stayed empty.
     */
    private static volatile java.lang.ref.WeakReference<Object> searchStale;

    /** NEI had the tabs built, so the creative inventory won't fill its search itself. */
    public static void builtByNei() {
        final Minecraft mc = Minecraft.getInstance();
        searchStale = new java.lang.ref.WeakReference<>(mc.getConnection());
        mc.execute(() -> {
            if (codechicken.nei.client.Screens.current() instanceof CreativeModeInventoryScreen) fillSearch();
        });
    }

    /** Called before the creative inventory opens: fills its search if NEI built the tabs. The game indexes in the background. */
    public static void fillSearch() {
        final Minecraft mc = Minecraft.getInstance();
        final var stale = searchStale;
        if (stale == null || mc.level == null || mc.getConnection() == null) return;
        searchStale = null;
        if (stale.get() != mc.getConnection()) return; // the tabs are another world's: the screen builds them again itself
        codechicken.nei.client.ClientPlatform.HOLDER.get().fillCreativeSearch(mc.getConnection().searchTrees(), mc.level.registryAccess());
    }

    /** One build of every tab, in the game's order: the tabs of items first, then the others (search, hotbar, inventory). */
    public static final class Build {

        private final CreativeModeTab.ItemDisplayParameters params;
        private final List<CreativeModeTab> tabs = new ArrayList<>();
        private final java.util.Set<CreativeModeTab> built = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        private int next;

        private Build(CreativeModeTab.ItemDisplayParameters params) {
            this.params = params;
            for (CreativeModeTab tab : BuiltInRegistries.CREATIVE_MODE_TAB) {
                if (tab.getType() == CreativeModeTab.Type.CATEGORY) tabs.add(tab);
            }
            for (CreativeModeTab tab : BuiltInRegistries.CREATIVE_MODE_TAB) {
                if (tab.getType() != CreativeModeTab.Type.CATEGORY) tabs.add(tab);
            }
        }

        /**
         * Builds the next tab. True once every tab is built (the game is told, so it does not build them again), or once
         * the game built them itself meanwhile. A tab that throws ends the build with that exception.
         */
        public float progress() {
            return tabs.isEmpty() ? 1f : Math.min(1f, (float) next / tabs.size());
        }

        public boolean step() {
            if (current(params)) return true;
            if (next < tabs.size()) {
                final CreativeModeTab tab = tabs.get(next++);
                tab.buildContents(params);
                built.add(tab);
            }
            if (next < tabs.size()) return false;
            if (hooked) {
                // The game's own call, with every tab build in it skipped: what other mods do at its end still happens
                // (Fabric API numbers the tabs' pages there, and the creative inventory fails to open without them).
                finishing = this;
                try {
                    if (CreativeModeTabs.tryRebuildTabContents(params.enabledFeatures(), params.hasPermissions(), params.holders())) builtByNei();
                } finally {
                    finishing = null;
                }
                return true;
            }
            // Without the hook on Fabric the game is not told: it builds the tabs once more when it is asked, pages included.
            if (FABRIC) return true;
            try {
                CACHED.set(null, params);
                builtByNei();
            } catch (ReflectiveOperationException | RuntimeException e) {
                // the game then builds them once more when it is asked
            }
            return true;
        }
    }
}
