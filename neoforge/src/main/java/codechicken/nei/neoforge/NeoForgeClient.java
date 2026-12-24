package codechicken.nei.neoforge;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.api.NEIRegisterEvent;
import codechicken.nei.client.ChatLinks;
import codechicken.nei.client.ClientHooks;
import codechicken.nei.client.ClientPlatform;
import codechicken.nei.client.FluidRegistration;
import codechicken.nei.client.NEIKeys;
import codechicken.nei.client.Screens;
import codechicken.nei.recipe.ClientRecipes;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModLoader;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RecipesReceivedEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderTooltipEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Client-only entry point; never loads on a dedicated server. */
@Mod(value = NotEnoughItems.MODID, dist = Dist.CLIENT)
public final class NeoForgeClient {

    public NeoForgeClient(IEventBus modBus) {
        ClientPlatform.HOLDER.set(new NeoClientPlatform());

        modBus.addListener((FMLClientSetupEvent e) -> e.enqueueWork(() -> {
            ClientHooks.setup();
            // NEI's IConfigureNEI.loadConfig(): other mods register through codechicken.nei.api.API from this event
            ModLoader.postEvent(new NEIRegisterEvent());
        }));
        modBus.addListener((RegisterKeyMappingsEvent e) -> {
            e.registerCategory(NEIKeys.CATEGORY);
            NEIKeys.all().forEach(e::register);
        });
        // the fluid display items (JEI bridge): registered while the item registry fills
        modBus.addListener((RegisterEvent e) -> e.register(Registries.ITEM,
                helper -> FluidRegistration.create((id, item) -> helper.register(id, item))));

        final IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener((ClientTickEvent.Post e) -> ClientHooks.tick());
        bus.addListener((RegisterClientCommandsEvent e) -> {
            e.getDispatcher().register(ChatLinks.<CommandSourceStack>command());
            e.getDispatcher().register(codechicken.nei.client.ReleaseNotice.<CommandSourceStack>command());
        });
        bus.addListener((RecipesReceivedEvent e) -> ClientRecipes.set(e.getRecipeMap()));
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> ClientRecipes.clear());

        bus.addListener((ScreenEvent.Init.Post e) -> ClientHooks.screenInit(e.getScreen()));
        bus.addListener((ScreenEvent.Render.Pre e) -> {
            final var g = e.getGuiGraphics();
            if (ClientHooks.renderPre(e.getScreen(), g, g.mouseX(), g.mouseY(), g.partialTicks())) {
                e.setCanceled(true);
            }
        });
        bus.addListener((ScreenEvent.Render.Background e) -> ClientHooks.renderBackground(e.getScreen(), e.getGuiGraphics()));
        bus.addListener((ScreenEvent.Render.Foreground e) -> ClientHooks.renderSlots(e.getScreen(), e.getGuiGraphics()));
        // one tooltip, as in NEI: while the Alt hotkey box is up it replaces vanilla's tooltip for the slot (as JEI does for its own)
        bus.addListener(EventPriority.HIGHEST, (RenderTooltipEvent.GatherComponents e) -> {
            if (ClientHooks.suppressVanillaTooltip()) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.Render.Post e) -> ClientHooks.renderPost(e.getScreen(), e.getGuiGraphics(),
                e.getGuiGraphics().mouseX(), e.getGuiGraphics().mouseY(), e.getGuiGraphics().partialTicks()));
        bus.addListener((ScreenEvent.MouseButtonPressed.Pre e) -> {
            if (ClientHooks.mousePressed(e.getScreen(), e.getMouseButtonEvent())) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.MouseButtonPressed.Post e) -> ClientHooks.mousePressedPost(e.getScreen(), e.getMouseButtonEvent()));
        bus.addListener((ScreenEvent.MouseButtonReleased.Pre e) -> {
            if (ClientHooks.mouseReleased(e.getScreen(), e.getMouseButtonEvent())) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.MouseScrolled.Pre e) -> {
            if (ClientHooks.mouseScrolled(e.getScreen(), e.getMouseX(), e.getMouseY(), e.getScrollDeltaY())) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.KeyPressed.Pre e) -> {
            if (ClientHooks.keyPressed(e.getScreen(), e.getKeyEvent())) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.KeyReleased.Pre e) -> ClientHooks.keyReleased(e.getScreen(), e.getKeyEvent()));
        bus.addListener((ScreenEvent.CharacterTyped.Pre e) -> {
            if (ClientHooks.charTyped(e.getScreen(), e.getCharacterEvent())) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.Opening e) -> {
            if (ClientHooks.screenOpening(e.getNewScreen())) e.setCanceled(true);
        });
        bus.addListener((InputEvent.MouseScrollingEvent e) -> {
            if (Screens.current() == null && ClientHooks.worldScroll(e.getScrollDeltaY())) e.setCanceled(true);
        });
        addHudListener(bus);
        bus.addListener((RenderFrameEvent.Post e) -> ClientHooks.frameDone());
    }

    /** NeoForge 26.4.0.9 renamed RenderGuiEvent to RenderHudEvent, so the event is looked up by name to work with both. */
    private static void addHudListener(IEventBus bus) {
        ReflectiveOperationException missing = null;
        for (final String name : new String[] { "RenderHudEvent", "RenderGuiEvent" }) {
            try {
                final var event = Class.forName("net.neoforged.neoforge.client.event." + name + "$Post")
                        .asSubclass(net.neoforged.bus.api.Event.class);
                final var graphics = event.getMethod("getGuiGraphics");
                bus.addListener(event, e -> {
                    try {
                        ClientHooks.hud((net.minecraft.client.gui.GuiGraphicsExtractor) graphics.invoke(e));
                    } catch (ReflectiveOperationException x) {
                        throw new IllegalStateException(x);
                    }
                });
                return;
            } catch (ReflectiveOperationException x) {
                missing = x;
            }
        }
        codechicken.nei.NotEnoughItems.LOGGER.warn("NEI found no NeoForge event for drawing over the world", missing);
    }
}
