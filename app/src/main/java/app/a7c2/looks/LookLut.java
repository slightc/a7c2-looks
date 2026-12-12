package app.a7c2.looks;

/** A sampled copy of the phone preview, baked once for repeated camera frames. */
final class LookLut {
    static final int SIZE = 33;
    private static final int STRIDE = SIZE * SIZE;
    private static final int[] CELL = new int[256];
    private static final int[] WEIGHT = new int[256];

    static {
        for (int i = 0; i <= 255; i++) {
            int coordinate = (i * 32 * 256 + 127) / 255;
            CELL[i] = Math.min(31, coordinate >> 8);
            WEIGHT[i] = coordinate - (CELL[i] << 8);
        }
    }

    private final int[] colors = new int[SIZE * STRIDE];

    LookLut(PreviewColor model) {
        model.bakeNative(colors, true);
    }

    LookLut(byte[] packet, LiveAdjustments adjustments) {
        int index = 0;
        for (int r = 0; r < SIZE; r++) for (int g = 0; g < SIZE; g++) for (int b = 0; b < SIZE; b++) {
            colors[index++] = 0xff000000 | ((r*255+16)/32 << 16) | ((g*255+16)/32 << 8) | (b*255+16)/32;
        }
        boolean neutral = adjustments.isNeutralBeforeLook();
        adjustments.applyBeforeLook(colors);
        PreviewColor model = new PreviewColor(packet);
        if (model.isNative()) model.bakeNative(colors, neutral);
        else model.apply(colors);
        adjustments.applyAfterLook(colors);
    }

    int apply(int r, int g, int b) {
        int index = CELL[r]*STRIDE + CELL[g]*SIZE + CELL[b];
        int wr = WEIGHT[r], wg = WEIGHT[g], wb = WEIGHT[b];
        int a = blend(colors[index], colors[index+1], wb);
        int c = blend(colors[index+SIZE], colors[index+SIZE+1], wb);
        int d = blend(colors[index+STRIDE], colors[index+STRIDE+1], wb);
        int e = blend(colors[index+STRIDE+SIZE], colors[index+STRIDE+SIZE+1], wb);
        return 0xff000000 | blend(blend(a,c,wg), blend(d,e,wg), wr);
    }

    private static int blend(int a, int b, int w) {
        int p = 256-w;
        int rb = (((a & 0x00ff00ff)*p + (b & 0x00ff00ff)*w + 0x00800080) >>> 8) & 0x00ff00ff;
        int g = (((a & 0x0000ff00)*p + (b & 0x0000ff00)*w + 0x00008000) >>> 8) & 0x0000ff00;
        return rb | g;
    }
}
