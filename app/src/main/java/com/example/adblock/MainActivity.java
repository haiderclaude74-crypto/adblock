package com.example.adblock;
 
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.VpnService;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
 
import org.json.JSONObject;
 
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
 
public class MainActivity extends Activity {
 
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
 
        Button start = new Button(this);
        start.setText("تشغيل الحجب");
        start.setOnClickListener(v -> {
            // أول مرة يطلب الأندرويد موافقتك على الـ VPN
            Intent ask = VpnService.prepare(this);
            if (ask != null) startActivityForResult(ask, 1);
            else startService(new Intent(this, AdVpnService.class));
        });
 
        Button stop = new Button(this);
        stop.setText("إيقاف");
        stop.setOnClickListener(v ->
                startService(new Intent(this, AdVpnService.class).setAction("STOP")));
 
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.addView(start);
        layout.addView(stop);
        setContentView(layout);
 
        if (state == null) new Thread(this::checkUpdate).start();
    }
 
    private void checkUpdate() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://api.github.com/repos/" + BuildConfig.REPO + "/releases/latest")
                    .openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
 
            StringBuilder body = new StringBuilder();
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = in.readLine()) != null) body.append(line);
            }
 
            JSONObject release = new JSONObject(body.toString());
            int latest = Integer.parseInt(release.getString("tag_name").substring(1));
            if (latest <= BuildConfig.VERSION_CODE) return;
 
            String url = release.getJSONArray("assets").getJSONObject(0)
                    .getString("browser_download_url");
 
            runOnUiThread(() -> {
                if (isFinishing()) return;
                new AlertDialog.Builder(this)
                        .setTitle("تحديث جديد")
                        .setMessage("متوفر إصدار أحدث، تريد تحدث؟")
                        .setPositiveButton("حدّث", (d, w) -> {
                            toast("جاري التنزيل...");
                            new Thread(() -> install(url)).start();
                        })
                        .setNegativeButton("لاحقاً", null)
                        .show();
            });
        } catch (Exception e) {
            android.util.Log.w("AdBlock", "update check failed", e);
        }
    }
 
    private void install(String url) {
        try {
            PackageInstaller installer = getPackageManager().getPackageInstaller();
            int id = installer.createSession(new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL));
 
            try (PackageInstaller.Session session = installer.openSession(id)) {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(30000);
                try (InputStream in = c.getInputStream();
                     OutputStream out = session.openWrite("app.apk", 0, -1)) {
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                    session.fsync(out);
                }
 
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (android.os.Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                PendingIntent result = PendingIntent.getActivity(
                        this, 0, new Intent(this, MainActivity.class), flags);
                session.commit(result.getIntentSender());
            }
        } catch (Exception e) {
            android.util.Log.e("AdBlock", "update failed", e);
            runOnUiThread(() -> toast("فشل التحديث"));
        }
    }
 
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // الأندرويد يطلب موافقتك على التنصيب
            startActivity((Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT));
        } else if (status != -999 && status != PackageInstaller.STATUS_SUCCESS) {
            toast("ما تنصب التحديث");
        }
    }
 
    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
 
    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == 1 && result == RESULT_OK) {
            startService(new Intent(this, AdVpnService.class));
        }
    }
}
 
