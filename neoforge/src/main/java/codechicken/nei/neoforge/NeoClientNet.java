package codechicken.nei.neoforge;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The client-only half of {@link NeoPlatform}: networking and fluid tooltips. A dedicated server checks the whole of
 * NeoPlatform when it loads it, so a client level or player passed as a Level or Player there stops the server.
 */
final class NeoClientNet {

    private NeoClientNet() {}

    static void send(CustomPacketPayload payload) {
        ClientPacketDistributor.sendToServer(payload);
    }

    static boolean has(CustomPacketPayload.Type<?> type) {
        final var connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(type);
    }

    static java.util.List<net.minecraft.network.chat.Component> fluidTooltip(net.minecraft.world.level.material.Fluid fluid,
            boolean advanced) {
        final var mc = Minecraft.getInstance();
        final java.util.List<net.minecraft.network.chat.Component> lines = new java.util.ArrayList<>();
        final var stack = new net.neoforged.neoforge.fluids.FluidStack(fluid, 1000);
        lines.add(stack.getHoverName());
        net.neoforged.neoforge.event.EventHooks.onFluidTooltip(stack, mc.player, lines,
                advanced ? net.minecraft.world.item.TooltipFlag.ADVANCED : net.minecraft.world.item.TooltipFlag.NORMAL,
                net.minecraft.world.item.Item.TooltipContext.of(mc.level));
        return lines.subList(1, lines.size());
    }
}
