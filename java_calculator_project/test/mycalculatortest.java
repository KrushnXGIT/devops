public class mycalculatortest {
    public static void main(String[] args) {
        Calculator cal = new Calculator();

        check("add", 5, cal.add(1, 4));
        check("subtract", 3, cal.subtract(7, 4));
        check("multiply", 12, cal.multiply(3, 4));

        System.out.println("All tests passed.");
    }

    private static void check(String name, int expected, int actual) {
        if (expected != actual) {
            throw new AssertionError(name + ": expected " + expected + ", got " + actual);
        }
        System.out.println("PASS: " + name);
    }
}
