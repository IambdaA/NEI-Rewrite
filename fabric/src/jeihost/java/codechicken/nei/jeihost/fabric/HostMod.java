package codechicken.nei.jeihost.fabric;

import mezz.jei.common.config.IServerConfig;
import mezz.jei.common.network.ServerPacketRouter;
import mezz.jei.fabric.config.ServerConfig;
import mezz.jei.fabric.network.ConnectionToClient;
import mezz.jei.fabric.network.ServerNetworkHandler;
import mezz.jei.library.plugins.vanilla.cooking.JeiSmeltingRecipe;
import mezz.jei.library.plugins.vanilla.crafting.JeiShapedRecipe;
import mezz.jei.library.recipes.RecipeSerializers;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeSerializer;

/**
 * NEI Rewrite's JEI host on Fabric, the part both sides run. NEI's jar carries this mod (id {@code jei}) with JEI's own
 * library classes (MIT, by mezz) inside; Fabric Loader uses it only when JEI itself is not installed.
 * <p>
 * Built from JEI 15.75.0.244. Based on {@code mezz.jei.fabric.JustEnoughItems} (Just Enough Items, MIT License,
 * Copyright (c) 2014-2015 mezz).
 */
public final class HostMod implements ModInitializer {

    @Override
    public void onInitialize() {
        // the server side as JEI has it: its config and its packets (recipe transfer, cheat give), so a client with JEI
        // can use them on a server that only has NEI
        final IServerConfig serverConfig = ServerConfig.register();
        ServerNetworkHandler.registerServerPacketHandler(new ServerPacketRouter(new ConnectionToClient(), serverConfig));

        // the two recipe serializers JEI's vanilla categories use for recipes they build themselves
        final RecipeSerializer<?> shaped = Registry.register(BuiltInRegistries.RECIPE_SERIALIZER,
                new ResourceLocation("jei", "jei_shaped"), new JeiShapedRecipe.Serializer());
        final RecipeSerializer<?> smelting = Registry.register(BuiltInRegistries.RECIPE_SERIALIZER,
                new ResourceLocation("jei", "jei_smelting"), JeiSmeltingRecipe.SERIALIZER);
        RecipeSerializers.register(() -> shaped, () -> smelting);
    }
}
