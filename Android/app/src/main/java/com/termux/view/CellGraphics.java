package com.termux.view;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/** Draw adjoining terminal glyphs to the grid, independent of a font's bearings or line gap. */
public final class CellGraphics {
    private final Paint fill = new Paint(0);
    private final Paint curve = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    // U+2500..257F. One nibble per arm (left, right, up, down): 1 light, 2 heavy,
    // 3 double. Zero entries are dashed lines, rounded corners and diagonals.
    private static final int[] ARMS = {
        0x1100, 0x2200, 0x0011, 0x0022, 0, 0, 0, 0,
        0, 0, 0, 0, 0x0101, 0x0201, 0x0102, 0x0202,
        0x1001, 0x2001, 0x1002, 0x2002, 0x0110, 0x0210, 0x0120, 0x0220,
        0x1010, 0x2010, 0x1020, 0x2020, 0x0111, 0x0211, 0x0121, 0x0112,
        0x0122, 0x0221, 0x0212, 0x0222, 0x1011, 0x2011, 0x1021, 0x1012,
        0x1022, 0x2021, 0x2012, 0x2022, 0x1101, 0x2101, 0x1201, 0x2201,
        0x1102, 0x2102, 0x1202, 0x2202, 0x1110, 0x2110, 0x1210, 0x2210,
        0x1120, 0x2120, 0x1220, 0x2220, 0x1111, 0x2111, 0x1211, 0x2211,
        0x1121, 0x1112, 0x1122, 0x2121, 0x1221, 0x2112, 0x1212, 0x2221,
        0x2212, 0x2122, 0x1222, 0x2222, 0, 0, 0, 0,
        0x3300, 0x0033, 0x0301, 0x0103, 0x0303, 0x3001, 0x1003, 0x3003,
        0x0310, 0x0130, 0x0330, 0x3010, 0x1030, 0x3030, 0x0311, 0x0133,
        0x0333, 0x3011, 0x1033, 0x3033, 0x3301, 0x1103, 0x3303, 0x3310,
        0x1130, 0x3330, 0x3311, 0x1133, 0x3333, 0, 0, 0,
        0, 0, 0, 0, 0x1000, 0x0010, 0x0100, 0x0001,
        0x2000, 0x0020, 0x0200, 0x0002, 0x1200, 0x0012, 0x2100, 0x0021
    };

    // U+2596..259F, bits from top left to bottom right in row order.
    private static final int[] QUADRANTS = {4, 8, 1, 13, 9, 7, 11, 2, 6, 14};

    public static boolean supports(int codePoint) {
        return codePoint >= 0x2500 && codePoint <= 0x259f
            || codePoint >= 0xe0b0 && codePoint <= 0xe0bf
            || codePoint == 0xe0d2 || codePoint == 0xe0d4
            || codePoint == 0xe0d6 || codePoint == 0xe0d7;
    }

    public boolean draw(Canvas canvas, int codePoint, int left, int top, int right, int bottom, int color) {
        if (!supports(codePoint) || left >= right || top >= bottom) return false;
        fill.setColor(color);
        if (codePoint >= 0x2580 && codePoint <= 0x259f) {
            block(canvas, codePoint, left, top, right, bottom);
        } else {
            // Rounding a fractional advance can give adjacent cells different widths.
            // Their horizontal strokes must still meet at exactly the same height.
            int light = Math.max(1, Math.min((right - left) / 3, (bottom - top + 9) / 18));
            if (codePoint >= 0xe0b0) {
                separator(canvas, codePoint, left, top, right, bottom, light);
            } else if (right - left < 3 || bottom - top < 3) {
                int save = canvas.save();
                canvas.clipRect(left, top, right, bottom);
                box(canvas, codePoint, left, top, right, bottom, light);
                canvas.restoreToCount(save);
            } else {
                box(canvas, codePoint, left, top, right, bottom, light);
            }
        }
        return true;
    }

