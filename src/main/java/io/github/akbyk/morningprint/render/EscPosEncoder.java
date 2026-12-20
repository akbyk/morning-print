package io.github.akbyk.morningprint.render;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

/**
 * Turns an image into ESC/POS bytes the TP80N understands.
 *
 * The image is sent as raster graphics (GS v 0) in horizontal bands, which works on practically
 * every ESC/POS printer and sidesteps code-page problems with Turkish characters entirely,
 * because the text is already drawn as pixels.
 */
public final class EscPosEncoder {

    private static final int ESC = 0x1B;
    private static final int GS = 0x1D;

    /** Rows per GS v 0 command. Small bands keep the printer's receive buffer happy. */
    private static final int BAND_HEIGHT = 128;

    private EscPosEncoder() {}

    /**
     * @param feedLines blank lines to feed after the image (0-255)
     * @param cut       whether to send a "feed to cutter and partial cut" command at the end
     */
    public static byte[] encode(BufferedImage image, int feedLines, boolean cut) {
        int width = image.getWidth();
        int height = image.getHeight();
        int bytesPerRow = (width + 7) / 8;

        ByteArrayOutputStream out = new ByteArrayOutputStream(bytesPerRow * height + 64);
        out.write(ESC);
        out.write('@'); // initialize printer

        for (int top = 0; top < height; top += BAND_HEIGHT) {
            int rows = Math.min(BAND_HEIGHT, height - top);
            // GS v 0 m xL xH yL yH
            out.write(GS);
            out.write('v');
            out.write('0');
            out.write(0); // normal density
            out.write(bytesPerRow & 0xFF);
            out.write((bytesPerRow >> 8) & 0xFF);
            out.write(rows & 0xFF);
            out.write((rows >> 8) & 0xFF);
            for (int y = top; y < top + rows; y++) {
                for (int byteX = 0; byteX < bytesPerRow; byteX++) {
                    int b = 0;
                    for (int bit = 0; bit < 8; bit++) {
                        int x = byteX * 8 + bit;
                        if (x < width && isBlack(image.getRGB(x, y))) {
                            b |= 0x80 >> bit; // MSB is the leftmost dot
                        }
                    }
                    out.write(b);
                }
            }
        }

        if (feedLines > 0) {
            out.write(ESC);
            out.write('d');
            out.write(Math.min(feedLines, 255));
        }
        if (cut) {
            // GS V 66 0: feed paper to the cutter position, then partial cut
            out.write(GS);
            out.write('V');
            out.write(66);
            out.write(0);
        }
        return out.toByteArray();
    }

    private static boolean isBlack(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000 < 128;
    }
}
