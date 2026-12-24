package codechicken.nei.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Small drawing helpers that imitate the vanilla container look using only rectangle fills. */
final class Draw {

    private Draw() {}

    /** Draws an item stack, or a fluid display item as its fluid. Every place that draws stacks goes through this. */
    static void stack(GuiGraphics g, net.minecraft.world.item.ItemStack stack, int x, int y) {
        if (codechicken.nei.item.FluidDisplay.is(stack)) {
            // a fluid its mod draws as an item of its own (NTM - Continuum's droplet icon) looks like that item; others get
            // NEI's fluid texture
            final net.minecraft.world.item.ItemStack standIn = codechicken.nei.item.FluidDisplay.representative(
                    codechicken.nei.item.FluidDisplay.fluidOf(stack));
            if (standIn.isEmpty()) FluidDraw.draw(g, stack, x, y);
            else Gfx.item(g, standIn, x, y);
        }
        else if (!CarrierRenderer.draw(g, stack, x, y)) {
            Gfx.item(g, stack, x, y);
            if (stack.is(net.minecraft.world.item.Items.SPAWNER)) SpawnerLook.badge(g, stack, x, y); // NEI's mob inside the spawner
        }
    }

    static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** The grey raised window background used by vanilla containers. */
    static void panel(GuiGraphics g, int x, int y, int w, int h) {
        Gfx.fill(g, x, y, x + w, y + h, 0xFF000000);
        Gfx.fill(g, x + 1, y + 1, x + w - 1, y + h - 1, 0xFFC6C6C6);
        Gfx.fill(g, x + 1, y + 1, x + w - 2, y + 3, 0xFFFFFFFF); // top highlight
        Gfx.fill(g, x + 1, y + 1, x + 3, y + h - 2, 0xFFFFFFFF); // left highlight
        Gfx.fill(g, x + 2, y + h - 3, x + w - 1, y + h - 1, 0xFF555555); // bottom shadow
        Gfx.fill(g, x + w - 3, y + 2, x + w - 1, y + h - 1, 0xFF555555); // right shadow
    }

    /** An 18x18 inset slot. Items are drawn at (x + 1, y + 1). */
    static void slot(GuiGraphics g, int x, int y, int size) {
        slot(g, x, y, size, size);
    }

    static void slot(GuiGraphics g, int x, int y, int w, int h) {
        Gfx.fill(g, x, y, x + w, y + h, 0xFF8B8B8B);
        Gfx.fill(g, x, y, x + w - 1, y + 1, 0xFF373737);
        Gfx.fill(g, x, y, x + 1, y + h - 1, 0xFF373737);
        Gfx.fill(g, x + 1, y + h - 1, x + w, y + h, 0xFFFFFFFF);
        Gfx.fill(g, x + w - 1, y + 1, x + w, y + h, 0xFFFFFFFF);
    }

    /** The look of the buttons: {@code NEIConfig.UI_STYLE} 0 NTNH-Approximate, 1 GTNH-Modernity, 2 Vanilla. */
    private static int style() {
        return codechicken.nei.NEIConfig.UI_STYLE.get();
    }

    /** A bevelled button: an edge, light top and left, dark bottom and right, and the face colour in between. */
    private static void bevel(GuiGraphics g, int x, int y, int w, int h, int edge, int face, int top, int left,
            int shade) {
        Gfx.fill(g, x, y, x + w, y + h, edge);
        Gfx.fill(g, x + 1, y + 1, x + w - 1, y + h - 1, face);
        Gfx.fill(g, x + 1, y + 1, x + w - 1, y + 2, top);
        Gfx.fill(g, x + 1, y + 1, x + 2, y + h - 1, left);
        Gfx.fill(g, x + 2, y + h - 2, x + w - 1, y + h - 1, shade);
        Gfx.fill(g, x + w - 2, y + 2, x + w - 1, y + h - 2, shade);
    }

