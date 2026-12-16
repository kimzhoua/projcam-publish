package com.example.projcam;

import android.content.Intent;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Rect;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** 项目内拍照：预览 + 快门，照片直接写进当前项目目录（不进系统相簿） */
public class CameraActivity extends Activity implements SurfaceHolder.Callback {

    private static final int REQ_CAMERA = 3001;

    private File dir;
    private SurfaceView preview;
    private SurfaceHolder holder;
    private Camera camera;
    private TextView counter;
    private TextView shutter;
    private boolean taking;
    private boolean finished;
    private int shotCount;
    private int previewWidth, previewHeight;
    private int displayRotation = 90;
    private FocusRingView focusRing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Night.init(this);
        String path = getIntent().getStringExtra("dir");
        if (path == null) {
            finish();
            return;
        }
        dir = new File(path);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        build();
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    private int dp(int v) {
        return (int) android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        preview = new SurfaceView(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        holder = preview.getHolder();
        holder.addCallback(this);
        holder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);

        // 点击预览选择对焦点
        preview.setClickable(true);
        preview.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_UP) {
                    focusAt(e.getX(), e.getY());
                }
                return true;
            }
        });

        // 点击对焦的黄色方框提示
        focusRing = new FocusRingView(this);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        root.addView(focusRing, rlp);
        focusRing.setClickable(false);

        // 顶栏：返回 + 计数
        LinearLayoutBar();

        TextView top = new TextView(this);
        top.setText("‹");
        top.setTextSize(26);
        top.setTextColor(0xFFFFFFFF);
        top.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(dp(40), dp(40),
                Gravity.TOP | Gravity.START);
        tlp.topMargin = dp(28);
        tlp.leftMargin = dp(10);
        top.setLayoutParams(tlp);
        top.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(top);

        counter = new TextView(this);
        counter.setText("0");
        counter.setTextSize(12);
        counter.setTextColor(0xFFFFFFFF);
        counter.setGravity(Gravity.CENTER);
        counter.setBackground(rounded(0x66000000, 12));
        counter.setPadding(dp(10), dp(4), dp(10), dp(4));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clp.topMargin = dp(32);
        clp.rightMargin = dp(14);
        counter.setLayoutParams(clp);
        root.addView(counter);

        // 快门
        shutter = new TextView(this);
        shutter.setText("");
        shutter.setBackground(rounded(0xFFFFFFFF, 36));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(dp(72), dp(72),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        slp.bottomMargin = dp(30);
        shutter.setLayoutParams(slp);
        shutter.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                takePicture();
            }
        });
        root.addView(shutter);

        TextView hint = new TextView(this);
        hint.setText("照片只保存在本项目，不进系统相册");
        hint.setTextSize(11);
        hint.setTextColor(0x99FFFFFF);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hlp.bottomMargin = dp(108);
        hint.setLayoutParams(hlp);
        root.addView(hint);

        setContentView(root);
        shotCount = Store.photos(dir).size();
        updateCounter();
    }

    /** 占位：无需额外处理 */
    private void LinearLayoutBar() {
    }

    private android.graphics.drawable.GradientDrawable rounded(int color, float r) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp((int) r));
        return d;
    }

    private void updateCounter() {
        if (counter != null) counter.setText(String.valueOf(shotCount));
    }

    // ---------------- 相机 ----------------

    private boolean surfaceReady() {
        return holder != null && holder.getSurface() != null && holder.getSurface().isValid();
    }

    private void openCamera() {
        if (camera != null || finished) return;
        try {
            camera = Camera.open();
            // 快门声开关：部分机型（日韩版）系统强制有快门声，这里失败也不影响拍照
            try {
                boolean sound = getSharedPreferences("projcam", MODE_PRIVATE)
                        .getBoolean("shutter_sound", true);
                camera.enableShutterSound(sound);
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            Toast.makeText(this, "无法启动相机：" + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        try {
            Camera.Parameters p = camera.getParameters();
            List<String> focusModes = p.getSupportedFocusModes();
            if (focusModes != null && focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            } else if (focusModes != null && focusModes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            }
            p.setPictureFormat(ImageFormat.JPEG);
            // 预览尺寸选接近 1280 宽
            Camera.Size best = null;
            for (Camera.Size s : p.getSupportedPreviewSizes()) {
                if (best == null || Math.abs(s.width - 1280) < Math.abs(best.width - 1280)) best = s;
            }
            if (best != null) {
                previewWidth = best.width;
                previewHeight = best.height;
                p.setPreviewSize(best.width, best.height);
            }
            camera.setParameters(p);
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = 0;
            switch (rotation) {
                case Surface.ROTATION_90: degrees = 90; break;
                case Surface.ROTATION_180: degrees = 180; break;
                case Surface.ROTATION_270: degrees = 270; break;
            }
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(0, info);
            int result;
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
                result = (info.orientation + degrees) % 360;
                result = (360 - result) % 360;
            } else {
                result = (info.orientation - degrees + 360) % 360;
            }
            displayRotation = result;
            camera.setDisplayOrientation(result);
            camera.setPreviewDisplay(holder);
            camera.startPreview();
            applyPreviewAspect();
        } catch (Throwable t) {
            try {
                camera.release();
            } catch (Throwable ignored) {
            }
            camera = null;
            Toast.makeText(this, "相机初始化失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 按预览分辨率把 SurfaceView 调成同宽高比，多出的部分裁掉，避免画面被拉伸 */
    private void applyPreviewAspect() {
        if (preview == null || previewWidth <= 0 || previewHeight <= 0) return;
        preview.post(new Runnable() {
            @Override
            public void run() {
                if (preview.getParent() == null) return;
                View parent = (View) preview.getParent();
                int pw = parent.getWidth();
                int ph = parent.getHeight();
                if (pw <= 0 || ph <= 0) return;
                boolean rotated = displayRotation == 90 || displayRotation == 270;
                float dispW = rotated ? previewHeight : previewWidth;
                float dispH = rotated ? previewWidth : previewHeight;
                float ratio = dispH / dispW; // 显示画面高/宽
                int w = pw;
                int h = (int) (pw * ratio + 0.5f);
                if (h < ph) {
                    h = ph;
                    w = (int) (ph / ratio + 0.5f);
                }
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) preview.getLayoutParams();
                lp.width = w;
                lp.height = h;
                lp.gravity = Gravity.CENTER;
                preview.setLayoutParams(lp);
            }
        });
    }

    /** 点按预览：把屏幕坐标映射到相机传感器坐标，设置对焦区域 */
    private void focusAt(float tx, float ty) {
        if (camera == null || taking) return;
        int vw = preview.getWidth();
        int vh = preview.getHeight();
        if (vw <= 0 || vh <= 0 || previewWidth <= 0 || previewHeight <= 0) return;
        // 触摸坐标是 SurfaceView 内部的，对焦框画在 root 上；
        // 预览被居中裁切后 left/top 可能为负，必须加上预览在父容器中的偏移。
        if (focusRing != null) focusRing.show(tx + preview.getX(), ty + preview.getY());

        boolean rotated = displayRotation == 90 || displayRotation == 270;
        float dispW = rotated ? previewHeight : previewWidth;
        float dispH = rotated ? previewWidth : previewHeight;
        float scale = Math.max(vw / dispW, vh / dispH);
        float contentW = dispW * scale;
        float contentH = dispH * scale;
        float ox = (vw - contentW) / 2f;
        float oy = (vh - contentH) / 2f;
        float nx = (tx - ox) / contentW;
        float ny = (ty - oy) / contentH;
        nx = Math.max(0, Math.min(1, nx));
        ny = Math.max(0, Math.min(1, ny));

        // 屏幕显示是相机缓冲顺时针旋转后的结果，这里反向映射回传感器坐标
        float bx, by;
        switch (displayRotation) {
            case 90:
                bx = ny;
                by = 1f - nx;
                break;
            case 180:
                bx = 1f - nx;
                by = 1f - ny;
                break;
            case 270:
                bx = 1f - ny;
                by = nx;
                break;
            default:
                bx = nx;
                by = ny;
                break;
        }
        int cx = (int) (bx * 2000f - 1000f);
        int cy = (int) (by * 2000f - 1000f);
        int half = 160;
        RectF target = new RectF(cx - half, cy - half, cx + half, cy + half);
        RectF bounds = new RectF(-1000, -1000, 1000, 1000);
        if (target.left < bounds.left) { target.right += bounds.left - target.left; target.left = bounds.left; }
        if (target.top < bounds.top) { target.bottom += bounds.top - target.top; target.top = bounds.top; }
        if (target.right > bounds.right) { target.left -= target.right - bounds.right; target.right = bounds.right; }
        if (target.bottom > bounds.bottom) { target.top -= target.bottom - bounds.bottom; target.bottom = bounds.bottom; }

        try {
            Camera.Parameters p = camera.getParameters();
            List<String> modes = p.getSupportedFocusModes();
            if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            }
            Rect areaRect = new Rect((int) target.left, (int) target.top,
                    (int) target.right, (int) target.bottom);
            if (p.getMaxNumFocusAreas() > 0) {
                List<Camera.Area> areas = new java.util.ArrayList<Camera.Area>();
                areas.add(new Camera.Area(areaRect, 1000));
                p.setFocusAreas(areas);
            }
            if (p.getMaxNumMeteringAreas() > 0) {
                List<Camera.Area> areas = new java.util.ArrayList<Camera.Area>();
                areas.add(new Camera.Area(areaRect, 1000));
                p.setMeteringAreas(areas);
            }
            camera.setParameters(p);
            camera.autoFocus(new Camera.AutoFocusCallback() {
                @Override
                public void onAutoFocus(boolean success, Camera cam) {
                    if (cam != null && !taking) {
                        preview.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (camera == null || taking) return;
                                try {
                                    Camera.Parameters q = camera.getParameters();
                                    List<String> ms = q.getSupportedFocusModes();
                                    if (ms != null && ms.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                                        q.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                                    }
                                    q.setFocusAreas(null);
                                    q.setMeteringAreas(null);
                                    camera.setParameters(q);
                                } catch (Throwable ignored) {
                                }
                            }
                        }, 1600);
                    }
                }
            });
        } catch (Throwable ignored) {
            try {
                camera.autoFocus(null);
            } catch (Throwable ignored2) {
            }
        }
    }

    private void releaseCamera() {
        if (camera != null) {
            try {
                camera.stopPreview();
            } catch (Throwable ignored) {
            }
            try {
                camera.release();
            } catch (Throwable ignored) {
            }
            camera = null;
        }
    }

    private void takePicture() {
        if (camera == null || taking) return;
        taking = true;
        try {
            camera.autoFocus(null);
        } catch (Throwable ignored) {
        }
        try {
            camera.takePicture(null, null, new Camera.PictureCallback() {
                @Override
                public void onPictureTaken(byte[] data, Camera cam) {
                    savePhoto(data);
                    taking = false;
                    if (cam != null) {
                        try {
                            cam.startPreview();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
        } catch (Throwable t) {
            taking = false;
            Toast.makeText(this, "拍照失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void savePhoto(byte[] data) {
        try {
            File f = Store.newPhoto(dir);
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(data);
            fos.close();
            shotCount++;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    updateCounter();
                    Toast.makeText(CameraActivity.this, "已保存到项目", Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Throwable t) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(CameraActivity.this, "保存失败：" + t.getMessage(),
                            Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_CAMERA) {
            boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            if (!ok) {
                Toast.makeText(this, "没有相机权限，无法拍照", Toast.LENGTH_LONG).show();
                finish();
            } else if (surfaceReady()) {
                openCamera();
            }
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
        if (camera == null && surfaceReady()
                && checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
            return;
        }
        if (camera != null) {
            try {
                camera.stopPreview();
                camera.setPreviewDisplay(h);
                camera.startPreview();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        releaseCamera();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Life.onResume();
        // 如果是从后台真正回到 App，先退回主页做指纹验证
        if (Life.pending && MainActivity.lockOn(this)) {
            Life.pending = false;
            MainActivity.resetLock();
            Intent mi = new Intent(this, MainActivity.class);
            mi.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(mi);
            finish();
            return;
        }
        if (surfaceReady()
                && checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        Life.onPause();
        releaseCamera();
    }

    @Override
    protected void onDestroy() {
        finished = true;
        releaseCamera();
        super.onDestroy();
    }

    /** 点按位置的黄色对焦框，短暂显示后淡出 */
    private class FocusRingView extends View {
        private float x, y;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean visible;

        FocusRingView(android.content.Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(0xFFFFD54F);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0x22FFD54F);
            setAlpha(0f);
        }

        void show(float sx, float sy) {
            x = sx;
            y = sy;
            visible = true;
            animate().cancel();
            setAlpha(1f);
            invalidate();
            animate().alpha(0f).setStartDelay(700).setDuration(700).withEndAction(new Runnable() {
                @Override
                public void run() {
                    visible = false;
                    invalidate();
                }
            }).start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!visible) return;
            float half = dp(36);
            RectF r = new RectF(x - half, y - half, x + half, y + half);
            canvas.drawRoundRect(r, dp(6), dp(6), fill);
            canvas.drawRoundRect(r, dp(6), dp(6), p);
            // 四角短线，更像相机对焦框
            float len = dp(12);
            canvas.drawLine(r.left, r.top, r.left + len, r.top, p);
            canvas.drawLine(r.left, r.top, r.left, r.top + len, p);
            canvas.drawLine(r.right, r.top, r.right - len, r.top, p);
            canvas.drawLine(r.right, r.top, r.right, r.top + len, p);
            canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, p);
            canvas.drawLine(r.left, r.bottom, r.left, r.bottom - len, p);
            canvas.drawLine(r.right, r.bottom, r.right - len, r.bottom, p);
            canvas.drawLine(r.right, r.bottom, r.right, r.bottom - len, p);
        }
    }
}
