package codechicken.nei.client;

import codechicken.nei.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * As in NEI ({@code WorldOverlayRenderer}): the mob spawn overlay (F7). In the blocks around the player (GTNH: 32 to each
 * side, 16 up and down, both options) a mark is drawn on every block where a monster could spawn: red where it can spawn at
 * any time of day, yellow where only at night (the sky light is 8 or more). The mark is an X, a Square or, as in GTNH's
 * default, Connected: a light tint with an outline around each area of one colour. A spot counts when the spawn placement of a zombie is fine there, the block light is
 * within the dimension's limit, nothing stands in the way and there is no liquid.
 *
 * Drawn with the game's gizmos, which a client tick may emit (they stay for that tick). The cells are worked out every
 * ten ticks, the lines are handed over again every tick.
 */
final class MobOverlay {

    /** Ticks between the end of one scan and the start of the next. */
    private static final int REBUILD_TICKS = 10;
    /** Columns looked at per tick: a scan of a wide area is spread over several ticks instead of one long stall. */
    private static final int COLUMNS_PER_TICK = 250;
    private static final float TINT_ALPHA = 0.15F;
    private static final float MARK_ALPHA = 0.45F;
    private static final double OUTLINE = 1.0 / 16;
    private static final double SQUARE_HALF = 7.0 / 64;
    /** Longer than a tick (50 ms) so the lines stay on screen between ticks. */
    private static final int PERSIST_MS = 80;
    private static final int RED = 0xFFFF0000;
    private static final int YELLOW = 0xFFFFFF00;

    /** One spawn spot: its block, the level height of its top (a snow layer lifts it), colour, and Connected-style edge mask (1=W, 2=E, 4=N, 8=S). */
    private record Cell(int bx, int by, int bz, double y, boolean night, byte edges) {

        double x() {
            return bx;
        }

        double z() {
            return bz;
        }
    }

    /** The zombie, looked up by id: 26.2 has no {@code EntityType.ZOMBIE} constant. */
    private static final Identifier ZOMBIE_ID = Identifier.fromNamespaceAndPath("minecraft", "zombie");

    private static boolean on;
    private static ClientLevel lastLevel;
    private static List<Cell> CELLS = new ArrayList<>();
    /** The blocks of {@link #CELLS} by position, true where mobs spawn only at night: the Connected style looks up neighbours here. */
    private static final Map<Long, Boolean> BY_POS = new HashMap<>();
    private static long builtAt = -1000L;
    private static int cellsVersion;
    // a scan in progress: it fills scanOut a few columns per tick, and replaces CELLS when it is done
    private static int scanIndex = -1;
    private static int scanReach, scanVert;
    private static BlockPos scanCenter;
    private static List<Cell> scanOut;

    private MobOverlay() {}

    private static void say(boolean enabled) {
        final var player = Minecraft.getInstance().player;
        if (player == null) return;
        // NEI's nei.chat.moboverlay.0 / .1: red "Off", dark green "On"
        player.sendSystemMessage(Lang.of("nei.mobs.overlay")
                .append(Lang.of(enabled ? "nei.mobs.on" : "nei.mobs.off").withStyle(style -> style.withColor(enabled ? 0x00AA00 : 0xFF5555))));
    }
    public static void onTick() {
        final Minecraft mc = Minecraft.getInstance();
        final ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            clear();
            lastLevel = null; // NEI's #1115: no reference to the old world once it is left
            return;
        }
        if (level != lastLevel) { // NEI's ClientHandler#loadWorld: a new world or dimension resets the overlay unless locked
            lastLevel = level;
            clear();
            if (!codechicken.nei.NEIConfig.OVERLAYS_LOCK.getAsBoolean()) on = false;
        }

        while (NEIKeys.WORLD_MOBS.consumeClick()) {
            on = !on;
            clear();
            say(on);
        }
        if (!on) return;
        if (mc.player.hasEffect(MobEffects.BLINDNESS)) { // NEI's #1186: the fog hides it
            clear();
            return;
        }

