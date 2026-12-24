package codechicken.nei.neoforge;

import com.mojang.blaze3d.platform.InputConstants;

import codechicken.nei.client.ClientPlatform;
import codechicken.nei.client.NEIKeys;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.client.fluid.FluidTintSource;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.fluids.FluidStack;

public final class NeoClientPlatform implements ClientPlatform {

    @Override
    public KeyMapping.Category category(Identifier id) {
        return new KeyMapping.Category(id); // registered in NeoForgeClient (RegisterKeyMappingsEvent)
    }

    @Override
    public KeyMapping newKey(String name, boolean guiOnly, int glfwKey) {
        // a GUI-only key does not conflict with (and never steals) the game's own keys
        return new KeyMapping(name, guiOnly ? KeyConflictContext.GUI : KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYBOARD, glfwKey, NEIKeys.CATEGORY);
    }

    @Override
    public InputConstants.Key boundKey(KeyMapping mapping) {
        return mapping.getKey();
    }

    @Override
    public int fluidColor(Fluid fluid, FluidModel model) {
        final FluidTintSource tint = model.fluidTintSource();
        return tint == null ? 0xFFFFFFFF : tint.colorAsStack(new FluidStack(fluid, 1000));
    }


    @Override
    public void fillCreativeSearch(net.minecraft.client.multiplayer.SessionSearchTrees trees, net.minecraft.core.HolderLookup.Provider holders) {
        for (var tab : net.minecraft.world.item.CreativeModeTabs.allTabs()) {
            if (!tab.hasSearchBar()) continue;
            final var stacks = java.util.List.copyOf(tab.getDisplayItems());
            trees.updateCreativeTooltips(holders, stacks, net.neoforged.neoforge.client.CreativeModeTabSearchRegistry.getNameSearchKey(tab));
            trees.updateCreativeTags(stacks, net.neoforged.neoforge.client.CreativeModeTabSearchRegistry.getTagSearchKey(tab));
        }
    }
}
