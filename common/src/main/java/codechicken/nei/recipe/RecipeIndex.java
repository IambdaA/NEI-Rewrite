package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import codechicken.nei.Lang;
import codechicken.nei.NotEnoughItems;
import codechicken.nei.Presets;
import codechicken.nei.item.RecipeRemoval;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

/**
 * Lookup tables from an item to the recipes that make it and the recipes that use it. Built lazily on the client
 * thread (resolving tags needs the world), and rebuilt after the server sends new recipes.
 */
public final class RecipeIndex {

    /**
     * {@code catalysts}: the recipes a machine can make, by the machine (NEI's catalyst handler of a usage lookup).
     * {@code byRecipe}: the views made from each recipe of the game's recipe list, by its id.
     */
    private record Index(VariantIndex<Item, RecipeView> outputs, VariantIndex<Item, RecipeView> inputs,
            Map<Item, List<RecipeView>> catalysts, int total, List<RecipeView> crafting, List<RecipeView> all,
            Map<RecipeView, net.minecraft.resources.Identifier> craftIds, Map<net.minecraft.resources.ResourceKey<?>, List<RecipeView>> byRecipe) {}

    private static volatile Index index;

    private RecipeIndex() {}

    private static volatile int revision;

    // Built on a background thread, started on the first client tick in a world (prewarm): in a big pack (All the Mods 9
    // Expert: 364,000 JEI recipes) reading every recipe takes close to a minute, and doing that on the client thread made
    // a single-player world time out. A lookup made before the index is ready answers with no recipes at once and says
    // so on screen; revision() changes when it is ready. The client thread never builds the index itself.

    /** What a lookup answers while the index is being built. */
    private static final Index EMPTY = new Index(VariantIndex.empty(), VariantIndex.empty(), Map.of(), 0, List.of(), List.of(), Map.of(), Map.of());

