package com.mfxnan.musemulti;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.autofill.AutofillManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.mfxnan.musemulti.download.DownloadSaver;
import com.mfxnan.musemulti.identity.AvatarCache;
import com.mfxnan.musemulti.identity.DetectedIdentity;
import com.mfxnan.musemulti.identity.IdentityDetector;
import com.mfxnan.musemulti.identity.LoginPageDetector;
import com.mfxnan.musemulti.model.Account;
import com.mfxnan.musemulti.model.ProxyProfile;
import com.mfxnan.musemulti.proxy.Json;
import com.mfxnan.musemulti.proxy.BulkDelete;
import com.mfxnan.musemulti.proxy.LocalProxyServer;
import com.mfxnan.musemulti.proxy.ProxyDedupe;
import com.mfxnan.musemulti.proxy.ProxyEngine;
import com.mfxnan.musemulti.proxy.ProxyAssignment;
import com.mfxnan.musemulti.proxy.ProxyLinkParser;
import com.mfxnan.musemulti.proxy.ProxyStatus;
import com.mfxnan.musemulti.proxy.ProxyTestResult;
import com.mfxnan.musemulti.proxy.SubscriptionDecoder;
import com.mfxnan.musemulti.security.BackupCrypto;
import com.mfxnan.musemulti.store.AppData;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * MuseHub — multi-akun Muse berbasis WebView multi-profile dengan
 * proxy VMess/VLESS/HTTP/SOCKS5 per akun. Implementasi clean-room: satu
 * activity, UI programmatic, tanpa lisensi/pembayaran.
 */
public class MainActivity extends Activity {

    private static final String HOME_URL = "https://muse.ai";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/126.0.0.0 Safari/537.36";
    private static final int REQ_FILE_CHOOSER = 41;
    private static final int REQ_BACKUP_CREATE = 42;
    private static final int REQ_RESTORE_OPEN = 43;
    private static final int REQ_PROXY_IMPORT = 44;
    private static final long HEALTH_INTERVAL_MS = 45_000;

    private AppData data;
    private ProxyEngine engine;
    private LocalProxyServer localProxy;
    private ExecutorService executor;
    private Handler handler;

    private WebView webView;
    private FrameLayout webViewContainer;
    private TextView profileErrorView;
    private Profile currentProfile;
    private LinearLayout accountList;
    private LinearLayout sidebar;
    private View sidebarScrim;
    private boolean sidebarOpen;
    private TextView activeAccountLabel;
    private ImageView activeAvatarView;
    private ImageButton desktopDockButton;
    /** Generasi sesi WebView aktif; hasil deteksi identitas dari
     *  generasi lama (akun sudah berganti) selalu dibuang. */
    private int identityGeneration;
    private boolean identityComplete;
    private final java.util.List<Runnable> identityTasks = new ArrayList<>();
    private TextView statusText;
    private Button autofillButton;
    private EditText searchField;
    private ProgressBar progressBar;

    private Account currentAccount;
    private String loadedAccountId = "";
    private boolean multiProfileSupported;
    private boolean proxyOverrideSupported;
    private boolean unlocked;
    private float lastTouchX;
    private float lastTouchY;
    private ValueCallback<Uri[]> fileChooserCallback;
    private String pendingBackupPassword;
    private String pendingImportProtocol = ProxyLinkParser.DEFAULT_FOUR_COLUMN_PROTOCOL;
    /** Profil yang sedang dites (indikator kuning "mengetes…"). */
    private final Set<String> testingProfileIds =
            Collections.synchronizedSet(new HashSet<>());
    /** Kontainer baris daftar proxy bila dialog manajer sedang terbuka. */
    private LinearLayout proxyListLayout;
    /** Mode pilih di daftar proxy (checkbox + hapus massal). */
    private boolean proxySelectMode;
    private final Set<String> selectedProfileIds = new HashSet<>();
    private Button selectModeButton;
    private Button selectAllButton;
    private Button deleteSelectedButton;

    // palet tema
    private int colorBg;
    private int colorSurface;
    private int colorText;
    private int colorMuted;
    private int colorAccent;
    private int colorChip;
    private int colorSky;
    private int colorSkySoft;

    private final Runnable healthCheck = new Runnable() {
        @Override
        public void run() {
            runHealthCheck();
            handler.postDelayed(this, HEALTH_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        data = new AppData(this);
        engine = new ProxyEngine(this);
        localProxy = new LocalProxyServer();
        executor = Executors.newCachedThreadPool();
        handler = new Handler(Looper.getMainLooper());
        unlocked = savedInstanceState != null && savedInstanceState.getBoolean("unlocked", false);

        multiProfileSupported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        proxyOverrideSupported = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE);

        applyPalette();
        buildUi();
        startLocalProxy();

        if (data.accounts.isEmpty()) {
            Account first = new Account();
            first.name = "Akun 1";
            data.accounts.add(first);
            data.saveAccounts();
        }

        // Aturan satu-proxy-satu-akun: proxy default bersama versi lama
        // dimigrasikan ke satu akun; akun lain menjadi Langsung.
        if (!AppData.DIRECT.equals(data.defaultProxyId)) {
            String migrated = ProxyAssignment.migrateSharedDefault(
                    data.accounts, data.defaultProxyId, AppData.DIRECT);
            data.defaultProxyId = migrated;
            data.saveAccounts();
            data.saveSettings();
        }

        Account initial = null;
        String shortcutAccountId = getIntent() == null ? null
                : getIntent().getStringExtra("accountId");
        if (shortcutAccountId != null) initial = data.accountById(shortcutAccountId);
        if (initial == null) initial = data.accountById(data.lastAccountId);
        if (initial == null) initial = data.accounts.get(0);

        if (!data.pinHash.isEmpty() && !unlocked) {
            Account toOpen = initial;
            showPinGate(() -> {
                unlocked = true;
                openAccount(toOpen, true);
            });
        } else {
            unlocked = true;
            openAccount(initial, true);
        }

        if (!multiProfileSupported) {
            new AlertDialog.Builder(this)
                    .setTitle("WebView belum mendukung multi-akun")
                    .setMessage("Android System WebView di HP ini belum mendukung fitur "
                            + "multi-profile. Demi menjaga isolasi, halaman akun tidak "
                            + "dimuat sama sekali (bukan dibuka dengan sesi bersama). "
                            + "Perbarui Android System WebView lewat Play Store agar tiap "
                            + "akun benar-benar terpisah.")
                    .setPositiveButton("Mengerti", null)
                    .show();
        }
        handler.postDelayed(healthCheck, HEALTH_INTERVAL_MS);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("unlocked", unlocked);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String accountId = intent == null ? null : intent.getStringExtra("accountId");
        if (accountId != null) {
            Account account = data.accountById(accountId);
            if (account != null && unlocked) openAccount(account, false);
        }
    }

    @Override
    protected void onDestroy() {
        destroyCurrentWebView();
        handler.removeCallbacks(healthCheck);
        engine.stopAll();
        localProxy.stop();
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (sidebarOpen) {
            setSidebarOpen(false);
            return;
        }
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    // ---------------- tema & UI dasar ----------------

    private void applyPalette() {
        if (data.darkTheme) {
            colorBg = Color.parseColor("#121212");
            colorSurface = Color.parseColor("#1E1E1E");
            colorText = Color.parseColor("#F2F2F2");
            colorMuted = Color.parseColor("#9E9E9E");
            colorAccent = Color.parseColor("#7C9EFF");
            colorChip = Color.parseColor("#2A2A2A");
            // Biru langit varian gelap: tetap terasa langit, tidak menyilaukan.
            colorSky = Color.parseColor("#205A75");
            colorSkySoft = Color.parseColor("#173F52");
        } else {
            colorBg = Color.parseColor("#FFFFFF");
            colorSurface = Color.parseColor("#F5F5F7");
            colorText = Color.parseColor("#16161A");
            colorMuted = Color.parseColor("#6B6B70");
            colorAccent = Color.parseColor("#2F5BFF");
            colorChip = Color.parseColor("#ECECF1");
            colorSky = Color.parseColor("#A8DDF5");
            colorSkySoft = Color.parseColor("#D6F0FC");
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int fill, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private TextView label(String text, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private Button smallButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(13);
        button.setTextColor(colorText);
        button.setBackground(rounded(colorChip, 18));
        button.setPadding(dp(10), dp(4), dp(10), dp(4));
        // Button bawaan punya minWidth 88dp/minHeight 48dp; tanpa dimatikan,
        // deretan tombol wrap-content mudah overflow di lebar HP umum.
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setSingleLine(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        button.setLayoutParams(params);
        return button;
    }

    /**
     * Tombol ikon modern tanpa teks: tanpa latar kotak bawaan, ikon
     * 24dp di tengah, pressed state lembut di atas biru langit.
     * Tint colorText terbaca di tema terang maupun gelap.
     */
    private ImageButton iconButton(int iconRes, String description) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setColorFilter(colorText);
        button.setContentDescription(description);
        if (Build.VERSION.SDK_INT >= 26) button.setTooltipText(description);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        android.graphics.drawable.StateListDrawable bg =
                new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed},
                rounded(colorSkySoft, 24));
        bg.addState(new int[]{}, rounded(Color.TRANSPARENT, 24));
        button.setBackground(bg);
        return button;
    }

    /** Tombol ikon dock bawah: area sentuh 52dp, lebar dibagi rata. */
    private ImageButton dockIconButton(int iconRes, String description) {
        ImageButton button = iconButton(iconRes, description);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(52), 1f);
        params.setMargins(dp(2), dp(1), dp(2), dp(1));
        button.setLayoutParams(params);
        return button;
    }

    /**
     * Tombol tema bar atas: ikon bulan saat tema terang aktif (ketuk =
     * tema gelap), ikon matahari saat tema gelap aktif (ketuk = tema
     * terang). Activity dibuat ulang saat tema berganti, jadi ikon
     * selalu mencerminkan tema yang sedang aktif.
     */
    private ImageButton themeIconButton() {
        boolean dark = data.darkTheme;
        ImageButton button = iconButton(
                dark ? R.drawable.ic_theme_sun : R.drawable.ic_theme_moon,
                dark ? "Tema terang" : "Tema gelap");
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                dp(48), dp(48));
        params.setMargins(dp(2), 0, dp(2), 0);
        button.setLayoutParams(params);
        button.setOnClickListener(v -> {
            data.darkTheme = !data.darkTheme;
            data.saveSettings();
            recreate();
        });
        return button;
    }

