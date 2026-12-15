package codechicken.nei.client;

import net.minecraft.client.gui.GuiPipeline;

/**
 * Stands in for Minecraft's RenderPipelines in NEI's drawing code: 26.4 draws GUI quads with a {@link GuiPipeline}
 * and no longer has {@code RenderPipelines.GUI_TEXTURED}.
 */
final class RenderPipelines {
    private RenderPipelines() {}

    static final GuiPipeline GUI_TEXTURED = GuiPipeline.TEXTURED;
}
