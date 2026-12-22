package mtgar.bridge;

/** 0.3.3 hunt batches 1 and 2: attacker piles, damage doublers, Sieges. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class HuntCombatTests {
    private HuntCombatTests() {}

    static final String[][] TESTS = {
    };

    static void run(String name) throws Exception {
        switch (name) {
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }
}
