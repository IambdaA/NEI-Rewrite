package codechicken.nei.unittest;

import java.util.List;

import codechicken.nei.recipe.RecipeQuery;
import codechicken.nei.recipe.RecipeQuery.Clause;
import codechicken.nei.recipe.RecipeQuery.Where;

/** The recipe search grammar of GTNH's {@code SearchTokenParser.getRecipeFilter}, per search mode (0 Plain, 1 Extended, 2 Regex, 3 Extended+). */
final class RecipeQueryTest {

    private RecipeQueryTest() {}

    private static List<List<Clause>> p(String q, int mode) {
        return RecipeQuery.parse(q, mode, 0);
    }

    private static Clause cl(Where w, boolean all, String t) {
        return new Clause(w, all, t);
    }

    static void run(Check c) {
        c.eq("plain text looks everywhere", List.of(List.of(cl(Where.ANY, false, "iron"))), p("iron", 2));
        c.eq("markers start clauses", List.of(List.of(cl(Where.INPUT, false, "iron"), cl(Where.OUTPUT, false, "gear"))),
                p("<iron >gear", 2));
        c.eq("text before the first marker is a clause of its own",
                List.of(List.of(cl(Where.ANY, false, "a"), cl(Where.OTHER, false, "b"))), p("a ^b", 0));
        c.eq("empty search has no group", List.of(), p("  ", 2));

        // | cuts before the markers, in the classic modes
        c.eq("or between whole searches", List.of(List.of(cl(Where.INPUT, false, "iron")), List.of(cl(Where.OUTPUT, false, "gear"))),
                p("<iron | >gear", 1));
        c.eq("or inside quotes is text", List.of(List.of(cl(Where.ANY, false, "\"a|b\""))), p("\"a|b\"", 2));
        c.eq("Extended+ keeps | for the expression", List.of(List.of(cl(Where.INPUT, false, "a | b"))), p("<a | b", 3));

        // ! excludes recipes: every item must not match
        c.eq("bang is its own all-clause",
                List.of(List.of(cl(Where.INPUT, true, "-gear"), cl(Where.INPUT, false, "iron"))), p("<iron !gear", 2));
        c.eq("bang with a prefix", List.of(List.of(cl(Where.ANY, true, "-@mekanism"))), p("!@mekanism", 1));
        c.eq("bang with a quoted phrase", List.of(List.of(cl(Where.ANY, true, "-\"iron ingot\""), cl(Where.ANY, false, "x"))),
                p("x !\"iron ingot\"", 2));
        c.eq("a bang inside a word stays text", List.of(List.of(cl(Where.ANY, false, "a!b"))), p("a!b", 2));
        c.eq("minus stays a plain item exclusion", List.of(List.of(cl(Where.ANY, false, "-gear"))), p("-gear", 2));
        c.eq("Space mode keeps the bang in the text", List.of(List.of(cl(Where.ANY, false, "!gear"))),
                RecipeQuery.parse("!gear", 2, 1));

        // & after a marker: all must match only in Extended+; elsewhere it is the id prefix
        c.eq("all marker in Extended+", List.of(List.of(cl(Where.INPUT, true, "iron"))), p("<&iron", 3));
        c.eq("id prefix after a marker in Regex mode", List.of(List.of(cl(Where.INPUT, false, "&minecraft:stone"))),
                p("<&minecraft:stone", 2));

        // ^ is the regex anchor in Regex mode
        c.eq("caret anchor in Regex mode", List.of(List.of(cl(Where.ANY, false, "^iron"))), p("^iron", 2));
        c.eq("caret marker in Extended", List.of(List.of(cl(Where.OTHER, false, "iron"))), p("^iron", 1));

        // regex slashes
        c.eq("a marker between slashes is text in Extended+", List.of(List.of(cl(Where.ANY, false, "/a<b/"))), p("/a<b/", 3));
        c.eq("a marker in r/../ is text in Extended", List.of(List.of(cl(Where.ANY, false, "r/a>b/"))), p("r/a>b/", 1));
        c.eq("escaped marker is text", List.of(List.of(cl(Where.ANY, false, "a\\<b"))), p("a\\<b", 2));

        c.isTrue("any: one hit passes", RecipeQuery.test(false, List.of(List.of(1), List.of(2)), x -> x == 2));
        c.isFalse("all: one miss fails", RecipeQuery.test(true, List.of(List.of(1), List.of(2)), x -> x == 2));
        c.isTrue("all with no items passes", RecipeQuery.test(true, List.<List<Integer>>of(), x -> false));
    }
}