    private void block(Canvas c, int cp, int l, int t, int r, int b) {
        int mx = (l + r + 1) >> 1;
        int my = (t + b + 1) >> 1;
        if (cp == 0x2580) {
            c.drawRect(l, t, r, my, fill);
        } else if (cp <= 0x2588) {
            int y = t + ((b - t) * (0x2588 - cp) + 4) / 8;
            c.drawRect(l, Math.min(b - 1, y), r, b, fill);
        } else if (cp <= 0x258f) {
            int x = l + ((r - l) * (0x2590 - cp) + 4) / 8;
            c.drawRect(l, t, Math.max(l + 1, x), b, fill);
        } else if (cp == 0x2590) {
            c.drawRect(mx, t, r, b, fill);
        } else if (cp <= 0x2593) {
            fill.setAlpha((fill.getAlpha() * (cp - 0x2590) + 2) / 4);
            c.drawRect(l, t, r, b, fill);
        } else if (cp == 0x2594) {
            c.drawRect(l, t, r, t + Math.max(1, (b - t + 4) / 8), fill);
        } else if (cp == 0x2595) {
            c.drawRect(r - Math.max(1, (r - l + 4) / 8), t, r, b, fill);
        } else {
            int mask = QUADRANTS[cp - 0x2596];
            if ((mask & 1) != 0) c.drawRect(l, t, mx, my, fill);
            if ((mask & 2) != 0) c.drawRect(mx, t, r, my, fill);
            if ((mask & 4) != 0) c.drawRect(l, my, mx, b, fill);
            if ((mask & 8) != 0) c.drawRect(mx, my, r, b, fill);
        }
    }

    static int arms(int codePoint) {
        return ARMS[codePoint - 0x2500];
    }

    private void box(Canvas c, int cp, int l, int t, int r, int b, int light) {
        int arms = arms(cp);
        if (arms == 0) {
            if (cp >= 0x256d) {
                stroke(c, cp, l, t, r, b, light);
            } else {
                int count = cp >= 0x254c ? 2 : cp >= 0x2508 ? 4 : 3;
                int width = (cp & 1) == 0 ? light : light * 2;
                boolean vertical = (cp & 2) != 0;
                int length = vertical ? b - t : r - l;
                int x = (l + r - width) >> 1;
                int y = (t + b - width) >> 1;
                int gap = Math.max(1, length / (4 * count));
                for (int i = 0; i < count; i++) {
                    int from = length * i / count;
                    int to = Math.max(from + 1, length * (i + 1) / count - gap);
                    if (vertical) c.drawRect(x, t + from, x + width, t + to, fill);
                    else c.drawRect(l + from, y, l + to, y + width, fill);
                }
            }
            return;
        }

        // Draw both axes with the same joins. A double corner's outside rail
        // extends across the turn and the inside rail stops short of it.
        int left = arms >> 12, right = (arms >> 8) & 15, up = (arms >> 4) & 15, down = arms & 15;
        if ((left | right) != 0) axis(c, false, l, r, t, b, left, right, up, down, light);
        if ((up | down) != 0) axis(c, true, t, b, l, r, up, down, left, right, light);
    }

    private void axis(Canvas c, boolean vertical, int start, int end, int low, int high,
                      int before, int after, int above, int below, int light) {
        int cross = Math.max(above, below);
        if (before == 3 || after == 3) {
            int middle = (start + end - light) >> 1;
            int rail = (low + high - light) >> 1;
            for (int side = -1; side <= 1; side += 2) {
                int adjacent = side < 0 ? above : below;
                int shift = cross != 3 ? 0 : adjacent == 3 ? light : -light;
                int from = before != 0 ? start : middle + shift;
                int to = after != 0 ? end : middle + light - shift;
                if (before == after && adjacent == 3) {
                    line(c, vertical, start, middle, rail + side * light, light);
                    line(c, vertical, middle + light, end, rail + side * light, light);
                } else {
                    line(c, vertical, from, to, rail + side * light, light);
                }
            }
        } else if (before == after) {
            int width = before * light;
            line(c, vertical, start, end, (low + high - width) >> 1, width);
        } else {
            // At a single-to-double tee, stop at the near rail. A corner has
            // only one perpendicular arm, so it must close both rails instead.
            int width = (above == 3 && below == 3 ? -1 : cross) * light;
            int middle = (start + end - width) >> 1;
            if (before != 0) line(c, vertical, start, middle + width, (low + high - before * light) >> 1, before * light);
            if (after != 0) line(c, vertical, middle, end, (low + high - after * light) >> 1, after * light);
        }
    }

