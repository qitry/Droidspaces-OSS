package com.termux.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;

import com.termux.terminal.TerminalBuffer;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalRow;
import com.termux.terminal.TextStyle;
import com.termux.terminal.WcWidth;

/** Terminal cells, cursor and selection share the same integer pixel grid. */
public final class TerminalRenderer {
    final int mTextSize, mFontWidth, mFontLineSpacing;
    final Typeface mTypeface;
    private final int baseline;
    private final Paint[] faces = new Paint[4];
    private final boolean[] canBatch = new boolean[4];
    private final Paint[] cjk = new Paint[4];
    private final int cjkBaseline;
    private final Paint fallback = new Paint();
    private final Paint fill = new Paint(0);
    private final Rect bounds = new Rect();
    private final int[] glyphKeys = new int[512];
    private final Rect[] glyphBounds = new Rect[glyphKeys.length];
    private final CellGraphics graphics = new CellGraphics();
    private final TerminalSymbols symbols;
    private TerminalRowCache cache;
    private int[] palette;
    private int columns;
    private boolean reverse;

    public TerminalRenderer(Context context, int textSize, Typeface typeface) {
        mTypeface = typeface == null ? Typeface.MONOSPACE : typeface;
        mTextSize = textSize;
        symbols = new TerminalSymbols(context);
        for (int style = 0; style < faces.length; style++) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            paint.setTypeface(style == 0 ? mTypeface : Typeface.create(mTypeface, style));
            paint.setTextSize(textSize);
            paint.setHinting(Paint.HINTING_ON);
            // A programming ligature or kerning pair must not move later columns.
            paint.setFontFeatureSettings("'liga' 0, 'calt' 0, 'kern' 0");
            faces[style] = paint;
        }
        Paint.FontMetricsInt fm = faces[0].getFontMetricsInt();
        mFontLineSpacing = Math.max(1, fm.descent - fm.ascent + fm.leading);
        baseline = (mFontLineSpacing - fm.descent - fm.ascent) / 2;
        mFontWidth = Math.max(1, Math.round(faces[0].measureText("M")));

