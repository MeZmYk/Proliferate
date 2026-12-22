package mtgar.bridge;

/** 0.3.3 checklist rows: log wording and game results. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsLogTests {
    private RowsLogTests() {}

    static final String[][] TESTS = {
    };

    static void run(String name) throws Exception {
        switch (name) {
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }
}
