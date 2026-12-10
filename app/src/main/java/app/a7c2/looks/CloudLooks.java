package app.a7c2.looks;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;

final class CloudLooks {
    private static final String ORIGIN = "https://sony.leonardsaikou.top";

    static JSONObject page(String query, int page) throws Exception {
        return json("/api/looks?q=" + URLEncoder.encode(query, "UTF-8") + "&page=" + page);
    }

    static JSONObject detail(String id) throws Exception {
        if (!id.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("无效的云端滤镜编号");
        return json("/api/looks/" + id);
    }

    static JSONObject asset(JSONObject post, String kind) {
        JSONArray assets = post.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject item = assets.optJSONObject(i);
            if (item != null && kind.equals(item.optString("kind"))) return item;
        }
        return null;
    }

    static LookCodec.Imported download(JSONObject asset) throws Exception {
        String path = asset.getString("url");
        if (!path.matches("/api/files/[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("下载地址无效");
        HttpURLConnection connection = open(path);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            LookCodec.Imported imported;
            try (InputStream stream = LookLibrary.limited(connection.getInputStream(), 64L * 1024 * 1024)) {
                imported = LookCodec.read(new DigestInputStream(stream, digest));
            }
            String expected = asset.optString("sha256");
            if (!expected.isEmpty() && !expected.equalsIgnoreCase(LookCodec.hexString(digest.digest()))) {
                throw new IllegalArgumentException("下载校验失败，滤镜未添加");
            }
            return imported;
        } finally {
            connection.disconnect();
        }
    }

    static Bitmap sample(JSONObject asset, boolean cover) throws Exception {
        JSONArray thumbnails = asset.optJSONArray("thumbnails");
        JSONObject thumb = null;
        if (cover) for (int i = 0; thumbnails != null && i < thumbnails.length(); i++) {
            JSONObject candidate = thumbnails.optJSONObject(i);
            if (candidate != null && (thumb == null || Math.abs(candidate.optInt("width") - 400)
                    < Math.abs(thumb.optInt("width") - 400))) thumb = candidate;
        }
        String path = (thumb == null ? asset : thumb).getString("url");
        if (!path.matches("/(?:media|api/files)/[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_.-]+)?")) return null;
        HttpURLConnection connection = open(path);
        byte[] bytes;
        try (InputStream input = connection.getInputStream()) {
            bytes = LookLibrary.bytes(input, 6 * 1024 * 1024);
        } finally {
            connection.disconnect();
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1100) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private static JSONObject json(String path) throws Exception {
        HttpURLConnection connection = open(path);
        try (InputStream input = connection.getInputStream()) {
            return new JSONObject(new String(LookLibrary.bytes(input, 3 * 1024 * 1024), StandardCharsets.UTF_8));
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(String path) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(ORIGIN + path).openConnection();
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(25000);
        connection.setInstanceFollowRedirects(false);
        int status = connection.getResponseCode();
        if (status != 200) {
            connection.disconnect();
            throw new java.io.IOException("索尼云创返回 HTTP " + status);
        }
        return connection;
    }
}
