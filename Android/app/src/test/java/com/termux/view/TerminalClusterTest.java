package com.termux.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.termux.terminal.TerminalRow;
import com.termux.terminal.WcWidth;

import org.junit.Test;

public final class TerminalClusterTest {
    private static TerminalRow row(String value) {
        TerminalRow row = new TerminalRow(value.codePoints().map(WcWidth::width).sum(), 0);
        int column = 0;
        for (int cp : value.codePoints().toArray()) {
            int width = WcWidth.width(cp);
            row.setChar(width == 0 ? column - 1 : column, cp, 0);
            column += width;
        }
        return row;
    }

    @Test public void selectionSnapsToWholeClustersAndContinuesPastCombiningMarks() {
        TerminalRow row = row("e\u0301\u4e2d\ud83d\udc69\u200d\ud83d\udcbbxy");
        assertEquals(1, TerminalCluster.selectionEdge(row, 2, false));
        assertEquals(2, TerminalCluster.selectionEdge(row, 1, true));
        assertEquals(3, TerminalCluster.selectionEdge(row, 5, false));
        assertEquals(6, TerminalCluster.selectionEdge(row, 4, true));
        assertEquals(7, TerminalCluster.selectionEdge(row, 7, false));
        assertEquals(8, TerminalCluster.selectionEdge(row, 90, true));
    }

    @Test public void combiningMarksStayWithBase() {
        TerminalRow row = row("e\u0301x");
        assertEquals(2, TerminalCluster.end(row, 0, 0));
        assertEquals(1, TerminalCluster.columns(row.mText, 0, 2));
    }

    @Test public void variationSelectorAndKeycapStayTogether() {
        TerminalRow row = row("1\uFE0F\u20E3x");
        int end = TerminalCluster.end(row, 0, 0);
        assertEquals(3, end);
        assertEquals(1, TerminalCluster.columns(row.mText, 0, end));
        assertTrue(TerminalCluster.isEmoji(row.mText, 0, end));
    }

    @Test public void flagsAreOneTerminalCluster() {
        TerminalRow row = row("\uD83C\uDDFA\uD83C\uDDF8\uD83C\uDDE8\uD83C\uDDE6");
        int end = TerminalCluster.end(row, 0, 0);
        assertEquals(4, end);
        assertEquals(2, TerminalCluster.columns(row.mText, 0, end));
        assertEquals(8, TerminalCluster.end(row, end, 2));
    }

    @Test public void selectionStopsAtStyleChangesInsideEmoji() {
        TerminalRow row = row("\uD83C\uDDFA\uD83C\uDDF8\uD83D\uDC69\u200D\uD83D\uDCBB");
        row.setChar(1, 0x1F1F8, 1);
        row.setChar(4, 0x1F4BB, 1);
        assertEquals(0, TerminalCluster.selectionEdge(row, 0, true));
        assertEquals(1, TerminalCluster.selectionEdge(row, 1, false));
        assertEquals(3, TerminalCluster.selectionEdge(row, 2, true));
        assertEquals(4, TerminalCluster.selectionEdge(row, 5, false));
    }

    @Test public void zwjEmojiIsOneCluster() {
        TerminalRow row = row("\uD83D\uDC69\u200D\uD83D\uDCBBx");
        int end = TerminalCluster.end(row, 0, 0);
        assertEquals(5, end);
        assertEquals(4, TerminalCluster.columns(row.mText, 0, end));
        assertTrue(TerminalCluster.isEmoji(row.mText, 0, end));
    }

    @Test public void adjacentTextAndJoinersDoNotEatTheNextCell() {
        TerminalRow row = row("ab\u200D>\u4E2D\uD83D\uDE00\uD83D\uDE00");
        assertEquals(1, TerminalCluster.end(row, 0, 0));
        assertEquals(3, TerminalCluster.end(row, 1, 1));
        assertEquals(4, TerminalCluster.end(row, 3, 2));
        assertEquals(5, TerminalCluster.end(row, 4, 3));
        assertEquals(7, TerminalCluster.end(row, 5, 5));
        assertFalse(TerminalCluster.isEmoji(row.mText, 1, 3));
        assertFalse(TerminalCluster.isEmoji(row.mText, 4, 5));
        assertTrue(TerminalCluster.isEmoji(row.mText, 5, 7));
    }

    @Test public void partialSurrogateNeverReadsSpareCapacity() {
        TerminalRow row = new TerminalRow(6, 0);
        row.mText[5] = '\uD83D';
        row.mText[6] = '\uDE00';
        assertEquals(6, TerminalCluster.end(row, 5, 5));
    }

    @Test public void presentationSelectorsOverrideTheDefault() {
        char[] text = "\u2764\u2764\uFE0F\u2615\uFE0E".toCharArray();
        assertFalse(TerminalCluster.isEmoji(text, 0, 1));
        assertTrue(TerminalCluster.isEmoji(text, 1, 3));
        assertFalse(TerminalCluster.isEmoji(text, 3, 5));
    }

    @Test public void shapeDoesNotMoveTheNextCellInATermuxRow() {
        String value = "\uD83D\uDC69\uD83C\uDFFD\u200D\uD83D\uDCBB";
        TerminalRow row = row(value + "x");
        int cursor = value.codePoints().map(WcWidth::width).sum();
        int end = TerminalCluster.end(row, 0, 0);
        assertEquals(value.length(), end);
        assertEquals(row.findStartOfColumn(cursor), end);
        assertEquals(cursor, TerminalCluster.columns(row.mText, 0, end));
        assertEquals('x', row.mText[end]);
    }
}
