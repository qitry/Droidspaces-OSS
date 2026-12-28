package com.termux.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.HardwareRenderer;
import android.graphics.PixelFormat;
import android.graphics.RenderNode;
import android.graphics.Typeface;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.test.platform.app.InstrumentationRegistry;

import com.droidspaces.app.R;
import com.droidspaces.app.ui.terminal.NoOpTerminalSessionClient;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalOutput;
import com.termux.terminal.TextStyle;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

public final class TerminalRendererTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final Typeface font = context.getResources().getFont(R.font.jetbrains_mono);
    private final TerminalOutput output = new TerminalOutput() {
        @Override public void write(byte[] data, int offset, int count) {}
        @Override public void titleChanged(String oldTitle, String newTitle) {}
        @Override public void onCopyTextToClipboard(String text) {}
        @Override public void onPasteTextFromClipboard() {}
        @Override public void onBell() {}
        @Override public void onColorsChanged() {}
    };

    private TerminalEmulator screen(TerminalRenderer renderer, int columns, int rows, String text) {
        TerminalEmulator emulator = new TerminalEmulator(output, columns, rows, renderer.mFontWidth,
            renderer.mFontLineSpacing, 2000, NoOpTerminalSessionClient.INSTANCE);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        emulator.append(bytes, bytes.length);
        return emulator;
    }

    private Bitmap render(TerminalRenderer renderer, TerminalEmulator emulator) {
        Bitmap image = Bitmap.createBitmap(renderer.mFontWidth * emulator.mColumns,
            renderer.mFontLineSpacing * emulator.mRows, Bitmap.Config.ARGB_8888);
        renderer.render(emulator, new Canvas(image), 0, -1, -1, -1, -1);
        return image;
    }

    @Test public void monoFontGetsNerdSymbolsWithoutOverridingAPatchedFont() {
        TerminalSymbols symbols = new TerminalSymbols(context);
        Paint probe = new Paint();
        for (int cp : new int[]{0xf120, 0xf0004}) {
            String glyph = new String(Character.toChars(cp));
            probe.setTypeface(symbols.resolve(cp, Typeface.MONOSPACE));
            assertTrue(probe.hasGlyph(glyph));
            assertEquals(font, symbols.resolve(cp, font));
            assertEquals(Typeface.MONOSPACE, symbols.resolve('a', Typeface.MONOSPACE));
        }
    }

    @Test public void hardwareRowsFollowScrollAndInPlaceChanges() throws InterruptedException {
        if (Build.VERSION.SDK_INT < 29) return;
        TerminalRenderer renderer = new TerminalRenderer(context, 23, font);
        int w = renderer.mFontWidth, h = renderer.mFontLineSpacing;
        TerminalEmulator emulator = screen(renderer, 16, 4,
            "\033[41m  \r\n\033[42m  \r\n\033[43m  \r\n\033[44m  \r\n\033[45m  ");
        RenderNode root = new RenderNode("scroll");
        root.setPosition(0, 0, 16 * w, 4 * h);
        try (ImageReader reader = ImageReader.newInstance(16 * w, 4 * h, PixelFormat.RGBA_8888, 2)) {
            // Presenting a frame can finish before ImageReader has queued it.
            Semaphore frames = new Semaphore(0);
            reader.setOnImageAvailableListener(r -> frames.release(), new Handler(Looper.getMainLooper()));
            HardwareRenderer gpu = new HardwareRenderer();
            try {
                gpu.setSurface(reader.getSurface());
                gpu.setContentRoot(root);
                for (int top : new int[]{0, -1, 0}) {
                    renderer.render(emulator, root.beginRecording(), top, -1, -1, -1, -1);
                    root.endRecording();
                    int result = gpu.createRenderRequest().setWaitForPresent(true).syncAndDraw();
                    assertTrue("No frame for top=" + top + ", draw result=" + result,
                        frames.tryAcquire(5, TimeUnit.SECONDS));
                    try (Image image = reader.acquireNextImage()) {
                        assertNotNull(image);
                        Image.Plane plane = image.getPlanes()[0];
                        for (int row = 0; row < 4; row++) {
                            int offset = (row * h + h / 2) * plane.getRowStride() + w / 2 * plane.getPixelStride();
                            int expected = emulator.mColors.mCurrentColors[2 + top + row];
                            for (int channel = 0; channel < 3; channel++) {
                                int value = plane.getBuffer().get(offset + channel) & 255;
                                assertEquals((expected >> (16 - channel * 8)) & 255, value, 1);
                            }
                        }
                    }
                    if (top == -1) emulator.mColors.mCurrentColors[3] = Color.CYAN;
                }
            } finally {
                gpu.destroy();
            }
        }
    }

    @Test public void mixedTextEndsExactlyAtTheNextColumn() {
        for (int size : new int[]{12, 23, 36, 53}) {
            TerminalRenderer renderer = new TerminalRenderer(context, size, font);
            int w = renderer.mFontWidth, h = renderer.mFontLineSpacing;
            for (String cluster : new String[]{"e\u0301", "\u4e2d", "\uf120", "\udb80\udc04",
                    "\ud83d\ude03", "\ud83d\udc69\u200d\ud83d\udcbb", "1\ufe0f\u20e3"}) {
                TerminalEmulator emulator = screen(renderer, 24, 4, cluster + "\033[48;2;16;32;48m \033[0m");
                Bitmap image = render(renderer, emulator);
                int marker = (emulator.getCursorCol() - 1) * w;
                int bg = emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND];
                int ink = 0;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < marker; x++) if (image.getPixel(x, y) != bg) ink++;
                    for (int x = marker; x < marker + w; x++) assertEquals(cluster, 0xff102030, image.getPixel(x, y));
                    assertEquals(emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_CURSOR], image.getPixel(marker + w, y));
                }
                assertTrue("Empty glyph: " + cluster, ink > 0);
            }
        }
    }

    @Test public void concealedEmojiPartsKeepTheirOwnBackground() {
        TerminalRenderer renderer = new TerminalRenderer(context, 24, font);
        int w = renderer.mFontWidth, h = renderer.mFontLineSpacing;
        String conceal = "\033[8;48;2;16;32;48m";
        TerminalEmulator emulator = screen(renderer, 12, 4,
            "\ud83c\uddfa" + conceal + "\ud83c\uddf8\033[0m\r\n"
            + "\ud83d\udc69\u200d" + conceal + "\ud83d\udcbb\033[0m");
        Bitmap image = render(renderer, emulator);
        for (int row = 0; row < 2; row++) {
            int partWidth = (row + 1) * w;
            for (int y = row * h; y < (row + 1) * h; y++) {
                for (int x = partWidth; x < 2 * partWidth; x++) {
                    assertEquals(0xff102030, image.getPixel(x, y));
                }
            }
        }
    }

    @Test public void terminalPreview() throws Exception {
        TerminalRenderer renderer = new TerminalRenderer(context, 30, null);
        String prompt = "\033[48;2;125;218;174;30m \uf120 debian \033[38;2;125;218;174;48;2;54;82;122m\ue0b0"
            + "\033[97m \uf07c ~/src \033[38;2;54;82;122;48;2;82;68;116m\ue0b0\033[97m \ue0a0 main "
            + "\033[0;38;2;82;68;116m\ue0b0\033[0m ";
        TerminalEmulator emulator = screen(renderer, 57, 12,
            "\r\n " + prompt + "git status -sb\r\n\r\n"
            + "  \033[1;36m## main\033[0m...origin/main\r\n"
            + "  \033[32mM\033[0m  \ue738 TerminalRenderer.java\r\n"
            + "  \033[32mM\033[0m  \uf031 symbols_nerd_font_mono.ttf\r\n\r\n"
            + "  \u250c\u2500\u252c\u2500\u2510  \u2581\u2582\u2583\u2584\u2585\u2586\u2587\u2588  \u2591\u2592\u2593\u2588  \ue0b6\u2588\ue0b4  \uf013  \uf121  \uf418  \uf0e7  \uf17c  \udb80\udc04\r\n"
            + "  \u2514\u2500\u2534\u2500\u2518  \u7ec8\u7aef\u6e32\u67d3  cafe\u0301  \ud83d\ude03 \ud83d\udc69\u200d\ud83d\udcbb \ud83c\uddfa\ud83c\uddf8 \u2764\ufe0f  \033[1mBold\033[0;3m Italic\033[0m\r\n"
            + "\033[3m%W  100%\033[0;44m \033[0m  \033[3m终端（只读），\033[0m  \033[1;3mBold Italic W\033[0;7m \033[0m"
            + "\033[54G\033[3m%XYW\033[0m\r\n " + prompt + "\033[3mVIEW");
        emulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND] = 0xff151921;
        Bitmap terminal = render(renderer, emulator);
        // Keep the small type at device resolution. Scaling the 30 px preview hides rasterization issues.
        int[] sizes = {12, 14, 18};
        int height = terminal.getHeight();
        TerminalRenderer[] previews = new TerminalRenderer[sizes.length];
        for (int i = 0; i < sizes.length; i++) {
            previews[i] = new TerminalRenderer(context, sizes[i], null);
            height += 4 * previews[i].mFontLineSpacing;
        }
        Bitmap image = Bitmap.createBitmap(terminal.getWidth(), height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawBitmap(terminal, 0, 0, null);
        canvas.translate(0, terminal.getHeight());
        for (TerminalRenderer small : previews) {
            int size = small.mTextSize;
            String sample = "终端渲染，检查配置。警告：磁盘空间不足！";
            TerminalEmulator paragraph = screen(small, 46, 4,
                "\033[?25l " + size + "  " + sample + "\r\n"
                + "     \033[1m" + sample + "\033[0m\r\n"
                + "     文件（只读）、目录【缓存】《说明》？\r\n"
                + "     \033[7m中文，标点。\033[0m  A\033[3m中文\033[0mB | \033[3mCPU 100%\033[0;7m \033[0m \uf120  \033[1;3m%W\033[0;7m \033[0m");
            int half = terminal.getWidth() / 2;
            for (int side = 0; side < 2; side++) {
                paragraph.mColors.mCurrentColors[TextStyle.COLOR_INDEX_FOREGROUND] = side == 0 ? Color.WHITE : Color.BLACK;
                paragraph.mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND] = side == 0 ? Color.BLACK : Color.WHITE;
                canvas.save();
                canvas.translate(side * half, 0);
                canvas.clipRect(0, 0, half, 4 * small.mFontLineSpacing);
                small.render(paragraph, canvas, 0, -1, -1, -1, -1);
                canvas.restore();
            }
            canvas.translate(0, 4 * small.mFontLineSpacing);
        }
        try (FileOutputStream out = new FileOutputStream(new File(context.getCacheDir(), "terminal.png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
        }
    }

    @Test public void selectionAndPaletteAreLive() {
        TerminalRenderer renderer = new TerminalRenderer(context, 20, font);
        TerminalEmulator emulator = screen(renderer, 12, 4, "    ");
        int[] colors = emulator.mColors.mCurrentColors;
        colors[TextStyle.COLOR_INDEX_FOREGROUND] = Color.CYAN;
        colors[TextStyle.COLOR_INDEX_BACKGROUND] = Color.BLACK;
        Bitmap image = render(renderer, emulator);
        int w = renderer.mFontWidth;
        renderer.render(emulator, new Canvas(image), 0, 0, 0, 1, 2);
        for (int x = 0; x < 4 * w; x++) {
            assertEquals(x >= w && x < 3 * w ? Color.CYAN : Color.BLACK, image.getPixel(x, 0));
        }
    }

    @Test public void recordHardwareRows() throws Exception {
        if (Build.VERSION.SDK_INT < 29) return;
        TerminalRenderer renderer = new TerminalRenderer(context, 18, font);
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < 32; i++) {
            if (i > 0) lines.append("\r\n");
            lines.append("\033[36m\uf07c\033[0m src/terminal/\u7ec8\u7aef \ue0b0 \u2500\u2500\u2500  ").append(i);
        }
        TerminalEmulator emulator = screen(renderer, 80, 32, lines.toString());
        RenderNode root = new RenderNode("terminal test");
        root.setPosition(0, 0, 80 * renderer.mFontWidth, 32 * renderer.mFontLineSpacing);
        long[] changed = new long[50], reused = new long[50];
        for (int i = -10; i < changed.length; i++) {
            for (int pass = 0; pass < 2; pass++) {
                // A palette change invalidates every row. Moving the selection changes only one.
                if (pass == 0) emulator.mColors.mCurrentColors[6] ^= 0x000001;
                long start = System.nanoTime();
                Canvas canvas = root.beginRecording();
                renderer.render(emulator, canvas, 0, 0, 0, pass, pass);
                root.endRecording();
                if (i >= 0) (pass == 0 ? changed : reused)[i] = System.nanoTime() - start;
            }
        }
        assertTrue(root.hasDisplayList());
        Arrays.sort(changed);
        Arrays.sort(reused);
        try (FileOutputStream out = new FileOutputStream(new File(context.getCacheDir(), "recording.txt"))) {
            String result = "Median CPU recording, 80x32, 50 samples: full=" + changed[25] + "ns one-row=" + reused[25] + "ns\n";
            out.write(result.getBytes(StandardCharsets.UTF_8));
        }
    }
}
