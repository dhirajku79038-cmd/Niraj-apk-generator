package __PACKAGE_NAME__;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    // Injected dynamically by GitHub Actions (build-apk.yml)
    private static final String BASE_WEB_URL = "__WEB_URL__";
    private static final String GAS_API_URL = "__GAS_API_URL__";
    private static final String DEFAULT_THEME_COLOR = "__THEME_COLOR__";
    private static final boolean DEFAULT_SPLASH_ENABLED = __SPLASH_ENABLED__;
    private static final boolean DEFAULT_BOTTOM_NAV_ENABLED = __BOTTOM_NAV_ENABLED__;
    private static final boolean DEFAULT_FLOATING_CALL_ENABLED = __FLOATING_CALL_ENABLED__;
    private static final boolean DEFAULT_PULL_TO_REFRESH_ENABLED = __PULL_TO_REFRESH_ENABLED__;
    private static final boolean DEFAULT_ZOOM_ENABLED = __ZOOM_ENABLED__;
    private static final boolean DEFAULT_OFFLINE_MODE_ENABLED = __OFFLINE_MODE_ENABLED__;

    private static final int PERMISSION_REQUEST_CODE = 1001;
    private static final String NOTIF_CHANNEL_ID = "webtoapk_broadcast_channel";

    private WebView webView;
    private SwipeRefreshLayout swipeRefreshLayout;
    private LinearLayout bottomNavBar;
    private Button floatingCallBtn;
    private FrameLayout splashOverlay;
    private LinearLayout killSwitchOverlay;
    private TextView killSwitchMessageView;
    private FrameLayout noInternetOverlay;
    private TextView noInternetMessageView;
    private ConnectivityManager.NetworkCallback networkCallback;

    private ValueCallback<Uri[]> filePathCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private String activeWebUrl = BASE_WEB_URL;
    private String activeThemeColor = DEFAULT_THEME_COLOR;
    private long activeConfigVersion = -1L;
    private long lastBackPressedAt = 0L;
    private final Handler syncHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoSyncRunnable = new Runnable() {
        @Override
        public void run() {
            pollServerUpdates();
            syncHandler.postDelayed(this, 60000);
        }
    };
    private boolean activeZoomEnabled = DEFAULT_ZOOM_ENABLED;
    private boolean activeOfflineModeEnabled = DEFAULT_OFFLINE_MODE_ENABLED;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        fileChooserLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (filePathCallback == null) return;
                Uri[] results = null;
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    if (data.getClipData() != null) {
                        int count = data.getClipData().getItemCount();
                        results = new Uri[count];
                        for (int i = 0; i < count; i++) {
                            results[i] = data.getClipData().getItemAt(i).getUri();
                        }
                    } else if (data.getData() != null) {
                        results = new Uri[]{data.getData()};
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
        );

        buildLayoutProgrammatically();
        configureWebView();
        createNotificationChannel();
        requestAllRuntimePermissions();
        initFirebaseMessagingToken();

        String launchTarget = getIntent().getStringExtra("targetUrl");
        if (launchTarget != null && !launchTarget.isEmpty()) {
            loadZeroCacheUrl(launchTarget);
        } else {
            loadZeroCacheUrl(activeWebUrl);
            fetchRemoteConfigAndLoad();
        }
        registerNetworkMonitor();
        syncHandler.postDelayed(autoSyncRunnable, 60000);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String targetUrl = intent.getStringExtra("targetUrl");
        if (targetUrl != null && !targetUrl.isEmpty()) {
            loadZeroCacheUrl(targetUrl);
        }
    }

    private void buildLayoutProgrammatically() {
        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LinearLayout mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        mainColumn.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        swipeRefreshLayout = new SwipeRefreshLayout(this);
        swipeRefreshLayout.setEnabled(DEFAULT_PULL_TO_REFRESH_ENABLED);
        LinearLayout.LayoutParams webParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f
        );
        swipeRefreshLayout.setLayoutParams(webParams);

        webView = new WebView(this);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));
        swipeRefreshLayout.addView(webView);
        swipeRefreshLayout.setOnChildScrollUpCallback((parent, child) -> webView != null && webView.getScrollY() > 0);
        swipeRefreshLayout.setOnRefreshListener(() -> {
            if (webView != null) {
                webView.clearCache(true);
                webView.reload();
            }
        });

        mainColumn.addView(swipeRefreshLayout);

        bottomNavBar = new LinearLayout(this);
        bottomNavBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomNavBar.setBackgroundColor(Color.parseColor("#0F172A"));
        bottomNavBar.setPadding(16, 12, 16, 12);
        bottomNavBar.setVisibility(DEFAULT_BOTTOM_NAV_ENABLED ? View.VISIBLE : View.GONE);

        addNavButton(bottomNavBar, "Back", v -> { if (webView.canGoBack()) webView.goBack(); });
        addNavButton(bottomNavBar, "Home", v -> loadZeroCacheUrl(activeWebUrl));
        addNavButton(bottomNavBar, "Reload", v -> { webView.clearCache(true); webView.reload(); });
        addNavButton(bottomNavBar, "Forward", v -> { if (webView.canGoForward()) webView.goForward(); });
        mainColumn.addView(bottomNavBar);

        root.addView(mainColumn);

        floatingCallBtn = new Button(this);
        floatingCallBtn.setText("Call");
        floatingCallBtn.setTextColor(Color.WHITE);
        floatingCallBtn.setAllCaps(false);
        floatingCallBtn.setPadding(40, 20, 40, 20);
        applyRoundedTint(floatingCallBtn, activeThemeColor, 999f);
        FrameLayout.LayoutParams fabParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        fabParams.gravity = Gravity.BOTTOM | Gravity.END;
        fabParams.setMargins(0, 0, 36, DEFAULT_BOTTOM_NAV_ENABLED ? 168 : 48);
        floatingCallBtn.setLayoutParams(fabParams);
        floatingCallBtn.setVisibility(DEFAULT_FLOATING_CALL_ENABLED ? View.VISIBLE : View.GONE);
        floatingCallBtn.setOnClickListener(v -> {
            webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('w2a-floating-call'));", null);
        });
        root.addView(floatingCallBtn);

        splashOverlay = new FrameLayout(this);
        splashOverlay.setBackgroundColor(Color.parseColor("#0F172A"));
        splashOverlay.setVisibility(DEFAULT_SPLASH_ENABLED ? View.VISIBLE : View.GONE);
        ProgressBar spinner = new ProgressBar(this);
        FrameLayout.LayoutParams spinParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        spinParams.gravity = Gravity.CENTER;
        splashOverlay.addView(spinner, spinParams);
        root.addView(splashOverlay);

        killSwitchOverlay = new LinearLayout(this);
        killSwitchOverlay.setOrientation(LinearLayout.VERTICAL);
        killSwitchOverlay.setGravity(Gravity.CENTER);
        killSwitchOverlay.setBackgroundColor(Color.parseColor("#0F172A"));
        killSwitchOverlay.setPadding(64, 64, 64, 64);
        killSwitchOverlay.setVisibility(View.GONE);

        TextView ksTitle = new TextView(this);
        ksTitle.setText("App Under Maintenance");
        ksTitle.setTextColor(Color.WHITE);
        ksTitle.setTextSize(20);
        ksTitle.setGravity(Gravity.CENTER);
        killSwitchOverlay.addView(ksTitle);

        killSwitchMessageView = new TextView(this);
        killSwitchMessageView.setTextColor(Color.parseColor("#94A3B8"));
        killSwitchMessageView.setTextSize(14);
        killSwitchMessageView.setGravity(Gravity.CENTER);
        killSwitchMessageView.setPadding(0, 24, 0, 40);
        killSwitchOverlay.addView(killSwitchMessageView);

        Button retryBtn = new Button(this);
        retryBtn.setText("Check Status");
        retryBtn.setTextColor(Color.WHITE);
        retryBtn.setAllCaps(false);
        applyRoundedTint(retryBtn, activeThemeColor, 24f);
        retryBtn.setOnClickListener(v -> fetchRemoteConfigAndLoad());
        killSwitchOverlay.addView(retryBtn);

        root.addView(killSwitchOverlay);

        noInternetOverlay = new FrameLayout(this);
        noInternetOverlay.setBackgroundColor(Color.parseColor("#CC0F172A"));
        noInternetOverlay.setClickable(true);
        noInternetOverlay.setFocusable(true);
        noInternetOverlay.setVisibility(View.GONE);
        noInternetOverlay.setPadding(48, 48, 48, 48);

        LinearLayout niCard = new LinearLayout(this);
        niCard.setOrientation(LinearLayout.VERTICAL);
        niCard.setGravity(Gravity.CENTER_HORIZONTAL);
        niCard.setPadding(48, 52, 48, 48);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#1E293B"));
        cardBg.setCornerRadius(36f);
        cardBg.setStroke(2, Color.parseColor("#334155"));
        niCard.setBackground(cardBg);

        TextView niBadge = new TextView(this);
        niBadge.setText("OFFLINE");
        niBadge.setTextColor(Color.parseColor("#FCA5A5"));
        niBadge.setTextSize(11);
        niBadge.setPadding(24, 8, 24, 8);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.parseColor("#450A0A"));
        badgeBg.setCornerRadius(999f);
        niBadge.setBackground(badgeBg);
        niCard.addView(niBadge);

        TextView niTitle = new TextView(this);
        niTitle.setText("No Internet Connection");
        niTitle.setTextColor(Color.WHITE);
        niTitle.setTextSize(19);
        niTitle.setGravity(Gravity.CENTER);
        niTitle.setPadding(0, 24, 0, 12);
        niCard.addView(niTitle);

        noInternetMessageView = new TextView(this);
        noInternetMessageView.setText("Please check your Wi-Fi or mobile data connection and try again.");
        noInternetMessageView.setTextColor(Color.parseColor("#CBD5E1"));
        noInternetMessageView.setTextSize(14);
        noInternetMessageView.setGravity(Gravity.CENTER);
        noInternetMessageView.setPadding(0, 0, 0, 36);
        niCard.addView(noInternetMessageView);

        LinearLayout niBtnRow = new LinearLayout(this);
        niBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        niBtnRow.setGravity(Gravity.CENTER);

        Button niSettingsBtn = new Button(this);
        niSettingsBtn.setText("Wi-Fi Settings");
        niSettingsBtn.setTextColor(Color.parseColor("#E2E8F0"));
        niSettingsBtn.setAllCaps(false);
        niSettingsBtn.setPadding(28, 16, 28, 16);
        applyRoundedTint(niSettingsBtn, "#334155", 20f);
        LinearLayout.LayoutParams sParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        sParams.setMargins(0, 0, 12, 0);
        niSettingsBtn.setLayoutParams(sParams);
        niSettingsBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            } catch (Exception ignored) {
                try { startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)); } catch (Exception ignored2) {}
            }
        });
        niBtnRow.addView(niSettingsBtn);

        Button niRetryBtn = new Button(this);
        niRetryBtn.setText("Retry");
        niRetryBtn.setTextColor(Color.WHITE);
        niRetryBtn.setAllCaps(false);
        niRetryBtn.setPadding(28, 16, 28, 16);
        applyRoundedTint(niRetryBtn, activeThemeColor, 20f);
        LinearLayout.LayoutParams rParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        rParams.setMargins(12, 0, 0, 0);
        niRetryBtn.setLayoutParams(rParams);
        niRetryBtn.setOnClickListener(v -> retryConnectionAndLoad());
        niBtnRow.addView(niRetryBtn);

        niCard.addView(niBtnRow);

        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        cardParams.gravity = Gravity.CENTER;
        noInternetOverlay.addView(niCard, cardParams);
        root.addView(noInternetOverlay);

        setContentView(root);
    }

    private void addNavButton(LinearLayout parent, String label, View.OnClickListener listener) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setBackgroundColor(Color.TRANSPARENT);
        btn.setAllCaps(false);
        btn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        btn.setOnClickListener(listener);
        parent.addView(btn);
    }

    private void applyRoundedTint(Button btn, String hex, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(radius);
        try {
            shape.setColor(Color.parseColor(hex));
        } catch (Exception ignored) {
            shape.setColor(Color.parseColor("#2563EB"));
        }
        btn.setBackground(shape);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);

        applyZoomSettings(activeZoomEnabled);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        AndroidBridge bridge = new AndroidBridge();
        webView.addJavascriptInterface(bridge, "AndroidBridge");
        webView.addJavascriptInterface(bridge, "Android");

        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            try {
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                request.setMimeType(mimeType);
                String filename = URLUtil.guessFileName(url, contentDisposition, mimeType);
                request.setTitle(filename);
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename);
                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                if (dm != null) {
                    dm.enqueue(request);
                    Toast.makeText(MainActivity.this, "Downloading " + filename, Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {}
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("appassets.androidplatform.net".equals(uri.getHost()) && uri.getPath() != null && uri.getPath().startsWith("/assets/")) {
                    try {
                        String assetPath = uri.getPath().substring("/assets/".length());
                        if (assetPath.isEmpty()) assetPath = "index.html";
                        InputStream is = getAssets().open(assetPath);
                        String mime = "text/html";
                        if (assetPath.endsWith(".js")) mime = "application/javascript";
                        else if (assetPath.endsWith(".css")) mime = "text/css";
                        else if (assetPath.endsWith(".png")) mime = "image/png";
                        else if (assetPath.endsWith(".jpg") || assetPath.endsWith(".jpeg")) mime = "image/jpeg";
                        else if (assetPath.endsWith(".svg")) mime = "image/svg+xml";
                        else if (assetPath.endsWith(".json")) mime = "application/json";
                        return new WebResourceResponse(mime, "UTF-8", is);
                    } catch (Exception ignored) {}
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String url = uri.toString();
                String scheme = uri.getScheme();
                if (scheme != null && (scheme.equals("http") || scheme.equals("https"))) {
                    return false;
                }
                try {
                    if (url.startsWith("intent://")) {
                        Intent intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                        if (intent != null) {
                            startActivity(intent);
                            return true;
                        }
                    }
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) {
                    view.stopLoading();
                    view.loadUrl("about:blank");
                    if (!isNetworkAvailable()) {
                        if (activeOfflineModeEnabled) {
                            showNoInternetPopup("No cached data available offline. Please connect to the internet and try again.");
                        } else {
                            showNoInternetPopup("Please check your Wi-Fi or mobile data connection and try again.");
                        }
                    } else {
                        int code = error != null ? error.getErrorCode() : 0;
                        if (code == WebViewClient.ERROR_HOST_LOOKUP || code == WebViewClient.ERROR_CONNECT || code == WebViewClient.ERROR_TIMEOUT) {
                            showNoInternetPopup("Unable to reach server. Please check your internet connection.");
                        } else {
                            showMaintenanceScreen("App is under maintenance. Please wait a few moments.");
                        }
                    }
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                super.onReceivedHttpError(view, request, errorResponse);
                if (request != null && request.isForMainFrame() && errorResponse != null && errorResponse.getStatusCode() >= 500) {
                    showMaintenanceScreen("App is under maintenance. Please wait a few moments.");
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (swipeRefreshLayout.isRefreshing()) {
                    swipeRefreshLayout.setRefreshing(false);
                }
                if ("about:blank".equals(url)) return;
                injectAutoUnmuteEngine(view);
                injectClientSync(view);
                if (!activeZoomEnabled) {
                    view.evaluateJavascript("(function(){var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}m.content='width=device-width,initial-scale=1.0,maximum-scale=1.0,user-scalable=no';})();", null);
                }
                if (splashOverlay.getVisibility() == View.VISIBLE) {
                    splashOverlay.setVisibility(View.GONE);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = filePathCallback;

                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                fileChooserLauncher.launch(Intent.createChooser(intent, "Select File"));
                return true;
            }
        });
    }


    private void injectAutoUnmuteEngine(WebView view) {
        String b64 = "KGZ1bmN0aW9uICgpIHsKICBpZiAod2luZG93Ll9fdzJhVW5tdXRlRW5naW5lKSByZXR1cm47CiAgd2luZG93Ll9fdzJhVW5tdXRlRW5naW5lID0gdHJ1ZTsKCiAgZnVuY3Rpb24gb3B0Q2xvdWRpbmFyeSh1KSB7CiAgICBpZiAoIXUgfHwgdHlwZW9mIHUgIT09ICdzdHJpbmcnKSByZXR1cm4gdTsKICAgIGlmICh1LmluZGV4T2YoJ3Jlcy5jbG91ZGluYXJ5LmNvbScpICE9PSAtMSAmJiB1LmluZGV4T2YoJy92aWRlby91cGxvYWQvJykgIT09IC0xICYmIHUuaW5kZXhPZignaF8yNDAnKSA9PT0gLTEpIHsKICAgICAgcmV0dXJuIHUucmVwbGFjZSgnL3ZpZGVvL3VwbG9hZC8nLCAnL3ZpZGVvL3VwbG9hZC9oXzI0MCxxX2F1dG86bG93LycpOwogICAgfQogICAgcmV0dXJuIHU7CiAgfQoKICBmdW5jdGlvbiB1bm11dGVFbChlbCkgewogICAgaWYgKCFlbCkgcmV0dXJuOwogICAgdHJ5IHsKICAgICAgZWwucmVtb3ZlQXR0cmlidXRlKCdtdXRlZCcpOwogICAgICBlbC5kZWZhdWx0TXV0ZWQgPSBmYWxzZTsKICAgICAgZWwubXV0ZWQgPSBmYWxzZTsKICAgICAgZWwudm9sdW1lID0gMS4wOwogICAgICBpZiAoZWwudGFnTmFtZSA9PT0gJ1ZJREVPJykgewogICAgICAgIGlmICghZWwuZ2V0QXR0cmlidXRlKCdwcmVsb2FkJykgfHwgZWwuZ2V0QXR0cmlidXRlKCdwcmVsb2FkJykgPT09ICdhdXRvJykgewogICAgICAgICAgZWwuc2V0QXR0cmlidXRlKCdwcmVsb2FkJywgJ21ldGFkYXRhJyk7CiAgICAgICAgfQogICAgICAgIHZhciBzcmMgPSBlbC5nZXRBdHRyaWJ1dGUoJ3NyYycpOwogICAgICAgIGlmIChzcmMpIHsKICAgICAgICAgIHZhciBucyA9IG9wdENsb3VkaW5hcnkoc3JjKTsKICAgICAgICAgIGlmIChucyAhPT0gc3JjKSBlbC5zZXRBdHRyaWJ1dGUoJ3NyYycsIG5zKTsKICAgICAgICB9CiAgICAgICAgZWwucXVlcnlTZWxlY3RvckFsbCgnc291cmNlJykuZm9yRWFjaChmdW5jdGlvbiAocykgewogICAgICAgICAgdmFyIHNzID0gcy5nZXRBdHRyaWJ1dGUoJ3NyYycpOwogICAgICAgICAgaWYgKHNzKSB7CiAgICAgICAgICAgIHZhciBuc3MgPSBvcHRDbG91ZGluYXJ5KHNzKTsKICAgICAgICAgICAgaWYgKG5zcyAhPT0gc3MpIHsKICAgICAgICAgICAgICBzLnNldEF0dHJpYnV0ZSgnc3JjJywgbnNzKTsKICAgICAgICAgICAgICB0cnkgeyBlbC5sb2FkKCk7IH0gY2F0Y2ggKGUpIHt9CiAgICAgICAgICAgIH0KICAgICAgICAgIH0KICAgICAgICB9KTsKICAgICAgfQogICAgfSBjYXRjaCAoZSkge30KICB9CgogIGZ1bmN0aW9uIHVubXV0ZUlmcmFtZShmcikgewogICAgaWYgKCFmciB8fCBmci5fX3cyYURvbmUpIHJldHVybjsKICAgIHZhciBzID0gZnIuZ2V0QXR0cmlidXRlKCdzcmMnKSB8fCAnJzsKICAgIGlmICgveW91dHViZVwuY29tXC9lbWJlZHx5b3V0dWJlLW5vY29va2llXC5jb21cL2VtYmVkL2kudGVzdChzKSkgewogICAgICBmci5fX3cyYURvbmUgPSB0cnVlOwogICAgICB2YXIgbnMgPSBzLnJlcGxhY2UoLyhbPyZdKW11dGU9MS9naSwgJyQxbXV0ZT0wJykucmVwbGFjZSgvKFs/Jl0pdnE9W14mXSsvZ2ksICckMXZxPXNtYWxsJyk7CiAgICAgIGlmICghL1s/Jl1tdXRlPS9pLnRlc3QobnMpKSBucyArPSAobnMuaW5kZXhPZignPycpID09PSAtMSA/ICc/JyA6ICcmJykgKyAnbXV0ZT0wJzsKICAgICAgaWYgKCEvWz8mXXZxPS9pLnRlc3QobnMpKSBucyArPSAnJnZxPXNtYWxsJzsKICAgICAgaWYgKCEvWz8mXWVuYWJsZWpzYXBpPS9pLnRlc3QobnMpKSBucyArPSAnJmVuYWJsZWpzYXBpPTEnOwogICAgICBpZiAobnMgIT09IHMpIGZyLnNldEF0dHJpYnV0ZSgnc3JjJywgbnMpOwogICAgICB2YXIgcG9rZSA9IGZ1bmN0aW9uICgpIHsKICAgICAgICB0cnkgewogICAgICAgICAgZnIuY29udGVudFdpbmRvdy5wb3N0TWVzc2FnZShKU09OLnN0cmluZ2lmeSh7IGV2ZW50OiAnY29tbWFuZCcsIGZ1bmM6ICd1bk11dGUnLCBhcmdzOiAnJyB9KSwgJyonKTsKICAgICAgICAgIGZyLmNvbnRlbnRXaW5kb3cucG9zdE1lc3NhZ2UoSlNPTi5zdHJpbmdpZnkoeyBldmVudDogJ2NvbW1hbmQnLCBmdW5jOiAnc2V0Vm9sdW1lJywgYXJnczogWzEwMF0gfSksICcqJyk7CiAgICAgICAgICBmci5jb250ZW50V2luZG93LnBvc3RNZXNzYWdlKEpTT04uc3RyaW5naWZ5KHsgZXZlbnQ6ICdjb21tYW5kJywgZnVuYzogJ3NldFBsYXliYWNrUXVhbGl0eScsIGFyZ3M6IFsnc21hbGwnXSB9KSwgJyonKTsKICAgICAgICAgIGZyLmNvbnRlbnRXaW5kb3cucG9zdE1lc3NhZ2UoSlNPTi5zdHJpbmdpZnkoeyBldmVudDogJ2NvbW1hbmQnLCBmdW5jOiAnc2V0UGxheWJhY2tRdWFsaXR5UmFuZ2UnLCBhcmdzOiBbJ3NtYWxsJywgJ3NtYWxsJ10gfSksICcqJyk7CiAgICAgICAgICBmci5jb250ZW50V2luZG93LnBvc3RNZXNzYWdlKEpTT04uc3RyaW5naWZ5KHsgZXZlbnQ6ICdjb21tYW5kJywgZnVuYzogJ3BsYXlWaWRlbycsIGFyZ3M6ICcnIH0pLCAnKicpOwogICAgICAgIH0gY2F0Y2ggKGUpIHt9CiAgICAgIH07CiAgICAgIGZyLmFkZEV2ZW50TGlzdGVuZXIoJ2xvYWQnLCBmdW5jdGlvbiAoKSB7CiAgICAgICAgcG9rZSgpOwogICAgICAgIHNldFRpbWVvdXQocG9rZSwgNDAwKTsKICAgICAgICBzZXRUaW1lb3V0KHBva2UsIDEyMDApOwogICAgICB9KTsKICAgICAgcG9rZSgpOwogICAgfQogIH0KCiAgZnVuY3Rpb24gc2NhbkFsbCgpIHsKICAgIGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJ3ZpZGVvLGF1ZGlvJykuZm9yRWFjaCh1bm11dGVFbCk7CiAgICBkb2N1bWVudC5xdWVyeVNlbGVjdG9yQWxsKCdpZnJhbWUnKS5mb3JFYWNoKHVubXV0ZUlmcmFtZSk7CiAgfQoKICB2YXIgb3JpZ1BsYXkgPSBIVE1MTWVkaWFFbGVtZW50LnByb3RvdHlwZS5wbGF5OwogIEhUTUxNZWRpYUVsZW1lbnQucHJvdG90eXBlLnBsYXkgPSBmdW5jdGlvbiAoKSB7CiAgICB1bm11dGVFbCh0aGlzKTsKICAgIHJldHVybiBvcmlnUGxheS5hcHBseSh0aGlzLCBhcmd1bWVudHMpOwogIH07CgogIGRvY3VtZW50LmFkZEV2ZW50TGlzdGVuZXIoJ2xvYWRlZG1ldGFkYXRhJywgZnVuY3Rpb24gKGUpIHsKICAgIGlmIChlLnRhcmdldCAmJiAoZS50YXJnZXQudGFnTmFtZSA9PT0gJ1ZJREVPJyB8fCBlLnRhcmdldC50YWdOYW1lID09PSAnQVVESU8nKSkgdW5tdXRlRWwoZS50YXJnZXQpOwogIH0sIHRydWUpOwoKICBkb2N1bWVudC5hZGRFdmVudExpc3RlbmVyKCdwbGF5aW5nJywgZnVuY3Rpb24gKGUpIHsKICAgIGlmIChlLnRhcmdldCAmJiAoZS50YXJnZXQudGFnTmFtZSA9PT0gJ1ZJREVPJyB8fCBlLnRhcmdldC50YWdOYW1lID09PSAnQVVESU8nKSkgdW5tdXRlRWwoZS50YXJnZXQpOwogIH0sIHRydWUpOwoKICB2YXIgb2JzID0gbmV3IE11dGF0aW9uT2JzZXJ2ZXIoZnVuY3Rpb24gKG11dHMpIHsKICAgIG11dHMuZm9yRWFjaChmdW5jdGlvbiAobSkgewogICAgICBtLmFkZGVkTm9kZXMuZm9yRWFjaChmdW5jdGlvbiAobikgewogICAgICAgIGlmIChuLm5vZGVUeXBlICE9PSAxKSByZXR1cm47CiAgICAgICAgaWYgKG4udGFnTmFtZSA9PT0gJ1ZJREVPJyB8fCBuLnRhZ05hbWUgPT09ICdBVURJTycpIHVubXV0ZUVsKG4pOwogICAgICAgIGVsc2UgaWYgKG4udGFnTmFtZSA9PT0gJ0lGUkFNRScpIHVubXV0ZUlmcmFtZShuKTsKICAgICAgICBlbHNlIGlmIChuLnF1ZXJ5U2VsZWN0b3JBbGwpIHsKICAgICAgICAgIG4ucXVlcnlTZWxlY3RvckFsbCgndmlkZW8sYXVkaW8nKS5mb3JFYWNoKHVubXV0ZUVsKTsKICAgICAgICAgIG4ucXVlcnlTZWxlY3RvckFsbCgnaWZyYW1lJykuZm9yRWFjaCh1bm11dGVJZnJhbWUpOwogICAgICAgIH0KICAgICAgfSk7CiAgICB9KTsKICB9KTsKCiAgb2JzLm9ic2VydmUoZG9jdW1lbnQuZG9jdW1lbnRFbGVtZW50IHx8IGRvY3VtZW50LmJvZHksIHsgY2hpbGRMaXN0OiB0cnVlLCBzdWJ0cmVlOiB0cnVlIH0pOwogIHNjYW5BbGwoKTsKfSkoKTsK";
        String loader = "(function(){var s=document.createElement('script');s.textContent=atob('" + b64 + "');document.head.appendChild(s);})();";
        view.evaluateJavascript(loader, null);
    }

    private void injectClientSync(WebView view) {
        if (GAS_API_URL == null || GAS_API_URL.isEmpty() || GAS_API_URL.startsWith("__")) return;
        String safeApi = GAS_API_URL.replace("\\", "\\\\").replace("'", "\\'");
        String b64Script = "LyoqCiAqIFdlYi10by1BUEsgU3R1ZGlvIOKAlCBDbGllbnQgU3luYyAmIExpdmUgVGVsZW1ldHJ5IFNjcmlwdCAoY2xpZW50LXN5bmMuanMpCiAqIEVtYmVkIGluIHlvdXIgaG9zdGVkIHdlYiBhcHAgKE5ldGxpZnkvVmVyY2VsL2V0Yy4pIGJlZm9yZSA8L2JvZHk+OgogKiA8c2NyaXB0IHNyYz0iY2xpZW50LXN5bmMuanMiIGRhdGEtYXBpPSJZT1VSX0dPT0dMRV9BUFBTX1NDUklQVF9XRUJfQVBQX1VSTCI+PC9zY3JpcHQ+CiAqLwooZnVuY3Rpb24gKCkgewogICd1c2Ugc3RyaWN0JzsKCiAgdmFyIGN1cnJlbnRTY3JpcHQgPSBkb2N1bWVudC5jdXJyZW50U2NyaXB0OwogIHZhciBnbG9iYWxDZmcgPSB3aW5kb3cuV0VCX1RPX0FQS19DT05GSUcgfHwge307CiAgdmFyIEFQSV9VUkwgPSBnbG9iYWxDZmcuYXBpVXJsIHx8IChjdXJyZW50U2NyaXB0ICYmIGN1cnJlbnRTY3JpcHQuZ2V0QXR0cmlidXRlKCdkYXRhLWFwaScpKSB8fCAnaHR0cHM6Ly9zY3JpcHQuZ29vZ2xlLmNvbS9tYWNyb3Mvcy9BS2Z5Y2J5NlBUOEJWZVg3M0M5ZVZQNzl5V2Q1LUNIZ1lzU1FPeEtFMXNycWxXNGhJbi1QSFU1aU1zeXFXMl9MZ2xOcVlSaWk1QS9leGVjJzsKICB2YXIgUE9MTF9JTlRFUlZBTF9NUyA9IE51bWJlcihnbG9iYWxDZmcucG9sbEludGVydmFsTXMgfHwgMTUwMDApOwogIHZhciBMT0NBVElPTl9NSU5fSU5URVJWQUxfTVMgPSBOdW1iZXIoZ2xvYmFsQ2ZnLmxvY2F0aW9uSW50ZXJ2YWxNcyB8fCAyNTAwMCk7CgogIGlmICghQVBJX1VSTCkgewogICAgY29uc29sZS53YXJuKCdbV2ViVG9BUEtdIE1pc3NpbmcgR29vZ2xlIEFwcHMgU2NyaXB0IEFQSSBVUkwuJyk7CiAgICByZXR1cm47CiAgfQoKICB2YXIgU1RPUkFHRV9VU0VSX0lEID0gJ3cyYV91c2VyX2lkJzsKICB2YXIgU1RPUkFHRV9DT05GSUdfVkVSID0gJ3cyYV9jb25maWdfdmVyc2lvbic7CiAgdmFyIFNUT1JBR0VfTEFTVF9OT1RJRiA9ICd3MmFfbGFzdF9ub3RpZl9pZCc7CgogIGZ1bmN0aW9uIGdldFVzZXJJZCgpIHsKICAgIHZhciB1aWQgPSBsb2NhbFN0b3JhZ2UuZ2V0SXRlbShTVE9SQUdFX1VTRVJfSUQpOwogICAgaWYgKCF1aWQpIHsKICAgICAgdWlkID0gJ3Vzcl8nICsgTWF0aC5yYW5kb20oKS50b1N0cmluZygzNikuc2xpY2UoMiwgMTApICsgJ18nICsgRGF0ZS5ub3coKS50b1N0cmluZygzNik7CiAgICAgIGxvY2FsU3RvcmFnZS5zZXRJdGVtKFNUT1JBR0VfVVNFUl9JRCwgdWlkKTsKICAgIH0KICAgIHJldHVybiB1aWQ7CiAgfQoKICBmdW5jdGlvbiBnZXREZXZpY2VJbmZvKCkgewogICAgdmFyIHVhID0gbmF2aWdhdG9yLnVzZXJBZ2VudCB8fCAnVW5rbm93bic7CiAgICB2YXIgaXNBcGsgPSBCb29sZWFuKHdpbmRvdy5BbmRyb2lkQnJpZGdlKSB8fCAvd3ZcKS9pLnRlc3QodWEpOwogICAgdmFyIHBsYXRmb3JtID0gL0FuZHJvaWQvaS50ZXN0KHVhKSA/ICdBbmRyb2lkJyA6ICgvaVBob25lfGlQYWQvaS50ZXN0KHVhKSA/ICdpT1MnIDogJ0Rlc2t0b3AnKTsKICAgIHZhciBtb2RlbE1hdGNoID0gdWEubWF0Y2goL0FuZHJvaWRcc1tcZC5dKztccyhbXjspXSspLyk7CiAgICB2YXIgbW9kZWwgPSBtb2RlbE1hdGNoID8gbW9kZWxNYXRjaFsxXS50cmltKCkgOiBwbGF0Zm9ybTsKICAgIHJldHVybiAoaXNBcGsgPyAnQVBLLycgOiAnV2ViLycpICsgbW9kZWwgKyAnICgnICsgd2luZG93LnNjcmVlbi53aWR0aCArICd4JyArIHdpbmRvdy5zY3JlZW4uaGVpZ2h0ICsgJyknOwogIH0KCiAgZnVuY3Rpb24gcG9zdFRvQmFja2VuZChwYXlsb2FkKSB7CiAgICByZXR1cm4gZmV0Y2goQVBJX1VSTCwgewogICAgICBtZXRob2Q6ICdQT1NUJywKICAgICAgaGVhZGVyczogeyAnQ29udGVudC1UeXBlJzogJ3RleHQvcGxhaW47Y2hhcnNldD11dGYtOCcgfSwKICAgICAgYm9keTogSlNPTi5zdHJpbmdpZnkocGF5bG9hZCkKICAgIH0pLnRoZW4oZnVuY3Rpb24gKHJlcykgewogICAgICByZXR1cm4gcmVzLmpzb24oKTsKICAgIH0pOwogIH0KCiAgLyogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLQogICAqIDEuIEtpbGwtU3dpdGNoICYgRHluYW1pYyBUaGVtZSAvIENvbmZpZyBTeW5jCiAgICogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLSAqLwogIGZ1bmN0aW9uIHJlbmRlcktpbGxTd2l0Y2hPdmVybGF5KGFjdGl2ZSwgbWVzc2FnZSwgdGhlbWVDb2xvcikgewogICAgdmFyIGV4aXN0aW5nID0gZG9jdW1lbnQuZ2V0RWxlbWVudEJ5SWQoJ3cyYS1raWxsc3dpdGNoLW92ZXJsYXknKTsKICAgIGlmICghYWN0aXZlKSB7CiAgICAgIGlmIChleGlzdGluZykgZXhpc3RpbmcucmVtb3ZlKCk7CiAgICAgIGRvY3VtZW50LmRvY3VtZW50RWxlbWVudC5zdHlsZS5vdmVyZmxvdyA9ICcnOwogICAgICByZXR1cm47CiAgICB9CgogICAgaWYgKCFleGlzdGluZykgewogICAgICBleGlzdGluZyA9IGRvY3VtZW50LmNyZWF0ZUVsZW1lbnQoJ2RpdicpOwogICAgICBleGlzdGluZy5pZCA9ICd3MmEta2lsbHN3aXRjaC1vdmVybGF5JzsKICAgICAgZXhpc3Rpbmcuc2V0QXR0cmlidXRlKCdzdHlsZScsIFsKICAgICAgICAncG9zaXRpb246Zml4ZWQnLCAnaW5zZXQ6MCcsICd6LWluZGV4OjIxNDc0ODM2NDcnLAogICAgICAgICdiYWNrZ3JvdW5kOiMwZjE3MmEnLCAnY29sb3I6I2Y4ZmFmYycsCiAgICAgICAgJ2Rpc3BsYXk6ZmxleCcsICdmbGV4LWRpcmVjdGlvbjpjb2x1bW4nLCAnYWxpZ24taXRlbXM6Y2VudGVyJywgJ2p1c3RpZnktY29udGVudDpjZW50ZXInLAogICAgICAgICdwYWRkaW5nOjI0cHgnLCAndGV4dC1hbGlnbjpjZW50ZXInLCAnZm9udC1mYW1pbHk6c3lzdGVtLXVpLC1hcHBsZS1zeXN0ZW0sc2Fucy1zZXJpZicKICAgICAgXS5qb2luKCc7JykpOwoKICAgICAgZXhpc3RpbmcuaW5uZXJIVE1MID0gWwogICAgICAgICc8ZGl2IHN0eWxlPSJ3aWR0aDo2NHB4O2hlaWdodDo2NHB4O2JvcmRlci1yYWRpdXM6MTZweDtiYWNrZ3JvdW5kOnJnYmEoMjM5LDY4LDY4LDAuMTUpO2Rpc3BsYXk6ZmxleDthbGlnbi1pdGVtczpjZW50ZXI7anVzdGlmeS1jb250ZW50OmNlbnRlcjttYXJnaW4tYm90dG9tOjIwcHg7Ym9yZGVyOjFweCBzb2xpZCByZ2JhKDIzOSw2OCw2OCwwLjM1KTsiPicsCiAgICAgICAgJyAgPHN2ZyB3aWR0aD0iMzIiIGhlaWdodD0iMzIiIHZpZXdCb3g9IjAgMCAyNCAyNCIgZmlsbD0ibm9uZSIgc3Ryb2tlPSIjZWY0NDQ0IiBzdHJva2Utd2lkdGg9IjIiIHN0cm9rZS1saW5lY2FwPSJyb3VuZCIgc3Ryb2tlLWxpbmVqb2luPSJyb3VuZCI+JywKICAgICAgICAnICAgIDxwYXRoIGQ9Ik0xMiAyMnM4LTQgOC0xMFY1bC04LTMtOCAzdjdjMCA2IDggMTAgOCAxMHoiLz4nLAogICAgICAgICcgICAgPGxpbmUgeDE9IjEyIiB5MT0iOCIgeDI9IjEyIiB5Mj0iMTIiLz4nLAogICAgICAgICcgICAgPGxpbmUgeDE9IjEyIiB5MT0iMTYiIHgyPSIxMi4wMSIgeTI9IjE2Ii8+JywKICAgICAgICAnICA8L3N2Zz4nLAogICAgICAgICc8L2Rpdj4nLAogICAgICAgICc8aDEgc3R5bGU9ImZvbnQtc2l6ZToyMnB4O2ZvbnQtd2VpZ2h0OjcwMDttYXJnaW46MCAwIDEwcHggMDsiPlNlcnZpY2UgVGVtcG9yYXJpbHkgUGF1c2VkPC9oMT4nLAogICAgICAgICc8cCBpZD0idzJhLWtpbGxzd2l0Y2gtbXNnIiBzdHlsZT0iZm9udC1zaXplOjE1cHg7bGluZS1oZWlnaHQ6MS42O2NvbG9yOiM5NGEzYjg7bWF4LXdpZHRoOjQyMHB4O21hcmdpbjowIDAgMjRweCAwOyI+PC9wPicsCiAgICAgICAgJzxidXR0b24gaWQ9IncyYS1raWxsc3dpdGNoLXJldHJ5IiBzdHlsZT0icGFkZGluZzoxMHB4IDIwcHg7Ym9yZGVyLXJhZGl1czo4cHg7Ym9yZGVyOm5vbmU7Zm9udC13ZWlnaHQ6NjAwO2NvbG9yOiNmZmY7Y3Vyc29yOnBvaW50ZXI7Ij5DaGVjayBTdGF0dXM8L2J1dHRvbj4nCiAgICAgIF0uam9pbignJyk7CgogICAgICBkb2N1bWVudC5ib2R5LmFwcGVuZENoaWxkKGV4aXN0aW5nKTsKICAgICAgZG9jdW1lbnQuZ2V0RWxlbWVudEJ5SWQoJ3cyYS1raWxsc3dpdGNoLXJldHJ5JykuYWRkRXZlbnRMaXN0ZW5lcignY2xpY2snLCBmdW5jdGlvbiAoKSB7CiAgICAgICAgc3luY1JlbW90ZUNvbmZpZygpOwogICAgICB9KTsKICAgIH0KCiAgICB2YXIgbXNnRWwgPSBkb2N1bWVudC5nZXRFbGVtZW50QnlJZCgndzJhLWtpbGxzd2l0Y2gtbXNnJyk7CiAgICBpZiAobXNnRWwpIG1zZ0VsLnRleHRDb250ZW50ID0gbWVzc2FnZSB8fCAnVGhpcyBhcHBsaWNhdGlvbiBpcyBjdXJyZW50bHkgdW5hdmFpbGFibGUuJzsKICAgIHZhciBidG5FbCA9IGRvY3VtZW50LmdldEVsZW1lbnRCeUlkKCd3MmEta2lsbHN3aXRjaC1yZXRyeScpOwogICAgaWYgKGJ0bkVsKSBidG5FbC5zdHlsZS5iYWNrZ3JvdW5kID0gdGhlbWVDb2xvciB8fCAnIzI1NjNlYic7CiAgICBkb2N1bWVudC5kb2N1bWVudEVsZW1lbnQuc3R5bGUub3ZlcmZsb3cgPSAnaGlkZGVuJzsKICB9CgogIGZ1bmN0aW9uIGFwcGx5Wm9vbVBvbGljeSh6b29tRW5hYmxlZCkgewogICAgdmFyIHZwID0gZG9jdW1lbnQucXVlcnlTZWxlY3RvcignbWV0YVtuYW1lPSJ2aWV3cG9ydCJdJyk7CiAgICBpZiAoIXZwKSB7CiAgICAgIHZwID0gZG9jdW1lbnQuY3JlYXRlRWxlbWVudCgnbWV0YScpOwogICAgICB2cC5uYW1lID0gJ3ZpZXdwb3J0JzsKICAgICAgZG9jdW1lbnQuaGVhZC5hcHBlbmRDaGlsZCh2cCk7CiAgICB9CiAgICB2cC5jb250ZW50ID0gem9vbUVuYWJsZWQKICAgICAgPyAnd2lkdGg9ZGV2aWNlLXdpZHRoLCBpbml0aWFsLXNjYWxlPTEuMCwgdXNlci1zY2FsYWJsZT15ZXMnCiAgICAgIDogJ3dpZHRoPWRldmljZS13aWR0aCwgaW5pdGlhbC1zY2FsZT0xLjAsIG1heGltdW0tc2NhbGU9MS4wLCB1c2VyLXNjYWxhYmxlPW5vJzsKICB9CgogIGZ1bmN0aW9uIGFwcGx5VGhlbWVDb2xvcihjb2xvcikgewogICAgaWYgKCFjb2xvcikgcmV0dXJuOwogICAgZG9jdW1lbnQuZG9jdW1lbnRFbGVtZW50LnN0eWxlLnNldFByb3BlcnR5KCctLWFwcC10aGVtZS1jb2xvcicsIGNvbG9yKTsKICAgIHZhciBtZXRhID0gZG9jdW1lbnQucXVlcnlTZWxlY3RvcignbWV0YVtuYW1lPSJ0aGVtZS1jb2xvciJdJyk7CiAgICBpZiAoIW1ldGEpIHsKICAgICAgbWV0YSA9IGRvY3VtZW50LmNyZWF0ZUVsZW1lbnQoJ21ldGEnKTsKICAgICAgbWV0YS5uYW1lID0gJ3RoZW1lLWNvbG9yJzsKICAgICAgZG9jdW1lbnQuaGVhZC5hcHBlbmRDaGlsZChtZXRhKTsKICAgIH0KICAgIG1ldGEuY29udGVudCA9IGNvbG9yOwogIH0KCiAgLyogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLQogICAqIDIuIFB1c2ggTm90aWZpY2F0aW9uIFBvbGxpbmcgJiBOYXRpdmUgQnJpZGdlIERpc3BhdGNoCiAgICogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLSAqLwogIGZ1bmN0aW9uIHNob3dJbkFwcEJhbm5lcihub3RpZikgewogICAgdmFyIG9sZCA9IGRvY3VtZW50LmdldEVsZW1lbnRCeUlkKCd3MmEtbm90aWYtYmFubmVyJyk7CiAgICBpZiAob2xkKSBvbGQucmVtb3ZlKCk7CgogICAgdmFyIGJhbm5lciA9IGRvY3VtZW50LmNyZWF0ZUVsZW1lbnQoJ2RpdicpOwogICAgYmFubmVyLmlkID0gJ3cyYS1ub3RpZi1iYW5uZXInOwogICAgYmFubmVyLnNldEF0dHJpYnV0ZSgnc3R5bGUnLCBbCiAgICAgICdwb3NpdGlvbjpmaXhlZCcsICd0b3A6MTZweCcsICdyaWdodDoxNnB4JywgJ2xlZnQ6MTZweCcsICdtYXgtd2lkdGg6NDIwcHgnLCAnbWFyZ2luOjAgYXV0bycsCiAgICAgICd6LWluZGV4OjIxNDc0ODM2NDAnLCAnYmFja2dyb3VuZDojMWUyOTNiJywgJ2NvbG9yOiNmOGZhZmMnLAogICAgICAnYm9yZGVyOjFweCBzb2xpZCAjMzM0MTU1JywgJ2JvcmRlci1yYWRpdXM6MTJweCcsICdwYWRkaW5nOjE0cHggMTZweCcsCiAgICAgICdib3gtc2hhZG93OjAgMTJweCAzMnB4IHJnYmEoMCwwLDAsMC4zNSknLCAnZm9udC1mYW1pbHk6c3lzdGVtLXVpLC1hcHBsZS1zeXN0ZW0sc2Fucy1zZXJpZicsCiAgICAgICdkaXNwbGF5OmZsZXgnLCAnYWxpZ24taXRlbXM6ZmxleC1zdGFydCcsICdnYXA6MTJweCcKICAgIF0uam9pbignOycpKTsKCiAgICBiYW5uZXIuaW5uZXJIVE1MID0gWwogICAgICAnPGRpdiBzdHlsZT0iZmxleC1zaHJpbms6MDt3aWR0aDozNnB4O2hlaWdodDozNnB4O2JvcmRlci1yYWRpdXM6MTBweDtiYWNrZ3JvdW5kOnJnYmEoMzcsOTksMjM1LDAuMik7ZGlzcGxheTpmbGV4O2FsaWduLWl0ZW1zOmNlbnRlcjtqdXN0aWZ5LWNvbnRlbnQ6Y2VudGVyOyI+JywKICAgICAgJyAgPHN2ZyB3aWR0aD0iMTgiIGhlaWdodD0iMTgiIHZpZXdCb3g9IjAgMCAyNCAyNCIgZmlsbD0ibm9uZSIgc3Ryb2tlPSIjNjBhNWZhIiBzdHJva2Utd2lkdGg9IjIiIHN0cm9rZS1saW5lY2FwPSJyb3VuZCIgc3Ryb2tlLWxpbmVqb2luPSJyb3VuZCI+JywKICAgICAgJyAgICA8cGF0aCBkPSJNMTggOEE2IDYgMCAwIDAgNiA4YzAgNy0zIDktMyA5aDE4cy0zLTItMy05Ii8+JywKICAgICAgJyAgICA8cGF0aCBkPSJNMTMuNzMgMjFhMiAyIDAgMCAxLTMuNDYgMCIvPicsCiAgICAgICcgIDwvc3ZnPicsCiAgICAgICc8L2Rpdj4nLAogICAgICAnPGRpdiBzdHlsZT0iZmxleDoxO21pbi13aWR0aDowOyI+JywKICAgICAgJyAgPGRpdiBpZD0idzJhLW5iLXRpdGxlIiBzdHlsZT0iZm9udC1zaXplOjE0cHg7Zm9udC13ZWlnaHQ6NzAwO21hcmdpbi1ib3R0b206MnB4OyI+PC9kaXY+JywKICAgICAgJyAgPGRpdiBpZD0idzJhLW5iLWJvZHkiIHN0eWxlPSJmb250LXNpemU6MTNweDtjb2xvcjojY2JkNWUxO2xpbmUtaGVpZ2h0OjEuNDsiPjwvZGl2PicsCiAgICAgICc8L2Rpdj4nLAogICAgICAnPGJ1dHRvbiBpZD0idzJhLW5iLWNsb3NlIiBhcmlhLWxhYmVsPSJDbG9zZSIgc3R5bGU9ImJhY2tncm91bmQ6bm9uZTtib3JkZXI6bm9uZTtjb2xvcjojOTRhM2I4O2N1cnNvcjpwb2ludGVyO3BhZGRpbmc6MnB4OyI+JywKICAgICAgJyAgPHN2ZyB3aWR0aD0iMTYiIGhlaWdodD0iMTYiIHZpZXdCb3g9IjAgMCAyNCAyNCIgZmlsbD0ibm9uZSIgc3Ryb2tlPSJjdXJyZW50Q29sb3IiIHN0cm9rZS13aWR0aD0iMiI+PGxpbmUgeDE9IjE4IiB5MT0iNiIgeDI9IjYiIHkyPSIxOCIvPjxsaW5lIHgxPSI2IiB5MT0iNiIgeDI9IjE4IiB5Mj0iMTgiLz48L3N2Zz4nLAogICAgICAnPC9idXR0b24+JwogICAgXS5qb2luKCcnKTsKCiAgICBkb2N1bWVudC5ib2R5LmFwcGVuZENoaWxkKGJhbm5lcik7CiAgICBkb2N1bWVudC5nZXRFbGVtZW50QnlJZCgndzJhLW5iLXRpdGxlJykudGV4dENvbnRlbnQgPSBub3RpZi50aXRsZTsKICAgIGRvY3VtZW50LmdldEVsZW1lbnRCeUlkKCd3MmEtbmItYm9keScpLnRleHRDb250ZW50ID0gbm90aWYubWVzc2FnZTsKICAgIGRvY3VtZW50LmdldEVsZW1lbnRCeUlkKCd3MmEtbmItY2xvc2UnKS5hZGRFdmVudExpc3RlbmVyKCdjbGljaycsIGZ1bmN0aW9uICgpIHsKICAgICAgYmFubmVyLnJlbW92ZSgpOwogICAgfSk7CgogICAgaWYgKG5vdGlmLnRhcmdldFVybCkgewogICAgICBiYW5uZXIuc3R5bGUuY3Vyc29yID0gJ3BvaW50ZXInOwogICAgICBiYW5uZXIuYWRkRXZlbnRMaXN0ZW5lcignY2xpY2snLCBmdW5jdGlvbiAoZSkgewogICAgICAgIGlmIChlLnRhcmdldC5jbG9zZXN0KCcjdzJhLW5iLWNsb3NlJykpIHJldHVybjsKICAgICAgICB3aW5kb3cubG9jYXRpb24uaHJlZiA9IG5vdGlmLnRhcmdldFVybDsKICAgICAgfSk7CiAgICB9CgogICAgc2V0VGltZW91dChmdW5jdGlvbiAoKSB7CiAgICAgIGlmIChiYW5uZXIucGFyZW50Tm9kZSkgYmFubmVyLnJlbW92ZSgpOwogICAgfSwgODAwMCk7CiAgfQoKICBmdW5jdGlvbiBoYW5kbGVOb3RpZmljYXRpb24obm90aWYpIHsKICAgIGlmICghbm90aWYgfHwgIW5vdGlmLmlkKSByZXR1cm47CiAgICB2YXIgbGFzdFNlZW5JZCA9IGxvY2FsU3RvcmFnZS5nZXRJdGVtKFNUT1JBR0VfTEFTVF9OT1RJRik7CiAgICBpZiAobGFzdFNlZW5JZCA9PT0gbm90aWYuaWQpIHJldHVybjsKCiAgICBsb2NhbFN0b3JhZ2Uuc2V0SXRlbShTVE9SQUdFX0xBU1RfTk9USUYsIG5vdGlmLmlkKTsKICAgIGlmICghbGFzdFNlZW5JZCAmJiBub3RpZi5jcmVhdGVkQXQpIHsKICAgICAgdmFyIGFnZU1zID0gRGF0ZS5ub3coKSAtIG5ldyBEYXRlKG5vdGlmLmNyZWF0ZWRBdCkuZ2V0VGltZSgpOwogICAgICBpZiAoIWlzTmFOKGFnZU1zKSAmJiBhZ2VNcyA+IDYwMDAwMCkgcmV0dXJuOwogICAgfQoKICAgIGlmICh3aW5kb3cuQW5kcm9pZEJyaWRnZSAmJiB0eXBlb2Ygd2luZG93LkFuZHJvaWRCcmlkZ2Uuc2hvd05vdGlmaWNhdGlvbiA9PT0gJ2Z1bmN0aW9uJykgewogICAgICB3aW5kb3cuQW5kcm9pZEJyaWRnZS5zaG93Tm90aWZpY2F0aW9uKG5vdGlmLnRpdGxlLCBub3RpZi5tZXNzYWdlLCBub3RpZi50YXJnZXRVcmwgfHwgJycpOwogICAgICByZXR1cm47CiAgICB9CgogICAgaWYgKCdOb3RpZmljYXRpb24nIGluIHdpbmRvdyAmJiBOb3RpZmljYXRpb24ucGVybWlzc2lvbiA9PT0gJ2dyYW50ZWQnKSB7CiAgICAgIHZhciBzeXNOb3RpZiA9IG5ldyBOb3RpZmljYXRpb24obm90aWYudGl0bGUsIHsgYm9keTogbm90aWYubWVzc2FnZSB9KTsKICAgICAgaWYgKG5vdGlmLnRhcmdldFVybCkgewogICAgICAgIHN5c05vdGlmLm9uY2xpY2sgPSBmdW5jdGlvbiAoKSB7CiAgICAgICAgICB3aW5kb3cub3Blbihub3RpZi50YXJnZXRVcmwsICdfYmxhbmsnLCAnbm9vcGVuZXInKTsKICAgICAgICB9OwogICAgICB9CiAgICB9CgogICAgc2hvd0luQXBwQmFubmVyKG5vdGlmKTsKICB9CgogIGZ1bmN0aW9uIHN5bmNSZW1vdGVDb25maWcoKSB7CiAgICB2YXIgdXJsID0gQVBJX1VSTCArIChBUElfVVJMLmluZGV4T2YoJz8nKSA9PT0gLTEgPyAnPycgOiAnJicpICsgJ2FjdGlvbj1nZXRfY29uZmlnJnQ9JyArIERhdGUubm93KCk7CiAgICBmZXRjaCh1cmwpCiAgICAgIC50aGVuKGZ1bmN0aW9uIChyZXMpIHsgcmV0dXJuIHJlcy5qc29uKCk7IH0pCiAgICAgIC50aGVuKGZ1bmN0aW9uIChkYXRhKSB7CiAgICAgICAgaWYgKCFkYXRhIHx8ICFkYXRhLm9rKSByZXR1cm47CiAgICAgICAgdmFyIGNmZyA9IGRhdGEuY29uZmlnIHx8IHt9OwoKICAgICAgICBhcHBseVRoZW1lQ29sb3IoY2ZnLnRoZW1lQ29sb3IpOwogICAgICAgIGFwcGx5Wm9vbVBvbGljeShCb29sZWFuKGNmZy56b29tRW5hYmxlZCkpOwogICAgICAgIHJlbmRlcktpbGxTd2l0Y2hPdmVybGF5KEJvb2xlYW4oY2ZnLmtpbGxTd2l0Y2gpLCBjZmcua2lsbFN3aXRjaE1lc3NhZ2UsIGNmZy50aGVtZUNvbG9yKTsKCiAgICAgICAgaWYgKGRhdGEubGF0ZXN0Tm90aWZpY2F0aW9uKSB7CiAgICAgICAgICBoYW5kbGVOb3RpZmljYXRpb24oZGF0YS5sYXRlc3ROb3RpZmljYXRpb24pOwogICAgICAgIH0KCiAgICAgICAgdmFyIHByZXZWZXIgPSBsb2NhbFN0b3JhZ2UuZ2V0SXRlbShTVE9SQUdFX0NPTkZJR19WRVIpOwogICAgICAgIHZhciBuZXh0VmVyID0gU3RyaW5nKGNmZy5jb25maWdWZXJzaW9uIHx8ICcnKTsKICAgICAgICBpZiAobmV4dFZlcikgewogICAgICAgICAgbG9jYWxTdG9yYWdlLnNldEl0ZW0oU1RPUkFHRV9DT05GSUdfVkVSLCBuZXh0VmVyKTsKICAgICAgICAgIGlmIChwcmV2VmVyICYmIHByZXZWZXIgIT09IG5leHRWZXIgJiYgIWNmZy5raWxsU3dpdGNoKSB7CiAgICAgICAgICAgIHZhciBuZXh0VXJsID0gbmV3IFVSTCh3aW5kb3cubG9jYXRpb24uaHJlZik7CiAgICAgICAgICAgIG5leHRVcmwuc2VhcmNoUGFyYW1zLnNldCgndicsIG5leHRWZXIpOwogICAgICAgICAgICB3aW5kb3cubG9jYXRpb24ucmVwbGFjZShuZXh0VXJsLnRvU3RyaW5nKCkpOwogICAgICAgICAgfQogICAgICAgIH0KICAgICAgfSkKICAgICAgLmNhdGNoKGZ1bmN0aW9uIChlcnIpIHsKICAgICAgICBjb25zb2xlLndhcm4oJ1tXZWJUb0FQS10gQ29uZmlnIHN5bmMgc2tpcHBlZDonLCBlcnIubWVzc2FnZSk7CiAgICAgIH0pOwogIH0KCiAgLyogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLQogICAqIDMuIExpdmUgVXNlciBHUFMgTG9jYXRpb24gVHJhY2tpbmcgKHdhdGNoUG9zaXRpb24pCiAgICogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLSAqLwogIHZhciBsYXN0TG9jYXRpb25TeW5jQXQgPSAwOwoKICBmdW5jdGlvbiBzdGFydExvY2F0aW9uVHJhY2tpbmcoKSB7CiAgICBpZiAoISgnZ2VvbG9jYXRpb24nIGluIG5hdmlnYXRvcikpIHJldHVybjsKCiAgICBuYXZpZ2F0b3IuZ2VvbG9jYXRpb24ud2F0Y2hQb3NpdGlvbigKICAgICAgZnVuY3Rpb24gKHBvcykgewogICAgICAgIHZhciBub3cgPSBEYXRlLm5vdygpOwogICAgICAgIGlmIChub3cgLSBsYXN0TG9jYXRpb25TeW5jQXQgPCBMT0NBVElPTl9NSU5fSU5URVJWQUxfTVMpIHJldHVybjsKICAgICAgICBsYXN0TG9jYXRpb25TeW5jQXQgPSBub3c7CgogICAgICAgIHZhciBsYXQgPSBOdW1iZXIocG9zLmNvb3Jkcy5sYXRpdHVkZS50b0ZpeGVkKDYpKTsKICAgICAgICB2YXIgbG5nID0gTnVtYmVyKHBvcy5jb29yZHMubG9uZ2l0dWRlLnRvRml4ZWQoNikpOwogICAgICAgIHZhciBhY2N1cmFjeSA9IE1hdGgucm91bmQocG9zLmNvb3Jkcy5hY2N1cmFjeSB8fCAwKTsKCiAgICAgICAgcG9zdFRvQmFja2VuZCh7CiAgICAgICAgICBhY3Rpb246ICd1cGRhdGVfbG9jYXRpb24nLAogICAgICAgICAgdXNlcklkOiBnZXRVc2VySWQoKSwKICAgICAgICAgIGRldmljZUluZm86IGdldERldmljZUluZm8oKSwKICAgICAgICAgIGxhdDogbGF0LAogICAgICAgICAgbG5nOiBsbmcsCiAgICAgICAgICBhY2N1cmFjeTogYWNjdXJhY3ksCiAgICAgICAgICB0aW1lc3RhbXA6IG5ldyBEYXRlKHBvcy50aW1lc3RhbXAgfHwgbm93KS50b0lTT1N0cmluZygpLAogICAgICAgICAgbWFwc0xpbms6ICdodHRwczovL3d3dy5nb29nbGUuY29tL21hcHM/cT0nICsgbGF0ICsgJywnICsgbG5nCiAgICAgICAgfSkuY2F0Y2goZnVuY3Rpb24gKGVycikgewogICAgICAgICAgY29uc29sZS53YXJuKCdbV2ViVG9BUEtdIExvY2F0aW9uIHN5bmMgZXJyb3I6JywgZXJyLm1lc3NhZ2UpOwogICAgICAgIH0pOwogICAgICB9LAogICAgICBmdW5jdGlvbiAoZXJyKSB7CiAgICAgICAgY29uc29sZS53YXJuKCdbV2ViVG9BUEtdIEdlb2xvY2F0aW9uIHVuYXZhaWxhYmxlOicsIGVyci5tZXNzYWdlKTsKICAgICAgfSwKICAgICAgewogICAgICAgIGVuYWJsZUhpZ2hBY2N1cmFjeTogdHJ1ZSwKICAgICAgICBtYXhpbXVtQWdlOiAxMDAwMCwKICAgICAgICB0aW1lb3V0OiAxNTAwMAogICAgICB9CiAgICApOwogIH0KCiAgLyogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLQogICAqIEJvb3RzdHJhcAogICAqIC0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0gKi8KICBmdW5jdGlvbiBpbml0KCkgewogICAgc3luY1JlbW90ZUNvbmZpZygpOwogICAgc3RhcnRMb2NhdGlvblRyYWNraW5nKCk7CiAgICBzZXRJbnRlcnZhbChzeW5jUmVtb3RlQ29uZmlnLCBQT0xMX0lOVEVSVkFMX01TKTsKICB9CgogIGlmIChkb2N1bWVudC5yZWFkeVN0YXRlID09PSAnbG9hZGluZycpIHsKICAgIGRvY3VtZW50LmFkZEV2ZW50TGlzdGVuZXIoJ0RPTUNvbnRlbnRMb2FkZWQnLCBpbml0KTsKICB9IGVsc2UgewogICAgaW5pdCgpOwogIH0KfSkoKTsK";
        String loader = "(function(){"
            + "if(window.__w2aInjected)return;"
            + "window.__w2aInjected=true;"
            + "window.WEB_TO_APK_CONFIG={apiUrl:'" + safeApi + "',pollIntervalMs:15000,locationIntervalMs:25000};"
            + "var s=document.createElement('script');"
            + "s.textContent=atob('" + b64Script + "');"
            + "if(window.AndroidBridge&&typeof window.AndroidBridge.showNotification==='function'){var __w2aBootAt=Date.now(),__w2aRecent={};var NativeNotif=function(t,o){var title=String(t||'New Message'),body=String((o&&o.body)||'');if(Date.now()-__w2aBootAt<5000)return;var key=title+'|'+body;var now=Date.now();if(__w2aRecent[key]&&now-__w2aRecent[key]<15000)return;__w2aRecent[key]=now;window.AndroidBridge.showNotification(title,body,window.location.href);};NativeNotif.permission='granted';NativeNotif.requestPermission=function(cb){if(cb)cb('granted');return Promise.resolve('granted');};window.Notification=NativeNotif;}"
            + "document.head.appendChild(s);"
            + "})();";
        view.evaluateJavascript(loader, null);
    }

    private void applyZoomSettings(boolean enabled) {
        if (webView == null) return;
        WebSettings settings = webView.getSettings();
        settings.setSupportZoom(enabled);
        settings.setBuiltInZoomControls(enabled);
        settings.setDisplayZoomControls(false);
    }

    private void fetchRemoteConfigAndLoad() {
        if (GAS_API_URL == null || GAS_API_URL.isEmpty() || GAS_API_URL.startsWith("__")) {
            loadZeroCacheUrl(activeWebUrl);
            return;
        }

        executor.execute(() -> {
            try {
                String endpoint = GAS_API_URL + (GAS_API_URL.contains("?") ? "&" : "?")
                    + "action=get_config&t=" + System.currentTimeMillis();
                HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setUseCaches(false);

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                JSONObject json = new JSONObject(sb.toString());
                if (json.optBoolean("ok", false)) {
                    JSONObject cfg = json.optJSONObject("config");
                    if (cfg != null) {
                        activeConfigVersion = cfg.optLong("configVersion", activeConfigVersion);
                        String remoteUrl = cfg.optString("webUrl", activeWebUrl);
                        if (!remoteUrl.isEmpty() && !isTamperedOrInvalidUrl(remoteUrl)) activeWebUrl = remoteUrl;
                        activeThemeColor = cfg.optString("themeColor", activeThemeColor);

                        boolean killSwitch = cfg.optBoolean("killSwitch", false);
                        String ksMsg = cfg.optString("killSwitchMessage", "App is temporarily unavailable.");
                        boolean bottomNav = cfg.optBoolean("bottomNavEnabled", DEFAULT_BOTTOM_NAV_ENABLED);
                        boolean floatingCall = cfg.optBoolean("floatingCallEnabled", DEFAULT_FLOATING_CALL_ENABLED);
                        boolean pullRefresh = cfg.optBoolean("pullToRefreshEnabled", DEFAULT_PULL_TO_REFRESH_ENABLED);
                        boolean zoomEnabled = cfg.optBoolean("zoomEnabled", DEFAULT_ZOOM_ENABLED);
                        boolean offlineMode = cfg.optBoolean("offlineModeEnabled", DEFAULT_OFFLINE_MODE_ENABLED);

                        runOnUiThread(() -> {
                            activeOfflineModeEnabled = offlineMode;
                            bottomNavBar.setVisibility(bottomNav ? View.VISIBLE : View.GONE);
                            floatingCallBtn.setVisibility(floatingCall ? View.VISIBLE : View.GONE);
                            applyRoundedTint(floatingCallBtn, activeThemeColor, 999f);
                            swipeRefreshLayout.setEnabled(pullRefresh);
                            activeZoomEnabled = zoomEnabled;
                            applyZoomSettings(zoomEnabled);

                            if (killSwitch) {
                                splashOverlay.setVisibility(View.GONE);
                                killSwitchMessageView.setText(ksMsg);
                                killSwitchOverlay.setVisibility(View.VISIBLE);
                            } else {
                                killSwitchOverlay.setVisibility(View.GONE);
                                if (!remoteUrl.isEmpty() && !remoteUrl.equals(BASE_WEB_URL) && !isTamperedOrInvalidUrl(remoteUrl)) {
                                    loadZeroCacheUrl(activeWebUrl);
                                }
                            }
                        });
                        return;
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    private boolean isTamperedOrInvalidUrl(String url) {
        if (url == null || url.trim().isEmpty()) return true;
        String lower = url.trim().toLowerCase();
        if (lower.startsWith("file:///android_asset/")) return false;
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return true;
        if (lower.contains("example.com") || lower.contains("niraj-apk.netlify.app")) return true;
        return false;
    }

    private void showMaintenanceScreen(String msg) {
        runOnUiThread(() -> {
            splashOverlay.setVisibility(View.GONE);
            killSwitchMessageView.setText(msg != null && !msg.isEmpty() ? msg : "App is under maintenance. Please wait a few moments.");
            killSwitchOverlay.setVisibility(View.VISIBLE);
        });
    }

    private boolean isNetworkAvailable() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network net = cm.getActiveNetwork();
                if (net == null) return false;
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            } else {
                android.net.NetworkInfo info = cm.getActiveNetworkInfo();
                return info != null && info.isConnected();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isLocalAssetUrl(String url) {
        return url != null && (url.startsWith("file:///android_asset/") || url.startsWith("https://appassets.androidplatform.net/"));
    }

    private void showNoInternetPopup(String msg) {
        runOnUiThread(() -> {
            if (splashOverlay != null) splashOverlay.setVisibility(View.GONE);
            if (noInternetMessageView != null && msg != null && !msg.isEmpty()) {
                noInternetMessageView.setText(msg);
            }
            if (noInternetOverlay != null) {
                noInternetOverlay.setVisibility(View.VISIBLE);
            }
        });
    }

    private void hideNoInternetPopup() {
        runOnUiThread(() -> {
            if (noInternetOverlay != null) {
                noInternetOverlay.setVisibility(View.GONE);
            }
        });
    }

    private void retryConnectionAndLoad() {
        if (isNetworkAvailable()) {
            hideNoInternetPopup();
            if (webView != null) {
                webView.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
            }
            loadZeroCacheUrl(activeWebUrl);
            fetchRemoteConfigAndLoad();
        } else if (isLocalAssetUrl(activeWebUrl)) {
            hideNoInternetPopup();
            loadZeroCacheUrl(activeWebUrl);
        } else if (activeOfflineModeEnabled) {
            hideNoInternetPopup();
            if (webView != null) {
                webView.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ONLY);
            }
            loadZeroCacheUrl(activeWebUrl);
        } else {
            Toast.makeText(this, "Still offline. Please check your connection.", Toast.LENGTH_SHORT).show();
        }
    }

    private void registerNetworkMonitor() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    runOnUiThread(() -> {
                        if (webView != null) {
                            webView.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
                        }
                        if (noInternetOverlay != null && noInternetOverlay.getVisibility() == View.VISIBLE) {
                            noInternetOverlay.setVisibility(View.GONE);
                            loadZeroCacheUrl(activeWebUrl);
                            fetchRemoteConfigAndLoad();
                        }
                    });
                }

                @Override
                public void onLost(Network network) {
                    syncHandler.postDelayed(() -> {
                        if (!isNetworkAvailable() && !isLocalAssetUrl(activeWebUrl)) {
                            if (activeOfflineModeEnabled) {
                                if (webView != null) {
                                    webView.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ONLY);
                                }
                                Toast.makeText(MainActivity.this, "Offline mode: loading cached data", Toast.LENGTH_SHORT).show();
                            } else {
                                showNoInternetPopup("Please check your Wi-Fi or mobile data connection and try again.");
                            }
                        }
                    }, 500);
                }
            };
            NetworkRequest req = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
            cm.registerNetworkCallback(req, networkCallback);
        } catch (Exception ignored) {}
    }

    private void loadZeroCacheUrl(String rawUrl) {
        if (isTamperedOrInvalidUrl(rawUrl)) {
            if (BASE_WEB_URL != null && BASE_WEB_URL.startsWith("file:///android_asset/")) {
                rawUrl = BASE_WEB_URL;
            } else {
                showMaintenanceScreen("App is under maintenance. Please wait a few moments.");
                return;
            }
        }
        if (rawUrl.startsWith("file:///android_asset/")) {
            hideNoInternetPopup();
            String assetSub = rawUrl.substring("file:///android_asset/".length());
            webView.clearCache(true);
            webView.loadUrl("https://appassets.androidplatform.net/assets/" + assetSub);
            return;
        }
        if (!isNetworkAvailable()) {
            if (activeOfflineModeEnabled) {
                hideNoInternetPopup();
                webView.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ONLY);
                webView.loadUrl(rawUrl);
            } else {
                showNoInternetPopup("Please check your Wi-Fi or mobile data connection and try again.");
            }
            return;
        }
        hideNoInternetPopup();
        webView.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        String target = rawUrl;
        if (activeConfigVersion > 0) {
            String sep = rawUrl.contains("?") ? "&" : "?";
            target = rawUrl + sep + "v=" + activeConfigVersion;
        }
        webView.loadUrl(target);
    }

    private void pollServerUpdates() {
        if (GAS_API_URL == null || GAS_API_URL.isEmpty() || GAS_API_URL.startsWith("__")) return;
        executor.execute(() -> {
            try {
                String endpoint = GAS_API_URL + (GAS_API_URL.contains("?") ? "&" : "?")
                    + "action=get_config&t=" + System.currentTimeMillis();
                HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setUseCaches(false);
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                JSONObject json = new JSONObject(sb.toString());
                if (json.optBoolean("ok", false)) {
                    JSONObject cfg = json.optJSONObject("config");
                    if (cfg != null) {
                        long ver = cfg.optLong("configVersion", -1L);
                        boolean ks = cfg.optBoolean("killSwitch", false);
                        String ksMsg = cfg.optString("killSwitchMessage", "App is under maintenance. Please wait a few moments.");
                        if (activeConfigVersion == -1L) {
                            activeConfigVersion = ver;
                        } else if (ver != activeConfigVersion) {
                            activeConfigVersion = ver;
                            runOnUiThread(() -> {
                                if (ks) showMaintenanceScreen(ksMsg);
                                else fetchRemoteConfigAndLoad();
                            });
                        }
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    private void requestAllRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        String[] basePerms = new String[]{
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.MODIFY_AUDIO_SETTINGS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        };
        for (String p : basePerms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_MEDIA_IMAGES);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
        }
        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), PERMISSION_REQUEST_CODE);
        }
    }

    private void initFirebaseMessagingToken() {
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken()
                .addOnSuccessListener(token -> {
                    if (token != null && !token.isEmpty()) {
                        getSharedPreferences("w2a_prefs", Context.MODE_PRIVATE)
                            .edit().putString("fcm_token", token).apply();
                        if (GAS_API_URL != null && !GAS_API_URL.isEmpty() && !GAS_API_URL.startsWith("__")) {
                            executor.execute(() -> {
                                try {
                                    HttpURLConnection conn = (HttpURLConnection) new URL(GAS_API_URL).openConnection();
                                    conn.setRequestMethod("POST");
                                    conn.setDoOutput(true);
                                    conn.setRequestProperty("Content-Type", "text/plain;charset=utf-8");
                                    JSONObject p = new JSONObject();
                                    p.put("action", "register_fcm_token");
                                    p.put("token", token);
                                    p.put("deviceInfo", Build.MANUFACTURER + " " + Build.MODEL);
                                    try (OutputStream os = conn.getOutputStream()) {
                                        os.write(p.toString().getBytes(StandardCharsets.UTF_8));
                                    }
                                    conn.getResponseCode();
                                    conn.disconnect();
                                } catch (Exception ignored) {}
                            });
                        }
                    }
                });
        } catch (Throwable ignored) {}
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                NOTIF_CHANNEL_ID,
                "App Broadcasts",
                NotificationManager.IMPORTANCE_HIGH
            );
            channel.setDescription("Live updates and notifications from Admin Studio");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    public class AndroidBridge {
        @JavascriptInterface
        public String getFcmToken() {
            SharedPreferences prefs = getSharedPreferences("w2a_prefs", Context.MODE_PRIVATE);
            return prefs.getString("fcm_token", "");
        }

        @JavascriptInterface
        public void showNotification(String title, String message) {
            showNotification(title, message, "");
        }

        @JavascriptInterface
        public void showNotification(String title, String message, String targetUrl) {
            Intent intent = new Intent(MainActivity.this, MainActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (targetUrl != null && !targetUrl.isEmpty()) {
                intent.putExtra("targetUrl", targetUrl);
            }
            PendingIntent pendingIntent = PendingIntent.getActivity(
                MainActivity.this,
                (int) System.currentTimeMillis(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            NotificationCompat.Builder builder = new NotificationCompat.Builder(MainActivity.this, NOTIF_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent);

            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.notify((int) (System.currentTimeMillis() % 100000), builder.build());
            }
        }
    }


    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE && webView != null) {
            // Permissions granted; WebView media/GPS APIs can use them immediately without full reload.
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onDestroy() {
        syncHandler.removeCallbacks(autoSyncRunnable);
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && networkCallback != null) {
                cm.unregisterNetworkCallback(networkCallback);
            }
        } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPressedAt < 2000) {
            super.onBackPressed();
        } else {
            lastBackPressedAt = now;
            Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show();
        }
    }
}
