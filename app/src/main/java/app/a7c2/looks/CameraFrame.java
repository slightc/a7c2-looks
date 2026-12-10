package app.a7c2.looks;

import java.nio.ByteBuffer;

/** Converts Android camera YUV planes to display RGB, including padded rows and interleaved chroma. */
final class CameraFrame {
    final int width, height;
    final int[] pixels;

    CameraFrame(int width, int height) {
        this.width = width;
        this.height = height;
        pixels = new int[width * height];
    }

    static final class Plane {
        private final ByteBuffer data;
        private final int origin, rowStride, pixelStride;

        Plane(ByteBuffer data, int rowStride, int pixelStride) {
            this.data = data;
            this.origin = data.position();
            this.rowStride = rowStride;
            this.pixelStride = pixelStride;
        }

        int at(int row, int col) { return data.get(origin + row*rowStride + col*pixelStride) & 255; }
    }

    void convert(Plane y, Plane u, Plane v, int left, int top, LookLut lut) {
        int at = 0;
        for (int row = top; row < top+height; row++) for (int col = left; col < left+width; col++) {
            int luminance = y.at(row,col);
            int cb = u.at(row >> 1,col >> 1)-128, cr = v.at(row >> 1,col >> 1)-128;
            int r = clamp(luminance + ((359*cr + 128) >> 8));
            int g = clamp(luminance - ((88*cb + 183*cr + 128) >> 8));
            int b = clamp(luminance + ((454*cb + 128) >> 8));
            pixels[at++] = lut == null ? 0xff000000 | r << 16 | g << 8 | b : lut.apply(r,g,b);
        }
    }

    private static int clamp(int v) { return Math.min(255, Math.max(0, v)); }
}
