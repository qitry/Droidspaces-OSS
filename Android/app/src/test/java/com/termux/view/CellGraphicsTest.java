package com.termux.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class CellGraphicsTest {
    @Test public void onlyGeometricSymbolsBypassTheFont() {
        for (int cp = 0x2500; cp <= 0x259f; cp++) assertTrue(CellGraphics.supports(cp));
        for (int cp = 0xe0b0; cp <= 0xe0bf; cp++) assertTrue(CellGraphics.supports(cp));
        assertFalse(CellGraphics.supports(0x25a0));
        assertFalse(CellGraphics.supports(0xe0a0)); // Branch icon
        assertFalse(CellGraphics.supports(0xe0c0)); // Flame separator
        assertFalse(CellGraphics.supports(0xf120)); // Terminal icon
    }

    @Test public void everyBoxArmMatchesItsUnicodeDirectionAndWeight() {
        // Check the hand-written table against the JDK's Unicode database. In a name
        // like "HEAVY DOWN AND LEFT", the initial weight applies to both arms.
        for (int cp = 0x2500; cp <= 0x257f; cp++) {
            String name = Character.getName(cp).substring("BOX DRAWINGS ".length());
            if (name.contains("DASH") || name.contains("ARC") || name.contains("DIAGONAL")) {
                assertEquals(name, 0, CellGraphics.arms(cp));
                continue;
            }
            int expected = 0;
            for (String arm : name.split(" AND ")) {
                int directions = 0;
                if (arm.contains("HORIZONTAL")) directions |= 0x1100;
                if (arm.contains("VERTICAL")) directions |= 0x0011;
                if (arm.contains("LEFT")) directions |= 0x1000;
                if (arm.contains("RIGHT")) directions |= 0x0100;
                if (arm.contains("UP")) directions |= 0x0010;
                if (arm.contains("DOWN")) directions |= 0x0001;
                int weight = arm.contains("LIGHT") || arm.contains("SINGLE") ? 1
                    : arm.contains("DOUBLE") || name.startsWith("DOUBLE") ? 3
                    : arm.contains("HEAVY") || name.startsWith("HEAVY") ? 2 : 1;
                expected |= directions * weight;
            }
            assertEquals(name, expected, CellGraphics.arms(cp));
        }
    }
}
