package codechicken.nei.jeihost.neoforge;

import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import codechicken.nei.jeihost.NoKeyMappings;
import mezz.jei.api.IModPlugin;
import mezz.jei.common.Internal;
import mezz.jei.common.gui.IngredientTooltipComponent;
import mezz.jei.common.gui.IngredientsTooltipComponent;
import mezz.jei.common.gui.JeiGuiColors;
import mezz.jei.common.gui.RecipeSlotOptionsTooltipComponent;
import mezz.jei.common.network.IConnectionToServer;
import mezz.jei.library.config.JeiConfigData;
import mezz.jei.library.config.JeiConfigRegistration;
import mezz.jei.library.gui.ingredients.TagContentTooltipComponent;
import mezz.jei.library.plugins.vanilla.cooking.JeiSmeltingRecipe;
import mezz.jei.library.plugins.vanilla.crafting.JeiShapedRecipe;
import mezz.jei.library.recipes.RecipeSerializers;
import codechicken.nei.jeihost.HostStarter;
import mezz.jei.library.startup.StartData;
import mezz.jei.neoforge.events.PermanentEventSubscriptions;
import mezz.jei.neoforge.network.NetworkHandler;
import mezz.jei.neoforge.startup.ForgePluginFinder;
import mezz.jei.neoforge.startup.StartEventObserver;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.neoforge.client.event.RecipesUpdatedEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterClientTooltipComponentFactoriesEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The client half of the JEI host: finds the JEI plugins, and starts JEI's library once the player is logged in and
 * the recipes have arrived (JEI's own StartEventObserver), stopping it on leaving the world.
 * <p>
 * Based on {@code mezz.jei.neoforge.JustEnoughItemsClient} (Just Enough Items, MIT License, Copyright (c) 2014-2015
 * mezz), without the parts that belong to JEI's screens: key mappings, chat commands, JEI's GUI plugin.
 */
final class HostClient {

    /** NEI Features for JEI (the user's addon to JEI's own screens): its plugin has nothing to add to NEI. */
    private static final String NEIF_PACKAGE = "neiaddon.";

    private HostClient() {}

    static void register(NetworkHandler networkHandler, PermanentEventSubscriptions subscriptions) {
        final JeiConfigData configData = JeiConfigRegistration.register();
        final IConnectionToServer serverConnection = networkHandler.getConnectionToServer();
        final List<IModPlugin> plugins = ForgePluginFinder.getModPlugins();
        plugins.removeIf(p -> p.getClass().getName().startsWith(NEIF_PACKAGE));
        final HostStarter starter = new HostStarter(new StartData(plugins, serverConnection, configData));
        Internal.setKeyMappings(NoKeyMappings.create());

        final StartEventObserver observer = new StartEventObserver(starter::start, starter::stop);
        Internal.setRestartJeiRunnable(observer::restart);
        observer.register(subscriptions);

        // the recipes JEI's library reads are the ones NEI sent (JEI's own RecipesUpdatedEvent handler)
        subscriptions.register(RecipesUpdatedEvent.class,
                e -> Internal.setClientSyncedRecipes(List.copyOf(e.getRecipeManager().getRecipes())));
        subscriptions.register(RegisterClientReloadListenersEvent.class,
                e -> e.registerReloadListener((ResourceManagerReloadListener) JeiGuiColors::onResourceManagerReload));
        // the tooltip parts JEI's recipe slots use (JEI's screens' own ones are not here)
        subscriptions.register(RegisterClientTooltipComponentFactoriesEvent.class, e -> {
            e.register(IngredientTooltipComponent.class, Function.identity());
            e.register(IngredientsTooltipComponent.class, Function.identity());
            e.register(RecipeSlotOptionsTooltipComponent.class, Function.identity());
            e.register(TagContentTooltipComponent.class, Function.identity());
        });
        subscriptions.register(GameShuttingDownEvent.class, e -> {
            starter.stop();
            Internal.onClientStopping();
        });

        // the two recipe serializers JEI's vanilla categories use for recipes they build themselves
        final DeferredRegister<RecipeSerializer<?>> serializers = DeferredRegister.create(BuiltInRegistries.RECIPE_SERIALIZER, "jei");
        serializers.register(subscriptions.getModEventBus());
        final Supplier<? extends RecipeSerializer<?>> shaped = serializers.register("jei_shaped", () -> new JeiShapedRecipe.Serializer());
        final Supplier<? extends RecipeSerializer<?>> smelting = serializers.register("jei_smelting", () -> JeiSmeltingRecipe.SERIALIZER);
        RecipeSerializers.register(() -> shaped.get(), () -> smelting.get());
    }
}
