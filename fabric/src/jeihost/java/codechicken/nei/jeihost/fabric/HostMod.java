package codechicken.nei.jeihost.fabric;

import mezz.jei.common.config.IServerConfig;
import mezz.jei.fabric.config.ServerConfig;
import mezz.jei.fabric.network.ConnectionToClient;
import mezz.jei.fabric.network.ServerNetworkHandler;
import mezz.jei.library.plugins.vanilla.cooking.JeiSmeltingRecipe;
import mezz.jei.library.plugins.vanilla.crafting.JeiShapedRecipe;
import mezz.jei.library.recipes.RecipeSerializers;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.RecipeSerializer;

/**
 * NEI Rewrite's JEI host on Fabric. NEI's jar carries this mod (id {@code jei}) with JEI's own library classes (MIT, by
 * mezz) inside; Fabric uses it only when JEI itself is not installed, since a mod in the mods folder always wins over a
 * nested one with the same id. It starts JEI's library the way JEI's mod class does, without JEI's screens, keys or
 * chat commands: NEI is the GUI, and NEI's own JEI plugin reads the runtime as it reads JEI's.
 * <p>
 * Based on {@code mezz.jei.fabric.JustEnoughItems} (Just Enough Items, MIT License, Copyright (c) 2014-2015 mezz).
 * NEI already asks Fabric API to sync every recipe serializer (FabricEntry), so JEI's own sync is not repeated here.
 */
public final class HostMod implements ModInitializer {

    @Override
    public void onInitialize() {
        // the server side as JEI has it: its config and its packets (recipe transfer, cheat give), so a client with JEI
        // can use them on a server that only has NEI
        final IServerConfig serverConfig = ServerConfig.register();
        ServerNetworkHandler.registerServerPacketHandlers(new ConnectionToClient(), serverConfig);

        // the two recipe serializers JEI's vanilla categories use for recipes they build themselves
        final RecipeSerializer<JeiShapedRecipe> shaped = Registry.register(BuiltInRegistries.RECIPE_SERIALIZER,
                Identifier.fromNamespaceAndPath("jei", "jei_shaped"), JeiShapedRecipe.SERIALIZER);
        final RecipeSerializer<JeiSmeltingRecipe> smelting = Registry.register(BuiltInRegistries.RECIPE_SERIALIZER,
                Identifier.fromNamespaceAndPath("jei", "jei_smelting"), JeiSmeltingRecipe.SERIALIZER);
        RecipeSerializers.register(() -> shaped, () -> smelting);
    }
}
