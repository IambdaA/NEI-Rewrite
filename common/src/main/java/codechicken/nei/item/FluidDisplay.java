package codechicken.nei.item;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/**
 * NEI's fluid display items ({@code ItemFluidDisplay}): every fluid gets an item of its own so fluids can sit in the item
 * panel, be searched, and be looked up like items (recipes that make or use them). GTNH NEI uses one item with the fluid in
 * its damage value; here every source fluid gets its own item (ids {@code notenoughitems:fluid/<mod>/<fluid>}), so every
 * place that keys by item works unchanged. They exist only on the client (see {@code client.FluidRegistration}; each loader module registers them): a server
 * that sent them would be refused by clients without the mod. They are never obtainable.
 */
public final class FluidDisplay {

    private static final Map<Item, Fluid> FLUIDS = new HashMap<>();
    private static final Map<Fluid, Item> ITEMS = new HashMap<>();
    /** The id each display item was registered under: kept here so nothing depends on the item registry still holding it. */
    private static final Map<Item, String> IDS = new HashMap<>();
    /** Cached registry id strings for plain items (BuiltInRegistries.ITEM.getKey(item).toString() allocates every call). */
    private static final Map<Item, String> ITEM_ID_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * What tells stacks of one item apart ("subtype identity"), as text; "" for a plain stack. Set by the JEI bridge from
     * JEI's own subtype interpreters, because some mods (NTM: {@code hbm:fluid_icon}) use one item for many fluids and
     * JEI is the one that knows which component says which. Without JEI nothing is a subtype.
     */
    private static volatile java.util.function.Function<ItemStack, String> subtypes = s -> "";

    public static void setSubtypes(java.util.function.Function<ItemStack, String> f) {
        subtypes = f == null ? s -> "" : f;
    }

    public static String subtypeOf(ItemStack stack) {
        final String carried = IngredientCarrier.ingredientIdOf(stack); // a JEI ingredient that is no item: its id is the subtype
        if (carried != null) return carried;
        try {
            final String s = subtypes.apply(stack);
            return s == null ? "" : s;
        } catch (RuntimeException e) {
            return "";
        }
    }

    /**
     * The same identity as JEI's ingredient list tells stacks apart ({@code UidContext.Ingredient}), which can be finer than
     * {@link #subtypeOf} (JEI's recipe context): what a mod hides from the list is matched by this. "" without JEI.
     */
    private static volatile java.util.function.Function<ItemStack, String> listSubtypes = s -> "";

    public static void setListSubtypes(java.util.function.Function<ItemStack, String> f) {
        listSubtypes = f == null ? s -> "" : f;
        codechicken.nei.api.API.subtypesChanged();
    }

