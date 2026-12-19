package com.bbassist;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

public class OverlayService extends Service {
    static volatile boolean running = false;
    private static final String CH = "bb";

    private WindowManager wm;
    private View handle;
    private WindowManager.LayoutParams handleLp;
    private WebView web;
    private WindowManager.LayoutParams panelLp;
    private boolean panelShown = false, pageReady = false;
    private String pendingUrl = null;

    private MediaProjection projection;
    private VirtualDisplay vd;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler bg;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private Image latest;
    private int sw, sh;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (running || intent == null) return START_NOT_STICKY;
        startForegroundNow();
        int code = intent.getIntExtra("code", 0);
        Intent data = intent.getParcelableExtra("data");
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(code, data);
        if (projection == null) { stopSelf(); return START_NOT_STICKY; }
        running = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        setupCapture();
        addHandle();
        return START_NOT_STICKY;
    }

    private void startForegroundNow() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Block Blast Assistant", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, OverlayService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH)
                .setContentTitle("Block Blast Assistant aktif")
                .setContentText("Geser gagang di tepi kiri untuk rekomendasi")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .addAction(new Notification.Action.Builder(null, "Berhenti", stop).build())
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, n);
    }

    // ---------- screen capture ----------
    private void setupCapture() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        sw = dm.widthPixels; sh = dm.heightPixels;
        thread = new HandlerThread("cap"); thread.start();
        bg = new Handler(thread.getLooper());
        reader = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(r -> {
            Image img = null;
            try { img = r.acquireLatestImage(); } catch (Exception ignored) {}
            if (img == null) return;
            synchronized (lock) { if (latest != null) latest.close(); latest = img; }
        }, bg);
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { main.post(OverlayService.this::stopSelf); }
        }, main);
        vd = projection.createVirtualDisplay("bb", sw, sh, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, bg);
    }

    private Bitmap grab() {
        synchronized (lock) {
            if (latest == null) return null;
            Image.Plane p = latest.getPlanes()[0];
            ByteBuffer buf = p.getBuffer();
            int ps = p.getPixelStride(), rs = p.getRowStride();
            int w = latest.getWidth(), h = latest.getHeight();
            Bitmap full = Bitmap.createBitmap(rs / ps, h, Bitmap.Config.ARGB_8888);
            buf.rewind();
            full.copyPixelsFromBuffer(buf);
            Bitmap crop = Bitmap.createBitmap(full, 0, 0, w, h);
            int tw = 720, th = Math.round(h * 720f / w);
            return Bitmap.createScaledBitmap(crop, tw, th, true);
        }
    }

    // ---------- edge handle ----------
    @SuppressLint("ClickableViewAccessibility")
    private void addHandle() {
        handle = new View(this);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor("#CCF7C437"));
        float r = dp(8);
        gd.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        handle.setBackground(gd);
        handleLp = new WindowManager.LayoutParams(dp(14), dp(120),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        handleLp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        handleLp.y = -dp(80);
        final float[] down = new float[3];
        handle.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX(); down[1] = e.getRawY(); down[2] = handleLp.y; return true;
                case MotionEvent.ACTION_MOVE:
                    float dy = e.getRawY() - down[1];
                    if (Math.abs(dy) > dp(12) && Math.abs(e.getRawX() - down[0]) < dp(30)) {
                        handleLp.y = Math.round(down[2] + dy); // drag up/down to reposition
                        wm.updateViewLayout(handle, handleLp);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    float dx = e.getRawX() - down[0];
                    float ddy = Math.abs(e.getRawY() - down[1]);
                    if (dx > dp(24) || (Math.abs(dx) < dp(8) && ddy < dp(8))) openPanel();
                    return true;
            }
            return false;
        });
        wm.addView(handle, handleLp);
    }

    // ---------- sidebar ----------
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void ensurePanel() {
        if (web != null) return;
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        web.setBackgroundColor(Color.parseColor("#A57340"));
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                pageReady = true;
                if (pendingUrl != null) { send(pendingUrl); pendingUrl = null; }
            }
        });
        web.loadUrl("file:///android_asset/index.html?app=1");
        panelLp = new WindowManager.LayoutParams(Math.round(sw * 0.92f), -1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        panelLp.gravity = Gravity.START | Gravity.TOP;
    }

    private void openPanel() {
        if (panelShown) return;
        handle.setVisibility(View.INVISIBLE);
        // give the screen a moment to redraw without the handle, then grab the frame
        main.postDelayed(() -> {
            Bitmap bmp = grab();
            handle.setVisibility(View.VISIBLE);
            if (bmp == null) { Toast.makeText(this, "Belum ada gambar layar, coba lagi", Toast.LENGTH_SHORT).show(); return; }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out);
            String url = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            ensurePanel();
            wm.addView(web, panelLp);
            panelShown = true;
            if (pageReady) send(url); else pendingUrl = url;
        }, 180);
    }

    private void send(String url) {
        web.evaluateJavascript("window.bbAnalyzeUrl && window.bbAnalyzeUrl('" + url + "')", null);
    }

    private void closePanel() {
        if (!panelShown) return;
        wm.removeView(web);
        panelShown = false;
    }

    class Bridge {
        @JavascriptInterface public void close() { main.post(OverlayService.this::closePanel); }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    public void onDestroy() {
        running = false;
        try { if (panelShown) wm.removeView(web); } catch (Exception ignored) {}
        try { if (handle != null) wm.removeView(handle); } catch (Exception ignored) {}
        if (web != null) web.destroy();
        if (vd != null) vd.release();
        if (reader != null) reader.close();
        synchronized (lock) { if (latest != null) { latest.close(); latest = null; } }
        if (projection != null) projection.stop();
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }
}
