package codechicken.nei.jei;

import java.lang.reflect.Method;

import codechicken.nei.NotEnoughItems;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

/**
 * Fills the lazy caches of mods that only one thread may write, on the game thread, before NEI reads JEI's recipes on
 * several threads. After that the read threads (and the game and server threads) only read those caches.
 *
 * GregTech CEu: {@code ChemicalHelper.getMaterialEntry(ItemLike)} caches every item it is asked about in
 * {@code ItemMaterialData.ITEM_MATERIAL_ENTRY_COLLECTED}, a plain fastutil {@code Object2ObjectOpenHashMap}
 * (javap of gtceu-1.20.1-7.2.0), and GregTech's tooltip handler asks it for every item whose tooltip is shown. When NEI's 8
 * read threads read item tooltips at once in All the Mods 9 (2026-12-08), the map broke: every later new item threw
 * {@code ArrayIndexOutOfBoundsException} from {@code rehash}, about 4,000 times in 20 seconds, each logged with 80 lines,
 * and then the game thread hung for good probing the full map. {@code getMaterial(Fluid)} fills its fluid map the
 * first time it is called, so it is called once here too. Asking about each item once fills the item map completely: its
 * key is the item, so no new key can come later.
 */
final class ModCaches {

    private static volatile boolean warned;

    private ModCaches() {}

    /** Fills the caches on the game thread and waits for it (at most a minute). Called by the recipe read's thread. */
    static void fill() {
        final Method entry = gregTech("getMaterialEntry", net.minecraft.world.level.ItemLike.class);
        final Method fluid = entry == null ? null : gregTech("getMaterial", net.minecraft.world.level.material.Fluid.class);
        final Runnable fill = () -> {
            // Initialize lazy client tooltip caches (e.g. KubeJS staticItemTooltips) once on the game thread before
            // parallel recipe/tooltip readers run, so concurrent tooltip reads cannot initialize them multiple times.
            try {
                codechicken.nei.client.Tooltips.plainLines(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE));
            } catch (RuntimeException | LinkageError ignored) {}
            if (entry != null) fillGregTech(entry, fluid);
        };
        final Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) {
            fill.run();
            return;
        }
        try {
            mc.submit(fill).get(60, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            warnOnce(e);
        }
    }

    private static void fillGregTech(Method entry, Method fluid) {
        final long start = System.nanoTime();
        int items = 0;
        try {
            for (Item item : BuiltInRegistries.ITEM) {
                entry.invoke(null, item);
                items++;
            }
            if (fluid != null) fluid.invoke(null, net.minecraft.world.level.material.Fluids.WATER);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            warnOnce(e);
        }
        NotEnoughItems.LOGGER.info("NEI filled GregTech's material lookup for {} items on the game thread in {} ms, before reading recipes on several threads",
                items, (System.nanoTime() - start) / 1_000_000);
    }

    private static Method gregTech(String name, Class<?> arg) {
        try {
            return Class.forName("com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper").getMethod(name, arg);
        } catch (ClassNotFoundException e) {
            return null; // no GregTech
        } catch (ReflectiveOperationException | LinkageError e) {
            warnOnce(e);
            return null;
        }
    }

    private static void warnOnce(Throwable e) {
        if (warned) return;
        warned = true;
        NotEnoughItems.LOGGER.warn("NEI could not fill GregTech's material lookup before reading recipes: {}", e.toString());
    }
}
