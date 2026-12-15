package codechicken.nei.jeihost.fabric;

import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import codechicken.nei.jeihost.HostStarter;
import codechicken.nei.jeihost.NoKeyMappings;
import mezz.jei.api.IModPlugin;
import mezz.jei.common.Internal;
import mezz.jei.common.gui.JeiGuiColors;
import mezz.jei.common.network.ClientPacketRouter;
import mezz.jei.common.network.IConnectionToServer;
import mezz.jei.common.util.MinecraftLocaleSupplier;
import mezz.jei.common.util.Translator;
import mezz.jei.fabric.config.ServerConfig;
import mezz.jei.fabric.events.JeiIdentifiableResourceReloadListener;
import mezz.jei.fabric.events.JeiLifecycleEvents;
import mezz.jei.fabric.network.ClientNetworkHandler;
import mezz.jei.fabric.network.ConnectionToServer;
import mezz.jei.fabric.startup.FabricPluginFinder;
import mezz.jei.library.config.JeiConfigData;
import mezz.jei.library.config.JeiConfigRegistration;
import mezz.jei.library.startup.StartData;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

/**
 * The client half of the JEI host: finds the JEI plugins, and starts JEI's library when the recipes have arrived (JEI's
 * own mixin on the recipe packet), stopping it on leaving the world (JEI's own mixin on Minecraft).
 * <p>
 * Built from JEI 15.75.0.244. Based on {@code mezz.jei.fabric.JustEnoughItemsClient} and
 * {@code mezz.jei.fabric.startup.ClientLifecycleHandler} (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz),
 * without the parts that belong to JEI's screens: key mappings, chat commands, JEI's GUI plugin.
 */
public final class HostClient implements ClientModInitializer {

    private static final Logger LOGGER = LogManager.getLogger("NEI JEI host");
    /** NEI Features for JEI (the user's addon to JEI's own screens): its plugin has nothing to add to NEI. */
    private static final String NEIF_PACKAGE = "neiaddon.";

    private HostStarter starter;
    private boolean running;

    @Override
    public void onInitializeClient() {
        Translator.setLocaleSupplier(new MinecraftLocaleSupplier());
        final JeiConfigData configData = JeiConfigRegistration.register();
        final IConnectionToServer serverConnection = new ConnectionToServer();
        Internal.setServerConnection(serverConnection);
        Internal.setKeyMappings(NoKeyMappings.create());
        ClientNetworkHandler.registerClientPacketHandler(new ClientPacketRouter(serverConnection, ServerConfig.getInstance()));
        final List<IModPlugin> plugins = FabricPluginFinder.getModPlugins();
        plugins.removeIf(p -> p.getClass().getName().startsWith(NEIF_PACKAGE));
        starter = new HostStarter(new StartData(plugins, serverConnection, configData));

        Internal.setRestartJeiRunnable(this::restart);
        JeiLifecycleEvents.REGISTER_RESOURCE_RELOAD_LISTENER.register((resourceManager, textureManager) -> {
            // JEI 15 draws its icons from its own sprite atlas, filled by this reload listener
            resourceManager.registerReloadListener(new JeiIdentifiableResourceReloadListener("sprite_uploader",
                    Internal.getTextures().getSpriteUploader()));
            ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
                registerEvents();
                ResourceManagerHelper.get(PackType.SERVER_DATA).registerReloadListener(new JeiIdentifiableResourceReloadListener(
                        "lifecycle", (ResourceManagerReloadListener) manager -> {
                            if (running && Minecraft.getInstance().isSameThread()) restart();
                        }));
                ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new JeiIdentifiableResourceReloadListener(
                        "resources_reload", (ResourceManagerReloadListener) JeiGuiColors::onResourceManagerReload));
            });
            ClientLifecycleEvents.CLIENT_STOPPING.register(client -> Internal.onClientStopping());
        });
    }

    private void registerEvents() {
        // fired by JEI's ClientPacketListenerRecipeUpdateMixin after it handed the synced recipes to JEI
        JeiLifecycleEvents.AFTER_RECIPES_UPDATED.register(() -> {
            if (running) stop();
            start();
        });
        ScreenEvents.AFTER_INIT.register((minecraft, screen, width, height) -> {
            if (!running && screen instanceof AbstractContainerScreen && minecraft.player != null) {
                LOGGER.error("A Screen is opening but JEI hasn't started yet because the update recipes event didn't happen.");
                start();
            }
        });
        JeiLifecycleEvents.GAME_STOP.register(this::stop);
    }

    private void restart() {
        if (running) {
            stop();
            start();
        }
    }

    private void start() {
        if (Minecraft.getInstance().level == null) {
            LOGGER.error("Failed to start JEI, there is no Minecraft client level.");
        } else if (running) {
            LOGGER.error("Failed to start JEI, it is already running.");
        } else {
            starter.start();
            running = true;
        }
    }

    private void stop() {
        if (running) {
            LOGGER.info("Stopping JEI");
            starter.stop();
            running = false;
        }
    }
}
