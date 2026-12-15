package codechicken.nei.unittest;

import java.util.Objects;

/**
 * Counts the checks of one test class and prints a line for each failed one:
 * {@code FAIL <test>: <check> -> expected <x> got <y>}. Plain Java, no test library.
 */
public final class Check {

    private final String test;
    private int passes;
    private int fails;

    public Check(String test) {
        this.test = test;
    }

    public int passes() {
        return passes;
    }

    public int fails() {
        return fails;
    }

    /** Passes when {@code actual} equals {@code expected} (null-safe, uses {@link Objects#equals}). */
    public void eq(String name, Object expected, Object actual) {
        if (Objects.equals(expected, actual)) {
            passes++;
        } else {
            fail(name, expected, actual);
        }
    }

    public void isTrue(String name, boolean value) {
        eq(name, true, value);
    }

    public void isFalse(String name, boolean value) {
        eq(name, false, value);
    }

    /** Records a failure that is not a value comparison (for example a check that timed out). */
    public void failWith(String name, String detail) {
        fails++;
        System.out.println("FAIL " + test + ": " + name + " -> " + detail);
    }

    private void fail(String name, Object expected, Object actual) {
        fails++;
        System.out.println("FAIL " + test + ": " + name + " -> expected <" + expected + "> got <" + actual + ">");
    }
}
