package io.github.akbyk.morningprint.render;

import java.awt.Font;
import java.awt.FontFormatException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * Loads the bundled fonts from the classpath. Bundling them (instead of relying on system fonts)
 * means the printout looks the same on your laptop, in Docker and on a cloud host, and Turkish
 * characters (ç ğ ı İ ö ş ü) always render.
 *
 * Fira Sans and Crimson Text are licensed under the SIL Open Font License (see resources/fonts).
 */
public final class Fonts {

    private final Font masthead;
    private final Font regular;
    private final Font italic;
    private final Font bold;
    private final Font black;

    private static volatile Fonts shared;

    /** One shared instance, so each print doesn't reload the font files. */
    public static Fonts shared() {
        Fonts f = shared;
        if (f == null) {
            synchronized (Fonts.class) {
                if (shared == null) shared = new Fonts();
                f = shared;
            }
        }
        return f;
    }

    public Fonts() {
        masthead = load("/fonts/CrimsonText-Bold.ttf");
        regular = load("/fonts/FiraSans-Regular.ttf");
        italic = load("/fonts/FiraSans-Italic.ttf");
        bold = load("/fonts/FiraSans-Bold.ttf");
        black = load("/fonts/FiraSans-Black.ttf");
    }

    public Font masthead(float size) { return masthead.deriveFont(size); }
    public Font regular(float size) { return regular.deriveFont(size); }
    public Font italic(float size) { return italic.deriveFont(size); }
    public Font bold(float size) { return bold.deriveFont(size); }
    public Font black(float size) { return black.deriveFont(size); }

    private static Font load(String path) {
        try (InputStream in = Fonts.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Font not found on classpath: " + path);
            }
            return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (FontFormatException e) {
            throw new IllegalStateException("Bad font file " + path, e);
        }
    }
}
