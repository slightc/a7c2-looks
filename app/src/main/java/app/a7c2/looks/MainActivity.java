package app.a7c2.looks;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.util.LruCache;
import android.text.TextUtils;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private enum Page { LIBRARY, CLOUD, CAMERA, SETTINGS }
    private enum Mode { CONNECT, STATUS, WRITE, RESTORE }
    private static final int BACK = 0xfff3f5f8, INK = 0xff151b26, MUTED = 0xff536276;
    private static final int WHITE = 0xffffffff, BLUE = 0xff1459c6, SELECTED = 0xffe6efff;
    private static final int SURFACE = 0xffe9eef5, NOTICE = 0xffe8f1ff;
    private static final int IMPORT = 30, CUBE = 31, REFERENCE = 32, CLOUD_REFERENCE = 33;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private SharedPreferences settings;
    private LookLibrary library;
    private PreviewCache previews;
    private CloudSampleCache cloudSamples;
    private ScrollView scroller;
    private Page drawnPage;
    private String drawnDetail;
    private final int[] scrollPositions = new int[Page.values().length];
    private int sampleIndex;
    private final List<Runnable> visibleLoads = new ArrayList<>();
    private static final ExecutorService IMAGES = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> images = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };
    private LinearLayout content;
    private Page page = Page.LIBRARY;
    private String ip, selected, filter = "", cloudQuery = "", busy = "", status = "";
    private int slot = 1, cloudPage;
    private boolean moreCloud;
    private List<LookLibrary.Entry> looks = new ArrayList<>();
    private final List<JSONObject> posts = new ArrayList<>();
    private JSONObject cloudDetail;
    private Bitmap cloudSample, generatedCloudSample;
    private JSONObject pendingCloudReference;
    private final Map<String, GalleryCard> cloudCards = new HashMap<>();
    private final Map<String, String> cloudSampleErrors = new HashMap<>();
    private final Set<String> cloudSampleJobs = new HashSet<>();
    private LinearLayout cloudSamplePanel;
    private String sampleId = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setStatusBarColor(BACK);
        getWindow().setNavigationBarColor(BACK);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        settings = getSharedPreferences("camera", MODE_PRIVATE);
        library = new LookLibrary(getApplicationContext());
        previews = new PreviewCache(getApplicationContext());
        cloudSamples = new CloudSampleCache(getApplicationContext());
        ip = settings.getString("ip", "");
        selected = settings.getString("look", "");
        if (state != null) {
            page = Page.valueOf(state.getString("page", Page.LIBRARY.name()));
            slot = state.getInt("slot", 1);
            String pending = state.getString("pending_cloud_reference");
            if (pending != null) try { pendingCloudReference = new JSONObject(pending); }
            catch (org.json.JSONException ignored) {}
        }
        refreshLibrary();
        show();
        if (page == Page.CLOUD && pendingCloudReference == null) loadCloud(false);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("page", page.name());
        out.putInt("slot", slot);
        if (pendingCloudReference != null) out.putString("pending_cloud_reference", pendingCloudReference.toString());
        super.onSaveInstanceState(out);
    }

    private void refreshLibrary() {
        try {
            looks = library.list();
            if (current() == null && !looks.isEmpty()) selected = looks.get(0).id;
        } catch (Exception error) {
            status = detail(error);
        }
    }

    private void select(LookLibrary.Entry entry) {
        selected = entry.id;
        settings.edit().putString("look", selected).apply();
    }

    private LookLibrary.Entry current() {
        for (LookLibrary.Entry entry : looks) if (entry.id.equals(selected)) return entry;
        return null;
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private GradientDrawable background(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(16));
        return drawable;
    }

    private TextView label(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private TextView title(String value, int size) {
        TextView view = label(value, size, INK);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private Button button(String value, int color, Runnable action) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextColor(color == BLUE ? WHITE : INK);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setMinHeight(dp(48));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setTranslationZ(0);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(color == BLUE ? 0x36ffffff : 0x180b3676), background(color), null));
        button.setEnabled(busy.isEmpty());
        button.setAlpha(busy.isEmpty() ? 1f : .55f);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private void add(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        parent.addView(child, params);
    }

    private void cells(LinearLayout parent, Button... buttons) {
        for (int i = 0; i < buttons.length; i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) params.leftMargin = dp(6);
            parent.addView(buttons[i], params);
        }
    }

    private LinearLayout panel(int color) {
        LinearLayout panel = column();
        panel.setBackground(background(color));
        panel.setPadding(dp(15), dp(12), dp(15), dp(14));
        return panel;
    }

    private EditText input(String value, String hint) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setText(value);
        edit.setTextColor(INK);
        edit.setHintTextColor(MUTED);
        edit.setHint(hint);
        android.graphics.drawable.StateListDrawable field = new android.graphics.drawable.StateListDrawable();
        field.addState(new int[]{android.R.attr.state_focused}, inputBorder(BLUE, 2));
        field.addState(new int[]{}, inputBorder(0xffb5c2d2, 1));
        edit.setBackground(field);
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        edit.setMinHeight(dp(48));
        edit.setElevation(0);
        edit.setStateListAnimator(null);
        return edit;
    }

    private GradientDrawable inputBorder(int stroke, int width) {
        GradientDrawable border = new GradientDrawable();
        border.setColor(WHITE);
        border.setCornerRadius(dp(8));
        border.setStroke(dp(width), stroke);
        return border;
    }

    private void navigate(Page next) {
        page = next;
        status = "";
        if (next == Page.CLOUD && cloudPage == 0) loadCloud(false);
        else show();
    }

    private void show() {
        if (scroller != null && drawnPage != null && drawnDetail == null) {
            scrollPositions[drawnPage.ordinal()] = scroller.getScrollY();
        }
        ScrollView scroll = new ScrollView(this);
        visibleLoads.clear();
        cloudCards.clear();
        cloudSamplePanel = null;
        scroller = scroll;
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> loadVisibleImages());
        drawnPage = page;
        drawnDetail = page == Page.CLOUD && cloudDetail != null ? cloudDetail.optString("id") : null;
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(BACK);
        content = column();
        content.setPadding(dp(16), dp(10), dp(16), dp(24));
        scroll.addView(content);
        LinearLayout screen = column();
        screen.setBackgroundColor(BACK);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        View separator = new View(this);
        separator.setBackgroundColor(0xffdde4ed);
        screen.addView(separator, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout nav = row();
        nav.setBackgroundColor(WHITE);
        nav.setPadding(dp(12), dp(4), dp(12), dp(5));
        tab(nav, "滤镜库", Page.LIBRARY);
        tab(nav, "索尼云创", Page.CLOUD);
        tab(nav, "相机", Page.CAMERA);
        tab(nav, "设置", Page.SETTINGS);
        screen.addView(nav, new LinearLayout.LayoutParams(-1, dp(61)));
        setContentView(screen);

        String heading;
        switch (page) {
            case LIBRARY: heading = "滤镜库"; break;
            case CLOUD: heading = drawnDetail == null ? "索尼云创" : ""; break;
            case CAMERA: heading = "相机"; break;
            default: heading = "设置"; break;
        }
        if (!heading.isEmpty()) {
            TextView header = title(heading, 34);
            if (android.os.Build.VERSION.SDK_INT >= 28) header.setAccessibilityHeading(true);
            add(content, header, 0);
        }
        String feedback = busy.isEmpty() ? status : busy;
        if (!feedback.isEmpty()) {
            LinearLayout notice = panel(NOTICE);
            add(notice, label(feedback, 15, INK), 0);
            add(content, notice, 12);
        }
        switch (page) {
            case LIBRARY: libraryView(); break;
            case CLOUD: cloudView(); break;
            case CAMERA: cameraView(); break;
            case SETTINGS: settingsView(); break;
        }
        final int restore = drawnDetail == null ? scrollPositions[page.ordinal()] : 0;
        scroll.post(() -> {
            if (scroller != scroll) return;
            if (restore > 0) scroll.scrollTo(0, restore);
            loadVisibleImages();
        });
    }

    private void tab(LinearLayout bar, String name, Page target) {
        int tint = page == target ? BLUE : MUTED;
        LinearLayout item = column();
        item.setGravity(Gravity.CENTER);
        item.setBackground(page == target ? background(SELECTED) : background(WHITE));
        item.addView(new SectionIcon(this, target.ordinal(), tint), new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView caption = label(name, 12, tint);
        caption.setGravity(Gravity.CENTER);
        item.addView(caption);
        item.setContentDescription(name);
        item.setSelected(page == target);
        item.setFocusable(true);
        item.setOnClickListener(view -> { if (busy.isEmpty()) navigate(target); });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        params.leftMargin = dp(3);
        params.rightMargin = dp(3);
        bar.addView(item, params);
    }

    private void libraryView() {
        EditText search = input(filter, "搜索本机滤镜");
        add(content, searchBar(search, "筛选", () -> {
            filter = search.getText().toString().trim();
            if (scroller != null) scroller.scrollTo(0, 0);
            show();
        }), 12);
        String query = filter.toLowerCase(Locale.ROOT);
        LinearLayout line = null;
        int count = 0;
        for (LookLibrary.Entry entry : looks) {
            if (!query.isEmpty() && !(entry.name + " " + entry.cameraName + " " + entry.source)
                    .toLowerCase(Locale.ROOT).contains(query)) continue;
            if (count % 2 == 0) line = galleryRow();
            galleryCell(line, localCard(entry), count++ % 2);
        }
        closeRow(line, count);
        if (count == 0) add(content, label("没有匹配的滤镜。", 16, MUTED), 16);
    }

    private LinearLayout galleryRow() {
        LinearLayout line = row();
        line.setGravity(Gravity.TOP);
        add(content, line, 12);
        return line;
    }

    private void galleryCell(LinearLayout row, View view, int column) {
        LinearLayout.LayoutParams width = new LinearLayout.LayoutParams(0, -2, 1);
        if (column != 0) width.leftMargin = dp(12);
        row.addView(view, width);
    }

    private void closeRow(LinearLayout line, int count) {
        if (line != null && count % 2 == 1) galleryCell(line, new View(this), 1);
    }

    private static final class GalleryCard {
        final LinearLayout root;
        final FrameLayout cover;
        final TextView placeholder;
        final ImageView image;
        GalleryCard(LinearLayout root, FrameLayout cover, TextView placeholder, ImageView image) {
            this.root = root; this.cover = cover; this.placeholder = placeholder; this.image = image;
        }
        void photo(Bitmap bitmap) {
            image.setImageBitmap(bitmap);
            image.setVisibility(View.VISIBLE);
            placeholder.setVisibility(View.GONE);
        }
    }

    private GalleryCard galleryCard(String name, String note, String empty, View more, String size) {
        LinearLayout card = column();
        card.setBackground(background(WHITE));
        card.setClipToOutline(true);
        FrameLayout cover = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = View.MeasureSpec.getSize(widthSpec);
                int height = Math.round(width * 1.08f);
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            }
        };
        cover.setBackgroundColor(SURFACE);
        ImageView picture = new ImageView(this);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.setVisibility(View.GONE);
        cover.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        TextView placeholder = label(empty, 14, MUTED);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setPadding(dp(10), dp(10), dp(10), dp(10));
        cover.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
        add(card, cover, 0);

        LinearLayout caption = column();
        caption.setPadding(dp(12), dp(11), dp(12), dp(12));
        TextView captionTitle = title(name, 16);
        captionTitle.setLines(2);
        captionTitle.setEllipsize(TextUtils.TruncateAt.END);
        add(caption, captionTitle, 0);
        TextView secondary = label(note, 12, MUTED);
        secondary.setSingleLine();
        secondary.setEllipsize(TextUtils.TruncateAt.END);
        secondary.setMinimumHeight(dp(22));
        if (more == null) {
            add(caption, secondary, 3);
        } else {
            LinearLayout footer = row();
            secondary.setGravity(Gravity.CENTER_VERTICAL);
            footer.addView(secondary, new LinearLayout.LayoutParams(0, -2, 1));
            footer.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
            caption.setPadding(dp(12), dp(11), dp(2), 0);
            add(caption, footer, 0);
        }
        if (!size.isEmpty()) {
            TextView fileSize = label(size, 11, MUTED);
            fileSize.setPadding(0, 0, 0, dp(8));
            add(caption, fileSize, 3);
        }
        add(card, caption, 0);
        return new GalleryCard(card, cover, placeholder, picture);
    }

    private View localCard(LookLibrary.Entry entry) {
        android.widget.ImageButton more = new android.widget.ImageButton(this);
        more.setImageResource(R.drawable.more_vertical);
        more.setColorFilter(MUTED);
        more.setScaleType(ImageView.ScaleType.CENTER);
        more.setPadding(0, 0, 0, 0);
        more.setContentDescription(entry.name + "，更多操作");
        more.setTooltipText("更多操作");
        more.setBackground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x180b3676), null, background(WHITE)));
        more.setEnabled(busy.isEmpty());
        more.setOnClickListener(anchor -> showLookMenu(entry, anchor));
        String subtitle = entry.iconText(entry.icon, entry.removeIcon) + " · " + entry.source;
        GalleryCard card = galleryCard(entry.name, subtitle, "生成预览", more,
                entry.sourceBytes > 0 ? "A7Look " + size(entry.sourceBytes) : "滤镜数据 " + size(entry.packet.length));
        String key = previews.key(entry);
        Bitmap thumbnail = images.get(key);
        if (thumbnail != null) card.photo(thumbnail);
        else bindImage(card, key, () -> previews.read(entry), "生成预览");
        card.cover.setContentDescription(entry.name + "，生成预览或比较原图");
        card.cover.setOnClickListener(view -> {
            if (!busy.isEmpty() || !key.equals(previews.key(entry))) return;
            Bitmap ready = images.get(key);
            if (ready != null) { compare(entry, ready); return; }
            card.cover.setTag(null);
            card.placeholder.setText("正在生成预览…");
            card.cover.setEnabled(false);
            IMAGES.execute(() -> {
                try {
                    Bitmap cached = previews.read(entry);
                    Bitmap bitmap = cached == null ? previews.generate(entry) : cached;
                    runOnUiThread(() -> {
                        if (isDestroyed() || !key.equals(previews.key(entry))) return;
                        images.put(key, bitmap);
                        card.photo(bitmap);
                        card.cover.setEnabled(true);
                        if (page == Page.LIBRARY && card.cover.isAttachedToWindow()) compare(entry, bitmap);
                    });
                } catch (Exception error) {
                    runOnUiThread(() -> {
                        card.cover.setEnabled(true);
                        card.placeholder.setText("重试生成");
                        android.widget.Toast.makeText(this, detail(error), android.widget.Toast.LENGTH_LONG).show();
                    });
                }
            });
        });
        return card.root;
    }

    private static final String WRITE_LOOK = "选用并写入槽位";
    private static final String LIVE_LOOK = "用手机相机预览";

    private void showLookMenu(LookLibrary.Entry entry, View anchor) {
        if (!busy.isEmpty()) return;
        android.widget.PopupMenu menu = new android.widget.PopupMenu(this, anchor, Gravity.END);
        menu.getMenu().add(WRITE_LOOK).setOnMenuItemClickListener(item -> {
            chooseForCamera(entry);
            return true;
        });
        menu.getMenu().add(LIVE_LOOK).setOnMenuItemClickListener(item -> {
            openLivePreview(entry);
            return true;
        });
        menu.getMenu().add("设置机内显示").setOnMenuItemClickListener(item -> {
            displayDialog(entry);
            return true;
        });
        if (!entry.builtIn) {
            menu.getMenu().add("修改标题").setOnMenuItemClickListener(item -> {
                renameDialog(entry);
                return true;
            });
            menu.getMenu().add("从滤镜库删除").setOnMenuItemClickListener(item -> {
                confirmDelete(entry);
                return true;
            });
        }
        menu.show();
    }

    private void chooseForCamera(LookLibrary.Entry entry) {
        select(entry);
        navigate(Page.CAMERA);
    }

    private void renameDialog(LookLibrary.Entry entry) {
        LinearLayout fields = column();
        fields.setPadding(dp(22), dp(5), dp(22), 0);
        EditText title = input(entry.name, "滤镜标题");
        title.selectAll();
        fields.addView(title);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("修改标题")
                .setView(fields).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                library.rename(entry.id, title.getText().toString());
            } catch (Exception error) {
                title.setError(detail(error));
                return;
            }
            dialog.dismiss();
            status = "已保存滤镜标题。";
            refreshLibrary();
            show();
        }));
        dialog.show();
    }

    private void confirmDelete(LookLibrary.Entry entry) {
        new AlertDialog.Builder(this).setTitle("删除「" + entry.name + "」？")
                .setMessage("删除手机滤镜库里的配方与预览。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> work("正在删除滤镜…", () -> {
                    library.remove(entry);
                    previews.remove(entry);
                    return () -> {
                        images.remove(previews.key(entry));
                        refreshLibrary();
                        settings.edit().putString("look", selected).apply();
                        status = "已从滤镜库删除。";
                    };
                })).show();
    }

    private interface BitmapLoader { Bitmap load() throws Exception; }

    private void bindImage(GalleryCard card, String key, BitmapLoader loader, String missing) {
        card.cover.setTag(key);
        loadCardImage(card, key, loader, missing);
    }

    private void loadCardImage(GalleryCard card, String key, BitmapLoader loader, String missing) {
        if (!key.equals(card.cover.getTag())) return;
        Bitmap known = images.get(key);
        if (known != null) { card.photo(known); return; }
        if (!card.cover.isAttachedToWindow() || !card.cover.getLocalVisibleRect(new android.graphics.Rect())) {
            visibleLoads.add(() -> loadCardImage(card, key, loader, missing));
            return;
        }
        IMAGES.execute(() -> {
            Bitmap bitmap = images.get(key);
            boolean failed = false;
            if (bitmap == null) try { bitmap = loader.load(); } catch (Exception error) { failed = true; }
            Bitmap result = bitmap;
            boolean error = failed;
            runOnUiThread(() -> {
                if (isDestroyed() || !key.equals(card.cover.getTag())) return;
                if (result != null) {
                    images.put(key, result);
                    card.photo(result);
                } else if (card.image.getVisibility() != View.VISIBLE && card.cover.isEnabled()) {
                    card.placeholder.setText(error ? "样张加载失败" : missing);
                }
            });
        });
    }

    private void loadVisibleImages() {
        if (visibleLoads.isEmpty()) return;
        List<Runnable> pending = new ArrayList<>(visibleLoads);
        visibleLoads.clear();
        for (Runnable load : pending) load.run();
    }

    private void compare(LookLibrary.Entry entry, Bitmap result) {
        try {
            Bitmap original = previews.original();
            PhotoCompare compare = new PhotoCompare(this, original, result);
            LinearLayout body = column();
            body.setPadding(dp(16), dp(4), dp(16), dp(8));
            body.addView(compare, new LinearLayout.LayoutParams(-1,
                    Math.min(dp(415), getResources().getDisplayMetrics().heightPixels / 2)));
            SeekBar slider = new SeekBar(this);
            slider.setMax(100);
            slider.setProgress(50);
            slider.setContentDescription("原图和滤镜预览的分割位置");
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) { compare.split(progress / 100f); }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            add(body, slider, 7);
            add(body, label("左侧原图 · 右侧滤镜预览。拖动滑块比较。", 13, MUTED), 3);
            add(body, label("手机模拟色彩 · 实际效果以相机为准", 12, MUTED), 5);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(body);
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle(entry.name)
                    .setView(scroll).setPositiveButton("完成", null).create();
            add(body, button(WRITE_LOOK, BLUE, () -> {
                dialog.dismiss();
                chooseForCamera(entry);
            }), 12);
            add(body, button(LIVE_LOOK, SURFACE, () -> {
                dialog.dismiss();
                openLivePreview(entry);
            }), 8);
            dialog.show();
        } catch (Exception error) {
            android.widget.Toast.makeText(this, detail(error), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private LinearLayout searchBar(EditText search, String label, Runnable action) {
        LinearLayout bar = row();
        search.setPadding(dp(14), 0, dp(12), 0);
        LinearLayout.LayoutParams field = new LinearLayout.LayoutParams(0, dp(48), 1);
        field.rightMargin = dp(8);
        bar.addView(search, field);
        bar.addView(button(label, SELECTED, action));
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((view, id, event) -> {
            if (id != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || !busy.isEmpty()) return false;
            action.run();
            return true;
        });
        return bar;
    }

    private void displayDialog(LookLibrary.Entry entry) {
        LinearLayout fields = column();
        fields.setPadding(dp(22), dp(5), dp(22), 0);
        EditText name = input(entry.cameraName, "机内名称");
        EditText icon = input(entry.icon, "图标缩写，留空沿用滤镜图标");
        CheckBox standard = new CheckBox(this);
        standard.setText("使用 ST 图标");
        standard.setChecked(entry.removeIcon);
        add(fields, label("机内名称 · 至多 63 个 UTF-8 字节", 14, MUTED), 0);
        add(fields, name, 2);
        add(fields, label("图标缩写 · 至多 4 个字符", 14, MUTED), 10);
        add(fields, icon, 2);
        add(fields, standard, 4);
        TextView iconPreview = label("", 14, MUTED);
        add(fields, iconPreview, 8);
        Runnable refresh = () -> iconPreview.setText("机内图标 · "
                + entry.iconText(icon.getText().toString().trim(), standard.isChecked()));
        refresh.run();
        standard.setOnCheckedChangeListener((view, checked) -> { icon.setEnabled(!checked); refresh.run(); });
        icon.setEnabled(!standard.isChecked());
        icon.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) { refresh.run(); }
            public void afterTextChanged(android.text.Editable text) {}
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("机内显示")
                .setView(fields).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                library.display(entry, name.getText().toString(), icon.getText().toString().trim(), standard.isChecked());
                dialog.dismiss();
                refreshLibrary();
                status = "已保存显示设置。下次将此滤镜写入槽位时应用。";
                show();
            } catch (Exception error) {
                icon.setError(detail(error));
            }
        }));
        dialog.show();
    }

    private void choose(int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        startActivityForResult(intent, request);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == CLOUD_REFERENCE) {
            JSONObject post = pendingCloudReference;
            pendingCloudReference = null;
            if (post != null && result == RESULT_OK && data != null && data.getData() != null) {
                generateCloudSample(post, data.getData());
            } else if (page == Page.CLOUD && cloudPage == 0 && cloudDetail == null) {
                loadCloud(false);
            }
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == REFERENCE) {
            replaceReference(uri);
        } else if (request == IMPORT) {
            work("正在读取 A7Look…", () -> {
                LookCodec.Imported look = LookCodec.read(open(uri, 64L * 1024 * 1024));
                boolean added = library.add(look, "文件导入", sourceSize(uri));
                return () -> added(look, added);
            });
        } else if (request == CUBE) {
            String file = filename(uri).replaceFirst("(?i)\\.cube$", "");
            EditText entry = input(file.equals("LUT 文件") ? "" : file, "滤镜名称");
            LinearLayout fields = column();
            fields.setPadding(dp(20), dp(6), dp(20), 0);
            add(fields, label("离线拟合适用于 ST / sRGB → sRGB 的 3D CUBE。强烈调色及 Log LUT 请先转换色彩空间。", 14, MUTED), 0);
            add(fields, entry, 8);
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle("离线转换 LUT")
                    .setView(fields).setNegativeButton("取消", null).setPositiveButton("转换", null).create();
            dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                try {
                    String name = LookCodec.checkedName(entry.getText().toString());
                    dialog.dismiss();
                    work("正在离线拟合色彩网格…", () -> {
                        byte[] table = CubeConverter.convert(open(uri, 24L * 1024 * 1024));
                        LookCodec.Imported look = new LookCodec.Imported(name, LookCodec.gridPacket(table));
                        boolean added = library.add(look, "CUBE 离线拟合");
                        return () -> added(look, added);
                    });
                } catch (Exception error) {
                    entry.setError(detail(error));
                }
            }));
            dialog.show();
        }
    }

    private void replaceReference(Uri uri) {
        final String name = uri == null ? "" : filename(uri);
        final List<LookLibrary.Entry> snapshot = new ArrayList<>(looks);
        work("正在准备参考图并重建预览…", () -> {
            Bitmap custom = uri == null ? null : ReferenceImages.read(getApplicationContext(),
                    open(uri, 160L * 1024 * 1024), name);
            PreviewCache.Batch batch;
            try { batch = previews.replaceReference(custom, snapshot); }
            finally { if (custom != null) custom.recycle(); }
            settings.edit().putString("reference_name", name).apply();
            return () -> {
                images.evictAll();
                status = "已更换参考图，已生成 " + batch.generated + " 张预览。";
                if (batch.remaining > 0) status += " 其余 " + batch.remaining + " 张已清除，可单独生成。";
                if (batch.failed > 0) status += " " + batch.failed + " 张生成失败，可重试。";
            };
        });
    }

    private InputStream open(Uri uri, long limit) throws Exception {
        InputStream input = getContentResolver().openInputStream(uri);
        if (input == null) throw new java.io.IOException("无法打开所选文件");
        return LookLibrary.limited(input, limit);
    }

    private long sourceSize(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0);
        } catch (RuntimeException ignored) {}
        return 0;
    }

    private String size(long bytes) {
        return android.text.format.Formatter.formatShortFileSize(this, bytes);
    }

    private String cloudSize(JSONObject look) {
        long bytes = look == null ? 0 : look.optLong("size");
        return bytes > 0 ? "A7Look " + size(bytes) : look == null ? "" : "A7Look 大小未知";
    }

    private String filename(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) {}
        return "LUT 文件";
    }

    private void added(LookCodec.Imported look, boolean added) {
        refreshLibrary();
        filter = "";
        page = Page.LIBRARY;
        try {
            LookLibrary.Entry saved = library.find(LookLibrary.id(look.packet));
            if (saved != null) select(saved);
        } catch (Exception ignored) {}
        status = added ? "已添加「" + look.name + "」。" : "相同配方已在滤镜库，原有名称和显示设置已保留。";
    }

    private void cloudView() {
        if (cloudDetail != null) {
            cloudDetailView(cloudDetail);
            return;
        }
        EditText search = input(cloudQuery, "搜索外观、风格或作者");
        add(content, searchBar(search, "搜索", () -> {
            cloudQuery = search.getText().toString().trim();
            loadCloud(false);
        }), 12);
        if (cloudPage == 0) add(content, button("加载云端滤镜", BLUE, () -> loadCloud(false)), 12);
        else if (posts.isEmpty()) add(content, label("没有找到匹配的滤镜。", 16, MUTED), 14);
        LinearLayout line = null;
        int count = 0;
        for (JSONObject post : posts) {
            if (count % 2 == 0) line = galleryRow();
            JSONObject look = CloudLooks.asset(post, "a7look");
            GalleryCard card = galleryCard(post.optString("title"), meta(post), "暂无样张", null, cloudSize(look));
            cloudCards.put(post.optString("id"), card);
            updateCloudCard(post, card, null);
            galleryCell(line, card.root, count++ % 2);
        }
        closeRow(line, count);
        if (moreCloud) add(content, button("加载更多", SURFACE, () -> loadCloud(true)), 12);
    }

    private void updateCloudCard(JSONObject post, GalleryCard card, Bitmap generated) {
        String id = post.optString("id");
        JSONObject sample = CloudLooks.asset(post, "sample");
        JSONObject look = CloudLooks.asset(post, "a7look");
        boolean running = cloudSampleJobs.contains(id);
        String error = cloudSampleErrors.get(id);
        String saved = sample == null && look != null ? cloudSamples.coverKey(post, look) : null;
        card.cover.setTag(null);
        card.cover.setEnabled(true);
        View.OnClickListener open = view -> { if (busy.isEmpty()) loadDetail(id); };
        card.root.getChildAt(1).setOnClickListener(open);
        card.cover.setOnClickListener(open);
        card.cover.setContentDescription(post.optString("title") + "，查看样张和详情");
        if (sample != null) {
            card.placeholder.setText("正在加载样张…");
            bindImage(card, "cloud-cover:" + sample.optString("id"),
                    () -> CloudLooks.sample(sample, true), "暂无样张");
        } else if (running || error != null || saved == null) {
            card.image.setImageDrawable(null);
            card.image.setVisibility(View.GONE);
            card.placeholder.setVisibility(View.VISIBLE);
            String message = running ? "正在生成样张…" : error != null ? "生成失败 · 点按重试"
                    : look == null ? "暂无样张" : "生成样张";
            card.placeholder.setText(message);
            card.cover.setContentDescription(post.optString("title") + "，" + message);
            if (error != null) card.cover.setTooltipText(error);
            else card.cover.setTooltipText(null);
            if (look != null) card.cover.setOnClickListener(view -> {
                if (busy.isEmpty() && !cloudSampleJobs.contains(id)) chooseCloudReference(post);
            });
        } else if (generated != null) {
            images.put(saved, generated);
            card.photo(generated);
        } else {
            card.placeholder.setText("正在加载样张…");
            bindImage(card, saved, () -> cloudSamples.read(post, look), "生成样张");
        }
    }

    private void cloudDetailView(JSONObject post) {
        add(content, button("返回搜索结果", SURFACE, () -> {
            cloudDetail = null;
            cloudSample = null;
            generatedCloudSample = null;
            if (cloudPage == 0) loadCloud(false);
            else show();
        }), 12);
        add(content, title(post.optString("title"), 25), 14);
        add(content, label(meta(post), 14, MUTED), 4);
        List<JSONObject> samples = samples(post);
        if (cloudSample != null && sampleId.equals(post.optString("id"))) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(cloudSample);
            image.setAdjustViewBounds(true);
            image.setMaxHeight(dp(320));
            image.setContentDescription("滤镜样片");
            add(content, image, 10);
        } else if (!samples.isEmpty()) {
            add(content, button("重试加载样张", SURFACE, () -> selectSample(post, samples, sampleIndex)), 10);
        }
        if (samples.size() > 1) {
            LinearLayout controls = row();
            int active = sampleIndex;
            cells(controls, button("上一张", SURFACE, () -> selectSample(post, samples, (active + samples.size() - 1) % samples.size())),
                    button("下一张", SURFACE, () -> selectSample(post, samples, (active + 1) % samples.size())));
            add(content, controls, 9);
            add(content, label("样张 " + (active + 1) + " / " + samples.size(), 13, MUTED), 5);
        }
        JSONObject asset = CloudLooks.asset(post, "a7look");
        if (asset != null) {
            add(content, label(cloudSize(asset), 13, MUTED), 6);
            cloudSamplePanel = column();
            add(content, cloudSamplePanel, 0);
            showGeneratedSample(post, asset);
        }
        String description = post.optString("description");
        if (!description.isEmpty()) add(content, label(description, 15, INK), 12);
        String attribution = post.optString("attribution");
        if (!attribution.isEmpty()) add(content, label(attribution, 13, MUTED), 8);
        if (asset == null) {
            add(content, label("作者未提供可下载的 A7Look。", 15, MUTED), 12);
        } else {
            String cloudKey = "cloud:" + asset.optString("sha256", asset.optString("id"));
            String savedId = settings.getString(cloudKey, "");
            LookLibrary.Entry saved = looks.stream().filter(e -> e.id.equals(savedId)).findFirst().orElse(null);
            if (saved != null) {
                add(content, button("已添加 · 在滤镜库查看", SELECTED, () -> {
                    select(saved);
                    filter = "";
                    navigate(Page.LIBRARY);
                }), 14);
                return;
            }
            add(content, button("添加到滤镜库", BLUE, () -> work("正在下载并校验滤镜…", () -> {
                LookCodec.Imported look = CloudLooks.download(asset);
                boolean added = library.add(look, "云端 · " + post.optString("display_name", "索尼云创"), asset.optLong("size"));
                settings.edit().putString(cloudKey, LookLibrary.id(look.packet)).apply();
                return () -> added(look, added);
            })), 14);
        }
    }

    private void showGeneratedSample(JSONObject post, JSONObject asset) {
        LinearLayout panel = cloudSamplePanel;
        if (panel == null) return;
        panel.removeAllViews();
        String id = post.optString("id");
        boolean generating = cloudSampleJobs.contains(id);
        if (generating && generatedCloudSample == null) {
            add(panel, label("正在处理样张…", 14, MUTED), 10);
            return;
        }
        String problem = cloudSampleErrors.get(id);
        if (problem != null) add(panel, label(problem, 13, MUTED), 8);
        if (generatedCloudSample == null) {
            add(panel, button("生成样张", SURFACE, () -> chooseCloudReference(post)), 10);
            if (cloudSamples.coverKey(post, asset) != null) {
                add(panel, button("清除生成样张", SURFACE, () -> clearCloudSample(post, asset)), 8);
            }
            return;
        }
        add(panel, title("本机生成样张", 16), 16);
        ImageView image = new ImageView(this);
        image.setImageBitmap(generatedCloudSample);
        image.setAdjustViewBounds(true);
        image.setMaxHeight(dp(320));
        image.setContentDescription("本机生成的滤镜样张");
        add(panel, image, 8);
        if (generating) {
            add(panel, label("正在处理样张…", 14, MUTED), 10);
            return;
        }
        LinearLayout controls = row();
        cells(controls, button("重新生成", SURFACE, () -> chooseCloudReference(post)),
                button("清除样张", SURFACE, () -> clearCloudSample(post, asset)));
        add(panel, controls, 8);
    }

    private void chooseCloudReference(JSONObject post) {
        new AlertDialog.Builder(this).setTitle("选择样张参考图")
                .setItems(new String[]{"使用当前参考图", "从相册选图"}, (dialog, which) -> {
                    if (which == 0) generateCloudSample(post, null);
                    else {
                        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
                        pendingCloudReference = post;
                        try { startActivityForResult(picker, CLOUD_REFERENCE); }
                        catch (android.content.ActivityNotFoundException error) {
                            pendingCloudReference = null;
                            cloudSampleErrors.put(post.optString("id"), "找不到可选图的相册应用。");
                            refreshCloudSample(post, null);
                        }
                    }
                }).setNegativeButton("取消", null).show();
    }

    private void generateCloudSample(JSONObject post, Uri uri) {
        JSONObject asset = CloudLooks.asset(post, "a7look");
        if (asset == null) return;
        cloudSampleWork(post, asset, () -> {
            Bitmap reference = uri == null ? previews.original()
                    : ReferenceImages.read(getApplicationContext(), open(uri, 160L * 1024 * 1024), filename(uri));
            try { return cloudSamples.generate(post, asset, reference); }
            finally { reference.recycle(); }
        });
    }

    private void clearCloudSample(JSONObject post, JSONObject asset) {
        cloudSampleWork(post, asset, () -> {
            cloudSamples.clear(post, asset);
            return null;
        });
    }

    private void cloudSampleWork(JSONObject post, JSONObject asset, BitmapLoader action) {
        String id = post.optString("id");
        if (!cloudSampleJobs.add(id)) return;
        String oldKey = cloudSamples.coverKey(post, asset);
        cloudSampleErrors.remove(id);
        refreshCloudSample(post, null);
        IO.execute(() -> {
            Bitmap output = null;
            String problem = null;
            try { output = action.load(); }
            catch (Exception error) { problem = detail(error); }
            catch (OutOfMemoryError error) { problem = "内存不足，无法处理这张参考图"; }
            Bitmap result = output;
            String error = problem;
            runOnUiThread(() -> {
                cloudSampleJobs.remove(id);
                if (isDestroyed()) {
                    if (result != null) result.recycle();
                    return;
                }
                if (error != null) cloudSampleErrors.put(id, error);
                else {
                    if (oldKey != null) images.remove(oldKey);
                    if (cloudDetail != null && id.equals(cloudDetail.optString("id"))) {
                        generatedCloudSample = result;
                    }
                }
                if (page == Page.CLOUD && cloudPage == 0 && cloudDetail == null && busy.isEmpty()) {
                    loadDetail(id);
                    return;
                }
                refreshCloudSample(post, result);
            });
        });
    }

    private void refreshCloudSample(JSONObject post, Bitmap rendered) {
        String id = post.optString("id");
        GalleryCard card = cloudCards.get(id);
        if (card != null) updateCloudCard(post, card, rendered);
        if (cloudSamplePanel != null && cloudDetail != null && id.equals(cloudDetail.optString("id"))) {
            JSONObject asset = CloudLooks.asset(cloudDetail, "a7look");
            if (asset != null) showGeneratedSample(cloudDetail, asset);
        }
    }

    private String meta(JSONObject post) {
        List<String> parts = new ArrayList<>();
        for (String key : new String[]{"brand_label", "category", "display_name"}) {
            String value = post.optString(key, "");
            if (!value.isEmpty() && !value.equals("null")) parts.add(value);
        }
        return String.join(" · ", parts);
    }

    private void loadDetail(String id) {
        work("正在读取滤镜详情…", () -> {
            JSONObject detail = CloudLooks.detail(id);
            JSONObject sample = CloudLooks.asset(detail, "sample");
            Bitmap image = null;
            if (sample != null) try {
                image = CloudLooks.sample(sample, false);
            } catch (Exception ignored) {}
            Bitmap preview = image;
            JSONObject look = CloudLooks.asset(detail, "a7look");
            Bitmap generated = null;
            if (look != null) try { generated = cloudSamples.read(detail, look); }
            catch (java.io.IOException ignored) {}
            Bitmap local = generated;
            return () -> {
                cloudDetail = detail;
                cloudSample = preview;
                generatedCloudSample = local;
                sampleIndex = 0;
                sampleId = id;
                status = "";
            };
        });
    }

    private List<JSONObject> samples(JSONObject post) {
        List<JSONObject> result = new ArrayList<>();
        JSONArray assets = post.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject item = assets.optJSONObject(i);
            if (item != null && "sample".equals(item.optString("kind"))) result.add(item);
        }
        return result;
    }

    private void selectSample(JSONObject post, List<JSONObject> samples, int index) {
        work("正在加载样张…", () -> {
            Bitmap image = CloudLooks.sample(samples.get(index), false);
            if (image == null) throw new java.io.IOException("样张暂时不可用");
            return () -> {
                cloudSample = image;
                sampleId = post.optString("id");
                sampleIndex = index;
                status = "";
            };
        });
    }

    private void loadCloud(boolean append) {
        int target = append ? cloudPage + 1 : 1;
        String query = cloudQuery;
        work("正在读取索尼云创…", () -> {
            JSONObject result = CloudLooks.page(query, target);
            JSONArray list = result.getJSONArray("posts");
            return () -> {
                if (!append) posts.clear();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject post = list.optJSONObject(i);
                    if (post != null) posts.add(post);
                }
                cloudPage = target;
                moreCloud = result.optBoolean("has_more");
                status = "";
            };
        });
    }

    private void openLivePreview(LookLibrary.Entry entry) {
        startActivity(new Intent(this, LiveLookActivity.class).putExtra("look", entry.id));
    }

    private void cameraView() {
        LookLibrary.Entry entry = current();
        LinearLayout card = panel(SELECTED);
        add(card, title(entry == null ? "选择滤镜" : entry.name, 23), 0);
        if (entry != null) add(card, label("机内显示 · " + entry.cameraName, 15, MUTED), 5);
        LinearLayout actions = row();
        if (entry != null) cells(actions, button("换一个滤镜", WHITE, this::pickLook),
                button("机内显示", SURFACE, () -> displayDialog(entry)));
        else cells(actions, button("选择滤镜", WHITE, this::pickLook));
        add(card, actions, 10);
        add(content, card, 16);
        if (entry != null) add(content, button("用手机相机实时预览", SURFACE, () -> openLivePreview(entry)), 10);
        add(content, label("目标自订槽位", 16, MUTED), 16);
        LinearLayout slots = row();
        Button[] buttons = new Button[6];
        for (int i = 1; i <= 6; i++) {
            final int value = i;
            Button item = button(String.valueOf(i), slot == i ? SELECTED : WHITE, () -> { slot = value; show(); });
            item.setContentDescription("自订 " + i);
            buttons[i - 1] = item;
        }
        cells(slots, buttons);
        add(content, slots, 8);
        if (settings.getBoolean(pendingKey(ip), false)) {
            add(content, button("核对上次写入状态", NOTICE, () -> camera(Mode.STATUS)), 10);
        }
        add(content, button("写入自订 " + slot, BLUE, () -> confirm(false)), 14);
        add(content, button("将自订 " + slot + " 恢复为 ST", SURFACE, () -> confirm(true)), 8);
    }

    private void pickLook() {
        String[] names = looks.stream().map(e -> e.name + "  ·  " + e.source).toArray(String[]::new);
        int checked = looks.indexOf(current());
        new AlertDialog.Builder(this).setTitle("选择滤镜")
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    select(looks.get(which));
                    dialog.dismiss();
                    show();
                }).setNegativeButton("取消", null).show();
    }

    private void settingsView() {
        LinearLayout card = panel(WHITE);
        add(card, title("相机 Wi-Fi IPv4", 19), 0);
        EditText address = input(ip, "例如 192.168.5.245");
        address.setInputType(InputType.TYPE_CLASS_PHONE);
        add(card, address, 6);
        add(card, label("连接机身热点或同一局域网。SSH 端口 2222。", 14, MUTED), 8);
        add(card, button("保存并测试连接", BLUE, () -> {
            String value = address.getText().toString().trim();
            if (!isIpv4(value)) { address.setError("请输入有效的 IPv4 地址"); return; }
            ip = value;
            settings.edit().putString("ip", ip).apply();
            camera(Mode.CONNECT);
        }), 15);
        add(content, card, 15);
        LinearLayout tools = panel(WHITE);
        add(tools, title("滤镜工具", 19), 0);
        add(tools, button("导入 A7Look", SURFACE, () -> choose(IMPORT)), 10);
        add(tools, button("转换 CUBE", SURFACE, () -> choose(CUBE)), 8);
        add(content, tools, 14);
        LinearLayout reference = panel(WHITE);
        add(reference, title("预览参考图", 19), 0);
        String name = settings.getString("reference_name", "");
        add(reference, label(name.isEmpty() ? "默认 · 街道气球" : name, 14, MUTED), 5);
        add(reference, label("支持常用图片和 RAW。换图后按滤镜库顺序重生成前 50 张，其余可点按生成。", 14, MUTED), 5);
        add(reference, button("更换参考图", BLUE, () -> choose(REFERENCE)), 10);
        if (!name.isEmpty()) add(reference, button("恢复默认参考图", SURFACE, () -> replaceReference(null)), 8);
        add(content, reference, 14);
    }

    @Override public void onBackPressed() {
        if (!busy.isEmpty()) return;
        if (page == Page.CLOUD && cloudDetail != null) {
            cloudDetail = null;
            cloudSample = null;
            generatedCloudSample = null;
            if (cloudPage == 0) loadCloud(false);
            else show();
        } else if (page != Page.LIBRARY) {
            navigate(Page.LIBRARY);
        } else {
            super.onBackPressed();
        }
    }

    private static boolean isIpv4(String ip) {
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        return true;
    }

    private String pendingKey(String address) { return "pending:" + address; }

    private void confirm(boolean restore) {
        if (ip.isEmpty() || !settings.getBoolean("verified:" + ip, false)) {
            page = Page.SETTINGS;
            status = "先保存相机 IP 并测试连接。";
            show();
            return;
        }
        if (settings.getBoolean(pendingKey(ip), false)) {
            status = "请先核对上一次写入。";
            show();
            return;
        }
        LookLibrary.Entry entry = current();
        if (!restore && entry == null) { pickLook(); return; }
        new AlertDialog.Builder(this)
                .setTitle("自订 " + slot + " · " + (restore ? "ST" : entry.cameraName))
                .setMessage(restore ? "将此槽位恢复为 ST。" : "将覆盖此槽位现有的创意外观。")
                .setNegativeButton("取消", null)
                .setPositiveButton(restore ? "恢复 ST" : "写入",
                        (dialog, which) -> camera(restore ? Mode.RESTORE : Mode.WRITE)).show();
    }

    private void camera(Mode mode) {
        String address = ip;
        int target = slot;
        LookLibrary.Entry entry = current();
        work("正在与相机通信…", () -> {
            try (CameraClient camera = new CameraClient(getApplicationContext(), address, mode == Mode.CONNECT)) {
                JSONObject info = camera.info();
                if (mode == Mode.CONNECT) {
                    settings.edit().putBoolean("verified:" + address, true).apply();
                    return () -> status = "已连接相机，外观接口可用。";
                }
                if (mode == Mode.STATUS) {
                    String state = camera.task().optString("state", "unknown");
                    return () -> cameraStatus(address, state);
                }
                byte[] st = library.asset("st.bin");
                byte[] packet = mode == Mode.RESTORE ? st : LookCodec.display(entry.packet, entry.icon, entry.removeIcon);
                if (!LookCodec.hasIcon(packet)) packet = LookCodec.stIcon(packet, st);
                camera.checkSlot(info, target, LookCodec.isFull(packet), LookCodec.hasIcon(packet));
                if (!settings.edit().putBoolean(pendingKey(address), true).commit()) {
                    throw new IllegalStateException("无法记录写入状态，请检查手机存储。");
                }
                JSONObject reply = camera.write(target, mode == Mode.RESTORE ? "ST" : entry.cameraName, packet);
                if ("pending_reload".equals(reply.optString("state"))) {
                    settings.edit().remove(pendingKey(address)).apply();
                    return () -> status = "自订 " + target + " 已保存。等存取灯停闪，关闭 Wi‑Fi 和相机，断开外部供电，取下电池至少一分钟。重新开机进入取景后再开 Wi‑Fi。";
                }
                if (reply.optBoolean("rollback_complete")) {
                    settings.edit().remove(pendingKey(address)).apply();
                    return () -> status = "相机已回滚本次写入。";
                }
                throw new IllegalStateException(reply.optString("error", "相机未确认写入完成。"));
            }
        });
    }

    private void cameraStatus(String address, String state) {
        status = "相机任务状态 · " + state;
        if (!java.util.Arrays.asList("pending_reload", "active", "idle", "rolled_back").contains(state)) return;
        new AlertDialog.Builder(this).setTitle("核对相机槽位")
                .setMessage(status + "。请在机身核对槽位，再继续写入。")
                .setNegativeButton("稍后核对", null)
                .setPositiveButton("我已核对", (dialog, which) -> {
                    settings.edit().remove(pendingKey(address)).apply();
                    show();
                }).show();
    }

    private interface Work { Runnable run() throws Exception; }

    private void work(String message, Work action) {
        if (!busy.isEmpty()) return;
        busy = message;
        status = "";
        show();
        IO.execute(() -> {
            Runnable result;
            try {
                result = action.run();
            } catch (Exception error) {
                result = () -> status = detail(error);
            }
            Runnable finish = result;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = "";
                finish.run();
                show();
            });
        });
    }

    private static String detail(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
