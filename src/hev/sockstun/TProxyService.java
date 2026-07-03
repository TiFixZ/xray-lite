package hev.sockstun;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import com.codex.xraylite.MainActivity;

/** Android 4.1 compatible VPN wrapper around hev-socks5-tunnel. */
public final class TProxyService extends VpnService {
    private static native void TProxyStartService(String configPath, int fd);
    private static native void TProxyStopService();
    private static native long[] TProxyGetStats();

    public static final String ACTION_CONNECT = "com.codex.xraylite.TUN_CONNECT";
    public static final String ACTION_DISCONNECT = "com.codex.xraylite.TUN_DISCONNECT";
    public static final String EXTRA_SERVER = "server";
    public static final String EXTRA_MTU = "mtu";
    public static final String EXTRA_UDP_TCP = "udp-tcp";
    public static final String EXTRA_BYPASS_LAN = "bypass-lan";
    public static final String EXTRA_LOW_MEMORY = "low-memory";

    public static volatile boolean running;
    public static volatile String status = "TUN выключен";

    private static boolean available;
    private ParcelFileDescriptor tunFd;

    static {
        try {
            System.loadLibrary("hev-socks5-tunnel");
            available = true;
            Log.i("XrayLiteTun", "native library loaded");
        } catch (Throwable error) {
            available = false;
            Log.e("XrayLiteTun", "native library load failed", error);
        }
    }

    public static boolean isAvailable() { return available; }

    public static long[] stats() {
        if (!available || !running) return new long[] { 0, 0, 0, 0 };
        try { return TProxyGetStats(); } catch (Throwable ignored) {
            return new long[] { 0, 0, 0, 0 };
        }
    }

    @Override
    public IBinder onBind(Intent intent) { return super.onBind(intent); }

    @Override
    public int onStartCommand(final Intent intent, int flags, int startId) {
        if (intent != null && ACTION_DISCONNECT.equals(intent.getAction())) {
            stopVpn(true);
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_CONNECT.equals(intent.getAction())) {
            final String server = intent.getStringExtra(EXTRA_SERVER);
            final int mtu = sanitizeMtu(intent.getIntExtra(EXTRA_MTU, 1500));
            final boolean udpTcp = intent.getBooleanExtra(EXTRA_UDP_TCP, false);
            final boolean bypassLan = intent.getBooleanExtra(EXTRA_BYPASS_LAN, true);
            final boolean lowMemory = intent.getBooleanExtra(EXTRA_LOW_MEMORY, true);
            startForegroundCompat();
            new Thread(new Runnable() {
                public void run() { startVpn(server, mtu, udpTcp, bypassLan, lowMemory); }
            }, "tun-starter").start();
        }
        return START_NOT_STICKY;
    }

    private synchronized void startVpn(String server, int mtu, boolean udpTcp, boolean bypassLan,
            boolean lowMemory) {
        if (running || tunFd != null) return;
        if (!available) {
            status = "Ошибка TUN: native library";
            stopSelf();
            return;
        }
        status = "Создание VPN-интерфейса...";
        try {
            String serverIp = resolveIpv4(server);
            Builder builder = new Builder();
            builder.setSession("Xray Lite TUN");
            builder.setMtu(mtu);
            builder.addAddress("198.18.0.1", 32);
            addRoutesExcept(builder, serverIp, bypassLan);
            builder.addDnsServer("198.18.0.2");
            tunFd = builder.establish();
            if (tunFd == null) throw new IOException("VPN permission denied");

            File config = new File(getCacheDir(), "tproxy.conf");
            FileOutputStream output = new FileOutputStream(config, false);
            String text =
                    "misc:\n" +
                    "  task-stack-size: 24576\n" +
                    "  tcp-buffer-size: 4096\n" +
                    "  max-session-count: " + (lowMemory ? 64 : 128) + "\n" +
                    "  log-level: warn\n" +
                    "tunnel:\n" +
                    "  mtu: " + mtu + "\n" +
                    "socks5:\n" +
                    "  address: '127.0.0.1'\n" +
                    "  port: 10808\n" +
                    "  udp: '" + (udpTcp ? "tcp" : "udp") + "'\n" +
                    "mapdns:\n" +
                    "  address: 198.18.0.2\n" +
                    "  port: 53\n" +
                    "  network: 240.0.0.0\n" +
                    "  netmask: 240.0.0.0\n" +
                    "  cache-size: 512\n";
            output.write(text.getBytes("UTF-8"));
            output.close();

            TProxyStartService(config.getAbsolutePath(), tunFd.getFd());
            running = true;
            status = "TUN включён • MTU " + mtu + " • UDP " +
                    (udpTcp ? "over TCP" : "native") + " • " + serverIp;
            Log.i("XrayLiteTun", status);
        } catch (Throwable error) {
            Log.e("XrayLiteTun", "TUN start failed", error);
            status = "Ошибка TUN: " + shortMessage(error);
            stopVpn(false);
            stopSelf();
        }
    }

