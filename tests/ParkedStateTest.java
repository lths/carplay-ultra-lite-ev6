package ioniq6.cpclimate;

public final class ParkedStateTest {
    static int fails;
    static void check(String name, boolean ok) { if (!ok) fails++; System.out.println((ok ? "ok   " : "FAIL ") + name); }
    public static void main(String[] args) {
        ParkedState state = new ParkedState();
        check("no feedback cannot authorize video", !state.allowed(1, 0));
        state.sample(1, 1, 0, 1000);
        check("fresh confirmed Park allows video", state.allowed(1, 1000) && state.allowed(1, 2000));
        check("stale Park disables video", !state.allowed(1, 2501));
        check("a reversed clock cannot authorize video", !state.allowed(1, 999));
        for (int raw : new int[] { -1, 0, 2, 3, 255 }) {
            state.sample(1, raw, 0, 3000);
            check("non-Park/unknown " + raw + " cuts off the previous Park state", !state.allowed(1, 3000));
        }
        state.sample(1, 1, 0, 4000);
        check("fresh Park can authorize again after feedback recovers", state.allowed(1, 4000));
        check("old session cannot authorize replacement", !state.allowed(2, 4000));
        check("disconnected cannot authorize", !state.allowed(0, 4000));
        for (float speed : new float[]{Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, -1, .01f, 20}) {
            state.sample(1, 1, speed, 5000);
            check("nonzero or unavailable speed blocks Park " + speed, !state.allowed(1, 5001));
        }
        state.sample(2, 1, 0, 5000);
        check("slow paired read expires from beginning of request", !state.allowed(2, 6501));
        check("valid replacement sample", state.allowed(2, 5001));
        System.exit(fails == 0 ? 0 : 1);
    }
}
