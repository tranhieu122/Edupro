package com.hieu.edurepo.assistant.retrieval;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

/**
 * Tier 3 Conservative CPU Image Preprocessing for local Tesseract OCR.
 *
 * <p>Applies grayscale conversion, bounded safe resizing, percentile contrast enhancement,
 * isolated-speckle noise suppression, mild projection-profile deskewing, and selective adaptive
 * thresholding only when contrast is low — preserving Vietnamese diacritics and mathematical formulas.
 */
public final class HybridOcrPreprocessor {

    private static final int MAX_DIMENSION_PX = 3200;

    private HybridOcrPreprocessor() {}

    /**
     * Computes a safe rendering DPI (targeting {@code targetDpi}, e.g. 300 DPI) while capping
     * the rendered page dimensions so oversized PDFs never trigger heap OOM.
     */
    public static float computeSafeDpi(double pageWidthPt, double pageHeightPt, int targetDpi) {
        int desired = Math.max(150, Math.min(350, targetDpi));
        double maxPt = Math.max(Math.max(1.0, pageWidthPt), Math.max(1.0, pageHeightPt));
        double projectedPx = (maxPt / 72.0) * desired;
        if (projectedPx <= MAX_DIMENSION_PX) {
            return desired;
        }
        float capped = (float) Math.floor((MAX_DIMENSION_PX * 72.0) / maxPt);
        return Math.max(120.0f, Math.min(desired, capped));
    }

    /**
     * Runs conservative preprocessing on a rendered page image and returns a clean grayscale
     * {@link BufferedImage} ready for Tesseract OCR.
     */
    public static BufferedImage preprocess(BufferedImage input) {
        if (input == null) {
            throw new IllegalArgumentException("Input image must not be null");
        }
        BufferedImage gray = toGrayscaleAndResize(input);
        ContrastStats stats = stretchContrast(gray);
        removeIsolatedSpeckles(gray);
        BufferedImage deskewed = deskewIfNeeded(gray);
        if (deskewed != gray) {
            gray.flush();
            gray = deskewed;
        }
        // Only apply adaptive thresholding on genuinely low-contrast / unevenly lit scans;
        // clean high-contrast pages keep grayscale anti-aliasing so thin Vietnamese diacritics stay intact.
        if (stats.dynamicRange() < 110 || stats.meanLuma() < 165) {
            applyConservativeAdaptiveThreshold(gray);
        }
        return gray;
    }

