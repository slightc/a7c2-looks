package app.a7c2.looks;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** ST-input preview for /2; historical screen approximation for /1. */
final class PreviewColor {
    private static final int NODES = 405;
    private final byte[] packet;
    private final int grid;
    private final NativeLook baseline, fitted;
    // One bounded, immutable inverse cube; recipes sharing ST reuse this ~842 KiB.
    // Publishing a completed entry atomically also allows still and live workers to share it.
    private static volatile InverseCube inverseCube;
    private static final class InverseCube {
        final byte[] key;
        final double[] nodes;
        InverseCube(byte[] key, double[] nodes) { this.key = key; this.nodes = nodes; }
    }
    private final double[] tone = new double[256];

    PreviewColor(byte[] packet) {
        this.packet = LookCodec.color(packet);
        grid = LookCodec.isFull(packet) ? 8 : 0;
        for (int i = 0; i < tone.length; i++) tone[i] = i / 255.0;
        ByteBuffer data = ByteBuffer.wrap(this.packet).order(ByteOrder.LITTLE_ENDIAN);
        baseline = grid != 0 ? new NativeLook(this.packet, true) : null;
        fitted = grid != 0 ? new NativeLook(this.packet, false) : null;
        if (grid == 0 && this.packet[1215] == 1) {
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
        if (fitted != null) {
            // Bake once; still images and live frames use the same RGB approximation.
            LookLut lut = new LookLut(this);
            for (int j=0;j<pixels.length;j++) {
                int source=pixels[j];
                pixels[j]=(source & 0xff000000) | (lut.apply(source>>>16&255,source>>>8&255,source&255)&0xffffff);
            }
            return;
        }

        for (int j = 0; j < pixels.length; j++) {
            int source = pixels[j];
            double r = tone[(source >> 16) & 255], g = tone[(source >> 8) & 255], b = tone[source & 255];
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

    boolean isNative() { return fitted != null; }

    void bakeNative(int[] colors, boolean neutral) {
        double[] out = new double[3], matrix = new double[9], quad = new double[9];
        double[] nodes = neutral ? neutralNodes() : null;
        for (int i = 0; i < colors.length; i++) {
            if (nodes != null) {
                int j = 3*i;
                fitted.render(nodes[j], nodes[j+1], nodes[j+2], out);
            } else {
                int c = colors[i];
                sample((c>>>16&255)/255.0, (c>>>8&255)/255.0, (c&255)/255.0, out, matrix, quad);
            }
            colors[i] = 0xff000000 | channel(out[0])<<16 | channel(out[1])<<8 | channel(out[2]);
        }
    }

    private double[] neutralNodes() {
        byte[] key = NativeLook.baselineKey(packet);
        InverseCube cached = inverseCube;
        if (cached != null && Arrays.equals(key, cached.key)) return cached.nodes;
        int size = LookLut.SIZE;
        double[] nodes = new double[size*size*size*3];
        double[] out = new double[3], matrix = new double[9], quad = new double[9];
        int i = 0;
        for (int r = 0; r < size; r++) for (int g = 0; g < size; g++) for (int b = 0; b < size; b++) {
            baseline.invert(r/(size-1.0), g/(size-1.0), b/(size-1.0), out, matrix, quad);
            nodes[i++] = out[0]; nodes[i++] = out[1]; nodes[i++] = out[2];
        }
        inverseCube = new InverseCube(key, nodes);
        return nodes;
    }

    void sample(double r,double g,double b,double[] out,double[] matrix,double[] quad) {
        baseline.invert(r,g,b,out,matrix,quad);
        fitted.render(out[0],out[1],out[2],out);
    }

    private static int channel(double v) { return (int) Math.round(clamp(v, 0, 1)*255); }
    private static double weight(double value, int bit) { return bit == 0 ? 1-value : value; }
    private static double clamp(double value, double min, double max) { return Math.min(max, Math.max(min, value)); }
}
