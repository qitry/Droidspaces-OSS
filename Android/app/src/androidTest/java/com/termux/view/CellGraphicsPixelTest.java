package com.termux.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;

import org.junit.Test;

public final class CellGraphicsPixelTest {
    private final CellGraphics graphics = new CellGraphics();

    @Test public void adjacentLinesSharePixelsAtCellBoundaries() {
        for (int cp : new int[]{0x2500, 0x2501, 0x2550}) {
            Bitmap image = Bitmap.createBitmap(23, 27, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(image);
            graphics.draw(canvas, cp, 0, 0, 11, 27, Color.WHITE);
            graphics.draw(canvas, cp, 11, 0, 23, 27, Color.WHITE);
            int painted = 0;
            for (int y = 0; y < 27; y++) {
                int color = image.getPixel(0, y);
                if (color == Color.WHITE) painted++;
                for (int x = 1; x < 23; x++) assertEquals(color, image.getPixel(x, y));
            }
            assertEquals(cp == 0x2500 ? 2 : 4, painted);
        }
    }

    @Test public void blockHalvesTileWithoutOverlapOrGaps() {
        Bitmap image = Bitmap.createBitmap(11, 23, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        for (int cp : new int[]{0x2580, 0x258c}) {
            image.eraseColor(Color.TRANSPARENT);
            graphics.draw(canvas, cp, 0, 0, 11, 23, 0x80ffffff);
            graphics.draw(canvas, cp + 4, 0, 0, 11, 23, 0x80ffffff);
            for (int y = 0; y < 23; y++) {
                for (int x = 0; x < 11; x++) assertEquals(128, Color.alpha(image.getPixel(x, y)));
            }
        }
    }

    @Test public void powerlineBaseIsFlushAndSeparatorsStayInsideTheirCells() {
        Bitmap image = Bitmap.createBitmap(17, 33, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        for (int cp = 0xe0b0; cp <= 0xe0bf; cp++) {
            image.eraseColor(Color.TRANSPARENT);
            assertTrue(graphics.draw(canvas, cp, 1, 1, 16, 32, Color.WHITE));
            int coverage = 0;
            for (int y = 0; y < 33; y++) {
                for (int x = 0; x < 17; x++) {
                    int alpha = Color.alpha(image.getPixel(x, y));
                    if (x == 0 || x == 16 || y == 0 || y == 32) assertEquals(0, alpha);
                    coverage += alpha;
                }
            }
            assertTrue(coverage > 0);
            if (cp == 0xe0b0 || cp == 0xe0b2 || cp == 0xe0b4 || cp == 0xe0b6) {
                int edge = (cp & 2) == 0 ? 1 : 15;
                for (int y = 3; y < 30; y++) assertEquals(Color.WHITE, image.getPixel(edge, y));
            }
        }
    }
}
