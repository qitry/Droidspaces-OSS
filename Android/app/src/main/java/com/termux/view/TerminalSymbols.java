package com.termux.view;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Paint;
import android.graphics.Typeface;

import com.droidspaces.app.R;

/** One resolver per terminal view, used on its drawing thread. */
public final class TerminalSymbols {
    private static final int CACHE_SIZE = 256;
    private final int[] codePoints = new int[CACHE_SIZE];
    private final Typeface[] faces = new Typeface[CACHE_SIZE];
    private final boolean[] useSymbols = new boolean[CACHE_SIZE];

    private final Resources resources;
    private final boolean preferSymbols;
    private final Paint probe = new Paint();
    private Typeface symbols;

    public TerminalSymbols(Context context) {
        this(context, false);
    }

    TerminalSymbols(Context context, boolean preferSymbols) {
        resources = context.getResources();
        this.preferSymbols = preferSymbols;
    }

    public Typeface resolve(int codePoint, Typeface primary) {
        // Leave emoji and standard Unicode symbols to the platform fallback chain.
        if (!(codePoint >= 0xE000 && codePoint <= 0xF533)
                && !(codePoint >= 0xF0001 && codePoint <= 0xF1AF0)) return primary;

        int slot = (codePoint ^ (codePoint >>> 8)) & (CACHE_SIZE - 1);
        if (codePoints[slot] != codePoint || faces[slot] != primary) {
            String glyph = new String(Character.toChars(codePoint));
            probe.setTypeface(primary);
            // hasGlyph also searches the device's private-use characters. For the
            // default terminal face, prefer Nerd Fonts over vendor-specific glyphs.
            boolean trySymbols = preferSymbols || !probe.hasGlyph(glyph);
            if (trySymbols) {
                if (symbols == null) symbols = resources.getFont(R.font.symbols_nerd_font_mono);
                probe.setTypeface(symbols);
            }
            useSymbols[slot] = trySymbols && probe.hasGlyph(glyph);
            codePoints[slot] = codePoint;
            faces[slot] = primary;
        }
        return useSymbols[slot] ? symbols : primary;
    }
}
