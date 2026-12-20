package io.github.akbyk.morningprint.render;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.oned.Code128Writer;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Map;

/** Crisp black-and-white QR codes and barcodes, sized in whole dots so every bar prints sharply. */
public final class QrImages {

    private QrImages() {}

    /**
     * @param modulePx dots per QR square; shrinks automatically if the code wouldn't fit maxWidth
     */
    public static BufferedImage qr(String content, int modulePx, int maxWidth) {
        BitMatrix m;
        try {
            m = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, Map.of(
                    EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                    EncodeHintType.CHARACTER_SET, "UTF-8",
                    EncodeHintType.MARGIN, 0));
        } catch (WriterException e) {
            throw new IllegalArgumentException("That's too long for a QR code", e);
        }
        int modules = m.getWidth();
        int px = Math.max(1, Math.min(modulePx, maxWidth / modules));
        int size = modules * px;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        int black = Color.BLACK.getRGB(), white = Color.WHITE.getRGB();
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                img.setRGB(x, y, m.get(x / px, y / px) ? black : white);
            }
        }
        return img;
    }

    /** A Code 128 barcode (what tickets and parcels use), moduleWidth dots per bar unit. */
    public static BufferedImage barcode(String content, int moduleWidth, int height, int maxWidth) {
        BitMatrix m = new Code128Writer().encode(content, BarcodeFormat.CODE_128, 0, 1, Map.of(EncodeHintType.MARGIN, 0));
        int px = Math.max(1, Math.min(moduleWidth, maxWidth / m.getWidth()));
        BufferedImage img = new BufferedImage(m.getWidth() * px, height, BufferedImage.TYPE_INT_RGB);
        int black = Color.BLACK.getRGB(), white = Color.WHITE.getRGB();
        for (int x = 0; x < img.getWidth(); x++) {
            int color = m.get(x / px, 0) ? black : white;
            for (int y = 0; y < height; y++) img.setRGB(x, y, color);
        }
        return img;
    }
}
