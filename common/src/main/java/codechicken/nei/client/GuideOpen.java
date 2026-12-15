package codechicken.nei.client;

import codechicken.nei.NotEnoughItems;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.ResourceLocation;

/**
 * The Guide button of NEI's options: opens NEI Rewrite's in-game guide through GuideME. GuideME is called by name, so NEI
 * builds without it and the option shows only while the mod is installed.
 */
public final class GuideOpen {

    private static final String MOD = "guideme";

    private GuideOpen() {}

    /** Whether GuideME is installed. */
    public static boolean available() {
        try {
            return NotEnoughItems.platform().isModLoaded(MOD);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Opens the guide's home page; does nothing without GuideME or outside a world (GuideME needs a player). */
    public static void open() {
        final Player player = Minecraft.getInstance().player;
        if (player == null || !available()) return;
        try {
            final ResourceLocation id = ResourceLocation.fromNamespaceAndPath(NotEnoughItems.MODID, "guide");
            Class.forName("guideme.GuidesCommon").getMethod("openGuide", Player.class, id.getClass()).invoke(null, player, id);
        } catch (Throwable t) {
            NotEnoughItems.LOGGER.warn("Could not open the guide", t);
        }
    }
}