    private void line(Canvas c, boolean vertical, int from, int to, int edge, int width) {
        if (vertical) c.drawRect(edge, from, edge + width, to, fill);
        else c.drawRect(from, edge, to, edge + width, fill);
    }

    private void stroke(Canvas c, int cp, int l, int t, int r, int b, int light) {
        curve.setColor(fill.getColor());
        curve.setStyle(Paint.Style.STROKE);
        curve.setStrokeWidth(light);
        path.rewind();
        if (cp >= 0x2571) {
            if (cp != 0x2572) { path.moveTo(l, b); path.lineTo(r, t); }
            if (cp != 0x2571) { path.moveTo(l, t); path.lineTo(r, b); }
        } else {
            boolean right = cp == 0x256d || cp == 0x2570;
            boolean down = cp == 0x256d || cp == 0x256e;
            float x = ((l + r - light) >> 1) + light * 0.5f;
            float y = ((t + b - light) >> 1) + light * 0.5f;
            float radius = Math.min(r - l, b - t) * 0.375f;
            path.moveTo(right ? r : l, y);
            path.lineTo(x + (right ? radius : -radius), y);
            path.quadTo(x, y, x, y + (down ? radius : -radius));
            path.lineTo(x, down ? b : t);
        }
        drawClipped(c, l, t, r, b);
    }

    private void separator(Canvas c, int cp, int l, int t, int r, int b, int light) {
        boolean thin = cp <= 0xe0bf && (cp & 1) != 0;
        curve.setColor(fill.getColor());
        curve.setStyle(thin ? Paint.Style.STROKE : Paint.Style.FILL);
        curve.setStrokeWidth(light);
        path.rewind();
        float mid = (t + b) * 0.5f;
        boolean mirrored = (cp & 2) != 0;
        float start = mirrored ? r : l, end = mirrored ? l : r;
        if (cp <= 0xe0b3) {
            path.moveTo(start, t);
            path.lineTo(thin ? end + (mirrored ? light : -light) : end, mid);
            path.lineTo(start, b);
        } else if (cp <= 0xe0b7) {
            float radius = r - l - (thin ? light * 0.5f : 0);
            path.addArc(start - radius, t, start + radius, b, mirrored ? 90 : -90, 180);
        } else if (cp <= 0xe0bf) {
            boolean upper = cp >= 0xe0bc;
            path.moveTo(start, upper ? b : t);
            path.lineTo(end, upper ? t : b);
            if (!thin) path.lineTo(start, upper ? t : b);
        } else {
            boolean trapezoid = cp <= 0xe0d4;
            float base = cp == 0xe0d2 || cp == 0xe0d6 ? l : r;
            float tip = base == l ? r : l;
            float gap = trapezoid ? (b - t) * 0.045f : 0;
            float neck = trapezoid ? base + (tip - base) * 0.3f : base;
            path.moveTo(base, t);
            path.lineTo(tip, t);
            path.lineTo(neck, mid - gap);
            path.lineTo(base, mid - gap);
            path.close();
            path.moveTo(base, b);
            path.lineTo(tip, b);
            path.lineTo(neck, mid + gap);
            path.lineTo(base, mid + gap);
        }
        if (!thin) path.close();
        drawClipped(c, l, t, r, b);
    }

    private void drawClipped(Canvas c, int l, int t, int r, int b) {
        int save = c.save();
        c.clipRect(l, t, r, b);
        c.drawPath(path, curve);
        c.restoreToCount(save);
    }
}
