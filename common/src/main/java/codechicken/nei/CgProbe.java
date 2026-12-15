package codechicken.nei;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import codechicken.nei.item.FluidDisplay;
import codechicken.nei.item.IngredientCarrier;
import codechicken.nei.item.IngredientIds;
import codechicken.nei.item.ItemEntry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;

/** One item list entry as a {@link CgGroups.Probe}. */
final class CgProbe implements CgGroups.Probe {

    private static final Map<String, TagKey<Block>> BLOCK_TAGS = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();
    // one map per kind of parse, keyed by the filter's own string: building a "c" + snbt key per item per filter
    // cost seconds on a list of 94,000 items against a few hundred stack filters
    private static final Map<String, Object> PARSED_COMPOUND = new ConcurrentHashMap<>();
    private static final Map<String, Object> PARSED_VALUE = new ConcurrentHashMap<>();
    private static final Map<String, Object> STACKS = new ConcurrentHashMap<>();

    private static final ThreadLocal<CgProbe> LAST = new ThreadLocal<>();

    private final ItemEntry entry;
    private final String kind;
    private final String id;
    private final net.minecraft.world.level.material.Fluid fluid;

    private CgProbe(ItemEntry entry) {
        this.entry = entry;
        final String ingredient = IngredientCarrier.ingredientIdOf(entry.stack);
        final String[] parts = IngredientIds.split(ingredient);
        if (parts != null) {
            this.kind = parts[0];
            this.id = parts[1];
            this.fluid = null;
        } else if (FluidDisplay.is(entry.stack)) {
            this.kind = "fluid";
            this.fluid = FluidDisplay.fluidOf(entry.stack);
            this.id = BuiltInRegistries.FLUID.getKey(this.fluid).toString();
        } else {
            this.kind = CgGroups.ITEM;
            this.id = FluidDisplay.plainId(entry.registryId);
            this.fluid = null;
        }
    }

    /** The probe of an entry; a group list asks many filters about one entry in a row, so the last one is kept. */
    static CgProbe of(ItemEntry entry) {
        final CgProbe last = LAST.get();
        if (last != null && last.entry == entry) return last;
        final CgProbe p = new CgProbe(entry);
        LAST.set(p);
        return p;
    }

    /** The key of the id lookup map for this entry ({@link CgGroups#key}). */
    static String keyOf(ItemEntry entry) {
        final CgProbe p = of(entry);
        return CgGroups.key(p.kind, p.id);
    }

    @Override
    public String kind() {
        return kind;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean tag(String tag) {
        if (fluid != null) {
            return fluidTags().contains(tag);
        }
        return entry.tags().contains(tag);
    }

    private java.util.List<String> fluidTags() {
        return fluid.builtInRegistryHolder().tags().map(t -> t.location().toString()).toList();
    }

    @Override
    public boolean blockTag(String tag) {
        if (!(entry.stack.getItem() instanceof BlockItem item)) return false;
        final TagKey<Block> key = BLOCK_TAGS.computeIfAbsent(tag, t -> {
            final ResourceLocation id = ResourceLocation.tryParse(t);
            return id == null ? null : TagKey.create(Registries.BLOCK, id);
        });
        return key != null && item.getBlock().defaultBlockState().is(key);
    }

    private static Object parsed(String snbt, boolean compound) {
        final Object o = (compound ? PARSED_COMPOUND : PARSED_VALUE).computeIfAbsent(snbt, k -> {
            try {
                return compound ? TagParser.parseTag(snbt) : new TagParser(new com.mojang.brigadier.StringReader(snbt)).readValue();
            } catch (Exception e) {
                return NONE;
            }
        });
        return o == NONE ? null : o;
    }

    @Override
    public boolean exactStack(String snbt) {
        final CompoundTag want = (CompoundTag) parsed(snbt, true);
        if (want == null) return false;
        final Object cached = STACKS.computeIfAbsent(snbt, k -> ItemStack.of(want));
        return ItemStack.isSameItemSameTags(entry.stack, (ItemStack) cached);
    }

    @Override
    public boolean nbtSubset(String snbt) {
        final Tag want = (Tag) parsed(snbt, true);
        final CompoundTag have = entry.stack.getTag();
        return want != null && have != null && NbtUtils.compareNbt(want, have, true);
    }

    @Override
    public boolean nbtPath(String path, String snbt) {
        final Tag want = (Tag) parsed(snbt, false);
        Tag have = entry.stack.getTag();
        if (want == null || have == null) return false;
        for (String part : path.split("\\.")) {
            if (!(have instanceof CompoundTag c) || (have = c.get(part)) == null) return false;
        }
        return NbtUtils.compareNbt(want, have, true);
    }
}
