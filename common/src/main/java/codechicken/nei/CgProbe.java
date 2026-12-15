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

/** One item list entry as a {@link CgGroups.Probe}. */
final class CgProbe implements CgGroups.Probe {

    private static final Map<String, TagKey<Block>> BLOCK_TAGS = new ConcurrentHashMap<>();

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

    // 1.21 and newer keep this data in components, which Collapsible Groups' files describe differently

    @Override
    public boolean exactStack(String snbt) {
        return false;
    }

    @Override
    public boolean nbtSubset(String snbt) {
        return false;
    }

    @Override
    public boolean nbtPath(String path, String snbt) {
        return false;
    }
}
