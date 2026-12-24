package codechicken.nei.recipe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;

import codechicken.nei.Lang;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.item.FluidDisplay;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;

/**
 * NEI's "All Handler Recipes" dump (Tools > Data Dumps): every recipe as one JSON object per line. Combined writes
 * {@code dumps/recipes.jsonl}; Separate writes one file per recipe type to {@code dumps/recipes/}.
 *
 * Each object has {@code handler} (the recipe type's name, the recipe window's tab), {@code ingredients} and
 * {@code results}. A slot is {@code name} (the item's registry id), {@code Count}, {@code components} (the stack's data
 * components, as the game encodes them, when it has any), and {@code anyOf} (every accepted stack, without Count) when
 * the slot takes more than one. An ingredient of a crafting grid has {@code returns} (its crafting remainder) when the
 * item leaves one. A fluid also has {@code fluid} (its id) and {@code amount} (millibuckets). A result that drops only
 * sometimes has {@code chance} (a fraction, null when unknown); an input a craft does not use up has {@code notConsumed},
 * and one that leaves something behind has {@code leaves}.
 */
public final class RecipeJsonWriter {

    private static final String ILLEGAL = "\"<>|:*?\\/";

    private RecipeJsonWriter() {}

    /**
     * Reads every recipe on the client thread and writes the files on a background thread. The chat says how many were
     * dumped (and how many were skipped because they threw an error).
     */
    public static void dumpAll(boolean separate) {
        final Minecraft mc = Minecraft.getInstance();
        final Path root = mc.gameDirectory.toPath().resolve("dumps");
        final Map<String, List<String>> byTab = new LinkedHashMap<>();
        final List<String> lines = new ArrayList<>();
        int skipped = 0;

        try {
            for (RecipeView view : RecipeIndex.allViews()) {
                final String line;
                try {
                    line = json(view).toString();
                } catch (RuntimeException e) {
                    NotEnoughItems.LOGGER.warn("Skipping recipe of {}: {}", view.title(), e.toString());
                    skipped++;
                    continue;
                }
                lines.add(line);
                if (separate) byTab.computeIfAbsent(view.title(), k -> new ArrayList<>()).add(line);
            }
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.error("Error dumping recipes", e);
            say(Lang.get("nei.recipe.dump_failed", e.getMessage()));
            return;
        }

        final int dumped = lines.size();
        final int failed = skipped;
        final Path dir = root.resolve("recipes");
        final Path combined = root.resolve("recipes.jsonl");
        new Thread(() -> {
            try {
                if (separate) {
                    writeSeparate(dir, byTab);
                } else {
                    Files.createDirectories(root);
                    Files.write(combined, lines, StandardCharsets.UTF_8);
                }
                final Path shown = separate ? dir : combined;
                mc.execute(() -> {
                    dumpedTo(dumped, shown);
                    if (failed > 0) say(Lang.get("nei.recipe.dump_skipped", failed));
                });
            } catch (IOException | RuntimeException e) {
                NotEnoughItems.LOGGER.error("Error dumping recipes", e);
                mc.execute(() -> say(Lang.get("nei.recipe.dump_failed", e.getMessage())));
            }
        }, "NEI-recipe-dump").start();
    }

    /** One file per recipe type; the folder's old files go first and a repeated name gets _2, _3 ... (NEI's naming). */
    private static void writeSeparate(Path dir, Map<String, List<String>> byTab) throws IOException {
        Files.createDirectories(dir);
        try (var old = Files.list(dir)) {
            for (Path f : old.toList()) if (Files.isRegularFile(f)) Files.delete(f);
        }
        for (Map.Entry<String, List<String>> tab : byTab.entrySet()) {
            final String name = cleanFileName(tab.getKey().trim());
            Path file = dir.resolve(name + ".jsonl");
            for (int i = 2; Files.exists(file); i++) file = dir.resolve(name + "_" + i + ".jsonl");
            Files.write(file, tab.getValue(), StandardCharsets.UTF_8);
        }
    }

