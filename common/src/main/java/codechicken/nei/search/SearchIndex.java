package codechicken.nei.search;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import codechicken.nei.item.ItemEntry;

/**
 * Candidate index over a fixed {@link ItemEntry} list: narrows searches to a small sorted array of entry indices before
 * the exact {@link codechicken.nei.api.ItemFilter} verifies each candidate.
 *
 * <p>Every index only prunes entries that cannot match (superset guarantee), so filtering candidates in index order
 * always produces the exact same list in the exact same order as scanning the whole list.
 */
public final class SearchIndex {

    private static final int[] EMPTY = new int[0];

    /**
     * A conservative candidate expression extracted alongside an {@link codechicken.nei.api.ItemFilter}.
     * {@link All} means "cannot prune, scan everything"; {@link None} means "no item can match".
     */
    public sealed interface Expr permits All, None, Match, And, Or {}

    public static final class All implements Expr {
        public static final All INSTANCE = new All();

        private All() {}
    }

    public static final class None implements Expr {
        public static final None INSTANCE = new None();

        private None() {}
    }

    /**
     * One positive field test. {@code kind} is {@code '\0'} (name + aliases), {@code '@'} (mod), {@code '#'} (tooltip),
     * {@code '&'} (registry id + ingredient uid), or {@code '$'} (tags). {@code literals} are required substrings of
     * length at least 3 (guaranteed to appear in any matching string); {@code matcher} is the exact text predicate
     * (used directly for low-cardinality mod and tag tables).
     */
    public record Match(char kind, List<String> literals, Predicate<String> matcher) implements Expr {}

    public record And(List<Expr> children) implements Expr {}

    public record Or(List<Expr> children) implements Expr {}

    private final List<ItemEntry> source;
    private final int size;

    // Mod table (small: ~300 unique mods even in huge packs; built eagerly).
    private final String[] modIds;
    private final String[] modNames;
    private final int[][] modEntries;

    // Lazy indices (built once on first use for this source list; volatile so threads see finished tables).
    private volatile TagTable tagTable;
    private volatile Trigrams nameTrigrams;
    private volatile Trigrams idTrigrams;
    private volatile Trigrams tooltipTrigrams;
    private int tooltipReadyCursor;

    private record TagTable(String[] tags, int[][] entries) {}

    public SearchIndex(List<ItemEntry> source) {
        this.source = source;
        this.size = source.size();

        final Map<String, Integer> modToIdx = new HashMap<>();
        final List<String> ids = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<IntBuf> buckets = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            final ItemEntry e = source.get(i);
            final String key = e.modId + "\0" + e.modName;
            Integer idx = modToIdx.get(key);
            if (idx == null) {
                idx = ids.size();
                modToIdx.put(key, idx);
                ids.add(e.modId);
                names.add(e.modName);
                buckets.add(new IntBuf(8));
            }
            buckets.get(idx).add(i);
        }

