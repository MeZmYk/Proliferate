package mtgar.bridge;

/** 0.3.3 checklist rows: what the table is told about cards and commanders. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsViewTests {
    private RowsViewTests() {}

    static final String[][] TESTS = {
    };

    static void run(String name) throws Exception {
        switch (name) {
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }
}
