package codechicken.nei.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Matrix4f;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.item.IngredientCarrier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Every drawing call of the mod goes through here. Minecraft 1.21.1 draws the GUI with depth testing (later 26.x versions
 * draw strictly in call order), so a plain {@code fill} after an item would end up behind it. These helpers give the
 * painter's order NEI's panels were written for: rectangles and textures ignore depth, text is lifted above items, and
 * {@link #layer} starts a fresh depth buffer for a window that opens over other items.
 */
public final class Gfx {

    /** Above the item (z 150 .. 160) and its count (z 200) of any slot. */
    static final int TEXT_Z = 250;

    private Gfx() {}

    /** Runs GUI fill/blit calls without flushing between each one (collapses a group of fills into one draw call). */
    public static void batched(GuiGraphics g, Runnable work) {
        g.drawManaged(work);
    }

    /** A filled rectangle that is drawn over everything drawn before it (no depth test). */
    public static void fill(GuiGraphics g, int x1, int y1, int x2, int y2, int color) {
        g.fill(RenderType.guiOverlay(), x1, y1, x2, y2, color);
    }

    /** A rectangle fading from {@code from} (top) to {@code to} (bottom), drawn over everything before it. */
    public static void fillGradient(GuiGraphics g, int x1, int y1, int x2, int y2, int from, int to) {
        g.fillGradient(RenderType.guiOverlay(), x1, y1, x2, y2, from, to, 0);
    }

    public static void text(GuiGraphics g, Font font, Component text, int x, int y, int color, boolean shadow) {
        g.pose().pushPose();
        g.pose().translate(0f, 0f, TEXT_Z);
        g.drawString(font, text, x, y, color, shadow);
        g.pose().popPose();
    }

    public static void text(GuiGraphics g, Font font, String text, int x, int y, int color, boolean shadow) {
        g.pose().pushPose();
        g.pose().translate(0f, 0f, TEXT_Z);
        g.drawString(font, text, x, y, color, shadow);
        g.pose().popPose();
    }

    public static void item(GuiGraphics g, ItemStack stack, int x, int y) {
        g.renderItem(stack, x, y);
    }

    /** The stack count and the damage bar of a slot. */
    public static void decorations(GuiGraphics g, Font font, ItemStack stack, int x, int y) {
        g.renderItemDecorations(font, stack, x, y);
    }

    /** A part of a texture sheet, drawn over everything before it. */
    public static void blit(GuiGraphics g, ResourceLocation tex, int x, int y, float u, float v, int w, int h, int texW,
            int texH) {
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(tex, x, y, u, v, w, h, texW, texH);
        RenderSystem.enableDepthTest();
    }

    /** A part of a texture sheet scaled to {@code w x h}, drawn over everything before it. */
    public static void blitScaled(GuiGraphics g, ResourceLocation tex, int x, int y, int w, int h, float u, float v, int uw,
            int vh, int texW, int texH) {
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(tex, x, y, w, h, u, v, uw, vh, texW, texH);
        RenderSystem.enableDepthTest();
    }

    /** A GUI sprite (the {@code gui/sprites} atlas), drawn over everything before it. */
    public static void sprite(GuiGraphics g, ResourceLocation sprite, int x, int y, int w, int h) {
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blitSprite(sprite, x, y, w, h);
        RenderSystem.enableDepthTest();
    }

    /** Starts a new layer: what is drawn next cannot be hidden by items drawn so far (a window over the item panel). */
    public static void layer(GuiGraphics g) {
        g.flush();
        RenderSystem.clear(256, net.minecraft.client.Minecraft.ON_OSX); // GL_DEPTH_BUFFER_BIT
    }

    /**
     * Batches non-overlapping GUI item renders on 1.20.1 and 1.21.1 into two lighting passes (3D-lit and flat-lit) so a
     * full item panel flushes twice instead of once per slot. Spawners and their spawn egg badges are batched unless
     * custom-rendered. Items with custom renderers, fluids and carriers return false from {@link #add} and fall back to
     * {@link Draw#stack}.
     */
    static final class ItemBatch {

        private static final class Pass {
            ItemStack[] stacks = new ItemStack[64];
            BakedModel[] models = new BakedModel[64];
            int[] xs = new int[64];
            int[] ys = new int[64];
            boolean[] badges = new boolean[64];
            int count;

            void add(ItemStack stack, BakedModel model, int x, int y, boolean badge) {
                if (count == stacks.length) {
                    final int next = count << 1;
                    stacks = Arrays.copyOf(stacks, next);
                    models = Arrays.copyOf(models, next);
                    xs = Arrays.copyOf(xs, next);
                    ys = Arrays.copyOf(ys, next);
                    badges = Arrays.copyOf(badges, next);
                }
                stacks[count] = stack;
                models[count] = model;
                xs[count] = x;
                ys[count] = y;
                badges[count] = badge;
                count++;
            }

            void clear() {
                Arrays.fill(stacks, 0, count, null);
                Arrays.fill(models, 0, count, null);
                count = 0;
            }
        }

        private final Pass lit = new Pass();
        private final Pass flat = new Pass();

        void reset() {
            lit.clear();
            flat.clear();
        }

        /** Queues a plain baked-model stack for batched rendering; returns false if the caller must use {@link Draw#stack}. */
        boolean add(ItemStack stack, int x, int y) {
            if (stack.isEmpty() || FluidDisplay.is(stack) || IngredientCarrier.is(stack)) {
                return false;
            }
            final Minecraft mc = Minecraft.getInstance();
            final BakedModel model = mc.getItemRenderer().getModel(stack, mc.level, mc.player, 0);
            if (model.isCustomRenderer()) return false;
            if (stack.is(Items.SPAWNER)) {
                final ItemStack egg = SpawnerLook.eggOf(stack);
                if (!egg.isEmpty()) {
                    final BakedModel eggModel = mc.getItemRenderer().getModel(egg, mc.level, mc.player, 0);
                    if (eggModel.isCustomRenderer()) return false;
                    (model.usesBlockLight() ? lit : flat).add(stack, model, x, y, false);
                    (eggModel.usesBlockLight() ? lit : flat).add(egg, eggModel, x, y, true);
                    return true;
                }
            }
            (model.usesBlockLight() ? lit : flat).add(stack, model, x, y, false);
            return true;
        }

        void flush(GuiGraphics g, int slot) {
            if (lit.count == 0 && flat.count == 0) return;
            final ItemRenderer ir = Minecraft.getInstance().getItemRenderer();
            final PoseStack pose = g.pose();
            final MultiBufferSource.BufferSource buf = g.bufferSource();
            final boolean scaled = slot != 18;
            final float factor = scaled ? (slot - 2) / 16f : 1f;

            g.flush();
            if (lit.count > 0) {
                renderPass(ir, pose, buf, lit, scaled, factor);
                g.flush();
            }
            if (flat.count > 0) {
                Lighting.setupForFlatItems();
                try {
                    renderPass(ir, pose, buf, flat, scaled, factor);
                    g.flush();
                } finally {
                    Lighting.setupFor3DItems();
                }
            }
            reset();
        }

        private static void renderPass(ItemRenderer ir, PoseStack pose, MultiBufferSource buf,
                Pass pass, boolean scaled, float factor) {
            for (int i = 0; i < pass.count; i++) {
                final int x = pass.xs[i];
                final int y = pass.ys[i];
                pose.pushPose();
                try {
                    if (scaled) {
                        final int cx = x - 1;
                        final int cy = y - 1;
                        pose.translate(cx, cy, 0f);
                        pose.scale(factor, factor, 1f);
                        pose.translate(-cx, -cy, 0f);
                    }
                    if (pass.badges[i]) {
                        pose.translate(x + 4f, y + 4f, 0f);
                        pose.scale(0.5f, 0.5f, 1f);
                        pose.translate(8f, 8f, 150f);
                    } else {
                        pose.translate(x + 8f, y + 8f, 150f);
                    }
                    pose.scale(16.0F, -16.0F, 16.0F);
                    ir.render(pass.stacks[i], ItemDisplayContext.GUI, false, pose, buf,
                            LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, pass.models[i]);
                } finally {
                    pose.popPose();
                }
            }
        }
    }

    /**
     * Persistent GPU VBO cache for a paged item grid on 1.20.1 and 1.21.1.
     * Bakes non-overlapping plain baked-model items into two lighting-grouped layer lists (3D-lit and flat-lit)
     * whenever the visible page, slot positions, scale, level, or block texture atlas changes. Subsequent frames
     * skip {@code getModel()} and quad tessellation entirely and replay the cached GPU buffers directly.
     * Animated textures continue animating automatically via the block texture atlas.
     */
    static final class PageCache {

        private record Layer(RenderType type, VertexBuffer vbo) {}

        private static final int MIN_CACHE_ITEMS = 16;

        // Per-frame staging (reused without allocation)
        private ItemStack[] reqStacks = new ItemStack[64];
        private int[] reqSlotIdx = new int[64];
        private int[] reqXs = new int[64];
        private int[] reqYs = new int[64];
        private int reqCount;

        // Snapshot of the currently baked GPU buffers
        private ItemStack[] bakedStacks = new ItemStack[0];
        private int[] bakedXs = new int[0];
        private int[] bakedYs = new int[0];
        private int bakedCount;
        private int bakedSlot;
        private Object bakedAtlasSprite;
        private Object bakedLevel;
        private boolean bakedValid;
        private int[] bakedCustomSlots = new int[0];
        private int bakedCustomCount;

        private final List<Layer> litLayers = new ArrayList<>();
        private final List<Layer> flatLayers = new ArrayList<>();
        private final ItemBatch fallbackBatch = new ItemBatch();
        private boolean vboDisabled;

        void begin() {
            Arrays.fill(reqStacks, 0, reqCount, null);
            reqCount = 0;
        }

        /**
         * Offers a non-collapsed grid slot for VBO caching using only cheap stack predicates (no {@code getModel()}).
         * Returns false when the caller must draw this slot live via {@link Draw#stack}.
         */
        boolean offer(int slotIdx, ItemStack stack, int x, int y) {
            if (stack.isEmpty() || stack.hasFoil()
                    || FluidDisplay.is(stack) || IngredientCarrier.is(stack)
                    || stack.is(Items.COMPASS) || stack.is(Items.CLOCK) || stack.is(Items.RECOVERY_COMPASS)) {
                return false;
            }
            if (reqCount == reqStacks.length) {
                final int next = reqCount << 1;
                reqStacks = Arrays.copyOf(reqStacks, next);
                reqSlotIdx = Arrays.copyOf(reqSlotIdx, next);
                reqXs = Arrays.copyOf(reqXs, next);
                reqYs = Arrays.copyOf(reqYs, next);
            }
            reqStacks[reqCount] = stack;
            reqSlotIdx[reqCount] = slotIdx;
            reqXs[reqCount] = x;
            reqYs[reqCount] = y;
            reqCount++;
            return true;
        }

        void draw(GuiGraphics g, int slot, java.util.function.IntConsumer customSlotFallback) {
            if (reqCount == 0) return;
            final Minecraft mc = Minecraft.getInstance();
            if (vboDisabled || reqCount < MIN_CACHE_ITEMS) {
                release();
                drawLive(g, slot, customSlotFallback);
                return;
            }

            final Object level = mc.level;
            final Object atlasSprite = mc.getModelManager()
                    .getAtlas(TextureAtlas.LOCATION_BLOCKS)
                    .getSprite(MissingTextureAtlasSprite.getLocation());

            if (!matchesBaked(slot, atlasSprite, level)) {
                if (!bake(mc, slot, atlasSprite, level)) {
                    drawLive(g, slot, customSlotFallback);
                    return;
                }
            }

            g.flush();
            if (!litLayers.isEmpty() || !flatLayers.isEmpty()) {
                final Matrix4f mv = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(g.pose().last().pose());
                final Matrix4f proj = RenderSystem.getProjectionMatrix();
                if (!litLayers.isEmpty()) drawLayers(litLayers, mv, proj);
                if (!flatLayers.isEmpty()) {
                    Lighting.setupForFlatItems();
                    try {
                        drawLayers(flatLayers, mv, proj);
                    } finally {
                        Lighting.setupFor3DItems();
                    }
                }
            }
            for (int i = 0; i < bakedCustomCount; i++) {
                customSlotFallback.accept(bakedCustomSlots[i]);
            }
        }

        private void drawLive(GuiGraphics g, int slot, java.util.function.IntConsumer customSlotFallback) {
            fallbackBatch.reset();
            for (int i = 0; i < reqCount; i++) {
                if (!fallbackBatch.add(reqStacks[i], reqXs[i], reqYs[i])) {
                    customSlotFallback.accept(reqSlotIdx[i]);
                }
            }
            fallbackBatch.flush(g, slot);
        }

        private boolean matchesBaked(int slot, Object atlasSprite, Object level) {
            if (!bakedValid || reqCount != bakedCount || slot != bakedSlot
                    || atlasSprite != bakedAtlasSprite || level != bakedLevel) {
                return false;
            }
            for (int i = 0; i < reqCount; i++) {
                if (reqStacks[i] != bakedStacks[i] || reqXs[i] != bakedXs[i] || reqYs[i] != bakedYs[i]) {
                    return false;
                }
            }
            return true;
        }

        private boolean bake(Minecraft mc, int slot, Object atlasSprite, Object level) {
            release();
            final ItemRenderer ir = mc.getItemRenderer();
            final ItemBatch.Pass lit = new ItemBatch.Pass();
            final ItemBatch.Pass flat = new ItemBatch.Pass();
            if (bakedCustomSlots.length < reqCount) bakedCustomSlots = new int[reqCount];
            bakedCustomCount = 0;

            for (int i = 0; i < reqCount; i++) {
                final ItemStack stack = reqStacks[i];
                final BakedModel model = ir.getModel(stack, mc.level, mc.player, 0);
                if (model.isCustomRenderer()) {
                    bakedCustomSlots[bakedCustomCount++] = reqSlotIdx[i];
                } else if (stack.is(Items.SPAWNER)) {
                    final ItemStack egg = SpawnerLook.eggOf(stack);
                    if (egg.isEmpty()) {
                        (model.usesBlockLight() ? lit : flat).add(stack, model, reqXs[i], reqYs[i], false);
                    } else if (egg.hasFoil()) {
                        bakedCustomSlots[bakedCustomCount++] = reqSlotIdx[i];
                    } else {
                        final BakedModel eggModel = ir.getModel(egg, mc.level, mc.player, 0);
                        if (eggModel.isCustomRenderer()) {
                            bakedCustomSlots[bakedCustomCount++] = reqSlotIdx[i];
                        } else {
                            (model.usesBlockLight() ? lit : flat).add(stack, model, reqXs[i], reqYs[i], false);
                            (eggModel.usesBlockLight() ? lit : flat).add(egg, eggModel, reqXs[i], reqYs[i], true);
                        }
                    }
                } else {
                    (model.usesBlockLight() ? lit : flat).add(stack, model, reqXs[i], reqYs[i], false);
                }
            }

            final boolean scaled = slot != 18;
            final float factor = scaled ? (slot - 2) / 16f : 1f;
            try {
                if (lit.count > 0) bakePass(ir, lit, scaled, factor, litLayers);
                if (flat.count > 0) bakePass(ir, flat, scaled, factor, flatLayers);
            } catch (RuntimeException e) {
                release();
                vboDisabled = true;
                NotEnoughItems.LOGGER.warn("NEI item panel VBO cache disabled, falling back to batched rendering: {}", e.toString());
                return false;
            }

            if (bakedStacks.length < reqCount) {
                bakedStacks = new ItemStack[reqCount];
                bakedXs = new int[reqCount];
                bakedYs = new int[reqCount];
            }
            System.arraycopy(reqStacks, 0, bakedStacks, 0, reqCount);
            System.arraycopy(reqXs, 0, bakedXs, 0, reqCount);
            System.arraycopy(reqYs, 0, bakedYs, 0, reqCount);
            bakedCount = reqCount;
            bakedSlot = slot;
            bakedAtlasSprite = atlasSprite;
            bakedLevel = level;
            bakedValid = true;
            return true;
        }

        private static void drawLayers(List<Layer> layers, Matrix4f mv, Matrix4f proj) {
            for (int i = 0, n = layers.size(); i < n; i++) {
                final Layer layer = layers.get(i);
                layer.type.setupRenderState();
                try {
                    final ShaderInstance shader = RenderSystem.getShader();
                    if (shader != null) {
                        layer.vbo.bind();
                        layer.vbo.drawWithShader(mv, proj, shader);
                        VertexBuffer.unbind();
                    }
                } finally {
                    layer.type.clearRenderState();
                }
            }
        }

        private static void bakePass(ItemRenderer ir, ItemBatch.Pass pass, boolean scaled, float factor, List<Layer> out) {
            final PoseStack pose = new PoseStack();
            final record Rec(ByteBufferBuilder bytes, BufferBuilder builder) {}
            final Map<RenderType, Rec> builders = new LinkedHashMap<>();
            final MultiBufferSource source = rt -> builders.computeIfAbsent(rt, type -> {
                final ByteBufferBuilder bytes = new ByteBufferBuilder(Math.max(256, type.bufferSize()));
                return new Rec(bytes, new BufferBuilder(bytes, type.mode(), type.format()));
            }).builder;
            try {
                ItemBatch.renderPass(ir, pose, source, pass, scaled, factor);
                for (Map.Entry<RenderType, Rec> e : builders.entrySet()) {
                    final RenderType rt = e.getKey();
                    final Rec rec = e.getValue();
                    final MeshData mesh = rec.builder.build();
                    if (mesh == null) continue;
                    if (rt.sortOnUpload()) {
                        mesh.sortQuads(rec.bytes, VertexSorting.ORTHOGRAPHIC_Z);
                    }
                    final VertexBuffer vbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
                    vbo.bind();
                    vbo.upload(mesh);
                    VertexBuffer.unbind();
                    out.add(new Layer(rt, vbo));
                }
            } finally {
                for (Rec rec : builders.values()) {
                    rec.bytes.close();
                }
            }
        }

        void release() {
            for (int i = 0; i < litLayers.size(); i++) litLayers.get(i).vbo.close();
            for (int i = 0; i < flatLayers.size(); i++) flatLayers.get(i).vbo.close();
            litLayers.clear();
            flatLayers.clear();
            bakedValid = false;
            bakedCount = 0;
            bakedCustomCount = 0;
            Arrays.fill(bakedStacks, null);
            bakedAtlasSprite = null;
            bakedLevel = null;
        }
    }
}
