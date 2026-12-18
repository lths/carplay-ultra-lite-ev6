package hmgapi.mods.wireless.dipo;

public class RouteContinuityTest {
    static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    public static void main(String[] args) {
        RouteContinuity c = new RouteContinuity();
        int old = c.sample(0, 1, 4, 1, 160);
        check(c.previous(1000, 1, 4, 1, 150, 1) == 160);
        check(c.previous(1000, 1, 5, 1, 150, 1) == 150);
        check(c.previous(1000, 1, 4, 2, 150, 1) == 150);
        check(c.previous(1000, 1, 4, 1, 70, 1) == 70);
        check(c.previous(5000, 1, 4, 1, 150, 1) == 150);
        check(c.previous(1000, 1, 4, 1, 170, 1) == 170);
        int next = c.sample(1000, 1, 4, 1, 150);
        check(!c.current(old) && !c.expired(old, 94000));
        check(!c.expired(next, 90999) && c.expired(next, 91000));
        c.clear();
        check(!c.current(next) && !c.expired(next, 200000));
        System.out.println("OK 9 HUD continuity checks");
    }
}
