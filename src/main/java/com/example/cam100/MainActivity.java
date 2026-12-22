package com.example.cam100;

import android.Manifest;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.camera.core.*;
import androidx.camera.video.*;
import androidx.camera.view.*;
import androidx.camera.view.video.AudioConfig;
import java.io.OutputStream;
import java.util.concurrent.*;

public class MainActivity extends ComponentActivity {
    LifecycleCameraController cam;
    PreviewView view;
    TextView label;
    Button video;
    CheckBox enhance;
    Recording rec;
    float zoom = 1f, max = 1f;
    final ExecutorService bg = Executors.newSingleThreadExecutor();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        view = new PreviewView(this);
        view.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0x99000000);
        panel.setPadding(32, 24, 32, 72);
        label = new TextView(this);
        label.setText("1.0x");
        label.setTextSize(22);
        label.setTextColor(0xFFFFD54F);
        label.setGravity(Gravity.CENTER);
        SeekBar bar = new SeekBar(this);
        bar.setMax(1000);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                zoom = (float) Math.pow(100, p / 1000.0);
                applyZoom();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        Button photo = new Button(this);
        photo.setText("Photo");
        photo.setOnClickListener(x -> photo());
        video = new Button(this);
        video.setText("Video");
        video.setOnClickListener(x -> record());
        enhance = new CheckBox(this);
        enhance.setText("Enhance");
        enhance.setTextColor(-1);
        enhance.setChecked(true);
        row.addView(photo);
        row.addView(video);
        row.addView(enhance);
        panel.addView(label);
        panel.addView(bar);
        panel.addView(row);
        root.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setContentView(root);
        requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 1);
    }

    boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    void toast(String s) { runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show()); }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        super.onRequestPermissionsResult(c, p, r);
        if (!has(Manifest.permission.CAMERA)) { toast("Allow camera in Settings"); return; }
        if (cam != null) return;
        cam = new LifecycleCameraController(this);
        cam.setEnabledUseCases(CameraController.IMAGE_CAPTURE | CameraController.VIDEO_CAPTURE);
        cam.setPinchToZoomEnabled(false);
        cam.getZoomState().observe(this, s -> max = s.getMaxZoomRatio());
        cam.bindToLifecycle(this);
        view.setController(cam);
    }

    // Camera zoom first, then digital crop for the rest (photos only)
    void applyZoom() {
        if (cam == null) return;
        float hw = Math.min(zoom, max);
        cam.setZoomRatio(hw);
        float extra = rec == null ? zoom / hw : 1f;
        view.setScaleX(extra);
        view.setScaleY(extra);
        label.setText(String.format("%.1fx", rec == null ? zoom : hw));
    }

    void photo() {
        if (cam == null) return;
        final float extra = rec == null ? zoom / Math.min(zoom, max) : 1f;
        final boolean better = enhance.isChecked();
        cam.takePicture(bg, new ImageCapture.OnImageCapturedCallback() {
            @Override public void onCaptureSuccess(ImageProxy img) {
                try {
                    Rect r = img.getCropRect();
                    int w = Math.max(1, (int) (r.width() / extra)), h = Math.max(1, (int) (r.height() / extra));
                    Matrix m = new Matrix();
                    m.postRotate(img.getImageInfo().getRotationDegrees());
                    Bitmap out = Bitmap.createBitmap(img.toBitmap(), r.centerX() - w / 2, r.centerY() - h / 2, w, h, m, true);
                    if (better) out = improve(out);
                    float k = Math.min(extra, 4f);
                    if (k > 1.01f) out = Bitmap.createScaledBitmap(out, Math.round(out.getWidth() * k), Math.round(out.getHeight() * k), true);
                    Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, info("image/jpeg"));
                    try (OutputStream o = getContentResolver().openOutputStream(u)) {
                        out.compress(Bitmap.CompressFormat.JPEG, 95, o);
                    }
                    toast("Photo saved");
                } catch (Exception e) {
                    toast("Photo failed: " + e.getMessage());
                } finally {
                    img.close();
                }
            }
            @Override public void onError(ImageCaptureException e) { toast("Photo failed: " + e.getMessage()); }
        });
    }

    // Sharpen + a little contrast, row by row to save memory
    static Bitmap improve(Bitmap in) {
        int w = in.getWidth(), h = in.getHeight();
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[] up = new int[w], mid = new int[w], down = new int[w], res = new int[w];
        for (int y = 0; y < h; y++) {
            in.getPixels(up, 0, w, 0, Math.max(y - 1, 0), w, 1);
            in.getPixels(mid, 0, w, 0, y, w, 1);
            in.getPixels(down, 0, w, 0, Math.min(y + 1, h - 1), w, 1);
            for (int x = 0; x < w; x++) {
                int l = mid[Math.max(x - 1, 0)], r = mid[Math.min(x + 1, w - 1)];
                int c = 0xFF000000;
                for (int s = 0; s <= 16; s += 8) {
                    float v = 2f * ((mid[x] >> s) & 255) - 0.25f * (((up[x] >> s) & 255) + ((down[x] >> s) & 255) + ((l >> s) & 255) + ((r >> s) & 255));
                    v = (v - 128) * 1.08f + 128;
                    c |= Math.max(0, Math.min(255, (int) v)) << s;
                }
                res[x] = c;
            }
            out.setPixels(res, 0, w, 0, y, w, 1);
        }
        return out;
    }

    ContentValues info(String mime) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, "CAM_" + System.currentTimeMillis());
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Cam100x");
        return v;
    }

    void record() {
        if (cam == null) return;
        if (rec != null) { rec.stop(); return; }
        MediaStoreOutputOptions o = new MediaStoreOutputOptions.Builder(getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(info("video/mp4")).build();
        rec = cam.startRecording(o, AudioConfig.create(has(Manifest.permission.RECORD_AUDIO)), getMainExecutor(), e -> {
            if (e instanceof VideoRecordEvent.Finalize) {
                rec = null;
                video.setText("Video");
                applyZoom();
                toast(((VideoRecordEvent.Finalize) e).hasError() ? "Video failed" : "Video saved");
            }
        });
        video.setText("Stop");
        applyZoom();
    }
}
