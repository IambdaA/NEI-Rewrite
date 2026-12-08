package codechicken.nei;

import java.nio.file.Path;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * The few things that differ between the mod loaders. Everything else in the mod is plain Minecraft code. Each loader
 * module implements this and hands it to {@link NotEnoughItems#init} when the mod starts; the client-only half is
 * {@link codechicken.nei.client.ClientPlatform}.
 */
public interface Platform {

    /** The loader's config folder. */
    Path configDir();

    /** The display name of the mod that owns a namespace (the namespace itself when no mod is found). */
    String modName(String namespace);

    boolean isModLoaded(String id);

    /**
     * True if crafting gives the stack back into its grid cell (a tool with a crafting remainder of itself, like a GregTech
     * hammer): one is enough for any number of crafts. Vanilla only knows remainders per item; NeoForge asks the stack.
     */
    default boolean staysInGrid(net.minecraft.world.item.ItemStack stack) {
        final net.minecraft.world.item.ItemStackTemplate rest = stack.getItem().getCraftingRemainder();
        return rest != null && rest.item().value() == stack.getItem();
    }

    /** GregTech's methods per item class, found once (see gregTechDamagePerCraft). An empty array: not a GregTech tool. */
    java.util.Map<Class<?>, java.lang.reflect.Method[]> GREGTECH_METHODS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The durability one craft takes from a GregTech tool, as GregTech's own stats say: a fixed number. GregTech's crafting
     * remainder is rolled per craft and per player (usually 0, so the difference is 1). 0: not a GregTech tool, or it did not
     * say. Reflection only, as GregTech is not compiled against.
     */
    static int gregTechDamagePerCraft(net.minecraft.world.item.ItemStack stack) {
        try {
            final Object item = stack.getItem();
            final java.lang.reflect.Method[] methods =
                    GREGTECH_METHODS.computeIfAbsent(item.getClass(), Platform::findGregTechMethods);
            if (methods.length == 0) return 0;
            final Object stats = methods[0].invoke(item);
            if (stats == null) return 0;
            return Math.max(0, (Integer) methods[1].invoke(stats, stack));
        } catch (Throwable t) {
            return 0;
        }
    }

    /** The item's getToolStats and the stats' getToolDamagePerCraft (interface defaults included); empty when either is missing. */
    private static java.lang.reflect.Method[] findGregTechMethods(Class<?> itemClass) {
        try {
            final java.lang.reflect.Method stats = itemClass.getMethod("getToolStats");
            return new java.lang.reflect.Method[] {
                    stats, stats.getReturnType().getMethod("getToolDamagePerCraft", net.minecraft.world.item.ItemStack.class) };
        } catch (Throwable t) {
            return new java.lang.reflect.Method[0];
        }
    }

    /**
     * How much durability one craft takes from a tool that stays in the grid (0: not such a tool). GregTech's own number comes
     * first: its crafting remainder is rolled per craft and per player, so it is not the number to measure.
     */
    default int toolDamagePerCraft(net.minecraft.world.item.ItemStack stack) {
        if (!stack.isDamageableItem() || !staysInGrid(stack)) return 0;
        final int gt = gregTechDamagePerCraft(stack);
        if (gt > 0) return gt;
        final net.minecraft.world.item.ItemStackTemplate rest = stack.getItem().getCraftingRemainder();
        return Math.max(1, rest.create().getDamageValue() - stack.getDamageValue());
    }

    /** The display name of a fluid (the loaders keep it in their own fluid APIs). */
    net.minecraft.network.chat.Component fluidName(net.minecraft.world.level.material.Fluid fluid);

    /** A fluid's temperature in kelvin (NEI's Show Fluid Temperature); 300 when the loader does not know. */
    default int fluidTemperature(net.minecraft.world.level.material.Fluid fluid) {
        return 300;
    }

    /**
     * The lines other mods add to a fluid's tooltip through the loader's own hook (NeoForge {@code FluidTooltipEvent}, Fabric
     * {@code FluidVariantRendering#getTooltip}), without the name: NTM's traits, its F1 help, the id with advanced tooltips.
     */
    default java.util.List<net.minecraft.network.chat.Component> fluidTooltip(net.minecraft.world.level.material.Fluid fluid,
            boolean advanced) {
        return java.util.List.of();
    }

    /** Whether a fluid is a gas (NEI's Show Fluid State: lighter than air). */
    default boolean fluidGaseous(net.minecraft.world.level.material.Fluid fluid) {
        return false;
    }

    /** The fluid inside one of the loader's fluid ingredient objects (as JEI hands them out), or null when it is not one. */
    net.minecraft.world.level.material.Fluid fluidOf(Object ingredient);

    /** The amount in millibuckets of one of the loader's fluid ingredient objects, or -1 when it is not one. */
    long fluidAmount(Object ingredient);

    /** Sends a payload from the client to the server (client side only). */
    void sendToServer(CustomPacketPayload payload);

    /** Whether the server we are connected to has one of the mod's channels (client side only). */
    boolean serverHas(CustomPacketPayload.Type<?> type);

    void sendToPlayer(ServerPlayer player, CustomPacketPayload payload);

    /** Whether the player's client has the mod's channel (the server may only send payloads the client knows). */
    boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type);
}
