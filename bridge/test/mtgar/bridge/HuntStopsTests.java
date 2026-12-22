package mtgar.bridge;

/** 0.3.3 hunt batches 1 and 2: stops, Resolve all, Team battle windows. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class HuntStopsTests {
    private HuntStopsTests() {}

    static final String[][] TESTS = {
    };

    static void run(String name) throws Exception {
        switch (name) {
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }
}
