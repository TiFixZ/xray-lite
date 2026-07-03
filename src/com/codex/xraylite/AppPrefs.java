package com.codex.xraylite;

import android.content.Context;
import android.content.SharedPreferences;

final class AppPrefs {
    static final String NAME = "xray-lite";
    static final String SUBSCRIPTION = "subscription";
    static final String TUN_MODE = "tun-mode";
    static final String SELECTED = "selected-server";
    static final String AUTO_REFRESH = "auto-refresh";
    static final String AUTO_BEST = "auto-best";
    static final String KEEP_SCREEN = "keep-screen";
    static final String BYPASS_LAN = "bypass-lan";
    static final String UDP_OVER_TCP = "udp-over-tcp";
    static final String VERIFY_CONNECTION = "verify-connection";
    static final String CORE_LOGGING = "core-logging";
    static final String MTU = "tun-mtu";
    static final String PING_TYPE = "ping-type";
    static final String PING_WORKERS = "ping-workers";
    static final String BYPASS_RU = "bypass-ru";
    static final String LOW_MEMORY = "low-memory";
    static final String PROBE_TARGET = "probe-target";
    static final String QUOTA_UPLOAD = "quota-upload";
    static final String QUOTA_DOWNLOAD = "quota-download";
    static final String QUOTA_TOTAL = "quota-total";
    static final String QUOTA_EXPIRE = "quota-expire";
    static final String AUTO_CONNECT = "auto-connect";
    static final String PING_ON_START = "ping-on-start";
    static final String DEDUPLICATE = "deduplicate";
    static final String SORT_MODE = "sort-mode";
    static final String PINNED = "pinned-servers";
    static final String HIDDEN = "hidden-servers";
    static final String COLLAPSED = "collapsed-subscriptions";
    static final String DNS_MODE = "dns-mode";
    static final String SNIFFING = "sniffing";
    static final String MUX = "mux";
    static final String MUX_CONCURRENCY = "mux-concurrency";
    static final String LAST_PROFILE = "last-profile-fingerprint";
    static final String PING_CACHE = "ping-cache";
    static final String PING_CACHE_AT = "ping-cache-at";

    private AppPrefs() {}

    static SharedPreferences get(Context context) {
        return context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    static boolean bool(Context context, String key, boolean fallback) {
        return get(context).getBoolean(key, fallback);
    }

    static int mtu(Context context) {
        int value = get(context).getInt(MTU, 1500);
        return value == 1280 || value == 1400 || value == 1500 ? value : 1500;
    }

    static int pingType(Context context) {
        int value = get(context).getInt(PING_TYPE, 2);
        return value >= 0 && value <= 2 ? value : 2;
    }

    static int pingWorkers(Context context) {
        int value = get(context).getInt(PING_WORKERS, 3);
        return value == 1 || value == 3 || value == 5 ? value : 3;
    }

    static int probeTarget(Context context) {
        int value = get(context).getInt(PROBE_TARGET, 0);
        return value >= 0 && value <= 2 ? value : 0;
    }

    static int sortMode(Context context) {
        int value = get(context).getInt(SORT_MODE, 0);
        return value >= 0 && value <= 2 ? value : 0;
    }

    static int dnsMode(Context context) {
        int value = get(context).getInt(DNS_MODE, 0);
        return value >= 0 && value <= 3 ? value : 0;
    }

    static int muxConcurrency(Context context) {
        int value = get(context).getInt(MUX_CONCURRENCY, 4);
        return value == 4 || value == 8 || value == 16 ? value : 4;
    }
}
