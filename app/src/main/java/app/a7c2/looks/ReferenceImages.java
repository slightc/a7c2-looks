package app.a7c2.looks;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

final class ReferenceImages {
    private static final int MAX_EDGE = 1200;
    private static final long MAX_BYTES = 160L * 1024 * 1024;
    private static final class Decoder {
        static final boolean AVAILABLE;
        static {
            boolean loaded;
            try { System.loadLibrary("a7raw"); loaded = true; }
            catch (UnsatisfiedLinkError error) { loaded = false; }
            AVAILABLE = loaded;
        }
    }

    private static native int[] decodeRaw(String filename) throws IOException;

    static Bitmap read(Context context, InputStream source, String displayName) throws IOException {
        File copy = File.createTempFile("reference-", ".image", context.getCacheDir());
        try {
            try (InputStream input = LookLibrary.limited(source, MAX_BYTES);
                 FileOutputStream output = new FileOutputStream(copy)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            String name = displayName.toLowerCase(Locale.ROOT);
            if (name.matches(".*\\.(arw|dng|cr2|cr3|nef|raf|rw2|orf|pef|nrw|srw|raw)$")) {
                return raw(copy);
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(copy.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return raw(copy);
            if ((long) bounds.outWidth * bounds.outHeight > 120000000L) {
                throw new IOException("参考图像素超过 1.2 亿");
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > MAX_EDGE * 2) {
                options.inSampleSize *= 2;
            }
            Bitmap bitmap = BitmapFactory.decodeFile(copy.getPath(), options);
            if (bitmap == null) throw new IOException("无法解码参考图");
            return scaled(orient(bitmap, copy));
        } finally {
            copy.delete();
        }
    }

    private static Bitmap raw(File copy) throws IOException {
        if (!Decoder.AVAILABLE) throw new IOException("此安装包或手机架构不含 RAW 解码组件");
        int[] pixels = decodeRaw(copy.getPath());
        if (pixels == null || pixels.length < 3 || pixels[0] < 1 || pixels[1] < 1 ||
                pixels[0] > MAX_EDGE || pixels[1] > MAX_EDGE || pixels.length != 2 + pixels[0] * pixels[1]) {
            throw new IOException("RAW 解码器未返回完整图像");
        }
        return Bitmap.createBitmap(pixels, 2, pixels[0], pixels[0], pixels[1], Bitmap.Config.ARGB_8888);
    }

    private static Bitmap orient(Bitmap bitmap, File file) {
        int orientation;
        try {
            orientation = new ExifInterface(file.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        } catch (IOException error) { return bitmap; }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case 2: matrix.setScale(-1, 1); break;
            case 3: matrix.setRotate(180); break;
            case 4: matrix.setScale(1, -1); break;
            case 5: matrix.setRotate(90); matrix.postScale(-1, 1); break;
            case 6: matrix.setRotate(90); break;
            case 7: matrix.setRotate(-90); matrix.postScale(-1, 1); break;
            case 8: matrix.setRotate(-90); break;
            default: return bitmap;
        }
        Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        if (oriented != bitmap) bitmap.recycle();
        return oriented;
    }

    private static Bitmap scaled(Bitmap bitmap) {
        int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (max <= MAX_EDGE) return bitmap;
        Bitmap result = Bitmap.createScaledBitmap(bitmap,
                Math.max(1, Math.round(bitmap.getWidth() * (MAX_EDGE / (float) max))),
                Math.max(1, Math.round(bitmap.getHeight() * (MAX_EDGE / (float) max))), true);
        if (result != bitmap) bitmap.recycle();
        return result;
    }
}
