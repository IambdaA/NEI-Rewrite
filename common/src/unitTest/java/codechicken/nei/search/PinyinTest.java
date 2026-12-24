package codechicken.nei.search;

import codechicken.nei.unittest.Check;

/** Chinese names found by pinyin, with the readings of the ICU version this Minecraft brings. */
public final class PinyinTest {

    private PinyinTest() {}

    public static void run(Check c) {
        for (String[] t : new String[][] {
                { "铁锭", "tieding" }, { "铁锭", "td" }, { "铁锭", "tied" }, { "铁锭", "tding" }, { "铁锭", "ding" }, { "铁锭", "铁d" },
                { "圆石", "yuanshi" }, { "圆石", "ysh" }, { "圆石", "ys" }, { "红石中继器", "hongshizhongjiqi" }, { "红石中继器", "zhjq" },
                { "绿宝石", "lvbaoshi" }, { "绿宝石", "lubaoshi" }, { "音乐盒", "yinyuehe" }, { "重型铁块", "zhongxing" },
                { "行李", "xingli" }, { "银行", "yinhang" }, { "鋼鐵", "gangtie" }, { "lv 3 电动机", "3" }, { "潜影盒", "qianying" },
                { "西安", "xian" }, { "橡木原木", "xiangmuyuanmu" } }) {
            c.isTrue(t[0] + " found by " + t[1], Pinyin.matches(t[0], t[1]));
        }
        for (String[] t : new String[][] { { "铁锭", "dingtie" }, { "铁锭", "tiedingx" }, { "铁锭", "tdd" }, { "铁锭", "iron" }, { "iron ingot", "iron" }, { "圆石", "h" } }) {
            c.isFalse(t[0] + " not found by " + t[1], Pinyin.matches(t[0], t[1]));
        }
        c.eq("tones dropped, u with dots is v", "lv", Pinyin.plain("lǜ"));
        c.isTrue("letters and digits can be pinyin", Pinyin.typable("tie3"));
        for (String no : new String[] { "123", "r/tie/", "铁", "a".repeat(64) }) c.isFalse(no + " is no pinyin", Pinyin.typable(no));

        int known = 0;
        for (int ch = 0x4E00; ch <= 0x9FA5; ch++) if (Pinyin.readings(ch).length > 0) known++;
        c.isTrue("nearly every character has a reading (" + known + ")", known > 20000);
    }
}
