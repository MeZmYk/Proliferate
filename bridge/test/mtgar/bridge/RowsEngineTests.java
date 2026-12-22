package mtgar.bridge;

/** 0.3.3 checklist rows: engine patches and card scripts. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsEngineTests {
    private RowsEngineTests() {}

    static final String[][] TESTS = {
    };

    static void run(String name) throws Exception {
        switch (name) {
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }
}
