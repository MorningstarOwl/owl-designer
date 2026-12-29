package house.owl.nyx.face;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Which picture of her mouth shows while she can be heard, by how loud she is. Times in seconds. */
public final class Lips {
    private static final String[] ALL = {"talk1", "talk2", "talk3", "talk4"}, SMALL = {"talk3"}, MIDDLE = {"talk2", "talk4", "talk3"}, WIDE = {"talk1", "talk4"};

    private final Random rng;
    private String shape;
    private double next;

    public Lips(Random rng) {
        this.rng = rng;
    }

    /** She begins: look at once. */
    public void now(double now) {
        next = now;
    }

    /** talk1 (wide), talk4 (teeth), talk2 (round), talk3 (a little), or null (shut); `loud` from 0 to 1, or below 0 when it isn't known. */
    public String at(double now, double loud) {
        if (now < next) return shape;
        double hold;
        if (loud < 0) {                                      // any but the last, and shut now and then
            if (rng.nextDouble() < 0.12) {
                shape = null;
                hold = 0.15 + 0.15 * rng.nextDouble();
            } else {
                shape = other(ALL);
                hold = 0.09 + 0.07 * rng.nextDouble();
            }
        } else if (loud < 0.1) {
            shape = null;
            hold = 0.04;
        } else {
            shape = other(loud < 0.3 ? SMALL : loud < 0.6 ? MIDDLE : WIDE);
            hold = 0.085;
        }
        next = now + hold;
        return shape;
    }

    private String other(String[] of) {
        if (of.length == 1) return of[0];
        List<String> c = new ArrayList<>();
        for (String f : of) if (!f.equals(shape)) c.add(f);
        return c.get(rng.nextInt(c.size()));
    }
}
