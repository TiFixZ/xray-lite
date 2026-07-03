package com.codex.xraylite;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

public final class XrayService extends Service {
    static final String ACTION_CONNECT = "com.codex.xraylite.CONNECT";
    static final String ACTION_DISCONNECT = "com.codex.xraylite.DISCONNECT";
    static final String EXTRA_PROFILE = "profile";
    static final String EXTRA_TUN = "tun";

    static volatile String status = "Отключено";
    static volatile boolean running;
    static volatile boolean starting;

    private static Process process;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean cancelRequested;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(final Intent intent, int flags, int startId) {
        if (intent != null && ACTION_DISCONNECT.equals(intent.getAction())) {
            cancelRequested = true;
            stopCore(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_CONNECT.equals(intent.getAction())) {
            if (running || starting) return START_NOT_STICKY;
            final String profile = intent.getStringExtra(EXTRA_PROFILE);
            final boolean tunMode = intent.getBooleanExtra(EXTRA_TUN, false);
            cancelRequested = false;
            starting = true;
            startForegroundCompat();
            new Thread(new Runnable() {
                public void run() {
                    try { startCore(profile, tunMode); }
                    finally { starting = false; }
                }
            }, "xray-starter").start();
        }
        return START_NOT_STICKY;
    }

    private void startForegroundCompat() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, 0);
        Notification notification = new Notification.Builder(this)
                .setContentTitle("Xray Lite")
                .setContentText("Подключение...")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentIntent(pending)
                .getNotification();
        startForeground(7, notification);
    }

    private void startCore(String profileText, boolean tunMode) {
        stopCore(false);
        startForegroundCompat();
        status = "Подготовка ядра...";
        try {
            if (profileText == null) throw new Exception("профиль не передан");
            File dir = getFilesDir();
            killLeftoverCores(dir);
            prepareCoreAssets(dir);
            File xray = copyAsset("xray", new File(dir, "xray"));
            copyAsset("cacert.pem", new File(dir, "cacert.pem"));
            xray.setExecutable(true, false);
            if (cancelRequested) throw new Exception("подключение отменено");

            JSONObject profile = new JSONObject(profileText);
            profile.remove(SubscriptionStore.PROFILE_SUB_ID);
            profile.remove(SubscriptionStore.PROFILE_SUB_NAME);
            sanitizeGeoReferences(profile);
            applyRuntimeOptions(profile);
            JSONObject log = profile.optJSONObject("log");
            if (log == null) {
                log = new JSONObject();
                profile.put("log", log);
            }
            boolean coreLogging = AppPrefs.bool(this, AppPrefs.CORE_LOGGING, false);
            log.put("loglevel", coreLogging ? "info" : "warning");
            if (coreLogging) log.remove("access"); else log.put("access", "none");
            String serverIp = pinServerToIpv4(profile);

            File config = new File(dir, "active.json");
            FileOutputStream configOutput = new FileOutputStream(config, false);
            configOutput.write(profile.toString().getBytes("UTF-8"));
            configOutput.close();

            ProcessBuilder builder = new ProcessBuilder(
                    xray.getAbsolutePath(), "run", "-c", config.getAbsolutePath());
            builder.directory(dir);
            builder.redirectErrorStream(true);
            Map<String, String> environment = builder.environment();
            environment.put("XRAY_LOCATION_ASSET", dir.getAbsolutePath());
            environment.put("SSL_CERT_FILE", new File(dir, "cacert.pem").getAbsolutePath());
            process = builder.start();
            if (cancelRequested) {
                process.destroy();
                throw new Exception("подключение отменено");
            }
            running = true;
            status = "Xray запущен, проверка...";
            acquireWakeLock();
            readLogs(process);

            long deadline = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < deadline && running && !cancelRequested) {
                if (proxyReady()) {
                    if (!tunMode) {
                        status = "Подключено: Proxy 127.0.0.1:10809";
                        Log.i("XrayLite", status);
                        return;
                    }
                    status = "Proxy готов, включение TUN...";
                    Intent startTun = new Intent(this, hev.sockstun.TProxyService.class);
                    startTun.setAction(hev.sockstun.TProxyService.ACTION_CONNECT);
                    startTun.putExtra(hev.sockstun.TProxyService.EXTRA_SERVER, serverIp);
                    startTun.putExtra(hev.sockstun.TProxyService.EXTRA_MTU, AppPrefs.mtu(this));
                    startTun.putExtra(hev.sockstun.TProxyService.EXTRA_UDP_TCP,
                            AppPrefs.bool(this, AppPrefs.UDP_OVER_TCP, false));
                    startTun.putExtra(hev.sockstun.TProxyService.EXTRA_BYPASS_LAN,
                            AppPrefs.bool(this, AppPrefs.BYPASS_LAN, true));
                    startTun.putExtra(hev.sockstun.TProxyService.EXTRA_LOW_MEMORY,
                            AppPrefs.bool(this, AppPrefs.LOW_MEMORY, true));
                    startService(startTun);

                    long tunDeadline = System.currentTimeMillis() + 10000;
                    while (System.currentTimeMillis() < tunDeadline && running && !cancelRequested) {
                        if (hev.sockstun.TProxyService.running) {
                            boolean shouldVerify = AppPrefs.bool(this,
                                    AppPrefs.VERIFY_CONNECTION, true);
                            if (shouldVerify) {
                                status = "TUN поднят, проверка сети...";
                                boolean verified = false;
                                for (int attempt = 0; attempt < 3 && running && !cancelRequested; attempt++) {
                                    if (directTunReady()) { verified = true; break; }
                                    Thread.sleep(600);
                                }
                                if (!verified) throw new Exception("TUN без доступа в сеть");
                                status = "Подключено и проверено: TUN • " + serverIp;
                            } else {
                                status = "Подключено: TUN • " + serverIp;
                            }
                            Log.i("XrayLite", status);
                            return;
                        }
                        if (hev.sockstun.TProxyService.status.startsWith("Ошибка")) break;
                        Thread.sleep(200);
                    }
                    throw new Exception(hev.sockstun.TProxyService.status);
                }
                if (process != null) {
                    try {
                        int exit = process.exitValue();
                        throw new Exception("Xray завершился: " + exit);
                    } catch (IllegalThreadStateException alive) {}
                }
                Thread.sleep(400);
            }
            if (cancelRequested) throw new Exception("подключение отменено");
            throw new Exception("proxy не ответил");
        } catch (Throwable error) {
            if (cancelRequested) {
                Log.i("XrayLite", "Connection cancelled");
                stopCore(false);
                status = "Отключено";
            } else {
                Log.e("XrayLite", "Connection failed", error);
                String failure = "Ошибка: " + shortMessage(error);
                stopCore(false);
                status = failure;
            }
        }
    }

    private String pinServerToIpv4(JSONObject profile) throws Exception {
        JSONObject outbound = findVless(profile);
        JSONObject endpoint = outbound.getJSONObject("settings")
                .getJSONArray("vnext").getJSONObject(0);
        String original = endpoint.getString("address");
        InetAddress[] addresses = InetAddress.getAllByName(original);
        String ipv4 = null;
        for (int i = 0; i < addresses.length; i++) {
            if (addresses[i] instanceof Inet4Address) {
                ipv4 = addresses[i].getHostAddress();
                break;
            }
        }
        if (ipv4 == null) throw new Exception("у сервера нет IPv4");
        preserveTlsServerName(outbound, original);
        endpoint.put("address", ipv4);
        return ipv4;
    }

    private JSONObject findVless(JSONObject profile) throws Exception {
        JSONArray outbounds = profile.getJSONArray("outbounds");
        for (int i = 0; i < outbounds.length(); i++) {
            JSONObject outbound = outbounds.getJSONObject(i);
            if ("vless".equals(outbound.optString("protocol"))) return outbound;
        }
        throw new Exception("VLESS не найден");
    }

    private void applyRuntimeOptions(JSONObject profile) throws Exception {
        int dnsMode = AppPrefs.dnsMode(this);
        if (dnsMode == 1) {
            profile.remove("dns");
        } else if (dnsMode == 2 || dnsMode == 3) {
            JSONObject dns = new JSONObject();
            JSONArray servers = new JSONArray();
            servers.put(dnsMode == 2 ? "1.1.1.1" : "8.8.8.8");
            dns.put("servers", servers);
            profile.put("dns", dns);
        }

        boolean sniffingEnabled = AppPrefs.bool(this, AppPrefs.SNIFFING, true);
        JSONArray inbounds = profile.optJSONArray("inbounds");
        if (inbounds != null) {
            for (int i = 0; i < inbounds.length(); i++) {
                JSONObject inbound = inbounds.optJSONObject(i);
                if (inbound == null) continue;
                JSONObject sniffing = inbound.optJSONObject("sniffing");
                if (sniffing == null) sniffing = new JSONObject();
                sniffing.put("enabled", sniffingEnabled);
                if (sniffingEnabled) {
                    JSONArray protocols = new JSONArray();
                    protocols.put("http");
                    protocols.put("tls");
                    protocols.put("quic");
                    sniffing.put("destOverride", protocols);
                    sniffing.put("routeOnly", true);
                }
                inbound.put("sniffing", sniffing);
            }
        }

        JSONObject vless = findVless(profile);
        JSONObject mux = vless.optJSONObject("mux");
        if (mux == null) mux = new JSONObject();
        boolean muxEnabled = AppPrefs.bool(this, AppPrefs.MUX, false);
        mux.put("enabled", muxEnabled);
        if (muxEnabled) mux.put("concurrency", AppPrefs.muxConcurrency(this));
        vless.put("mux", mux);
    }

    private void preserveTlsServerName(JSONObject outbound, String original) throws Exception {
        if (isIpv4Literal(original)) return;
        JSONObject stream = outbound.optJSONObject("streamSettings");
        if (stream == null) return;
        String security = stream.optString("security");
        String key = "tls".equals(security) ? "tlsSettings" :
                ("reality".equals(security) ? "realitySettings" : null);
        if (key == null) return;
        JSONObject settings = stream.optJSONObject(key);
        if (settings == null) {
            settings = new JSONObject();
            stream.put(key, settings);
        }
        if (settings.optString("serverName").length() == 0) settings.put("serverName", original);
    }

    private boolean isIpv4Literal(String value) {
        return value != null && value.matches("[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+");
    }

    private void readLogs(final Process active) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(active.getInputStream()));
                    String line;
                    while ((line = reader.readLine()) != null) {
                        Log.d("XrayLiteCore", line);
                        if (line.indexOf("Failed to start") >= 0 || line.indexOf("[Error]") >= 0) {
                            status = line.length() > 110 ? line.substring(0, 110) : line;
                        }
                    }
                } catch (Exception ignored) {}
            }
        }, "xray-log").start();
    }

    private boolean proxyReady() {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", 10809), 1000);
            socket.setSoTimeout(10000);
            OutputStream output = socket.getOutputStream();
            output.write(("GET http://cp.cloudflare.com/generate_204 HTTP/1.1\r\n" +
                    "Host: cp.cloudflare.com\r\nConnection: close\r\n\r\n")
                    .getBytes("US-ASCII"));
            output.flush();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), "US-ASCII"));
            String first = reader.readLine();
            return first != null && first.indexOf("204") >= 0;
        } catch (Exception ignored) {
            return false;
        } finally {
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        }
    }

    private boolean directTunReady() {
        HttpURLConnection connection = null;
        try {
            int target = AppPrefs.probeTarget(this);
            String address = target == 0 ? "http://cp.cloudflare.com/generate_204" :
                    (target == 1 ? "http://connectivitycheck.gstatic.com/generate_204" :
                            "http://example.com/");
            URL url = new URL(address);
            connection = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(7000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            int code = connection.getResponseCode();
            Log.i("XrayLite", "Direct TUN probe HTTP " + code);
            return target == 2 ? code >= 200 && code < 400 : code == 204;
        } catch (Exception error) {
            Log.w("XrayLite", "Direct TUN probe failed", error);
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private File copyAsset(String name, File target) throws Exception {
        if (target.exists() && target.length() > 0) return target;
        InputStream input = getAssets().open(name);
        File temporary = new File(target.getAbsolutePath() + ".tmp");
        FileOutputStream output = new FileOutputStream(temporary, false);
        byte[] buffer = new byte[32768];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        output.flush();
        output.close();
        input.close();
        if (!temporary.renameTo(target)) throw new Exception("asset " + name);
        return target;
    }

    private void prepareCoreAssets(File dir) {
        final int revision = 5;
        android.content.SharedPreferences state =
                getSharedPreferences("core-assets", MODE_PRIVATE);
        if (state.getInt("revision", 0) == revision) return;
        new File(dir, "xray").delete();
        new File(dir, "geoip.dat").delete();
        new File(dir, "geosite.dat").delete();
        new File(dir, "cacert.pem").delete();
        state.edit().putInt("revision", revision).commit();
    }

    private void sanitizeGeoReferences(JSONObject profile) throws Exception {
        sanitizeObject(profile, AppPrefs.bool(this, AppPrefs.BYPASS_RU, true));
    }

    private void sanitizeObject(JSONObject object, boolean bypassRu) throws Exception {
        java.util.Iterator<?> keys = object.keys();
        while (keys.hasNext()) {
            String key = String.valueOf(keys.next());
            Object value = object.opt(key);
            if (value instanceof JSONObject) sanitizeObject((JSONObject) value, bypassRu);
            else if (value instanceof JSONArray)
                object.put(key, sanitizeArray((JSONArray) value, bypassRu));
        }
    }

    private JSONArray sanitizeArray(JSONArray source, boolean bypassRu) throws Exception {
        JSONArray clean = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            Object value = source.opt(i);
            if (value instanceof JSONObject) {
                sanitizeObject((JSONObject) value, bypassRu);
                clean.put(value);
            } else if (value instanceof JSONArray) {
                clean.put(sanitizeArray((JSONArray) value, bypassRu));
            } else if ("geoip:private".equals(value)) {
                clean.put("10.0.0.0/8");
                clean.put("100.64.0.0/10");
                clean.put("127.0.0.0/8");
                clean.put("169.254.0.0/16");
                clean.put("172.16.0.0/12");
                clean.put("192.168.0.0/16");
            } else if ("geosite:category-ru".equals(value)) {
                if (bypassRu) clean.put("regexp:\\.(ru|su|xn--p1ai)$");
            } else clean.put(value);
        }
        return clean;
    }

    private void killLeftoverCores(File dir) {
        String marker = new File(dir, "xray").getAbsolutePath();
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return;
        for (int i = 0; i < entries.length; i++) {
            String name = entries[i].getName();
            if (!name.matches("[0-9]+")) continue;
            FileInputStream input = null;
            try {
                input = new FileInputStream(new File(entries[i], "cmdline"));
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[256];
                int count;
                while ((count = input.read(buffer)) > 0 && output.size() < 1024)
                    output.write(buffer, 0, count);
                String command = new String(output.toByteArray(), "ISO-8859-1");
                if (command.indexOf(marker) >= 0) {
                    int pid = Integer.parseInt(name);
                    if (pid != android.os.Process.myPid()) {
                        android.os.Process.killProcess(pid);
                        Log.i("XrayLite", "Killed leftover core pid=" + pid);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try { if (input != null) input.close(); } catch (Exception ignored) {}
            }
        }
    }

    private synchronized void stopCore(boolean clearStatus) {
        Intent stopTun = new Intent(this, hev.sockstun.TProxyService.class);
        stopTun.setAction(hev.sockstun.TProxyService.ACTION_DISCONNECT);
        try { startService(stopTun); } catch (Exception ignored) {}
        running = false;
        if (process != null) {
            try { process.destroy(); } catch (Exception ignored) {}
            process = null;
        }
        releaseWakeLock();
        if (clearStatus) status = "Отключено";
        stopForeground(true);
    }

    private void acquireWakeLock() {
        if (wakeLock != null) return;
        PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "XrayLite");
        wakeLock.acquire();
    }

    private void releaseWakeLock() {
        if (wakeLock != null) {
            try { wakeLock.release(); } catch (Exception ignored) {}
            wakeLock = null;
        }
    }

    private String shortMessage(Throwable error) {
        String value = error.getMessage();
        if (value == null || value.length() == 0) value = error.getClass().getSimpleName();
        return value.length() > 90 ? value.substring(0, 90) : value;
    }

    @Override
    public void onDestroy() {
        stopCore(true);
        super.onDestroy();
    }
}
