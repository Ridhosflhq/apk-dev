package com.bbassist;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 1;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = dp(20);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, dp(36), pad, pad);
        root.setBackgroundColor(Color.parseColor("#A57340"));

        TextView title = new TextView(this);
        title.setText("Block Blast Assistant");
        title.setTextSize(24);
        title.setTextColor(Color.WHITE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        TextView info = new TextView(this);
        info.setText("Cara pakai:\n\n"
                + "1. Izinkan aplikasi tampil di atas aplikasi lain.\n"
                + "2. Tekan Mulai dan pilih \"Seluruh layar\" saat Android meminta izin rekam layar.\n"
                + "3. Buka Block Blast. Geser gagang kuning di tepi kiri layar ke kanan: "
                + "layar langsung di-screenshot dan rekomendasi muncul di sidebar.\n\n"
                + "Gambar layar hanya diproses di HP ini, tidak dikirim ke mana pun.");
        info.setTextSize(15);
        info.setTextColor(Color.parseColor("#FFF7E6"));
        info.setPadding(0, dp(12), 0, dp(16));
        root.addView(info);

        root.addView(button("1. Izinkan tampil di atas aplikasi lain", v -> {
            if (Settings.canDrawOverlays(this)) {
                toast("Izin sudah diberikan");
            } else {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            }
        }));
        root.addView(button("2. Mulai", v -> start()));
        root.addView(button("Berhenti", v -> {
            stopService(new Intent(this, OverlayService.class));
            refresh();
        }));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(14);
        status.setPadding(0, dp(16), 0, 0);
        root.addView(status);

        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        String s = "Izin tampil di atas: " + (Settings.canDrawOverlays(this) ? "sudah" : "belum")
                + "\nStatus: " + (OverlayService.running ? "aktif, gagang ada di tepi kiri" : "tidak aktif");
        status.setText(s);
    }

    private void start() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Berikan izin tampil di atas aplikasi lain dulu (langkah 1)");
            return;
        }
        if (OverlayService.running) {
            toast("Sudah aktif");
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CAPTURE) return;
        if (res != RESULT_OK || data == null) {
            toast("Izin rekam layar ditolak");
            return;
        }
        Intent svc = new Intent(this, OverlayService.class);
        svc.putExtra("code", res);
        svc.putExtra("data", data);
        startForegroundService(svc);
        toast("Aktif. Buka Block Blast lalu geser gagang di tepi kiri.");
        moveTaskToBack(true);
    }

    private Button button(String text, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
