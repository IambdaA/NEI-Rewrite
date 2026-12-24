package codechicken.nei.item;

import codechicken.nei.NotEnoughItems;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * One searchable entry of the item list.
 *
 * Cheap fields (name, mod, id) are computed once at load time so that searching can run on worker threads without
 * touching game state. Tooltip lines and tags are computed lazily.
 */
public final class ItemEntry {

    public final ItemStack stack;
    /** Lower-case display name. */
    public final String name;
    /** Namespace of the item, e.g. {@code minecraft}. */
    public final String modId;
    /** Lower-case mod display name, e.g. {@code minecraft}. */
    public final String modName;
    /** Mod display name as the mod spells it, e.g. {@code Minecraft}. */
    public final String modDisplay;
    /** Full registry id, e.g. {@code minecraft:iron_ingot}. */
    public final String registryId;

    /** Position in the registry (NEI's "Item ID" sort). */
    public final int numericId;
    /** Position in the natural listing, before sorting (NEI's "Default" sort); set once while the list loads. */
    public int order;
    /** A bee's or chemical's own JEI uid ({@code beeingredient:productivebees:diamond}), searched by &; null for an item. */
    public final String ingredientUid;
    /** Extra lower-case names from {@code API.setAliases}; searching by name also matches these. */
    public final List<String> aliases;

    /** API.hides' answer for its runtime-hidden items: version << 1 | hidden (one field, so threads read it whole). */
    public volatile int runtimeHidden = -1;

    private volatile String tooltip;
    private volatile String formula;
    private volatile List<String> tags;

    private static final java.util.Map<String, String[]> MOD_NAMES = new java.util.concurrent.ConcurrentHashMap<>();

    private static String[] modNamesOf(String modId) {
        String[] pair = MOD_NAMES.get(modId);
        if (pair == null) {
            final String display = NotEnoughItems.platform().modName(modId);
            pair = new String[] { display, display.toLowerCase(Locale.ROOT) };
            MOD_NAMES.put(modId, pair);
        }
        return pair;
    }

    public ItemEntry(ItemStack stack) {
        this.stack = stack;
        this.aliases = codechicken.nei.api.API.aliasesOf(stack);
        final int registered = BuiltInRegistries.ITEM.getId(stack.getItem());
        this.numericId = registered >= 0 ? registered : Integer.MAX_VALUE / 2 + Math.floorMod(FluidDisplay.idOf(stack.getItem()).hashCode(), 100000);
        this.name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);

