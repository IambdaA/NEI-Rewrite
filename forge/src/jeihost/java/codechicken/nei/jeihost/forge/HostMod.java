package codechicken.nei.jeihost.forge;

import mezz.jei.common.Constants;
import mezz.jei.common.config.IServerConfig;
import mezz.jei.common.network.ServerPacketRouter;
import mezz.jei.common.util.MinecraftLocaleSupplier;
import mezz.jei.common.util.Translator;
import mezz.jei.forge.config.ServerConfig;
import mezz.jei.forge.events.PermanentEventSubscriptions;
import mezz.jei.forge.network.ConnectionToClient;
import mezz.jei.forge.network.NetworkHandler;
import mezz.jei.forge.platform.ServerHelper;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

/**
 * NEI Rewrite's JEI host on Forge. NEI's jar carries this mod (id {@code jei}) with JEI's own library classes (MIT, by
 * mezz) inside; the loader uses it only when JEI itself is not installed, since a real JEI in the mods folder always wins
 * over a nested jar with the same mod id. It starts JEI's library the way JEI's mod class does, without JEI's screens,
 * keys or chat commands: NEI is the GUI, and NEI's own JEI plugin reads the runtime as it reads JEI's.
 * <p>
 * Built from JEI 15.59.0.210. Based on {@code mezz.jei.forge.JustEnoughItems} and {@code JustEnoughItemsCommon} (Just
 * Enough Items, MIT License, Copyright (c) 2014-2015 mezz).
 */
@Mod("jei")
public final class HostMod {

    public HostMod() {
        Translator.setLocaleSupplier(new MinecraftLocaleSupplier());
        final PermanentEventSubscriptions subscriptions = new PermanentEventSubscriptions(MinecraftForge.EVENT_BUS,
                FMLJavaModLoadingContext.get().getModEventBus());
        ServerHelper.register(subscriptions);
        // the server side as JEI has it: its config and its packets (recipe transfer, cheat give), so a client with JEI
        // can use them on a server that only has NEI
        final IServerConfig serverConfig = ServerConfig.register(ModLoadingContext.get());
        final NetworkHandler networkHandler = new NetworkHandler(Constants.NETWORK_CHANNEL_ID, "1.0.0");
        subscriptions.register(FMLCommonSetupEvent.class, e -> networkHandler.registerServerPacketHandler(
                new ServerPacketRouter(new ConnectionToClient(networkHandler), serverConfig)));
        if (FMLEnvironment.dist.isClient()) HostClient.register(networkHandler, subscriptions, serverConfig);
    }
}