    /**
     * The slate button, drawn from our own {@code button_slate.png} (a resource pack may replace it) and, when that file is
     * missing, approximated with plain fills: a black edge that turns
     * white under the mouse, a slate face, a lighter line on the top and left and a darker one on the bottom and right.
     * Disabled (a switched-off option) is the same pattern darker.
     */
    private static void ntnhButton(GuiGraphics g, int x, int y, int w, int h, int state) {
        if (Tex.slateAvailable()) {
            // button_slate.png: 12 x 36, frames disabled, normal, mouse over (borders 2); a resource pack can replace it
            Tex.nine(g, Tex.BUTTON_SLATE, 12, 36, x, y, w, h, 0, state * 12, 12, 12, 2, 2, 2, 2);
            return;
        }
        if (state == 0) bevel(g, x, y, w, h, 0xFF000000, 0xFF1C2228, 0xFF272D33, 0xFF2F363C, 0xFF11161B);
        else bevel(g, x, y, w, h, state == 2 ? 0xFFFFFFFF : 0xFF000000, 0xFF262E35, 0xFF40474D, 0xFF4F5962, 0xFF161D23);
    }

    /**
     * Modernity-GTNH's dark button, sampled from a screenshot of the multiplayer screen (colours exact for the normal state):
     * a 1 pixel edge, a one pixel light line on top, left and right, a light line again above the two dark bottom rows.
     * Mouse over and disabled were not in the screenshot; they are the same pattern a little lighter / darker.
     */
    private static void gtnhButton(GuiGraphics g, int x, int y, int w, int h, int state) {
        final int edge = 0xFF0A090E;
        final int face = state == 0 ? 0xFF1B1C25 : state == 2 ? 0xFF2D3040 : 0xFF242631;
        final int line = state == 0 ? 0xFF22232D : state == 2 ? 0xFF3A3D50 : 0xFF2D2F3C;
        final int shade = state == 0 ? 0xFF101117 : 0xFF14151D;
        Gfx.fill(g, x, y, x + w, y + h, edge);
        Gfx.fill(g, x + 1, y + 1, x + w - 1, y + h - 1, face);
        Gfx.fill(g, x + 1, y + 1, x + w - 1, y + 2, line); // top
        Gfx.fill(g, x + 1, y + 1, x + 2, y + h - 4, line); // left
        Gfx.fill(g, x + w - 2, y + 1, x + w - 1, y + h - 4, line); // right
        Gfx.fill(g, x + 1, y + h - 4, x + w - 1, y + h - 3, line); // above the shade
        Gfx.fill(g, x + 1, y + h - 3, x + w - 1, y + h - 1, shade);
    }

    /** The classic grey button. */
    private static void vanillaButton(GuiGraphics g, int x, int y, int w, int h, int state) {
        // GTNH's widgets/button.png: frames normal, hover, active, disabled (12 x 12, borders 2 2 2 3)
        final int frame = state == 1 ? 0 : state == 2 ? 1 : state == 3 ? 2 : 3;
        Tex.nine(g, Tex.BUTTON, 12, 48, x, y, w, h, 0, frame * 12, 12, 12, 2, 2, 2, 3);
    }

    /**
     * The button of NEI's options screen, toolbar and panels (what {@code LayoutManager.drawButtonBackground} draws from the
     * resource pack's widgets texture) in the look chosen by the UI Style option. {@code state} is NEI's: 0 disabled (a
     * switched-off option), 1 normal, 2 mouse over.
     */
    static void neiButton(GuiGraphics g, int x, int y, int w, int h, int state) {
        switch (style()) {
            case 1 -> gtnhButton(g, x, y, w, h, state);
            case 2 -> vanillaButton(g, x, y, w, h, state);
            default -> ntnhButton(g, x, y, w, h, state);
        }
    }

    static void button(GuiGraphics g, int x, int y, int w, int h, boolean hover) {
        neiButton(g, x, y, w, h, hover ? 2 : 1);
    }

    private static final net.minecraft.resources.ResourceLocation DIRT = new net.minecraft.resources.ResourceLocation(
            "minecraft", "textures/gui/options_background.png");

    /**
     * NEI's {@code OptionScrollPane.drawOverlayTex}: 1.20.1 still has the dirt background, drawn as NEI does, one 16 px texture
     * per 32 px and tinted 0x404040 (a black veil of 75 %).
     */
    static void dirt(GuiGraphics g, int x, int y, int w, int h) {
        com.mojang.blaze3d.systems.RenderSystem.disableDepthTest();
        for (int dy = 0; dy < h; dy += 32) {
            final int th = Math.min(32, h - dy);
            for (int dx = 0; dx < w; dx += 32) {
                final int tw = Math.min(32, w - dx);
                g.blit(DIRT, x + dx, y + dy, tw, th, 0f, 0f, tw / 2, th / 2, 16, 16);
            }
        }
        com.mojang.blaze3d.systems.RenderSystem.enableDepthTest();
        Gfx.fill(g, x, y, x + w, y + h, 0xBF000000);
    }