    /** NEI's {@code GuiItemIconDumper.cleanFileName}: control characters and the characters a file name may not hold become _. */
    public static String cleanFileName(String name) {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);
            sb.append(c < 32 || ILLEGAL.indexOf(c) >= 0 ? '_' : c);
        }
        return sb.toString();
    }

    private static void say(String text) {
        final var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Component.literal(text));
    }

    /** "<n> recipes were dumped to <path>", the path a link that opens the file (NEI's chat link). */
    private static void dumpedTo(int count, Path file) {
        final var player = Minecraft.getInstance().player;
        if (player == null) return;
        final Path base = Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
        final Path abs = file.toAbsolutePath().normalize();
        final String shown = base.relativize(abs).toString().replace('\\', '/');
        player.sendSystemMessage(Lang.of("nei.recipe.dumped_to", count).append(Component.literal(shown)
                .withStyle(style -> style.withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, abs.toString())))));
    }

    private static JsonObject json(RecipeView view) {
        final boolean grid = view.crafting() != RecipeView.Crafting.NONE;
        final JsonArray ingredients = new JsonArray();
        final JsonArray results = new JsonArray();
        for (SlotView slot : view.slots()) {
            final JsonObject one = slotJson(slot.options(), !slot.output() && grid);
            if (slot.output()) {
                // a result that drops only sometimes: its chance (null in the file when the recipe's mod does not say how often)
                if (slot.chanced()) {
                    if (slot.chanceKnown()) one.addProperty("chance", slot.chance());
                    else one.add("chance", com.google.gson.JsonNull.INSTANCE);
                }
                results.add(one);
            } else {
                if (!slot.consumed()) one.addProperty("notConsumed", true);
                if (!slot.remainder().isEmpty()) one.add("leaves", stackJson(slot.remainder(), true));
                ingredients.add(one);
            }
        }
        final JsonObject json = new JsonObject();
        json.addProperty("handler", view.title());
        json.add("ingredients", ingredients);
        json.add("results", results);
        return json;
    }

    /** A slot shows its first stack; {@code anyOf} lists every stack it accepts. */
    private static JsonObject slotJson(List<ItemStack> options, boolean craftingGrid) {
        final JsonObject json = stackJson(options.get(0), true);
        if (options.size() > 1) {
            final JsonArray anyOf = new JsonArray();
            for (ItemStack option : options) anyOf.add(stackJson(option, false));
            json.add("anyOf", anyOf);
        }
        if (craftingGrid) {
            final ItemStack remainder = remainder(options.get(0));
            if (!remainder.isEmpty()) json.add("returns", stackJson(remainder, true));
        }
        return json;
    }

    private static JsonObject stackJson(ItemStack stack, boolean withCount) {
        final JsonObject json = new JsonObject();
        json.addProperty("name", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        if (withCount) json.addProperty("Count", stack.getCount());
        if (FluidDisplay.isFluid(stack)) {
            json.addProperty("fluid", FluidDisplay.idOf(stack));
            final int mb = FluidDisplay.itemFluidAmount(stack);
            json.addProperty("amount", mb > 0 ? mb : stack.getCount());
        }
        final DataComponentPatch patch = stack.getComponentsPatch();
        if (!patch.isEmpty()) json.add("components", components(patch));
        return json;
    }

    /** The patch as the game's own codec writes it (the registry's ids and values, with the client's registries). */
    private static JsonElement components(DataComponentPatch patch) {
        final var level = Minecraft.getInstance().level;
        if (level == null) throw new IllegalStateException("no level");
        final var ops = RegistryOps.create(JsonOps.INSTANCE, level.registryAccess());
        return DataComponentPatch.CODEC.encodeStart(ops, patch).result()
                .orElseThrow(() -> new IllegalStateException("components do not encode"));
    }

    private static ItemStack remainder(ItemStack stack) {
        if (!stack.getItem().hasCraftingRemainingItem()) return ItemStack.EMPTY;
        return new ItemStack(stack.getItem().getCraftingRemainingItem());
    }
}
