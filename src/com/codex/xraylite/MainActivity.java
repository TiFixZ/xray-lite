package com.codex.xraylite;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private static final int REQUEST_VPN = 40;

    private static final int BG = Color.rgb(6, 10, 24);
    private static final int CARD = Color.rgb(15, 23, 46);
    private static final int CARD_ALT = Color.rgb(20, 30, 58);
    private static final int STROKE = Color.rgb(39, 52, 88);
    private static final int TEXT = Color.rgb(241, 245, 255);
    private static final int MUTED = Color.rgb(143, 157, 190);
    private static final int CYAN = Color.rgb(49, 211, 255);
    private static final int PURPLE = Color.rgb(139, 92, 246);
    private static final int GREEN = Color.rgb(50, 225, 151);
    private static final int RED = Color.rgb(255, 94, 125);

    private final Handler handler = new Handler();
    private JSONArray profiles = new JSONArray();
    private JSONArray subscriptions = new JSONArray();
    private final ArrayList<Integer> displayIndexes = new ArrayList<Integer>();
    private long[] lastPings;
    private ServerAdapter serverAdapter;
    private LinearLayout mainPage;
    private ListView serverList;
    private TextView statusTitle;
    private TextView statusDetail;
    private TextView trafficView;
    private TextView serverCount;
    private TextView filterValue;
    private Button connectButton;
    private Button tunButton;
    private Button proxyButton;
    private Button mtuButton;
    private Button pingTypeButton;
    private Button pingWorkersButton;
    private Button probeButton;
    private Button dnsButton;
    private Button sortButton;
    private Button muxButton;
    private int selected;
    private boolean tunMode;
    private boolean settingsVisible;
    private String pendingProfile;
    private String filterSubscriptionId;
    private boolean pendingAutoConnect;
    private volatile boolean subscriptionBusy;
    private volatile String operationStatus;
    private volatile long operationUntil;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        SharedPreferences prefs = AppPrefs.get(this);
        SubscriptionStore.migrateLegacy(this);
        subscriptions = SubscriptionStore.load(this);
        tunMode = prefs.getBoolean(AppPrefs.TUN_MODE, true);
        selected = prefs.getInt(AppPrefs.SELECTED, 0);
        applyKeepScreen();
        profiles = ProfileStore.load(this);
        restoreSelected(null);
        loadSavedPings();
        buildMainPage();
        handleIncomingIntent(getIntent());
        handler.post(statusTicker);
        pendingAutoConnect = prefs.getBoolean(AppPrefs.AUTO_CONNECT, false);
        if (prefs.getBoolean(AppPrefs.AUTO_REFRESH, false) && subscriptions.length() > 0)
            updateAllSubscriptions(false, prefs.getBoolean(AppPrefs.PING_ON_START, false));
        else if (prefs.getBoolean(AppPrefs.PING_ON_START, false)) pingProfiles();
        else maybeAutoConnect();
    }

    private void buildMainPage() {
        mainPage = new LinearLayout(this);
        mainPage.setOrientation(LinearLayout.VERTICAL);
        mainPage.setPadding(dp(10), dp(7), dp(10), dp(8));
        mainPage.setBackgroundColor(BG);

        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(getApplicationInfo().icon);
        header.addView(icon, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout branding = vertical();
        branding.setPadding(dp(8), 0, 0, 0);
        TextView title = text("XRAY LITE", 19, TEXT, true);
        branding.addView(title, matchWrap());
        TextView technology = text("VLESS  •  XHTTP  •  API 16", 9, MUTED, true);
        technology.setSingleLine(true);
        branding.addView(technology, matchWrap());
        header.addView(branding, new LinearLayout.LayoutParams(0, dp(48), 1));

        Button add = smallButton("+");
        add.setTextSize(18);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSubscriptionEditor(null, null); }
        });
        header.addView(add, new LinearLayout.LayoutParams(dp(42), dp(38)));
        Button settings = smallButton("МЕНЮ");
        settings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSettings(); }
        });
        LinearLayout.LayoutParams settingsParams = new LinearLayout.LayoutParams(dp(68), dp(38));
        settingsParams.setMargins(dp(5), 0, 0, 0);
        header.addView(settings, settingsParams);
        mainPage.addView(header, matchWrap());

        LinearLayout statusCard = vertical();
        statusCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        statusCard.setBackground(round(CARD, 13, STROKE, 1));
        LinearLayout statusLine = horizontal();
        statusLine.setGravity(Gravity.CENTER_VERTICAL);
        statusTitle = text("НЕ ПОДКЛЮЧЕНО", 13, MUTED, true);
        statusLine.addView(statusTitle, new LinearLayout.LayoutParams(0, dp(23), 1));
        trafficView = text("↓ 0 B   ↑ 0 B", 11, MUTED, false);
        trafficView.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        statusLine.addView(trafficView, new LinearLayout.LayoutParams(dp(128), dp(23)));
        statusCard.addView(statusLine, matchWrap());
        statusDetail = text("Выбери локацию и подключись", 11, MUTED, false);
        statusDetail.setSingleLine(true);
        statusDetail.setEllipsize(TextUtils.TruncateAt.END);
        statusCard.addView(statusDetail, matchWrap());
        LinearLayout.LayoutParams statusParams = matchWrap();
        statusParams.setMargins(0, dp(5), 0, dp(7));
        mainPage.addView(statusCard, statusParams);

        LinearLayout filterBar = horizontal();
        filterBar.setGravity(Gravity.CENTER_VERTICAL);
        filterBar.setPadding(dp(10), 0, dp(10), 0);
        filterBar.setBackground(round(CARD, 9, STROKE, 1));
        serverCount = text("СЕРВЕРЫ", 10, MUTED, true);
        serverCount.setGravity(Gravity.CENTER_VERTICAL);
        serverCount.setSingleLine(true);
        filterBar.addView(serverCount, new LinearLayout.LayoutParams(0, dp(34), 1));
        filterValue = text("ВСЕ ПОДПИСКИ  ▼", 9, CYAN, true);
        filterValue.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        filterValue.setSingleLine(true);
        filterValue.setEllipsize(TextUtils.TruncateAt.END);
        filterBar.addView(filterValue, new LinearLayout.LayoutParams(dp(150), dp(34)));
        filterBar.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { cycleSubscriptionFilter(); }
        });
        LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        filterParams.setMargins(0, 0, 0, dp(4));
        mainPage.addView(filterBar, filterParams);

        serverList = new ListView(this);
        serverList.setCacheColorHint(Color.TRANSPARENT);
        serverList.setDividerHeight(dp(5));
        serverList.setDivider(null);
        serverList.setVerticalScrollBarEnabled(false);
        serverAdapter = new ServerAdapter();
        serverList.setAdapter(serverAdapter);
        serverList.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                JSONObject header = headerSubscriptionAt(position);
                if (header != null) { toggleSubscriptionCollapsed(header); return; }
                if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
                    toast("Отключись, чтобы сменить локацию");
                    return;
                }
                selected = profileIndexAt(position);
                AppPrefs.get(MainActivity.this).edit().putInt(AppPrefs.SELECTED, selected).commit();
                rememberSelected();
                serverAdapter.notifyDataSetChanged();
                refreshStatus();
            }
        });
        serverList.setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                JSONObject header = headerSubscriptionAt(position);
                if (header != null) showSubscriptionMenu(header);
                else showServerMenu(profileIndexAt(position));
                return true;
            }
        });
        mainPage.addView(serverList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout modeBar = horizontal();
        modeBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        modeBar.setBackground(round(CARD, 12, STROKE, 1));
        tunButton = modeButton("TUN  •  ВЕСЬ ТЕЛЕФОН", true);
        proxyButton = modeButton("PROXY  •  FIREFOX", false);
        modeBar.addView(tunButton, weighted(dp(38)));
        LinearLayout.LayoutParams proxyParams = weighted(dp(38));
        proxyParams.setMargins(dp(4), 0, 0, 0);
        modeBar.addView(proxyButton, proxyParams);
        mainPage.addView(modeBar, matchWrap());

        connectButton = new Button(this);
        connectButton.setTextColor(Color.WHITE);
        connectButton.setTextSize(14);
        connectButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        connectButton.setGravity(Gravity.CENTER);
        compactButtonMetrics(connectButton, dp(6));
        connectButton.setBackground(connectBackground(false));
        connectButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { toggleConnection(); }
        });
        LinearLayout.LayoutParams connectParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        connectParams.setMargins(0, dp(6), 0, 0);
        mainPage.addView(connectButton, connectParams);

        setContentView(mainPage);
        rebuildServers();
        updateModeButtons();
        refreshStatus();
    }

    private void showSettings() {
        settingsVisible = true;
        final SharedPreferences prefs = AppPrefs.get(this);
        LinearLayout page = vertical();
        page.setPadding(dp(12), dp(8), dp(12), dp(18));
        page.setBackgroundColor(BG);

        LinearLayout top = horizontal();
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button back = smallButton("‹ НАЗАД");
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showMain(); }
        });
        top.addView(back, new LinearLayout.LayoutParams(dp(84), dp(40)));
        TextView heading = text("НАСТРОЙКИ", 18, TEXT, true);
        heading.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        top.addView(heading, new LinearLayout.LayoutParams(0, dp(42), 1));
        page.addView(top, matchWrap());

        addSectionTitle(page, "ПОДПИСКИ  •  " + subscriptions.length());
        page.addView(buildSubscriptionSettingsCard(), matchWrap());

        addSectionTitle(page, "АВТОМАТИКА");
        LinearLayout automation = settingsCard();
        automation.addView(settingCheck("Автовыбор минимального пинга",
                "После проверки выбирает самый быстрый сервер", AppPrefs.AUTO_BEST, true));
        automation.addView(settingCheck("Обновлять ключ при запуске",
                "Полезно для меняющихся подписок", AppPrefs.AUTO_REFRESH, false));
        automation.addView(settingCheck("Проверять пинг при запуске",
                "После обновления выбирает лучший доступный сервер", AppPrefs.PING_ON_START, false));
        automation.addView(settingCheck("Подключаться при запуске",
                "Использует последний выбранный сервер", AppPrefs.AUTO_CONNECT, false));
        automation.addView(settingCheck("Не добавлять дубликаты",
                "Одинаковый VLESS-сервер хранится один раз", AppPrefs.DEDUPLICATE, true));
        automation.addView(settingCheck("Не выключать экран",
                "Только пока открыт Xray Lite", AppPrefs.KEEP_SCREEN, true));
        page.addView(automation, matchWrap());

        addSectionTitle(page, "ПРОВЕРКА СЕРВЕРОВ");
        LinearLayout diagnostics = settingsCard();
        pingTypeButton = choiceRow(diagnostics, "Тип пинга",
                "HYBRID использует ICMP и откатывается на TCP", pingTypeLabel(), CYAN,
                new View.OnClickListener() {
                    public void onClick(View view) {
                        int value = (AppPrefs.pingType(MainActivity.this) + 1) % 3;
                        prefs.edit().putInt(AppPrefs.PING_TYPE, value).commit();
                        pingTypeButton.setText(pingTypeLabel());
                    }
                });
        pingWorkersButton = choiceRow(diagnostics, "Параллельные проверки",
                "Меньше потоков — меньше нагрузка на старый телефон",
                String.valueOf(AppPrefs.pingWorkers(this)), PURPLE,
                new View.OnClickListener() {
                    public void onClick(View view) {
                        int value = AppPrefs.pingWorkers(MainActivity.this);
                        value = value == 1 ? 3 : (value == 3 ? 5 : 1);
                        prefs.edit().putInt(AppPrefs.PING_WORKERS, value).commit();
                        pingWorkersButton.setText(String.valueOf(value));
                    }
                });
        sortButton = choiceRow(diagnostics, "Сортировка серверов",
                "Закреплённые серверы всегда остаются сверху", sortLabel(), GREEN,
                new View.OnClickListener() {
                    public void onClick(View view) {
                        int value = (AppPrefs.sortMode(MainActivity.this) + 1) % 3;
                        prefs.edit().putInt(AppPrefs.SORT_MODE, value).commit();
                        sortButton.setText(sortLabel());
                        rebuildServers();
                    }
                });
        page.addView(diagnostics, matchWrap());

        addSectionTitle(page, "TUN И СЕТЬ");
        LinearLayout network = settingsCard();
        network.addView(settingCheck("Обходить локальную сеть",
                "LAN и multicast не грузят туннель", AppPrefs.BYPASS_LAN, true));
        network.addView(settingCheck("UDP через TCP",
                "Для сетей, где UDP режется; обычно выключено", AppPrefs.UDP_OVER_TCP, false));
        network.addView(settingCheck("Проверять интернет",
                "Не пишет «подключено» до ответа HTTP 204", AppPrefs.VERIFY_CONNECTION, true));
        network.addView(settingCheck("Подробный лог ядра",
                "Нужен только для диагностики", AppPrefs.CORE_LOGGING, false));
        network.addView(settingCheck("Обходить российские домены",
                "Домены .ru, .su и .рф идут напрямую", AppPrefs.BYPASS_RU, true));
        network.addView(settingCheck("Экономия памяти",
                "Уменьшает число одновременных TUN-сессий", AppPrefs.LOW_MEMORY, true));
        network.addView(settingCheck("Анализ протокола",
                "Sniffing HTTP/TLS помогает правилам доменов", AppPrefs.SNIFFING, true));
        network.addView(settingCheck("Мультиплексор MUX",
                "Меньше соединений; выключи при нестабильном XHTTP", AppPrefs.MUX, false));

        muxButton = choiceRow(network, "Параллельность MUX",
                "Используется только когда MUX включён",
                String.valueOf(AppPrefs.muxConcurrency(this)), PURPLE,
                new View.OnClickListener() {
                    public void onClick(View view) {
                        int value = AppPrefs.muxConcurrency(MainActivity.this);
                        value = value == 4 ? 8 : (value == 8 ? 16 : 4);
                        prefs.edit().putInt(AppPrefs.MUX_CONCURRENCY, value).commit();
                        muxButton.setText(String.valueOf(value));
                    }
                });

        dnsButton = choiceRow(network, "DNS через туннель",
                "JSON оставляет DNS провайдера, SYSTEM использует системный",
                dnsLabel(), CYAN, new View.OnClickListener() {
                    public void onClick(View view) {
                        int value = (AppPrefs.dnsMode(MainActivity.this) + 1) % 4;
                        prefs.edit().putInt(AppPrefs.DNS_MODE, value).commit();
                        dnsButton.setText(dnsLabel());
                    }
                });

        probeButton = choiceRow(network, "Проверка интернета",
                "Адрес контрольного HTTP-запроса", probeLabel(), GREEN,
                new View.OnClickListener() {
                    public void onClick(View view) {
                        int value = (AppPrefs.probeTarget(MainActivity.this) + 1) % 3;
                        prefs.edit().putInt(AppPrefs.PROBE_TARGET, value).commit();
                        probeButton.setText(probeLabel());
                    }
                });

        LinearLayout mtuRow = horizontal();
        mtuRow.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout mtuText = vertical();
        mtuText.addView(text("MTU туннеля", 13, TEXT, true), matchWrap());
        mtuText.addView(text("1280 — стабильнее, 1500 — быстрее", 10, MUTED, false), matchWrap());
        mtuRow.addView(mtuText, new LinearLayout.LayoutParams(0, dp(48), 1));
        mtuButton = miniButton(String.valueOf(AppPrefs.mtu(this)), PURPLE);
        mtuButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                int value = AppPrefs.mtu(MainActivity.this);
                value = value == 1500 ? 1400 : (value == 1400 ? 1280 : 1500);
                prefs.edit().putInt(AppPrefs.MTU, value).commit();
                mtuButton.setText(String.valueOf(value));
                toast("MTU применится при следующем подключении");
            }
        });
        mtuRow.addView(mtuButton, new LinearLayout.LayoutParams(dp(68), dp(39)));
        network.addView(mtuRow);
        page.addView(network, matchWrap());

        TextView footer = text("XRAY LITE 1.1  •  XRAY CORE 26.3.27  •  API 16\nЦвет: зелёный <80 мс • жёлтый <160 • красный медленно • синий не измерено", 10, MUTED, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(17), 0, dp(8));
        page.addView(footer, matchWrap());

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(page);
        setContentView(scroll);
    }

    private View settingCheck(String title, String subtitle, final String key, boolean fallback) {
        final LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(7), dp(6), dp(4), dp(6));
        row.setMinimumHeight(dp(58));
        LinearLayout labels = vertical();
        labels.addView(text(title, 13, TEXT, true), matchWrap());
        labels.addView(text(subtitle, 10, MUTED, false), matchWrap());
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final ToggleBox check = new ToggleBox(AppPrefs.bool(this, key, fallback));
        row.addView(check, new LinearLayout.LayoutParams(dp(48), dp(48)));
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                check.toggle();
                AppPrefs.get(MainActivity.this).edit().putBoolean(key, check.isChecked()).commit();
                if (AppPrefs.KEEP_SCREEN.equals(key)) applyKeepScreen();
            }
        });
        return row;
    }

    private void showMain() {
        settingsVisible = false;
        setContentView(mainPage);
        rebuildServers();
        refreshStatus();
    }

    private void addSectionTitle(LinearLayout page, String value) {
        TextView label = text(value, 10, MUTED, true);
        label.setPadding(dp(3), dp(13), 0, dp(6));
        page.addView(label, matchWrap());
    }

    private LinearLayout settingsCard() {
        LinearLayout card = vertical();
        card.setPadding(dp(5), dp(4), dp(5), dp(4));
        card.setBackground(round(CARD, 12, STROKE, 1));
        return card;
    }

    private LinearLayout buildSubscriptionSettingsCard() {
        LinearLayout card = settingsCard();
        for (int i = 0; i < subscriptions.length(); i++) {
            final JSONObject subscription = subscriptions.optJSONObject(i);
            if (subscription == null) continue;
            LinearLayout row = horizontal();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(7), dp(6), dp(5), dp(6));
            row.setMinimumHeight(dp(60));
            LinearLayout labels = vertical();
            TextView subscriptionName = text(subscription.optString("name", "Подписка"), 13, TEXT, true);
            subscriptionName.setSingleLine(true);
            subscriptionName.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(subscriptionName, matchWrap());
            labels.addView(text(subscriptionSummary(subscription), 9, MUTED, false), matchWrap());
            row.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button update = miniButton("ОБН.", CYAN);
            update.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    updateSubscriptionById(subscription.optString("id"), true, false);
                }
            });
            row.addView(update, new LinearLayout.LayoutParams(dp(54), dp(38)));
            Button menu = miniButton("•••", PURPLE);
            LinearLayout.LayoutParams menuParams = new LinearLayout.LayoutParams(dp(48), dp(38));
            menuParams.setMargins(dp(5), 0, 0, 0);
            menu.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) { showSubscriptionMenu(subscription); }
            });
            row.addView(menu, menuParams);
            card.addView(row);
        }
        Button add = miniButton("+  ДОБАВИТЬ ПОДПИСКУ", GREEN);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSubscriptionEditor(null, null); }
        });
        LinearLayout.LayoutParams addParams = matchWrap();
        addParams.height = dp(42);
        addParams.setMargins(dp(5), dp(6), dp(5), dp(5));
        card.addView(add, addParams);
        return card;
    }

    private String subscriptionSummary(JSONObject subscription) {
        String id = subscription.optString("id");
        int count = 0;
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            if (profile != null && id.equals(profile.optString(SubscriptionStore.PROFILE_SUB_ID))) count++;
        }
        long used = subscription.optLong("upload") + subscription.optLong("download");
        long total = subscription.optLong("total");
        long expire = subscription.optLong("expire");
        StringBuilder value = new StringBuilder().append(count).append(" серверов");
        if (total > 0) value.append("  •  ").append(formatGb(used)).append("/").append(formatGb(total));
        if (expire > 0) value.append("  •  до ").append(new SimpleDateFormat("dd.MM.yyyy", Locale.US)
                .format(new Date(expire * 1000L)));
        return value.toString();
    }

    private void showSubscriptionEditor(final JSONObject existing, String incomingUrl) {
        final LinearLayout form = vertical();
        form.setPadding(dp(14), dp(4), dp(14), 0);
        final EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setTextColor(TEXT);
        name.setHintTextColor(MUTED);
        name.setHint("Имя подписки");
        name.setText(existing == null ? "" : existing.optString("name"));
        form.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        final EditText url = new EditText(this);
        url.setSingleLine(true);
        url.setTextColor(TEXT);
        url.setHintTextColor(MUTED);
        url.setTextSize(11);
        url.setHint("happ://add/https://...");
        url.setText(incomingUrl != null ? incomingUrl :
                (existing == null ? "" : existing.optString("url")));
        form.addView(url, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        TextView note = text("Поддерживаются JSON-подписки Happ/Xray. HTTP разрешён, но HTTPS безопаснее.",
                10, MUTED, false);
        note.setPadding(0, dp(6), 0, dp(5));
        form.addView(note, matchWrap());

        final AlertDialog editor = new AlertDialog.Builder(this)
                .setTitle(existing == null ? "Добавить подписку" : "Изменить подписку")
                .setView(form)
                .setNegativeButton("ОТМЕНА", null)
                .setPositiveButton(existing == null ? "ДОБАВИТЬ" : "СОХРАНИТЬ", null)
                .create();
        editor.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface shown) {
                editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                        new View.OnClickListener() {
                    public void onClick(View view) {
                        String cleanUrl = SubscriptionFetcher.normalize(url.getText().toString());
                        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
                            toast("Нужна HTTP(S)-ссылка подписки");
                            return;
                        }
                        try {
                            JSONObject duplicate = SubscriptionStore.findByUrl(subscriptions, cleanUrl);
                            if (duplicate != null && duplicate != existing) {
                                toast("Эта подписка уже добавлена");
                                return;
                            }
                            JSONObject item;
                            if (existing == null) {
                                item = SubscriptionStore.create(name.getText().toString(), cleanUrl);
                                subscriptions.put(item);
                            } else {
                                item = existing;
                                item.put("name", name.getText().toString().trim().length() == 0 ?
                                        "Подписка" : name.getText().toString().trim());
                                item.put("url", cleanUrl);
                            }
                            SubscriptionStore.save(MainActivity.this, subscriptions);
                            editor.dismiss();
                            updateSubscriptionById(item.getString("id"), true, false);
                            if (settingsVisible) showSettings();
                        } catch (Exception error) { toast(shortMessage(error)); }
                    }
                });
            }
        });
        editor.show();
    }

    private void showSubscriptionMenu(final JSONObject subscription) {
        final String[] actions = new String[] {
                "Обновить", "Копировать URL", "Редактировать", "Показать только эту",
                "Вернуть скрытые серверы", "Удалить подписку"
        };
        new AlertDialog.Builder(this).setTitle(subscription.optString("name", "Подписка"))
                .setItems(actions, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        String id = subscription.optString("id");
                        if (which == 0) updateSubscriptionById(id, true, false);
                        else if (which == 1) copyText(subscription.optString("url"));
                        else if (which == 2) showSubscriptionEditor(subscription, null);
                        else if (which == 3) { filterSubscriptionId = id; showMain(); }
                        else if (which == 4) {
                            AppPrefs.get(MainActivity.this).edit().remove(AppPrefs.HIDDEN).commit();
                            updateSubscriptionById(id, true, false);
                        } else confirmDeleteSubscription(subscription);
                    }
                }).show();
    }

    private void confirmDeleteSubscription(final JSONObject subscription) {
        new AlertDialog.Builder(this).setTitle("Удалить подписку?")
                .setMessage(subscription.optString("name") + " и её серверы будут удалены.")
                .setNegativeButton("ОТМЕНА", null)
                .setPositiveButton("УДАЛИТЬ", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        removeSubscription(subscription.optString("id"));
                    }
                }).show();
    }

    private Button choiceRow(LinearLayout parent, String title, String subtitle,
            String value, int color, View.OnClickListener listener) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(7), dp(6), dp(6), dp(6));
        row.setMinimumHeight(dp(60));
        LinearLayout labels = vertical();
        labels.addView(text(title, 13, TEXT, true), matchWrap());
        labels.addView(text(subtitle, 10, MUTED, false), matchWrap());
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button button = miniButton(value, color);
        button.setOnClickListener(listener);
        row.addView(button, new LinearLayout.LayoutParams(dp(78), dp(38)));
        parent.addView(row);
        return button;
    }

    private String pingTypeLabel() {
        int value = AppPrefs.pingType(this);
        return value == 0 ? "TCP" : (value == 1 ? "ICMP" : "HYBRID");
    }

    private String probeLabel() {
        int value = AppPrefs.probeTarget(this);
        return value == 0 ? "CLOUDFLARE" : (value == 1 ? "GOOGLE" : "EXAMPLE");
    }

    private String sortLabel() {
        int value = AppPrefs.sortMode(this);
        return value == 0 ? "ИСХОДНАЯ" : (value == 1 ? "ПО ПИНГУ" : "А-Я");
    }

    private String dnsLabel() {
        int value = AppPrefs.dnsMode(this);
        if (value == 1) return "SYSTEM";
        if (value == 2) return "1.1.1.1";
        if (value == 3) return "8.8.8.8";
        return "JSON";
    }

    private String formatGb(long bytes) {
        double gb = bytes / 1073741824.0;
        return String.format(Locale.US, gb >= 100 ? "%.0f GB" : "%.1f GB", gb);
    }

    private void updateSubscription(final String raw, final boolean userInitiated) {
        String url = SubscriptionFetcher.normalize(raw == null ? "" : raw.trim());
        JSONObject subscription = SubscriptionStore.findByUrl(subscriptions, url);
        if (subscription == null) { showSubscriptionEditor(null, raw); return; }
        updateSubscriptionById(subscription.optString("id"), userInitiated, false);
    }

    private void updateSubscriptionById(final String id, final boolean userInitiated,
            final boolean pingAfter) {
        if (subscriptionBusy) { toast("Обновление уже выполняется"); return; }
        final JSONObject subscription = SubscriptionStore.find(subscriptions, id);
        if (subscription == null) { toast("Подписка не найдена"); return; }
        subscriptionBusy = true;
        setOperation("ОБНОВЛЕНИЕ • " + subscription.optString("name"), Long.MAX_VALUE);
        final String selectedId = selectedFingerprint();
        new Thread(new Runnable() {
            public void run() {
                try {
                    JSONArray working = ProfileStore.load(MainActivity.this);
                    SubscriptionFetcher.Result result = SubscriptionFetcher.fetch(
                            MainActivity.this, subscription.optString("url"));
                    JSONArray merged = mergeFetched(working, subscription, result);
                    ProfileStore.save(MainActivity.this, merged);
                    SubscriptionStore.save(MainActivity.this, subscriptions);
                    final JSONArray done = merged;
                    handler.post(new Runnable() {
                        public void run() {
                            subscriptionBusy = false;
                            profiles = done;
                            restoreSelected(selectedId);
                            loadSavedPings();
                            rebuildServers();
                            setOperation("ОБНОВЛЕНО • " + subscription.optString("name") +
                                    " • " + countProfiles(id) + " СЕРВЕРОВ", 3500);
                            if (settingsVisible) showSettings();
                            boolean shouldPing = pingAfter || (userInitiated &&
                                    AppPrefs.bool(MainActivity.this, AppPrefs.AUTO_BEST, true));
                            if (shouldPing && !XrayService.running && !XrayService.starting &&
                                    !hev.sockstun.TProxyService.running)
                                pingProfiles();
                            else if (pingAfter) maybeAutoConnect();
                        }
                    });
                } catch (final Exception error) {
                    Log.e("XrayLite", "Subscription update failed", error);
                    handler.post(new Runnable() {
                        public void run() {
                            subscriptionBusy = false;
                            setOperation("ОШИБКА • " + subscription.optString("name") + " • " +
                                    shortMessage(error), 6000);
                            if (pingAfter) maybeAutoConnect();
                        }
                    });
                }
            }
        }, "subscription-one").start();
    }

    private void updateAllSubscriptions(final boolean userInitiated, final boolean pingAfter) {
        if (subscriptionBusy) { toast("Обновление уже выполняется"); return; }
        if (subscriptions.length() == 0) { showSubscriptionEditor(null, null); return; }
        subscriptionBusy = true;
        setOperation("ОБНОВЛЕНИЕ ВСЕХ ПОДПИСОК...", Long.MAX_VALUE);
        final String selectedId = selectedFingerprint();
        new Thread(new Runnable() {
            public void run() {
                JSONArray working = ProfileStore.load(MainActivity.this);
                int updated = 0;
                int failed = 0;
                for (int i = 0; i < subscriptions.length(); i++) {
                    JSONObject subscription = subscriptions.optJSONObject(i);
                    if (subscription == null || !subscription.optBoolean("enabled", true)) continue;
                    try {
                        SubscriptionFetcher.Result result = SubscriptionFetcher.fetch(
                                MainActivity.this, subscription.optString("url"));
                        working = mergeFetched(working, subscription, result);
                        updated++;
                    } catch (Exception error) {
                        failed++;
                        Log.e("XrayLite", "Update failed: " + subscription.optString("name"), error);
                    }
                }
                try {
                    ProfileStore.save(MainActivity.this, working);
                    SubscriptionStore.save(MainActivity.this, subscriptions);
                } catch (Exception error) { failed++; }
                final JSONArray done = working;
                final int okCount = updated;
                final int failCount = failed;
                handler.post(new Runnable() {
                    public void run() {
                        subscriptionBusy = false;
                        profiles = done;
                        restoreSelected(selectedId);
                        loadSavedPings();
                        rebuildServers();
                        setOperation("ПОДПИСКИ: " + okCount + " ОБНОВЛЕНО" +
                                (failCount > 0 ? " • " + failCount + " ОШИБОК" : ""), 4500);
                        if (settingsVisible) showSettings();
                        if (pingAfter || (userInitiated &&
                                AppPrefs.bool(MainActivity.this, AppPrefs.AUTO_BEST, true))) {
                            if (!XrayService.running && !XrayService.starting &&
                                    !hev.sockstun.TProxyService.running) pingProfiles();
                            else maybeAutoConnect();
                        } else maybeAutoConnect();
                    }
                });
            }
        }, "subscriptions-all").start();
    }

    private JSONArray mergeFetched(JSONArray working, JSONObject subscription,
            SubscriptionFetcher.Result result) throws Exception {
        JSONArray fetched = new JSONArray(result.body);
        if (fetched.length() == 0) throw new Exception("пустая подписка");
        String id = subscription.getString("id");
        JSONArray merged = new JSONArray();
        for (int i = 0; i < working.length(); i++) {
            JSONObject profile = working.optJSONObject(i);
            if (profile != null && !id.equals(profile.optString(SubscriptionStore.PROFILE_SUB_ID)))
                merged.put(profile);
        }
        boolean deduplicate = AppPrefs.bool(this, AppPrefs.DEDUPLICATE, true);
        for (int i = 0; i < fetched.length(); i++) {
            JSONObject profile = fetched.optJSONObject(i);
            if (profile == null) continue;
            profile.put(SubscriptionStore.PROFILE_SUB_ID, id);
            profile.put(SubscriptionStore.PROFILE_SUB_NAME, subscription.optString("name"));
            String fingerprint = profileFingerprint(profile);
            if (setContains(AppPrefs.HIDDEN, fingerprint)) continue;
            if (deduplicate && hasFingerprint(merged, fingerprint)) continue;
            merged.put(profile);
        }
        subscription.put("upload", result.upload);
        subscription.put("download", result.download);
        subscription.put("total", result.total);
        subscription.put("expire", result.expire);
        subscription.put("announce", result.announce == null ? "" : result.announce);
        subscription.put("updateInterval", result.updateInterval);
        if ((subscription.optString("name").length() == 0 ||
                "Подписка".equals(subscription.optString("name")) ||
                "VNI Hosting".equals(subscription.optString("name"))) &&
                result.title != null && result.title.trim().length() > 0)
            subscription.put("name", result.title.trim());
        subscription.put("updated", System.currentTimeMillis());
        return merged;
    }

    private void pingProfiles() {
        if (profiles.length() == 0) { toast("Сначала добавь подписку"); return; }
        if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
            toast("Отключись: через TUN пинг будет неточным");
            return;
        }
        setOperation("ПРОВЕРКА ПИНГА...", Long.MAX_VALUE);
        final long[] times = new long[profiles.length()];
        for (int i = 0; i < times.length; i++) times[i] = -1;
        final int pingType = AppPrefs.pingType(this);
        final ExecutorService executor = Executors.newFixedThreadPool(
                AppPrefs.pingWorkers(this));
        for (int i = 0; i < profiles.length(); i++) {
            final int index = i;
            executor.execute(new Runnable() {
                public void run() { times[index] = measurePing(profiles.optJSONObject(index), pingType); }
            });
        }
        new Thread(new Runnable() {
            public void run() {
                executor.shutdown();
                try { executor.awaitTermination(25, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) {}
                handler.post(new Runnable() {
                    public void run() {
                        lastPings = times;
                        savePings();
                        if (AppPrefs.bool(MainActivity.this, AppPrefs.AUTO_BEST, true)) {
                            int best = bestPingIndex(times);
                            if (best >= 0) {
                                selected = best;
                                AppPrefs.get(MainActivity.this).edit()
                                        .putInt(AppPrefs.SELECTED, selected).commit();
                                rememberSelected();
                            }
                        }
                        rebuildServers();
                        setOperation("ПИНГ " + pingTypeLabel() + " ОБНОВЛЁН", 2500);
                        maybeAutoConnect();
                    }
                });
            }
        }, "ping-wait").start();
    }

    private void pingSubscription(final String subscriptionId) {
        if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
            toast("Отключись: через TUN пинг будет неточным");
            return;
        }
        final ArrayList<Integer> indexes = new ArrayList<Integer>();
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            if (profile != null && subscriptionId.equals(
                    profile.optString(SubscriptionStore.PROFILE_SUB_ID))) indexes.add(Integer.valueOf(i));
        }
        if (indexes.size() == 0) { toast("В подписке нет серверов"); return; }
        JSONObject subscription = SubscriptionStore.find(subscriptions, subscriptionId);
        setOperation("ПИНГ • " + (subscription == null ? "ПОДПИСКА" :
                subscription.optString("name")), Long.MAX_VALUE);
        final long[] times = lastPings != null && lastPings.length == profiles.length() ?
                lastPings.clone() : new long[profiles.length()];
        if (lastPings == null || lastPings.length != profiles.length())
            for (int i = 0; i < times.length; i++) times[i] = -1;
        final int pingType = AppPrefs.pingType(this);
        final ExecutorService executor = Executors.newFixedThreadPool(
                Math.min(AppPrefs.pingWorkers(this), indexes.size()));
        for (int i = 0; i < indexes.size(); i++) {
            final int index = indexes.get(i).intValue();
            executor.execute(new Runnable() {
                public void run() { times[index] = measurePing(profiles.optJSONObject(index), pingType); }
            });
        }
        new Thread(new Runnable() {
            public void run() {
                executor.shutdown();
                try { executor.awaitTermination(25, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) {}
                handler.post(new Runnable() {
                    public void run() {
                        lastPings = times;
                        savePings();
                        if (AppPrefs.bool(MainActivity.this, AppPrefs.AUTO_BEST, true)) {
                            int best = -1;
                            long bestValue = Long.MAX_VALUE;
                            for (int i = 0; i < indexes.size(); i++) {
                                int index = indexes.get(i).intValue();
                                if (times[index] >= 0 && times[index] < bestValue) {
                                    bestValue = times[index];
                                    best = index;
                                }
                            }
                            if (best >= 0) { selected = best; rememberSelected(); }
                        }
                        rebuildServers();
                        setOperation("ПИНГ ПОДПИСКИ ОБНОВЛЁН", 2500);
                    }
                });
            }
        }, "ping-subscription").start();
    }

    private int bestPingIndex(long[] times) {
        int best = -1;
        long value = Long.MAX_VALUE;
        for (int i = 0; i < times.length; i++) {
            if (times[i] >= 0 && times[i] < value) { value = times[i]; best = i; }
        }
        return best;
    }

    private long tcpPing(JSONObject profile) {
        Socket socket = null;
        try {
            JSONObject endpoint = findVless(profile).getJSONObject("settings")
                    .getJSONArray("vnext").getJSONObject(0);
            long start = System.currentTimeMillis();
            socket = new Socket();
            socket.connect(new InetSocketAddress(endpoint.getString("address"),
                    endpoint.getInt("port")), 4000);
            return System.currentTimeMillis() - start;
        } catch (Exception ignored) {
            return -1;
        } finally {
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        }
    }

    private long measurePing(JSONObject profile, int type) {
        if (type == 0) return tcpPing(profile);
        long icmp = icmpPing(profile);
        if (type == 1 || icmp >= 0) return icmp;
        return tcpPing(profile);
    }

    private long icmpPing(JSONObject profile) {
        Process process = null;
        BufferedReader reader = null;
        try {
            JSONObject endpoint = findVless(profile).getJSONObject("settings")
                    .getJSONArray("vnext").getJSONObject(0);
            process = new ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "3",
                    endpoint.getString("address")).redirectErrorStream(true).start();
            reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            long result = -1;
            String line;
            while ((line = reader.readLine()) != null) {
                int marker = line.indexOf("time=");
                if (marker < 0) marker = line.indexOf("time<");
                if (marker >= 0) {
                    int start = marker + 5;
                    int end = line.indexOf(' ', start);
                    if (end < 0) end = line.length();
                    result = Math.round(Double.parseDouble(line.substring(start, end)));
                }
            }
            process.waitFor();
            return result;
        } catch (Exception ignored) {
        } finally {
            try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        }
        return -1;
    }

    private JSONObject findVless(JSONObject profile) throws Exception {
        JSONArray outbounds = profile.getJSONArray("outbounds");
        for (int i = 0; i < outbounds.length(); i++) {
            JSONObject outbound = outbounds.getJSONObject(i);
            if ("vless".equals(outbound.optString("protocol"))) return outbound;
        }
        throw new Exception("VLESS не найден");
    }

    private void toggleConnection() {
        if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
            setOperation("ОТКЛЮЧЕНИЕ...", 2500);
            Intent stopTun = new Intent(this, hev.sockstun.TProxyService.class);
            stopTun.setAction(hev.sockstun.TProxyService.ACTION_DISCONNECT);
            startService(stopTun);
            Intent stop = new Intent(this, XrayService.class);
            stop.setAction(XrayService.ACTION_DISCONNECT);
            startService(stop);
            return;
        }
        if (profiles.length() == 0 || selected < 0 || selected >= profiles.length()) {
            toast("Добавь ключ и выбери сервер");
            return;
        }
        final String profile = profiles.optJSONObject(selected).toString();
        if (tunMode) {
            if (!hev.sockstun.TProxyService.isAvailable()) {
                toast("TUN-библиотека не загрузилась");
                return;
            }
            Intent permission = VpnService.prepare(this);
            if (permission != null) {
                pendingProfile = profile;
                setOperation("НУЖНО РАЗРЕШЕНИЕ VPN", 8000);
                startActivityForResult(permission, REQUEST_VPN);
                return;
            }
        }
        startSelected(profile);
    }

    private void startSelected(String profile) {
        pendingAutoConnect = false;
        rememberSelected();
        Intent start = new Intent(this, XrayService.class);
        start.setAction(XrayService.ACTION_CONNECT);
        start.putExtra(XrayService.EXTRA_PROFILE, profile);
        start.putExtra(XrayService.EXTRA_TUN, tunMode);
        startService(start);
        operationStatus = null;
        operationUntil = 0;
    }

    private void maybeAutoConnect() {
        if (!pendingAutoConnect) return;
        if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
            pendingAutoConnect = false;
            return;
        }
        if (profiles.length() == 0) return;
        handler.postDelayed(new Runnable() {
            public void run() {
                if (pendingAutoConnect && !XrayService.running && !XrayService.starting &&
                        !hev.sockstun.TProxyService.running)
                    toggleConnection();
            }
        }, 700);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_VPN) return;
        if (resultCode == RESULT_OK && pendingProfile != null) {
            String profile = pendingProfile;
            pendingProfile = null;
            startSelected(profile);
        } else {
            pendingProfile = null;
            setOperation("VPN НЕ РАЗРЕШЁН", 4000);
        }
    }

    private void setMode(boolean tun) {
        if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
            toast("Сначала отключись");
            return;
        }
        tunMode = tun;
        AppPrefs.get(this).edit().putBoolean(AppPrefs.TUN_MODE, tunMode).commit();
        updateModeButtons();
    }

    private void updateModeButtons() {
        if (tunButton == null) return;
        tunButton.setBackground(modeBackground(tunMode, CYAN));
        proxyButton.setBackground(modeBackground(!tunMode, PURPLE));
        tunButton.setTextColor(tunMode ? BG : MUTED);
        proxyButton.setTextColor(!tunMode ? Color.WHITE : MUTED);
    }

    private Button modeButton(String label, final boolean tun) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(9);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        compactButtonMetrics(button, dp(4));
        button.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { setMode(tun); }
        });
        return button;
    }

    private void rebuildServers() {
        clampSelection();
        rebuildDisplayIndexes();
        if (serverAdapter != null) serverAdapter.notifyDataSetChanged();
        if (serverCount != null) {
            JSONObject filtered = SubscriptionStore.find(subscriptions, filterSubscriptionId);
            String label = filtered == null ? "ВСЕ ПОДПИСКИ" : filtered.optString("name", "ПОДПИСКА");
            if (label.length() > 18) label = label.substring(0, 17) + "…";
            int total = 0;
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject profile = profiles.optJSONObject(i);
                if (profile != null && (filterSubscriptionId == null || filterSubscriptionId.equals(
                        profile.optString(SubscriptionStore.PROFILE_SUB_ID)))) total++;
            }
            serverCount.setText("СЕРВЕРЫ  •  " + total);
            if (filterValue != null) filterValue.setText(label.toUpperCase(Locale.US) + "  ▼");
        }
    }

    private void rebuildDisplayIndexes() {
        displayIndexes.clear();
        final int mode = AppPrefs.sortMode(this);
        Comparator<Integer> comparator = new Comparator<Integer>() {
            public int compare(Integer leftValue, Integer rightValue) {
                int left = leftValue.intValue();
                int right = rightValue.intValue();
                JSONObject a = profiles.optJSONObject(left);
                JSONObject b = profiles.optJSONObject(right);
                boolean pinA = isPinned(a);
                boolean pinB = isPinned(b);
                if (pinA != pinB) return pinA ? -1 : 1;
                if (mode == 2) return displayName(a).compareToIgnoreCase(displayName(b));
                if (mode == 1 && lastPings != null) {
                    long pa = left < lastPings.length && lastPings[left] >= 0 ? lastPings[left] : Long.MAX_VALUE;
                    long pb = right < lastPings.length && lastPings[right] >= 0 ? lastPings[right] : Long.MAX_VALUE;
                    if (pa != pb) return pa < pb ? -1 : 1;
                }
                return left - right;
            }
        };
        for (int s = 0; s < subscriptions.length(); s++) {
            JSONObject subscription = subscriptions.optJSONObject(s);
            if (subscription == null) continue;
            String id = subscription.optString("id");
            if (filterSubscriptionId != null && !filterSubscriptionId.equals(id)) continue;
            displayIndexes.add(Integer.valueOf(-1000 - s));
            if (setContains(AppPrefs.COLLAPSED, id)) continue;
            ArrayList<Integer> group = new ArrayList<Integer>();
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject profile = profiles.optJSONObject(i);
                if (profile != null && id.equals(profile.optString(SubscriptionStore.PROFILE_SUB_ID)))
                    group.add(Integer.valueOf(i));
            }
            Collections.sort(group, comparator);
            displayIndexes.addAll(group);
        }
    }

    private int profileIndexAt(int displayPosition) {
        if (displayPosition < 0 || displayPosition >= displayIndexes.size()) return -1;
        return displayIndexes.get(displayPosition).intValue();
    }

    private JSONObject headerSubscriptionAt(int displayPosition) {
        int value = profileIndexAt(displayPosition);
        if (value > -1000) return null;
        int index = -1000 - value;
        return index >= 0 && index < subscriptions.length() ? subscriptions.optJSONObject(index) : null;
    }

    private void toggleSubscriptionCollapsed(JSONObject subscription) {
        if (subscription == null) return;
        String id = subscription.optString("id");
        boolean collapsed = setContains(AppPrefs.COLLAPSED, id);
        setMembership(AppPrefs.COLLAPSED, id, !collapsed);
        rebuildServers();
    }

    private void cycleSubscriptionFilter() {
        if (subscriptions.length() == 0) return;
        if (filterSubscriptionId == null) {
            JSONObject first = subscriptions.optJSONObject(0);
            filterSubscriptionId = first == null ? null : first.optString("id");
        } else {
            int current = SubscriptionStore.indexOf(subscriptions, filterSubscriptionId);
            if (current < 0 || current + 1 >= subscriptions.length()) filterSubscriptionId = null;
            else filterSubscriptionId = subscriptions.optJSONObject(current + 1).optString("id");
        }
        rebuildServers();
    }

    private void clampSelection() {
        if (profiles.length() == 0) selected = 0;
        else selected = Math.max(0, Math.min(selected, profiles.length() - 1));
    }

    private void refreshStatus() {
        if (statusTitle == null) return;
        boolean active = XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running;
        String coreStatus = XrayService.status == null ? "" : XrayService.status;
        if (active && coreStatus.indexOf("проверено") >= 0 || active && coreStatus.indexOf("Подключено") >= 0) {
            statusTitle.setText("●  ЗАЩИЩЕНО");
            statusTitle.setTextColor(GREEN);
        } else if (active) {
            statusTitle.setText("●  ПОДКЛЮЧЕНИЕ");
            statusTitle.setTextColor(CYAN);
        } else if (coreStatus.startsWith("Ошибка")) {
            statusTitle.setText("●  ОШИБКА");
            statusTitle.setTextColor(RED);
        } else {
            statusTitle.setText("○  НЕ ПОДКЛЮЧЕНО");
            statusTitle.setTextColor(MUTED);
        }

        String detail = coreStatus;
        if (operationStatus != null && System.currentTimeMillis() < operationUntil) detail = operationStatus;
        else if (!active && profiles.length() > 0) detail = displayName(profiles.optJSONObject(selected));
        statusDetail.setText(detail);

        if (hev.sockstun.TProxyService.running) {
            long[] stats = hev.sockstun.TProxyService.stats();
            trafficView.setText("↓ " + formatBytes(stats[3]) + "   ↑ " + formatBytes(stats[1]));
        } else if (XrayService.running) {
            trafficView.setText("127.0.0.1:10809");
        } else {
            trafficView.setText(tunMode ? "TUN ГОТОВ" : "PROXY ГОТОВ");
        }
        connectButton.setText(active ? "ОТКЛЮЧИТЬ" : "ПОДКЛЮЧИТЬ  →");
        connectButton.setBackground(connectBackground(active));
        tunButton.setEnabled(!active);
        proxyButton.setEnabled(!active);
    }

    private String formatBytes(long value) {
        if (value < 1024) return value + " B";
        if (value < 1024L * 1024L) return (value / 1024) + " KB";
        return (value / (1024L * 1024L)) + " MB";
    }

    private void setOperation(String value, long duration) {
        operationStatus = value;
        operationUntil = duration == Long.MAX_VALUE ? Long.MAX_VALUE : System.currentTimeMillis() + duration;
        refreshStatus();
    }

    private final Runnable statusTicker = new Runnable() {
        public void run() {
            if (!settingsVisible) refreshStatus();
            handler.postDelayed(this, 850);
        }
    };

    private void showServerMenu(final int position) {
        final JSONObject profile = profiles.optJSONObject(position);
        if (profile == null) return;
        final boolean pinned = isPinned(profile);
        String[] actions = new String[] {
                "Обновить подписку", "Тест пинга", pinned ? "Открепить" : "Закрепить",
                "Копировать URL", "Информация", "Редактировать подписку", "Скрыть сервер"
        };
        new AlertDialog.Builder(this).setTitle(displayName(profile))
                .setItems(actions, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        String subId = profile.optString(SubscriptionStore.PROFILE_SUB_ID);
                        JSONObject subscription = SubscriptionStore.find(subscriptions, subId);
                        if (which == 0) updateSubscriptionById(subId, true, false);
                        else if (which == 1) testSinglePing(position);
                        else if (which == 2) togglePinned(profile);
                        else if (which == 3 && subscription != null)
                            copyText(subscription.optString("url"));
                        else if (which == 4) showProfileInfo(position);
                        else if (which == 5 && subscription != null)
                            showSubscriptionEditor(subscription, null);
                        else if (which == 6) hideServer(position);
                    }
                }).show();
    }

    private void testSinglePing(final int position) {
        if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
            toast("Отключись: пинг через TUN будет неточным");
            return;
        }
        setOperation("ПИНГ • " + displayName(profiles.optJSONObject(position)), Long.MAX_VALUE);
        new Thread(new Runnable() {
            public void run() {
                final long value = measurePing(profiles.optJSONObject(position), AppPrefs.pingType(MainActivity.this));
                handler.post(new Runnable() {
                    public void run() {
                        if (lastPings == null || lastPings.length != profiles.length()) {
                            lastPings = new long[profiles.length()];
                            for (int i = 0; i < lastPings.length; i++) lastPings[i] = -1;
                        }
                        lastPings[position] = value;
                        savePings();
                        rebuildServers();
                        setOperation(value >= 0 ? "ПИНГ • " + value + " MS" : "ПИНГ • TIMEOUT", 3000);
                    }
                });
            }
        }, "ping-one").start();
    }

    private void togglePinned(JSONObject profile) {
        String fingerprint = profileFingerprint(profile);
        setMembership(AppPrefs.PINNED, fingerprint, !setContains(AppPrefs.PINNED, fingerprint));
        rebuildServers();
        toast(isPinned(profile) ? "Сервер закреплён" : "Сервер откреплён");
    }

    private void hideServer(final int position) {
        if (XrayService.running || XrayService.starting || hev.sockstun.TProxyService.running) {
            toast("Сначала отключись");
            return;
        }
        final JSONObject profile = profiles.optJSONObject(position);
        new AlertDialog.Builder(this).setTitle("Скрыть сервер?")
                .setMessage("Он не вернётся после обновления, пока не выберешь «Вернуть скрытые».")
                .setNegativeButton("ОТМЕНА", null)
                .setPositiveButton("СКРЫТЬ", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        setMembership(AppPrefs.HIDDEN, profileFingerprint(profile), true);
                        JSONArray clean = new JSONArray();
                        for (int i = 0; i < profiles.length(); i++)
                            if (i != position) clean.put(profiles.opt(i));
                        profiles = clean;
                        try { ProfileStore.save(MainActivity.this, profiles); } catch (Exception ignored) {}
                        clampSelection();
                        lastPings = null;
                        rebuildServers();
                    }
                }).show();
    }

    private void showProfileInfo(int position) {
        JSONObject profile = profiles.optJSONObject(position);
        if (profile == null) return;
        String transport = transport(profile);
        String endpoint = "";
        try {
            JSONObject next = findVless(profile).getJSONObject("settings")
                    .getJSONArray("vnext").getJSONObject(0);
            endpoint = next.getString("address") + ":" + next.getInt("port");
        } catch (Exception ignored) {}
        new AlertDialog.Builder(this)
                .setTitle(displayName(profile))
                .setMessage("Подписка: " + profile.optString(SubscriptionStore.PROFILE_SUB_NAME, "—") +
                        "\nТранспорт: " + transport + "\nСервер: " + endpoint +
                        "\nЗакреплён: " + (isPinned(profile) ? "да" : "нет"))
                .setPositiveButton("OK", null).show();
    }

    private void removeSubscription(String id) {
        subscriptions = SubscriptionStore.without(subscriptions, id);
        JSONArray clean = new JSONArray();
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            if (profile != null && !id.equals(profile.optString(SubscriptionStore.PROFILE_SUB_ID)))
                clean.put(profile);
        }
        profiles = clean;
        if (id.equals(filterSubscriptionId)) filterSubscriptionId = null;
        try {
            SubscriptionStore.save(this, subscriptions);
            ProfileStore.save(this, profiles);
        } catch (Exception error) { toast(shortMessage(error)); }
        clampSelection();
        lastPings = null;
        rebuildServers();
        if (settingsVisible) showSettings();
    }

    private int countProfiles(String subscriptionId) {
        int count = 0;
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            if (profile != null && subscriptionId.equals(
                    profile.optString(SubscriptionStore.PROFILE_SUB_ID))) count++;
        }
        return count;
    }

    private String profileFingerprint(JSONObject profile) {
        if (profile == null) return "missing";
        try {
            JSONObject outbound = findVless(profile);
            JSONObject endpoint = outbound.getJSONObject("settings")
                    .getJSONArray("vnext").getJSONObject(0);
            String user = "";
            JSONArray users = endpoint.optJSONArray("users");
            if (users != null && users.length() > 0) {
                JSONObject firstUser = users.optJSONObject(0);
                if (firstUser != null) user = firstUser.optString("id");
            }
            JSONObject stream = outbound.optJSONObject("streamSettings");
            String network = stream == null ? "tcp" : stream.optString("network", "tcp");
            String security = stream == null ? "none" : stream.optString("security", "none");
            String path = "";
            if (stream != null) {
                JSONObject xhttp = stream.optJSONObject("xhttpSettings");
                if (xhttp != null) path = xhttp.optString("path");
            }
            String raw = endpoint.optString("address") + ":" + endpoint.optInt("port") +
                    ":" + user + ":" + network + ":" + security + ":" + path;
            return Integer.toHexString(raw.hashCode()) + "-" + raw;
        } catch (Exception ignored) {
            return Integer.toHexString(profile.toString().hashCode());
        }
    }

    private boolean hasFingerprint(JSONArray source, String fingerprint) {
        for (int i = 0; i < source.length(); i++)
            if (fingerprint.equals(profileFingerprint(source.optJSONObject(i)))) return true;
        return false;
    }

    private boolean isPinned(JSONObject profile) {
        return setContains(AppPrefs.PINNED, profileFingerprint(profile));
    }

    private boolean setContains(String key, String value) {
        try {
            JSONArray values = new JSONArray(AppPrefs.get(this).getString(key, "[]"));
            for (int i = 0; i < values.length(); i++)
                if (value.equals(values.optString(i))) return true;
        } catch (Exception ignored) {}
        return false;
    }

    private void setMembership(String key, String value, boolean present) {
        JSONArray result = new JSONArray();
        try {
            JSONArray values = new JSONArray(AppPrefs.get(this).getString(key, "[]"));
            for (int i = 0; i < values.length(); i++) {
                String item = values.optString(i);
                if (!value.equals(item)) result.put(item);
            }
        } catch (Exception ignored) {}
        if (present) result.put(value);
        AppPrefs.get(this).edit().putString(key, result.toString()).commit();
    }

    private void loadSavedPings() {
        lastPings = new long[profiles.length()];
        for (int i = 0; i < lastPings.length; i++) lastPings[i] = -1;
        long savedAt = AppPrefs.get(this).getLong(AppPrefs.PING_CACHE_AT, 0);
        if (savedAt <= 0 || System.currentTimeMillis() - savedAt > 6L * 60L * 60L * 1000L) return;
        try {
            JSONObject cache = new JSONObject(AppPrefs.get(this).getString(AppPrefs.PING_CACHE, "{}"));
            for (int i = 0; i < profiles.length(); i++) {
                String fingerprint = profileFingerprint(profiles.optJSONObject(i));
                if (cache.has(fingerprint)) lastPings[i] = cache.optLong(fingerprint, -1);
            }
        } catch (Exception ignored) {}
    }

    private void savePings() {
        if (lastPings == null) return;
        JSONObject cache = new JSONObject();
        try {
            for (int i = 0; i < profiles.length() && i < lastPings.length; i++)
                if (lastPings[i] >= 0) cache.put(profileFingerprint(profiles.optJSONObject(i)), lastPings[i]);
        } catch (Exception ignored) {}
        AppPrefs.get(this).edit().putString(AppPrefs.PING_CACHE, cache.toString())
                .putLong(AppPrefs.PING_CACHE_AT, System.currentTimeMillis()).commit();
    }

    private String selectedFingerprint() {
        return profiles.length() > 0 && selected >= 0 && selected < profiles.length() ?
                profileFingerprint(profiles.optJSONObject(selected)) : null;
    }

    private void rememberSelected() {
        String fingerprint = selectedFingerprint();
        if (fingerprint != null) AppPrefs.get(this).edit()
                .putString(AppPrefs.LAST_PROFILE, fingerprint)
                .putInt(AppPrefs.SELECTED, selected).commit();
    }

    private void restoreSelected(String preferred) {
        String fingerprint = preferred;
        if (fingerprint == null) fingerprint = AppPrefs.get(this).getString(AppPrefs.LAST_PROFILE, null);
        if (fingerprint != null) {
            for (int i = 0; i < profiles.length(); i++) {
                if (fingerprint.equals(profileFingerprint(profiles.optJSONObject(i)))) {
                    selected = i;
                    rememberSelected();
                    return;
                }
            }
        }
        clampSelection();
        rememberSelected();
    }

    private void copyText(String value) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Xray Lite", value));
        toast("Скопировано");
    }

    private String displayName(JSONObject profile) {
        if (profile == null) return "Сервер";
        String value = profile.optString("remarks", "Сервер");
        value = value.replaceAll("[^\\p{L}\\p{N} ._()/-]", "").trim();
        return value.length() == 0 ? "Сервер" : value;
    }

    private String countryCode(JSONObject profile) {
        String value = displayName(profile).toLowerCase();
        if (value.indexOf("nether") >= 0) return "NL";
        if (value.indexOf("german") >= 0) return "DE";
        if (value.indexOf("swed") >= 0) return "SE";
        if (value.indexOf("kazakh") >= 0) return "KZ";
        if (value.indexOf("russia") >= 0) return "RU";
        if (value.indexOf("france") >= 0) return "FR";
        if (value.indexOf("finland") >= 0) return "FI";
        if (value.indexOf("poland") >= 0) return "PL";
        if (value.indexOf("usa") >= 0 || value.indexOf("united states") >= 0) return "US";
        return "XR";
    }

    private String transport(JSONObject profile) {
        try {
            JSONObject stream = findVless(profile).optJSONObject("streamSettings");
            if (stream == null) return "VLESS";
            String network = stream.optString("network", "tcp").toUpperCase();
            String security = stream.optString("security", "none").toUpperCase();
            return "VLESS  •  " + network + "  •  " + security;
        } catch (Exception ignored) { return "VLESS"; }
    }

    private int badgeColor(int position) {
        if (lastPings == null || position >= lastPings.length) return Color.rgb(31, 122, 224);
        long ping = lastPings[position];
        if (ping < 0) return Color.rgb(78, 87, 111);
        if (ping < 80) return Color.rgb(25, 160, 130);
        if (ping < 160) return Color.rgb(210, 145, 38);
        return Color.rgb(215, 86, 100);
    }

    private View subscriptionHeaderView(final JSONObject subscription) {
        LinearLayout card = vertical();
        card.setPadding(dp(9), dp(6), dp(9), dp(6));
        card.setBackground(round(Color.rgb(24, 31, 54), 10, PURPLE, 1));
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { toggleSubscriptionCollapsed(subscription); }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View view) { showSubscriptionMenu(subscription); return true; }
        });
        LinearLayout top = horizontal();
        top.setGravity(Gravity.CENTER_VERTICAL);
        boolean collapsed = setContains(AppPrefs.COLLAPSED, subscription.optString("id"));
        TextView name = text((collapsed ? "▶  " : "▼  ") +
                subscription.optString("name", "Подписка"), 12, TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name, new LinearLayout.LayoutParams(0, dp(31), 1));
        Button refresh = miniButton("↻", CYAN);
        refresh.setTextSize(14);
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                updateSubscriptionById(subscription.optString("id"), true, false);
            }
        });
        top.addView(refresh, new LinearLayout.LayoutParams(dp(34), dp(29)));
        Button ping = miniButton("PING", GREEN);
        LinearLayout.LayoutParams pingParams = new LinearLayout.LayoutParams(dp(44), dp(29));
        pingParams.setMargins(dp(4), 0, 0, 0);
        ping.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { pingSubscription(subscription.optString("id")); }
        });
        top.addView(ping, pingParams);
        Button menu = miniButton("...", MUTED);
        menu.setTextSize(12);
        LinearLayout.LayoutParams menuParams = new LinearLayout.LayoutParams(dp(36), dp(29));
        menuParams.setMargins(dp(4), 0, 0, 0);
        menu.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSubscriptionMenu(subscription); }
        });
        top.addView(menu, menuParams);
        card.addView(top, matchWrap());

        long updated = subscription.optLong("updated");
        int interval = subscription.optInt("updateInterval");
        String updatedText = updated > 0 ? new SimpleDateFormat("dd.MM.yy HH:mm", Locale.US)
                .format(new Date(updated)) : "ещё не обновлялась";
        LinearLayout updateRow = horizontal();
        TextView updateValue = text(updatedText, 9, MUTED, false);
        updateRow.addView(updateValue, new LinearLayout.LayoutParams(0, dp(17), 1));
        TextView intervalValue = text(interval > 0 ? "АВТО  " + interval + " Ч" : "РУЧНОЕ", 8, MUTED, true);
        intervalValue.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        updateRow.addView(intervalValue, new LinearLayout.LayoutParams(dp(68), dp(17)));
        card.addView(updateRow, matchWrap());

        long used = subscription.optLong("upload") + subscription.optLong("download");
        long total = subscription.optLong("total");
        QuotaBar bar = new QuotaBar(total > 0 ? Math.min(1f, used / (float) total) : 0f);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(7));
        barParams.setMargins(0, dp(2), 0, dp(3));
        card.addView(bar, barParams);
        String quota = total > 0 ? formatGb(used) + " / " + formatGb(total) : "ЛИМИТ НЕ ПЕРЕДАН";
        long expire = subscription.optLong("expire");
        LinearLayout quotaRow = horizontal();
        quotaRow.addView(text(quota, 9, CYAN, true), new LinearLayout.LayoutParams(0, dp(17), 1));
        String expiry = expire > 0 ? "ДО  " + new SimpleDateFormat("dd.MM.yyyy", Locale.US)
                .format(new Date(expire * 1000L)) : "БЕЗ СРОКА";
        TextView expiryValue = text(expiry, 8, CYAN, true);
        expiryValue.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        quotaRow.addView(expiryValue, new LinearLayout.LayoutParams(dp(102), dp(17)));
        card.addView(quotaRow, matchWrap());
        String announce = subscription.optString("announce");
        if (announce.length() > 0) {
            TextView announcement = text(announce, 8, MUTED, false);
            announcement.setSingleLine(true);
            announcement.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(announcement, matchWrap());
        }
        LinearLayout wrapper = vertical();
        wrapper.setPadding(0, dp(2), 0, dp(3));
        wrapper.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, announce.length() > 0 ? dp(101) : dp(86)));
        return wrapper;
    }

    private final class ServerAdapter extends BaseAdapter {
        public int getCount() { return displayIndexes.size(); }
        public Object getItem(int position) {
            JSONObject header = headerSubscriptionAt(position);
            return header != null ? header : profiles.optJSONObject(profileIndexAt(position));
        }
        public long getItemId(int position) { return profileIndexAt(position); }

        public View getView(int displayPosition, View convertView, ViewGroup parent) {
            int position = profileIndexAt(displayPosition);
            if (position <= -1000) return subscriptionHeaderView(headerSubscriptionAt(displayPosition));
            JSONObject profile = profiles.optJSONObject(position);
            boolean chosen = position == selected;
            LinearLayout row = horizontal();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setBackground(round(chosen ? CARD_ALT : CARD, 11,
                    chosen ? CYAN : STROKE, chosen ? 2 : 1));

            String code = countryCode(profile);
            TextView badge = text(code, 12, Color.WHITE, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(round(badgeColor(position), 9, 0, 0));
            row.addView(badge, new LinearLayout.LayoutParams(dp(42), dp(40)));

            LinearLayout labels = vertical();
            labels.setPadding(dp(9), 0, dp(4), 0);
            TextView name = text((isPinned(profile) ? "★ " : "") + displayName(profile), 13, TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(name, matchWrap());
            String owner = profile.optString(SubscriptionStore.PROFILE_SUB_NAME);
            String meta = transport(profile) + (subscriptions.length() > 1 && owner.length() > 0 ?
                    "  •  " + owner : "");
            if (lastPings != null && position < lastPings.length)
                meta += lastPings[position] >= 0 ? "  •  " + pingTypeLabel() + " " +
                        lastPings[position] + " ms" : "  •  " + pingTypeLabel() + " timeout";
            TextView metaView = text(meta, 9, MUTED, false);
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(metaView, matchWrap());
            row.addView(labels, new LinearLayout.LayoutParams(0, dp(44), 1));

            final int menuPosition = position;
            TextView mark = text("⋮", 22, chosen ? CYAN : MUTED, true);
            mark.setGravity(Gravity.CENTER);
            mark.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) { showServerMenu(menuPosition); }
            });
            row.addView(mark, new LinearLayout.LayoutParams(dp(30), dp(40)));

            LinearLayout wrapper = vertical();
            wrapper.setPadding(0, dp(2), 0, dp(2));
            wrapper.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));
            return wrapper;
        }
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        Uri data = intent.getData();
        if (data == null) return;
        String raw = data.toString();
        if (raw.startsWith("happ://add/") || raw.startsWith("http://") || raw.startsWith("https://")) {
            showSubscriptionEditor(null, raw);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void applyKeepScreen() {
        if (AppPrefs.bool(this, AppPrefs.KEEP_SCREEN, true))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    public void onBackPressed() {
        if (settingsVisible) showMain(); else super.onBackPressed();
    }

    private String shortMessage(Throwable error) {
        String value = error.getMessage();
        if (value == null || value.length() == 0) value = error.getClass().getSimpleName();
        return value.length() > 70 ? value.substring(0, 70) : value;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private Button smallButton(String value) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextSize(10);
        button.setTextColor(TEXT);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        compactButtonMetrics(button, dp(4));
        button.setBackground(buttonBackground(CARD_ALT, Color.rgb(29, 42, 76), STROKE));
        return button;
    }

    private Button miniButton(String value, int accent) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextSize(9);
        button.setTextColor(accent);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        compactButtonMetrics(button, dp(3));
        button.setBackground(buttonBackground(CARD, CARD_ALT, accent));
        return button;
    }

    private void compactButtonMetrics(Button button, int horizontalPadding) {
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(horizontalPadding, 0, horizontalPadding, 0);
        button.setIncludeFontPadding(false);
    }

    private StateListDrawable buttonBackground(int normal, int pressed, int stroke) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, round(pressed, 9, stroke, 1));
        states.addState(new int[] {}, round(normal, 9, stroke, 1));
        return states;
    }

    private GradientDrawable connectBackground(boolean active) {
        int[] colors = active ? new int[] { Color.rgb(135, 47, 82), Color.rgb(100, 40, 90) } :
                new int[] { Color.rgb(0, 160, 220), Color.rgb(107, 74, 235) };
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        drawable.setCornerRadius(dp(12));
        return drawable;
    }

    private GradientDrawable modeBackground(boolean chosen, int accent) {
        return round(chosen ? accent : Color.TRANSPARENT, 9, chosen ? accent : STROKE, chosen ? 0 : 1);
    }

    private GradientDrawable round(int color, int radiusDp, int stroke, int strokeWidthDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) drawable.setStroke(dp(strokeWidthDp), stroke);
        return drawable;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout.LayoutParams weighted(int height) {
        return new LinearLayout.LayoutParams(0, dp(height), 1);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Compact API-16 toggle: rounded outer box with a rounded inner square. */
    private final class ToggleBox extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean checked;

        ToggleBox(boolean checked) {
            super(MainActivity.this);
            this.checked = checked;
        }

        boolean isChecked() { return checked; }

        void toggle() {
            checked = !checked;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = dp(25);
            float left = (getWidth() - size) / 2f;
            float top = (getHeight() - size) / 2f;
            RectF outer = new RectF(left, top, left + size, top + size);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(checked ? Color.rgb(20, 66, 86) : CARD_ALT);
            canvas.drawRoundRect(outer, dp(7), dp(7), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setColor(checked ? CYAN : STROKE);
            canvas.drawRoundRect(outer, dp(7), dp(7), paint);
            if (checked) {
                float inset = dp(6);
                RectF inner = new RectF(outer.left + inset, outer.top + inset,
                        outer.right - inset, outer.bottom - inset);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(CYAN);
                canvas.drawRoundRect(inner, dp(3), dp(3), paint);
            }
        }
    }

    private final class QuotaBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float fraction;

        QuotaBar(float fraction) {
            super(MainActivity.this);
            this.fraction = Math.max(0f, Math.min(1f, fraction));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            RectF track = new RectF(0, 0, getWidth(), getHeight());
            paint.setColor(STROKE);
            canvas.drawRoundRect(track, getHeight() / 2f, getHeight() / 2f, paint);
            if (fraction > 0f) {
                RectF fill = new RectF(0, 0, getWidth() * fraction, getHeight());
                paint.setColor(PURPLE);
                canvas.drawRoundRect(fill, getHeight() / 2f, getHeight() / 2f, paint);
            }
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(statusTicker);
        super.onDestroy();
    }
}
