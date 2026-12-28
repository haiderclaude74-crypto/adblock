package com.example.adblock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.service.quicksettings.TileService;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class AdVpnService extends VpnService {

    private static final String FAKE_DNS = "10.111.0.1";
    private static final String[] PUBLIC_DNS = {"8.8.8.8", "1.1.1.1"};

    // حالة الحماية وعدد المحجوبات، تقراها الواجهة
    static volatile boolean active;
    static final AtomicInteger count = new AtomicInteger();

    private final Set<String> blocked = new HashSet<>();
    private volatile boolean running;
    private Thread worker;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            running = false;
            setActive(false);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        showNotification();
        if (!running) {
            running = true;
            worker = new Thread(this::runVpn);
            worker.start();
        }
        return START_STICKY;
    }

    private void setActive(boolean on) {
        active = on;
        TileService.requestListeningState(this, new ComponentName(this, AdTileService.class));
    }

    // إشعار ثابت بيه زر إطفاء
    private void showNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                "vpn", "حالة الحماية", NotificationManager.IMPORTANCE_LOW));

        PendingIntent open = PendingIntent.getActivity(this, 1,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, AdVpnService.class).setAction("STOP"),
                PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, "vpn")
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle("AdBlock شغال")
                .setContentText("الحماية من الإعلانات مفعلة")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "إطفاء", stop).build())
                .build();

        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED);
        } else {
            startForeground(1, n);
        }
    }

    @Override
    public void onDestroy() {
        setActive(false);
        running = false;
        super.onDestroy();
    }

    @Override
    public void onRevoke() {
        running = false;
        stopSelf();
    }

    private void loadList() throws IOException {
        if (!blocked.isEmpty()) return;
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(getAssets().open("hosts.txt")))) {
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 2 && parts[0].equals("0.0.0.0")) {
                    blocked.add(parts[1].toLowerCase(Locale.ROOT));
                }
            }
        }
    }

    private void runVpn() {
        ExecutorService pool = Executors.newCachedThreadPool();
        try {
            loadList();
            Builder builder = new Builder()
                    .setSession("AdBlock")
                    .addAddress("10.111.0.2", 32)
                    .addDnsServer(FAKE_DNS)
                    .addRoute(FAKE_DNS, 32)          // بس طلبات DNS تمر بالتطبيق
                    .allowFamily(OsConstants.AF_INET6);

            // يوتيوب إعلاناته ما تنحجب بهاي الطريقة، فنخليه خارج الـ VPN
            try {
                builder.addDisallowedApplication("com.google.android.youtube");
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            }
            if (android.os.Build.VERSION.SDK_INT >= 29) builder.setMetered(false);

            try (ParcelFileDescriptor tun = builder.establish()) {
                if (tun == null) return;
                setActive(true);
                FileInputStream in = new FileInputStream(tun.getFileDescriptor());
                FileOutputStream out = new FileOutputStream(tun.getFileDescriptor());
                byte[] buffer = new byte[32767];

                StructPollfd fd = new StructPollfd();
                fd.fd = tun.getFileDescriptor();
                fd.events = (short) OsConstants.POLLIN;

                while (running && Thread.currentThread() == worker) {
                    if (Os.poll(new StructPollfd[]{fd}, 500) <= 0) continue;
                    int length = in.read(buffer);
                    if (length > 0) {
                        byte[] packet = Arrays.copyOf(buffer, length);
                        pool.execute(() -> handle(packet, out));
                    }
                }
            }
        } catch (Exception e) {
            android.util.Log.e("AdBlock", "VPN error", e);
        } finally {
            pool.shutdownNow();
            // إذا تشغلت من جديد بهالأثناء، لا نطفي الجديدة
            if (Thread.currentThread() == worker) {
                running = false;
                setActive(false);
                stopForeground(true);
                stopSelf();
            }
        }
    }

    private void handle(byte[] p, FileOutputStream out) {
        try {
            if (p.length < 28 || (p[0] >> 4) != 4 || p[9] != 17) return;   // IPv4 + UDP
            int ip = (p[0] & 0x0F) * 4;
            if (read16(p, ip + 2) != 53) return;

            byte[] query = Arrays.copyOfRange(p, ip + 8, p.length);
            if (query.length < 12) return;

            // قراءة اسم الموقع من الطلب
            StringBuilder name = new StringBuilder();
            int pos = 12;
            while (pos < query.length && query[pos] != 0) {
                int len = query[pos] & 0xFF;
                if (pos + 1 + len > query.length) return;
                if (name.length() > 0) name.append('.');
                name.append(new String(query, pos + 1, len, "US-ASCII"));
                pos += len + 1;
            }
            int end = pos + 5;   // صفر النهاية + النوع + الصنف
            if (end > query.length) return;

            byte[] answer;
            if (isBlocked(name.toString().toLowerCase(Locale.ROOT))) {
                count.incrementAndGet();
                answer = notFound(query, end);
            } else {
                answer = forward(query);
            }

            byte[] reply = wrap(p, ip, answer);
            synchronized (out) {
                out.write(reply);
            }
        } catch (Exception ignored) {
            // إذا فشل طلب، التطبيق صاحب الطلب يعيد المحاولة
        }
    }

    private boolean isBlocked(String host) {
        while (true) {
            if (blocked.contains(host)) return true;
            int dot = host.indexOf('.');
            if (dot < 0) return false;
            host = host.substring(dot + 1);
        }
    }

    private byte[] notFound(byte[] query, int end) {
        byte[] r = Arrays.copyOf(query, end);
        r[2] = (byte) 0x81;
        r[3] = (byte) 0x83;                       // NXDOMAIN
        write16(r, 4, 1);
        write16(r, 6, 0);
        write16(r, 8, 0);
        write16(r, 10, 0);
        return r;
    }

    // DNS مال شبكتك الحالية، ووياه سيرفرات عامة احتياط
    private List<InetAddress> servers() throws IOException {
        List<InetAddress> list = new ArrayList<>();
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        for (Network network : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            LinkProperties link = cm.getLinkProperties(network);
            if (caps == null || link == null
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
            list.addAll(link.getDnsServers());
        }
        for (String ip : PUBLIC_DNS) list.add(InetAddress.getByName(ip));
        return list;
    }

    // نسأل كل السيرفرات سوه وناخذ أسرع جواب
    private byte[] forward(byte[] query) throws IOException {
        try (DatagramSocket socket = new DatagramSocket()) {
            protect(socket);                      // حتى ما يرجع الطلب للـ VPN
            socket.setSoTimeout(5000);
            for (InetAddress server : servers()) {
                try {
                    socket.send(new DatagramPacket(query, query.length, server, 53));
                } catch (IOException ignored) {
                    // هذا السيرفر ما يوصل، نجرب اللي بعده
                }
            }
            byte[] buffer = new byte[4096];
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            do {
                socket.receive(response);
            } while (response.getLength() < 12
                    || buffer[0] != query[0] || buffer[1] != query[1]);
            return Arrays.copyOf(buffer, response.getLength());
        }
    }

    // تغليف الرد بترويسة IP و UDP
    private byte[] wrap(byte[] req, int ip, byte[] dns) {
        byte[] r = new byte[28 + dns.length];
        r[0] = 0x45;
        write16(r, 2, r.length);
        r[8] = 64;
        r[9] = 17;
        System.arraycopy(req, 16, r, 12, 4);      // تبديل المصدر والهدف
        System.arraycopy(req, 12, r, 16, 4);

        int sum = 0;
        for (int i = 0; i < 20; i += 2) sum += read16(r, i);
        while ((sum >> 16) != 0) sum = (sum & 0xFFFF) + (sum >> 16);
        write16(r, 10, ~sum);

        write16(r, 20, 53);
        write16(r, 22, read16(req, ip));
        write16(r, 24, 8 + dns.length);
        System.arraycopy(dns, 0, r, 28, dns.length);
        return r;
    }

    private static int read16(byte[] b, int i) {
        return ((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF);
    }

    private static void write16(byte[] b, int i, int v) {
        b[i] = (byte) (v >> 8);
        b[i + 1] = (byte) v;
    }
}
