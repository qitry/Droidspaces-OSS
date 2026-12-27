package com.termux.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.termux.terminal.TerminalRow;
import com.termux.terminal.WcWidth;

import org.junit.Test;

public final class TerminalClusterTest {
    @Test public void selectionSnapsToWholeClustersAndContinuesPastCombiningMarks() {
        char[] text = "e\u0301\u4e2d\ud83d\udc69\u200d\ud83d\udcbbxy".toCharArray();
        assertEquals(1, TerminalCluster.selectionEdge(text, text.length, 2, false));
        assertEquals(2, TerminalCluster.selectionEdge(text, text.length, 1, true));
        assertEquals(3, TerminalCluster.selectionEdge(text, text.length, 5, false));
        assertEquals(6, TerminalCluster.selectionEdge(text, text.length, 4, true));
        assertEquals(7, TerminalCluster.selectionEdge(text, text.length, 7, false));
        assertEquals(8, TerminalCluster.selectionEdge(text, text.length, 90, true));
    }

    @Test public void combiningMarksStayWithBase() {
        char[] text = "e\u0301x".toCharArray();
        assertEquals(2, TerminalCluster.end(text, 0, text.length));
        assertEquals(1, TerminalCluster.columns(text, 0, 2));
    }

    @Test public void variationSelectorAndKeycapStayTogether() {
        char[] text = "1\uFE0F\u20E3x".toCharArray();
        int end = TerminalCluster.end(text, 0, text.length);
        assertEquals(3, end);
        assertEquals(1, TerminalCluster.columns(text, 0, end));
        assertTrue(TerminalCluster.isEmoji(text, 0, end));
    }

    @Test public void flagsAreOneTerminalCluster() {
        char[] text = "\uD83C\uDDFA\uD83C\uDDF8\uD83C\uDDE8\uD83C\uDDE6".toCharArray();
        int end = TerminalCluster.end(text, 0, text.length);
        assertEquals(4, end);
        assertEquals(2, TerminalCluster.columns(text, 0, end));
        assertEquals(8, TerminalCluster.end(text, end, text.length));
    }

    @Test public void zwjEmojiIsOneCluster() {
        char[] text = "\uD83D\uDC69\u200D\uD83D\uDCBBx".toCharArray();
        int end = TerminalCluster.end(text, 0, text.length);
        assertEquals(5, end);
        assertEquals(4, TerminalCluster.columns(text, 0, end));
        assertTrue(TerminalCluster.isEmoji(text, 0, end));
    }

    @Test public void adjacentTextAndJoinersDoNotEatTheNextCell() {
        char[] text = "ab\u200D>\u4E2D\uD83D\uDE00\uD83D\uDE00".toCharArray();
        assertEquals(1, TerminalCluster.end(text, 0, text.length));
        assertEquals(3, TerminalCluster.end(text, 1, text.length));
        assertEquals(4, TerminalCluster.end(text, 3, text.length));
        assertEquals(5, TerminalCluster.end(text, 4, text.length));
        assertEquals(7, TerminalCluster.end(text, 5, text.length));
        assertEquals(6, TerminalCluster.end(text, 5, 6));
        assertFalse(TerminalCluster.isEmoji(text, 1, 3));
        assertFalse(TerminalCluster.isEmoji(text, 4, 5));
        assertTrue(TerminalCluster.isEmoji(text, 5, 7));
    }

    @Test public void presentationSelectorsOverrideTheDefault() {
        char[] text = "\u2764\u2764\uFE0F\u2615\uFE0E".toCharArray();
        assertFalse(TerminalCluster.isEmoji(text, 0, 1));
        assertTrue(TerminalCluster.isEmoji(text, 1, 3));
        assertFalse(TerminalCluster.isEmoji(text, 3, 5));
    }

    @Test public void shapeDoesNotMoveTheNextCellInATermuxRow() {
        String value = "\uD83D\uDC69\uD83C\uDFFD\u200D\uD83D\uDCBB";
        TerminalRow row = new TerminalRow(16, 0);
        int cursor = 0;
        for (int cp : value.codePoints().toArray()) {
            int width = WcWidth.width(cp);
            row.setChar(width == 0 ? cursor - 1 : cursor, cp, 0);
            cursor += width;
        }
        row.setChar(cursor, 'x', 0);
        int end = TerminalCluster.end(row.mText, 0, row.getSpaceUsed());
        assertEquals(value.length(), end);
        assertEquals(row.findStartOfColumn(cursor), end);
        assertEquals(cursor, TerminalCluster.columns(row.mText, 0, end));
        assertEquals('x', row.mText[end]);
    }
}
