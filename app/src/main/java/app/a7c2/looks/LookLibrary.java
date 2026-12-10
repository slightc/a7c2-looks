package app.a7c2.looks;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class LookLibrary {
    static final class Entry {
        final String id, name, source, cameraName, icon, originalIconLabel;
        final boolean removeIcon, builtIn;
        final byte[] packet;
        final long sourceBytes;

        Entry(String id, String name, String source, String cameraName, String icon, String originalIconLabel,
              boolean removeIcon, boolean builtIn, byte[] packet, long sourceBytes) {
            this.id = id;
            this.name = name;
            this.source = source;
            this.cameraName = cameraName;
            this.icon = icon;
            this.originalIconLabel = originalIconLabel;
            this.removeIcon = removeIcon;
            this.builtIn = builtIn;
            this.packet = packet;
            this.sourceBytes = sourceBytes;
        }

        String iconText(String abbreviation, boolean useSt) {
            if (useSt) return "ST";
            if (!abbreviation.isEmpty()) return abbreviation;
            if (!LookCodec.hasIcon(packet)) return "ST";
            return originalIconLabel.isEmpty() ? "原图标" : originalIconLabel;
        }
    }

    private final Context context;
    private final File directory;

    LookLibrary(Context context) {
        this.context = context;
        directory = new File(context.getFilesDir(), "looks");
    }

    synchronized List<Entry> list() throws Exception {
        List<Entry> entries = new ArrayList<>();
        JSONArray catalog = new JSONArray(new String(asset("looks.json"), StandardCharsets.UTF_8));
        for (int i = 0; i < catalog.length() - 1; i++) {
            JSONObject row = catalog.getJSONObject(i);
            byte[] packet = asset(row.getString("asset"));
            if (!row.getString("sha256").equals(LookCodec.digest(packet))) {
                throw new IOException("原装滤镜校验失败");
            }
            String name = row.getString("name");
            String id = id(packet);
            entries.add(read(id, new Entry(id, name, "原装", name, "", row.optString("icon_label"), false, true, packet, row.optLong("source_bytes"))));
        }
        File[] files = directory.listFiles((folder, name) -> name.matches("[a-f0-9]{64}\\.json"));
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            for (File file : files) {
                String id = file.getName().substring(0, 64);
                if (entries.stream().noneMatch(e -> e.id.equals(id))) entries.add(read(id, null));
            }
        }
        return entries;
    }

    synchronized Entry find(String id) throws Exception {
        for (Entry entry : list()) if (entry.id.equals(id)) return entry;
        return null;
    }

    synchronized boolean add(LookCodec.Imported look, String source) throws Exception {
        return add(look, source, 0);
    }

    synchronized boolean add(LookCodec.Imported look, String source, long sourceBytes) throws Exception {
        String id = id(look.packet);
        Entry existing = find(id);
        if (existing != null) {
            if (existing.sourceBytes <= 0 && sourceBytes > 0) {
                save(new Entry(existing.id, existing.name, existing.source, existing.cameraName, existing.icon,
                        existing.originalIconLabel, existing.removeIcon, existing.builtIn, existing.packet, sourceBytes));
            }
            return false;
        }
        save(new Entry(id, look.name, source, look.name, "", look.iconLabel, false, false, look.packet, sourceBytes));
        return true;
    }

    synchronized void remove(Entry entry) throws IOException {
        if (entry.builtIn) throw new IOException("内置滤镜不能删除");
        AtomicFile file = new AtomicFile(new File(directory, entry.id + ".json"));
        file.delete();
        if (file.getBaseFile().exists()) throw new IOException("未能删除滤镜");
    }

    synchronized void rename(String id, String title) throws Exception {
        Entry entry = find(id);
        if (entry == null) throw new IOException("滤镜已不存在");
        if (entry.builtIn) throw new IOException("内置滤镜的标题不能修改");
        String name = title.trim();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 120
                || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("请输入 1–120 个字符的标题");
        }
        if (name.equals(entry.name)) return;
        save(new Entry(entry.id, name, entry.source, entry.cameraName, entry.icon,
                entry.originalIconLabel, entry.removeIcon, entry.builtIn, entry.packet, entry.sourceBytes));
    }

    synchronized void display(Entry old, String cameraName, String icon, boolean removeIcon) throws Exception {
        String name = LookCodec.checkedName(cameraName);
        LookCodec.display(old.packet, icon, removeIcon);
        save(new Entry(old.id, old.name, old.source, name, icon, old.originalIconLabel, removeIcon, old.builtIn, old.packet, old.sourceBytes));
    }

    byte[] asset(String name) throws IOException {
        try (InputStream input = context.getAssets().open(name)) {
            return bytes(input, 64000);
        }
    }

    private Entry read(String id, Entry fallback) throws Exception {
        AtomicFile file = new AtomicFile(new File(directory, id + ".json"));
        if (!file.getBaseFile().exists() && fallback != null) return fallback;
        try (InputStream input = file.openRead()) {
            JSONObject data = new JSONObject(new String(bytes(input, 32000), StandardCharsets.UTF_8));
            byte[] packet = Base64.decode(data.getString("packet"), Base64.NO_WRAP);
            if (!id.equals(id(packet))) throw new IOException("滤镜库文件校验失败");
            return new Entry(id, data.getString("name"), data.getString("source"),
                    data.getString("camera_name"), data.optString("icon"),
                    data.optString("original_icon_label", fallback == null ? "" : fallback.originalIconLabel),
                    data.optBoolean("remove_icon"),
                    fallback != null, packet, data.optLong("source_bytes", fallback == null ? 0 : fallback.sourceBytes));
        }
    }

    private void save(Entry entry) throws Exception {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建滤镜库");
        JSONObject data = new JSONObject().put("name", entry.name).put("source", entry.source)
                .put("camera_name", entry.cameraName).put("icon", entry.icon).put("remove_icon", entry.removeIcon)
                .put("original_icon_label", entry.originalIconLabel).put("source_bytes", entry.sourceBytes)
                .put("packet", Base64.encodeToString(entry.packet, Base64.NO_WRAP));
        AtomicFile file = new AtomicFile(new File(directory, entry.id + ".json"));
        FileOutputStream output = file.startWrite();
        try {
            output.write(data.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (Exception error) {
            file.failWrite(output);
            throw error;
        }
    }

    static String id(byte[] packet) throws Exception { return LookCodec.digest(LookCodec.color(packet)); }

    static byte[] bytes(InputStream input, long limit) throws IOException {
        try (InputStream bounded = limited(input, limit); ByteArrayOutputStream result = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = bounded.read(buffer)) != -1) result.write(buffer, 0, count);
            return result.toByteArray();
        }
    }

    static InputStream limited(InputStream input, long limit) {
        return new FilterInputStream(input) {
            private long count;
            private void check(int read) throws IOException {
                if (read > 0 && (count += read) > limit) throw new IOException("文件超过大小限制");
            }
            @Override public int read() throws IOException {
                int value = in.read();
                check(value == -1 ? 0 : 1);
                return value;
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                int read = in.read(bytes, offset, length);
                check(read);
                return read;
            }
        };
    }
}
