package codechicken.nei.net;

import java.util.ArrayList;
import java.util.List;

import codechicken.nei.NotEnoughItems;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server-side autocrafting: the client asks the server to craft one recipe a number of times at the open menu, and the
 * server answers how many crafts it made and why it stopped. A client without the answer (a server without the mod)
 * crafts by clicks, as before. Common code: it loads on a dedicated server, so nothing from the client is touched here.
 */
public final class CraftPackets {

    /** Most item ids a request may name; a recipe grid has at most 9 inputs, the rest is slack. */
    public static final int MAX_PREFERRED = 64;
    /** Most crafts of one recipe in one request. */
    public static final int MAX_TIMES = 64;

    /** Why the server stopped. The order is the wire format. */
    public enum Reason {
        DONE, MISSING_INGREDIENT, RESULT_CHANGED, INVENTORY_FULL, UNSUPPORTED_MENU, BAD_RECIPE, BUSY, ERROR
    }

    private CraftPackets() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> typeOf(String path) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NotEnoughItems.MODID, path));
    }

    /** Craft {@code recipe} {@code times} times in the menu {@code containerId}; {@code preferred} are items the chain chose. */
    public record CraftRequest(int requestId, int containerId, ResourceLocation recipe, int times, List<ResourceLocation> preferred)
            implements CustomPacketPayload {

        public static final Type<CraftRequest> TYPE = typeOf("craft_request");
        public static final StreamCodec<RegistryFriendlyByteBuf, CraftRequest> CODEC = StreamCodec.of(CraftRequest::encode,
                CraftRequest::decode);

        static void encode(FriendlyByteBuf buf, CraftRequest m) {
            buf.writeVarInt(m.requestId);
            buf.writeVarInt(m.containerId);
            buf.writeResourceLocation(m.recipe);
            buf.writeVarInt(m.times);
            final int n = Math.min(m.preferred.size(), MAX_PREFERRED);
            buf.writeVarInt(n);
            for (int i = 0; i < n; i++) buf.writeResourceLocation(m.preferred.get(i));
        }

        static CraftRequest decode(FriendlyByteBuf buf) {
            final int requestId = buf.readVarInt();
            final int containerId = buf.readVarInt();
            final ResourceLocation recipe = buf.readResourceLocation();
            final int times = buf.readVarInt();
            final int n = Math.max(0, Math.min(buf.readVarInt(), MAX_PREFERRED));
            final List<ResourceLocation> preferred = new ArrayList<>(n);
            for (int i = 0; i < n; i++) preferred.add(buf.readResourceLocation());
            return new CraftRequest(requestId, containerId, recipe, times, preferred);
        }

        @Override
        public Type<CraftRequest> type() {
            return TYPE;
        }
    }

    /** How many crafts were made, why the server stopped, and the item that ran out ({@code missing} may be null). */
    public record CraftResult(int requestId, int crafted, Reason reason, ResourceLocation missing) implements CustomPacketPayload {

        public static final Type<CraftResult> TYPE = typeOf("craft_result");
        public static final StreamCodec<RegistryFriendlyByteBuf, CraftResult> CODEC = StreamCodec.of(CraftResult::encode,
                CraftResult::decode);

        static void encode(FriendlyByteBuf buf, CraftResult m) {
            buf.writeVarInt(m.requestId);
            buf.writeVarInt(m.crafted);
            buf.writeEnum(m.reason);
            buf.writeBoolean(m.missing != null);
            if (m.missing != null) buf.writeResourceLocation(m.missing);
        }

        static CraftResult decode(FriendlyByteBuf buf) {
            final int requestId = buf.readVarInt();
            final int crafted = buf.readVarInt();
            final Reason reason = buf.readEnum(Reason.class);
            final ResourceLocation missing = buf.readBoolean() ? buf.readResourceLocation() : null;
            return new CraftResult(requestId, crafted, reason, missing);
        }

        @Override
        public Type<CraftResult> type() {
            return TYPE;
        }
    }
}
