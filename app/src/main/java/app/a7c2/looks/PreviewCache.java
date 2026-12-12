package app.a7c2.looks;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

final class PreviewCache {
    private static final String MODEL = "native-color-v3";
    private static final String DEFAULT_CACHE = "native-color-v3-balloon-compressed";
    private final Context context;
    private final AtomicFile replacement;
    private volatile int revision;

    static final class Batch {
        final int generated, failed, remaining;
        Batch(int generated, int failed, int remaining) {
            this.generated = generated;
            this.failed = failed;
            this.remaining = remaining;
        }
    }

    PreviewCache(Context context) {
        this.context = context;
        replacement = new AtomicFile(new File(context.getFilesDir(), "preview-reference.jpg"));
    }

    String key(LookLibrary.Entry entry) { return "local:" + revision + ":" + entry.id; }

    synchronized boolean customReference() { return replacement.getBaseFile().isFile(); }

    synchronized Bitmap original() throws IOException {
        if (!customReference()) return asset("preview-original.webp");
        try (InputStream input = replacement.openRead()) {
            Bitmap bitmap = BitmapFactory.decodeStream(input);
            if (bitmap == null) throw new IOException("自选参考图不可用");
            return bitmap;
        }
    }

    synchronized Bitmap read(LookLibrary.Entry entry) {
        Bitmap disk = BitmapFactory.decodeFile(file(entry).getPath());
        if (disk != null || !entry.builtIn || customReference()) return disk;
        try { return asset("previews/" + entry.id + ".jpg"); }
        catch (IOException missing) { return null; }
    }

    synchronized Batch replaceReference(Bitmap bitmap, List<LookLibrary.Entry> entries) throws IOException {
        // Invalidate persistent previews before committing the new original.
        clearPreviews();
        if (bitmap == null) replacement.delete();
        else save(replacement, bitmap, 95);
        revision++;
        int count = Math.min(50, entries.size()), generated = 0, failed = 0;
        try {
            Bitmap original = original();
            try {
                int width = original.getWidth(), height = original.getHeight();
                int[] source = new int[width * height];
                original.getPixels(source, 0, width, 0, 0, width, height);
                for (int i = 0; i < count; i++) {
                    try {
                        Bitmap result = render(entries.get(i), source.clone(), width, height);
                        result.recycle();
                        generated++;
                    } catch (IOException | RuntimeException error) {
                        failed++;
                    }
                }
            } finally {
                original.recycle();
            }
        } catch (IOException error) {
            failed = count;
        }
        return new Batch(generated, failed, entries.size() - count);
    }

    synchronized void remove(LookLibrary.Entry entry) {
        new AtomicFile(file(entry)).delete();
    }

    synchronized Bitmap generate(LookLibrary.Entry entry) throws IOException {
        Bitmap original = original();
        try {
            int width = original.getWidth(), height = original.getHeight();
            int[] pixels = new int[width * height];
            original.getPixels(pixels, 0, width, 0, 0, width, height);
            return render(entry, pixels, width, height);
        } finally {
            original.recycle();
        }
    }

    static Bitmap applyLook(byte[] packet, Bitmap reference) {
        int width = reference.getWidth(), height = reference.getHeight();
        int[] pixels = new int[width * height];
        reference.getPixels(pixels, 0, width, 0, 0, width, height);
        return applyLook(packet, pixels, width, height);
    }

    private static Bitmap applyLook(byte[] packet, int[] pixels, int width, int height) {
        new PreviewColor(packet).apply(pixels);
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    private Bitmap render(LookLibrary.Entry entry, int[] pixels, int width, int height) throws IOException {
        Bitmap result = applyLook(entry.packet, pixels, width, height);
        File target = file(entry), folder = target.getParentFile();
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建预览缓存");
            save(new AtomicFile(target), result, 92);
            return result;
        } catch (IOException error) {
            result.recycle();
            throw error;
        }
    }

    private void clearPreviews() throws IOException {
        for (String name : new String[]{DEFAULT_CACHE, "latent-tone-v2-balloon-compressed", "latent-tone-v2", "latent-tone-v2-balloon-original", "latent-tone-v2-balloon", MODEL, "grid-tone-v1"}) {
            File dir = new File(context.getCacheDir(), name);
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File file : files) {
                if (!file.delete() && file.exists()) throw new IOException("无法清除旧预览");
            }
        }
    }

    static void save(AtomicFile file, Bitmap bitmap, int quality) throws IOException {
        FileOutputStream output = file.startWrite();
        try {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) throw new IOException("无法保存预览");
            file.finishWrite(output);
        } catch (IOException | RuntimeException error) {
            file.failWrite(output);
            throw error;
        }
    }

    private File file(LookLibrary.Entry entry) {
        return new File(new File(context.getCacheDir(), customReference() ? MODEL : DEFAULT_CACHE), entry.id + ".jpg");
    }

    private Bitmap asset(String path) throws IOException {
        try (InputStream input = context.getAssets().open(path)) {
            Bitmap bitmap = BitmapFactory.decodeStream(input);
            if (bitmap == null) throw new IOException("样张不可用");
            return bitmap;
        }
    }
}