        final int m = ids.size();
        this.modIds = ids.toArray(new String[m]);
        this.modNames = names.toArray(new String[m]);
        this.modEntries = new int[m][];
        for (int i = 0; i < m; i++) this.modEntries[i] = buckets.get(i).toArray();
    }

    public List<ItemEntry> source() {
        return source;
    }

    /** Pre-builds the name and tooltip trigram tables once tooltips are ready (safe to call on the search worker). */
    public void warmTooltips() {
        nameTrigrams();
        tooltipTrigramsIfReady();
    }

    /**
     * Returns a sorted array of candidate indices in {@code [0, source.size())} that contains every matching entry, or
     * {@code null} when the query cannot be pruned (caller should scan {@code source} directly).
     */
    public int[] candidates(Expr expr) {
        if (size == 0) return EMPTY;
        if (expr == null || expr instanceof All) return null;
        if (expr instanceof None) return EMPTY;
        return eval(expr);
    }

    private int[] eval(Expr expr) {
        if (expr instanceof All) return null;
        if (expr instanceof None) return EMPTY;
        if (expr instanceof Match m) return evalMatch(m);
        if (expr instanceof And and) return evalAnd(and.children());
        if (expr instanceof Or or) return evalOr(or.children());
        return null;
    }

    private int[] evalMatch(Match m) {
        switch (m.kind()) {
            case '@' -> {
                return evalMods(m.matcher());
            }
            case '$' -> {
                return evalTags(m.matcher());
            }
            case '\0' -> {
                if (m.literals().isEmpty()) return null;
                return queryLiterals(nameTrigrams(), m.literals());
            }
            case '&' -> {
                if (m.literals().isEmpty()) return null;
                return queryLiterals(idTrigrams(), m.literals());
            }
            case '#' -> {
                if (m.literals().isEmpty()) return null;
                final Trigrams tt = tooltipTrigramsIfReady();
                if (tt == null) return null;
                return queryLiterals(tt, m.literals());
            }
            default -> {
                return null;
            }
        }
    }

    private int[] evalMods(Predicate<String> matcher) {
        int hitCount = 0;
        int firstHit = -1;
        int totalLen = 0;
        boolean[] hits = null;

        for (int i = 0; i < modIds.length; i++) {
            final boolean ok;
            try {
                ok = matcher.test(modNames[i]) || matcher.test(modIds[i]);
            } catch (RuntimeException e) {
                continue;
            }
            if (!ok) continue;
            hitCount++;
            totalLen += modEntries[i].length;
            if (hitCount == 1) {
                firstHit = i;
            } else {
                if (hits == null) {
                    hits = new boolean[modIds.length];
                    hits[firstHit] = true;
                }
                hits[i] = true;
            }
        }

        if (hitCount == 0) return EMPTY;
        if (hitCount == 1) return modEntries[firstHit];
        if (totalLen > size / 2) return null; // matching most of the list: direct scan is cheaper than merging

        final BitSet bits = new BitSet(size);
        for (int i = 0; i < modIds.length; i++) {
            if (!hits[i]) continue;
            for (int doc : modEntries[i]) bits.set(doc);
        }
        return toIntArray(bits);
    }

    private int[] evalTags(Predicate<String> matcher) {
        final TagTable table = tagTable();
        int hitCount = 0;
        int firstHit = -1;
        boolean[] hits = null;

        for (int i = 0; i < table.tags().length; i++) {
            final boolean ok;
            try {
                ok = matcher.test(table.tags()[i]);
            } catch (RuntimeException e) {
                continue;
            }
            if (!ok) continue;
            hitCount++;
            if (hitCount == 1) {
                firstHit = i;
            } else {
                if (hits == null) {
                    hits = new boolean[table.tags().length];
                    hits[firstHit] = true;
                }
                hits[i] = true;
            }
        }

        if (hitCount == 0) return EMPTY;
        if (hitCount == 1) return table.entries()[firstHit];

        final BitSet bits = new BitSet(size);
        for (int i = 0; i < table.tags().length; i++) {
            if (!hits[i]) continue;
            for (int doc : table.entries()[i]) bits.set(doc);
        }
        return toIntArray(bits);
    }

    private int[] evalAnd(List<Expr> children) {
        int[] best = null;
        final List<int[]> others = new ArrayList<>(children.size());

        for (int i = 0; i < children.size(); i++) {
            final int[] c = eval(children.get(i));
            if (c == null) continue;
            if (c.length == 0) return EMPTY;
            if (best == null) {
                best = c;
            } else if (c.length < best.length) {
                others.add(best);
                best = c;
            } else {
                others.add(c);
            }
        }
        if (best == null) return null;
        if (others.isEmpty()) return best;

        int[] cur = best;
        for (int i = 0; i < others.size(); i++) {
            cur = intersect(cur, others.get(i));
            if (cur.length == 0) return EMPTY;
        }
        return cur;
    }

    private int[] evalOr(List<Expr> children) {
        final List<int[]> parts = new ArrayList<>(children.size());
        for (int i = 0; i < children.size(); i++) {
            final int[] c = eval(children.get(i));
            if (c == null) return null; // an unprunable branch means any item could match
            if (c.length > 0) parts.add(c);
        }
        if (parts.isEmpty()) return EMPTY;
        if (parts.size() == 1) return parts.get(0);

        final BitSet bits = new BitSet(size);
        for (int i = 0; i < parts.size(); i++) {
            for (int doc : parts.get(i)) bits.set(doc);
        }
        return toIntArray(bits);
    }

    private static int[] queryLiterals(Trigrams index, List<String> literals) {
        int[] best = null;
        for (int i = 0; i < literals.size(); i++) {
            final int[] c = index.query(literals.get(i));
            if (c == null) continue;
            if (c.length == 0) return EMPTY;
            best = best == null ? c : intersect(best, c);
            if (best.length == 0) return EMPTY;
        }
        return best;
    }

    // ---- lazy builders ----

    private TagTable tagTable() {
        TagTable t = this.tagTable;
        if (t != null) return t;
        synchronized (this) {
            t = this.tagTable;
            if (t != null) return t;
            final Map<String, IntBuf> map = new HashMap<>();
            for (int i = 0; i < size; i++) {
                final List<String> tags;
                try {
                    tags = source.get(i).tags();
                } catch (RuntimeException e) {
                    continue;
                }
                for (int j = 0, n = tags.size(); j < n; j++) {
                    final String tag = tags.get(j);
                    IntBuf buf = map.get(tag);
                    if (buf == null) {
                        buf = new IntBuf(4);
                        map.put(tag, buf);
                    }
                    buf.addUnique(i);
                }
            }
            final int count = map.size();
            final String[] names = new String[count];
            final int[][] lists = new int[count][];
            int k = 0;
            for (Map.Entry<String, IntBuf> e : map.entrySet()) {
                names[k] = e.getKey();
                lists[k] = e.getValue().toArray();
                k++;
            }
            t = new TagTable(names, lists);
            this.tagTable = t;
            return t;
        }
    }

    private Trigrams nameTrigrams() {
        Trigrams t = this.nameTrigrams;
        if (t != null) return t;
        synchronized (this) {
            t = this.nameTrigrams;
            if (t != null) return t;
            final Trigrams.Builder b = new Trigrams.Builder(size);
            for (int i = 0; i < size; i++) {
                final ItemEntry e = source.get(i);
                b.count(i, e.name);
                final List<String> aliases = e.aliases;
                for (int j = 0, n = aliases.size(); j < n; j++) b.count(i, aliases.get(j));
            }
            b.allocate();
            for (int i = 0; i < size; i++) {
                final ItemEntry e = source.get(i);
                b.fill(i, e.name);
                final List<String> aliases = e.aliases;
                for (int j = 0, n = aliases.size(); j < n; j++) b.fill(i, aliases.get(j));
            }
            t = b.build();
            this.nameTrigrams = t;
            return t;
        }
    }

    private Trigrams idTrigrams() {
        Trigrams t = this.idTrigrams;
        if (t != null) return t;
        synchronized (this) {
            t = this.idTrigrams;
            if (t != null) return t;
            final Trigrams.Builder b = new Trigrams.Builder(size);
            for (int i = 0; i < size; i++) {
                final ItemEntry e = source.get(i);
                b.count(i, e.registryId);
                if (e.ingredientUid != null) b.count(i, e.ingredientUid);
            }
            b.allocate();
            for (int i = 0; i < size; i++) {
                final ItemEntry e = source.get(i);
                b.fill(i, e.registryId);
                if (e.ingredientUid != null) b.fill(i, e.ingredientUid);
            }
            t = b.build();
            this.idTrigrams = t;
            return t;
        }
    }

    private Trigrams tooltipTrigramsIfReady() {
        Trigrams t = this.tooltipTrigrams;
        if (t != null) return t;
        synchronized (this) {
            t = this.tooltipTrigrams;
            if (t != null) return t;
            while (tooltipReadyCursor < size) {
                if (!source.get(tooltipReadyCursor).tooltipReady()) return null;
                tooltipReadyCursor++;
            }
            final Trigrams.Builder b = new Trigrams.Builder(size);
            for (int i = 0; i < size; i++) b.count(i, source.get(i).tooltip());
            b.allocate();
            for (int i = 0; i < size; i++) b.fill(i, source.get(i).tooltip());
            t = b.build();
            this.tooltipTrigrams = t;
            return t;
        }
    }

    // ---- sorted int[] utilities ----

    private static int[] toIntArray(BitSet bits) {
        final int[] out = new int[bits.cardinality()];
        int p = 0;
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            out[p++] = i;
        }
        return out;
    }

    /** Intersects two strictly sorted int arrays. */
    private static int[] intersect(int[] a, int[] b) {
        if (a.length > b.length) {
            final int[] tmp = a;
            a = b;
            b = tmp;
        }
        if (a.length == 0) return EMPTY;

        final int[] out = new int[a.length];
        int outLen = 0;
        if (b.length > a.length * 8) {
            // Galloping binary search when one side is much smaller
            int lo = 0;
            for (int i = 0; i < a.length; i++) {
                final int v = a[i];
                final int found = gallopSearch(b, lo, b.length, v);
                if (found >= 0) {
                    out[outLen++] = v;
                    lo = found + 1;
                } else {
                    lo = -(found + 1);
                }
                if (lo >= b.length) break;
            }
        } else {
            int i = 0, j = 0;
            while (i < a.length && j < b.length) {
                final int va = a[i];
                final int vb = b[j];
                if (va == vb) {
                    out[outLen++] = va;
                    i++;
                    j++;
                } else if (va < vb) {
                    i++;
                } else {
                    j++;
                }
            }
        }
        return outLen == 0 ? EMPTY : outLen == out.length ? out : Arrays.copyOf(out, outLen);
    }

    private static int gallopSearch(int[] arr, int from, int to, int key) {
        if (from >= to || arr[from] > key) return -(from + 1);
        if (arr[from] == key) return from;
        int step = 1;
        int prev = from;
        int cur = from + step;
        while (cur < to && arr[cur] < key) {
            prev = cur;
            step <<= 1;
            cur = from + step;
        }
        return Arrays.binarySearch(arr, prev + 1, Math.min(cur + 1, to), key);
    }

    private static final class IntBuf {
        private int[] data;
        private int len;

        IntBuf(int cap) {
            this.data = new int[cap];
        }

        void add(int v) {
            if (len == data.length) data = Arrays.copyOf(data, len << 1);
            data[len++] = v;
        }

        void addUnique(int v) {
            if (len > 0 && data[len - 1] == v) return;
            add(v);
        }

        int[] toArray() {
            return len == data.length ? data : Arrays.copyOf(data, len);
        }
    }

    // ---- compact CSR trigram index ----

    private static final class Trigrams {
        private static final int EMPTY_KEY = Integer.MIN_VALUE;

        private final int[] keys;
        private final int[] offsets;
        private final int[] lengths;
        private final int[] data;
        private final int mask;

        Trigrams(int[] keys, int[] offsets, int[] lengths, int[] data) {
            this.keys = keys;
            this.offsets = offsets;
            this.lengths = lengths;
            this.data = data;
            this.mask = keys.length - 1;
        }

        private static int pack(char c0, char c1, char c2) {
            if ((c0 | c1 | c2) < 128) return (c0 << 14) | (c1 << 7) | c2;
            final int h = ((c0 * 31 + c1) * 31 + c2) | 0x80000000;
            return h == EMPTY_KEY ? -1 : h;
        }

        private static int mix(int k) {
            k ^= (k >>> 16);
            k *= 0x85EBCA6B;
            k ^= (k >>> 13);
            return k;
        }

        private int findSlot(int key) {
            int slot = mix(key) & mask;
            while (true) {
                final int cur = keys[slot];
                if (cur == key) return slot;
                if (cur == EMPTY_KEY) return -1;
                slot = (slot + 1) & mask;
            }
        }

        int[] query(String literal) {
            final int n = literal.length();
            if (n < 3) return null;
            final int count = n - 2;
            final int[] slots = new int[count];
            int minSlot = -1;
            int minLen = Integer.MAX_VALUE;
            int minIdx = 0;

            for (int i = 0; i < count; i++) {
                final int key = pack(literal.charAt(i), literal.charAt(i + 1), literal.charAt(i + 2));
                final int slot = findSlot(key);
                if (slot < 0) return EMPTY;
                slots[i] = slot;
                final int len = lengths[slot];
                if (len < minLen) {
                    minLen = len;
                    minSlot = slot;
                    minIdx = i;
                }
            }

            final int baseOff = offsets[minSlot];
            if (count == 1) {
                return Arrays.copyOfRange(data, baseOff, baseOff + minLen);
            }

            int[] cur = Arrays.copyOfRange(data, baseOff, baseOff + minLen);
            int curLen = minLen;

            // Intersect remaining trigrams; stop early if candidate set is already tiny.
            for (int i = 0; i < count && curLen > 32; i++) {
                if (i == minIdx) continue;
                final int s = slots[i];
                final int off = offsets[s];
                final int len = lengths[s];
                curLen = intersectInPlace(cur, curLen, data, off, off + len);
                if (curLen == 0) return EMPTY;
            }
            return curLen == cur.length ? cur : Arrays.copyOf(cur, curLen);
        }

        private static int intersectInPlace(int[] a, int aLen, int[] b, int bFrom, int bTo) {
            final int bLen = bTo - bFrom;
            int outLen = 0;
            if (bLen > aLen * 8) {
                int lo = bFrom;
                for (int i = 0; i < aLen; i++) {
                    final int v = a[i];
                    final int found = gallopSearch(b, lo, bTo, v);
                    if (found >= 0) {
                        a[outLen++] = v;
                        lo = found + 1;
                    } else {
                        lo = -(found + 1);
                    }
                    if (lo >= bTo) break;
                }
            } else {
                int i = 0;
                int j = bFrom;
                while (i < aLen && j < bTo) {
                    final int va = a[i];
                    final int vb = b[j];
                    if (va == vb) {
                        a[outLen++] = va;
                        i++;
                        j++;
                    } else if (va < vb) {
                        i++;
                    } else {
                        j++;
                    }
                }
            }
            return outLen;
        }

        static final class Builder {
            private int[] keys;
            private int[] counts;
            private int[] lastDoc;
            private int[] offsets;
            private int[] writePos;
            private int[] data;
            private int used;
            private int mask;

            Builder(int expectedEntries) {
                int cap = 1024;
                final int target = Math.max(1024, Math.min(1 << 18, expectedEntries * 2));
                while (cap < target) cap <<= 1;
                keys = new int[cap];
                Arrays.fill(keys, EMPTY_KEY);
                counts = new int[cap];
                lastDoc = new int[cap];
                Arrays.fill(lastDoc, -1);
                mask = cap - 1;
            }

            void count(int doc, String s) {
                if (s == null) return;
                final int n = s.length();
                if (n < 3) return;
                for (int i = 0; i <= n - 3; i++) {
                    final int key = pack(s.charAt(i), s.charAt(i + 1), s.charAt(i + 2));
                    int slot = mix(key) & mask;
                    while (true) {
                        final int cur = keys[slot];
                        if (cur == key) {
                            if (lastDoc[slot] != doc) {
                                lastDoc[slot] = doc;
                                counts[slot]++;
                            }
                            break;
                        }
                        if (cur == EMPTY_KEY) {
                            keys[slot] = key;
                            lastDoc[slot] = doc;
                            counts[slot] = 1;
                            if (++used * 2 >= keys.length) grow();
                            break;
                        }
                        slot = (slot + 1) & mask;
                    }
                }
            }

            private void grow() {
                final int newCap = keys.length << 1;
                final int newMask = newCap - 1;
                final int[] nk = new int[newCap];
                Arrays.fill(nk, EMPTY_KEY);
                final int[] nc = new int[newCap];
                final int[] nl = new int[newCap];
                Arrays.fill(nl, -1);

                for (int i = 0; i < keys.length; i++) {
                    final int key = keys[i];
                    if (key == EMPTY_KEY) continue;
                    int slot = mix(key) & newMask;
                    while (nk[slot] != EMPTY_KEY) slot = (slot + 1) & newMask;
                    nk[slot] = key;
                    nc[slot] = counts[i];
                    nl[slot] = lastDoc[i];
                }
                keys = nk;
                counts = nc;
                lastDoc = nl;
                mask = newMask;
            }

            void allocate() {
                offsets = new int[keys.length];
                writePos = new int[keys.length];
                int total = 0;
                for (int i = 0; i < keys.length; i++) {
                    if (keys[i] != EMPTY_KEY) {
                        offsets[i] = total;
                        writePos[i] = total;
                        total += counts[i];
                    }
                }
                data = new int[total];
                Arrays.fill(lastDoc, -1);
            }

            void fill(int doc, String s) {
                if (s == null) return;
                final int n = s.length();
                if (n < 3) return;
                for (int i = 0; i <= n - 3; i++) {
                    final int key = pack(s.charAt(i), s.charAt(i + 1), s.charAt(i + 2));
                    int slot = mix(key) & mask;
                    while (keys[slot] != key) slot = (slot + 1) & mask;
                    if (lastDoc[slot] != doc) {
                        lastDoc[slot] = doc;
                        data[writePos[slot]++] = doc;
                    }
                }
            }

            Trigrams build() {
                return new Trigrams(keys, offsets, counts, data);
            }
        }
    }
}
