package app.a7c2.looks;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;

final class LivePhoto {
    static void save(Context context, byte[] jpeg, byte[] packet, int[] adjustments) throws IOException {
        File rendered = null;
        try {
            if (packet != null) rendered = render(context, jpeg, new LiveGrade(packet, new LiveAdjustments(adjustments)));
            publish(context, jpeg, rendered);
        } finally {
            if (rendered != null) rendered.delete();
        }
    }

    private static File render(Context context, byte[] jpeg, LiveGrade grade) throws IOException {
        ExifInterface source = new ExifInterface(new ByteArrayInputStream(jpeg));
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inMutable = true;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap photo = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        if (photo == null) throw new IOException("无法解码照片");
        File output = null;
        boolean saved = false;
        try {
            grade.apply(photo);
            output = File.createTempFile("look-photo-", ".jpg", context.getCacheDir());
            try (FileOutputStream file = new FileOutputStream(output)) {
                if (!photo.compress(Bitmap.CompressFormat.JPEG, 96, file)) throw new IOException("无法编码 JPEG");
            }
            ExifInterface target = new ExifInterface(output.getAbsolutePath());
            for (String tag : new String[]{ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME,
                    ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
                    ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_FOCAL_LENGTH}) {
                String value = source.getAttribute(tag);
                if (value != null) target.setAttribute(tag, value);
            }
            target.saveAttributes();
            saved = true;
            return output;
        } finally {
            photo.recycle();
            if (!saved && output != null) output.delete();
        }
    }

    private static void publish(Context context, byte[] jpeg, File rendered) throws IOException {
        android.content.ContentResolver resolver = context.getContentResolver();
        ContentValues data = new ContentValues();
        String name = "A7C2_" + System.currentTimeMillis() + ".jpg";
        data.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        data.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= 29) {
            data.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/A7C2 Looks");
            data.put(MediaStore.Images.Media.IS_PENDING, 1);
        }
        Uri photo = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, data);
        if (photo == null) throw new IOException("无法在相册创建照片");
        boolean complete = false;
        try {
            try (OutputStream stream = resolver.openOutputStream(photo, "w")) {
                if (stream == null) throw new IOException("无法打开相册文件");
                if (rendered == null) stream.write(jpeg);
                else Files.copy(rendered.toPath(), stream);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.Images.Media.IS_PENDING, 0);
                if (resolver.update(photo, ready, null, null) != 1) throw new IOException("无法发布照片");
            }
            complete = true;
        } finally {
            if (!complete) resolver.delete(photo, null, null);
        }
    }
}