        this.registryId = FluidDisplay.idOf(stack);
        this.ingredientUid = IngredientCarrier.uidOf(stack);
        if (this.ingredientUid != null || FluidDisplay.is(stack)) {
            this.modId = FluidDisplay.ownerNamespace(stack); // a fluid display item or carrier belongs to its own mod
        } else {
            final int colon = this.registryId.indexOf(':');
            this.modId = colon > 0 ? this.registryId.substring(0, colon) : FluidDisplay.ownerNamespace(stack);
        }
        final String[] names = modNamesOf(this.modId);
        this.modDisplay = names[0];
        this.modName = names[1];
    }

    /** Set when a search asked for tooltip text that wasn't ready yet; {@link codechicken.nei.ItemList} then hurries. */
    public static volatile boolean tooltipMissed;

    /**
     * The tooltip lines after the name, joined by newlines, lower-case, for searching. The search thread only reads text
     * that {@link #prepareTooltip} made on the client thread: other mods' tooltip code expects the client thread. Text
     * that isn't ready reads as empty on other threads.
     */
    public String tooltip() {
        final String t = this.tooltip;
        if (t != null) return t;
        if (!Minecraft.getInstance().isSameThread()) {
            tooltipMissed = true;
            return "";
        }
        return prepareTooltip();
    }

    /** A whole tooltip line that is a chemical formula: element symbols with counts, groups in brackets ({@code Fe2O3}, {@code (CH3)2CO}). */
    private static final java.util.regex.Pattern FORMULA = java.util.regex.Pattern
            .compile("(?:[A-Z][a-z]?[\\d\u2080-\\u2089]*|[()\\[\\]][\\d\u2080-\\u2089]*|[\u00b7\\u2070-\\u2079\\u207a\\u207b]+)+");

    /** The formula lines of the tooltip (lower-case), the search text of {@code =}; empty until the tooltip is ready on another thread. */
    public Formulas formula() {
        String f = this.formula;
        if (f == null) {
            if (!Minecraft.getInstance().isSameThread()) {
                tooltipMissed = true;
                return Formulas.NONE;
            }
            prepareTooltip();
            f = this.formula;
        }
        return f == null || f.isEmpty() ? Formulas.NONE : new Formulas(f);
    }

    /** Wraps the formula text so a search can ask for its lines. */
    public record Formulas(String text) {

        static final Formulas NONE = new Formulas("");

        public java.util.stream.Stream<String> lines() {
            return text.isEmpty() ? java.util.stream.Stream.empty() : text.lines();
        }
    }

    /** True if any formula line matches, without allocating a wrapper or stream. */
    public boolean formulaMatches(java.util.function.Predicate<String> matcher) {
        String f = this.formula;
        if (f == null) {
            if (!Minecraft.getInstance().isSameThread()) {
                tooltipMissed = true;
                return false;
            }
            prepareTooltip();
            f = this.formula;
        }
        if (f == null || f.isEmpty()) return false;
        int start = 0;
        final int len = f.length();
        while (start < len) {
            int nl = f.indexOf('\n', start);
            if (nl < 0) nl = len;
            final int end = nl > start && f.charAt(nl - 1) == '\r' ? nl - 1 : nl;
            if (matcher.test(f.substring(start, end))) return true;
            start = nl + 1;
        }
        return false;
    }

    /** A JEI chemical (measured in millibuckets, carried by a glass bottle), not a bee. */
    public boolean isChemical() {
        return this.ingredientUid != null && IngredientCarrier.isMeasured(this.stack);
    }

    public boolean tooltipReady() {
        return this.tooltip != null;
    }

    /**
     * Makes the search text on the client thread, with GTNH NEI's rules: no advanced lines, formatting left out, and the
     * first line (the name) skipped, so {@code #iron} finds what says iron in its tooltip, not what is named iron.
     */
    public String prepareTooltip() {
        String t = this.tooltip;
        if (t != null) return t;
        final StringBuilder sb = new StringBuilder();
        final StringBuilder formulas = new StringBuilder();
        try {
            final var lines = codechicken.nei.client.Tooltips.plainLines(this.stack);
            for (int i = 1; i < lines.size(); i++) {
                final String line = lines.get(i).getString();
                sb.append(line).append('\n');
                final String bare = net.minecraft.ChatFormatting.stripFormatting(line);
                if (bare != null && FORMULA.matcher(bare.trim()).matches()) formulas.append(bare.trim().toLowerCase(Locale.ROOT)).append('\n');
            }
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            // a broken third-party tooltip must never break searching: no search text for this item, once
            sb.setLength(0);
            formulas.setLength(0);
            failed(e);
        }
        this.formula = formulas.toString();
        this.tooltip = t = net.minecraft.ChatFormatting.stripFormatting(sb.toString()).toLowerCase(Locale.ROOT);
        return t;
    }

    private static final java.util.concurrent.atomic.AtomicInteger FAILED = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile boolean failWarned;

    /** One warning per game for the first item whose tooltip failed; the others at debug level. */
    private void failed(Throwable e) {
        FAILED.incrementAndGet();
        if (!failWarned) {
            failWarned = true;
            codechicken.nei.NotEnoughItems.LOGGER.warn("NEI could not read the tooltip of {} for searching ({}); items whose tooltip fails get no tooltip search text. "
                    + "Later ones are logged at debug level", this.registryId, e.toString());
        } else {
            codechicken.nei.NotEnoughItems.LOGGER.debug("NEI could not read the tooltip of {} for searching: {}", this.registryId, e.toString());
        }
    }

    /** How many items' tooltips failed while making search text, this game. */
    public static int failedTooltips() {
        return FAILED.get();
    }

    /** Item tag ids, e.g. {@code c:ingots/iron}. Computed on first use. */
    public List<String> tags() {
        List<String> t = this.tags;
        if (t == null && this.ingredientUid != null) this.tags = t = IngredientCarrier.tagsOf(this.stack); // JEI's tags, not the bottle's
        if (t == null) {
            this.tags = t = this.stack.getItemHolder().tags().map(tag -> tag.location().toString()).toList();
        }
        return t;
    }
}
