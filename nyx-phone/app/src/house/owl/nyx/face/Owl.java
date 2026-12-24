package house.owl.nyx.face;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * The clock's little owl, in line art: on a branch that grows in from the right edge, awake (big eyes, a blink now and
 * then) or asleep. The same drawing as docs/alarm-clock-owl.svg, in its own units: about 200 wide and 200 tall, the
 * branch running on to x = BRANCH_END.
 */
final class Owl {
    static final float BRANCH_END = 330, FEET = 199;
    private static final float LINE = 5.5f;

    private static final Path BODY = path(
            "M43,60 C39,46 40,32 47,22 C58,24 70,31 80,38 C93,35 107,35 120,38 C130,31 142,24 153,22 "
                    + "C160,32 161,46 157,60 C184,88 186,142 160,170 C138,191 62,191 40,170 C14,142 16,88 43,60 Z "
                    + "M93,108 Q100,103 107,108 Q105,117 100,121 Q95,117 93,108 Z "                               // beak
                    + "M25,118 C44,126 52,146 42,168 M175,118 C156,126 148,146 158,168 "                          // wings
                    + "M100,167 C82,155 80,139 90,137 C96,136 99,140 100,145 C101,140 104,136 110,137 "           // heart
                    + "C120,139 118,155 100,167 Z "
                    + "M70,187 Q76,200 82,188 Q88,201 94,188 M106,188 Q112,201 118,188 Q124,200 130,187 "         // toes
                    + "M-4,199 C60,192 120,204 330,190 "                                                          // branch
                    + "M34,197 C22,196 12,186 10,174 C24,174 34,184 34,197 "
                    + "M212,198 C214,184 226,176 240,176 C238,190 228,198 212,198");
    private static final Path LIDS = path("M50,90 Q72,112 94,90 M106,90 Q128,112 150,90");
    private static final Path ZZ = path("M168,40 L183,40 L168,57 L183,57 M190,12 L201,12 L190,25 L201,25");

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);

    Owl() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    /** In its own units: the caller moves and scales the canvas. */
    void draw(Canvas c, int color, boolean asleep, boolean blinking) {
        line.setColor(color);
        line.setStrokeWidth(LINE);
        c.drawPath(BODY, line);
        if (asleep || blinking) {
            c.drawPath(LIDS, line);
            if (asleep) {
                line.setStrokeWidth(4.5f);
                c.drawPath(ZZ, line);
            }
            return;
        }
        for (int side = 0; side < 2; side++) {
            float x = side == 0 ? 71 : 129, in = side == 0 ? 75 : 125;
            c.drawCircle(x, 88, 28, line);
            dot.setColor(color);
            c.drawCircle(in, 90, 17, dot);
            dot.setColor(0xFF000000);
            c.drawCircle(in + 6, 83, 6, dot);
            c.drawCircle(in - 5, 97, 3, dot);
        }
    }

    /** SVG path data with absolute M, L, Q, C and Z (all this drawing uses). */
    private static Path path(String d) {
        Path p = new Path();
        String[] t = d.replaceAll("([MLQCZ])", " $1 ").trim().split("[\\s,]+");
        int i = 0;
        char cmd = 'M';
        while (i < t.length) {
            if (Character.isLetter(t[i].charAt(0))) cmd = t[i++].charAt(0);
            if (cmd == 'Z') {
                p.close();
                continue;
            }
            float[] v = new float[cmd == 'C' ? 6 : cmd == 'Q' ? 4 : 2];
            for (int k = 0; k < v.length; k++) v[k] = Float.parseFloat(t[i++]);
            if (cmd == 'M') p.moveTo(v[0], v[1]);
            else if (cmd == 'L') p.lineTo(v[0], v[1]);
            else if (cmd == 'Q') p.quadTo(v[0], v[1], v[2], v[3]);
            else p.cubicTo(v[0], v[1], v[2], v[3], v[4], v[5]);
        }
        return p;
    }
}