        // Two JetBrains Mono cells span 1.2 em. Give those pixels to the CJK
        // rasterizer before hinting, without stretching wider imported fonts.
        int available = Math.min(2 * mFontWidth, mFontLineSpacing - 1);
        int em = Math.max(1, Math.min(available, Math.round(textSize * 1.2f)));
        for (int style = 0; style < cjk.length; style++) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextLocales(context.getResources().getConfiguration().getLocales());
            paint.setTypeface(mTypeface);
            paint.setTextSize(em);
            paint.setHinting(Paint.HINTING_ON);
            paint.setTextAlign(Paint.Align.CENTER);
            if ((style & Typeface.ITALIC) != 0) {
                // Leave room for the slant at both edges of the double cell.
                paint.setTextSkewX(-0.12f);
                paint.setTextScaleX(0.9f);
            }
            if ((style & Typeface.BOLD) != 0) {
                // Android often synthesizes bold from the only CJK face. A full
                // synthetic stroke closes the gaps between adjacent horizontals.
                paint.setStyle(Paint.Style.FILL_AND_STROKE);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(em / 60f);
            }
            cjk[style] = paint;
        }
        cjk[0].getTextBounds("国", 0, 1, bounds);
        cjkBaseline = Math.round(mFontLineSpacing * 0.5f - bounds.exactCenterY());

        char[] ascii = new char[95];
        for (int i = 0; i < ascii.length; i++) ascii[i] = (char) (32 + i);
        float[] advances = new float[ascii.length];
        for (int style = 0; style < faces.length; style++) {
            Paint paint = faces[style];
            paint.getTextWidths(ascii, 0, ascii.length, advances);
            boolean mono = advances[0] > 0;
            for (float advance : advances) mono &= Math.abs(advance - advances[0]) < 0.01f;
            if (mono) {
                paint.setTextScaleX(mFontWidth / advances[0]);
                canBatch[style] = true;
            }
        }
        // Keep emoji shaping enabled and use the platform's color font chain.
        fallback.setFlags(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        fallback.setTextSize(textSize);
    }

    public float getFontWidth() { return mFontWidth; }
    public int getFontLineSpacing() { return mFontLineSpacing; }

    public void render(TerminalEmulator emulator, Canvas canvas, int topRow,
                       int selectionY1, int selectionY2, int selectionX1, int selectionX2) {
        TerminalBuffer screen = emulator.getScreen();
        palette = emulator.mColors.mCurrentColors;
        reverse = emulator.isReverseVideo();
        columns = emulator.mColumns;
        int rows = emulator.mRows;
        int cursorRow = emulator.getCursorRow();
        int cursorCol = emulator.shouldCursorBeVisible() ? emulator.getCursorCol() : -1;
        int cursorStyle = emulator.getCursorStyle();
        canvas.drawColor(defaultBackground());
        boolean hardware = Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated()
            && rows <= 512 && (long) rows * columns <= 128 * 1024;
        if (hardware) {
            if (cache == null || !cache.matches(rows, columns)) {
                cache = new TerminalRowCache(rows, columns, mFontWidth, mFontLineSpacing);
            }
            cache.beginFrame(palette, reverse, screen.externalToInternalRow(topRow));
        }
        for (int index = 0; index < rows; index++) {
            int row = topRow + index;
            int cursor = row == cursorRow ? cursorCol : -1;
            int start = -1, end = -1;
            if (selectionX1 >= 0 && row >= selectionY1 && row <= selectionY2) {
                start = row == selectionY1 ? selectionX1 : 0;
                end = row == selectionY2 ? selectionX2 : columns - 1;
            }
            TerminalRow line = screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row));
            if (hardware) cache.draw(canvas, this, line, index, cursor, cursorStyle, start, end);
            else drawRow(canvas, line, index * mFontLineSpacing, cursor, cursorStyle, start, end);
        }
    }

    private int defaultBackground() {
        return palette[reverse ? TextStyle.COLOR_INDEX_FOREGROUND : TextStyle.COLOR_INDEX_BACKGROUND];
    }

    void drawRow(Canvas canvas, TerminalRow line, int y, int cursor, int shape, int selStart, int selEnd) {
        char[] text = line.mText;
        int limit = line.getSpaceUsed();
        int column = 0;
        for (int i = 0; i < limit && column < columns;) {
            long style = line.getStyle(column);
            int effect = TextStyle.decodeEffect(style);
            boolean bold = (effect & (TextStyle.CHARACTER_ATTRIBUTE_BOLD | TextStyle.CHARACTER_ATTRIBUTE_BLINK)) != 0;
            int face = (bold ? Typeface.BOLD : 0) | ((effect & TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0 ? Typeface.ITALIC : 0);
            int next, width;
            boolean ascii = canBatch[face] && simple(text, i, limit);
            if (ascii) {
                // Split at color, selection and cursor boundaries without measuring each character.
                int stop = columns;
                if (cursor >= column) stop = Math.min(stop, cursor == column ? cursor + 1 : cursor);
                if (selStart > column) stop = Math.min(stop, selStart);
                else if (selEnd >= column) stop = Math.min(stop, selEnd + 1);
                width = 1;
                while (column + width < stop && i + width < limit && simple(text, i + width, limit)
                        && line.getStyle(column + width) == style) width++;
                next = i + width;
            } else {
                next = TerminalCluster.end(line, i, column);
                width = Math.min(columns - column, TerminalCluster.columns(text, i, next));
                if (width == 0) { i = next; continue; }
            }
            boolean selected = selStart >= 0 && column <= selEnd && column + width > selStart;
            boolean underCursor = column <= cursor && cursor < column + width;
            int fg = TextStyle.decodeForeColor(style);
            int bg = TextStyle.decodeBackColor(style);
            if (fg >= 0) fg = palette[bold && fg < 8 ? fg + 8 : fg];
            if (bg >= 0) bg = palette[bg];
            if (reverse ^ selected ^ ((effect & TextStyle.CHARACTER_ATTRIBUTE_INVERSE) != 0)) {
                int swap = fg; fg = bg; bg = swap;
            }
            int left = column * mFontWidth, right = (column + width) * mFontWidth;
            int bottom = y + mFontLineSpacing;
            if (underCursor && shape == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
                int cursorColor = palette[TextStyle.COLOR_INDEX_CURSOR];
                fg = bg == cursorColor ? fg : bg;
                bg = cursorColor;
            }
            if (bg != defaultBackground()) rect(canvas, left, y, right, bottom, bg);
            if ((effect & TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE) == 0) {
                if ((effect & TextStyle.CHARACTER_ATTRIBUTE_DIM) != 0) {
                    fg = 0xff000000 | (((fg >> 16) & 255) * 2 / 3 << 16)
                        | (((fg >> 8) & 255) * 2 / 3 << 8) | (fg & 255) * 2 / 3;
                }
                if (ascii) {
                    int last = next;
                    while (last > i && text[last - 1] == ' ') last--;
                    if (last > i) {
                        Paint paint = faces[face];
                        paint.setColor(fg);
                        canvas.drawTextRun(text, i, last - i, i, last - i, left, y + baseline, false, paint);
                    }
                } else if (next - i != 1 || !graphics.draw(canvas, text[i], left, y, right, bottom, fg)) {
                    drawCluster(canvas, text, i, next, left, y, right, bottom, face, fg);
                }
                int thickness = Math.max(1, mTextSize / 14);
                if ((effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) != 0) {
                    int at = Math.min(bottom - thickness, y + baseline + thickness);
                    rect(canvas, left, at, right, at + thickness, fg);
                }
                if ((effect & TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0) {
                    int at = (y + bottom) / 2;
                    rect(canvas, left, at, right, at + thickness, fg);
                }
            }
            if (underCursor && shape != TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK) {
                int stroke = Math.max(1, mFontWidth / 5);
                boolean bar = shape == TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR;
                rect(canvas, left, bar ? y : bottom - stroke, bar ? left + stroke : right, bottom,
                    palette[TextStyle.COLOR_INDEX_CURSOR]);
            }
            column += width;
            i = next;
        }
    }

    private static boolean simple(char[] text, int i, int limit) {
        // A following combining mark or variation selector must stay with its ASCII base.
        if (text[i] < ' ' || text[i] > '~') return false;
        return i + 1 == limit || text[i + 1] < 0x300 || WcWidth.width(Character.codePointAt(text, i + 1, limit)) > 0;
    }

    private void drawCluster(Canvas canvas, char[] text, int start, int end, int left, int top,
                             int right, int bottom, int face, int color) {
        int cp = Character.codePointAt(text, start, end);
        boolean emoji = TerminalCluster.isEmoji(text, start, end);
        if (!emoji && right - left == 2 * mFontWidth && isCjk(cp)) {
            // Center the advance, not the ink: （ and ） have opposite bearings,
            // and ， and 。 sit towards the preceding ideograph in Simplified Chinese.
            Paint paint = cjk[face];
            // JetBrains Mono maps fullwidth braces to its single-column braces.
            paint.setTypeface(cp == 0xff5b || cp == 0xff5d ? Typeface.DEFAULT : mTypeface);
            paint.setColor(color);
            int save = canvas.save();
            canvas.clipRect(left, top, right, bottom);
            int shift = Math.round(paint.getTextSkewX() * (cjkBaseline - mFontLineSpacing * 0.5f));
            canvas.drawTextRun(text, start, end - start, start, end - start,
                left + mFontWidth + shift, top + cjkBaseline, false, paint);
            canvas.restoreToCount(save);
            return;
        }
        Typeface primary = faces[face].getTypeface();
        Typeface resolved = emoji ? Typeface.DEFAULT : symbols.resolve(cp, primary);
        boolean icon = cp >= 0xe000 && cp <= 0xf8ff || cp >= 0xf0000 && cp <= 0x10fffd;
        Paint paint = fallback;
        paint.setTypeface(resolved);
        paint.setColor(color);
        int count = end - start;
        // Repeated single glyphs are common in TUI menus. Never key a sequence by its base.
        if (count == Character.charCount(cp)) {
            int key = (cp << 2) | face;
            int slot = (cp ^ (cp >>> 9) ^ face) & (glyphKeys.length - 1);
            if (glyphBounds[slot] == null) glyphBounds[slot] = new Rect();
            if (glyphKeys[slot] != key) {
                paint.getTextBounds(text, start, count, glyphBounds[slot]);
                glyphKeys[slot] = key;
            }
            bounds.set(glyphBounds[slot]);
        } else {
            paint.getTextBounds(text, start, count, bounds);
        }
        if (bounds.isEmpty()) return;
        // Icons and emoji can have very different advances from their terminal width.
        float scale = Math.min(1f, Math.min((float) (right - left) / bounds.width(),
                (float) mFontLineSpacing / bounds.height()));
        float x = (left + right) * 0.5f - bounds.exactCenterX() * scale;
        float y = emoji || icon ? (top + bottom) * 0.5f - bounds.exactCenterY() * scale
            : Math.max(top - bounds.top * scale, Math.min(top + baseline, bottom - bounds.bottom * scale));
        int save = canvas.save();
        canvas.clipRect(left, top, right, bottom);
        canvas.translate(Math.round(x), Math.round(y));
        if (scale < 1f) canvas.scale(scale, scale);
        canvas.drawTextRun(text, start, count, start, count, 0, 0, false, paint);
        canvas.restoreToCount(save);
    }

    private static boolean isCjk(int cp) {
        return cp >= 0x2e80 && cp <= 0x9fff || cp >= 0xf900 && cp <= 0xfaff
            || cp >= 0xfe10 && cp <= 0xfe6b || cp >= 0xff01 && cp <= 0xffe6
            || cp >= 0x20000 && cp <= 0x3fffd;
    }

    private void rect(Canvas canvas, int left, int top, int right, int bottom, int color) {
        fill.setColor(color);
        canvas.drawRect(left, top, right, bottom, fill);
    }
}
