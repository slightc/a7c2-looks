package app.a7c2.looks;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.util.Base64;
import android.util.JsonReader;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

final class LookCodec {
    private static final byte[] ICON = ascii("A7ICLK02");
    private static final byte[] FULL = ascii("A7F3LOOK");
    private static final String FORMAT = "native-5x9x9-s7-planar";
    private static final int TABLE = 1215;

    static final class Imported {
        final String name;
        final byte[] packet;

        Imported(String name, byte[] packet) {
            this.name = name;
            this.packet = packet;
        }
    }

    static Imported read(InputStream stream) throws Exception {
        JSONObject recipe = new JSONObject();
        try (JsonReader reader = new JsonReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                switch (key) {
                    case "schema": case "name": case "base": case "table_format": case "table_base64":
                        recipe.put(key, reader.nextString());
                        break;
                    case "target": case "menu_icon": case "edit_native": case "native_photo":
                        recipe.put(key, readSmall(reader, 0));
                        break;
                    default:
                        reader.skipValue();
                }
            }
            reader.endObject();
            if (reader.peek() != android.util.JsonToken.END_DOCUMENT) throw bad("文件末尾有额外数据");
        }
        JSONObject target = recipe.getJSONObject("target");
        String schema = recipe.getString("schema");
        if (!("a7c2-creative-look/1".equals(schema) || "a7c2-creative-look/2".equals(schema))
                || !FORMAT.equals(recipe.optString("table_format")) || !"ST".equals(recipe.optString("base"))
                || !"ILCE-7CM2".equals(target.optString("model")) || !"2.01".equals(target.optString("firmware"))) {
            throw bad("只支持 ILCE-7CM2 2.01 的 ST A7Look");
        }
        String name = checkedName(recipe.getString("name"));
        byte[] table = Base64.decode(recipe.getString("table_base64"), Base64.DEFAULT);
        validateTable(table);
        JSONObject full = recipe.optJSONObject("edit_native");
        JSONObject nativePhoto = recipe.optJSONObject("native_photo");
        boolean dense = schema.endsWith("/2");
        if (dense != (full != null) || (dense && nativePhoto != null)) throw bad("A7Look 色彩阶段不匹配");
        byte[] color = dense ? full(table, full) : legacy(table, nativePhoto);
        JSONObject icon = recipe.optJSONObject("menu_icon");
        if (icon == null) return new Imported(name, color);
        if (!"a7c2-menu-icon/1".equals(icon.optString("schema"))) throw bad("不支持此图标格式");
        byte[] png = Base64.decode(icon.getString("png_base64"), Base64.DEFAULT);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(png, 0, png.length, bounds);
        if (png.length > 16384 || bounds.outWidth != 26 || bounds.outHeight != 19
                || !"image/png".equals(bounds.outMimeType)) throw bad("图标必须是 26 × 19 PNG");
        Bitmap image = BitmapFactory.decodeByteArray(png, 0, png.length);
        if (image == null) throw bad("无法读取图标");
        Bitmap small = Bitmap.createScaledBitmap(image, 22, 16, true);
        try {
            return new Imported(name, wrap(color, mask(image), mask(small)));
        } finally {
            small.recycle();
            image.recycle();
        }
    }

    private static Object readSmall(JsonReader r, int depth) throws Exception {
        if (depth > 8) throw bad("A7Look 数据层级过深");
        switch (r.peek()) {
            case BEGIN_OBJECT:
                JSONObject object = new JSONObject();
                r.beginObject();
                while (r.hasNext()) {
                    if (object.length() > 32) throw bad("A7Look 字段过多");
                    object.put(r.nextName(), readSmall(r, depth + 1));
                }
                r.endObject();
                return object;
            case BEGIN_ARRAY:
                JSONArray array = new JSONArray();
                r.beginArray();
                while (r.hasNext()) {
                    if (array.length() >= 256) throw bad("A7Look 数组过长");
                    array.put(readSmall(r, depth + 1));
                }
                r.endArray();
                return array;
            case NUMBER: return new java.math.BigDecimal(r.nextString());
            case BOOLEAN: return r.nextBoolean();
            case NULL: r.nextNull(); return JSONObject.NULL;
            case STRING:
                String value = r.nextString();
                if (value.length() > 24000) throw bad("A7Look 字段过长");
                return value;
            default: throw bad("无效的 A7Look 数据");
        }
    }

    private static byte[] full(byte[] table, JSONObject fit) throws Exception {
        if (!"a7c2-edit-native-fit/1".equals(fit.optString("schema"))
                || !"native-point128-at-least-point127".equals(fit.optString("gamma_endpoint_policy"))) {
            throw bad("不支持此原生色彩阶段");
        }
        int[] axis = ints(fit.getJSONArray("gamma_7805_x"), 128, 0, 65535 * 32);
        monotone(axis, true);
        if (axis[127] != 65535 * 32) throw bad("Gamma 轴终点无效");
        JSONObject baseline = fit.getJSONObject("baseline"), fitted = fit.getJSONObject("fitted");
        byte[] before = parameters(baseline), after = parameters(fitted);
        for (int i = 0; i < 276; i++) {
            if ((i < 24 || i >= 216) && before[i] != after[i]) throw bad("矩阵通用字段不匹配");
        }
        ByteBuffer result = buffer(3387);
        result.put(FULL).put(table).put(ascii("A7C2ED03")).putInt(2152);
        result.put(hex(fit.getString("reference_sha256"), 32));
        for (int value : axis) result.putInt(value);
        return result.put(before).put(after).array();
    }

    private static byte[] parameters(JSONObject fit) throws Exception {
        ByteBuffer out = buffer(804).put(hex(fit.getString("matrix_780f_hex"), 276));
        for (int v : ints(fit.getJSONArray("cc1_direct_raw"), 8, -32768, 32767)) out.putShort((short) v);
        int[] gamma = ints(fit.getJSONArray("gamma_7806_y"), 128, 0, 0x3ffff);
        monotone(gamma, false);
        for (int v : gamma) out.putInt(v);
        return out.array();
    }

    private static byte[] legacy(byte[] table, JSONObject photo) throws Exception {
        ByteBuffer out = buffer(1324).put(table);
        if (photo == null) return out.array();
        JSONObject basis = photo.getJSONObject("runtime_basis");
        if (!"a7c2-photo-q10-endpoint-uniform-matrix/1".equals(basis.optString("schema"))) throw bad("不支持此旧版照片阶段");
        out.put((byte) 1);
        for (int v : ints(basis.getJSONArray("tone_q10"), 3, -1024, 1024)) out.putShort((short) v);
        JSONArray matrices = basis.getJSONArray("matrix_planes"), chroma = basis.getJSONArray("chroma_planes");
        if (matrices.length() != 3 || chroma.length() != 3) throw bad("照片阶段平面数量无效");
        for (int i = 0; i < 3; i++) {
            int[] m = ints(matrices.getJSONArray(i), 6, -2048, 2048);
            for (int k = 0; k < 3; k++) {
                int a = m[k * 2], b = m[k * 2 + 1], j = 0;
                if (Math.abs(a + b) > 2048) throw bad("照片阶段矩阵超出范围");
                for (int c = 0; c < 3; c++) out.putShort((short) (c == k ? a + b : j++ == 0 ? -a : -b));
            }
        }
        for (int i = 0; i < 3; i++) {
            for (int v : ints(chroma.getJSONArray(i), 8, -1024, 1024)) out.putShort((short) v);
        }
        return out.array();
    }

    static byte[] gridPacket(byte[] table) throws Exception {
        validateTable(table);
        return legacy(table, null);
    }

    static byte[] color(byte[] packet) {
        return hasIcon(packet) ? Arrays.copyOfRange(packet, 16,
                16 + ByteBuffer.wrap(packet, 8, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()) : packet;
    }

    static Bitmap iconBitmap(byte[] packet) {
        if (!hasIcon(packet)) return null;
        int start = 16 + color(packet).length;
        int[] pixels = new int[26 * 19];
        for (int i = 0; i < pixels.length; i++) {
            int gray = packet[start + i] & 255;
            pixels[i] = 0xff000000 | gray * 0x010101;
        }
        return Bitmap.createBitmap(pixels, 26, 19, Bitmap.Config.ARGB_8888);
    }

    static byte[] stIcon(byte[] packet, byte[] st) {
        int start = 16 + color(st).length;
        return wrap(color(packet), Arrays.copyOfRange(st, start, start + 494),
                Arrays.copyOfRange(st, start + 494, st.length));
    }

    static boolean hasIcon(byte[] packet) { return starts(packet, ICON); }
    static boolean isFull(byte[] packet) { return starts(color(packet), FULL); }

    static String checkedName(String name) {
        String value = name.trim();
        if (value.isEmpty() || value.getBytes(StandardCharsets.UTF_8).length > 63
                || value.codePoints().anyMatch(Character::isISOControl)) throw bad("机内名称需为 1–63 个 UTF‑8 字节");
        return value;
    }

    static byte[] display(byte[] packet, String text, boolean remove) {
        if (remove) return color(packet);
        if (text.isEmpty()) return packet;
        if (text.codePointCount(0, text.length()) > 4 ||
                !text.codePoints().allMatch(cp -> Character.isLetterOrDigit(cp) || cp == '+' || cp == '-')) {
            throw bad("图标缩写支持 1–4 个字母、数字或汉字，以及 +、-");
        }
        return wrap(color(packet), render(text, 26, 19), render(text, 22, 16));
    }

    private static byte[] render(String text, int width, int height) {
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(image);
            canvas.drawColor(Color.BLACK);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.WHITE);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(height * .8f);
            if (paint.measureText(text) > width - 2) paint.setTextScaleX((width - 2) / paint.measureText(text));
            Rect bounds = new Rect();
            paint.getTextBounds(text, 0, text.length(), bounds);
            canvas.drawText(text, (width - paint.measureText(text)) / 2, (height - bounds.height()) / 2f - bounds.top, paint);
            return mask(image);
        } finally {
            image.recycle();
        }
    }

    private static byte[] mask(Bitmap image) {
        int width = image.getWidth(), height = image.getHeight();
        byte[] mask = new byte[width * height];
        boolean any = false;
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int pixel = image.getPixel(x, y);
            int gray = (Color.red(pixel) * 77 + Color.green(pixel) * 150 + Color.blue(pixel) * 29) >> 8;
            int value = gray * Color.alpha(pixel) / 255;
            mask[y * width + x] = (byte) value;
            any |= value != 0;
        }
        if (!any) throw bad("图标为空");
        return mask;
    }

    private static byte[] wrap(byte[] color, byte[] large, byte[] small) {
        return buffer(16 + color.length + 846).put(ICON).putInt(color.length).putInt(846)
                .put(color).put(large).put(small).array();
    }

    static String digest(byte[] bytes) throws Exception {
        return hexString(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    static String hexString(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    private static void monotone(int[] values, boolean strict) {
        if (values[0] != 0) throw bad("Gamma 需从零开始");
        for (int i = 1; i < values.length; i++) {
            if (strict ? values[i] <= values[i - 1] : values[i] < values[i - 1]) throw bad("Gamma 轴或曲线无效");
        }
    }

    private static int[] ints(JSONArray array, int size, int min, int max) throws Exception {
        if (array.length() != size) throw bad("色彩系数量不符");
        int[] result = new int[size];
        for (int i = 0; i < size; i++) {
            Object item = array.get(i);
            if (!(item instanceof Number)) throw bad("无效色彩系数");
            int v = new java.math.BigDecimal(item.toString()).intValueExact();
            if (v < min || v > max) throw bad("色彩系数超出范围");
            result[i] = v;
        }
        return result;
    }

    private static byte[] hex(String value, int length) {
        if (value.length() != length * 2 || !value.matches("[0-9a-f]+")) throw bad("原生色彩数据无效");
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return bytes;
    }

    private static void validateTable(byte[] table) {
        if (table.length != TABLE) throw bad("色彩网格长度无效");
        for (byte b : table) if (b < -64 || b > 63) throw bad("色彩网格系数超出范围");
    }

    private static boolean starts(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if (bytes[i] != prefix[i]) return false;
        return true;
    }

    private static ByteBuffer buffer(int size) { return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN); }
    private static byte[] ascii(String value) { return value.getBytes(StandardCharsets.US_ASCII); }
    private static IllegalArgumentException bad(String message) { return new IllegalArgumentException(message); }
}
