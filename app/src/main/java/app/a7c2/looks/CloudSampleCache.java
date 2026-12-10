package app.a7c2.looks;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

final class CloudSampleCache {
    private final File directory;

    CloudSampleCache(Context context) {
        directory = new File(context.getFilesDir(), "cloud-samples");
    }

    private File path(JSONObject post, JSONObject asset) {
        String identity = post.optString("id") + "\n" + asset.optString("id") + "\n" + asset.optString("sha256");
        return new File(directory, UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)) + ".jpg");
    }

    String coverKey(JSONObject post, JSONObject asset) {
        File image = path(post, asset);
        return image.isFile() ? "cloud-generated:" + image.getName() + ":" + image.lastModified() : null;
    }

    Bitmap read(JSONObject post, JSONObject asset) throws IOException {
        File image = path(post, asset);
        if (!image.isFile()) return null;
        try (InputStream input = new AtomicFile(image).openRead()) {
            return BitmapFactory.decodeStream(input);
        }
    }

    Bitmap generate(JSONObject post, JSONObject asset, Bitmap reference) throws Exception {
        LookCodec.Imported look = CloudLooks.download(asset);
        Bitmap image = PreviewCache.applyLook(look.packet, reference);
        try {
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
                throw new IOException("无法创建云创样张目录");
            }
            PreviewCache.save(new AtomicFile(path(post, asset)), image, 92);
            return image;
        } catch (IOException | RuntimeException error) {
            image.recycle();
            throw error;
        }
    }

    void clear(JSONObject post, JSONObject asset) throws IOException {
        File image = path(post, asset);
        new AtomicFile(image).delete();
        if (image.exists()) throw new IOException("无法清除生成的样张");
    }
}
