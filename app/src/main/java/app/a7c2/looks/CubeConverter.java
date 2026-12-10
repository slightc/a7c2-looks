package app.a7c2.looks;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class CubeConverter {
    private static final int NODES = 405;
    private static final double[] KR = {.299, .587, .114};
    private static final double[] CB = {-.299 / 1.772, -.587 / 1.772, .5};
    private static final double[] CR = {.5, -.587 / 1.402, -.114 / 1.402};
    private final int size;
    private final float[] rows;
    private final double[] min, max;

    private CubeConverter(int size, float[] rows, double[] min, double[] max) {
        this.size = size;
        this.rows = rows;
        this.min = min;
        this.max = max;
    }

    static byte[] convert(InputStream stream) throws Exception {
        return read(stream).fit();
    }

    private static CubeConverter read(InputStream stream) throws Exception {
        double[] min = {0, 0, 0}, max = {1, 1, 1};
        int size = 0, count = 0;
        float[] rows = null;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int hash = line.indexOf('#');
                line = (hash >= 0 ? line.substring(0, hash) : line).replace("\ufeff", "").trim();
                if (line.isEmpty()) continue;
                String[] tokens = line.split("\\s+");
                switch (tokens[0]) {
                    case "TITLE": break;
                    case "LUT_3D_SIZE":
                        if (tokens.length != 2 || rows != null) throw format();
                        size = Integer.parseInt(tokens[1]);
                        if (size < 2 || size > 65) throw new IllegalArgumentException("支持 2–65 格的 3D CUBE。");
                        rows = new float[size * size * size * 3];
                        break;
                    case "DOMAIN_MIN": min = triple(tokens, 1); break;
                    case "DOMAIN_MAX": max = triple(tokens, 1); break;
                    case "LUT_3D_INPUT_RANGE":
                        if (tokens.length != 3) throw format();
                        Arrays.fill(min, number(tokens[1]));
                        Arrays.fill(max, number(tokens[2]));
                        break;
                    case "LUT_1D_SIZE": case "LUT_1D_INPUT_RANGE":
                        throw new IllegalArgumentException("当前离线转换只支持不带 1D 前置曲线的 3D CUBE。");
                    default:
                        if (rows == null || count == rows.length) throw format();
                        for (double v : triple(tokens, 0)) rows[count++] = (float) clamp(v, 0, 1);
                }
            }
        }
        if (rows == null || count != rows.length) throw format();
        for (int c = 0; c < 3; c++) if (max[c] <= min[c]) throw format();
        return new CubeConverter(size, rows, min, max);
    }

    private byte[] fit() {
        double[][] gram = new double[NODES][NODES];
        double[][] rhs = new double[3][NODES];
        double[] rgb = new double[3], target = new double[3], weights = new double[8], delta = new double[3];
        int[] ids = new int[8];
        for (int r = 0; r <= 16; r++) for (int g = 0; g <= 16; g++) for (int b = 0; b <= 16; b++) {
            rgb[0] = r / 16d; rgb[1] = g / 16d; rgb[2] = b / 16d;
            sample(rgb, target);
            grid(rgb, ids, weights);
            for (int c = 0; c < 3; c++) target[c] -= rgb[c];
            delta[0] = dot(target, KR) * 219;
            delta[1] = dot(target, CB) * 224;
            delta[2] = dot(target, CR) * 224;
            for (int i = 0; i < 8; i++) {
                for (int j = 0; j < 8; j++) gram[ids[i]][ids[j]] += weights[i] * weights[j];
                for (int c = 0; c < 3; c++) rhs[c][ids[i]] += weights[i] * delta[c];
            }
        }
        for (int i = 0; i < NODES; i++) {
            gram[i][i] += .001;
            if (i / 81 < 4) smooth(gram, i, i + 81);
            if (i / 9 % 9 < 8) smooth(gram, i, i + 9);
            if (i % 9 < 8) smooth(gram, i, i + 1);
        }
        int[][] neighbors = new int[NODES][];
        for (int i = 0; i < NODES; i++) {
            int count = 0;
            for (double coefficient : gram[i]) if (coefficient != 0) count++;
            neighbors[i] = new int[count];
            int j = 0;
            for (int k = 0; k < NODES; k++) if (gram[i][k] != 0) neighbors[i][j++] = k;
        }
        byte[] packed = new byte[3 * NODES];
        for (int c = 0; c < 3; c++) {
            double[] coefficients = new double[NODES];
            for (int sweep = 0; sweep < 120; sweep++) {
                double movement = 0;
                for (int i = 0; i < NODES; i++) {
                    double residual = rhs[c][i];
                    for (int k : neighbors[i]) if (k != i) residual -= gram[i][k] * coefficients[k];
                    double next = clamp(residual / gram[i][i], -64, 63);
                    movement = Math.max(movement, Math.abs(next - coefficients[i]));
                    coefficients[i] = next;
                }
                if (movement < .0001) break;
            }
            for (int i = 0; i < NODES; i++) packed[c * NODES + i] = (byte) Math.round(coefficients[i]);
        }
        return packed;
    }

    private void sample(double[] rgb, double[] triplet) {
        double r = clamp((rgb[0] - min[0]) / (max[0] - min[0]), 0, 1) * (size - 1);
        double g = clamp((rgb[1] - min[1]) / (max[1] - min[1]), 0, 1) * (size - 1);
        double b = clamp((rgb[2] - min[2]) / (max[2] - min[2]), 0, 1) * (size - 1);
        int x = Math.min((int) r, size - 2), y = Math.min((int) g, size - 2), z = Math.min((int) b, size - 2);
        Arrays.fill(triplet, 0);
        for (int corner = 0; corner < 8; corner++) {
            int dx = (corner >> 2) & 1, dy = (corner >> 1) & 1, dz = corner & 1;
            double weight = weight(r - x, dx) * weight(g - y, dy) * weight(b - z, dz);
            int at = ((z + dz) * size * size + (y + dy) * size + x + dx) * 3;
            for (int c = 0; c < 3; c++) triplet[c] += weight * rows[at + c];
        }
    }

    private static void grid(double[] rgb, int[] ids, double[] weights) {
        double y = clamp((dot(rgb, KR) * 255 - 16) * 4 / 219, 0, 4);
        double cb = clamp(dot(rgb, CB) * 255 * 8 / 224 + 4, 0, 8);
        double cr = clamp(dot(rgb, CR) * 255 * 8 / 224 + 4, 0, 8);
        int a = Math.min((int) y, 3), b = Math.min((int) cb, 7), c = Math.min((int) cr, 7);
        for (int corner = 0; corner < 8; corner++) {
            int dy = (corner >> 2) & 1, du = (corner >> 1) & 1, dv = corner & 1;
            ids[corner] = (a + dy) * 81 + (b + du) * 9 + c + dv;
            weights[corner] = weight(y - a, dy) * weight(cb - b, du) * weight(cr - c, dv);
        }
    }

    private static void smooth(double[][] gram, int a, int b) {
        gram[a][a] += .2;
        gram[b][b] += .2;
        gram[a][b] -= .2;
        gram[b][a] -= .2;
    }

    private static double dot(double[] a, double[] b) { return a[0]*b[0] + a[1]*b[1] + a[2]*b[2]; }
    private static double weight(double value, int bit) { return bit == 0 ? 1 - value : value; }
    private static double clamp(double v, double a, double b) { return Math.max(a, Math.min(v, b)); }

    private static double[] triple(String[] tokens, int start) {
        if (tokens.length != start + 3) throw format();
        return new double[]{number(tokens[start]), number(tokens[start + 1]), number(tokens[start + 2])};
    }

    private static double number(String value) {
        double number = Double.parseDouble(value);
        if (!Double.isFinite(number)) throw format();
        return number;
    }

    private static IllegalArgumentException format() { return new IllegalArgumentException("CUBE 格式或采样点数量无效。"); }
}
