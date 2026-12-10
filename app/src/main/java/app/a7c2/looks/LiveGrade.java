package app.a7c2.looks;

import android.graphics.Bitmap;

import static app.a7c2.looks.LiveAdjustments.Control.*;

final class LiveGrade {
    private static final double[] SHARP_RADII = {.6, .9, 1.3, 1.8, 2.5};
    private final LookLut lut;
    private final int sharpness, clarity, range;

    LiveGrade(byte[] packet, LiveAdjustments adjustments) {
        lut = new LookLut(packet, adjustments);
        sharpness = (int) Math.round(Math.max(-1, adjustments.get(SHARPNESS) * .12) * 384);
        clarity = (int) Math.round(adjustments.get(CLARITY) * .07 * 410);
        range = adjustments.get(RANGE);
    }

    boolean spatial() { return sharpness != 0 || clarity != 0; }
    LookLut lut() { return lut; }

    byte[] lumaBuffer(int width, int height, byte[] previous) {
        if (!spatial()) return previous;
        int count = Math.multiplyExact(width, height);
        return previous != null && previous.length == count ? previous : new byte[count];
    }

    void apply(CameraFrame frame, byte[] luma) {
        for (int y = 0; y < frame.height; y++) readLuma(frame.pixels, y * frame.width, luma, y, frame.width);
        int[] offsets = radii(frame.width, frame.height);
        for (int y = 0; y < frame.height; y++) {
            gradeRow(frame.pixels, y * frame.width, luma, y, frame.width, frame.height, offsets);
        }
    }

    void apply(Bitmap photo) {
        int width = photo.getWidth(), height = photo.getHeight();
        int[] row = new int[width];
        byte[] luma = lumaBuffer(width, height, null);
        if (luma != null) {
            for (int y = 0; y < height; y++) {
                photo.getPixels(row, 0, width, 0, y, width, 1);
                readLuma(row, 0, luma, y, width);
            }
        }
        int[] offsets = radii(width, height);
        for (int y = 0; y < height; y++) {
            photo.getPixels(row, 0, width, 0, y, width, 1);
            gradeRow(row, 0, luma, y, width, height, offsets);
            photo.setPixels(row, 0, width, 0, y, width, 1);
        }
    }

    private int[] radii(int width, int height) {
        double edge = Math.max(width, height);
        return new int[]{Math.max(1, (int) Math.round(SHARP_RADII[range - 1] * edge / 960)),
                Math.max(2, (int) Math.round(edge / 220))};
    }

    private static void readLuma(int[] pixels, int offset, byte[] luma, int y, int width) {
        for (int x = 0; x < width; x++) {
            int c = pixels[offset + x];
            luma[y * width + x] = (byte) ((54*(c >> 16 & 255) + 183*(c >> 8 & 255) + 19*(c & 255) + 128) >> 8);
        }
    }

    private void gradeRow(int[] pixels, int offset, byte[] luma, int y, int width, int height, int[] radii) {
        int center = y * width;
        int upper = Math.max(0, y - radii[0]) * width, lower = Math.min(height - 1, y + radii[0]) * width;
        int high = Math.max(0, y - radii[1]) * width, low = Math.min(height - 1, y + radii[1]) * width;
        for (int x = 0; x < width; x++) {
            int c = pixels[offset + x], delta = 0;
            if (sharpness != 0) {
                int l = Math.max(0, x - radii[0]), r = Math.min(width - 1, x + radii[0]);
                int cross = value(luma, center + l) + value(luma, center + r)
                        + value(luma, upper + x) + value(luma, lower + x);
                int corners = value(luma, upper + l) + value(luma, upper + r)
                        + value(luma, lower + l) + value(luma, lower + r);
                delta += (value(luma, center + x) - (2 * cross + corners + 6) / 12) * sharpness;
            }
            if (clarity != 0) {
                int m = value(luma, center + x);
                int blurred = (2 * m + value(luma, high + x) + value(luma, low + x)
                        + value(luma, center + Math.max(0, x - radii[1]))
                        + value(luma, center + Math.min(width - 1, x + radii[1])) + 3) / 6;
                int weight = 4 * m * (255 - m) / 255;
                delta += (m - blurred) * clarity * weight / 255;
            }
            delta = (delta + 128) >> 8;
            pixels[offset + x] = lut.apply(LiveAdjustments.clip((c >> 16 & 255) + delta),
                    LiveAdjustments.clip((c >> 8 & 255) + delta), LiveAdjustments.clip((c & 255) + delta));
        }
    }

    private static int value(byte[] luma, int index) { return luma[index] & 255; }
}
