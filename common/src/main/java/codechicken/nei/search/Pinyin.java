package codechicken.nei.search;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.IntFunction;

/**
 * Finds a Chinese name by its pinyin, typed without tones: {@code tieding}, {@code td} and {@code tied} all find an iron
 * ingot. Each character stands for itself, its whole reading, its first letter (or {@code zh}, {@code ch}, {@code sh}),
 * and the last character of the search may be cut short. The readings come from ICU, which Minecraft brings along; ICU
 * knows one reading per character, so {@link #MORE} adds the others that item names use.
 */
public final class Pinyin {

    private Pinyin() {}

    private static final int FIRST = 0x3400; // CJK extension A, up to the end of the unified ideographs
    private static final int LAST = 0x9FFF;
    private static final String[] NONE = {};

    /** Second and third readings, with {@code v} for the u with two dots. ICU's own reading may be among them. */
    private static final String MORE = """
            行 hang xing|乐 le yue|樂 le yue|重 zhong chong|长 chang zhang|長 chang zhang|调 diao tiao|調 diao tiao
            传 chuan zhuan|傳 chuan zhuan|藏 cang zang|弹 dan tan|彈 dan tan|壳 ke qiao|殼 ke qiao|角 jiao jue
            血 xue xie|参 can shen|參 can shen|盛 sheng cheng|率 lv shuai|石 shi dan|薄 bao bo|剥 bo bao|剝 bo bao
            削 xue xiao|朝 chao zhao|仔 zi zai|称 cheng chen|稱 cheng chen|都 du dou|度 du duo|还 huan hai|還 huan hai
            会 hui kuai|會 hui kuai|降 jiang xiang|觉 jue jiao|覺 jue jiao|卡 ka qia|模 mo mu|泊 bo po|曝 bao pu
            奇 qi ji|强 qiang jiang|強 qiang jiang|塞 sai se|色 se shai|什 shi shen|熟 shu shou|宿 su xiu|拓 ta tuo
            尾 wei yi|吓 xia he|嚇 xia he|校 xiao jiao|解 jie xie|轧 ya zha|軋 ya zha|扎 zha za|着 zhe zhao zhuo
            脉 mai mo|脈 mai mo|埋 mai man|没 mei mo|沒 mei mo|粘 zhan nian|炮 pao bao|屏 ping bing|番 fan pan
            蚌 bang beng|堡 bao pu|秘 mi bi|单 dan chan|單 dan chan|得 de dei|的 de di|地 di de|龟 gui jun|龜 gui jun
            巷 xiang hang|和 he huo hu|夹 jia ga|夾 jia ga|劲 jin jing|勁 jin jing|颈 jing geng|頸 jing geng
            车 che ju|車 che ju|咖 ka ga|落 luo la|勒 le lei|肋 lei le|露 lu lou|绿 lv lu|綠 lv lu|陆 lu liu|陸 lu liu
            蔓 man wan|娜 na nuo|疟 nve yao|瘧 nve yao|耙 pa ba|迫 po pai|瀑 pu bao|茄 qie jia|雀 que qiao|杉 shan sha
            似 si shi|臭 chou xiu|畜 chu xu|椎 zhui chui|差 cha chai|匙 chi shi|澄 cheng deng|镐 gao hao|鎬 gao hao
            给 gei ji|給 gei ji|佛 fo fu|脯 fu pu|谷 gu yu|鹄 hu gu|鵠 hu gu|虹 hong jiang|系 xi ji|纤 xian qian
            纖 xian qian|咽 yan ye|殷 yin yan|择 ze zhai|擇 ze zhai|曾 ceng zeng|属 shu zhu|屬 shu zhu|著 zhu zhuo
            爪 zhua zhao|琢 zhuo zuo|柏 bai bo|扁 bian pian|便 bian pian|伯 bo bai|颤 chan zhan|顫 chan zhan|提 ti di
            恶 e wu|惡 e wu|蛤 ha ge|貉 he hao|柜 gui ju|堆 dui zui|卷 juan quan|厦 sha xia|廈 sha xia|红 hong gong
            紅 hong gong|斗 dou|燕 yan|莎 sha suo|见 jian xian|見 jian xian|缝 feng|贾 jia gu|賈 jia gu|湛 zhan chen
            """;

    private static final AtomicReferenceArray<String[]> READ = new AtomicReferenceArray<>(LAST - FIRST + 1);

    /** ICU, made on first use (it takes about half a second, so {@link #warmUp} does it early on another thread). */
    private static final class Icu {

