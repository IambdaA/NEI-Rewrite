package codechicken.nei.unittest;

import codechicken.nei.item.IngredientIds;

/** {@link IngredientIds}: the ids of JEI ingredients that are neither items nor fluids (Mekanism's chemicals), as text. */
final class IngredientIdsTest {

    private IngredientIdsTest() {}

    static void run(Check c) {
        final String id = IngredientIds.makeId("mekanism:chemical", "mekanism:hydrogen");
        c.eq("id: type and uid", "ingredient:mekanism:chemical|mekanism:hydrogen", id);
        c.eq("id: split", java.util.List.of("mekanism:chemical", "mekanism:hydrogen"), java.util.List.of(IngredientIds.split(id)));
        c.isTrue("id: no bar in a type uid", IngredientIds.makeId("a|b", "x") == null);
        c.isTrue("id: no comma in a uid", IngredientIds.makeId("t", "a,b") == null);
        c.isTrue("id: no tab in a uid", IngredientIds.makeId("t", "a\tb") == null);
        c.isTrue("id: empty uid refused", IngredientIds.makeId("t", "") == null);
        c.isTrue("id: a uid with a bar splits at the first one",
                "x|y".equals(IngredientIds.split(IngredientIds.makeId("t", "x|y"))[1]));
        c.isTrue("id: a plain item id is none", IngredientIds.split("minecraft:stone") == null);
        c.isTrue("id: nothing after the bar is none", IngredientIds.split("ingredient:t|") == null);

        final String carrier = IngredientIds.carrierId(id);
        c.isTrue("carrier id: a bottle with the mark", carrier.startsWith("minecraft:glass_bottle~"));
        c.isTrue("carrier id: no tab, comma or bar for the bookmark file",
                carrier.indexOf('\t') < 0 && carrier.indexOf(',') < 0 && carrier.indexOf('|') < 0);
        c.isTrue("carrier id: recognised", IngredientIds.isCarrierId(carrier));
        c.eq("carrier id: round trip", id, IngredientIds.ingredientIdOf(carrier));
        c.isTrue("carrier id: a plain bottle is none", !IngredientIds.isCarrierId("minecraft:glass_bottle"));
        c.isTrue("carrier id: a subtyped bottle that is no ingredient is none",
                !IngredientIds.isCarrierId("minecraft:glass_bottle~" + java.util.Base64.getUrlEncoder().withoutPadding()
                        .encodeToString("ingreds".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        c.isTrue("carrier id: another item's subtype is none", !IngredientIds.isCarrierId("hbm:fluid_icon~aW5ncmVk"));
        c.isTrue("carrier id: broken base64 is none", !IngredientIds.isCarrierId("minecraft:glass_bottle~aW5ncmVk!!"));

        c.eq("namespace: from the uid", "mekanism", IngredientIds.namespaceOf(id));
        c.eq("namespace: from the type when the uid has none", "gtceu",
                IngredientIds.namespaceOf(IngredientIds.makeId("gtceu:thing", "plain")));
        c.eq("amount: JEI's own", 250L, IngredientIds.amount(250, 7));
        c.eq("amount: the ingredient's own when JEI says 1", 500L, IngredientIds.amount(1, 500L));
        c.eq("amount: a bucket when nothing says", 1000L, IngredientIds.amount(1, null));
        c.isTrue("Productive Bees' type is the bee type", IngredientIds.isBeeType("cy.jdkdigital.productivebees.compat.jei.ingredients.BeeIngredient"));
        c.isTrue("chemicals are not bees", !IngredientIds.isBeeType("mekanism:chemical"));
        c.isTrue("bees are counted one by one", IngredientIds.isCountedType("cy.jdkdigital.productivebees.compat.jei.ingredients.BeeIngredient"));
        c.isTrue("chemicals are measured in mB", !IngredientIds.isCountedType("mekanism:chemical"));
        c.isTrue("Mekanism 10.4's gases are measured in mB", !IngredientIds.isCountedType("mekanism.api.chemical.gas.GasStack"));
        c.isTrue("Extreme Reactors' coolants are measured in mB", !IngredientIds.isCountedType("it.zerono.mods.extremereactors.api.coolant.Coolant"));
        IngredientIds.setModCheck(ns -> ns.equals("mekanism"));
        c.eq("a slurry's mod is the uid's second part when the first is no mod", "mekanism",
                IngredientIds.namespaceOf(IngredientIds.makeId("mekanism.api.chemical.slurry.SlurryStack", "slurry:mekanism:dirty_iron")));
        c.eq("a uid whose first part is a mod keeps it", "mekanism",
                IngredientIds.namespaceOf(IngredientIds.makeId("x", "mekanism:thing:other")));
        IngredientIds.setModCheck(null);
        c.eq("without the mod check the first part stays", "slurry",
                IngredientIds.namespaceOf(IngredientIds.makeId("mekanism.api.chemical.slurry.SlurryStack", "slurry:mekanism:dirty_iron")));
        c.isTrue("a Tinkers' modifier is counted", IngredientIds.isCountedType("slimeknights.tconstruct.library.modifiers.ModifierEntry"));
        c.isTrue("a block state is counted", IngredientIds.isCountedType("net.minecraft.world.level.block.state.BlockState"));
        c.eq("a bee's count: JEI's 1", 1L, IngredientIds.count(1));
        c.eq("a bee's count: at least 1", 1L, IngredientIds.count(0));
        c.eq("a bee's count: JEI's 3", 3L, IngredientIds.count(3));
        final String bee = IngredientIds.carrierId(IngredientIds.makeId("cy.jdkdigital.productivebees.compat.jei.ingredients.BeeIngredient", "productivebees:diamond"));
        final String gas = IngredientIds.carrierId(IngredientIds.makeId("mekanism:chemical", "mekanism:hydrogen"));
        c.isTrue("a bee carrier is a carrier", IngredientIds.isCarrierId(bee));
        c.isTrue("a bee carrier is not measured (not a fluid)", !IngredientIds.isMeasuredCarrierId(bee));
        c.isTrue("a chemical carrier is measured", IngredientIds.isMeasuredCarrierId(gas));
        c.isTrue("another id is not measured", !IngredientIds.isMeasuredCarrierId("minecraft:stone"));
        c.eq("a bee's mod is its bee type's", "productivebees", IngredientIds.namespaceOf(IngredientIds.makeId(
                "cy.jdkdigital.productivebees.compat.jei.ingredients.BeeIngredient", "beeingredient:productivebees:diamond")));
    }
}