    // client thread only
    private static CompletableFuture<Index> pending;
    private static int pendingRevision;
    /** Builds one index at a time, in order (the JEI bridge reads JEI's tables while it builds). */
    private static final java.util.concurrent.ExecutorService BUILDER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "NEI recipe index");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    public static synchronized void invalidate() {
        index = null;
        stale = false;
        revision++;
    }

    /** The recipes changed, but the index in use goes on answering until the new one is built (the cache's stand-in gives way to JEI's). */
    public static synchronized void invalidateKeeping() {
        stale = index != null;
        if (!stale) index = null;
        revision++;
    }

    private static volatile boolean stale;

    /** True once the index is built (a lookup then answers from it). */
    public static boolean ready() {
        return index != null;
    }

    /** Called every client tick: starts building the index in the background as soon as there is a world. */
    public static void prewarm() {
        if (Minecraft.getInstance().level == null) return;
        RecipeSources.applyNextTick();
        RecipeCache.tick();
        if ((index == null || stale) && !RecipeSources.waiting()) start(); // JEI still loading: build once it is here
    }


    /** Makes the built index the current one, unless the recipes changed while it was being built. */
    private static synchronized boolean publish(Index built, int builtFor) {
        if (builtFor != revision) return false;
        index = built;
        stale = false;
        revision++;
        return true;
    }

    /** Starts the background build for the current recipes (once per revision); null without a world. */
    private static CompletableFuture<Index> start() {
        final var level = Minecraft.getInstance().level;
        if (level == null) return null;
        final int rev = revision;
        if (pending != null && pendingRevision == rev) return pending;

        final List<RecipeHolder<?>> recipes = ClientRecipes.all();
        final ContextMap context = SlotDisplayContext.fromLevel(level);
        final CompletableFuture<Index> job = new CompletableFuture<>();
        BUILDER.execute(() -> {
            for (int attempt = 1; ; attempt++) {
                if (rev != revision) {
                    job.complete(EMPTY); // the recipes changed while waiting: a newer build follows
                    return;
                }
                try {
                    final Index built = build(context, recipes);
                    publish(built, rev);
                    job.complete(built);
                    return;
                } catch (Throwable e) {
                    // a mod's category or a reload racing the read: try once more here, never on the client thread
                    NotEnoughItems.LOGGER.error("NEI could not build its recipe index in the background (attempt {} of 2)", attempt, e);
                    if (attempt == 2) {
                        job.completeExceptionally(e);
                        return;
                    }
                }
            }
        });
        pending = job;
        pendingRevision = rev;
        return job;
    }

    /** Changes whenever the index is dropped (new recipes arrived): what was worked out from it is stale. */
    public static int revision() {
        return revision;
    }

    /** Every recipe that makes the item, in any variant (a bookmark's recipe is found among them). */
    public static List<RecipeView> recipesFor(Item item) {
        return get().outputs().any(item);
    }

    /** {@link #recipesFor(Item)} without the pages that only name the item as an invisible result: those have no amount to craft with. */
    public static List<RecipeView> makersOf(Item item) {
        final List<RecipeView> all = recipesFor(item);
        for (RecipeView view : all) {
            if (!shows(view, item)) return all.stream().filter(v -> shows(v, item)).toList();
        }
        return all;
    }

    private static boolean shows(RecipeView view, Item item) {
        if (view.unseen().isEmpty()) return true;
        for (SlotView slot : view.slots()) {
            if (!slot.output()) continue;
            for (ItemStack option : slot.options()) if (option.getItem() == item) return true;
        }
        return false;
    }

    /**
     * The recipes that make this stack: for an item JEI tells variants of (a potion's contents), those of its variant and
     * those that make the plain item; otherwise every recipe of the item.
     */
    public static List<RecipeView> recipesFor(ItemStack stack) {
        return get().outputs().get(stack.getItem(), variantOf(stack), exact(stack));
    }

    /** The recipes that use this stack (variants as in {@link #recipesFor(ItemStack)}), with a machine's recipes. */
    public static List<RecipeView> usesOf(ItemStack stack, boolean withCatalysts) {
        final Index i = get();
        if (exact(stack)) return i.inputs().get(stack.getItem(), variantOf(stack), true); // a bee or chemical is no machine
        return withMade(i, i.inputs().get(stack.getItem(), variantOf(stack)), stack.getItem(), withCatalysts);
    }

    /** True if {@link #recipesFor(ItemStack)} or {@link #usesOf(ItemStack, boolean)} would find something. */
    public static boolean any(ItemStack stack, boolean uses, boolean withCatalysts) {
        final Index i = get();
        final String variant = variantOf(stack);
        if (exact(stack)) return (uses ? i.inputs() : i.outputs()).has(stack.getItem(), variant, true);
        if (!uses) return i.outputs().has(stack.getItem(), variant);
        return i.inputs().has(stack.getItem(), variant)
                || withCatalysts && !i.catalysts().getOrDefault(stack.getItem(), List.of()).isEmpty();
    }

    /** {@link #variantOf(ItemStack)}, read once per stack object during one index build. */
    private static String variantOf(ItemStack stack, Map<ItemStack, String> known) {
        if (stack.isEmpty() || SHARED.contains(stack.getItem())) return "";
        if (stack.getComponentsPatch().isEmpty()) return "";
        final String v = known.get(stack);
        if (v != null) return v;
        final String made = VariantIndex.variant(stack.getItem(), codechicken.nei.item.FluidDisplay.subtypeOf(stack), SHARED);
        known.put(stack, made);
        return made;
    }

    /**
     * What tells this stack apart from other stacks of its item in the index: JEI's subtype ("" without one). A stack with
     * no components (NBT on 1.20.1) is the plain item. Only an item with a JEI subtype interpreter has variants, so damage, a
     * name or enchantments on a tool change nothing.
     */
    public static String variantOf(ItemStack stack) {
        if (stack.isEmpty() || SHARED.contains(stack.getItem())) return "";
        if (stack.isEmpty() || stack.getComponentsPatch().isEmpty()) return "";
        return VariantIndex.variant(stack.getItem(), codechicken.nei.item.FluidDisplay.subtypeOf(stack), SHARED);
    }

    /**
     * A carrier (a JEI ingredient that is no item, such as a bee or a chemical, in a glass bottle) finds only the recipes
     * that list that ingredient: a plain glass bottle is another thing, not "any variant" of it.
     */
    private static boolean exact(ItemStack stack) {
        return codechicken.nei.item.IngredientCarrier.is(stack);
    }

    /**
     * Items whose kinds share one list of recipes although JEI tells them apart. As in GTNH NEI, every enchanted book finds
     * every book recipe (its books differ only by NBT, and NEI matches by item and damage). JEI's shield interpreter reads
     * banner patterns: a patterned shield keeps the shield's recipes, as before the index knew about variants.
     */
    private static final Set<Item> SHARED = Set.of(net.minecraft.world.item.Items.ENCHANTED_BOOK,
            net.minecraft.world.item.Items.SHIELD);

    public static List<RecipeView> usesOf(Item item) {
        return usesOf(item, true);
    }

    /**
     * The recipes that use the item. With {@code withCatalysts} a machine's uses also list every recipe it can make (NEI's
     * {@code getUsageAndCatalystHandler}); NEI leaves those out while JEI Style Recipe Catalysts is None or Ctrl is held.
     */
    public static List<RecipeView> usesOf(Item item, boolean withCatalysts) {
        final Index i = get();
        return withMade(i, i.inputs().any(item), item, withCatalysts);
    }

    private static List<RecipeView> withMade(Index i, List<RecipeView> uses, Item item, boolean withCatalysts) {
        final List<RecipeView> made = withCatalysts ? i.catalysts().getOrDefault(item, List.of()) : List.of();
        if (made.isEmpty()) return uses;
        final List<RecipeView> all = new ArrayList<>(uses);
        final Set<RecipeView> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        seen.addAll(uses);
        for (RecipeView v : made) if (seen.add(v)) all.add(v);
        return all;
    }

    /** Every recipe type (by title) with its number of recipes and one recipe of it, for NEI's handler dump. */
    public static Map<String, Map.Entry<RecipeView, Integer>> types() {
        final Map<String, java.util.Set<RecipeView>> seen = new java.util.TreeMap<>();
        final Index i = get();
        for (VariantIndex<Item, RecipeView> map : List.of(i.outputs(), i.inputs())) {
            for (List<RecipeView> views : map.lists()) {
                for (RecipeView v : views) {
                    seen.computeIfAbsent(v.title(), k -> java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>())).add(v);
                }
            }
        }
        final Map<String, Map.Entry<RecipeView, Integer>> out = new java.util.LinkedHashMap<>();
        for (var e : seen.entrySet()) out.put(e.getKey(), Map.entry(e.getValue().iterator().next(), e.getValue().size()));
        return out;
    }

    /** Every recipe once, in index order (NEI's "All Handler Recipes" dump). */
    public static List<RecipeView> allViews() {
        return get().all();
    }

    /** Every crafting-table recipe (shaped or shapeless), for the craftables panel. */
    public static List<RecipeView> craftingViews() {
        return get().crafting();
    }

    public static int totalViews() {
        return get().total();
    }

    /** The views NEI made from the game's recipe with this id (a recipe holder's {@code id()}); empty if none. */
    public static List<RecipeView> viewsOfRecipe(net.minecraft.resources.ResourceKey<?> id) {
        return get().byRecipe().getOrDefault(id, List.of());
    }

    /**
     * The id of the game's crafting recipe ({@code CraftingRecipe}, as vanilla and most mods register them) this view was made
     * from, or null for a view from another source (a JEI plugin, a machine). Autocrafting at the server names the recipe by it.
     */
    public static net.minecraft.resources.Identifier craftingRecipeId(RecipeView view) {
        return view == null ? null : get().craftIds().get(view);
    }

    private static Index get() {
        Index i = index;
        if (i != null) return i;
        if (!Minecraft.getInstance().isSameThread()) return EMPTY;
        if (RecipeSources.waiting()) {
            stillReading();
            return EMPTY;
        }

        final CompletableFuture<Index> job = start();
        if (job == null) return EMPTY;
        // No waiting here: the first lookup used to block the game for up to 2 s, and a failed build used to run again on
        // this thread (close to a minute in a big pack). Both builds failing leaves no recipes until the next reload.
        if (job.isCompletedExceptionally()) failed();
        else stillReading();
        return EMPTY;
    }

    private static long lastNotice;

    /** Tells the player the recipes could not be read, at most every 3 seconds. */
    private static void failed() {
        final long now = System.currentTimeMillis();
        if (now - lastNotice < 3000) return;
        lastNotice = now;
        final var gui = Minecraft.getInstance().gui;
        if (gui != null) {
            gui.hud.setOverlayMessage(Lang.of(
                    "nei.index.read_failed"), false);
        }
    }

    /** Tells the player the recipes are not there yet, at most every 3 seconds. */
    private static void stillReading() {
        final long now = System.currentTimeMillis();
        if (now - lastNotice < 3000) return;
        lastNotice = now;
        final var gui = Minecraft.getInstance().gui;
        if (gui != null) {
            gui.hud.setOverlayMessage(Lang.of(
                    "nei.index.still_reading"), false);
        }
    }

    /** False if NEI's "Remove" presets take this recipe out (a view made outside the index, such as a focus lookup's). */
    public static boolean kept(RecipeView view) {
        final Set<String> removed = Presets.removedIds();
        return removed.isEmpty() || keepRecipe(view, removed);
    }

    /** NEI's "Remove" presets: see {@link RecipeRemoval#keep}. */
    private static boolean keepRecipe(RecipeView view, Set<String> removed) {
        final List<List<String>> in = new ArrayList<>();
        final List<List<String>> out = new ArrayList<>();
        for (SlotView slot : view.slots()) {
            final List<String> ids = new ArrayList<>();
            for (ItemStack option : slot.options()) ids.add(codechicken.nei.item.FluidDisplay.idOf(option));
            (slot.output() ? out : in).add(ids);
        }
        return RecipeRemoval.keep(in, out, removed);
    }

    /** More distinct fluids than any real recipe names: the slot stands for "any fluid" (e.g. a fluid identifier or tank). */
    private static boolean wildcardFluids(SlotView slot) {
        if (slot.options().size() <= 16) return false;
        int fluids = 0;
        for (ItemStack option : slot.options()) if (codechicken.nei.item.FluidDisplay.isFluidItem(option.getItem())) fluids++;
        return fluids > 16;
    }

    /** A view with outputs only: a modded machine's display whose inputs the converter could not read. */
    private static boolean resultOnly(RecipeView view) {
        for (SlotView slot : view.slots()) if (!slot.output()) return false;
        return true;
    }

    private static Index build(ContextMap context, List<RecipeHolder<?>> recipes) {
        final VariantIndex<Item, RecipeView> outputs = VariantIndex.identity();
        final VariantIndex<Item, RecipeView> inputs = VariantIndex.identity();
        final Map<Item, List<RecipeView>> catalysts = new java.util.IdentityHashMap<>();
        final List<RecipeView> crafting = new ArrayList<>();
        final List<RecipeView> all = new ArrayList<>(recipes.size());
        final Map<RecipeView, net.minecraft.resources.Identifier> craftIds = new java.util.IdentityHashMap<>();
        final Map<net.minecraft.resources.ResourceKey<?>, List<RecipeView>> byRecipe = new HashMap<>(Math.max(16, recipes.size() * 2));
        int total = 0;

        final Set<String> removedIds = Presets.removedIds();
        RecipeConverter.newBuild();
        // the read shares one stack object between the recipes that list it: its variant is read through JEI once
        final Map<ItemStack, String> variants = new java.util.IdentityHashMap<>();
        try {

        for (RecipeHolder<?> holder : recipes) {
            final List<RecipeDisplay> displays;
            try {
                displays = holder.value().display();
            } catch (RuntimeException e) {
                continue;
            }

            for (RecipeDisplay display : displays) {
                try {
                    final RecipeView view = RecipeConverter.convert(display, context);
                    if (view == null) continue;
                    if (!removedIds.isEmpty() && !keepRecipe(view, removedIds)) continue;
                    total++;
                    all.add(view);
                    byRecipe.computeIfAbsent(holder.id(), k -> new ArrayList<>()).add(view);
                    if (view.crafting() != RecipeView.Crafting.NONE) {
                        crafting.add(view);
                        if (holder.value() instanceof net.minecraft.world.item.crafting.CraftingRecipe
                                && holder.id().registry().equals(net.minecraft.core.registries.Registries.RECIPE.identifier())) {
                            craftIds.put(view, holder.id().identifier());
                        }
                    }

                    for (SlotView slot : view.slots()) {
                        final VariantIndex<Item, RecipeView> target = slot.output() ? outputs : inputs;
                        if (!slot.output() && !slot.indexed()) continue;
                        if (wildcardFluids(slot)) continue; // "any fluid" slot (a machine that takes or makes every fluid): not a recipe of each one

                        for (ItemStack option : slot.options()) {
                            target.add(option.getItem(), variantOf(option, variants), view);
                        }
                    }
                } catch (RuntimeException e) {
                    NotEnoughItems.LOGGER.debug("Skipping unreadable recipe display: {}", e.toString());
                }
            }
        }

        } finally {
            RecipeConverter.endBuild();
        }
        // Recipes from other sources (JEI bridge). Where a source exists, vanilla displays of modded machines that only
        // know their result (RecipeConverter cannot read their inputs) are dropped: the source has the full recipe.
        // the sources may leave out what NEI drew itself (JEI's crafting, furnace ... recipes)
        final Set<Object> ownIds = new java.util.HashSet<>(Math.max(16, byRecipe.size() * 2));
        for (var e : byRecipe.entrySet()) {
            final List<RecipeView> vs = e.getValue();
            for (int vi = 0, vn = vs.size(); vi < vn; vi++) {
                if (!resultOnly(vs.get(vi))) {
                    ownIds.add(e.getKey()); // result-only views may be dropped below
                    break;
                }
            }
        }
        RecipeSources.setOwnIds(ownIds);
        final List<RecipeView> external = RecipeSources.all();
        if (!external.isEmpty()) {
            if (RecipeSources.anyComplete()) {
                outputs.removeIf(RecipeIndex::resultOnly);
                inputs.removeIf(RecipeIndex::resultOnly);
                all.removeIf(RecipeIndex::resultOnly);
                for (List<RecipeView> views : byRecipe.values()) views.removeIf(RecipeIndex::resultOnly);
            }
            if (all instanceof ArrayList<RecipeView> allList) {
                allList.ensureCapacity(allList.size() + external.size());
            }
            for (RecipeView view : external) {
                if (!removedIds.isEmpty() && !keepRecipe(view, removedIds)) continue;
                // a source's view of a game recipe NEI has its own view of (the source's read can be from an earlier build)
                final Object gameId = RecipeSources.gameIdOf(view); // non-null: a type NEI draws itself
                if (gameId != null && !byRecipe.getOrDefault(gameId, List.of()).isEmpty()) continue;
                total++;
                all.add(view);
                for (SlotView slot : view.slots()) {
                    if (!slot.output() && !slot.indexed()) continue;
                    final VariantIndex<Item, RecipeView> target = slot.output() ? outputs : inputs;
                    for (ItemStack option : slot.options()) target.add(option.getItem(), variantOf(option, variants), view);
                }
                for (SlotView slot : view.unseen()) {
                    final VariantIndex<Item, RecipeView> target = slot.output() ? outputs : inputs;
                    for (ItemStack option : slot.options()) target.add(option.getItem(), variantOf(option, variants), view);
                }
                // As in NEI, the "uses" of a machine are the recipes it can make. Not for the types NEI draws itself:
                // its own crafting and furnace recipes aren't listed there either
                if (gameId != null) continue;
                final List<ItemStack> stations = view.stations();
                for (int si = 0, sn = stations.size(); si < sn; si++) {
                    final List<RecipeView> list = catalysts.computeIfAbsent(stations.get(si).getItem(), k -> new ArrayList<>());
                    if (list.isEmpty() || list.get(list.size() - 1) != view) list.add(view);
                }
                if (codechicken.nei.api.API.hasCatalysts()) {
                    for (ItemStack station : codechicken.nei.api.API.catalystsFor(view.title())) {
                        final List<RecipeView> list = catalysts.computeIfAbsent(station.getItem(), k -> new ArrayList<>());
                        if (list.isEmpty() || list.get(list.size() - 1) != view) list.add(view);
                    }
                }
            }
        }

        outputs.finish();
        inputs.finish();
        int fluidOut = 0;
        for (Item item : outputs.keys()) if (codechicken.nei.item.FluidDisplay.isFluidItem(item)) fluidOut++;
        int fluidIn = 0;
        for (Item item : inputs.keys()) if (codechicken.nei.item.FluidDisplay.isFluidItem(item)) fluidIn++;
        NotEnoughItems.LOGGER.info("NEI indexed {} recipe displays; fluids with recipes: {}, with uses: {}", total, fluidOut, fluidIn);
        return new Index(outputs, inputs, catalysts, total, crafting, all, craftIds, byRecipe);
    }
}
