package house.owl.nyx.face;

import android.content.Context;
import android.graphics.Typeface;

/** The panel's and the alarm screen's colours: Nyx's pastel day ones, and the clock's own on black. */
final class Skin {
    /** Words, quieter words, a card and its edge, what's behind it, quiet buttons, the accent, words on the accent. */
    final int ink, soft, card, edge, bg, pale, pink, white;
    final boolean dark;

    private Skin(boolean dark, int ink, int soft, int card, int edge, int bg, int pale, int pink, int white) {
        this.dark = dark;
        this.ink = ink;
        this.soft = soft;
        this.card = card;
        this.edge = edge;
        this.bg = bg;
        this.pale = pale;
        this.pink = pink;
        this.white = white;
    }

    static final Skin LIGHT = new Skin(false, 0xFF3A3150, 0xFF8A7F99, 0xFFFFFFFF, 0xFFF0DFEC, 0xFFFFF4FA,
            0xFFF3E8F4, 0xFFE07AB0, 0xFFFFFFFF);
    /** The alarm screen's light card is a touch pinker than the panel's. */
    static final Skin LIGHT_ALARMS = new Skin(false, 0xFF3A3150, 0xFF8A7F99, 0xFFFFF4FA, 0xFFF0DFEC, 0xFFFFF4FA,
            0xFFEDE6F2, 0xFFE07AB0, 0xFFFFFFFF);
    static final Skin DARK = new Skin(true, 0xFFFFC6DE, 0xFFB98BA3, 0xFF17121A, 0xFF33262F, 0xFF000000,
            0xFF2A2027, 0xFFB85C8C, 0xFFFFEAF3);

    // ------------------------------------------------------------------ the clock's font
    private static Typeface regular, medium;

    /** Fredoka (assets/fonts, OFL): the clock's digits and words. The system's own if it can't be read. */
    static synchronized Typeface fredoka(Context c, boolean bold) {
        if (medium == null) {
            regular = load(c, 400);
            medium = load(c, 500);
        }
        return bold ? medium : regular;
    }

    private static Typeface load(Context c, int weight) {
        Typeface t = null;
        try {
            t = new Typeface.Builder(c.getAssets(), "fonts/Fredoka.ttf")
                    .setFontVariationSettings("'wght' " + weight).build();
        } catch (RuntimeException e) {
            android.util.Log.w(Rig.TAG, "Fredoka", e);
        }
        return t != null ? t : Typeface.create("sans-serif", Typeface.NORMAL);
    }
}
