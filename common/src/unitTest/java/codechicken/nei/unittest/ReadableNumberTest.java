package codechicken.nei.unittest;

import codechicken.nei.bookmark.ReadableNumber;

/**
 * {@link ReadableNumber#wide}: NEI's {@code ReadableNumberConverter.toWideReadableForm} (at most four characters, rounded
 * down, the largest unit that fits). The expected values are the ones GTNH NEI 2.8.172 gives for the same numbers
 * (checked by running its converter). The one exception is a negative number: NEI only asserts against it.
 */
final class ReadableNumberTest {

    private ReadableNumberTest() {}

    static void run(Check c) {
        c.eq("no unit: zero", "0", ReadableNumber.wide(0));
        c.eq("no unit: 999", "999", ReadableNumber.wide(999));
        c.eq("no unit: 1000 fits in four characters", "1000", ReadableNumber.wide(1000));
        c.eq("no unit: 9999", "9999", ReadableNumber.wide(9999));
        c.eq("thousands: 10000", "10k", ReadableNumber.wide(10000));
        c.eq("thousands: 12345 is cut, not rounded", "12k", ReadableNumber.wide(12345));
        c.eq("thousands: 19999 is cut, not rounded", "19k", ReadableNumber.wide(19999));
        c.eq("thousands: 100000", "100k", ReadableNumber.wide(100000));
        c.eq("thousands: 1500 is four characters, so no unit", "1500", ReadableNumber.wide(1500));
        c.eq("thousands: 999950 stays in thousands", "999k", ReadableNumber.wide(999950));
        c.eq("millions: 1000000 keeps one decimal", "1.0M", ReadableNumber.wide(1000000));
        c.eq("millions: 1050000 is cut to one decimal", "1.0M", ReadableNumber.wide(1050000));
        c.eq("millions: 1500000", "1.5M", ReadableNumber.wide(1500000));
        c.eq("millions: 999999 stays in thousands", "999k", ReadableNumber.wide(999999));
        c.eq("billions: 2500000000", "2.5G", ReadableNumber.wide(2500000000L));
        c.eq("largest unit: Long.MAX_VALUE", "9.2E", ReadableNumber.wide(Long.MAX_VALUE));
        c.eq("negative numbers read as 0", "0", ReadableNumber.wide(-5));
    }
}
