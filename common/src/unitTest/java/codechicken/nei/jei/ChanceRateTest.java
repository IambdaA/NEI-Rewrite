package codechicken.nei.jei;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import codechicken.nei.unittest.Check;

/** The chance a tooltip line says. */
public final class ChanceRateTest {

    private ChanceRateTest() {}

    public static void run(Check c) {
        c.eq("create 30%", 0.3f, rate("create.recipe.processing.chance", "30"));
        c.eq("create 100% is no chance", 1f, rate("create.recipe.processing.chance", "100"));
        c.isTrue("listed key without a number: chanced, unknown", Float.isNaN(rate("jei.farmersdelight.chance")));
        c.eq("not a chance key", 1f, rate("create.recipe.processing.speed", "30"));
        c.eq("miner weight is no drop chance", 1f, rate("occultism.jei.miner.chance", "5"));
        c.isTrue("unlisted chance key: below 100 is chanced, the unit unknown", Float.isNaN(rate("some.mod.chance_x", "40")));
        c.eq("unlisted chance key at 100", 1f, rate("some.mod.chance_x", "100"));
        c.eq("gregtech boosted line", 0.1f, rate("gtceu.gui.content.chance_boosted", "10%", "+5%"));
        c.eq("lines: the first chance line counts", 0.25f, ChanceDetect.rateIn(java.util.List.of(Component.literal("x"),
                Component.translatable("create.recipe.processing.chance", "25"))));
        c.eq("lines: none", 1f, ChanceDetect.rateIn(java.util.List.of(Component.literal("x"))));
    }

    private static float rate(String key, Object... args) {
        return ChanceDetect.chanceRate((TranslatableContents) Component.translatable(key, args).getContents());
    }
}