    public static String listSubtypeOf(ItemStack stack) {
        try {
            final String s = listSubtypes.apply(stack);
            return s == null ? "" : s;
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** Separates the registry id from JEI's subtype identity in an id: {@code hbm:fluid_icon~<base64url>}. */
    public static final char MARK = '~';
    private static final java.util.Set<String> FLUID_ITEM_IDS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Ids of subtyped item stacks whose tooltip names an amount of fluid ("20mB"): fluids that are items (NTM - Continuum). */
    private static final java.util.Set<String> AMOUNT_IDS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Map<net.minecraft.nbt.CompoundTag, Integer> TOOLTIP_AMOUNTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.regex.Pattern MB = java.util.regex.Pattern.compile("(\\d[\\d,]*)\\s*mB", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final Map<String, ItemStack> KNOWN = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile java.util.function.Supplier<? extends Iterable<ItemStack>> scanner;
    private static volatile boolean scanned;

    /** Called by the JEI bridge when its runtime (re)starts: all ingredient stacks, to rebuild a stack from a saved id. */
    public static void setScanner(java.util.function.Supplier<? extends Iterable<ItemStack>> all) {
        scanner = all;
        scanned = false;
        REPRESENTED.clear();
        represented = false;
        KNOWN.clear();
        AMOUNT_IDS.clear();
        TOOLTIP_AMOUNTS.clear();
    }

    /**
     * The id of a stack: its registry id, plus {@code ~} and JEI's subtype identity when JEI tells stacks of this item
     * apart (NTM's {@code hbm:fluid_icon}: one item, a fluid in the stack's NBT). Two stacks have the same id exactly when
     * JEI treats them as the same ingredient, whatever else they carry (an amount). No tab, comma or | in it.
     */
    public static String idOf(ItemStack stack) {
        final String plain = idOf(stack.getItem());
        if (stack.isEmpty() || !stack.hasTag()) return plain;
        final String sub = subtypeOf(stack);
        if (sub.isEmpty()) return plain;
        final String id = plain + MARK + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(sub.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (!KNOWN.containsKey(id)) {
            KNOWN.putIfAbsent(id, Stacks.withCount(stack, 1));
        }
        return id;
    }

    /** Is this id a fluid: one of NEI's fluid display items, or an item whose tooltip gave an amount of fluid? */
    public static boolean isFluidId(String id) {
        return id != null && (FLUID_ITEM_IDS.contains(id) || AMOUNT_IDS.contains(id) || IngredientIds.isMeasuredCarrierId(id));
    }

    /** A fluid's display stack carrying the amount in millibuckets as its count (the count is what recipes and bookmarks add up). */
    public static ItemStack stackOf(Fluid fluid, long millibuckets) {
        final ItemStack stack = stackOf(fluid);
        if (!stack.isEmpty() && millibuckets > 1) stack.setCount((int) Math.min(Integer.MAX_VALUE, millibuckets));
        return stack;
    }

    /**
     * The millibuckets a fluid-as-item stack stands for, read from its tooltip ("20mB": NTM - Continuum draws every fluid as
     * one item whose amount is in a component only that mod can read), or 0. Only stacks JEI says have a subtype are asked.
     */
    public static int itemFluidAmount(ItemStack stack) {
        if (stack.isEmpty() || !stack.hasTag() || subtypeOf(stack).isEmpty()) return 0;
        if (!namedLikeFluid(stack)) return 0; // a pack, barrel or tank of a fluid is an item, only the fluid itself counts in mB
        final net.minecraft.nbt.CompoundTag tag = stack.getTag();
        Integer cached = TOOLTIP_AMOUNTS.get(tag);
        if (cached == null) {
            cached = TOOLTIP_AMOUNTS.computeIfAbsent(tag.copy(), k -> readTooltipAmount(stack));
        }
        final int amount = cached;
        if (amount > 0) AMOUNT_IDS.add(idOf(stack));
        return amount;
    }

    private static int readTooltipAmount(ItemStack stack) {
        try {
            for (var line : codechicken.nei.client.Tooltips.offThread(() -> codechicken.nei.client.Tooltips.plainLines(stack))) {
                final var m = MB.matcher(line.getString());
                if (m.find()) return Integer.parseInt(m.group(1).replace(",", ""));
            }
        } catch (RuntimeException e) {
            // a broken tooltip of a mod: no amount
        }
        return 0;
    }

    private static volatile java.util.Set<String> fluidNames = java.util.Set.of();
    private static volatile int fluidNamesFor = -1;

    /**
     * Whether an item is named exactly like a fluid NEI knows: NTM - Continuum's droplet "Unsaturated Hydrocarbons" is the
     * fluid, NTM's "Packaged Natural Gas" or a "Fluid Barrel: ..." only hold one, even though their tooltips say "32000mB".
     */
    public static boolean namedLikeFluid(ItemStack stack) {
        final int size = ITEMS.size();
        if (fluidNamesFor != size) {
            synchronized (FluidDisplay.class) {
                if (fluidNamesFor != size) {
                    final java.util.Set<String> names = new java.util.HashSet<>(size * 2);
                    for (Fluid fluid : ITEMS.keySet()) {
                        final String name = plainName(codechicken.nei.NotEnoughItems.platform().fluidName(fluid));
                        if (name != null && !name.isEmpty()) names.add(name.toLowerCase(java.util.Locale.ROOT));
                    }
                    fluidNames = names;
                    fluidNamesFor = size;
                }
            }
        }
        final String name = plainName(stack.getHoverName());
        return name != null && fluidNames.contains(name.toLowerCase(java.util.Locale.ROOT));
    }

    /** An amount of fluid as short text that fits a slot: {@code 250mB}, {@code 1B}, {@code 2.5B}, {@code 12B}. */
    public static String amountLabel(long mb) {
        if (mb < 1000 || codechicken.nei.NEIConfig.FLUID_MB_ONLY.getAsBoolean()) return mb + "mB";
        if (mb % 1000 == 0) return (mb / 1000) + "B";
        if (mb < 10_000) return String.format(java.util.Locale.ROOT, "%.1fB", mb / 1000.0).replace(".0B", "B");
        return (mb / 1000) + "B";
    }

    /** The first "<n>mB" in some lines of text (a recipe slot's tooltip), or 0. */
    public static int amountIn(java.util.List<? extends net.minecraft.network.chat.Component> lines) {
        for (var line : lines) {
            final var m = MB.matcher(line.getString());
            if (m.find()) {
                try {
                    return Integer.parseInt(m.group(1).replace(",", ""));
                } catch (NumberFormatException e) {
                    return 0;
                }
            }
        }
        return 0;
    }

    /** Remembers that this stack's id is a fluid (an amount was read for it). */
    public static void markFluid(ItemStack stack) {
        AMOUNT_IDS.add(idOf(stack));
    }

    /** The registry id inside an id (without the subtype part). */
    public static String plainId(String id) {
        final int at = id.indexOf(MARK);
        return at < 0 ? id : id.substring(0, at);
    }

    /** The stack of a subtyped id (seen in recipes so far, else found in JEI's ingredient list), or empty. */
    public static ItemStack stackOf(String id) {
        if (IngredientIds.isCarrierId(id)) return IngredientCarrier.ofCarrierId(id); // rebuilt from the id itself, with or without JEI
        ItemStack seen = KNOWN.get(id);
        if (seen == null && !scanned && scanner != null) {
            scanned = true;
            try {
                for (ItemStack listed : scanner.get()) idOf(listed);
            } catch (RuntimeException e) {
                // JEI not ready: the id stays unknown for now
                scanned = false;
            }
            seen = KNOWN.get(id);
        }
        return seen == null ? ItemStack.EMPTY : seen.copy();
    }

    private FluidDisplay() {}

    private static final Map<Fluid, ItemStack> REPRESENTED = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean represented;

    /**
     * The item a mod uses to stand for this fluid, or empty: NTM - Continuum registers every fluid as a Minecraft fluid but
     * describes it (name, traits, help) only on its {@code hbm:fluid_icon} item, told apart from the other fluids' icons by
     * JEI's subtype. Found among JEI's items: a stack of the fluid's mod whose subtype text names the fluid ({@code unsaturateds}
     * for {@code hbm:unsaturateds}). Several items may carry a fluid (icons, buckets, canisters): the one with the shortest
     * name wins (the plain fluid name), then the one recipes use as a fluid, then the one that stands for the most fluids. Without JEI, or when no subtype names the fluid, nothing.
     */
    public static ItemStack representative(Fluid fluid) {
        if (fluid == null) return ItemStack.EMPTY;
        if (!represented && scanner != null) {
            represented = true;
            try {
                indexRepresentatives();
                codechicken.nei.ItemList.refilter(); // a fluid whose stand-in is listed leaves the list (see standInListed)
            } catch (RuntimeException e) {
                represented = false; // JEI not ready yet
            }
        }
        final ItemStack stack = REPRESENTED.get(fluid);
        return stack == null ? ItemStack.EMPTY : stack.copy();
    }

    /**
     * A fluid display stack whose fluid has a stand-in item: the item list leaves it out, the stand-in (NTM's droplet) is
     * listed already. Only what was found so far counts, so this never scans JEI's list itself (the filter runs on worker threads).
     */
    public static boolean hasStandIn(ItemStack stack) {
        final Fluid fluid = fluidOf(stack);
        return fluid != null && REPRESENTED.containsKey(fluid);
    }

    /** A fluid display stack whose stand-in is itself in the item list (only then the fluid's own entry is left out). */
    public static boolean standInListed(ItemStack stack) {
        if (REPRESENTED.isEmpty()) return false;
        final Fluid fluid = fluidOf(stack);
        final ItemStack standIn = fluid == null ? null : REPRESENTED.get(fluid);
        return standIn != null && codechicken.nei.ItemList.listed(idOf(standIn));
    }

    private static void indexRepresentatives() {
        // "<namespace>:<word>" of every word of a subtype -> the stacks that carry it, by item
        final Map<String, Map<Item, ItemStack>> byWord = new HashMap<>();
        final Map<Item, Integer> fluidsPerItem = new HashMap<>();
        final java.util.Set<Item> fluidItems = new java.util.HashSet<>();
        for (String id : AMOUNT_IDS) {
            final Item item = BuiltInRegistries.ITEM.get(new net.minecraft.resources.ResourceLocation(plainId(id)));
            if (item != null) fluidItems.add(item);
        }
        for (ItemStack stack : scanner.get()) {
            if (stack.isEmpty() || FLUIDS.containsKey(stack.getItem())) continue;
            final String sub = subtypeOf(stack);
            if (sub.isEmpty()) continue;
            final String ns = BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace();
            for (String word : sub.toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9_]+")) {
                if (word.isEmpty()) continue;
                byWord.computeIfAbsent(ns + ":" + word, k -> new HashMap<>()).putIfAbsent(stack.getItem(), stack.copy());
            }
        }
        for (Fluid fluid : ITEMS.keySet()) {
            final Map<Item, ItemStack> found = byWord.get(BuiltInRegistries.FLUID.getKey(fluid).toString());
            if (found != null) for (Item item : found.keySet()) fluidsPerItem.merge(item, 1, Integer::sum);
        }
        for (Fluid fluid : ITEMS.keySet()) {
            final Map<Item, ItemStack> found = byWord.get(BuiltInRegistries.FLUID.getKey(fluid).toString());
            if (found == null) continue;
            // only an item named exactly like the fluid stands for it: NTM - Continuum's icon is "Unsaturated Hydrocarbons",
            // while a bucket ("... Bucket"), a tank ("Fluid Barrel: ..."), NTM's ducts or vanilla's Water Bottle only hold it
            final String fluidName = plainName(codechicken.nei.NotEnoughItems.platform().fluidName(fluid));
            Item best = null;
            int bestLen = Integer.MAX_VALUE;
            for (Map.Entry<Item, ItemStack> e : found.entrySet()) {
                if (fluidName == null || !plainName(e.getValue().getHoverName()).equalsIgnoreCase(fluidName)) continue;
                final int len = e.getValue().getHoverName().getString().length();
                if (best == null || len < bestLen
                        || len == bestLen && score(e.getKey(), fluidItems, fluidsPerItem) > score(best, fluidItems, fluidsPerItem)) {
                    best = e.getKey();
                    bestLen = len;
                }
            }
            if (best != null) REPRESENTED.put(fluid, found.get(best));
        }
    }

    private static String plainName(net.minecraft.network.chat.Component name) {
        if (name == null) return null;
        final String text = net.minecraft.ChatFormatting.stripFormatting(name.getString());
        return text == null ? null : text.trim();
    }

    private static long score(Item item, java.util.Set<Item> fluidItems, Map<Item, Integer> fluidsPerItem) {
        return (fluidItems.contains(item) ? 1_000_000L : 0L) + fluidsPerItem.getOrDefault(item, 0);
    }

    /** Records a display item; called while the client registers them. */
    public static void add(Item item, Fluid fluid, String id) {
        FLUIDS.put(item, fluid);
        ITEMS.put(fluid, item);
        IDS.put(item, id);
        FLUID_ITEM_IDS.add(id);
    }

    /** Every display item made so far. */
    public static java.util.Collection<Item> items() {
        return java.util.List.copyOf(FLUIDS.keySet());
    }

    /**
     * The id of an item as text, e.g. {@code minecraft:stone}. A fluid display item answers with the id it was made with
     * even if the item registry has dropped it (a registry sync with a server that does not know it), where the registry
     * itself would say {@code minecraft:air}.
     */
    public static String idOf(Item item) {
        final String own = IDS.get(item);
        if (own != null) return own;
        String cached = ITEM_ID_CACHE.get(item);
        if (cached == null) {
            cached = BuiltInRegistries.ITEM.getKey(item).toString();
            ITEM_ID_CACHE.put(item, cached);
        }
        return cached;
    }

    /** The display item id of a fluid (source fluid for flowing variants), or null if it has no display item. */
    public static String idOf(Fluid fluid) {
        if (fluid == null) return null;
        Item item = ITEMS.get(fluid);
        if (item == null && fluid instanceof net.minecraft.world.level.material.FlowingFluid flowing) {
            item = ITEMS.get(flowing.getSource());
        }
        return item == null ? null : IDS.get(item);
    }

    /** How many display items the item registry still holds (a diagnostic: it should be all of them). */
    public static int stillRegistered() {
        int n = 0;
        for (Item item : FLUIDS.keySet()) {
            if (BuiltInRegistries.ITEM.getKey(item).toString().equals(IDS.get(item))) n++;
        }
        return n;
    }

    public static boolean isFluidItem(Item item) {
        return FLUIDS.containsKey(item);
    }

    /** A fluid: one of NEI's display items, or an item whose tooltip names an amount of fluid. */
    public static boolean isFluid(ItemStack stack) {
        return is(stack) || (!stack.isEmpty() && stack.hasTag() && isFluidId(idOf(stack)));
    }

    public static boolean is(ItemStack stack) {
        return FLUIDS.containsKey(stack.getItem());
    }

    public static Fluid fluidOf(ItemStack stack) {
        return FLUIDS.get(stack.getItem());
    }

    /** The display stack of a fluid, or empty if it has none (flowing or unregistered). */
    public static ItemStack stackOf(Fluid fluid) {
        Item item = ITEMS.get(fluid);
        // a recipe may name the flowing variant; the display item belongs to the source
        if (item == null && fluid instanceof net.minecraft.world.level.material.FlowingFluid flowing) {
            item = ITEMS.get(flowing.getSource());
        }
        return item == null ? ItemStack.EMPTY : named(new ItemStack(item));
    }

    /** Gives a fluid display stack the fluid's name (not italic, as a custom name would be); other stacks come back as they are. */
    public static ItemStack named(ItemStack stack) {
        final Fluid fluid = fluidOf(stack);
        if (fluid != null) {
            // the fluid's block carries its name ("Water", "Lava", a mod's own); a fluid without a block (GregTech's) takes the
            // name its fluid type gives it, as JEI shows it, and the id only where that name has no translation
            final var block = fluid.defaultFluidState().createLegacyBlock().getBlock();
            final net.minecraft.network.chat.Component name = block == net.minecraft.world.level.block.Blocks.AIR
                    ? typeName(fluid)
                    : block.getName();
            stack.setHoverName(name.copy().withStyle(s -> s.withItalic(false)));
        }
        return stack;
    }

    /** The loader's name of a fluid, with its id as the fallback for a missing translation. */
    private static net.minecraft.network.chat.Component typeName(Fluid fluid) {
        final String path = BuiltInRegistries.FLUID.getKey(fluid).getPath();
        net.minecraft.network.chat.Component own = null;
        try {
            own = codechicken.nei.NotEnoughItems.platform().fluidName(fluid);
        } catch (RuntimeException | LinkageError e) {
            // a broken fluid type: the id
        }
        if (own != null && own.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t) {
            return net.minecraft.network.chat.Component.translatableWithFallback(t.getKey(), path, t.getArgs());
        }
        return own != null ? own : net.minecraft.network.chat.Component.literal(path);
    }

    /** The mod that owns the stack: the fluid's mod for a display item, else the item's. */
    public static String ownerNamespace(ItemStack stack) {
        if (IngredientCarrier.is(stack)) return IngredientCarrier.namespaceOf(stack);
        final Fluid fluid = fluidOf(stack);
        return (fluid != null ? BuiltInRegistries.FLUID.getKey(fluid) : BuiltInRegistries.ITEM.getKey(stack.getItem()))
                .getNamespace();
    }

    /** The fluid's bucket item (26.4 hands out its registry key instead). */
    public static net.minecraft.world.item.Item bucketItem(net.minecraft.world.level.material.Fluid fluid) {
        return fluid.getBucket();
    }
}