    /** Penanda aktif mode desktop pada ikon monitor dock. */
    private void refreshDesktopDockState() {
        if (desktopDockButton == null) return;
        boolean active = currentAccount != null && currentAccount.desktopMode;
        // Ikon mencerminkan mode akun aktif saat ini: mode desktop aktif
        // -> ikon HP (ketuk kembali ke mode HP); mode HP aktif -> ikon
        // monitor (ketuk masuk mode desktop). Diperbarui juga saat
        // pindah akun lewat applyAccountDisplaySettings().
        desktopDockButton.setImageResource(active
                ? R.drawable.ic_dock_phone : R.drawable.ic_dock_desktop);
        desktopDockButton.setColorFilter(active ? colorAccent : colorText);
        android.graphics.drawable.StateListDrawable bg =
                new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed},
                rounded(colorSkySoft, 24));
        bg.addState(new int[]{},
                rounded(active ? colorSkySoft : Color.TRANSPARENT, 24));
        desktopDockButton.setBackground(bg);
        desktopDockButton.setContentDescription(
                active ? "Mode HP" : "Mode desktop");
        if (Build.VERSION.SDK_INT >= 26) {
            desktopDockButton.setTooltipText(
                    active ? "Mode HP" : "Mode desktop");
        }
    }

    private void buildUi() {
        // Root eksplisit memenuhi jendela. Insets sistem/IME ditangani di
        // root (edge-to-edge di API 30+) agar dock selalu menempel di bawah
        // area yang benar-benar terlihat — bukan melayang dengan ruang
        // kosong di bawahnya saat keyboard WebView membuka/menutup.
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colorBg);

        // Bar atas ramping: tombol sidebar, judul, avatar + nama akun
        // aktif, ikon tema. Menu utama ada di sidebar (sejak v1.6),
        // tidak lagi di pojok kanan atas.
        LinearLayout topBar = new LinearLayout(this);
        topBar.setBackgroundColor(colorSky);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(6), dp(6), dp(6), dp(2));

        Button sidebarButton = smallButton("\u2630");
        sidebarButton.setTextSize(16);
        sidebarButton.setContentDescription("Buka daftar akun");
        sidebarButton.setOnClickListener(v -> setSidebarOpen(!sidebarOpen));
        topBar.addView(sidebarButton);

        TextView title = label("MuseHub", 16, colorText, true);
        title.setSingleLine(true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.setMargins(dp(2), 0, 0, 0);
        title.setLayoutParams(titleParams);
        topBar.addView(title);

        activeAvatarView = new ImageView(this);
        LinearLayout.LayoutParams activeAvatarParams =
                new LinearLayout.LayoutParams(dp(30), dp(30));
        activeAvatarParams.setMargins(dp(6), 0, dp(6), 0);
        activeAvatarView.setLayoutParams(activeAvatarParams);
        topBar.addView(activeAvatarView);

        activeAccountLabel = label("", 13, colorText, false);
        activeAccountLabel.setSingleLine(true);
        activeAccountLabel.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(activeAccountLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topBar.addView(themeIconButton());
        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        // Kontainer WebView mengisi semua sisa ruang di antara bar atas dan
        // dock. Instance WebView sendiri dibuat per akun yang dibuka
        // (lihat openAccount) karena setProfile hanya boleh sekali per
        // instance; kontainer ini yang tetap.
        webViewContainer = new FrameLayout(this);
        // Autofill resmi Android: kontainer tidak boleh mengecualikan
        // keturunannya; WebView per akun ditandai YES di setupWebView.
        webViewContainer.setImportantForAutofill(
                View.IMPORTANT_FOR_AUTOFILL_YES);
        root.addView(webViewContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        profileErrorView = label("", 15, colorText, false);
        profileErrorView.setGravity(Gravity.CENTER);
        profileErrorView.setPadding(dp(24), dp(24), dp(24), dp(24));
        profileErrorView.setVisibility(View.GONE);
        webViewContainer.addView(profileErrorView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // status proxy: baris ramping sendiri di atas dock, tidak lagi
        // berebut lebar dengan tombol dock.
        // Baris status + tombol Isi otomatis (hanya tampil di halaman
        // login Muse) di atas dock, tidak menghalangi halaman.
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setBackgroundColor(colorSkySoft);
        statusText = label("", 11, colorMuted, false);
        statusText.setSingleLine(true);
        statusText.setEllipsize(TextUtils.TruncateAt.END);
        statusText.setPadding(dp(12), dp(3), dp(6), dp(3));
        statusRow.addView(statusText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autofillButton = smallButton("\uD83D\uDD11 Isi otomatis");
        autofillButton.setTextSize(12);
        autofillButton.setContentDescription(
                "Isi otomatis email dan kata sandi dari layanan autofill Android");
        autofillButton.setVisibility(View.GONE);
        autofillButton.setOnClickListener(v -> requestAutofillForLogin());
        LinearLayout.LayoutParams autofillParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        autofillParams.setMargins(dp(2), dp(2), dp(6), dp(2));
        autofillButton.setLayoutParams(autofillParams);
        statusRow.addView(autofillButton);
        root.addView(statusRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Dock bawah modern: lima tombol ikon tanpa teks, dibagi rata,
        // di atas background biru muda langit.
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setBackgroundColor(colorSky);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(dp(6), dp(1), dp(6), dp(4));

        ImageButton homeButton = dockIconButton(R.drawable.ic_dock_home, "Beranda");
        homeButton.setOnClickListener(v -> { if (webView != null) webView.loadUrl(HOME_URL); });
        bottomBar.addView(homeButton);

        ImageButton reloadButton = dockIconButton(
                R.drawable.ic_dock_refresh, "Muat ulang");
        reloadButton.setOnClickListener(v -> { if (webView != null) webView.reload(); });
        bottomBar.addView(reloadButton);

        ImageButton zoomOut = dockIconButton(
                R.drawable.ic_dock_zoom_out, "Perkecil zoom");
        zoomOut.setOnClickListener(v -> adjustZoom(-10));
        bottomBar.addView(zoomOut);

        ImageButton zoomIn = dockIconButton(
                R.drawable.ic_dock_zoom_in, "Perbesar zoom");
        zoomIn.setOnClickListener(v -> adjustZoom(10));
        bottomBar.addView(zoomIn);

        desktopDockButton = dockIconButton(
                R.drawable.ic_dock_desktop, "Mode desktop");
        desktopDockButton.setOnClickListener(v -> {
            if (currentAccount == null) return;
            currentAccount.desktopMode = !currentAccount.desktopMode;
            data.saveAccounts();
            applyAccountDisplaySettings();
            refreshDesktopDockState();
            if (webView != null) webView.reload();
            toast(currentAccount.desktopMode
                    ? "Mode desktop aktif untuk akun ini"
                    : "Mode ponsel aktif untuk akun ini");
        });
        bottomBar.addView(desktopDockButton);
        root.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Sidebar kiri sebagai overlay di atas konten: membuka/menutupnya
        // tidak mengubah ukuran WebView dan tidak memuat ulang halaman.
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(colorBg);
        frame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        sidebarScrim = new View(this);
        sidebarScrim.setBackgroundColor(Color.argb(102, 0, 0, 0));
        sidebarScrim.setVisibility(View.GONE);
        sidebarScrim.setOnClickListener(v -> setSidebarOpen(false));
        frame.addView(sidebarScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        sidebar = buildSidebar();
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int sidebarWidth = Math.min(dp(276), (int) (screenWidth * 0.85f));
        FrameLayout.LayoutParams sidebarParams = new FrameLayout.LayoutParams(
                sidebarWidth, ViewGroup.LayoutParams.MATCH_PARENT);
        sidebarParams.gravity = Gravity.START;
        sidebar.setLayoutParams(sidebarParams);
        sidebar.setElevation(dp(8));
        sidebar.setVisibility(View.GONE);
        frame.addView(sidebar);

        applyWindowInsets(frame);
        setContentView(frame, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sidebarOpen = data.sidebarOpen;
        applySidebarVisibility();
        refreshChips();
    }

    /** Sidebar kiri: cari akun, daftar akun vertikal, akses cepat bawah. */
    private LinearLayout buildSidebar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(colorSurface);
        bar.setPadding(dp(10), dp(10), dp(10), dp(10));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = label("Akun", 17, colorText, true);
        header.addView(heading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button closeButton = smallButton("\u2715");
        closeButton.setContentDescription("Tutup daftar akun");
        closeButton.setOnClickListener(v -> setSidebarOpen(false));
        header.addView(closeButton);
        bar.addView(header);

        searchField = new EditText(this);
        searchField.setHint("Cari akun\u2026");
        searchField.setTextSize(13);
        searchField.setTextColor(colorText);
        searchField.setHintTextColor(colorMuted);
        searchField.setBackground(rounded(colorChip, 18));
        searchField.setPadding(dp(10), dp(6), dp(10), dp(6));
        searchField.setSingleLine(true);
        searchField.setMinWidth(0);
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        searchParams.setMargins(0, dp(8), 0, dp(6));
        searchField.setLayoutParams(searchParams);
        searchField.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { refreshChips(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        bar.addView(searchField);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        accountList = new LinearLayout(this);
        accountList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(accountList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Button addButton = smallButton("+ Akun");
        addButton.setOnClickListener(v -> showAddAccount());
        bar.addView(addButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        // Sidebar adalah pusat akses (sejak v1.6 Menu tidak ada lagi di
        // bar atas): satu tombol Menu yang jelas di bawah. Isinya sama
        // seperti menu utama sebelumnya — Kelola proxy, Cek IP keluar,
        // Riwayat unduhan, Kunci aplikasi (PIN), Backup/Restore,
        // Tentang. Tombol Proxy/tema terpisah di sini dihapus agar
        // tidak ada dua tombol untuk fungsi yang sama (proxy ada di
        // dalam Menu, tema lewat ikon bulan/matahari di bar atas).
        Button menuButton = smallButton("\u2630  Menu");
        menuButton.setTextSize(14);
        menuButton.setContentDescription("Buka menu utama");
        menuButton.setOnClickListener(v -> {
            setSidebarOpen(false);
            showMainMenu();
        });
        LinearLayout.LayoutParams menuParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        menuParams.setMargins(0, dp(6), 0, 0);
        menuButton.setLayoutParams(menuParams);
        bar.addView(menuButton);
        return bar;
    }

    private void setSidebarOpen(boolean open) {
        sidebarOpen = open;
        data.sidebarOpen = open;
        data.saveSettings();
        applySidebarVisibility();
        if (open) refreshChips();
    }

    private void applySidebarVisibility() {
        if (sidebar == null) return;
        sidebar.setVisibility(sidebarOpen ? View.VISIBLE : View.GONE);
        if (sidebarScrim != null) {
            sidebarScrim.setVisibility(sidebarOpen ? View.VISIBLE : View.GONE);
        }
        if (sidebarOpen) sidebar.bringToFront();
    }

    /**
     * Edge-to-edge + padding insets di root: atas untuk status bar, bawah
     * untuk navigation bar atau keyboard (mana yang lebih besar), samping
     * untuk cutout. Di API &lt; 30 perilaku bawaan (adjustResize dari
     * manifest) yang menangani keyboard.
     */
    private void applyWindowInsets(View root) {
        getWindow().setStatusBarColor(colorSky);
        getWindow().setNavigationBarColor(colorSky);
        if (Build.VERSION.SDK_INT < 30) return;
        getWindow().setDecorFitsSystemWindows(false);
        int flags = root.getSystemUiVisibility();
        if (!data.darkTheme) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        root.setSystemUiVisibility(flags);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
            view.setPadding(bars.left, bars.top, bars.right,
                    Math.max(bars.bottom, imeBottom));
            return WindowInsets.CONSUMED;
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ---------------- WebView ----------------

    /**
     * Konfigurasi satu instance WebView yang profilnya SUDAH dipasang.
     * Dipanggil hanya dari urutan AccountWebViewSession:
     * buat -> setProfile -> setupWebView -> loadUrl.
     */
    private void setupWebView(WebView target, Account account, int generation) {
        // Autofill resmi Android (Google Password Manager / layanan
        // autofill pilihan user) untuk kolom email/akun DAN kata sandi
        // di halaman login Muse. Setiap instance WebView baru per akun
        // mendapat pengaturan yang sama. Aplikasi tidak membaca,
        // menyimpan, atau menginjeksi kata sandi apa pun; saran dan
        // pengisian sepenuhnya dikendalikan Android + layanan autofill.
        // WebSettings.setSaveFormData/setSavePassword sudah tidak
        // berpengaruh sejak API 26 (digantikan framework Autofill),
        // jadi sengaja tidak dipanggil.
        target.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
        target.setFocusable(true);
        target.setFocusableInTouchMode(true);
        WebSettings settings = target.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);

        CookieManager cookieManager = currentProfile != null
                ? currentProfile.getCookieManager()
                : CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(target, true);

        target.addJavascriptInterface(new SaveBridge(), "MuseMultiSave");
        target.addJavascriptInterface(
                new IdentityBridge(account.id, generation),
                IdentityDetector.BRIDGE_NAME);
        target.setDownloadListener(downloadListener);
        target.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url,
                                      Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (view == webView) updateAutofillButton(url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url,
                                               boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (view == webView) updateAutofillButton(url);
                // Navigasi SPA (selesai login tanpa muat ulang penuh)
                // tidak memicu onPageFinished; deteksi tetap dijadwalkan.
                if (view == webView && generation == identityGeneration) {
                    scheduleIdentityDetection(account, generation);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (view == webView) updateAutofillButton(url);
                if (view == webView && generation == identityGeneration) {
                    scheduleIdentityDetection(account, generation);
                }
            }
        });
        target.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (view != webView) return;
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (view != webView) return false;
                if (fileChooserCallback != null) fileChooserCallback.onReceiveValue(null);
                fileChooserCallback = callback;
                Intent intent = params.createIntent();
                try {
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    fileChooserCallback = null;
                    return false;
                }
                return true;
            }
        });

        target.setOnTouchListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                lastTouchX = event.getX();
                lastTouchY = event.getY();
            }
            return false;
        });
        target.setOnLongClickListener(view -> {
            if (view == webView) handleLongPress();
            return true;
        });
    }

    /** Lepas dan hancurkan satu instance WebView beserta callback-nya. */
    private void destroyWebViewInstance(WebView target) {
        if (target == null) return;
        if (fileChooserCallback != null) {
            fileChooserCallback.onReceiveValue(null);
            fileChooserCallback = null;
        }
        target.stopLoading();
        target.setWebChromeClient(new WebChromeClient());
        target.setWebViewClient(new WebViewClient());
        target.setDownloadListener(null);
        target.removeJavascriptInterface("MuseMultiSave");
        target.removeJavascriptInterface(IdentityDetector.BRIDGE_NAME);
        target.setOnTouchListener(null);
        target.setOnLongClickListener(null);
        ViewGroup parent = (ViewGroup) target.getParent();
        if (parent != null) parent.removeView(target);
        target.removeAllViews();
        target.destroy();
        if (webView == target) webView = null;
        if (progressBar != null) progressBar.setVisibility(View.GONE);
    }

    private void destroyCurrentWebView() {
        identityGeneration++;
        cancelIdentityTasks();
        destroyWebViewInstance(webView);
        webView = null;
        currentProfile = null;
        updateAutofillButton(null);
    }

    /**
     * Tombol "Isi otomatis" hanya tampil di halaman login Muse
     * (auth.muse.ai atau path login/signin), tempat Muse meminta
     * akun/email maupun kata sandi. Di halaman lain tombol hilang.
     */
    private void updateAutofillButton(String url) {
        if (autofillButton == null) return;
        boolean login = webView != null && LoginPageDetector.isLoginPage(url);
        autofillButton.setVisibility(login ? View.VISIBLE : View.GONE);
    }

    /**
     * Minta saran autofill secara eksplisit ke framework Android untuk
     * WebView akun aktif. Layanan autofill pilihan user (mis. Google
     * Password Manager) yang menampilkan dan mengisi saran email/kata
     * sandi; aplikasi tidak pernah melihat kata sandinya.
     */
    private void requestAutofillForLogin() {
        if (webView == null) {
            toast("Halaman login belum termuat.");
            return;
        }
        AutofillManager manager = getSystemService(AutofillManager.class);
        if (manager == null || !manager.isEnabled()) {
            toast("Autofill belum aktif di HP ini. Aktifkan layanan "
                    + "autofill Google di Pengaturan Android "
                    + "(Kata sandi & akun / Layanan autofill), lalu "
                    + "ketuk kolom email atau kata sandi.");
            return;
        }
        webView.requestFocus();
        try {
            manager.requestAutofill(webView);
            toast("Bila saran belum muncul, ketuk kolom email/akun "
                    + "atau kolom kata sandi di halaman login.");
        } catch (RuntimeException e) {
            toast("Autofill tidak tersedia untuk halaman ini. Ketuk "
                    + "kolom email/kata sandi, atau periksa layanan "
                    + "autofill di Pengaturan Android.");
        }
    }

    // ---------------- deteksi identitas akun ----------------

    private void cancelIdentityTasks() {
        for (Runnable task : identityTasks) handler.removeCallbacks(task);
        identityTasks.clear();
    }

    /**
     * Jadwalkan deteksi nama/avatar setelah halaman selesai dimuat,
     * beberapa kali dalam 3 menit pertama (SPA/login redirect bisa
     * selesai belakangan). Berhenti lebih awal bila nama+avatar dapat.
     */
    private void scheduleIdentityDetection(Account account, int generation) {
        cancelIdentityTasks();
        long[] delays = {0, 2_000, 5_000, 10_000, 20_000, 40_000, 60_000,
                90_000, 120_000, 180_000};
        for (long delay : delays) {
            Runnable task = () -> runIdentityDetection(account, generation);
            identityTasks.add(task);
            handler.postDelayed(task, delay);
        }
    }

    private void runIdentityDetection(Account account, int generation) {
        if (generation != identityGeneration || identityComplete) return;
        if (webView == null || currentAccount == null
                || !account.id.equals(currentAccount.id)) return;
        String url = webView.getUrl();
        if (!DetectedIdentity.isAllowedOrigin(url)) return;
        webView.evaluateJavascript(IdentityDetector.SCRIPT, null);
    }

    /**
     * Bridge hasil deteksi. Terikat pada id akun + generasi sesi saat
     * WebView dibuat, sehingga hasil dari akun yang sudah ditinggalkan
     * tidak pernah ditulis ke akun lain.
     */
    private final class IdentityBridge {
        private final String accountId;
        private final int generation;

        IdentityBridge(String accountId, int generation) {
            this.accountId = accountId;
            this.generation = generation;
        }

        @JavascriptInterface
        public void postMessage(String json) {
            handler.post(() -> onIdentityDetected(accountId, generation, json));
        }
    }

    private void onIdentityDetected(String accountId, int generation, String json) {
        if (generation != identityGeneration) return;
        if (currentAccount == null || !accountId.equals(currentAccount.id)) return;
        if (webView == null
                || !DetectedIdentity.isAllowedOrigin(webView.getUrl())) return;
        Account account = data.accountById(accountId);
        if (account == null) return;
        DetectedIdentity detected = DetectedIdentity.parse(json);
        if (detected.isEmpty()) return;

        boolean changed = false;
        boolean avatarChanged = false;
        if (!detected.name.isEmpty()
                && !detected.name.equals(account.detectedName)) {
            account.detectedName = detected.name;
            changed = true;
        }
        if (!detected.email.isEmpty()
                && !detected.email.equals(account.detectedEmail)) {
            account.detectedEmail = detected.email;
            changed = true;
        }
        if (!detected.avatarUrl.isEmpty()
                && !detected.avatarUrl.equals(account.detectedAvatarUrl)) {
            account.detectedAvatarUrl = detected.avatarUrl;
            changed = true;
            avatarChanged = true;
        }
        if (changed) {
            data.saveAccounts();
            refreshChips();
        }
        if (!account.detectedName.isEmpty()
                && !account.detectedAvatarUrl.isEmpty()) {
            identityComplete = true;
            cancelIdentityTasks();
        }
        File cache = AvatarCache.fileFor(getFilesDir(), account.id);
        if (!account.detectedAvatarUrl.isEmpty()
                && (avatarChanged || !cache.isFile())) {
            downloadAvatar(account, generation);
        }
    }

    /**
     * Unduh avatar lewat rute proxy lokal akun aktif (fail-closed bila
     * proxy mati; langsung hanya bila akun memang mode Langsung).
     * Gagal unduh tidak mengganggu apa pun: fallback inisial huruf.
     */
    private void downloadAvatar(Account account, int generation) {
        String avatarUrl = account.detectedAvatarUrl;
        executor.execute(() -> {
            if (generation != identityGeneration) return;
            if (currentAccount == null
                    || !account.id.equals(currentAccount.id)) return;
            ProxyProfile profile = data.effectiveProfile(account);
            Proxy proxy;
            if (profile == null) {
                proxy = Proxy.NO_PROXY;
            } else {
                LocalProxyServer.Route route = localProxy.route();
                // Rute harus benar-benar rute profil akun ini; bila belum
                // terpasang/berbeda, lewati daripada bocor ke IP asli.
                if (localProxy.port() <= 0
                        || !profile.id.equals(route.profileId)) return;
                proxy = new Proxy(Proxy.Type.HTTP,
                        new InetSocketAddress("127.0.0.1", localProxy.port()));
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(avatarUrl).openConnection(proxy);
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                conn.setRequestProperty("User-Agent", "MuseHub/1.8");
                conn.setRequestProperty("Accept", "image/*");
                if (conn.getResponseCode() / 100 != 2) return;
                byte[] dataBytes;
                try (InputStream in = conn.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        out.write(buf, 0, n);
                        if (out.size() > AvatarCache.MAX_AVATAR_BYTES) return;
                    }
                    dataBytes = out.toByteArray();
                }
                if (!AvatarCache.looksLikeImage(dataBytes)) return;
                File dir = AvatarCache.dir(getFilesDir());
                if (!dir.exists()) dir.mkdirs();
                File target = AvatarCache.fileFor(getFilesDir(), account.id);
                File tmp = new File(dir, AvatarCache.safeName(account.id) + ".tmp");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(dataBytes);
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete();
                    return;
                }
                handler.post(this::refreshChips);
            } catch (Exception ignored) {
                // avatar gagal: inisial huruf tetap dipakai
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    /** Bitmap avatar bulat dari cache, atau lingkaran inisial huruf. */
    private Bitmap avatarBitmap(Account account, int sizeDp) {
        int size = dp(sizeDp);
        Bitmap source = null;
        File cache = AvatarCache.fileFor(getFilesDir(), account.id);
        if (cache.isFile()) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            source = BitmapFactory.decodeFile(cache.getAbsolutePath(), options);
        }
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (source != null) {
            int side = Math.min(source.getWidth(), source.getHeight());
            int left = (source.getWidth() - side) / 2;
            int top = (source.getHeight() - side) / 2;
            android.graphics.Path clip = new android.graphics.Path();
            clip.addCircle(size / 2f, size / 2f, size / 2f,
                    android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            canvas.drawBitmap(source,
                    new android.graphics.Rect(left, top, left + side, top + side),
                    new RectF(0, 0, size, size), paint);
            source.recycle();
        } else {
            paint.setColor(colorAccent);
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(size * 0.45f);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = size / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(account.initial(), size / 2f, baseline, paint);
        }
        return out;
    }

    /** Halaman kosong fail-closed: tidak ada sesi akun lain yang terlihat. */
    private void showProfileError(String message) {
        if (profileErrorView == null) return;
        profileErrorView.setText(message);
        profileErrorView.setVisibility(View.VISIBLE);
    }

    private void applyAccountDisplaySettings() {
        refreshDesktopDockState();
        if (currentAccount == null || webView == null) return;
        WebSettings settings = webView.getSettings();
        if (currentAccount.desktopMode) {
            settings.setUserAgentString(DESKTOP_UA);
        } else {
            String defaultUa = WebSettings.getDefaultUserAgent(this);
            settings.setUserAgentString(defaultUa.replace("; wv", ""));
        }
        settings.setTextZoom(Math.max(50, Math.min(200, currentAccount.zoomPercent)));
    }

    private void adjustZoom(int delta) {
        if (currentAccount == null) return;
        currentAccount.zoomPercent = Math.max(50,
                Math.min(200, currentAccount.zoomPercent + delta));
        data.saveAccounts();
        applyAccountDisplaySettings();
        toast("Zoom akun ini: " + currentAccount.zoomPercent + "%");
    }

    // ---------------- akun ----------------

    private void openAccount(Account account, boolean forceLoad) {
        if (account == null) return;
        boolean alreadyOpen = currentAccount != null
                && account.id.equals(currentAccount.id)
                && webView != null
                && account.id.equals(loadedAccountId);
        currentAccount = account;
        data.lastAccountId = account.id;
        data.saveSettings();

        if (alreadyOpen && !forceLoad) {
            // Akun yang sama dan halamannya sudah termuat di profilnya:
            // instance yang ada tetap dipakai, tidak ada setProfile ulang.
            applyAccountDisplaySettings();
            applyRouteForCurrentAccount();
            refreshChips();
            scheduleIdentityDetection(account, identityGeneration);
            return;
        }

        // Pindah/buka akun selalu instance WebView BARU. AndroidX WebKit
        // hanya mengizinkan setProfile sekali per instance, sebelum
        // konten dimuat; memakai ulang instance lama membuat akun lain
        // tampil dengan sesi akun pertama.
        destroyCurrentWebView();
        identityComplete = false;
        final int generation = identityGeneration;
        loadedAccountId = "";
        if (profileErrorView != null) profileErrorView.setVisibility(View.GONE);

        AccountWebViewSession<WebView> session = new AccountWebViewSession<>(
                new AccountWebViewSession.Factory<WebView>() {
                    @Override public WebView create() {
                        return new WebView(MainActivity.this);
                    }

                    @Override public void setProfile(WebView instance,
                                                     String profileName) {
                        currentProfile = ProfileStore.getInstance()
                                .getOrCreateProfile(profileName);
                        WebViewCompat.setProfile(instance, profileName);
                        Profile attached = WebViewCompat.getProfile(instance);
                        if (attached == null
                                || !profileName.equals(attached.getName())) {
                            throw new IllegalStateException(
                                    "profil WebView tidak terpasang pada akun ini");
                        }
                    }

                    @Override public void configure(WebView instance) {
                        webView = instance;
                        webViewContainer.addView(instance,
                                new FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT));
                        setupWebView(instance, account, generation);
                        applyAccountDisplaySettings();
                        // Rute proxy akun ini dipasang sebelum halaman
                        // dimuat, fail-closed selama mesin dinyalakan.
                        applyRouteForCurrentAccount();
                    }

                    @Override public void load(WebView instance) {
                        instance.loadUrl(HOME_URL);
                    }

                    @Override public void destroy(WebView instance) {
                        destroyWebViewInstance(instance);
                    }
                });

        try {
            webView = session.open(account.profileName(), multiProfileSupported);
            loadedAccountId = account.id;
        } catch (AccountWebViewSession.MultiProfileUnsupportedException e) {
            // Fail-closed: jangan muat halaman dengan profil bersama.
            webView = null;
            currentProfile = null;
            loadedAccountId = "";
            localProxy.setRoute(LocalProxyServer.Route.dead(account.name, account.id));
            statusText.setText("Multi-profile tidak didukung — halaman ditahan");
            showProfileError("Akun \"" + account.displayName() + "\" tidak dibuka.\n\n"
                    + "Android System WebView di HP ini belum mendukung "
                    + "multi-profile, jadi halaman sengaja tidak dimuat agar "
                    + "sesi akun lain tidak ikut terlihat. Perbarui Android "
                    + "System WebView lewat Play Store, lalu buka akun ini lagi.");
            toast("WebView belum mendukung multi-profile; akun tidak dibuka.");
        } catch (Exception e) {
            webView = null;
            currentProfile = null;
            loadedAccountId = "";
            localProxy.setRoute(LocalProxyServer.Route.dead(account.name, account.id));
            statusText.setText("Profil akun gagal dibuka — halaman ditahan");
            showProfileError("Gagal membuka profil akun \"" + account.displayName() + "\".\n\n"
                    + "Halaman sengaja tidak dimuat agar sesi akun lain tidak "
                    + "ikut terlihat. Coba buka akun ini lagi; bila tetap gagal, "
                    + "perbarui Android System WebView lewat Play Store.\n\n"
                    + "Detail: " + e.getMessage());
            toast("Gagal membuka profil akun: " + e.getMessage());
        }
        refreshChips();
    }

    private List<Account> visibleAccounts() {
        String query = searchField == null ? ""
                : searchField.getText().toString().trim().toLowerCase();
        List<Account> result = new ArrayList<>();
        for (Account account : data.accounts) {
            if (query.isEmpty()
                    || account.name.toLowerCase().contains(query)
                    || account.displayName().toLowerCase().contains(query)
                    || account.detectedName.toLowerCase().contains(query)
                    || account.detectedEmail.toLowerCase().contains(query)
                    || account.tag.toLowerCase().contains(query)
                    || account.note.toLowerCase().contains(query)) {
                result.add(account);
            }
        }
        // akun terpin tampil lebih dulu, urutan manual tetap dipertahankan
        Collections.sort(result, (a, b) -> Boolean.compare(b.pinned, a.pinned));
        return result;
    }

    /**
     * Gambar ulang daftar akun vertikal di sidebar + nama/avatar akun
     * aktif di bar atas. Nama lama refreshChips dipertahankan karena
     * dipanggil dari banyak tempat.
     */
    private void refreshChips() {
        if (activeAccountLabel != null) {
            activeAccountLabel.setText(currentAccount == null
                    ? "" : currentAccount.displayName());
        }
        if (activeAvatarView != null && currentAccount != null) {
            activeAvatarView.setImageBitmap(avatarBitmap(currentAccount, 30));
        }
        if (accountList == null) return;
        accountList.removeAllViews();
        for (Account account : visibleAccounts()) {
            boolean active = currentAccount != null
                    && account.id.equals(currentAccount.id);
            ProxyProfile profile = data.effectiveProfile(account);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(8), dp(8), dp(8));
            row.setBackground(rounded(active ? colorChip : Color.TRANSPARENT, 14));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.setMargins(0, dp(2), 0, dp(2));
            row.setLayoutParams(rowParams);
            row.setClickable(true);
            row.setOnClickListener(v -> {
                setSidebarOpen(false);
                openAccount(account, false);
            });
            row.setOnLongClickListener(v -> {
                showAccountMenu(account);
                return true;
            });

            ImageView avatar = new ImageView(this);
            avatar.setImageBitmap(avatarBitmap(account, 42));
            LinearLayout.LayoutParams avatarParams =
                    new LinearLayout.LayoutParams(dp(42), dp(42));
            avatarParams.setMargins(0, 0, dp(10), 0);
            avatar.setLayoutParams(avatarParams);
            row.addView(avatar);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            StringBuilder nameText = new StringBuilder();
            if (account.pinned) nameText.append("\uD83D\uDCCC ");
            nameText.append(account.displayName());
            if (!account.tag.isEmpty()) {
                nameText.append(" \u00B7 ").append(account.tag);
            }
            TextView nameView = label(nameText.toString(), 15, colorText, active);
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(nameView);

            String proxyText = profile == null
                    ? "\u25CB Langsung"
                    : statusOf(profile).dot() + " " + profile.name
                            + exitInfoSuffix(profile);
            TextView proxyView = label(proxyText, 12, colorMuted, false);
            proxyView.setSingleLine(true);
            proxyView.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(proxyView);

            if (!account.detectedEmail.isEmpty()) {
                TextView emailView = label(account.detectedEmail, 11, colorMuted, false);
                emailView.setSingleLine(true);
                emailView.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(emailView);
            }
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (active) {
                TextView marker = label("\u2713", 16, colorAccent, true);
                row.addView(marker);
            }
            accountList.addView(row);
        }
    }

    /** " · 🇺🇸 United States" bila negara proxy sudah diketahui. */
    private String exitInfoSuffix(ProxyProfile profile) {
        if (profile == null || profile.exitCountryCode == null
                || profile.exitCountryCode.isEmpty()) return "";
        String flag = com.mfxnan.musemulti.proxy.ExitInfo.flagEmoji(
                profile.exitCountryCode);
        String country = com.mfxnan.musemulti.proxy.ExitInfo.countryName(
                profile.exitCountryCode);
        return " \u00B7 " + flag + " " + country;
    }

    private void showAddAccount() {
        EditText input = dialogInput("Nama akun, mis. Kerja");
        new AlertDialog.Builder(this)
                .setTitle("Tambah akun")
                .setView(input)
                .setPositiveButton("Tambah", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    Account account = new Account();
                    if (name.isEmpty()) {
                        // Nama bawaan: nanti mengikuti nama Muse terdeteksi.
                        account.name = "Akun " + (data.accounts.size() + 1);
                        account.manualName = false;
                    } else {
                        account.name = name;
                        account.manualName = true;
                    }
                    data.accounts.add(account);
                    data.saveAccounts();
                    openAccount(account, true);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private EditText dialogInput(String hint) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        return input;
    }

    private void showAccountMenu(Account account) {
        String[] items = {
                "Buka akun",
                account.pinned ? "Lepas pin" : "Pin akun",
                "Ganti nama",
                "Catatan & tag",
                "Proxy untuk akun ini",
                account.desktopMode ? "Matikan mode desktop" : "Nyalakan mode desktop",
                "Geser ke atas",
                "Geser ke bawah",
                "Paling atas",
                "Paling bawah",
                "Buat shortcut di layar utama",
                "Hapus akun",
        };
        new AlertDialog.Builder(this)
                .setTitle(account.displayName())
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: openAccount(account, false); break;
                        case 1:
                            account.pinned = !account.pinned;
                            data.saveAccounts();
                            refreshChips();
                            break;
                        case 2: showRenameAccount(account); break;
                        case 3: showNoteTag(account); break;
                        case 4: showAccountProxyChooser(account); break;
                        case 5:
                            account.desktopMode = !account.desktopMode;
                            data.saveAccounts();
                            if (currentAccount != null
                                    && account.id.equals(currentAccount.id)) {
                                applyAccountDisplaySettings();
                                if (webView != null) webView.reload();
                            }
                            break;
                        case 6: moveAccount(account, -1); break;
                        case 7: moveAccount(account, 1); break;
                        case 8: moveAccountToEdge(account, true); break;
                        case 9: moveAccountToEdge(account, false); break;
                        case 10: createShortcut(account); break;
                        case 11: confirmDeleteAccount(account); break;
                        default: break;
                    }
                })
                .show();
    }

    private void moveAccount(Account account, int delta) {
        if (com.mfxnan.musemulti.model.AccountOrder.move(
                data.accounts, account, delta)) {
            data.saveAccounts();
            refreshChips();
        }
    }

    private void moveAccountToEdge(Account account, boolean toTop) {
        if (com.mfxnan.musemulti.model.AccountOrder.moveToEdge(
                data.accounts, account, toTop)) {
            data.saveAccounts();
            refreshChips();
        }
    }

    private void showRenameAccount(Account account) {
        EditText input = dialogInput("Nama akun (kosongkan = nama Muse otomatis)");
        input.setText(account.manualName ? account.name : "");
        new AlertDialog.Builder(this)
                .setTitle("Ganti nama akun")
                .setMessage("Nama manual tidak ditimpa deteksi nama Muse. "
                        + "Kosongkan untuk kembali memakai nama akun Muse "
                        + "yang terlogin secara otomatis.")
                .setView(input)
                .setPositiveButton("Simpan", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        account.manualName = false;
                    } else {
                        account.name = name;
                        account.manualName = true;
                    }
                    data.saveAccounts();
                    refreshChips();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showNoteTag(Account account) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(8), dp(16), dp(8));
        EditText tagInput = dialogInput("Tag, mis. kerja / pribadi");
        tagInput.setText(account.tag);
        EditText noteInput = dialogInput("Catatan bebas");
        noteInput.setSingleLine(false);
        noteInput.setText(account.note);
        layout.addView(tagInput);
        layout.addView(noteInput);
        new AlertDialog.Builder(this)
                .setTitle("Catatan & tag — " + account.displayName())
                .setView(layout)
                .setPositiveButton("Simpan", (dialog, which) -> {
                    account.tag = tagInput.getText().toString().trim();
                    account.note = noteInput.getText().toString().trim();
                    data.saveAccounts();
                    refreshChips();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void confirmDeleteAccount(Account account) {
        new AlertDialog.Builder(this)
                .setTitle("Hapus akun \"" + account.displayName() + "\"?")
                .setMessage("Profil WebView akun ini (cookie dan sesi loginnya) ikut "
                        + "dihapus permanen dari HP ini.")
                .setPositiveButton("Hapus", (dialog, which) -> {
                    boolean wasCurrent = currentAccount != null
                            && account.id.equals(currentAccount.id);
                    if (wasCurrent) {
                        // Buang WebView akun ini dulu, baru profilnya
                        // dihapus; akun berikutnya dibuka instance baru.
                        destroyCurrentWebView();
                        loadedAccountId = "";
                        currentAccount = null;
                    }
                    data.accounts.remove(account);
                    data.saveAccounts();
                    AvatarCache.delete(getFilesDir(), account.id);
                    if (multiProfileSupported) {
                        try {
                            ProfileStore.getInstance().deleteProfile(account.profileName());
                        } catch (Exception ignored) {
                        }
                    }
                    if (data.accounts.isEmpty()) {
                        Account fresh = new Account();
                        fresh.name = "Akun 1";
                        data.accounts.add(fresh);
                        data.saveAccounts();
                    }
                    if (wasCurrent) {
                        openAccount(data.accounts.get(0), true);
                    } else {
                        refreshChips();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void createShortcut(Account account) {
        ShortcutManager manager = getSystemService(ShortcutManager.class);
        if (manager == null || !manager.isRequestPinShortcutSupported()) {
            toast("Launcher di HP ini tidak mendukung shortcut sematan.");
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra("accountId", account.id);
        ShortcutInfo shortcut = new ShortcutInfo.Builder(this, "account-" + account.id)
                .setShortLabel(account.displayName())
                .setLongLabel("Buka akun " + account.displayName())
                .setIcon(Icon.createWithResource(this, android.R.drawable.sym_def_app_icon))
                .setIntent(intent)
                .build();
        manager.requestPinShortcut(shortcut, null);
        toast("Shortcut akun \"" + account.name + "\" diminta ke launcher.");
    }

    // ---------------- proxy: rute & mesin ----------------

    private void startLocalProxy() {
        try {
            int port = localProxy.start();
            if (proxyOverrideSupported) {
                ProxyConfig config = new ProxyConfig.Builder()
                        .addProxyRule("127.0.0.1:" + port)
                        .build();
                ProxyController.getInstance().setProxyOverride(
                        config, Runnable::run, () -> { });
            } else {
                toast("WebView tidak mendukung pengalihan proxy; "
                        + "mode proxy tidak bisa dipakai di HP ini.");
            }
        } catch (Exception e) {
            toast("Gagal memulai proxy lokal: " + e.getMessage());
        }
    }

    /**
     * Terapkan rute proxy akun aktif. Selama mesin dinyalakan rute diset
     * fail-closed lebih dulu, supaya tidak ada jendela bocor ke IP asli.
     */
    private void applyRouteForCurrentAccount() {
        ProxyProfile profile = data.effectiveProfile(currentAccount);
        if (profile == null) {
            localProxy.setRoute(LocalProxyServer.Route.direct());
            statusText.setText("Langsung (tanpa proxy)");
            return;
        }
        // Profil HTTP/SOCKS5: rute upstream langsung tanpa Xray, bisa
        // diterapkan seketika. VMess/VLESS: nyalakan Xray di latar,
        // rute ditahan (fail-closed) selagi menunggu.
        com.mfxnan.musemulti.proxy.ProxyConfig parsed = null;
        try {
            parsed = ProxyLinkParser.parse(profile.link);
        } catch (ProxyLinkParser.ParseException e) {
            localProxy.setRoute(
                    LocalProxyServer.Route.dead(profile.name, profile.id));
            statusText.setText("Profil proxy " + profile.name
                    + " tidak valid: " + e.getMessage()
                    + " — koneksi ditahan (IP asli aman)");
            return;
        }
        if (parsed.isHttpOrSocks()) {
            localProxy.setRoute(LocalProxyServer.Route.upstream(
                    parsed, profile.name, profile.id));
            statusText.setText("Proxy: " + profile.name + latencySuffix(profile));
            refreshChips();
            return;
        }
        if (!engine.engineAvailable()) {
            localProxy.setRoute(
                    LocalProxyServer.Route.dead(profile.name, profile.id));
            statusText.setText("Mesin Xray belum tersedia di APK ini — koneksi ditahan");
            return;
        }
        localProxy.setRoute(LocalProxyServer.Route.dead(profile.name, profile.id));
        statusText.setText("Menyalakan proxy " + profile.name + "…");
        executor.execute(() -> {
            ProxyEngine.RouteResult result = engine.routeFor(profile);
            handler.post(() -> {
                // akun mungkin sudah berganti selagi mesin dinyalakan
                ProxyProfile now = data.effectiveProfile(currentAccount);
                if (now == null || !now.id.equals(profile.id)) return;
                if (result.route != null) {
                    localProxy.setRoute(result.route);
                    statusText.setText("Proxy: " + profile.name
                            + latencySuffix(profile));
                } else {
                    localProxy.setRoute(
                            LocalProxyServer.Route.dead(profile.name, profile.id));
                    statusText.setText("Proxy " + profile.name
                            + " gagal jalan — koneksi ditahan (IP asli aman)");
                    toast("Proxy " + profile.name + " gagal: " + result.error);
                }
                refreshChips();
            });
        });
    }

    private ProxyStatus statusOf(ProxyProfile profile) {
        return ProxyStatus.of(profile, testingProfileIds.contains(profile.id));
    }

    /** " · 🟢 123 ms" / " · 🔴 gagal — …" / " · 🟡 belum dites". */
    private String latencySuffix(ProxyProfile profile) {
        ProxyStatus status = statusOf(profile);
        return " · " + status.dot() + " " + status.text;
    }

    /** Catat hasil tes ke profil (persisten) dan segarkan indikator. */
    private void recordTestResult(ProxyProfile profile, ProxyTestResult result) {
        profile.lastLatencyMs = result.success ? result.latencyMs : -2;
        profile.lastTestReason = result.success ? "" : result.reason;
        data.saveProxyProfiles();
        handler.post(this::refreshProxyList);
    }

    /**
     * Ambil info negara/IP keluar lewat profil proxy itu sendiri dan
     * simpan persisten. Panggil dari thread latar, hanya setelah tes
     * profil itu sukses (permintaan info IP tidak pernah lewat IP asli
     * untuk profil proxy).
     */
    private ProxyEngine.IpInfo fetchAndStoreExitInfo(ProxyProfile profile) {
        ProxyEngine.IpInfo info = engine.checkIpForProfile(profile);
        if (info.isKnown()) {
            profile.applyExitInfo(info);
            data.saveProxyProfiles();
            handler.post(this::refreshProxyList);
        }
        return info;
    }

    private void setTesting(ProxyProfile profile, boolean testing) {
        if (testing) testingProfileIds.add(profile.id);
        else testingProfileIds.remove(profile.id);
        handler.post(this::refreshProxyList);
    }

    private void runHealthCheck() {
        if (currentAccount == null) return;
        ProxyProfile profile = data.effectiveProfile(currentAccount);
        if (profile == null) return;
        executor.execute(() -> {
            setTesting(profile, true);
            ProxyTestResult result = engine.testProfile(profile);
            setTesting(profile, false);
            recordTestResult(profile, result);
            if (result.success) {
                handler.post(() -> {
                    ProxyProfile now = data.effectiveProfile(currentAccount);
                    if (now != null && now.id.equals(profile.id)) {
                        if (localProxy.route().proxyDead) {
                            // proxy hidup lagi: pasang ulang rutenya
                            applyRouteForCurrentAccount();
                        } else {
                            statusText.setText("Proxy: " + profile.name
                                    + latencySuffix(profile));
                        }
                    }
                });
                return;
            }
            // profil aktif mati: tahan koneksi, lalu coba pindah bila diizinkan
            handler.post(() -> {
                ProxyProfile now = data.effectiveProfile(currentAccount);
                if (now != null && now.id.equals(profile.id)) {
                    localProxy.setRoute(
                            LocalProxyServer.Route.dead(profile.name, profile.id));
                    statusText.setText("Proxy " + profile.name
                            + " tidak merespons — koneksi ditahan");
                    toast("Proxy " + profile.name + " gagal: " + result.reason);
                }
            });
            if (!data.autoSwitch) return;
            for (ProxyProfile candidate : data.proxyProfiles) {
                if (candidate.id.equals(profile.id)) continue;
                // satu proxy satu akun: jangan rebut proxy akun lain
                if (ProxyAssignment.isUsedByOther(
                        data.accounts, candidate.id, currentAccount.id)) {
                    continue;
                }
                setTesting(candidate, true);
                ProxyTestResult candidateResult = engine.testProfile(candidate);
                setTesting(candidate, false);
                long candidateLatency = candidateResult.success
                        ? candidateResult.latencyMs : -1;
                recordTestResult(candidate, candidateResult);
                if (candidateResult.success) {
                    handler.post(() -> {
                        if (currentAccount == null) return;
                        if (!ProxyAssignment.assign(
                                data.accounts, currentAccount, candidate.id)) {
                            return;
                        }
                        data.saveAccounts();
                        toast("Proxy " + profile.name + " mati. Pindah ke "
                                + candidate.name + " (" + candidateLatency + " ms).");
                        applyRouteForCurrentAccount();
                        refreshChips();
                    });
                    return;
                }
            }
        });
    }

    private void showAccountProxyChooser(Account account) {
        // Satu profil proxy hanya untuk satu akun: profil yang sudah
        // dipakai akun lain tampil nonaktif dengan label pemakainya.
        List<String> labels = new ArrayList<>();
        List<Boolean> enabled = new ArrayList<>();
        labels.add("Langsung (tanpa proxy)");
        enabled.add(true);
        int checked = 0;
        for (int i = 0; i < data.proxyProfiles.size(); i++) {
            ProxyProfile profile = data.proxyProfiles.get(i);
            Account owner = ProxyAssignment.otherOwnerOf(
                    data.accounts, profile.id, account.id);
            StringBuilder label = new StringBuilder(profile.name);
            label.append(" — ").append(profile.countryLabel());
            label.append(latencySuffix(profile));
            if (owner != null) {
                label.append("  🔒 dipakai ").append(owner.name);
            }
            labels.add(label.toString());
            enabled.add(owner == null);
            if (profile.id.equals(account.proxyId)) checked = i + 1;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_list_item_single_choice, labels) {
            @Override public boolean isEnabled(int position) {
                return enabled.get(position);
            }

            @Override public android.view.View getView(int position,
                    android.view.View convertView, ViewGroup parent) {
                android.view.View view = super.getView(position, convertView, parent);
                view.setAlpha(enabled.get(position) ? 1f : 0.45f);
                return view;
            }
        };
        new AlertDialog.Builder(this)
                .setTitle("Proxy untuk " + account.displayName())
                .setSingleChoiceItems(adapter, checked, (dialog, which) -> {
                    if (which == 0) {
                        account.proxyId = AppData.DIRECT;
                    } else {
                        ProxyProfile chosen = data.proxyProfiles.get(which - 1);
                        if (!ProxyAssignment.assign(data.accounts, account, chosen.id)) {
                            Account owner = ProxyAssignment.otherOwnerOf(
                                    data.accounts, chosen.id, account.id);
                            toast("Proxy " + chosen.name + " sudah dipakai "
                                    + (owner == null ? "akun lain" : owner.name)
                                    + "; satu proxy hanya untuk satu akun.");
                            return;
                        }
                    }
                    data.saveAccounts();
                    dialog.dismiss();
                    refreshChips();
                    refreshProxyList();
                    if (currentAccount != null
                            && account.id.equals(currentAccount.id)) {
                        applyRouteForCurrentAccount();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ---------------- menu utama & manajer proxy ----------------

    private void showMainMenu() {
        String[] items = {
                "Kelola proxy (" + data.proxyProfiles.size() + "/"
                        + AppData.MAX_PROXY_PROFILES + ")",
                "Cek IP keluar",
                "Riwayat unduhan",
                "Kunci aplikasi (PIN)",
                "Backup terenkripsi",
                "Restore backup",
                "Tentang aplikasi",
        };
        new AlertDialog.Builder(this)
                .setTitle("Menu")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: showProxyManager(); break;
                        case 1: showIpCheck(); break;
                        case 2: showDownloadHistory(); break;
                        case 3: showPinSettings(); break;
                        case 4: startBackup(); break;
                        case 5: startRestore(); break;
                        case 6: showAbout(); break;
                        default: break;
                    }
                })
                .show();
    }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle("Tentang MuseHub")
                .setMessage("Aplikasi tidak resmi untuk membuka beberapa akun Muse "
                        + "dalam profil WebView terpisah, dengan proxy "
                        + "VMess/VLESS/HTTP/SOCKS5 per akun. "
                        + "Tidak berafiliasi dengan Meta.\n\n"
                        + "Mesin proxy: Xray-core resmi (lisensi MPL-2.0), "
                        + (engine.engineAvailable()
                                ? "tersedia di APK ini."
                                : "BELUM tersedia di APK ini.")
                        + "\n\nPenyedia server proxy dapat melihat metadata koneksi "
                        + "(domain tujuan, waktu, volume); isi HTTPS tetap terenkripsi.")
                .setPositiveButton("Tutup", null)
                .show();
    }

    private void showProxyManager() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(12), dp(8), dp(12), dp(8));

        TextView info = label("Satu profil proxy hanya untuk satu akun; "
                + "akun tanpa pilihan berjalan Langsung."
                + "\nAuto-pindah saat proxy mati: " + (data.autoSwitch ? "aktif" : "nonaktif")
                + (engine.engineAvailable() ? ""
                        : "\nMesin Xray belum tersedia di APK ini "
                                + "(VMess/VLESS tidak bisa jalan; HTTP/SOCKS5 tetap bisa)."),
                13, colorMuted, false);
        layout.addView(info);

        ScrollView scroll = new ScrollView(this);
        proxyListLayout = new LinearLayout(this);
        proxyListLayout.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(proxyListLayout);
        layout.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(320)));
        refreshProxyList();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button addButton = smallButton("+ Tautan");
        addButton.setOnClickListener(v -> showAddProxy(false));
        actions.addView(addButton);
        Button bulkButton = smallButton("Impor massal");
        bulkButton.setOnClickListener(v -> showAddProxy(true));
        actions.addView(bulkButton);
        Button testButton = smallButton("Tes semua");
        testButton.setOnClickListener(v -> testAllProxies());
        actions.addView(testButton);
        Button sortButton = smallButton("Urut tercepat");
        sortButton.setOnClickListener(v -> {
            Collections.sort(data.proxyProfiles, (a, b) -> {
                long la = a.lastLatencyMs > 0 ? a.lastLatencyMs : Long.MAX_VALUE;
                long lb = b.lastLatencyMs > 0 ? b.lastLatencyMs : Long.MAX_VALUE;
                return Long.compare(la, lb);
            });
            data.saveProxyProfiles();
            refreshProxyList();
            toast("Profil diurutkan dari latensi tercepat.");
        });
        actions.addView(sortButton);
        layout.addView(actions);

        LinearLayout actions2 = new LinearLayout(this);
        actions2.setOrientation(LinearLayout.HORIZONTAL);
        Button autoButton = smallButton(data.autoSwitch
                ? "Auto-pindah: aktif" : "Auto-pindah: nonaktif");
        autoButton.setOnClickListener(v -> {
            data.autoSwitch = !data.autoSwitch;
            data.saveSettings();
            toast("Auto-pindah proxy " + (data.autoSwitch ? "diaktifkan" : "dimatikan"));
        });
        actions2.addView(autoButton);
        layout.addView(actions2);

        LinearLayout actions3 = new LinearLayout(this);
        actions3.setOrientation(LinearLayout.HORIZONTAL);
        Button fileButton = smallButton("Impor file .txt");
        fileButton.setOnClickListener(v -> showProxyFileImport());
        actions3.addView(fileButton);
        Button distributeButton = smallButton("Bagi rata ke akun");
        distributeButton.setOnClickListener(v -> showDistributeProxies());
        actions3.addView(distributeButton);
        layout.addView(actions3);

        LinearLayout actions4 = new LinearLayout(this);
        actions4.setOrientation(LinearLayout.HORIZONTAL);
        Button subscriptionButton = smallButton("Impor subscription");
        subscriptionButton.setOnClickListener(v -> showSubscriptionImport());
        actions4.addView(subscriptionButton);
        Button dedupeButton = smallButton("Hapus duplikat");
        dedupeButton.setOnClickListener(v -> showDedupeProxies());
        actions4.addView(dedupeButton);
        layout.addView(actions4);

        LinearLayout actions5 = new LinearLayout(this);
        actions5.setOrientation(LinearLayout.HORIZONTAL);
        selectModeButton = smallButton("Pilih");
        selectModeButton.setOnClickListener(v -> {
            proxySelectMode = !proxySelectMode;
            if (!proxySelectMode) selectedProfileIds.clear();
            refreshProxyList();
        });
        actions5.addView(selectModeButton);
        selectAllButton = smallButton("Pilih semua");
        selectAllButton.setOnClickListener(v -> {
            proxySelectMode = true;
            if (BulkDelete.allSelected(data.proxyProfiles, selectedProfileIds)) {
                selectedProfileIds.clear();
            } else {
                selectedProfileIds.clear();
                selectedProfileIds.addAll(
                        BulkDelete.selectAll(data.proxyProfiles));
            }
            refreshProxyList();
        });
        actions5.addView(selectAllButton);
        Button selectDeadButton = smallButton("Pilih yang mati");
        selectDeadButton.setOnClickListener(v -> {
            proxySelectMode = true;
            selectedProfileIds.clear();
            selectedProfileIds.addAll(
                    BulkDelete.selectDead(data.proxyProfiles));
            refreshProxyList();
            toast(selectedProfileIds.isEmpty()
                    ? "Tidak ada profil berindikator merah (tes terakhir gagal)."
                    : selectedProfileIds.size()
                            + " profil mati terpilih. Ketuk Hapus terpilih.");
        });
        actions5.addView(selectDeadButton);
        layout.addView(actions5);

        LinearLayout actions6 = new LinearLayout(this);
        actions6.setOrientation(LinearLayout.HORIZONTAL);
        deleteSelectedButton = smallButton("Hapus terpilih (0)");
        deleteSelectedButton.setOnClickListener(v -> showDeleteSelected());
        actions6.addView(deleteSelectedButton);
        layout.addView(actions6);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Proxy")
                .setView(layout)
                .setPositiveButton("Tutup", null)
                .create();
        dialog.setOnDismissListener(d -> {
            proxyListLayout = null;
            selectModeButton = null;
            selectAllButton = null;
            deleteSelectedButton = null;
            proxySelectMode = false;
            selectedProfileIds.clear();
        });
        dialog.show();
    }

    /**
     * Bangun ulang baris daftar proxy dengan indikator status berwarna
     * (titik + teks): hijau sukses+latensi, merah gagal+alasan singkat,
     * kuning belum/sedang dites. Dipanggil tiap ada hasil tes baru agar
     * indikator berubah per profil, bukan menunggu semua selesai.
     */
    private void refreshProxyList() {
        LinearLayout list = proxyListLayout;
        if (list == null) return;
        list.removeAllViews();
        if (data.proxyProfiles.isEmpty()) {
            list.addView(label("Belum ada profil proxy. Tambahkan tautan "
                    + "vmess://, vless://, http://, socks5://, atau baris "
                    + "host:port:username:password (mis. dari Webshare) — "
                    + "bisa juga impor dari file .txt atau subscription.",
                    13, colorMuted, false));
            updateSelectionUi();
            return;
        }
        for (ProxyProfile profile : data.proxyProfiles) {
            ProxyStatus status = statusOf(profile);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            if (proxySelectMode) {
                CheckBox checkBox = new CheckBox(this);
                checkBox.setChecked(selectedProfileIds.contains(profile.id));
                checkBox.setContentDescription("Pilih " + profile.name);
                checkBox.setOnCheckedChangeListener((button, checked) -> {
                    if (checked) selectedProfileIds.add(profile.id);
                    else selectedProfileIds.remove(profile.id);
                    updateSelectionUi();
                });
                row.addView(checkBox);
            }

            TextView dot = label("●", 16, status.colorArgb(), false);
            dot.setPadding(0, 0, dp(8), 0);
            dot.setContentDescription("Status: " + status.text);
            row.addView(dot);

            Account owner = ProxyAssignment.ownerOf(data.accounts, profile.id);
            StringBuilder text = new StringBuilder(profile.name);
            text.append("\n").append(profile.countryLabel());
            if (owner != null) text.append(" · dipakai ").append(owner.name);
            text.append("\n").append(status.text);
            if (!profile.exitIp.isEmpty()) {
                text.append(" · IP keluar ").append(profile.exitIp);
                if (!profile.exitIsp.isEmpty()) {
                    text.append(" · ").append(profile.exitIsp);
                }
            }
            TextView nameView = label(text.toString(), 14, colorText, false);
            nameView.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(nameView);

            if (proxySelectMode) {
                // ketuk baris untuk centang/lepas centang
                View.OnClickListener toggle = v -> {
                    if (selectedProfileIds.contains(profile.id)) {
                        selectedProfileIds.remove(profile.id);
                    } else {
                        selectedProfileIds.add(profile.id);
                    }
                    refreshProxyList();
                };
                row.setOnClickListener(toggle);
                nameView.setOnClickListener(toggle);
            } else {
                Account otherOwner = currentAccount == null ? owner
                        : ProxyAssignment.otherOwnerOf(
                                data.accounts, profile.id, currentAccount.id);
                boolean usedByCurrent = currentAccount != null
                        && profile.id.equals(currentAccount.proxyId);
                Button useButton = smallButton(usedByCurrent ? "Dipakai"
                        : otherOwner != null ? "🔒 " + otherOwner.name : "Pakai");
                useButton.setEnabled(!usedByCurrent && otherOwner == null
                        && currentAccount != null);
                useButton.setOnClickListener(v -> {
                    if (currentAccount != null
                            && ProxyAssignment.assign(
                                    data.accounts, currentAccount, profile.id)) {
                        data.saveAccounts();
                        applyRouteForCurrentAccount();
                        refreshChips();
                        refreshProxyList();
                        toast("Akun " + currentAccount.displayName() + " memakai proxy "
                                + profile.name + " (" + profile.countryLabel() + ")");
                    }
                });
                row.addView(useButton);

                Button moreButton = smallButton("…");
                moreButton.setOnClickListener(v -> showProxyProfileMenu(profile));
                row.addView(moreButton);

                // ketuk lama: masuk mode pilih dengan profil ini tercentang
                row.setOnLongClickListener(v -> {
                    proxySelectMode = true;
                    selectedProfileIds.add(profile.id);
                    refreshProxyList();
                    return true;
                });
            }
            list.addView(row);
        }
        updateSelectionUi();
    }

    /** Label/keaktifan tombol mode pilih mengikuti seleksi saat ini. */
    private void updateSelectionUi() {
        if (selectModeButton != null) {
            selectModeButton.setText(proxySelectMode ? "Selesai pilih" : "Pilih");
        }
        if (selectAllButton != null) {
            selectAllButton.setText(BulkDelete.allSelected(
                    data.proxyProfiles, selectedProfileIds)
                    ? "Batal pilih" : "Pilih semua");
        }
        if (deleteSelectedButton != null) {
            deleteSelectedButton.setText(
                    "Hapus terpilih (" + selectedProfileIds.size() + ")");
            deleteSelectedButton.setEnabled(!selectedProfileIds.isEmpty());
        }
    }

    /** Konfirmasi lalu hapus semua profil tercentang sekaligus. */
    private void showDeleteSelected() {
        if (selectedProfileIds.isEmpty()) {
            toast("Belum ada profil yang dipilih.");
            return;
        }
        List<ProxyProfile> chosen = new ArrayList<>();
        for (ProxyProfile profile : data.proxyProfiles) {
            if (selectedProfileIds.contains(profile.id)) chosen.add(profile);
        }
        StringBuilder names = new StringBuilder();
        for (ProxyProfile profile : chosen) {
            ProxyStatus status = statusOf(profile);
            names.append(status.dot()).append(' ').append(profile.name)
                    .append(" — ").append(status.text).append('\n');
        }
        new AlertDialog.Builder(this)
                .setTitle("Hapus " + chosen.size() + " profil proxy?")
                .setMessage(names.toString().trim()
                        + "\n\nAkun yang memakai profil terhapus menjadi "
                        + "Langsung (tanpa proxy) sampai dipilihkan proxy lain.")
                .setPositiveButton("Hapus " + chosen.size() + " profil",
                        (dialog, which) -> {
                            BulkDelete.Result result = BulkDelete.deleteSelected(
                                    data.proxyProfiles, data.accounts,
                                    data.defaultProxyId, AppData.DIRECT,
                                    new HashSet<>(selectedProfileIds));
                            for (ProxyProfile removed : result.removed) {
                                engine.stop(removed.id);
                            }
                            if (!result.newDefaultProxyId.equals(data.defaultProxyId)) {
                                data.defaultProxyId = result.newDefaultProxyId;
                                data.saveSettings();
                            }
                            data.saveAccounts();
                            data.saveProxyProfiles();
                            selectedProfileIds.clear();
                            proxySelectMode = false;
                            refreshProxyList();
                            refreshChips();
                            // rute aktif diperbarui bila profil aktif terhapus
                            applyRouteForCurrentAccount();
                            toast(result.removed.size() + " profil proxy dihapus. "
                                    + "Sisa " + data.proxyProfiles.size() + " profil.");
                        })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showProxyProfileMenu(ProxyProfile profile) {
        String[] items = {
                "Tes latensi, IP & negara",
                "Ganti nama",
                "Hapus profil",
        };
        new AlertDialog.Builder(this)
                .setTitle(profile.name)
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: testOneProxy(profile, true); break;
                        case 1: {
                            EditText input = dialogInput("Nama profil");
                            input.setText(profile.name);
                            new AlertDialog.Builder(this)
                                    .setTitle("Ganti nama profil")
                                    .setView(input)
                                    .setPositiveButton("Simpan", (d, w) -> {
                                        String name = input.getText().toString().trim();
                                        if (!name.isEmpty()) {
                                            profile.name = name;
                                            data.saveProxyProfiles();
                                            refreshChips();
                                        }
                                    })
                                    .setNegativeButton("Batal", null)
                                    .show();
                            break;
                        }
                        case 2:
                            engine.stop(profile.id);
                            data.proxyProfiles.remove(profile);
                            if (profile.id.equals(data.defaultProxyId)) {
                                data.defaultProxyId = AppData.DIRECT;
                                data.saveSettings();
                            }
                            for (Account account : data.accounts) {
                                if (profile.id.equals(account.proxyId)) {
                                    account.proxyId = AppData.DIRECT;
                                }
                            }
                            data.saveAccounts();
                            data.saveProxyProfiles();
                            applyRouteForCurrentAccount();
                            refreshChips();
                            toast("Profil proxy dihapus.");
                            break;
                        default: break;
                    }
                })
                .show();
    }

    /** Pilihan protokol untuk baris host:port:username:password. */
    private RadioGroup fourColumnProtocolChooser() {
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton http = new RadioButton(this);
        http.setId(View.generateViewId());
        http.setText("HTTP");
        http.setTextColor(colorText);
        RadioButton socks = new RadioButton(this);
        socks.setId(View.generateViewId());
        socks.setText("SOCKS5");
        socks.setTextColor(colorText);
        group.addView(http);
        group.addView(socks);
        group.check(http.getId());
        group.setTag(socks.getId());
        return group;
    }

    private String chosenFourColumnProtocol(RadioGroup group) {
        Object socksId = group.getTag();
        return socksId instanceof Integer
                && group.getCheckedRadioButtonId() == (Integer) socksId
                ? "socks5" : "http";
    }

    private void showAddProxy(boolean bulk) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(8), dp(16), dp(8));
        EditText input = new EditText(this);
        input.setHint(bulk
                ? "Tempel banyak proxy, satu per baris. Campuran vmess://, "
                        + "vless://, http://, socks5://, dan "
                        + "host:port:username:password boleh."
                : "vmess://… / vless://… / http://user:pass@host:port / "
                        + "socks5://user:pass@host:port / "
                        + "host:port:username:password");
        input.setMinLines(bulk ? 6 : 3);
        input.setGravity(Gravity.TOP);
        layout.addView(input);
        layout.addView(label("Baris host:port:username:password memakai protokol:",
                13, colorMuted, false));
        RadioGroup protocolGroup = fourColumnProtocolChooser();
        layout.addView(protocolGroup);
        layout.addView(label("Pilih sesuai keterangan penyedia (daftar Webshare "
                + "umumnya HTTP). Kata sandi tidak ditampilkan dan tersimpan "
                + "terenkripsi.", 12, colorMuted, false));
        new AlertDialog.Builder(this)
                .setTitle(bulk ? "Impor massal proxy" : "Tambah profil proxy")
                .setView(layout)
                .setPositiveButton(bulk ? "Impor" : "Tambah", (dialog, which) -> {
                    List<String> links = bulk
                            ? ProxyLinkParser.splitBulkLinks(input.getText().toString())
                            : Collections.singletonList(input.getText().toString().trim());
                    if (links.isEmpty() || (links.size() == 1 && links.get(0).isEmpty())) {
                        toast("Tidak ada proxy yang dikenali dari teks itu.");
                        return;
                    }
                    importProxyLinks(links, chosenFourColumnProtocol(protocolGroup));
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showProxyFileImport() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(8), dp(16), dp(8));
        layout.addView(label("Pilih file .txt berisi satu proxy per baris "
                + "(mis. daftar unduhan Webshare). Campuran vmess/vless/http/"
                + "socks5 dan host:port:username:password diterima.",
                13, colorText, false));
        layout.addView(label("Baris host:port:username:password memakai protokol:",
                13, colorMuted, false));
        RadioGroup protocolGroup = fourColumnProtocolChooser();
        layout.addView(protocolGroup);
        new AlertDialog.Builder(this)
                .setTitle("Impor proxy dari file")
                .setView(layout)
                .setPositiveButton("Pilih file .txt", (dialog, which) -> {
                    pendingImportProtocol = chosenFourColumnProtocol(protocolGroup);
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES,
                            new String[]{"text/plain", "text/*"});
                    startActivityForResult(intent, REQ_PROXY_IMPORT);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void readProxyImportFile(Uri uri, String fourColumnProtocol) {
        executor.execute(() -> {
            String fileText;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IllegalStateException("File tidak bisa dibuka");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 1024 * 1024) {
                        throw new IllegalStateException(
                                "File terlalu besar (maks 1 MB).");
                    }
                }
                fileText = out.toString("UTF-8");
            } catch (Exception e) {
                handler.post(() -> toast("Impor file gagal: " + e.getMessage()));
                return;
            }
            List<String> links = ProxyLinkParser.splitBulkLinks(fileText);
            handler.post(() -> {
                if (links.isEmpty()) {
                    new AlertDialog.Builder(this)
                            .setTitle("Hasil impor file")
                            .setMessage("Tidak ada baris proxy yang dikenali di "
                                    + "file itu. Format per baris: "
                                    + "host:port:username:password, atau tautan "
                                    + "vmess/vless/http/socks5.")
                            .setPositiveButton("OK", null)
                            .show();
                } else {
                    importProxyLinks(links, fourColumnProtocol);
                }
            });
        });
    }

    private void showDistributeProxies() {
        if (data.proxyProfiles.isEmpty()) {
            toast("Belum ada profil proxy. Impor dulu, misalnya dari file .txt.");
            return;
        }
        if (data.accounts.isEmpty()) {
            toast("Belum ada akun. Tambahkan akun dulu.");
            return;
        }
        // Hanya profil yang belum dipakai, hanya ke akun yang belum
        // punya pilihan proxy. Penugasan lama tidak ditimpa dan satu
        // profil tidak pernah dibagikan ke dua akun.
        java.util.Map<String, String> plan =
                ProxyAssignment.planDistribute(data.accounts, data.proxyProfiles);
        if (plan.isEmpty()) {
            toast("Tidak ada yang bisa dibagikan: semua profil sudah "
                    + "dipakai akun lain, atau semua akun sudah punya "
                    + "pilihan proxy/Langsung sendiri.");
            return;
        }
        StringBuilder mapping = new StringBuilder();
        for (Account account : data.accounts) {
            String profileId = plan.get(account.id);
            if (profileId == null) continue;
            ProxyProfile profile = data.profileById(profileId);
            if (profile != null) {
                mapping.append("• ").append(account.name)
                        .append(" → ").append(profile.name)
                        .append(" (").append(profile.countryLabel()).append(")\n");
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Bagi rata ke akun")
                .setMessage(plan.size() + " profil yang belum dipakai akan "
                        + "ditetapkan ke akun yang belum punya proxy, satu "
                        + "proxy per akun:\n\n" + mapping.toString().trim()
                        + "\n\nPenugasan proxy yang sudah ada tidak diubah.")
                .setPositiveButton("Bagi rata", (dialog, which) -> {
                    int applied = ProxyAssignment.applyDistribute(
                            data.accounts, data.proxyProfiles);
                    data.saveAccounts();
                    applyRouteForCurrentAccount();
                    refreshChips();
                    refreshProxyList();
                    new AlertDialog.Builder(this)
                            .setTitle("Proxy terbagi")
                            .setMessage(applied + " akun mendapat proxy sendiri:\n\n"
                                    + mapping.toString().trim()
                                    + "\n\nLanjut: Tes semua di menu Proxy "
                                    + "(sekalian mengisi info negara), lalu "
                                    + "Cek IP untuk memastikan IP keluar tiap akun.")
                            .setPositiveButton("OK", null)
                            .show();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    /**
     * Impor subscription: unduh URL https sekali, dekode base64/teks
     * biasa, lalu impor tautannya. URL tidak disimpan, tidak di-log, dan
     * tidak ditampilkan lagi (biasanya mengandung token). Unduhan
     * dilakukan langsung tanpa proxy agar token tidak terlihat penyedia
     * proxy yang sedang aktif.
     */
    private void showSubscriptionImport() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(8), dp(16), dp(8));
        EditText input = new EditText(this);
        input.setHint("https://… (URL subscription dari penyedia)");
        input.setMinLines(2);
        input.setGravity(Gravity.TOP);
        layout.addView(input);
        layout.addView(label("Isi subscription (base64 atau teks biasa) akan "
                + "diunduh sekali lalu tautan vmess/vless/http/socks5 di "
                + "dalamnya diimpor (duplikat dilewati, maks "
                + AppData.MAX_PROXY_PROFILES + " profil). URL tidak "
                + "disimpan dan tidak ditampilkan lagi. Hanya https.",
                12, colorMuted, false));
        new AlertDialog.Builder(this)
                .setTitle("Impor subscription")
                .setView(layout)
                .setPositiveButton("Unduh & impor", (dialog, which) -> {
                    String url = input.getText().toString().trim();
                    input.setText("");
                    if (!SubscriptionDecoder.isHttpsUrl(url)) {
                        toast("URL subscription harus https yang valid.");
                        return;
                    }
                    downloadSubscription(url);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void downloadSubscription(String url) {
        toast("Mengunduh subscription…");
        executor.execute(() -> {
            String content;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url)
                        .openConnection(Proxy.NO_PROXY);
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(15_000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "MuseHub/1.8");
                int code = conn.getResponseCode();
                if (code / 100 != 2) {
                    throw new IllegalStateException(
                            "server subscription membalas HTTP " + code);
                }
                try (InputStream in = conn.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        out.write(buf, 0, n);
                        if (out.size() > 1024 * 1024) {
                            throw new IllegalStateException(
                                    "isi subscription terlalu besar (maks 1 MB)");
                        }
                    }
                    content = out.toString("UTF-8");
                }
            } catch (Exception e) {
                // Pesan error tidak boleh memuat URL subscription.
                String message = e.getMessage();
                handler.post(() -> toast("Impor subscription gagal: "
                        + (message == null || message.contains("http")
                                ? "tidak bisa mengunduh dari server subscription"
                                : message)));
                return;
            } finally {
                if (conn != null) conn.disconnect();
            }
            List<String> links = SubscriptionDecoder.extractLinks(content);
            handler.post(() -> {
                if (links.isEmpty()) {
                    new AlertDialog.Builder(this)
                            .setTitle("Hasil impor subscription")
                            .setMessage("Tidak ada tautan proxy yang dikenali "
                                    + "di isi subscription itu. Format yang "
                                    + "didukung: base64 atau teks biasa berisi "
                                    + "tautan vmess://, vless://, http://, "
                                    + "atau socks5:// per baris.")
                            .setPositiveButton("OK", null)
                            .show();
                } else {
                    importProxyLinks(links, ProxyLinkParser.DEFAULT_FOUR_COLUMN_PROTOCOL);
                }
            });
        });
    }

    /**
     * Hapus profil duplikat address:port yang sama (mis. daftar yang sama
     * terimpor sebagai HTTP dan SOCKS5), simpan yang pertama. Akun/default
     * yang menunjuk profil terhapus dipetakan ke profil yang dipertahankan.
     */
    private void showDedupeProxies() {
        ProxyDedupe.Result result = ProxyDedupe.dedupeByAddressPort(data.proxyProfiles);
        if (result.removed.isEmpty()) {
            toast("Tidak ada profil duplikat (address:port sama).");
            return;
        }
        StringBuilder names = new StringBuilder();
        for (ProxyProfile removed : result.removed) {
            names.append("• ").append(removed.name).append('\n');
        }
        new AlertDialog.Builder(this)
                .setTitle("Hapus duplikat")
                .setMessage(result.removed.size()
                        + " profil dengan address:port yang sama akan dihapus "
                        + "(yang pertama dipertahankan):\n\n"
                        + names.toString().trim()
                        + "\n\nAkun yang memakai profil terhapus dialihkan ke "
                        + "profil yang dipertahankan.")
                .setPositiveButton("Hapus duplikat", (dialog, which) -> {
                    for (ProxyProfile removed : result.removed) {
                        engine.stop(removed.id);
                    }
                    data.proxyProfiles.clear();
                    data.proxyProfiles.addAll(result.kept);
                    String remappedDefault = result.remap.get(data.defaultProxyId);
                    if (remappedDefault != null) {
                        data.defaultProxyId = remappedDefault;
                        data.saveSettings();
                    }
                    for (Account account : data.accounts) {
                        String remapped = result.remap.get(account.proxyId);
                        if (remapped != null) account.proxyId = remapped;
                    }
                    // Penggabungan duplikat tidak boleh membuat dua akun
                    // berbagi profil yang dipertahankan.
                    java.util.Set<String> seenOwners = new HashSet<>();
                    for (Account account : data.accounts) {
                        if (account.proxyId == null || account.proxyId.isEmpty()
                                || AppData.DIRECT.equals(account.proxyId)) {
                            continue;
                        }
                        if (!seenOwners.add(account.proxyId)) {
                            account.proxyId = AppData.DIRECT;
                        }
                    }
                    data.saveAccounts();
                    data.saveProxyProfiles();
                    refreshProxyList();
                    applyRouteForCurrentAccount();
                    refreshChips();
                    toast(result.removed.size() + " profil duplikat dihapus. "
                            + "Sisa " + data.proxyProfiles.size() + " profil.");
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void importProxyLinks(List<String> links, String fourColumnProtocol) {
        int added = 0;
        int duplicates = 0;
        List<String> errors = new ArrayList<>();
        for (String link : links) {
            if (link.isEmpty()) continue;
            if (data.proxyProfiles.size() >= AppData.MAX_PROXY_PROFILES) {
                errors.add("Batas " + AppData.MAX_PROXY_PROFILES
                        + " profil tercapai; sisa proxy dilewati.");
                break;
            }
            try {
                com.mfxnan.musemulti.proxy.ProxyConfig parsed =
                        ProxyLinkParser.parse(link, fourColumnProtocol);
                String canonical = ProxyLinkParser.canonicalLink(parsed, link);
                boolean duplicate = false;
                for (ProxyProfile existing : data.proxyProfiles) {
                    if (existing.link.equals(canonical)) { duplicate = true; break; }
                    try {
                        com.mfxnan.musemulti.proxy.ProxyConfig existingParsed =
                                ProxyLinkParser.parse(existing.link, fourColumnProtocol);
                        if (ProxyLinkParser.canonicalLink(existingParsed, existing.link)
                                .equals(canonical)) {
                            duplicate = true;
                            break;
                        }
                    } catch (ProxyLinkParser.ParseException ignored) {
                        // Profil lama yang rusak tidak menghalangi impor.
                    }
                }
                if (duplicate) { duplicates++; continue; }
                ProxyProfile profile = new ProxyProfile();
                profile.name = parsed.name;
                profile.link = canonical;
                data.proxyProfiles.add(profile);
                added++;
            } catch (ProxyLinkParser.ParseException e) {
                errors.add(e.getMessage());
            }
        }
        data.saveProxyProfiles();
        refreshChips();
        refreshProxyList();
        StringBuilder message = new StringBuilder();
        message.append(added).append(" profil ditambahkan");
        if (duplicates > 0) message.append(", ").append(duplicates).append(" duplikat dilewati");
        message.append('.');
        for (String error : errors) message.append("\n• ").append(error);
        new AlertDialog.Builder(this)
                .setTitle("Hasil impor")
                .setMessage(message.toString())
                .setPositiveButton("OK", null)
                .show();
    }

    private void testOneProxy(ProxyProfile profile, boolean showResult) {
        toast("Menguji " + profile.name + "…");
        setTesting(profile, true);
        executor.execute(() -> {
            ProxyTestResult test = engine.testProfile(profile);
            setTesting(profile, false);
            recordTestResult(profile, test);
            String exitInfo = "";
            if (test.success) {
                // Info negara/IP keluar diambil lewat profil ini sendiri
                // (HTTP/SOCKS5 langsung, VMess/VLESS lewat Xray-nya).
                ProxyEngine.IpInfo info = fetchAndStoreExitInfo(profile);
                exitInfo = info.isKnown() ? info.describe() : "";
            }
            data.saveProxyProfiles();
            String result = test.success
                    ? profile.name + ": " + test.latencyMs + " ms"
                            + "\nNegara: " + profile.countryLabel()
                            + (exitInfo.isEmpty() ? "" : "\nIP keluar: " + exitInfo)
                    : profile.name + ": gagal — " + test.reason;
            handler.post(() -> {
                if (showResult) {
                    new AlertDialog.Builder(this)
                            .setTitle("Hasil tes proxy")
                            .setMessage(result)
                            .setPositiveButton("OK", null)
                            .show();
                }
                refreshChips();
            });
        });
    }

    /**
     * Tes semua profil dengan konkurensi terbatas (5 paralel) dan dialog
     * progres, supaya daftar panjang tidak menunggu timeout satu per satu.
     * Hasil akhir ditampilkan urut daftar, lengkap dengan alasan gagal.
     */
    private void testAllProxies() {
        if (data.proxyProfiles.isEmpty()) {
            toast("Belum ada profil proxy untuk dites.");
            return;
        }
        List<ProxyProfile> profiles = new ArrayList<>(data.proxyProfiles);
        int total = profiles.size();
        TextView progressView = label("Menguji 0/" + total + " profil…",
                14, colorText, false);
        progressView.setPadding(dp(20), dp(12), dp(20), dp(12));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Tes semua proxy")
                .setView(progressView)
                .setCancelable(false)
                .setPositiveButton("OK", null)
                .create();
        dialog.setOnShowListener(d -> dialog
                .getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false));
        dialog.show();

        String[] lines = new String[total];
        AtomicInteger done = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(total);
        ExecutorService pool = Executors.newFixedThreadPool(5);
        for (int i = 0; i < total; i++) {
            final int index = i;
            ProxyProfile profile = profiles.get(i);
            pool.execute(() -> {
                setTesting(profile, true);
                ProxyTestResult test;
                try {
                    test = engine.testProfile(profile);
                } catch (Exception e) {
                    test = ProxyTestResult.fail("kesalahan internal saat tes: "
                            + e.getClass().getSimpleName());
                }
                setTesting(profile, false);
                recordTestResult(profile, test);
                if (test.success) fetchAndStoreExitInfo(profile);
                ProxyStatus status = statusOf(profile);
                lines[index] = status.dot() + " " + profile.name + " ("
                        + profile.countryLabel() + "): " + test.describe();
                int finished = done.incrementAndGet();
                handler.post(() -> progressView.setText(
                        "Menguji " + finished + "/" + total + " profil…"));
                latch.countDown();
            });
        }
        executor.execute(() -> {
            try {
                latch.await();
            } catch (InterruptedException ignored) {
            }
            pool.shutdown();
            data.saveProxyProfiles();
            StringBuilder report = new StringBuilder();
            for (String line : lines) {
                if (line != null) report.append(line).append('\n');
            }
            handler.post(() -> {
                dialog.setTitle("Hasil tes semua proxy");
                progressView.setText(report.toString().trim());
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                refreshChips();
            });
        });
    }

    private void showIpCheck() {
        toast("Mengecek IP…");
        executor.execute(() -> {
            ProxyEngine.IpInfo viaRoute = engine.checkIp(localProxy.port());
            ProxyEngine.IpInfo direct = engine.checkIp(-1);
            ProxyProfile profile = data.effectiveProfile(currentAccount);
            if (profile != null && viaRoute.isKnown()) {
                profile.applyExitInfo(viaRoute);
                data.saveProxyProfiles();
                handler.post(this::refreshProxyList);
            }
            String routeLabel = profile == null ? "Langsung"
                    : profile.name + " (" + profile.countryLabel() + ")";
            StringBuilder message = new StringBuilder();
            message.append("Rute akun ini: ").append(routeLabel).append('\n');
            message.append("IP yang terlihat situs: ")
                    .append(viaRoute.ip.isEmpty() ? "(gagal dicek)" : viaRoute.describe());
            message.append("\nIP asli koneksi HP: ")
                    .append(direct.ip.isEmpty() ? "(gagal dicek)" : direct.describe());
            if (profile != null && !viaRoute.ip.isEmpty()
                    && viaRoute.ip.equals(direct.ip)) {
                message.append("\n\nPERINGATAN: IP lewat proxy sama dengan IP asli. "
                        + "Proxy mungkin tidak benar-benar meneruskan lalu lintas.");
            }
            handler.post(() -> new AlertDialog.Builder(this)
                    .setTitle("Cek IP")
                    .setMessage(message.toString())
                    .setPositiveButton("OK", null)
                    .show());
        });
    }

    // ---------------- kunci PIN ----------------

    private EditText pinInput(String hint) {
        EditText input = dialogInput(hint);
        input.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        return input;
    }

    private void showPinGate(Runnable onUnlocked) {
        EditText input = pinInput("PIN aplikasi");
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("MuseHub terkunci")
                .setMessage("Masukkan PIN untuk membuka daftar akun.")
                .setView(input)
                .setCancelable(false)
                .setPositiveButton("Buka", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (BackupCrypto.verifyPin(input.getText().toString(), data.pinHash)) {
                        dialog.dismiss();
                        onUnlocked.run();
                    } else {
                        input.setError("PIN salah");
                    }
                }));
        dialog.show();
    }

    private void showPinSettings() {
        if (data.pinHash.isEmpty()) {
            LinearLayout layout = new LinearLayout(this);
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setPadding(dp(16), dp(8), dp(16), dp(8));
            EditText first = pinInput("PIN baru (min. 4 digit)");
            EditText second = pinInput("Ulangi PIN");
            layout.addView(first);
            layout.addView(second);
            new AlertDialog.Builder(this)
                    .setTitle("Aktifkan kunci PIN")
                    .setMessage("PIN diminta setiap aplikasi dibuka. "
                            + "PIN yang lupa tidak bisa dipulihkan dari aplikasi.")
                    .setView(layout)
                    .setPositiveButton("Aktifkan", (dialog, which) -> {
                        String pin = first.getText().toString();
                        if (pin.length() < 4) {
                            toast("PIN minimal 4 digit.");
                            return;
                        }
                        if (!pin.equals(second.getText().toString())) {
                            toast("PIN ulangan tidak sama.");
                            return;
                        }
                        data.pinHash = BackupCrypto.hashPin(pin);
                        data.saveSettings();
                        toast("Kunci PIN aktif.");
                    })
                    .setNegativeButton("Batal", null)
                    .show();
        } else {
            String[] items = {"Ganti PIN", "Matikan kunci PIN"};
            new AlertDialog.Builder(this)
                    .setTitle("Kunci aplikasi aktif")
                    .setItems(items, (dialog, which) -> {
                        EditText current = pinInput("PIN saat ini");
                        new AlertDialog.Builder(this)
                                .setTitle(which == 0 ? "Ganti PIN" : "Matikan kunci PIN")
                                .setView(current)
                                .setPositiveButton("Lanjut", (d, w) -> {
                                    if (!BackupCrypto.verifyPin(
                                            current.getText().toString(), data.pinHash)) {
                                        toast("PIN saat ini salah.");
                                        return;
                                    }
                                    if (which == 1) {
                                        data.pinHash = "";
                                        data.saveSettings();
                                        toast("Kunci PIN dimatikan.");
                                    } else {
                                        data.pinHash = "";
                                        data.saveSettings();
                                        showPinSettings();
                                    }
                                })
                                .setNegativeButton("Batal", null)
                                .show();
                    })
                    .show();
        }
    }

    // ---------------- backup / restore ----------------

    private void startBackup() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(8), dp(16), dp(8));
        EditText first = dialogInput("Kata sandi backup");
        first.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText second = dialogInput("Ulangi kata sandi");
        second.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        layout.addView(first);
        layout.addView(second);
        new AlertDialog.Builder(this)
                .setTitle("Backup terenkripsi")
                .setMessage("Berisi daftar akun dan profil proxy. Cookie sesi login "
                        + "TIDAK ikut, jadi setelah restore tiap akun perlu login lagi.")
                .setView(layout)
                .setPositiveButton("Pilih lokasi file", (dialog, which) -> {
                    String password = first.getText().toString();
                    if (password.length() < 6) {
                        toast("Kata sandi minimal 6 karakter.");
                        return;
                    }
                    if (!password.equals(second.getText().toString())) {
                        toast("Kata sandi ulangan tidak sama.");
                        return;
                    }
                    pendingBackupPassword = password;
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("application/octet-stream");
                    intent.putExtra(Intent.EXTRA_TITLE, "musehub-backup.json");
                    startActivityForResult(intent, REQ_BACKUP_CREATE);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void startRestore() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_RESTORE_OPEN);
    }

    private void writeBackup(Uri uri, String password) {
        executor.execute(() -> {
            try {
                String encrypted = BackupCrypto.encrypt(
                        data.exportJson(), password.toCharArray());
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new IllegalStateException("File tidak bisa dibuka");
                    out.write(encrypted.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                handler.post(() -> toast("Backup tersimpan."));
            } catch (Exception e) {
                handler.post(() -> toast("Backup gagal: " + e.getMessage()));
            }
        });
    }

    private void readRestore(Uri uri) {
        executor.execute(() -> {
            String fileText;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IllegalStateException("File tidak bisa dibuka");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
                fileText = out.toString("UTF-8");
            } catch (Exception e) {
                handler.post(() -> toast("Restore gagal membaca file: " + e.getMessage()));
                return;
            }
            handler.post(() -> {
                EditText input = dialogInput("Kata sandi backup");
                input.setInputType(InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                new AlertDialog.Builder(this)
                        .setTitle("Restore backup")
                        .setMessage("Akun dan profil proxy dari backup akan ditambahkan. "
                                + "Sesi login tidak ikut; akun hasil restore perlu login lagi.")
                        .setView(input)
                        .setPositiveButton("Restore", (dialog, which) -> {
                            String password = input.getText().toString();
                            executor.execute(() -> {
                                try {
                                    String json = BackupCrypto.decrypt(
                                            fileText, password.toCharArray());
                                    int[] counts = data.importJson(json);
                                    handler.post(() -> {
                                        refreshChips();
                                        toast("Restore selesai: " + counts[0]
                                                + " akun, " + counts[1]
                                                + " profil proxy ditambahkan.");
                                    });
                                } catch (Exception e) {
                                    handler.post(() -> toast("Restore gagal: "
                                            + e.getMessage()));
                                }
                            });
                        })
                        .setNegativeButton("Batal", null)
                        .show();
            });
        });
    }

    // ---------------- unduhan ----------------

    private final DownloadListener downloadListener = (url, userAgent, contentDisposition,
                                                       mimeType, contentLength) -> {
        String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
        if (url != null && url.startsWith("blob:")) {
            downloadBlob(url, fileName, mimeType);
        } else if (url != null && url.startsWith("data:")) {
            downloadDataUrl(url, fileName, mimeType);
        } else {
            downloadHttp(url, fileName, mimeType);
        }
    };

    private void downloadBlob(String blobUrl, String fileName, String mimeType) {
        WebView target = webView;
        if (target == null) {
            toast("Tidak ada halaman akun yang terbuka.");
            return;
        }
        String safeName = fileName == null || fileName.isEmpty()
                ? "unduhan-" + System.currentTimeMillis() : fileName;
        String js = "(async()=>{try{"
                + "const r=await fetch(" + jsString(blobUrl) + ");"
                + "const buf=new Uint8Array(await r.arrayBuffer());"
                + "MuseMultiSave.begin(" + jsString(safeName) + ","
                + jsString(mimeType == null ? "" : mimeType) + ");"
                + "const CH=262144;"
                + "for(let i=0;i<buf.length;i+=CH){"
                + "let s='';const part=buf.subarray(i,i+CH);"
                + "for(let j=0;j<part.length;j+=8192){"
                + "s+=String.fromCharCode.apply(null,part.subarray(j,j+8192));}"
                + "MuseMultiSave.chunk(btoa(s));}"
                + "MuseMultiSave.end();"
                + "}catch(e){MuseMultiSave.fail(String(e));}})();";
        target.evaluateJavascript(js, null);
        toast("Mengunduh " + safeName + "…");
    }

    private void downloadDataUrl(String dataUrl, String fileName, String mimeType) {
        executor.execute(() -> {
            try {
                int comma = dataUrl.indexOf(',');
                String meta = dataUrl.substring(0, comma);
                String payload = dataUrl.substring(comma + 1);
                byte[] bytes = meta.contains("base64")
                        ? Base64.getDecoder().decode(payload)
                        : java.net.URLDecoder.decode(payload, "UTF-8")
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                saveDownload(new ByteArrayInputStream(bytes), fileName, mimeType);
            } catch (Exception e) {
                handler.post(() -> toast("Unduhan gagal: " + e.getMessage()));
            }
        });
    }

    private void downloadHttp(String url, String fileName, String mimeType) {
        if (localProxy.route().proxyDead) {
            toast("Proxy tidak tersedia; unduhan ditahan agar IP asli tidak bocor.");
            return;
        }
        toast("Mengunduh " + fileName + "…");
        String userAgent = webView != null
                ? webView.getSettings().getUserAgentString() : "MuseHub/1.8";
        CookieManager profileCookies = currentProfile != null
                ? currentProfile.getCookieManager()
                : CookieManager.getInstance();
        executor.execute(() -> {
            HttpURLConnection conn = null;
            try {
                // Semua rute proxy (Xray maupun upstream HTTP/SOCKS5
                // langsung) lewat proxy lokal; hanya mode Langsung
                // eksplisit yang tanpa proxy.
                Proxy proxy = localProxy.route().usesProxy()
                        ? new Proxy(Proxy.Type.HTTP,
                                new InetSocketAddress("127.0.0.1", localProxy.port()))
                        : Proxy.NO_PROXY;
                conn = (HttpURLConnection) new URL(url).openConnection(proxy);
                conn.setConnectTimeout(20_000);
                conn.setReadTimeout(60_000);
                String cookies = profileCookies.getCookie(url);
                if (cookies != null) conn.setRequestProperty("Cookie", cookies);
                conn.setRequestProperty("User-Agent", userAgent);
                int code = conn.getResponseCode();
                if (code / 100 != 2) throw new IllegalStateException("HTTP " + code);
                String type = conn.getContentType();
                saveDownload(conn.getInputStream(), fileName,
                        type != null ? type : mimeType);
            } catch (Exception e) {
                handler.post(() -> toast("Unduhan gagal: " + e.getMessage()));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private void saveDownload(InputStream input, String fileName, String mimeType) {
        try {
            Uri uri = DownloadSaver.save(this, input, fileName, mimeType);
            String savedName = DownloadSaver.sanitizeFileName(fileName);
            Map<String, Object> entry = Json.obj(
                    "name", savedName,
                    "uri", uri.toString(),
                    "mime", DownloadSaver.guessMime(savedName, mimeType),
                    "time", System.currentTimeMillis());
            data.downloadHistory.add(0, entry);
            while (data.downloadHistory.size() > 100) {
                data.downloadHistory.remove(data.downloadHistory.size() - 1);
            }
            data.saveDownloadHistory();
            String where = DownloadSaver.isImage(DownloadSaver.guessMime(savedName, mimeType))
                    ? "Galeri album MuseHub"
                    : DownloadSaver.isVideo(DownloadSaver.guessMime(savedName, mimeType))
                            ? "Galeri album MuseHub" : "Download/MuseHub";
            handler.post(() -> toast("Tersimpan di " + where + ": " + savedName));
        } catch (Exception e) {
            handler.post(() -> toast("Gagal menyimpan: " + e.getMessage()));
        }
    }

    /** Jembatan JS untuk unduhan blob per potongan base64. */
    public final class SaveBridge {
        private ByteArrayOutputStream buffer;
        private String fileName = "";
        private String mimeType = "";

        @JavascriptInterface
        public synchronized void begin(String name, String mime) {
            buffer = new ByteArrayOutputStream();
            fileName = name;
            mimeType = mime;
        }

        @JavascriptInterface
        public synchronized void chunk(String base64) {
            if (buffer == null) return;
            try {
                byte[] bytes = Base64.getDecoder().decode(base64);
                buffer.write(bytes, 0, bytes.length);
            } catch (IllegalArgumentException ignored) {
            }
        }

        @JavascriptInterface
        public synchronized void end() {
            if (buffer == null) return;
            byte[] bytes = buffer.toByteArray();
            buffer = null;
            String name = fileName;
            String mime = mimeType;
            executor.execute(() -> saveDownload(new ByteArrayInputStream(bytes), name, mime));
        }

        @JavascriptInterface
        public void fail(String message) {
            handler.post(() -> toast("Unduhan blob gagal: " + message));
        }
    }

    private void handleLongPress() {
        WebView target = webView;
        if (target == null) return;
        float density = getResources().getDisplayMetrics().density;
        int cssX = Math.round(lastTouchX / density);
        int cssY = Math.round(lastTouchY / density);
        String js = "(()=>{const els=document.elementsFromPoint(" + cssX + "," + cssY + ");"
                + "for(const el of els){"
                + "if(el.tagName==='IMG'&&(el.currentSrc||el.src))"
                + "return JSON.stringify({kind:'image',url:el.currentSrc||el.src});"
                + "if(el.tagName==='VIDEO'&&(el.currentSrc||el.src))"
                + "return JSON.stringify({kind:'video',url:el.currentSrc||el.src});"
                + "const img=el.querySelector&&el.querySelector('img');"
                + "if(img&&(img.currentSrc||img.src))"
                + "return JSON.stringify({kind:'image',url:img.currentSrc||img.src});"
                + "const vid=el.querySelector&&el.querySelector('video');"
                + "if(vid&&(vid.currentSrc||vid.src))"
                + "return JSON.stringify({kind:'video',url:vid.currentSrc||vid.src});"
                + "}return '';})()";
        target.evaluateJavascript(js, value -> {
            if (webView != target) return;
            if (value == null || "null".equals(value) || "\"\"".equals(value)) return;
            try {
                Object decoded = Json.parse(value);
                if (!(decoded instanceof String) || ((String) decoded).isEmpty()) return;
                Map<String, Object> found = Json.parseObject((String) decoded);
                String kind = Json.str(found, "kind");
                String url = Json.str(found, "url");
                if (url.isEmpty()) return;
                String label = "video".equals(kind) ? "Simpan video" : "Simpan gambar";
                new AlertDialog.Builder(this)
                        .setItems(new String[]{label}, (dialog, which) -> {
                            String fileName = URLUtil.guessFileName(url, null, null);
                            if (url.startsWith("blob:")) {
                                downloadBlob(url, fileName,
                                        "video".equals(kind) ? "video/mp4" : "image/jpeg");
                            } else if (url.startsWith("data:")) {
                                downloadDataUrl(url, fileName, null);
                            } else {
                                downloadHttp(url, fileName,
                                        "video".equals(kind) ? "video/mp4" : "image/jpeg");
                            }
                        })
                        .show();
            } catch (Exception ignored) {
            }
        });
    }

    private void showDownloadHistory() {
        if (data.downloadHistory.isEmpty()) {
            toast("Belum ada unduhan dari aplikasi ini.");
            return;
        }
        List<String> labels = new ArrayList<>();
        for (Map<String, Object> entry : data.downloadHistory) {
            labels.add(Json.str(entry, "name"));
        }
        new AlertDialog.Builder(this)
                .setTitle("Riwayat unduhan")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    Map<String, Object> entry = data.downloadHistory.get(which);
                    String[] actions = {"Buka", "Bagikan"};
                    new AlertDialog.Builder(this)
                            .setTitle(Json.str(entry, "name"))
                            .setItems(actions, (d, w) -> {
                                Uri uri = Uri.parse(Json.str(entry, "uri"));
                                String mime = Json.str(entry, "mime",
                                        "application/octet-stream");
                                Intent intent;
                                if (w == 0) {
                                    intent = new Intent(Intent.ACTION_VIEW);
                                    intent.setDataAndType(uri, mime);
                                } else {
                                    intent = new Intent(Intent.ACTION_SEND);
                                    intent.setType(mime);
                                    intent.putExtra(Intent.EXTRA_STREAM, uri);
                                }
                                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                try {
                                    startActivity(w == 0 ? intent
                                            : Intent.createChooser(intent, "Bagikan"));
                                } catch (Exception e) {
                                    toast("Tidak ada aplikasi untuk membuka berkas ini.");
                                }
                            })
                            .show();
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private String jsString(String value) {
        return Json.write(value == null ? "" : value);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent intent) {
        super.onActivityResult(requestCode, resultCode, intent);
        if (requestCode == REQ_FILE_CHOOSER) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && intent != null) {
                if (intent.getClipData() != null) {
                    int count = intent.getClipData().getItemCount();
                    result = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        result[i] = intent.getClipData().getItemAt(i).getUri();
                    }
                } else if (intent.getData() != null) {
                    result = new Uri[]{intent.getData()};
                }
            }
            if (fileChooserCallback != null) {
                fileChooserCallback.onReceiveValue(result);
                fileChooserCallback = null;
            }
        } else if (requestCode == REQ_BACKUP_CREATE) {
            if (resultCode == RESULT_OK && intent != null && intent.getData() != null
                    && pendingBackupPassword != null) {
                writeBackup(intent.getData(), pendingBackupPassword);
            }
            pendingBackupPassword = null;
        } else if (requestCode == REQ_RESTORE_OPEN) {
            if (resultCode == RESULT_OK && intent != null && intent.getData() != null) {
                readRestore(intent.getData());
            }
        } else if (requestCode == REQ_PROXY_IMPORT) {
            if (resultCode == RESULT_OK && intent != null && intent.getData() != null) {
                readProxyImportFile(intent.getData(), pendingImportProtocol);
            }
        }
    }
}
