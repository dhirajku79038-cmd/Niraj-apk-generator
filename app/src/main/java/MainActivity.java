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
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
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
import android.webkit.WebResourceRequest;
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
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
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

    private static final int PERMISSION_REQUEST_CODE = 1001;
    private static final String NOTIF_CHANNEL_ID = "webtoapk_broadcast_channel";

    private WebView webView;
    private SwipeRefreshLayout swipeRefreshLayout;
    private LinearLayout bottomNavBar;
    private Button floatingCallBtn;
    private FrameLayout splashOverlay;
    private LinearLayout killSwitchOverlay;
    private TextView killSwitchMessageView;

    private ValueCallback<Uri[]> filePathCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private String activeWebUrl = BASE_WEB_URL;
    private String activeThemeColor = DEFAULT_THEME_COLOR;
    private boolean activeZoomEnabled = DEFAULT_ZOOM_ENABLED;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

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

        String launchTarget = getIntent().getStringExtra("targetUrl");
        if (launchTarget != null && !launchTarget.isEmpty()) {
            loadZeroCacheUrl(launchTarget);
        } else {
            fetchRemoteConfigAndLoad();
        }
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
        ksTitle.setText("Service Temporarily Paused");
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
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        webView.clearCache(true);
        webView.clearHistory();

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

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
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (swipeRefreshLayout.isRefreshing()) {
                    swipeRefreshLayout.setRefreshing(false);
                }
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


    private void injectClientSync(WebView view) {
        if (GAS_API_URL == null || GAS_API_URL.isEmpty() || GAS_API_URL.startsWith("__")) return;
        String safeApi = GAS_API_URL.replace("\\", "\\\\").replace("'", "\\'");
        String b64Script = "LyoqCiAqIFdlYi10by1BUEsgU3R1ZGlvIOKAlCBDbGllbnQgU3luYyAmIExpdmUgVGVsZW1ldHJ5IFNjcmlwdCAoY2xpZW50LXN5bmMuanMpCiAqIEVtYmVkIGluIHlvdXIgaG9zdGVkIHdlYiBhcHAgKE5ldGxpZnkvVmVyY2VsL2V0Yy4pIGJlZm9yZSA8L2JvZHk+OgogKiA8c2NyaXB0IHNyYz0iY2xpZW50LXN5bmMuanMiIGRhdGEtYXBpPSJZT1VSX0dPT0dMRV9BUFBTX1NDUklQVF9XRUJfQVBQX1VSTCI+PC9zY3JpcHQ+CiAqLwooZnVuY3Rpb24gKCkgewogICd1c2Ugc3RyaWN0JzsKCiAgdmFyIGN1cnJlbnRTY3JpcHQgPSBkb2N1bWVudC5jdXJyZW50U2NyaXB0OwogIHZhciBnbG9iYWxDZmcgPSB3aW5kb3cuV0VCX1RPX0FQS19DT05GSUcgfHwge307CiAgdmFyIEFQSV9VUkwgPSBnbG9iYWxDZmcuYXBpVXJsIHx8IChjdXJyZW50U2NyaXB0ICYmIGN1cnJlbnRTY3JpcHQuZ2V0QXR0cmlidXRlKCdkYXRhLWFwaScpKSB8fCAnaHR0cHM6Ly9zY3JpcHQuZ29vZ2xlLmNvbS9tYWNyb3Mvcy9BS2Z5Y2J5NlBUOEJWZVg3M0M5ZVZQNzl5V2Q1LUNIZ1lzU1FPeEtFMXNycWxXNGhJbi1QSFU1aU1zeXFXMl9MZ2xOcVlSaWk1QS9leGVjJzsKICB2YXIgUE9MTF9JTlRFUlZBTF9NUyA9IE51bWJlcihnbG9iYWxDZmcucG9sbEludGVydmFsTXMgfHwgMTUwMDApOwogIHZhciBMT0NBVElPTl9NSU5fSU5URVJWQUxfTVMgPSBOdW1iZXIoZ2xvYmFsQ2ZnLmxvY2F0aW9uSW50ZXJ2YWxNcyB8fCAyNTAwMCk7CgogIGlmICghQVBJX1VSTCkgewogICAgY29uc29sZS53YXJuKCdbV2ViVG9BUEtdIE1pc3NpbmcgR29vZ2xlIEFwcHMgU2NyaXB0IEFQSSBVUkwuJyk7CiAgICByZXR1cm47CiAgfQoKICB2YXIgU1RPUkFHRV9VU0VSX0lEID0gJ3cyYV91c2VyX2lkJzsKICB2YXIgU1RPUkFHRV9DT05GSUdfVkVSID0gJ3cyYV9jb25maWdfdmVyc2lvbic7CiAgdmFyIFNUT1JBR0VfTEFTVF9OT1RJRiA9ICd3MmFfbGFzdF9ub3RpZl9pZCc7CgogIGZ1bmN0aW9uIGdldFVzZXJJZCgpIHsKICAgIHZhciB1aWQgPSBsb2NhbFN0b3JhZ2UuZ2V0SXRlbShTVE9SQUdFX1VTRVJfSUQpOwogICAgaWYgKCF1aWQpIHsKICAgICAgdWlkID0gJ3Vzcl8nICsgTWF0aC5yYW5kb20oKS50b1N0cmluZygzNikuc2xpY2UoMiwgMTApICsgJ18nICsgRGF0ZS5ub3coKS50b1N0cmluZygzNik7CiAgICAgIGxvY2FsU3RvcmFnZS5zZXRJdGVtKFNUT1JBR0VfVVNFUl9JRCwgdWlkKTsKICAgIH0KICAgIHJldHVybiB1aWQ7CiAgfQoKICBmdW5jdGlvbiBnZXREZXZpY2VJbmZvKCkgewogICAgdmFyIHVhID0gbmF2aWdhdG9yLnVzZXJBZ2VudCB8fCAnVW5rbm93bic7CiAgICB2YXIgaXNBcGsgPSBCb29sZWFuKHdpbmRvdy5BbmRyb2lkQnJpZGdlKSB8fCAvd3ZcKS9pLnRlc3QodWEpOwogICAgdmFyIHBsYXRmb3JtID0gL0FuZHJvaWQvaS50ZXN0KHVhKSA/ICdBbmRyb2lkJyA6ICgvaVBob25lfGlQYWQvaS50ZXN0KHVhKSA/ICdpT1MnIDogJ0Rlc2t0b3AnKTsKICAgIHZhciBtb2RlbE1hdGNoID0gdWEubWF0Y2goL0FuZHJvaWRcc1tcZC5dKztccyhbXjspXSspLyk7CiAgICB2YXIgbW9kZWwgPSBtb2RlbE1hdGNoID8gbW9kZWxNYXRjaFsxXS50cmltKCkgOiBwbGF0Zm9ybTsKICAgIHJldHVybiAoaXNBcGsgPyAnQVBLLycgOiAnV2ViLycpICsgbW9kZWwgKyAnICgnICsgd2luZG93LnNjcmVlbi53aWR0aCArICd4JyArIHdpbmRvdy5zY3JlZW4uaGVpZ2h0ICsgJyknOwogIH0KCiAgZnVuY3Rpb24gcG9zdFRvQmFja2VuZChwYXlsb2FkKSB7CiAgICByZXR1cm4gZmV0Y2goQVBJX1VSTCwgewogICAgICBtZXRob2Q6ICdQT1NUJywKICAgICAgaGVhZGVyczogeyAnQ29udGVudC1UeXBlJzogJ3RleHQvcGxhaW47Y2hhcnNldD11dGYtOCcgfSwKICAgICAgYm9keTogSlNPTi5zdHJpbmdpZnkocGF5bG9hZCkKICAgIH0pLnRoZW4oZnVuY3Rpb24gKHJlcykgewogICAgICByZXR1cm4gcmVzLmpzb24oKTsKICAgIH0pOwogIH0KCiAgLyogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLQogICAqIDEuIEtpbGwtU3dpdGNoICYgRHluYW1pYyBUaGVtZSAvIENvbmZpZyBTeW5jCiAgICogLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLS0tLSAqLwogIGZ1bmN0aW9uIHJlbmRlcktpbGxTd2l0Y2hPdmVybGF5KGFjdGl2ZSwgbWVzc2FnZSwgdGhlbWVDb2xvcikgewogICAgdmFyIGV4aXN0aW5nID0gZG9jdW1lbnQuZ2V0RWxlbWVudEJ5SWQoJ3cyYS1raWxsc3dpdGNoLW92ZXJsYXknKTsKICAgIGlmICghYWN0aXZlKSB7CiAgICAgIGlmIChleGlzdGluZykgZXhpc3RpbmcucmVtb3ZlKCk7CiAgICAgIGRvY3VtZW50LmRvY3VtZW50RWxlbWVudC5zdHlsZS5vdmVyZmxvdyA9ICcnOwogICAgICByZXR1cm47CiAgICB9CgogICAgaWYgKCFleGlzdGluZykgewogICAgICBleGlzdGluZyA9IGRvY3Vt
