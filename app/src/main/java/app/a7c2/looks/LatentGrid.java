package app.a7c2.looks;

import java.util.Arrays;

/** Port of the A7C2 Tools v3.11 empirical latent Cb/Cr grid response. */
final class LatentGrid {
    private static final double[][] MATRIX = {
        {0.29910907994695696 , 0.5866146731225981 , 0.1142762469304451},
        {-0.16885009513991675 , -0.33114990486008333 , 0.5},
        {0.5 , -0.41847786605525106 , -0.08152213394474901},
    };
    private static final double[][] INVERSE = {
        {0.9999999999999999 , 1.6967319422779885e-18 , 1.4017818401060862},
        {0.9999999999999998 , -0.3450891733721887 , -0.7147548394052123},
        {1.0 , 1.7714475061391097 , -9.833509041152265e-17},
    };
    private static final double[][] AFFINE = {
        {0.9956247106242736 , 0.0 , 0.0},
        {0.0 , 0.7468169556856196 , 0.0},
        {0.0 , 0.0 , 0.7467971363406921},
        {0.001268354824826007 , 0.0037569479711598705 , 0.003341570218248352},
    };
    private static final double[] KNOTS = {-160.0 , -128.0 , -96.0 , -72.0 , -56.0 , -40.0 , -28.0 , -20.0 , -14.0 , -10.0 , -7.0 , -4.0 , -2.0 , -1.0 , 0.0 , 1.0 , 2.0 , 4.0 , 7.0 , 10.0 , 14.0 , 20.0 , 28.0 , 40.0 , 56.0 , 72.0 , 96.0 , 128.0 , 160.0};
    private static final double[][] SLOPES = {
        {0.6157511834275861 , 0.6752375783708371 , 0.8651459141474995 , 1.0405484758308488 , 1.2802758011776871 , 1.6115048322367445 , 1.9587571606615528 , 2.3186894410978858 , 2.5782838755198885 , 3.0090195850261763 , 3.3234923776116 , 3.5811996264966233 , 4.519379131756571 , 3.059676672373852 , 3.2682169116422353 , 4.0051621998733555 , 3.6354361427479573 , 3.1943040198905566 , 2.909860193798398 , 2.5530677529124515 , 2.285728050497772 , 1.932199046117607 , 1.5951631596876046 , 1.2679068182337299 , 1.0464490148389576 , 0.8459246477011394 , 0.6873768550146623 , 0.6159095437548747},
        {0.6154412379538415 , 0.6814787571730461 , 0.875901248567387 , 1.0434665400672383 , 1.278805525415073 , 1.6146429517870144 , 1.9550659487815083 , 2.313050554660392 , 2.6459311371279197 , 2.936515247794105 , 3.3286295680498745 , 3.5290114191167814 , 3.333814368508929 , 4.122817959079591 , 4.195475134240557 , 3.4426591253090595 , 3.4248664065831753 , 3.2630807487774267 , 2.9016326095948104 , 2.5649631856379878 , 2.2831003944647876 , 1.9319663377430583 , 1.589108515076927 , 1.2692979598323713 , 1.0289923915885497 , 0.8560711738811417 , 0.6724795935255761 , 0.6154981043212797},
    };

    private static final double[][] ENCODED = new double[2][KNOTS.length];
    static {
        for (int channel = 0; channel < 2; channel++) {
            double[] values = ENCODED[channel], slopes = SLOPES[channel];
            for (int i = 0; i < slopes.length; i++) {
                double segment = KNOTS[i + 1] - KNOTS[i];
                values[0] -= Math.max(0, Math.min(segment, -KNOTS[i])) * slopes[i];
            }
            for (int i = 0; i < slopes.length; i++) {
                values[i + 1] = values[i] + (KNOTS[i + 1] - KNOTS[i]) * slopes[i];
            }
        }
    }

    private LatentGrid() {}

    static int apply(byte[] packet, int offset, double r, double g, double b) {
        double[] out = {r,g,b};
        applyFloat(packet, offset, out);
        return rgb(out[0]*255,out[1]*255,out[2]*255);
    }

    static void applyFloat(byte[] packet, int offset, double[] out) {
        double r=out[0],g=out[1],b=out[2];
        double y = dot(MATRIX[0], r, g, b) * 255;
        double u = interpolate(dot(MATRIX[1], r, g, b) * 255, KNOTS, ENCODED[0]);
        double v = interpolate(dot(MATRIX[2], r, g, b) * 255, KNOTS, ENCODED[1]);
        double gy = clamp((affine(0, y, u, v)) * 4, 4);
        double gu = clamp((affine(1, y, u, v)) * 8 + 4, 8);
        double gv = clamp((affine(2, y, u, v)) * 8 + 4, 8);
        int iy = Math.min((int) gy, 3), iu = Math.min((int) gu, 7), iv = Math.min((int) gv, 7);
        double fy = gy - iy, fu = gu - iu, fv = gv - iv;
        double dy = 0, du = 0, dv = 0;
        for (int i = 0; i < 8; i++) {
            int a = i >> 2, c = (i >> 1) & 1, d = i & 1;
            int at = offset + (iy + a)*81 + (iu + c)*9 + iv + d;
            double w = (a == 0 ? 1-fy : fy) * (c == 0 ? 1-fu : fu) * (d == 0 ? 1-fv : fv);
            dy += w * packet[at];
            du += w * packet[at + 405];
            dv += w * packet[at + 810];
        }
        if (dy == 0 && du == 0 && dv == 0) return;
        y += dy;
        u = interpolate(u + du, ENCODED[0], KNOTS);
        v = interpolate(v + dv, ENCODED[1], KNOTS);
        for(int i=0;i<3;i++) out[i]=clamp(dot(INVERSE[i],y,u,v)/255,1);
    }

    private static double affine(int k, double y, double u, double v) {
        return (y*AFFINE[0][k] + u*AFFINE[1][k] + v*AFFINE[2][k])/255 + AFFINE[3][k];
    }

    private static double interpolate(double x, double[] from, double[] to) {
        int index = Arrays.binarySearch(from, x);
        if (index >= 0) return to[index];
        int right = -index - 1;
        if (right == 0) return to[0];
        if (right == from.length) return to[right - 1];
        int left = right - 1;
        double f = (x - from[left]) / (from[right] - from[left]);
        return to[left] + f*(to[right] - to[left]);
    }

    private static double dot(double[] row, double a, double b, double c) {
        return row[0]*a + row[1]*b + row[2]*c;
    }

    private static double clamp(double x, double max) { return Math.max(0, Math.min(x, max)); }
    private static int rgb(double r, double g, double b) {
        return ((int) Math.round(clamp(r, 255)) << 16)
                | ((int) Math.round(clamp(g, 255)) << 8)
                | (int) Math.round(clamp(b, 255));
    }
}