    /** Routes public IPv4 through VPN, while LAN, multicast and Xray's server
     * stay on the physical network. The 240/4 map-DNS range remains in VPN. */
    private void addRoutesExcept(Builder builder, String excludedIp, boolean bypassLan) throws Exception {
        List<long[]> excluded = new ArrayList<long[]>();
        if (bypassLan) {
            excludeCidr(excluded, "0.0.0.0", 8);
            excludeCidr(excluded, "10.0.0.0", 8);
            excludeCidr(excluded, "100.64.0.0", 10);
            excludeCidr(excluded, "127.0.0.0", 8);
            excludeCidr(excluded, "169.254.0.0", 16);
            excludeCidr(excluded, "172.16.0.0", 12);
            excludeCidr(excluded, "192.168.0.0", 16);
        }
        excludeCidr(excluded, "224.0.0.0", 4);
        excludeCidr(excluded, "255.255.255.255", 32);
        excludeCidr(excluded, excludedIp, 32);
        Collections.sort(excluded, new Comparator<long[]>() {
            public int compare(long[] a, long[] b) {
                return a[0] < b[0] ? -1 : (a[0] == b[0] ? 0 : 1);
            }
        });

        long cursor = 0;
        for (int i = 0; i < excluded.size(); i++) {
            long[] range = excluded.get(i);
            if (range[0] > cursor) addRange(builder, cursor, range[0] - 1);
            if (range[1] == 0xffffffffL) return;
            if (range[1] + 1 > cursor) cursor = range[1] + 1;
        }
        if (cursor <= 0xffffffffL) addRange(builder, cursor, 0xffffffffL);
    }

    private int sanitizeMtu(int value) {
        return value == 1280 || value == 1400 || value == 1500 ? value : 1500;
    }

    private void excludeCidr(List<long[]> ranges, String address, int prefix) throws Exception {
        long start = ipv4ToLong(address);
        long size = 1L << (32 - prefix);
        long mask = (0xffffffffL << (32 - prefix)) & 0xffffffffL;
        start &= mask;
        ranges.add(new long[] { start, start + size - 1 });
    }

    private void addRange(Builder builder, long start, long end) {
        while (start <= end) {
            long block = start == 0 ? (1L << 32) : Long.lowestOneBit(start);
            long remaining = end - start + 1;
            while (block > remaining) block >>= 1;
            int bits = 0;
            for (long value = block; value > 1; value >>= 1) bits++;
            builder.addRoute(longToIpv4(start), 32 - bits);
            start += block;
        }
    }

    private String resolveIpv4(String value) throws Exception {
        if (value == null || value.length() == 0) throw new Exception("server address missing");
        InetAddress[] addresses = InetAddress.getAllByName(value);
        for (int i = 0; i < addresses.length; i++) {
            if (addresses[i] instanceof Inet4Address) return addresses[i].getHostAddress();
        }
        throw new Exception("IPv4 server not found");
    }

    private long ipv4ToLong(String value) throws Exception {
        byte[] bytes = InetAddress.getByName(value).getAddress();
        if (bytes.length != 4) throw new Exception("not IPv4");
        return ((bytes[0] & 255L) << 24) | ((bytes[1] & 255L) << 16) |
                ((bytes[2] & 255L) << 8) | (bytes[3] & 255L);
    }

    private String longToIpv4(long value) {
        return ((value >>> 24) & 255) + "." + ((value >>> 16) & 255) + "." +
                ((value >>> 8) & 255) + "." + (value & 255);
    }

    private void startForegroundCompat() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 1, open, 0);
        Notification notification = new Notification.Builder(this)
                .setContentTitle("Xray Lite TUN")
                .setContentText("VPN активен")
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentIntent(pending)
                .getNotification();
        startForeground(8, notification);
    }

    private synchronized void stopVpn(boolean finish) {
        if (running) {
            try { TProxyStopService(); } catch (Throwable error) {
                Log.w("XrayLiteTun", "native stop failed", error);
            }
        }
        running = false;
        if (tunFd != null) {
            try { tunFd.close(); } catch (IOException ignored) {}
            tunFd = null;
        }
        stopForeground(true);
        if (!status.startsWith("Ошибка")) status = "TUN выключен";
        if (finish) stopSelf();
    }

    private String shortMessage(Throwable error) {
        String value = error.getMessage();
        if (value == null || value.length() == 0) value = error.getClass().getSimpleName();
        return value.length() > 70 ? value.substring(0, 70) : value;
    }

    @Override
    public void onRevoke() {
        stopVpn(true);
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        stopVpn(false);
        super.onDestroy();
    }
}
