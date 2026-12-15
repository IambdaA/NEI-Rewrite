package codechicken.nei.jeihost.fabric;

import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import codechicken.nei.jeihost.NoKeyMappings;
import mezz.jei.api.IModPlugin;
import mezz.jei.common.Internal;
import mezz.jei.common.gui.JeiGuiColors;
import mezz.jei.common.network.IConnectionToServer;
import mezz.jei.common.util.MinecraftLocaleSupplier;
import mezz.jei.common.util.Translator;
import mezz.jei.fabric.events.JeiLifecycleEvents;
import mezz.jei.fabric.network.ClientNetworkHandler;
import mezz.jei.fabric.network.ConnectionToServer;
import mezz.jei.fabric.startup.FabricPluginFinder;
import mezz.jei.library.config.JeiConfigData;
import mezz.jei.library.config.JeiConfigRegistration;
import codechicken.nei.jeihost.HostStarter;
import mezz.jei.library.startup.StartData;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.recipe.v1.sync.ClientRecipeSynchronizedEvent;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.crafting.RecipeMap;

/**
 * The client half of the JEI host: finds the JEI plugins, and starts JEI's library once the player is logged in and
 * the recipes have arrived, stopping it on leaving the world (JEI's own events, fired by JEI's own two mixins that the
 * host carries: ClientPacketListenerRecipeUpdateMixin and MinecraftMixin).
 * <p>
 * Based on {@code mezz.jei.fabric.JustEnoughItemsClient} and {@code mezz.jei.fabric.startup.ClientLifecycleHandler}
 * (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz), without the parts that belong to JEI's screens: key
 * mappings, chat commands, JEI's GUI plugin.
 */
public final class HostClient implements ClientModInitializer {

    private static final Logger LOGGER = LogManager.getLogger("NEI JEI host");
    /** NEI Features for JEI (the user's addon to JEI's own screens): its plugin has nothing to add to NEI. */
    private static final String NEIF_PACKAGE = "neiaddon.";

    private HostStarter starter;
    private boolean running;
    private boolean receivedRecipeSync;

    @Override
    public void onInitializeClient() {
        Translator.setLocaleSupplier(new MinecraftLocaleSupplier());
        final JeiConfigData configData = JeiConfigRegistration.register();
        final IConnectionToServer serverConnection = new ConnectionToServer();
        Internal.setServerConnection(serverConnection);
        Internal.setKeyMappings(NoKeyMappings.create());
        ClientNetworkHandler.registerClientPacketHandler(serverConnection);
        final List<IModPlugin> plugins = FabricPluginFinder.getModPlugins();
        plugins.removeIf(p -> p.getClass().getName().startsWith(NEIF_PACKAGE));
        starter = new HostStarter(new StartData(plugins, serverConnection, configData));

        ClientRecipeSynchronizedEvent.EVENT.register((client, synchronizedRecipes) -> {
            // JEI wants a RecipeMap, 26.3's RecipeMap has only a private constructor and Fabric API's synced recipes
            // no longer hold one: build it from the maps they hold
            try {
                final var impl = (net.fabricmc.fabric.impl.recipe.sync.SynchronizedRecipesImpl) synchronizedRecipes;
                final var ctor = RecipeMap.class.getDeclaredConstructor(com.google.common.collect.Multimap.class,
                        java.util.Map.class);
                ctor.setAccessible(true);
                Internal.setClientSyncedRecipes(ctor.newInstance(impl.byType(), impl.byKey()));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("cannot hand the synced recipes to JEI", e);
            }
            receivedRecipeSync = true;
        });
        Internal.setRestartJeiRunnable(this::restart);
        JeiLifecycleEvents.REGISTER_RESOURCE_RELOAD_LISTENER.register((resourceManager, textureManager) -> {
            ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
                registerEvents();
                ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(
                        Identifier.fromNamespaceAndPath("jei", "lifecycle"), (ResourceManagerReloadListener) manager -> {
                            if (running && Minecraft.getInstance().isSameThread()) restart();
                        });
                ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                        Identifier.fromNamespaceAndPath("jei", "resources_reload"),
                        (ResourceManagerReloadListener) JeiGuiColors::onResourceManagerReload);
            });
            ClientLifecycleEvents.CLIENT_STOPPING.register(client -> Internal.onClientStopping());
        });
    }

    private void registerEvents() {
        JeiLifecycleEvents.AFTER_RECIPES_UPDATED.register(() -> {
            if (!receivedRecipeSync) Internal.clearClientRecipes();
            receivedRecipeSync = false;
            if (running) stop();
            start();
        });
        ScreenEvents.AFTER_INIT.register((minecraft, screen, width, height) -> {
            if (!running && screen instanceof AbstractContainerScreen && minecraft.player != null) {
                LOGGER.error("A Screen is opening but JEI hasn't started yet because the update recipes event didn't happen.");
                start();
            }
        });
        JeiLifecycleEvents.GAME_STOP.register(() -> {
            receivedRecipeSync = false;
            stop();
        });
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
