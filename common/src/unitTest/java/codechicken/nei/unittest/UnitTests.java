package codechicken.nei.unittest;

import java.util.List;

/**
 * Runs every unit test class and prints {@code UNIT passes=<n> fails=<n>} at the end. Exits with status 1 when a check
 * failed, so {@code ./gradlew :neoforge:unitTest} fails with it. Run with {@code ./gradlew --offline :neoforge:unitTest}.
 */
public final class UnitTests {

    /** One test class: a name for the report and the code that runs its checks. */
    interface Suite {

        void run(Check check);
    }

    private UnitTests() {}

    public static void main(String[] args) {
        final List<Suite> suites = List.of(
                ChainMathTest::run,
                ChainPropertyTest::run,
                SearchParserTest::run,
                BookmarkPayloadTest::run,
                ReadableNumberTest::run,
                QuantityMathTest::run,
                PullMathTest::run,
                TreeMathTest::run,
                TextHistoryTest::run,
                SortOrderTest::run,
                ZoomMathTest::run,
                PresetFileTest::run,
                IconMatteTest::run,
                IngredientIdsTest::run,
                CraftServerTest::run,
                CraftRampTest::run,
                SafeFileTest::run,
                VariantIndexTest::run,
                InternerTest::run,
                PartsInOrderTest::run,
                I18nTest::run,
                CgGroupsTest::run,
                BookmarkInvalidSlotsTest::run,
                SettingsCodeTest::run,
                RecipeQueryTest::run,
                ApiTest::run,
                ModCallsTest::run,
                codechicken.nei.search.PinyinTest::run,
                codechicken.nei.client.PolymorphBridgeTest::run,
                FactsTest::run,
                codechicken.nei.jei.ChanceRateTest::run,
                MachinePlanTest::run);
        final List<String> names = List.of(
                "ChainMathTest",
                "ChainPropertyTest",
                "SearchParserTest",
                "BookmarkPayloadTest",
                "ReadableNumberTest",
                "QuantityMathTest",
                "PullMathTest",
                "TreeMathTest",
                "TextHistoryTest",
                "SortOrderTest",
                "ZoomMathTest",
                "PresetFileTest",
                "IconMatteTest",
                "IngredientIdsTest",
                "CraftServerTest",
                "CraftRampTest",
                "SafeFileTest",
                "VariantIndexTest",
                "InternerTest",
                "PartsInOrderTest",
                "I18nTest",
                "CgGroupsTest",
                "BookmarkInvalidSlotsTest",
                "SettingsCodeTest",
                "RecipeQueryTest",
                "ApiTest",
                "ModCallsTest",
                "PinyinTest",
                "PolymorphBridgeTest",
                "FactsTest",
                "ChanceRateTest",
                "MachinePlanTest");

        int passes = 0;
        int fails = 0;
        for (int i = 0; i < suites.size(); i++) {
            final Check check = new Check(names.get(i));
            try {
                suites.get(i).run(check);
            } catch (Throwable t) {
                check.failWith("no exception", t.toString());
            }
            passes += check.passes();
            fails += check.fails();
        }

        System.out.println("UNIT passes=" + passes + " fails=" + fails);
        if (fails > 0) System.exit(1);
    }
}