    /** The grey arrow of the vanilla crafting screen, 22 x 15. {@code x} is its left end, {@code cy} its middle row. */
    static void arrow(GuiGraphics g, int x, int cy) {
        Gfx.fill(g, x, cy - 1, x + 14, cy + 2, 0xFF8B8B8B);
        for (int i = 0; i < 8; i++) {
            Gfx.fill(g, x + 14 + i, cy - 7 + i, x + 15 + i, cy + 8 - i, 0xFF8B8B8B);
        }
    }

    /** NEI's furnace cycle: {@code TemplateRecipeHandler.cycleticks % 48}, as a 0-1 fraction (one tick is 50 ms). */
    static float cookFraction() {
        return (System.currentTimeMillis() / 50 % 48) / 48f;
    }

    /**
     * NEI's furnace arrow ({@code drawProgressBar(74, 23, 176, 14, 24, 16, 48, 0)}): the empty arrow fills from left to
     * right. {@code x} is its left end, {@code cy} its middle row; {@code fraction} is 0-1.
     */
    static void progressArrow(GuiGraphics g, int x, int cy, float fraction) {
        final int filled = (int) (fraction * 22);
        for (int i = 0; i < 22; i++) {
            final int top = i < 14 ? cy - 1 : cy - 7 + (i - 14);
            final int bottom = i < 14 ? cy + 2 : cy + 8 - (i - 14);
            Gfx.fill(g, x + i, top, x + i + 1, bottom, i < filled ? 0xFFFFFFFF : 0xFF8B8B8B);
        }
    }

    /** Minecraft's own furnace texture; the flame is the 14 x 14 part at (176, 0). */
    private static final net.minecraft.resources.ResourceLocation FURNACE = new net.minecraft.resources.ResourceLocation("minecraft",
            "textures/gui/container/furnace.png");

    /**
     * NEI's furnace flame ({@code drawProgressBar(51, 25, 176, 0, 14, 14, 48, 7)}): the flame burns down from the top over the
     * cycle; what has burnt away stays as a faint trace. {@code x, y} is its top left corner; {@code fraction} is 0-1.
     */
    static void flame(GuiGraphics g, int x, int y, float fraction) {
        Gfx.blit(g, FURNACE, x, y, 176f, 0f, 14, 14, 256, 256);
        final int burnt = (int) (fraction * 14);
        if (burnt > 0) Gfx.fill(g, x, y, x + 14, y + burnt, 0xC0C6C6C6); // the window's grey, nearly opaque
    }

    /**
     * NEI's {@code panelFactor}: with Item Panel Scale the slot is not 18 px, so what is drawn for an 18 px slot at
     * {@code (x, y)} (item at +1, amounts, markers) is scaled to fit. Pair with {@link #endSlotScale}.
     */
    static void beginSlotScale(GuiGraphics g, int x, int y, int slot) {
        if (slot == 18) return;
        final float f = (slot - 2) / 16f;
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(f, f, 1f);
        g.pose().translate(-x, -y, 0f);
    }

    static void endSlotScale(GuiGraphics g, int slot) {
        if (slot != 18) g.pose().popPose();
    }

    /** Text at half size, as NEI draws amounts and markers over a slot ({@code NEIClientUtils#drawNEIOverlayText}). */
    static void smallText(GuiGraphics g, Font font, String text, float x, float y, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0f);
        g.pose().scale(0.5f, 0.5f, 1f);
        Gfx.text(g, font, Component.literal(text), 0, 0, 0xFF000000 | color, true);
        g.pose().popPose();
    }

    /** The game's own button, which NEI's GuiNEIButton draws, so a resource pack changes it. {@code state}: 0 off, 1 normal, 2 mouse over. */
    static void mcButton(GuiGraphics g, int x, int y, int w, int h, int state) {
        g.blitNineSliced(new net.minecraft.resources.ResourceLocation("textures/gui/widgets.png"), x, y, w, h, 2, 2, 200, 20, 0,
                46 + state * 20);
    }
}