        static final com.ibm.icu.text.Transliterator LATIN = make();
        static final Map<Integer, String> EXTRA = extra();

        private static com.ibm.icu.text.Transliterator make() {
            try {
                return com.ibm.icu.text.Transliterator.getInstance("Han-Latin");
            } catch (RuntimeException | LinkageError e) {
                codechicken.nei.NotEnoughItems.LOGGER.warn("No pinyin search: {}", e.toString());
                return null;
            }
        }

        private static Map<Integer, String> extra() {
            final Map<Integer, String> out = new HashMap<>();
            for (String entry : MORE.split("[|\n]")) {
                if (!entry.isBlank()) out.put(entry.codePointAt(0), entry.substring(1).trim());
            }
            return out;
        }
    }

    /** Loads the readings on a thread of its own, before the first search needs them. */
    public static void warmUp() {
        final Thread t = new Thread(() -> readings('铁'), "NEI pinyin");
        t.setDaemon(true);
        t.start();
    }

    /** The readings of a character in plain letters; none for anything but a Chinese character. */
    static String[] readings(int c) {
        if (c < FIRST || c > LAST) return NONE;
        String[] known = READ.get(c - FIRST);
        if (known == null) {
            known = read(c);
            READ.set(c - FIRST, known);
        }
        return known;
    }

    private static String[] read(int c) {
        if (Icu.LATIN == null) return NONE;
        final Set<String> out = new LinkedHashSet<>();
        final String latin;
        synchronized (Icu.LATIN) {
            latin = Icu.LATIN.transliterate(Character.toString(c));
        }
        add(out, plain(latin));
        final String more = Icu.EXTRA.get(c);
        if (more != null) for (String reading : more.split(" ")) add(out, reading);
        return out.toArray(NONE);
    }

    private static void add(Set<String> out, String reading) {
        if (reading.isEmpty()) return;
        for (int i = 0; i < reading.length(); i++) if (reading.charAt(i) < 'a' || reading.charAt(i) > 'z') return; // no reading known
        out.add(reading);
        if (reading.indexOf('v') >= 0) out.add(reading.replace('v', 'u'));
    }

    /** Without tone marks, the u with two dots as {@code v}. */
    static String plain(String latin) {
        final String parts = Normalizer.normalize(latin.trim().toLowerCase(java.util.Locale.ROOT), Normalizer.Form.NFD).replace("ü", "v");
        final StringBuilder out = new StringBuilder(parts.length());
        for (int i = 0; i < parts.length(); i++) {
            if (Character.getType(parts.charAt(i)) != Character.NON_SPACING_MARK) out.append(parts.charAt(i));
        }
        return out.toString();
    }

    /** Whether a search word can be pinyin: letters, or letters and digits, and short enough for {@link #matches}. */
    static boolean typable(String word) {
        boolean letter = false;
        for (int i = 0; i < word.length(); i++) {
            final char c = word.charAt(i);
            if (c >= 'a' && c <= 'z') letter = true;
            else if (c != ' ' && (c < '0' || c > '9')) return false;
        }
        return letter && word.length() < 64;
    }

    /** Whether part of the (lower-case) name reads as this word. False at once for a name without Chinese characters. */
    static boolean matches(String name, String word) {
        return matches(name, word, Pinyin::readings);
    }

    static boolean matches(String name, String word, IntFunction<String[]> readings) {
        final int n = name.length();
        int first = 0;
        while (first < n && (name.charAt(first) < FIRST || name.charAt(first) > LAST)) first++;
        if (first == n) return false;

        // bit q of `at` is set when the word's first q letters are matched by the characters just before this one
        final int end = word.length();
        long at = 1;
        for (int i = 0; i < n; i++) {
            final char c = name.charAt(i);
            final String[] read = readings.apply(c);
            long next = 1;
            for (long left = at; left != 0; left &= left - 1) {
                final int q = Long.numberOfTrailingZeros(left);
                if (word.charAt(q) == c) next |= 1L << (q + 1);
                for (String r : read) {
                    if (word.charAt(q) != r.charAt(0)) continue;
                    next |= 1L << (q + 1);
                    if (r.length() > 1 && r.charAt(1) == 'h' && word.startsWith("h", q + 1)) next |= 1L << (q + 2);
                    if (word.startsWith(r, q)) next |= 1L << (q + r.length());
                    else if (r.startsWith(word.substring(q))) return true;
                }
            }
            if ((next >>> end & 1) != 0) return true;
            at = next;
        }
        return false;
    }
}
