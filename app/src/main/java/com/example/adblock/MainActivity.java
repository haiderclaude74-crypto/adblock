package com.example.adblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.VpnService;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.animation.ArgbEvaluator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.Window;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {

    private static final int BLACK = 0xFF0B0B0D;
    private static final int CARD = 0xFF17161A;
    private static final int GOLD = 0xFFD4AF37;
    private static final int GREY = 0xFF9A958A;
    private static final int RED = 0xFFD32F2F;
    private static final int GREEN = 0xFF1FAF54;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status, hint, counter;

    // تحديث الشاشة كل نص ثانية
    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            boolean on = AdVpnService.active;
            status.setText(on ? "الحماية شغالة" : "الحماية متوقفة");
            status.setTextColor(on ? GREEN : RED);
            hint.setText(on ? "اضغط الزر للإيقاف" : "اضغط الزر للتشغيل");
            counter.setText(String.valueOf(AdVpnService.count.get()));
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setBackgroundDrawable(new ColorDrawable(BLACK));
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));

        TextView title = text("AdBlock", 34, GOLD);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.15f);
        root.addView(title);
        root.addView(text("درعك ضد الإعلانات", 15, GREY));

        root.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));

        PowerButton power = new PowerButton(this);
        power.setOnClickListener(v -> toggle());
        root.addView(power, new LinearLayout.LayoutParams(dp(280), dp(280)));

        status = text("", 22, RED);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(status);
        hint = text("", 14, GREY);
        root.addView(hint);

        root.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable border = new GradientDrawable();
        border.setColor(CARD);
        border.setCornerRadius(dp(18));
        border.setStroke(dp(1), GOLD);
        card.setBackground(border);
        counter = text("0", 32, GOLD);
        counter.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(counter);
        card.addView(text("طلبات إعلانية محجوبة", 14, GREY));
        root.addView(card, new LinearLayout.LayoutParams(-1, -2));

        TextView version = text("الإصدار " + BuildConfig.VERSION_NAME + " (تصميم حيدر كحيط)", 12, GREY);
        version.setPadding(0, dp(12), 0, 0);
        root.addView(version);

        setContentView(root);

        // أندرويد 13 وفوق يحتاج إذن الإشعارات
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        }

        if (state == null) new Thread(this::checkUpdate).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void toggle() {
        if (AdVpnService.active) {
            startService(new Intent(this, AdVpnService.class).setAction("STOP"));
            return;
        }
        // أول مرة يطلب الأندرويد موافقتك على الـ VPN
        Intent ask = VpnService.prepare(this);
        if (ask != null) startActivityForResult(ask, 1);
        else startForegroundService(new Intent(this, AdVpnService.class));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    // الزر الدائري المتحرك
    private class PowerButton extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final ArgbEvaluator blend = new ArgbEvaluator();
        private float mix = AdVpnService.active ? 1 : 0;

        PowerButton(Context context) {
            super(context);
            setClickable(true);
            setContentDescription("تشغيل أو إيقاف الحماية");
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) * 0.31f;
            long now = SystemClock.uptimeMillis();
            boolean on = AdVpnService.active;

            mix += ((on ? 1 : 0) - mix) * 0.08f;       // انتقال ناعم بين اللونين
            int color = (int) blend.evaluate(mix, RED, GREEN);
            if (isPressed()) r *= 0.95f;

            // موجات النبض من تكون الحماية شغالة
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            if (on) {
                for (int i = 0; i < 2; i++) {
                    float t = ((now + i * 1000) % 2000) / 2000f;
                    paint.setColor(color);
                    paint.setAlpha((int) ((1 - t) * 150));
                    canvas.drawCircle(cx, cy, r * (1.2f + 0.38f * t), paint);
                }
            }

            // الحلقة الذهبية والقوس الدوار
            paint.setColor(GOLD);
            paint.setAlpha(90);
            canvas.drawCircle(cx, cy, r * 1.18f, paint);
            paint.setAlpha(255);
            paint.setStrokeWidth(dp(5));
            paint.setStrokeCap(Paint.Cap.ROUND);
            box.set(cx - r * 1.18f, cy - r * 1.18f, cx + r * 1.18f, cy + r * 1.18f);
            float angle = (now % 6000) * 0.06f;
            canvas.drawArc(box, angle, 70, false, paint);
            canvas.drawArc(box, angle + 180, 70, false, paint);

            // قرص الزر
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawCircle(cx, cy, r, paint);

            // رمز التشغيل
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(9));
            paint.setColor(Color.WHITE);
            float s = r * 0.42f;
            box.set(cx - s, cy - s, cx + s, cy + s);
            canvas.drawArc(box, -55, 290, false, paint);
            canvas.drawLine(cx, cy - s * 1.3f, cx, cy - s * 0.25f, paint);

            postInvalidateOnAnimation();
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }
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
            startForegroundService(new Intent(this, AdVpnService.class));
        }
    }
}