    private static BufferedImage toGrayscaleAndResize(BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        double scale = 1.0;
        int maxSide = Math.max(w, h);
        if (maxSide > MAX_DIMENSION_PX) {
            scale = (double) MAX_DIMENSION_PX / maxSide;
        }
        int dstW = Math.max(1, (int) Math.round(w * scale));
        int dstH = Math.max(1, (int) Math.round(h * scale));
        if (src.getType() == BufferedImage.TYPE_BYTE_GRAY && dstW == w && dstH == h) {
            BufferedImage copy = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
            Graphics2D g = copy.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.dispose();
            return copy;
        }
        BufferedImage dst = new BufferedImage(dstW, dstH, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = dst.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, dstW, dstH);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, dstW, dstH, null);
        g.dispose();
        return dst;
    }

    private record ContrastStats(int lowP, int highP, int dynamicRange, double meanLuma) {}

    /** Percentile [2%..98%] linear contrast stretch to recover faded scans without clipping strokes. */
    private static ContrastStats stretchContrast(BufferedImage gray) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        int[] hist = new int[256];
        long sum = 0;
        var raster = gray.getRaster();
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            raster.getSamples(0, y, w, 1, 0, row);
            for (int x = 0; x < w; x++) {
                int v = row[x] & 0xFF;
                hist[v]++;
                sum += v;
            }
        }
        int total = w * h;
        double mean = (double) sum / Math.max(1, total);
        int lowTarget = (int) (total * 0.015);
        int highTarget = (int) (total * 0.985);
        int acc = 0, lowP = 0, highP = 255;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc >= lowTarget) {
                lowP = i;
                break;
            }
        }
        acc = 0;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc >= highTarget) {
                highP = i;
                break;
            }
        }
        int range = Math.max(1, highP - lowP);
        if (range < 235 && range >= 20) {
            int[] lut = new int[256];
            for (int i = 0; i < 256; i++) {
                int stretched = (int) Math.round(((i - lowP) * 255.0) / range);
                lut[i] = Math.max(0, Math.min(255, stretched));
            }
            for (int y = 0; y < h; y++) {
                raster.getSamples(0, y, w, 1, 0, row);
                for (int x = 0; x < w; x++) {
                    row[x] = lut[row[x] & 0xFF];
                }
                raster.setSamples(0, y, w, 1, 0, row);
            }
        }
        return new ContrastStats(lowP, highP, range, mean);
    }

    /**
     * Gentle isolated-pixel noise filter: removes ONLY 1x1 isolated dark speckles surrounded by
     * 8 bright neighbors (never erodes thin Vietnamese accents, punctuation, or math symbols).
     */
    private static void removeIsolatedSpeckles(BufferedImage gray) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        if (w < 4 || h < 4) return;
        var raster = gray.getRaster();
        int[] prev = new int[w];
        int[] curr = new int[w];
        int[] next = new int[w];
        raster.getSamples(0, 0, w, 1, 0, prev);
        raster.getSamples(0, 1, w, 1, 0, curr);
        for (int y = 1; y < h - 1; y++) {
            raster.getSamples(0, y + 1, w, 1, 0, next);
            boolean modified = false;
            for (int x = 1; x < w - 1; x++) {
                int c = curr[x];
                if (c < 140) {
                    if (prev[x - 1] > 215 && prev[x] > 215 && prev[x + 1] > 215
                            && curr[x - 1] > 215 && curr[x + 1] > 215
                            && next[x - 1] > 215 && next[x] > 215 && next[x + 1] > 215) {
                        curr[x] = 245;
                        modified = true;
                    }
                }
            }
            if (modified) {
                raster.setSamples(0, y, w, 1, 0, curr);
            }
            int[] tmp = prev;
            prev = curr;
            curr = next;
            next = tmp;
        }
    }

    /**
     * Estimates mild page skew in [-4.5°, +4.5°] using fast downsampled horizontal projection variance.
     * Rotates ONLY if detected skew >= 0.8° so straight digital scans suffer zero interpolation blur.
     */
    static BufferedImage deskewIfNeeded(BufferedImage gray) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        if (w < 200 || h < 200) return gray;

        int stepX = Math.max(2, w / 320);
        int stepY = Math.max(2, h / 420);
        var raster = gray.getRaster();

        double bestAngle = 0.0;
        double bestScore = -1.0;
        double zeroScore = 0.0;

        int sw = (w + stepX - 1) / stepX;
        int sh = (h + stepY - 1) / stepY;
        boolean[][] dark = new boolean[sh][sw];
        int darkCount = 0;
        for (int sy = 0; sy < sh; sy++) {
            int y = Math.min(h - 1, sy * stepY);
            for (int sx = 0; sx < sw; sx++) {
                int x = Math.min(w - 1, sx * stepX);
                if (raster.getSample(x, y, 0) < 160) {
                    dark[sy][sx] = true;
                    darkCount++;
                }
            }
        }
        if (darkCount < 60 || darkCount > (sw * sh * 0.7)) {
            return gray;
        }

        double cx = sw / 2.0;
        double cy = sh / 2.0;
        int[] proj = new int[sh];
        for (int degHalf = -9; degHalf <= 9; degHalf++) {
            double angle = degHalf * 0.5;
            double rad = Math.toRadians(angle);
            double sin = Math.sin(rad);
            double cos = Math.cos(rad);
            java.util.Arrays.fill(proj, 0);
            for (int sy = 0; sy < sh; sy++) {
                double dy = sy - cy;
                for (int sx = 0; sx < sw; sx++) {
                    if (!dark[sy][sx]) continue;
                    int ry = (int) Math.round((sx - cx) * sin + dy * cos + cy);
                    if (ry >= 0 && ry < sh) {
                        proj[ry]++;
                    }
                }
            }
            double variance = 0.0;
            for (int v : proj) {
                variance += (double) v * v;
            }
            if (degHalf == 0) zeroScore = variance;
            if (variance > bestScore) {
                bestScore = variance;
                bestAngle = angle;
            }
        }

        // Only rotate when skew is clearly measurable and improves projection sharpness by >= 6%
        if (Math.abs(bestAngle) < 0.8 || bestScore < zeroScore * 1.06) {
            return gray;
        }
        BufferedImage rotated = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = rotated.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        AffineTransform at = AffineTransform.getRotateInstance(Math.toRadians(bestAngle), w / 2.0, h / 2.0);
        g.drawImage(gray, at, null);
        g.dispose();
        return rotated;
    }

    /**
     * Integral-image local mean adaptive thresholding (Bradley-Roth, gentle offset) for low-contrast scans.
     */
    private static void applyConservativeAdaptiveThreshold(BufferedImage gray) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        var raster = gray.getRaster();
        long[] integral = new long[(w + 1) * (h + 1)];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            raster.getSamples(0, y, w, 1, 0, row);
            long rowSum = 0;
            int rowOff = (y + 1) * (w + 1);
            int prevOff = y * (w + 1);
            for (int x = 0; x < w; x++) {
                rowSum += (row[x] & 0xFF);
                integral[rowOff + x + 1] = integral[prevOff + x + 1] + rowSum;
            }
        }
        int radius = Math.max(12, Math.min(28, w / 48));
        for (int y = 0; y < h; y++) {
            raster.getSamples(0, y, w, 1, 0, row);
            int y1 = Math.max(0, y - radius);
            int y2 = Math.min(h - 1, y + radius);
            for (int x = 0; x < w; x++) {
                int x1 = Math.max(0, x - radius);
                int x2 = Math.min(w - 1, x + radius);
                long area = (long) (x2 - x1 + 1) * (y2 - y1 + 1);
                long sum = integral[(y2 + 1) * (w + 1) + (x2 + 1)]
                        - integral[y1 * (w + 1) + (x2 + 1)]
                        - integral[(y2 + 1) * (w + 1) + x1]
                        + integral[y1 * (w + 1) + x1];
                double localMean = (double) sum / area;
                int v = row[x] & 0xFF;
                // Gentle soft-thresholding: keep background pure white, preserve dark ink anti-aliasing
                if (v < localMean * 0.87) {
                    row[x] = Math.min(v, 45);
                } else if (v > localMean * 0.96) {
                    row[x] = 255;
                }
            }
            raster.setSamples(0, y, w, 1, 0, row);
        }
    }
}
