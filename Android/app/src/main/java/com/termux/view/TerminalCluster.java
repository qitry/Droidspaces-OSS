package com.termux.view;

import com.termux.terminal.WcWidth;

/** UTF-16 shaping boundaries for a Termux row, independent of the cursor's cell advance. */
public final class TerminalCluster {
    private static final int ZWJ = 0x200D;
    private static final int TEXT_SELECTOR = 0xFE0E;
    private static final int EMOJI_SELECTOR = 0xFE0F;
    private static final int KEYCAP = 0x20E3;

    private TerminalCluster() {}

    /** The end of the first cluster within [start, limit), never reading spare row capacity. */
    public static int end(char[] text, int start, int limit) {
        if (start >= limit) return start;
        int base = Character.codePointAt(text, start, limit);
        int i = start + Character.charCount(base);
        if (i == limit || text[i] < 0x300) return i;

        if (regionalIndicator(base) && regionalIndicator(Character.codePointAt(text, i, limit))) {
            i += 2;
        }
        while (i < limit && text[i] >= 0x300) {
            int cp = Character.codePointAt(text, i, limit);
            if (cp == ZWJ) {
                // A trailing joiner belongs to the base, but must not swallow the next prompt.
                if (++i == limit || !pictograph(base)) break;
                int next = Character.codePointAt(text, i, limit);
                if (!pictograph(next)) break;
                base = next;
                i += Character.charCount(next);
                continue;
            }
            if (WcWidth.width(cp) != 0 && !(modifier(cp) && pictograph(base)) &&
                !(base == 0x1F3F4 && cp >= 0xE0020 && cp <= 0xE007F)) break;
            i += Character.charCount(cp);
        }
        return i;
    }

    /** Termux 0.118.3 advances per code point, even within a single shaped emoji. */
    public static int columns(char[] text, int start, int end) {
        int cells = 0;
        for (int i = start; i < end;) {
            int cp = Character.codePointAt(text, i, end);
            cells += WcWidth.width(cp);
            i += Character.charCount(cp);
        }
        return cells;
    }

    /** Both endpoints in TerminalBuffer.getSelectedText are inclusive. */
    public static int selectionEdge(char[] text, int limit, int target, boolean right) {
        int column = 0;
        for (int i = 0; i < limit;) {
            int next = end(text, i, limit);
            int width = columns(text, i, next);
            if (column + width > target) return right ? column + width - 1 : column;
            column += width;
            i = next;
        }
        return Math.max(0, column - 1);
    }

    public static boolean isEmoji(char[] text, int start, int end) {
        if (start >= end) return false;
        int base = Character.codePointAt(text, start, end);
        int i = start + Character.charCount(base);
        if (i < end) {
            if (text[i] == TEXT_SELECTOR) return false;
            if (text[i] == EMOJI_SELECTOR || text[i] == KEYCAP) return true;
            int next = Character.codePointAt(text, i, end);
            if (pictograph(base) && (modifier(next) || next == ZWJ)) return true;
        }
        // Keep unqualified text symbols such as hearts, arrows and check marks in the user's font.
        return regionalIndicator(base) || (pictograph(base) && WcWidth.width(base) == 2);
    }

    private static boolean regionalIndicator(int cp) {
        return cp >= 0x1F1E6 && cp <= 0x1F1FF;
    }

    private static boolean modifier(int cp) {
        return cp >= 0x1F3FB && cp <= 0x1F3FF;
    }

    private static boolean pictograph(int cp) {
        return (cp >= 0x1F300 && cp <= 0x1FAFF) || (cp >= 0x1F000 && cp <= 0x1F1E5) ||
            (cp >= 0x2300 && cp <= 0x2BFF && cp != 0x2329 && cp != 0x232A) ||
            cp == 0x1F201 || cp == 0x1F21A || cp == 0x1F22F ||
            (cp >= 0x1F232 && cp <= 0x1F236) || (cp >= 0x1F238 && cp <= 0x1F23A) ||
            cp == 0x1F250 || cp == 0x1F251;
    }
}