        try {
            final long time = level.getGameTime();
            if (scanIndex < 0 && (time - builtAt >= REBUILD_TICKS || time < builtAt)) {
                startScan(mc.player.blockPosition());
            }
            if (scanIndex >= 0) {
                scan(level);
                if (scanIndex < 0) builtAt = time;
            }
            // The tick event fires after vanilla closed its per-tick gizmo scope; outside a scope the gizmos go to a
            // no-op collector, so open the client's per-tick scope again here.
            try (var scope = mc.collectPerTickGizmos()) {
                draw(new Sink() {
                    @Override
                    public void line(double x1, double y1, double z1, double x2, double y2, double z2, int argb) {
                        Gizmos.line(new Vec3(x1, y1, z1), new Vec3(x2, y2, z2), argb).persistForMillis(PERSIST_MS);
                    }

                    @Override
                    public void quad(double x0, double z0, double x1, double z1, double y, int argb) {
                        Gizmos.rect(new Vec3(x0, y, z0), new Vec3(x1, y, z0), new Vec3(x1, y, z1), new Vec3(x0, y, z1), GizmoStyle.fill(argb))
                                .persistForMillis(PERSIST_MS);
                    }
                });
            }
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.warn("Mob spawn overlay failed, switching it off", e);
            mc.player.sendSystemMessage(Lang.of("nei.mobs.failed", String.valueOf(e)));
            on = false;
            CELLS.clear();
        }
    }

    /** Where {@link #draw} puts lines and flat squares: gizmos in the game's world on 26.x, buffers on the older versions. */
    private interface Sink {
        void line(double x1, double y1, double z1, double x2, double y2, double z2, int argb);

        /** A flat square on the plane {@code y}, between the corners (x0, z0) and (x1, z1). */
        void quad(double x0, double z0, double x1, double z1, double y, int argb);
    }

    private static void clear() {
        CELLS.clear();
        BY_POS.clear();
        cellsVersion++;
        scanIndex = -1;
        scanOut = null;
        scanCenter = null;
        builtAt = -1000L;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    private static int withAlpha(int rgb, float alpha) {
        return (int) (alpha * 255) << 24 | rgb & 0xFFFFFF;
    }

    /** Draws every cell in the chosen style. */
    private static void draw(Sink sink) {
        final int style = NEIConfig.MOB_STYLE.getAsInt(); // 0 X, 1 Connected, 2 Square
        for (Cell c : CELLS) {
            final int rgb = c.night() ? YELLOW : RED;
            final double x = c.x();
            final double z = c.z();
            if (style == 0) {
                sink.line(x, c.y(), z, x + 1, c.y(), z + 1, rgb);
                sink.line(x + 1, c.y(), z, x, c.y(), z + 1, rgb);
            } else if (style == 2) {
                sink.quad(x + 0.5 - SQUARE_HALF, z + 0.5 - SQUARE_HALF, x + 0.5 + SQUARE_HALF, z + 0.5 + SQUARE_HALF, c.y(), withAlpha(rgb, MARK_ALPHA));
            } else {
                sink.quad(x, z, x + 1, z + 1, c.y(), withAlpha(rgb, TINT_ALPHA));
                final int mark = withAlpha(rgb, MARK_ALPHA);
                final byte edges = c.edges();
                // an outline strip along each side where the next block is not part of the same area (precomputed at scan end)
                if ((edges & 1) != 0) sink.quad(x, z, x + OUTLINE, z + 1, c.y(), mark);
                if ((edges & 2) != 0) sink.quad(x + 1 - OUTLINE, z, x + 1, z + 1, c.y(), mark);
                if ((edges & 4) != 0) sink.quad(x, z, x + 1, z + OUTLINE, c.y(), mark);
                if ((edges & 8) != 0) sink.quad(x, z + 1 - OUTLINE, x + 1, z + 1, c.y(), mark);
            }
        }
    }

    private static void startScan(BlockPos center) {
        scanCenter = center;
        scanReach = NEIConfig.MOB_RANGE.get();
        scanVert = NEIConfig.MOB_RANGE_VERTICAL.get();
        scanOut = new ArrayList<>();
        scanIndex = 0;
    }

    /**
     * NEI's {@code buildMobSpawnOverlay}: the cells around the scan's centre, column by column up to the surface, a slice of
     * columns per tick. The marks on screen stay the ones of the last complete scan until this one is done.
     */
    private static void scan(ClientLevel level) {
        final int minY = level.getMinY();
        final int maxY = level.getMaxY();
        final int y0 = Math.max(minY, Math.min(scanCenter.getY(), maxY - scanVert) - scanVert);
        final int blockLimit = level.dimensionType().monsterSpawnBlockLightLimit();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        final int side = 2 * scanReach + 1;
        final int end = Math.min(side * side, scanIndex + COLUMNS_PER_TICK);
        for (; scanIndex < end; scanIndex++) {
            final int x = scanCenter.getX() - scanReach + scanIndex / side;
            final int z = scanCenter.getZ() - scanReach + scanIndex % side;
            if (!level.hasChunkAt(pos.set(x, scanCenter.getY(), z))) continue;
            if (noMonsters(level.getBiome(pos.set(x, scanCenter.getY(), z)).value().getMobSettings())) continue;

            final int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z); // first free block above the surface
            for (int y = y0; y <= Math.min(y0 + 2 * scanVert, maxY - 1) && y <= top; y++) {
                pos.set(x, y, z);
                final int mode = spawnMode(level, pos, blockLimit);
                if (mode == 0) continue;
                scanOut.add(new Cell(x, y, z, y + yOffset(level, pos), mode == 1, (byte) 0));
            }
        }
        if (scanIndex >= side * side) { // done: precompute Connected-style neighbour edges once, then swap
            BY_POS.clear();
            for (int i = 0, n = scanOut.size(); i < n; i++) {
                final Cell c = scanOut.get(i);
                BY_POS.put(key(c.bx(), c.by(), c.bz()), c.night());
            }
            for (int i = 0, n = scanOut.size(); i < n; i++) {
                final Cell c = scanOut.get(i);
                final Boolean mode = c.night();
                int edges = 0;
                if (!mode.equals(BY_POS.get(key(c.bx() - 1, c.by(), c.bz())))) edges |= 1;
                if (!mode.equals(BY_POS.get(key(c.bx() + 1, c.by(), c.bz())))) edges |= 2;
                if (!mode.equals(BY_POS.get(key(c.bx(), c.by(), c.bz() - 1)))) edges |= 4;
                if (!mode.equals(BY_POS.get(key(c.bx(), c.by(), c.bz() + 1)))) edges |= 8;
                scanOut.set(i, new Cell(c.bx(), c.by(), c.bz(), c.y(), c.night(), (byte) edges));
            }
            CELLS = scanOut;
            cellsVersion++;
            scanOut = null;
            scanIndex = -1;
        }
    }

    /**
     * Whether this biome's spawn list has no monsters. A client that was not sent the spawn lists (1.21.1) sees every list
     * empty; that says nothing, so then the biome is not skipped (the spawn checks below still apply).
     */
    private static boolean noMonsters(MobSpawnSettings settings) {
        if (!settings.getMobs(MobCategory.MONSTER).isEmpty()) return false;
        for (MobCategory category : MobCategory.values()) {
            if (!settings.getMobs(category).isEmpty()) return true;
        }
        return false;
    }

    /** NEI's {@code getOverlayYOffset}: a snow layer lifts the X onto its top. */
    private static double yOffset(ClientLevel level, BlockPos pos) {
        final BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof SnowLayerBlock) return state.getValue(SnowLayerBlock.LAYERS) / 8.0 + 0.02;
        return 0.02;
    }

    /** NEI's {@code getSpawnMode}: 0 no spawn, 1 only at night, 2 at any time. */
    private static int spawnMode(ClientLevel level, BlockPos pos, int blockLimit) {
        if (level.getBrightness(LightLayer.BLOCK, pos) > blockLimit) return 0;
        final EntityType<?> zombie = BuiltInRegistries.ENTITY_TYPE.getValue(ZOMBIE_ID);
        if (!SpawnPlacements.getPlacementType(zombie).isSpawnPositionOk(level, pos, zombie)) return 0;

        final AABB box = new AABB(pos.getX() + 0.2, pos.getY() + 0.01, pos.getZ() + 0.2, pos.getX() + 0.8, pos.getY() + 1.8,
                pos.getZ() + 0.8);
        if (!level.noCollision(box) || level.containsAnyLiquid(box)) return 0;

        return level.getBrightness(LightLayer.SKY, pos) >= 8 ? 1 : 2;
    }
}
