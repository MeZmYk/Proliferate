package mtgar.bridge;

/** 0.3.3 checklist rows: what counts as castable. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsAffordTests {
    private RowsAffordTests() {}

    static final String[][] TESTS = {
    };

    static void run(String name) throws Exception {
        switch (name) {
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }
}
