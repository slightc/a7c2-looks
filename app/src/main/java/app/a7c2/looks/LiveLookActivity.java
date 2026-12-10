package app.a7c2.looks;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LiveLookActivity extends Activity {
    private static final int CAMERA_PERMISSION = 101, STORAGE_PERMISSION = 102, PICK_PHOTO = 103;
    private static final ExecutorService FILTERS = Executors.newSingleThreadExecutor();
    private static final ExecutorService PHOTOS = Executors.newSingleThreadExecutor();
    private static final int BACKGROUND = 0xff10151f;
    private static final long FRAME_PERIOD_MS = 30;
    private List<LookLibrary.Entry> entries;
    private CameraManager manager;
    private HandlerThread thread;
    private Handler worker;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader, stillReader;
    private Size stillSize;
    private int sensorOrientation;
    private boolean frontFacing;
    private volatile Shot pendingShot;
    private Button shutter, cameraSource, lensButton;
    private Uri albumUri;
    private Bitmap albumImage, albumGraded;
    private boolean choosingPhoto, loadingPhoto;
    private int albumRequest;
    private LiveAdjustments adjustments;
    private final Handler main = new Handler(android.os.Looper.getMainLooper());
    private final Runnable rebake = this::bakeFilter;
    private final Runnable shotTimeout = () -> {
        Shot shot = pendingShot;
        if (shot != null && !shot.received) {
            finishShot(shot, "拍照超时，请重试");
            restartCamera();
        }
    };
    private volatile int generation;
    private volatile int filterGeneration;
    private String facingId;
    private boolean foreground;
    private volatile boolean original;
    private volatile LiveGrade grade;
    private long lastFrame;
    // 处理线程借用此缓冲区，直到 UI 线程复制完像素并清除 frameQueued。
    private CameraFrame frameBuffer;
    private byte[] lumaBuffer;
    private final AtomicBoolean frameQueued = new AtomicBoolean();
    private PreviewView preview;
    private TextView status;
    private int selected;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        manager = getSystemService(CameraManager.class);
        adjustments = new LiveAdjustments(state == null ? null : state.getIntArray("adjustments"));
        original = state != null && state.getBoolean("original");
        if (state != null) {
            albumUri = state.getParcelable("album");
            choosingPhoto = state.getBoolean("choosingPhoto");
        }
        try {
            entries = new LookLibrary(this).list();
            String id = state == null ? getIntent().getStringExtra("look") : state.getString("look");
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).id.equals(id)) selected = i;
            facingId = state == null ? null : state.getString("camera");
            String[] cameras = manager.getCameraIdList();
            if (facingId == null) facingId = rearCamera(cameras);
            build(cameras.length > 1);
        } catch (Exception error) {
            TextView message = text("无法开启实时预览：" + error.getMessage(), 17);
            message.setBackgroundColor(BACKGROUND);
            setContentView(message);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (entries != null && !entries.isEmpty()) state.putString("look", entries.get(selected).id);
        state.putString("camera", facingId);
        state.putIntArray("adjustments", adjustments.snapshot());
        state.putBoolean("original", original);
        state.putParcelable("album", albumUri);
        state.putBoolean("choosingPhoto", choosingPhoto);
        super.onSaveInstanceState(state);
    }

    private String rearCamera(String[] cameras) throws CameraAccessException {
        for (String id : cameras) {
            Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) return id;
        }
        return cameras.length == 0 ? null : cameras[0];
    }

    private void build(boolean multiple) {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(16), dp(12), dp(16), dp(14));
        screen.setBackgroundColor(BACKGROUND);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button back = new Button(this);
        back.setText("返回");
        back.setOnClickListener(v -> finish());
        header.addView(back);
        TextView title = text("实时滤镜预览", 23);
        title.setPadding(dp(10), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        screen.addView(header, new LinearLayout.LayoutParams(-1, -2));

        preview = new PreviewView();
        screen.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));

        status = text("手机摄像头 · 预览色彩以实拍为准", 13);
        status.setPadding(0, dp(8), 0, dp(8));
        screen.addView(status);
        Spinner filters = new Spinner(this, Spinner.MODE_DIALOG);
        filters.setPrompt("选择滤镜");
        filters.setBackgroundColor(0xfff3f5f8);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        for (LookLibrary.Entry entry : entries) adapter.add(entry.name);
        filters.setAdapter(adapter);
        filters.setSelection(selected);
        filters.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == selected) return;
                selected = position;
                original = false;
                grade = null;
                bakeFilter();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        screen.addView(filters, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout controls = new LinearLayout(this);
        Button compare = new Button(this);
        compare.setText("切换原图 / 滤镜");
        compare.setOnClickListener(v -> {
            original = !original;
            if (albumImage != null) showAlbumImage();
            updatePreviewStatus();
        });
        controls.addView(compare, new LinearLayout.LayoutParams(0, -2, 1));
        if (multiple) {
            lensButton = new Button(this);
            lensButton.setText("切换镜头");
            lensButton.setOnClickListener(v -> switchCamera());
            controls.addView(lensButton, new LinearLayout.LayoutParams(0, -2, 1));
        }
        screen.addView(controls);
        LinearLayout shooting = new LinearLayout(this);
        Button tune = new Button(this);
        tune.setText("调整参数");
        tune.setOnClickListener(v -> showAdjustments());
        shooting.addView(tune, new LinearLayout.LayoutParams(0, -2, 1));
        shutter = new Button(this);
        shutter.setText("拍照");
        shutter.setEnabled(false);
        shutter.setOnClickListener(v -> takePhoto());
        shooting.addView(shutter, new LinearLayout.LayoutParams(0, -2, 1));
        screen.addView(shooting);
        LinearLayout sources = new LinearLayout(this);
        Button album = new Button(this);
        album.setText("从相册选图");
        album.setOnClickListener(v -> pickPhoto());
        sources.addView(album, new LinearLayout.LayoutParams(0, -2, 1));
        cameraSource = new Button(this);
        cameraSource.setText("返回摄像头");
        cameraSource.setEnabled(albumUri != null);
        cameraSource.setOnClickListener(v -> {
            albumRequest++;
            loadingPhoto = false;
            albumUri = null;
            albumImage = null;
            albumGraded = null;
            updateSourceControls();
            restartCamera();
            bakeFilter();
        });
        sources.addView(cameraSource, new LinearLayout.LayoutParams(0, -2, 1));
        screen.addView(sources);
        updateSourceControls();
        setContentView(screen);
    }

    private void showAdjustments() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(8), dp(20), dp(12));
        scroll.addView(fields);
        SeekBar[] sliders = new SeekBar[LiveAdjustments.Control.values().length];
        for (LiveAdjustments.Control control : LiveAdjustments.Control.values()) {
            if (control == LiveAdjustments.Control.WB_PRESET) continue;
            TextView label = new TextView(this);
            label.setText(control.label + "  " + control.format(adjustments.get(control)));
            fields.addView(label);
            SeekBar slider = new SeekBar(this);
            sliders[control.ordinal()] = slider;
            slider.setMax(control.max - control.min);
            slider.setProgress(adjustments.get(control) - control.min);
            slider.setContentDescription(control.label);
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    int value = progress + control.min;
                    adjustments.set(control, value);
                    label.setText(control.label + "  " + control.format(value));
                    parameterChanged();
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            fields.addView(slider, new LinearLayout.LayoutParams(-1, dp(36)));
        }
        SeekBar kelvin = sliders[LiveAdjustments.Control.KELVIN.ordinal()];
        Spinner whiteBalance = new Spinner(this, Spinner.MODE_DIALOG);
        whiteBalance.setPrompt("白平衡预设");
        ArrayAdapter<String> presets = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item);
        presets.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        for (LiveAdjustments.WhiteBalance preset : LiveAdjustments.WhiteBalance.values()) presets.add(preset.label);
        whiteBalance.setAdapter(presets);
        int active = adjustments.get(LiveAdjustments.Control.WB_PRESET);
        whiteBalance.setSelection(active);
        kelvin.setEnabled(active == LiveAdjustments.WhiteBalance.MANUAL.ordinal());
        whiteBalance.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                kelvin.setEnabled(position == LiveAdjustments.WhiteBalance.MANUAL.ordinal());
                if (position == adjustments.get(LiveAdjustments.Control.WB_PRESET)) return;
                adjustments.set(LiveAdjustments.Control.WB_PRESET, position);
                parameterChanged();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        fields.addView(whiteBalance, LiveAdjustments.Control.KELVIN.ordinal() * 2,
                new LinearLayout.LayoutParams(-1, dp(46)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("预览与拍照参数").setView(scroll)
                .setNeutralButton("重置", null).setPositiveButton("完成", null).create();
        dialog.setOnShowListener(v -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(button -> {
            for (LiveAdjustments.Control control : LiveAdjustments.Control.values()) {
                SeekBar slider = sliders[control.ordinal()];
                if (slider != null) slider.setProgress(control.initial - control.min);
            }
            adjustments.set(LiveAdjustments.Control.WB_PRESET, 0);
            whiteBalance.setSelection(0);
            kelvin.setEnabled(false);
            parameterChanged();
        }));
        dialog.show();
        dialog.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        dialog.getWindow().setGravity(Gravity.BOTTOM);
        dialog.getWindow().setLayout(-1, getResources().getDisplayMetrics().heightPixels * 3 / 5);
    }

    private void parameterChanged() {
        original = false;
        filterGeneration++;
        main.removeCallbacks(rebake);
        main.postDelayed(rebake, 70);
    }

    @Override protected void onStart() {
        super.onStart();
        if (preview == null) return;
        foreground = true;
        thread = new HandlerThread("a7c2-live-preview");
        thread.start();
        worker = new Handler(thread.getLooper());
        if (albumUri != null && albumImage == null && !loadingPhoto && !choosingPhoto) loadAlbum(albumUri, false);
        if (albumImage != null) showAlbumImage();
        bakeFilter();
        if (albumUri == null && !choosingPhoto && !loadingPhoto) startCameraSource();
    }

    private void startCameraSource() {
        if (!foreground) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera();
        else requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
    }

    private void pickPhoto() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        try {
            choosingPhoto = true;
            startActivityForResult(picker, PICK_PHOTO);
        } catch (android.content.ActivityNotFoundException error) {
            choosingPhoto = false;
            status.setText("找不到可选图的相册应用");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_PHOTO || preview == null) return;
        choosingPhoto = false;
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (uri != null) {
            loadAlbum(uri, true);
        } else if (albumUri == null && reader == null && !loadingPhoto) {
            startCameraSource();
        }
    }

    private void loadAlbum(Uri uri, boolean resetComparison) {
        int request = ++albumRequest;
        loadingPhoto = true;
        stopCamera();
        updateSourceControls();
        status.setText("正在读取相册图片…");
        PHOTOS.execute(() -> {
            try (java.io.InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new java.io.IOException("无法打开图片");
                Bitmap photo = ReferenceImages.read(getApplicationContext(), stream, uri.getLastPathSegment() == null
                        ? "" : uri.getLastPathSegment());
                main.post(() -> {
                    if (isDestroyed() || albumRequest != request) { photo.recycle(); return; }
                    loadingPhoto = false;
                    albumUri = uri;
                    albumImage = photo;
                    albumGraded = null;
                    if (resetComparison) original = false;
                    updateSourceControls();
                    showAlbumImage();
                    bakeFilter();
                });
            } catch (Exception | OutOfMemoryError error) {
                main.post(() -> {
                    if (isDestroyed() || albumRequest != request) return;
                    loadingPhoto = false;
                    if (albumImage == null) albumUri = null;
                    updateSourceControls();
                    if (albumImage != null) {
                        showAlbumImage();
                        bakeFilter();
                    } else if (!choosingPhoto) startCameraSource();
                    status.setText("无法读取相册图片");
                });
            }
        });
    }

    private void updateSourceControls() {
        boolean albumMode = albumUri != null || loadingPhoto;
        cameraSource.setEnabled(albumMode);
        if (lensButton != null) lensButton.setEnabled(!albumMode);
        preview.setContentDescription(albumMode ? "相册图片滤镜预览" : "手机摄像头滤镜预览");
    }

    private void showAlbumImage() {
        preview.showPhoto(original || albumGraded == null ? albumImage : albumGraded);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] values) {
        super.onRequestPermissionsResult(request, permissions, values);
        if (!foreground) return;
        if (request == STORAGE_PERMISSION) {
            if (values.length > 0 && values[0] == PackageManager.PERMISSION_GRANTED) takePhoto();
            else status.setText("允许存储权限后才能保存到相册。");
            return;
        }
        if (request != CAMERA_PERMISSION || albumUri != null || loadingPhoto || choosingPhoto) return;
        if (values.length > 0 && values[0] == PackageManager.PERMISSION_GRANTED) openCamera();
        else status.setText("当前未授权摄像头，可在 Android 设置中开启权限。");
    }

    @Override protected void onStop() {
        foreground = false;
        filterGeneration++;
        main.removeCallbacks(rebake);
        stopCamera();
        if (thread != null) thread.quitSafely();
        worker = null;
        thread = null;
        super.onStop();
    }

    private void bakeFilter() {
        if (!foreground || entries.isEmpty()) return;
        int request = ++filterGeneration;
        LookLibrary.Entry entry = entries.get(selected);
        LiveAdjustments settings = new LiveAdjustments(adjustments.snapshot());
        Bitmap source = albumImage;
        FILTERS.execute(() -> {
            if (filterGeneration != request) return;
            LiveGrade next = new LiveGrade(entry.packet, settings);
            Bitmap rendered;
            try {
                rendered = source == null ? null : renderAlbum(source, next);
            } catch (RuntimeException | OutOfMemoryError error) {
                main.post(() -> {
                    if (foreground && filterGeneration == request && source == albumImage) {
                        status.setText("无法渲染此相册图片");
                    }
                });
                return;
            }
            main.post(() -> {
                if (!foreground || filterGeneration != request || source != albumImage || loadingPhoto) {
                    if (rendered != null) rendered.recycle();
                    return;
                }
                grade = next;
                albumGraded = rendered;
                if (source != null) showAlbumImage();
                if (pendingShot == null) updatePreviewStatus();
            });
        });
    }

    private static Bitmap renderAlbum(Bitmap source, LiveGrade filter) {
        Bitmap copy = source.copy(Bitmap.Config.ARGB_8888, true);
        if (copy == null) throw new IllegalStateException("无法复制预览图片");
        try {
            filter.apply(copy);
            return copy;
        } catch (RuntimeException | OutOfMemoryError error) {
            copy.recycle();
            throw error;
        }
    }

    private void updatePreviewStatus() {
        if (loadingPhoto) return;
        String source = albumImage == null ? "手机摄像头" : "相册";
        status.setText(original ? "原图 · " + source : source + " · " + entries.get(selected).name);
    }

    private void switchCamera() {
        try {
            String[] ids = manager.getCameraIdList();
            if (ids.length < 2) return;
            int index = Arrays.asList(ids).indexOf(facingId);
            facingId = ids[(index + 1) % ids.length];
            restartCamera();
        } catch (Exception error) {
            status.setText("无法切换镜头：" + error.getMessage());
        }
    }

    private void restartCamera() {
        stopCamera();
        startCameraSource();
    }

    private Size frameSize(StreamConfigurationMap map, Size photo) {
        Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
        if (sizes == null || sizes.length == 0) throw new IllegalStateException("摄像头没有可用的预览尺寸");
        Size best = sizes[0];
        double bestScore = Double.POSITIVE_INFINITY;
        double ratio = photo.getWidth() / (double) photo.getHeight();
        for (Size size : sizes) {
            double area = (double) size.getWidth() * size.getHeight();
            boolean tooLarge = size.getWidth() > Math.min(1920, photo.getWidth() / 2)
                    || size.getHeight() > Math.min(1080, photo.getHeight() / 2);
            double aspectError = Math.abs(Math.log(size.getWidth() / (double) size.getHeight() / ratio));
            double score = (tooLarge ? 100 : 0) + aspectError * 100
                    + (tooLarge ? Math.log(area) : -Math.log(area));
            if (score < bestScore) { best = size; bestScore = score; }
        }
        return best;
    }

    private void openCamera() {
        if (facingId == null) { status.setText("手机没有可用摄像头"); return; }
        final int request = ++generation;
        try {
            CameraCharacteristics config = manager.getCameraCharacteristics(facingId);
            StreamConfigurationMap map = config.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IllegalStateException("摄像头没有可用的输出配置");
            Size[] jpegSizes = map.getOutputSizes(ImageFormat.JPEG);
            if (jpegSizes == null || jpegSizes.length == 0) throw new IllegalStateException("摄像头没有可用的拍照尺寸");
            stillSize = Arrays.stream(jpegSizes).max(java.util.Comparator.comparingLong(
                    size -> (long) size.getWidth() * size.getHeight())).get();
            Size size = frameSize(map, stillSize);
            Integer sensor = config.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Integer facing = config.get(CameraCharacteristics.LENS_FACING);
            boolean front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
            sensorOrientation = sensor == null ? 0 : sensor;
            frontFacing = front;

            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 3);
            ImageReader target = reader;
            stillReader = ImageReader.newInstance(stillSize.getWidth(), stillSize.getHeight(), ImageFormat.JPEG, 2);
            ImageReader jpeg = stillReader;
            jpeg.setOnImageAvailableListener(source -> onPhoto(source, request), worker);
            target.setOnImageAvailableListener(source -> frame(source, request, sensor == null ? 0 : sensor, front), worker);
            manager.openCamera(facingId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice opened) {
                    if (!foreground || request != generation) { opened.close(); return; }
                    camera = opened;
                    try {
                        Surface surface = target.getSurface();
                        CaptureRequest.Builder capture = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        capture.addTarget(surface);
                        opened.createCaptureSession(Arrays.asList(surface, jpeg.getSurface()), new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession configured) {
                                if (!foreground || request != generation) { configured.close(); return; }
                                session = configured;
                                try {
                                    session.setRepeatingRequest(capture.build(), null, main);
                                    shutter.setEnabled(true);
                                    shutter.setText("拍照 · " + stillSize.getWidth() + " × " + stillSize.getHeight());
                                }
                                catch (CameraAccessException | IllegalStateException error) { failed(request, error.getMessage()); }
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession configured) {
                                configured.close();
                                failed(request, "无法配置摄像头预览");
                            }
                        }, main);
                    } catch (Exception error) { failed(request, error.getMessage()); }
                }

                @Override public void onDisconnected(CameraDevice device) {
                    device.close();
                    failed(request, "摄像头已断开");
                }

                @Override public void onError(CameraDevice device, int code) {
                    device.close();
                    failed(request, "摄像头不可用 (" + code + ")");
                }
            }, main);
        } catch (Exception error) {
            failed(request, error.getMessage());
        }
    }

    private void failed(int request, String text) {
        if (request != generation || !foreground) return;
        stopCamera();
        status.setText(text == null ? "摄像头不可用" : text);
    }

    private void stopCamera() {
        generation++;
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
        if (reader != null) {
            ImageReader retired = reader;
            reader = null;
            if (worker == null || !worker.post(retired::close)) retired.close();
        }
        if (stillReader != null) {
            ImageReader retired = stillReader;
            stillReader = null;
            if (worker == null || !worker.post(retired::close)) retired.close();
        }
        main.removeCallbacks(shotTimeout);
        pendingShot = null;
        if (shutter != null) shutter.setEnabled(false);
        if (preview != null) preview.clear();
    }

    private void frame(ImageReader source, int request, int sensor, boolean front) {
        if (request != generation) return;
        boolean queued = false;
        try (Image image = source.acquireLatestImage()) {
            long now = SystemClock.elapsedRealtime();
            if (image == null || now-lastFrame < FRAME_PERIOD_MS || !frameQueued.compareAndSet(false, true)) return;
            queued = true;
            lastFrame = now;
            Image.Plane[] planes = image.getPlanes();
            Rect crop = image.getCropRect();
            if (frameBuffer == null || frameBuffer.width != crop.width() || frameBuffer.height != crop.height()) {
                frameBuffer = new CameraFrame(crop.width(), crop.height());
            }
            CameraFrame frame = frameBuffer;
            LiveGrade filter = original ? null : grade;
            boolean spatial = filter != null && filter.spatial();
            frame.convert(plane(planes[0]), plane(planes[1]), plane(planes[2]), crop.left, crop.top,
                    filter == null || spatial ? null : filter.lut());
            if (spatial) {
                lumaBuffer = filter.lumaBuffer(frame.width, frame.height, lumaBuffer);
                filter.apply(frame, lumaBuffer);
            }
            runOnUiThread(() -> {
                try {
                    if (!foreground || request != generation) return;
                    int screen = getWindowManager().getDefaultDisplay().getRotation() * 90;
                    int rotation = (sensor + (front ? screen : -screen) + 360) % 360;
                    preview.show(frame, rotation, front);
                } finally { frameQueued.set(false); }
            });
        } catch (RuntimeException error) {
            if (queued) frameQueued.set(false);
        }
    }

    private static final class Shot {
        final int generation;
        final byte[] packet;
        final int[] adjustments;
        volatile boolean received;
        Shot(int generation, byte[] packet, int[] adjustments) {
            this.generation = generation;
            this.packet = packet;
            this.adjustments = adjustments;
        }
    }

    private void takePhoto() {
        if (pendingShot != null || session == null || camera == null || stillReader == null) return;
        if (android.os.Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, STORAGE_PERMISSION);
            return;
        }
        Shot shot = new Shot(generation, original ? null : entries.get(selected).packet, adjustments.snapshot());
        pendingShot = shot;
        shutter.setEnabled(false);
        status.setText("正在拍照…");
        try {
            CaptureRequest.Builder capture = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            capture.addTarget(stillReader.getSurface());
            int screen = getWindowManager().getDefaultDisplay().getRotation() * 90;
            int rotation = (sensorOrientation + (frontFacing ? screen : -screen) + 360) % 360;
            capture.set(CaptureRequest.JPEG_ORIENTATION, rotation);
            capture.set(CaptureRequest.JPEG_QUALITY, (byte) 97);
            session.capture(capture.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureFailed(CameraCaptureSession session, CaptureRequest request, CaptureFailure failure) {
                    finishShot(shot, "拍照失败，请重试");
                }
            }, main);
            main.postDelayed(shotTimeout, 10000);
        } catch (CameraAccessException | IllegalStateException error) {
            finishShot(shot, "无法拍照：" + error.getMessage());
        }
    }

    private void onPhoto(ImageReader source, int generation) {
        Shot shot = pendingShot;
        try (Image image = source.acquireNextImage()) {
            if (image == null || shot == null || shot.generation != generation || shot.received) return;
            java.nio.ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] jpeg = new byte[buffer.remaining()];
            buffer.get(jpeg);
            shot.received = true;
            PHOTOS.execute(() -> {
                String message;
                try {
                    LivePhoto.save(getApplicationContext(), jpeg, shot.packet, shot.adjustments);
                    message = "已保存全分辨率照片到相册";
                } catch (Exception | OutOfMemoryError error) {
                    message = error instanceof OutOfMemoryError ? "可用内存不足，无法处理全分辨率照片"
                            : "保存失败：" + error.getMessage();
                }
                String result = message;
                main.post(() -> finishShot(shot, result));
            });
        } catch (RuntimeException | OutOfMemoryError error) {
            if (shot != null) main.post(() -> finishShot(shot, "无法读取全分辨率照片"));
        }
    }

    private void finishShot(Shot shot, String message) {
        if (pendingShot != shot) return;
        pendingShot = null;
        main.removeCallbacks(shotTimeout);
        shutter.setEnabled(session != null);
        status.setText(message);
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    private static CameraFrame.Plane plane(Image.Plane value) {
        return new CameraFrame.Plane(value.getBuffer(), value.getRowStride(), value.getPixelStride());
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(0xffedf3ff);
        return view;
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private final class PreviewView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private Bitmap image;
        private int rotation;
        private boolean mirror;

        PreviewView() { super(LiveLookActivity.this); setContentDescription("手机摄像头滤镜预览"); }

        void show(CameraFrame frame, int rotation, boolean mirror) {
            if (image == null || image.getWidth() != frame.width || image.getHeight() != frame.height) {
                image = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888);
            }
            image.setPixels(frame.pixels, 0, frame.width, 0, 0, frame.width, frame.height);
            this.rotation = rotation;
            this.mirror = mirror;
            invalidate();
        }

        void showPhoto(Bitmap photo) {
            image = photo;
            rotation = 0;
            mirror = false;
            invalidate();
        }

        void clear() { image = null; invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xff090d14);
            if (image == null) return;
            int w = image.getWidth(), h = image.getHeight();
            boolean vertical = rotation % 180 != 0;
            float scale = Math.min(getWidth() / (float) (vertical ? h : w), getHeight() / (float) (vertical ? w : h));
            canvas.save();
            canvas.translate(getWidth()/2f, getHeight()/2f);
            if (mirror) canvas.scale(-1, 1);
            canvas.rotate(rotation);
            canvas.scale(scale, scale);
            canvas.drawBitmap(image, -w/2f, -h/2f, paint);
            canvas.restore();
        }
    }
}
