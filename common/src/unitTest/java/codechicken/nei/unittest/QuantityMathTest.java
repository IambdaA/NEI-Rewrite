package codechicken.nei.unittest;

import codechicken.nei.item.QuantityMath;

/** The quantity field's maths: steps, the typed text and the amount of one click. */
final class QuantityMathTest {

    private QuantityMathTest() {}

    static void run(Check c) {
        c.eq("step: plain click", 1, QuantityMath.stepSize(false, false));
        c.eq("step: Shift", 10, QuantityMath.stepSize(false, true));
        c.eq("step: Ctrl", 64, QuantityMath.stepSize(true, false));
        c.eq("step: Shift wins over Ctrl (NEI checks Shift first)", 10, QuantityMath.stepSize(true, true));

        c.eq("step: up by one", 6, QuantityMath.step(5, 1));
        c.eq("step: down", 2, QuantityMath.step(5, -3));
        c.eq("step: never below zero", 0, QuantityMath.step(10, -64));
        c.eq("step: from zero down", 0, QuantityMath.step(0, -1));
        c.eq("step: never above nine digits", 999_999_999, QuantityMath.step(999_999_999, 1));
        c.eq("step: a huge step is capped", 999_999_999, QuantityMath.step(0, 2_000_000_000));
        c.eq("step: an int at its maximum is capped", 999_999_999, QuantityMath.step(Integer.MAX_VALUE, 1));

        c.eq("parse: empty text is 0", 0, QuantityMath.parse(""));
        c.eq("parse: no text is 0", 0, QuantityMath.parse(null));
        c.eq("parse: digits", 42, QuantityMath.parse("42"));
        c.eq("parse: nine digits", 123_456_789, QuantityMath.parse("123456789"));
        c.eq("parse: ten digits is rejected", -1, QuantityMath.parse("1234567890"));
        c.eq("parse: a letter is rejected", -1, QuantityMath.parse("12a"));
        c.eq("parse: a minus sign is rejected", -1, QuantityMath.parse("-5"));
        c.eq("parse: a space is rejected", -1, QuantityMath.parse(" 5"));

        c.eq("click: the typed quantity", 5, QuantityMath.multiplier(true, 5, 64));
        c.eq("click: a typed 0 means a full stack", 64, QuantityMath.multiplier(true, 0, 64));
        c.eq("click: not shown means a full stack", 64, QuantityMath.multiplier(false, 5, 64));
        c.eq("click: a negative typed value means a full stack", 64, QuantityMath.multiplier(true, -1, 64));
    }
}
