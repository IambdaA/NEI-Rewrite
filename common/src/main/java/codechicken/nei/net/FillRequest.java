package codechicken.nei.net;

import codechicken.nei.NotEnoughItems;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The "+" on a GregTech machine recipe: the server moves the recipe's inputs into the machine whose screen is open
 * ({@link MachineFill}). Only 1.20.1 has it, the version GregTech CEu Modern's releases are for.
 *
 * @param addOne one craft more than the machine holds; otherwise as many as fit
 */
public record FillRequest(int containerId, ResourceLocation recipe, boolean addOne) implements NEIPacket {

    public static final PacketType<FillRequest> TYPE =
            new PacketType<>(new ResourceLocation(NotEnoughItems.MODID, "fill_machine"), FillRequest::decode);

    static FillRequest decode(FriendlyByteBuf buf) {
        return new FillRequest(buf.readVarInt(), buf.readResourceLocation(), buf.readBoolean());
    }

    @Override
    public PacketType<FillRequest> type() {
        return TYPE;
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(containerId);
        buf.writeResourceLocation(recipe);
        buf.writeBoolean(addOne);
    }
}
