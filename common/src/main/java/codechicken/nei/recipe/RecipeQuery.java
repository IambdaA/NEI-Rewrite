package codechicken.nei.recipe;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * NEI's recipe search grammar. A marker starts a clause: {@code <} looks at the ingredients, {@code >} at the results,
 * {@code ^} at the other things (the stations); text before the first marker looks everywhere. Clauses are ANDed; a
 * clause's text is the normal item search.
 *
 * <p>As in GTNH's {@code SearchTokenParser.getRecipeFilter}, by search mode:
 * <ul>
 * <li>Extended+ (3): a {@code &} right after a marker means every item must match instead of any one;</li>
 * <li>the other modes: {@code a | b} is "a or b" for whole searches (it is cut before the markers, so
 * {@code <iron | >gear} is either); a word with {@code !} in front excludes the recipes that have such an item
 * ({@code -} only leaves such items out of the match); {@code &} after a marker is the id prefix, not "all";</li>
 * <li>Regex mode (2): {@code ^} is the regex anchor, not a marker.</li>
 * </ul>
 * Markers inside quotes, between slashes (regex) or after a backslash are plain text.
 *
 * Pure Java so it can be tested without Minecraft.
 */
public final class RecipeQuery {

    public enum Where {
        ANY, INPUT, OUTPUT, OTHER
    }

    /** @param all true when every item (not just one) must match */
    public record Clause(Where where, boolean all, String text) {}

    private RecipeQuery() {}

    /** One search typed with the Extended+ mode off or on, as the modes of the options number them (3 is Extended+). */
    public static List<List<Clause>> parse(String query, int patternMode, int spaceMode) {
        final List<List<Clause>> groups = new ArrayList<>();
        if (patternMode == 3) {
            groups.add(clauses(query, patternMode, spaceMode));
            return groups;
        }
        for (String part : splitOr(query)) {
            final List<Clause> g = clauses(part, patternMode, spaceMode);
            if (!g.isEmpty()) groups.add(g);
        }
        return groups;
    }

    /** NEI's {@code splitByDelimiters(input, "|")}: the parts between {@code |} outside quotes. */
    static List<String> splitOr(String query) {
        final List<String> parts = new ArrayList<>();
        final StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < query.length(); i++) {
            final char c = query.charAt(i);
            if (c == '\\' && i + 1 < query.length()) {
                cur.append(c).append(query.charAt(++i));
                continue;
            }
            if (c == '"') quoted = !quoted;
            if (c == '|' && !quoted) {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        parts.add(cur.toString());
        return parts;
    }

    private static List<Clause> clauses(String query, int patternMode, int spaceMode) {
        final List<Clause> out = new ArrayList<>();
        final boolean caret = patternMode != 2;
        final boolean allMarker = patternMode == 3;
        final boolean bang = patternMode != 3 && spaceMode != 1;
        Where where = Where.ANY;
        boolean all = false;
        final StringBuilder text = new StringBuilder();
        boolean quoted = false;
        boolean regex = false;

        for (int i = 0; i < query.length(); i++) {
            final char c = query.charAt(i);
            if (c == '\\' && i + 1 < query.length()) { // escaped: keep both characters for the item search
                text.append(c).append(query.charAt(++i));
                continue;
            }
            if (c == '"' && !regex) quoted = !quoted;
            else if (c == '/' && !quoted && opensRegex(query, i, regex, patternMode)) regex = !regex;
            else if (!quoted && !regex && (c == '<' || c == '>' || c == '^' && caret)) {
                add(out, where, all, text, bang);
                where = c == '<' ? Where.INPUT : c == '>' ? Where.OUTPUT : Where.OTHER;
                all = allMarker && i + 1 < query.length() && query.charAt(i + 1) == '&';
                if (all) i++;
                continue;
            }
            text.append(c);
        }
        add(out, where, all, text, bang);
        return out;
    }

    /** Which slashes are regex quotes: Extended+ any, Extended only in {@code r/.../}, Plain and Regex none. */
    private static boolean opensRegex(String q, int i, boolean open, int patternMode) {
        if (patternMode == 3) return true;
        if (patternMode == 1) return open || i > 0 && q.charAt(i - 1) == 'r';
        return false;
    }

    private static void add(List<Clause> out, Where where, boolean all, StringBuilder text, boolean bang) {
        String t = text.toString().trim();
        text.setLength(0);
        if (bang) {
            // each "!word" becomes its own clause: every item must not match the word (GTNH's RecipeFilter, any = false)
            final StringBuilder rest = new StringBuilder();
            final List<String> excluded = new ArrayList<>();
            boolean quoted = false;
            int i = 0;
            while (i < t.length()) {
                final char c = t.charAt(i);
                final boolean wordStart = i == 0 || t.charAt(i - 1) == ' ';
                if (c == '!' && wordStart && !quoted && i + 1 < t.length() && t.charAt(i + 1) != ' ') {
                    int j = i + 1;
                    boolean q = false;
                    while (j < t.length() && (q || t.charAt(j) != ' ')) {
                        if (t.charAt(j) == '\\' && j + 1 < t.length()) j++;
                        else if (t.charAt(j) == '"') q = !q;
                        j++;
                    }
                    excluded.add(t.substring(i + 1, Math.min(j, t.length())));
                    i = j;
                    continue;
                }
                if (c == '"') quoted = !quoted;
                rest.append(c);
                i++;
            }
            t = rest.toString().trim();
            for (String e : excluded) out.add(new Clause(where, true, "-" + e));
        }
        if (!t.isEmpty()) out.add(new Clause(where, all, t));
    }

    /**
     * @param stacks the items to look at, each with every stack it can show (a tag slot has several)
     * @return any mode: some item has a matching stack; all mode: every item has one (no items: passes)
     */
    public static <T> boolean test(boolean all, List<List<T>> stacks, Predicate<T> matches) {
        for (int i = 0, n = stacks.size(); i < n; i++) {
            final List<T> options = stacks.get(i);
            boolean hit = false;
            for (int j = 0, m = options.size(); j < m; j++) {
                if (matches.test(options.get(j))) {
                    hit = true;
                    break;
                }
            }
            if (hit != all) return hit; // any: first hit decides; all: first miss decides
        }
        return all;
    }
}
