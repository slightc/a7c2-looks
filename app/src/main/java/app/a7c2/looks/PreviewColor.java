package app.a7c2.looks;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Screen approximation of the stored correction grid and native tone curve. */
final class PreviewColor {
    private static final int NODES = 405;
    private final byte[] packet;
    private final int grid;
    private final double[] tone = new double[256];

    PreviewColor(byte[] packet) {
        this.packet = LookCodec.color(packet);
        grid = LookCodec.isFull(packet) ? 8 : 0;
        for (int i = 0; i < tone.length; i++) tone[i] = i / 255.0;
        ByteBuffer data = ByteBuffer.wrap(this.packet).order(ByteOrder.LITTLE_ENDIAN);
        if (grid != 0) {
            int before = 8 + 1215 + 12 + 32 + 512 + 276 + 16;
            int after = before + 804;
            int[] original = new int[128], fitted = new int[128];
            for (int i = 0; i < 128; i++) {
                original[i] = data.getInt(before + i * 4);
                fitted[i] = data.getInt(after + i * 4);
            }
            for (int i = 0; i < 256; i++) {
                double y = i * (0x3ffff / 255.0);
                int j = 0;
                while (j < 126 && original[j + 1] < y) j++;
                int width = original[j + 1] - original[j];
                double f = width <= 0 ? 0 : clamp((y - original[j]) / width, 0, 1);
                double delta = (fitted[j] - original[j]) * (1 - f) + (fitted[j + 1] - original[j + 1]) * f;
                tone[i] = clamp((y + delta) / 0x3ffff, 0, 1);
            }
        } else if (this.packet[1215] == 1) {
            double a = data.getShort(1216) / 1024.0;
            double b = data.getShort(1218) / 1024.0;
            double c = data.getShort(1220) / 1024.0;
            for (int i = 0; i < 256; i++) {
                double x = i / 255.0;
                tone[i] = clamp(x + x * (1 - x) * (a + b * x + c * x * x), 0, 1);
            }
        }
    }

    void apply(int[] pixels) {
        for (int j = 0; j < pixels.length; j++) {
            int source = pixels[j];
            double r = tone[(source >> 16) & 255], g = tone[(source >> 8) & 255], b = tone[source & 255];
            if (grid != 0) {
                pixels[j] = (source & 0xff000000) | LatentGrid.apply(packet, grid, r, g, b);
                continue;
            }
            double y = .299*r + .587*g + .114*b;
            double cb = (b-y)/1.772, cr = (r-y)/1.402;
            double gy = clamp((y*255-16)*4/219, 0, 4);
            double gu = clamp(cb*255*8/224+4, 0, 8), gv = clamp(cr*255*8/224+4, 0, 8);
            int iy = Math.min((int) gy, 3), iu = Math.min((int) gu, 7), iv = Math.min((int) gv, 7);
            double dy = 0, du = 0, dv = 0;
            for (int corner = 0; corner < 8; corner++) {
                int a = corner >> 2, u = (corner >> 1) & 1, v = corner & 1;
                double weight = weight(gy-iy,a)*weight(gu-iu,u)*weight(gv-iv,v);
                int at = grid + (iy+a)*81 + (iu+u)*9 + iv+v;
                dy += weight*packet[at]; du += weight*packet[at+NODES]; dv += weight*packet[at+2*NODES];
            }
            dy /= 219; du /= 224; dv /= 224;
            int rr = channel(r + dy + 1.402*dv), gg = channel(g + dy - .344136*du - .714136*dv);
            int bb = channel(b + dy + 1.772*du);
            pixels[j] = (source & 0xff000000) | (rr << 16) | (gg << 8) | bb;
        }
    }

    private static int channel(double v) { return (int) Math.round(clamp(v, 0, 1)*255); }
    private static double weight(double value, int bit) { return bit == 0 ? 1-value : value; }
    private static double clamp(double value, double min, double max) { return Math.min(max, Math.max(min, value)); }
}
