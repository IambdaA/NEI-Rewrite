package codechicken.nei.jeihost.neoforge;

import mezz.jei.common.config.IServerConfig;
import mezz.jei.common.util.MinecraftLocaleSupplier;
import mezz.jei.common.util.Translator;
import mezz.jei.neoforge.config.ServerConfig;
import mezz.jei.neoforge.events.PermanentEventSubscriptions;
import mezz.jei.neoforge.network.NetworkHandler;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/**
 * NEI Rewrite's JEI host on NeoForge. NEI's jar carries this mod (id {@code jei}) with JEI's own library classes (MIT,
 * by mezz) inside; the loader uses it only when JEI itself is not installed, since a real JEI in the mods folder always
 * wins over a nested jar with the same mod id. It starts JEI's library the way JEI's mod class does, without JEI's
 * screens, keys or chat commands: NEI is the GUI, and NEI's own JEI plugin reads the runtime as it reads JEI's.
 * <p>
 * Based on {@code mezz.jei.neoforge.JustEnoughItems} (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz).
 * NEI already sends every recipe type to the client (NeoForgeEntry), so JEI's own recipe sync is not repeated here.
 */
@Mod("jei")
public final class HostMod {

    public HostMod(IEventBus modEventBus, Dist dist) {
        Translator.setLocaleSupplier(new MinecraftLocaleSupplier());
        final PermanentEventSubscriptions subscriptions = new PermanentEventSubscriptions(NeoForge.EVENT_BUS, modEventBus);
        // the server side as JEI has it: its config and its packets (recipe transfer, cheat give), so a client with JEI
        // can use them on a server that only has NEI
        final IServerConfig serverConfig = ServerConfig.register(subscriptions);
        final NetworkHandler networkHandler = new NetworkHandler("3", serverConfig);
        networkHandler.registerPacketHandlers(subscriptions);
        if (dist.isClient()) HostClient.register(networkHandler, subscriptions);
    }
}
