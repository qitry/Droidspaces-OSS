package com.termux.view;

import android.graphics.Canvas;
import android.graphics.RenderNode;

import androidx.annotation.RequiresApi;

import com.termux.terminal.TerminalRow;

import java.util.Arrays;

/** Retain drawing commands, not bitmaps. A cursor blink normally changes just one row. */
@RequiresApi(29)
final class TerminalRowCache {
    private final Row[] rows;
    private final int columns;
    private int[] colors;
    private boolean reversed;

    TerminalRowCache(int count, int columns, int cellWidth, int height) {
        this.columns = columns;
        rows = new Row[count];
        for (int i = 0; i < count; i++) {
            rows[i] = new Row(columns);
            rows[i].node.setPosition(0, i * height, columns * cellWidth, (i + 1) * height);
        }
    }

    boolean matches(int count, int columns) {
        return rows.length == count && this.columns == columns;
    }

    void beginFrame(int[] palette, boolean reverse) {
        if (reverse != reversed || !Arrays.equals(colors, palette)) {
            colors = palette.clone();
            reversed = reverse;
            for (Row row : rows) row.node.discardDisplayList();
        }
    }

    void draw(Canvas canvas, TerminalRenderer renderer, TerminalRow line, int index,
              int cursor, int shape, int start, int end) {
        Row row = rows[index];
        if (!row.matches(line, cursor, shape, start, end)) {
            Canvas recording = row.node.beginRecording();
            try {
                renderer.drawRow(recording, line, 0, cursor, shape, start, end);
            } finally {
                row.node.endRecording();
            }
            row.cursor = cursor;
            row.shape = shape;
            row.start = start;
            row.end = end;
            row.used = line.getSpaceUsed();
            if (row.text.length < row.used) row.text = new char[row.used];
            System.arraycopy(line.mText, 0, row.text, 0, row.used);
            for (int i = 0; i < columns; i++) row.styles[i] = line.getStyle(i);
        }
        canvas.drawRenderNode(row.node);
    }

    private static final class Row {
        final RenderNode node = new RenderNode("Terminal row");
        final long[] styles;
        char[] text;
        int used, cursor, shape, start, end;

        Row(int columns) {
            styles = new long[columns];
            text = new char[columns];
        }

        // Termux mutates and recycles TerminalRow instances in place, including on scroll.
        boolean matches(TerminalRow line, int x, int style, int from, int to) {
            if (!node.hasDisplayList() || used != line.getSpaceUsed() || x != cursor ||
                (x >= 0 && shape != style) || start != from || end != to) return false;
            for (int i = 0; i < used; i++) if (text[i] != line.mText[i]) return false;
            for (int i = 0; i < styles.length; i++) if (styles[i] != line.getStyle(i)) return false;
            return true;
        }
    }
}
