package codechicken.nei.jeihost.forge;

import java.util.List;
import java.util.function.Function;

import codechicken.nei.jeihost.HostStarter;
import codechicken.nei.jeihost.NoKeyMappings;
import mezz.jei.api.IModPlugin;
import mezz.jei.common.Internal;
import mezz.jei.common.config.IServerConfig;
import mezz.jei.common.gui.IngredientTooltipComponent;
import mezz.jei.common.gui.IngredientsTooltipComponent;
import mezz.jei.common.gui.JeiGuiColors;
import mezz.jei.common.gui.RecipeSlotOptionsTooltipComponent;
import mezz.jei.common.input.IInternalKeyMappings;
import mezz.jei.common.network.ClientPacketRouter;
import mezz.jei.common.network.IConnectionToServer;
import mezz.jei.forge.events.PermanentEventSubscriptions;
import mezz.jei.forge.network.ConnectionToServer;
import mezz.jei.forge.network.NetworkHandler;
import mezz.jei.forge.startup.ForgePluginFinder;
import mezz.jei.forge.startup.StartEventObserver;
import mezz.jei.library.config.JeiConfigData;
import mezz.jei.library.config.JeiConfigRegistration;
import mezz.jei.library.gui.ingredients.TagContentTooltipComponent;
import mezz.jei.library.plugins.vanilla.cooking.JeiSmeltingRecipe;
import mezz.jei.library.plugins.vanilla.crafting.JeiShapedRecipe;
import mezz.jei.library.recipes.RecipeSerializers;
import mezz.jei.library.startup.StartData;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.client.event.RecipesUpdatedEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterClientTooltipComponentFactoriesEvent;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * The client half of the JEI host: finds the JEI plugins, and starts JEI's library once the player is logged in and the
 * recipes have arrived (JEI's own StartEventObserver), stopping it on leaving the world.
 * <p>
 * Built from JEI 15.75.0.244. Based on {@code mezz.jei.forge.JustEnoughItemsClient} (Just Enough Items, MIT License,
 * Copyright (c) 2014-2015 mezz), without the parts that belong to JEI's screens: key mappings, chat commands, JEI's GUI
 * plugin and its tooltip parts.
 */
final class HostClient {

    /** NEI Features for JEI (the user's addon to JEI's own screens): its plugin has nothing to add to NEI. */
    private static final String NEIF_PACKAGE = "neiaddon.";

    private HostClient() {}

    static void register(NetworkHandler networkHandler, PermanentEventSubscriptions subscriptions, IServerConfig serverConfig) {
        final IConnectionToServer serverConnection = new ConnectionToServer(networkHandler);
        Internal.setServerConnection(serverConnection);
        final JeiConfigData configData = JeiConfigRegistration.register();
        final IInternalKeyMappings keyMappings = NoKeyMappings.create();
        Internal.setKeyMappings(keyMappings);
        networkHandler.registerClientPacketHandler(new ClientPacketRouter(serverConnection, serverConfig));

        final List<IModPlugin> plugins = ForgePluginFinder.getModPlugins();
        plugins.removeIf(p -> p.getClass().getName().startsWith(NEIF_PACKAGE));
        final HostStarter starter = new HostStarter(new StartData(plugins, serverConnection, configData));
        new StartEventObserver(serverConnection, starter::start, starter::stop).register(subscriptions);

        // JEI 15 draws its icons from its own sprite atlas, filled by this reload listener
        subscriptions.register(RegisterClientReloadListenersEvent.class, e -> {
            e.registerReloadListener(Internal.getTextures().getSpriteUploader());
            e.registerReloadListener((ResourceManagerReloadListener) JeiGuiColors::onResourceManagerReload);
        });
        // the tooltip parts JEI's recipe slots use (JEI's screens' own ones are not here)
        subscriptions.register(RegisterClientTooltipComponentFactoriesEvent.class, e -> {
            e.register(IngredientTooltipComponent.class, Function.identity());
            e.register(IngredientsTooltipComponent.class, Function.identity());
            e.register(RecipeSlotOptionsTooltipComponent.class, Function.identity());
            e.register(TagContentTooltipComponent.class, Function.identity());
        });
        subscriptions.register(RecipesUpdatedEvent.class, e -> {
            final List<Recipe<?>> recipes = List.copyOf(e.getRecipeManager().getRecipes());
            if (!recipes.isEmpty()) Internal.setClientSyncedRecipes(recipes);
        });
        subscriptions.register(GameShuttingDownEvent.class, e -> {
            starter.stop();
            Internal.onClientStopping();
        });

        // the two recipe serializers JEI's vanilla categories use for recipes they build themselves
        final DeferredRegister<RecipeSerializer<?>> serializers = DeferredRegister.create(ForgeRegistries.RECIPE_SERIALIZERS, "jei");
        serializers.register(subscriptions.getModEventBus());
        final RegistryObject<RecipeSerializer<?>> shaped = serializers.register("jei_shaped", JeiShapedRecipe.Serializer::new);
        final RegistryObject<RecipeSerializer<?>> smelting = serializers.register("jei_smelting", () -> JeiSmeltingRecipe.SERIALIZER);
        RecipeSerializers.register(shaped, smelting);
    }
}
