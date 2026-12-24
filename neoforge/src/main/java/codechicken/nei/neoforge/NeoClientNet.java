package codechicken.nei.neoforge;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The client-only half of {@link NeoPlatform}: networking and fluid tooltips. A dedicated server checks the whole of
 * NeoPlatform when it loads it, so a client level or player passed as a Level or Player there stops the server.
 */
final class NeoClientNet {

    private NeoClientNet() {}

    static void send(CustomPacketPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    static boolean has(CustomPacketPayload.Type<?> type) {
        final var connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(type.id());
    }
}
