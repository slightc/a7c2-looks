package app.a7c2.looks;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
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
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LiveLookActivity extends Activity {
    private static final int CAMERA_PERMISSION = 101;
    private static final int BACKGROUND = 0xff10151f;
    private static final long FRAME_PERIOD_MS = 30;
    private List<LookLibrary.Entry> entries;
    private CameraManager manager;
    private HandlerThread thread;
    private Handler worker;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private volatile int generation;
    private int filterGeneration;
    private String facingId;
    private boolean foreground;
    private volatile boolean original;
    private volatile LookLut lut;
    private long lastFrame;
    // 处理线程借用此缓冲区，直到 UI 线程复制完像素并清除 frameQueued。
    private CameraFrame frameBuffer;
    private final AtomicBoolean frameQueued = new AtomicBoolean();
    private PreviewView preview;
    private TextView status;
    private int selected;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        manager = getSystemService(CameraManager.class);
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
            status.setText(original ? "原图 · 手机摄像头" : "滤镜 · " + entries.get(selected).name);
        });
        controls.addView(compare, new LinearLayout.LayoutParams(0, -2, 1));
        if (multiple) {
            Button switchCamera = new Button(this);
            switchCamera.setText("切换镜头");
            switchCamera.setOnClickListener(v -> switchCamera());
            controls.addView(switchCamera, new LinearLayout.LayoutParams(0, -2, 1));
        }
        screen.addView(controls);
        setContentView(screen);
    }

    @Override protected void onStart() {
        super.onStart();
        if (preview == null) return;
        foreground = true;
        thread = new HandlerThread("a7c2-live-preview");
        thread.start();
        worker = new Handler(thread.getLooper());
        bakeFilter();
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera();
        else requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] values) {
        super.onRequestPermissionsResult(request, permissions, values);
        if (request != CAMERA_PERMISSION || !foreground) return;
        if (values.length > 0 && values[0] == PackageManager.PERMISSION_GRANTED) openCamera();
        else status.setText("当前未授权摄像头，可在 Android 设置中开启权限。");
    }

    @Override protected void onStop() {
        foreground = false;
        filterGeneration++;
        stopCamera();
        if (thread != null) thread.quitSafely();
        worker = null;
        thread = null;
        super.onStop();
    }

    private void bakeFilter() {
        Handler current = worker;
        if (current == null || entries.isEmpty()) return;
        int request = ++filterGeneration;
        LookLibrary.Entry entry = entries.get(selected);
        lut = null;
        status.setText("正在准备滤镜…");
        current.post(() -> {
            LookLut next = new LookLut(entry.packet);
            runOnUiThread(() -> {
                if (foreground && filterGeneration == request) {
                    lut = next;
                    status.setText(original ? "原图 · 手机摄像头" : "滤镜 · " + entry.name);
                }
            });
        });
    }

    private void switchCamera() {
        try {
            String[] ids = manager.getCameraIdList();
            if (ids.length < 2) return;
            int index = Arrays.asList(ids).indexOf(facingId);
            facingId = ids[(index + 1) % ids.length];
            stopCamera();
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera();
        } catch (Exception error) {
            status.setText("无法切换镜头：" + error.getMessage());
        }
    }

    private Size frameSize(StreamConfigurationMap map) {
        Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
        if (sizes == null || sizes.length == 0) throw new IllegalStateException("摄像头没有可用的预览尺寸");
        Size best = sizes[0];
        long bestScore = Long.MAX_VALUE;
        for (Size size : sizes) {
            long area = (long) size.getWidth() * size.getHeight();
            long score = Math.abs(area - 640L*480) + (area > 1280L*720 ? 10000000L : 0);
            if (score < bestScore) { best = size; bestScore = score; }
        }
        return best;
    }

    private void openCamera() {
        if (facingId == null) { status.setText("手机没有可用摄像头"); return; }
        final int request = ++generation;
        Handler main = new Handler(getMainLooper());
        try {
            CameraCharacteristics config = manager.getCameraCharacteristics(facingId);
            StreamConfigurationMap map = config.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IllegalStateException("摄像头没有可用的输出配置");
            Size size = frameSize(map);
            Integer sensor = config.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Integer facing = config.get(CameraCharacteristics.LENS_FACING);
            boolean front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;

            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 3);
            ImageReader target = reader;
            target.setOnImageAvailableListener(source -> frame(source, request, sensor == null ? 0 : sensor, front), worker);
            manager.openCamera(facingId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice opened) {
                    if (!foreground || request != generation) { opened.close(); return; }
                    camera = opened;
                    try {
                        Surface surface = target.getSurface();
                        CaptureRequest.Builder capture = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        capture.addTarget(surface);
                        opened.createCaptureSession(java.util.Collections.singletonList(surface), new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession configured) {
                                if (!foreground || request != generation) { configured.close(); return; }
                                session = configured;
                                try { session.setRepeatingRequest(capture.build(), null, main); }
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
            frame.convert(plane(planes[0]), plane(planes[1]), plane(planes[2]), crop.left, crop.top, original ? null : lut);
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
