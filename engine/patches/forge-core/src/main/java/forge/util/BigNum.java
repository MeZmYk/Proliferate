package forge.util;

/**
 * Proliferate 0.3.3: whole numbers in huge combo turns stop at {@link #LIMIT} instead of wrapping past 2,147,483,647 to a negative
 * number. Used where damage, life, counters, power and toughness and the amounts of effects are added up or multiplied.
 * Two numbers at the limit still fit in an int when added, so a plain a + b of two such values elsewhere can't wrap.
 * Below the limit every method is exactly the plain sum or product.
 */
public final class BigNum {
    private BigNum() {}

    public static final int LIMIT = 1_000_000_000;

    /**
     * Forge fires "a counter was added / removed" once per counter. After this many in one go the ones in between are left out: a
     * trigger that answers each of them has long filled the stack (MagicStack's limits), and a billion of them would never end.
     */
    public static final int EVENTS = 10_000;

    public static int clamp(final long n) {
        return n > LIMIT ? LIMIT : n < -LIMIT ? -LIMIT : (int) n;
    }

    public static int add(final int a, final int b) {
        return clamp((long) a + b);
    }

    public static int subtract(final int a, final int b) {
        return clamp((long) a - b);
    }

    public static int multiply(final int a, final int b) {
        return clamp((long) a * b);
    }
}
