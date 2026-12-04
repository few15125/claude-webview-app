package claude.ai;

import android.app.Activity;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.URLUtil;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {

    private static final String TARGET_URL = "https://claude.ai";
    private static final int WEBVIEW_ID = 0x22b8;          // 8888
    private static final int CUSTOM_VIEW_ID = 0x270f;      // 9999
    private static final int FULLSCREEN_UI_FLAGS = 0x1706;
    private static final float PULL_REFRESH_THRESHOLD_DP = 140.0f;
    private static final int DARK_BACKGROUND = 0xFF121212;
    private static final String BRIDGE_NAME = "AndroidShell";

    // Dipasang sekali per halaman: melaporkan warna latar halaman (untuk status bar)
    // dan apakah sentuhan dimulai pada konten yang sudah berada di paling atas.
    private static final String PAGE_SCRIPT = "(function(){"
            + "if(window.__shellInstalled||!window.AndroidShell)return;window.__shellInstalled=true;"
            + "var c=document.createElement('canvas');c.width=c.height=1;"
            + "var x=c.getContext('2d',{willReadFrequently:true}),last='',timer;"
            + "function report(){var els=[document.body,document.documentElement];"
            + "for(var i=0;i<els.length;i++){if(!els[i])continue;"
            + "x.clearRect(0,0,1,1);x.fillStyle='rgba(0,0,0,0)';"
            + "x.fillStyle=getComputedStyle(els[i]).backgroundColor;x.fillRect(0,0,1,1);"
            + "var d=x.getImageData(0,0,1,1).data;if(d[3]<250)continue;"
            + "var k=d[0]+','+d[1]+','+d[2];"
            + "if(k!==last){last=k;AndroidShell.setBarColor(d[0],d[1],d[2]);}return;}}"
            + "function schedule(){clearTimeout(timer);timer=setTimeout(report,250);}"
            + "var o=new MutationObserver(schedule),f={attributes:true,attributeFilter:['class','style','data-theme','data-mode']};"
            + "o.observe(document.documentElement,f);if(document.body)o.observe(document.body,f);"
            + "matchMedia('(prefers-color-scheme: dark)').addEventListener('change',schedule);"
            + "document.addEventListener('touchstart',function(e){var n=e.target,top=true;"
            + "while(n&&n.nodeType===1){if(n.scrollTop>0){top=false;break;}n=n.parentElement;}"
            + "AndroidShell.setAtTop(top);},{capture:true,passive:true});"
            + "document.addEventListener('click',function(e){var a=e.target.closest&&e.target.closest('a[download]');"
            + "if(a)window.__shellName=a.download;},true);"
            + "var click=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){"
            + "if(this.download)window.__shellName=this.download;return click.apply(this,arguments);};"
            + "report();schedule();"
            + "})()";

    // Domain yang diizinkan tetap berjalan di dalam WebView (termasuk alur login OAuth umum)
    private static final Set<String> ALLOWED_AUTH_HOSTS = new HashSet<>(Arrays.asList(
            "accounts.google.com",
            "accounts.youtube.com",
            "appleid.apple.com",
            "auth0.com",
            "login.microsoftonline.com"
    ));

    private MainBinding binding;
    private Dialog popupDialog;
    private WebView mainWebView;
    private volatile boolean touchStartedAtTop;
    private static final int REQUEST_SAVE_FILE = 1001;
    private byte[] pendingFile;
    private static final int REQUEST_PICK_FILE = 1002;
    private ValueCallback<Uri[]> fileCallback;
    private int currentBarColor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = MainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applySystemBarColor(isSystemDarkMode() ? DARK_BACKGROUND : Color.WHITE);
        initializeLogic(savedInstanceState);
    }

    private boolean isSystemDarkMode() {
        int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    // Menyamakan warna status bar & navigation bar, termasuk warna ikonnya
    @SuppressWarnings("deprecation")
    private void applySystemBarColor(int color) {
        currentBarColor = color;
        Window window = getWindow();
        boolean light = (Color.red(color) * 299 + Color.green(color) * 587
                + Color.blue(color) * 114) / 1000 > 150;
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);

        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        // Ikon gelap baru didukung sejak API 23 (status bar) dan API 26 (navigation bar)
        if (Build.VERSION.SDK_INT >= 23) {
            window.setStatusBarColor(color);
            if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        } else {
            window.setStatusBarColor(light ? Color.BLACK : color);
        }
        if (Build.VERSION.SDK_INT >= 26) {
            window.setNavigationBarColor(color);
            if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        } else {
            window.setNavigationBarColor(light ? Color.BLACK : color);
        }
        decor.setSystemUiVisibility(flags);
    }

    // Hanya mengubah tampilan; sengaja tidak membuka akses ke data perangkat
    private final class ShellBridge {
        @JavascriptInterface
        public void setBarColor(final int r, final int g, final int b) {
            runOnUiThread(() -> {
                if (mainWebView == null) return;
                int color = Color.rgb(r, g, b);
                mainWebView.setBackgroundColor(color);
                applySystemBarColor(color);
            });
        }

        @JavascriptInterface
        public void saveFile(final String name, final String mimeType, String base64) {
            final byte[] data = Base64.decode(base64, Base64.DEFAULT);
            runOnUiThread(() -> askSaveLocation(name, mimeType, data));
        }

        @JavascriptInterface
        public void downloadFailed() {
            runOnUiThread(() -> showMessage("Gagal mengunduh file"));
        }

        @JavascriptInterface
        public void setAtTop(boolean atTop) {
            touchStartedAtTop = atTop;
        }
    }

    private void configureCookieManager(WebView webView) {
        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cookieManager.setAcceptThirdPartyCookies(webView, true);
        }
    }

    private boolean isSameOrSubHost(String targetHost, String referenceHost) {
        if (targetHost == null || referenceHost == null) {
            return false;
        }
        return targetHost.equalsIgnoreCase(referenceHost)
                || targetHost.toLowerCase().endsWith("." + referenceHost.toLowerCase());
    }

    private boolean isAllowedInWebView(String targetUrl, String primaryHost) {
        if (targetUrl == null) {
            return false;
        }
        Uri uri = Uri.parse(targetUrl);
        String scheme = uri.getScheme();
        if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            return false;
        }

        String targetHost = uri.getHost();
        if (targetHost == null) {
            return false;
        }

        if (isSameOrSubHost(targetHost, primaryHost)) {
            return true;
        }

        for (String authHost : ALLOWED_AUTH_HOSTS) {
            if (isSameOrSubHost(targetHost, authHost)) {
                return true;
            }
        }
        return false;
    }

    private void configureWebSettings(WebView webView) {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
    }

    private void initializeLogic(Bundle savedInstanceState) {
        final String host = Uri.parse(TARGET_URL).getHost();
        final ViewGroup decorView = (ViewGroup) getWindow().getDecorView();

        mainWebView = new WebView(this);
        mainWebView.setId(WEBVIEW_ID);
        mainWebView.setBackgroundColor(isSystemDarkMode() ? DARK_BACKGROUND : Color.WHITE);

        ViewGroup targetContainer = binding.getContainer();
        targetContainer.removeAllViews();
        targetContainer.addView(mainWebView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        configureCookieManager(mainWebView);
        configureWebSettings(mainWebView);
        mainWebView.addJavascriptInterface(new ShellBridge(), BRIDGE_NAME);

        mainWebView.setDownloadListener((url, userAgent, disposition, mimeType, length) -> {
            String guessed = URLUtil.guessFileName(url, disposition, mimeType);
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                downloadInPage(url, guessed);
            } else {
                downloadFromNetwork(url, userAgent, mimeType, guessed);
            }
        });

        mainWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String targetUrl) {
                if (isAllowedInWebView(targetUrl, host)) {
                    return false;
                }
                // Buka tautan eksternal di luar domain yang diizinkan ke aplikasi/browser luar
                openExternally(targetUrl);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String finishedUrl) {
                super.onPageFinished(view, finishedUrl);
                view.evaluateJavascript(PAGE_SCRIPT, null);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // Tanpa ini aplikasi ikut tertutup saat proses WebView dimatikan sistem
                if (view.getParent() != null) {
                    ((ViewGroup) view.getParent()).removeView(view);
                }
                view.destroy();
                mainWebView = null;
                recreate();
                return true;
            }
        });

        mainWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                WebView popupWebView = new WebView(MainActivity.this);
                configureCookieManager(popupWebView);
                configureWebSettings(popupWebView);

                dismissPopupDialog();

                popupDialog = new Dialog(MainActivity.this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
                popupDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
                popupDialog.setContentView(popupWebView);

                Window popupWindow = popupDialog.getWindow();
                if (popupWindow != null) {
                    popupWindow.setLayout(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT
                    );
                }

                popupWebView.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView pView, String popupUrl) {
                        if (popupUrl != null && host != null) {
                            String pHost = Uri.parse(popupUrl).getHost();
                            // Jika sudah kembali ke domain utama setelah OAuth, arahkan WebView utama dan tutup popup
                            if (isSameOrSubHost(pHost, host)) {
                                mainWebView.loadUrl(popupUrl);
                                dismissPopupDialog();
                                return true;
                            }
                        }
                        if (isAllowedInWebView(popupUrl, host)) {
                            return false;
                        }
                        // Tautan target="_blank" masuk lewat popup: teruskan ke browser
                        openExternally(popupUrl);
                        dismissPopupDialog();
                        return true;
                    }

                    @Override
                    public void onPageFinished(WebView pView, String finishedUrl) {
                        super.onPageFinished(pView, finishedUrl);
                        CookieManager.getInstance().flush();
                    }
                });

                popupWebView.setWebChromeClient(new WebChromeClient() {
                    @Override
                    public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback,
                                                     FileChooserParams params) {
                        return openFileChooser(callback, params);
                    }

                    @Override
                    public void onCloseWindow(WebView window) {
                        dismissPopupDialog();
                    }
                });

                popupDialog.setOnDismissListener(dialog -> {
                    CookieManager.getInstance().flush();
                    // Ditunda agar WebView tidak dihancurkan di tengah callback-nya sendiri
                    new Handler(Looper.getMainLooper()).post(popupWebView::destroy);
                });

                popupDialog.show();

                if (resultMsg != null && resultMsg.obj instanceof WebView.WebViewTransport) {
                    WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                    transport.setWebView(popupWebView);
                    resultMsg.sendToTarget();
                }
                return true;
            }

            @Override
            public void onCloseWindow(WebView window) {
                dismissPopupDialog();
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                return openFileChooser(callback, params);
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                view.setId(CUSTOM_VIEW_ID);
                view.setTag(callback);
                view.setBackgroundColor(0xFF000000);

                decorView.addView(view, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                ));
                decorView.setSystemUiVisibility(FULLSCREEN_UI_FLAGS);

                String js = "(function(){var e=document.fullscreenElement||document.webkitFullscreenElement,v=e&&e.tagName=='VIDEO'?e:(e||document).querySelector('video');return(v?v.videoHeight>=v.videoWidth:e&&e.clientHeight>=e.clientWidth)?1:6})()";
                mainWebView.evaluateJavascript(js, new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        int orientation = "1".equals(value)
                                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
                        MainActivity.this.setRequestedOrientation(orientation);
                    }
                });
            }

            @Override
            public void onHideCustomView() {
                View customView = decorView.findViewById(CUSTOM_VIEW_ID);
                if (customView != null) {
                    decorView.removeView(customView);
                    CustomViewCallback callback = (WebChromeClient.CustomViewCallback) customView.getTag();
                    if (callback != null) {
                        callback.onCustomViewHidden();
                    }
                    decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
                    restoreSystemBars();
                    MainActivity.this.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                }
            }
        });

        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final float threshold = PULL_REFRESH_THRESHOLD_DP * getResources().getDisplayMetrics().density;
        final float[] startX = new float[]{0f};
        final float[] startY = new float[]{-1.0f};

        mainWebView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                int pointerCount = event.getPointerCount();

                if (pointerCount > 1 || action == MotionEvent.ACTION_CANCEL) {
                    startY[0] = -1.0f;
                    return false;
                }

                if (action == MotionEvent.ACTION_DOWN) {
                    // Direset dulu; halaman akan mengisi ulang lewat ShellBridge.setAtTop
                    touchStartedAtTop = false;
                    startX[0] = event.getX();
                    startY[0] = v.getScrollY() == 0 ? event.getY() : -1.0f;
                } else if (action == MotionEvent.ACTION_UP) {
                    if (startY[0] >= 0f && touchStartedAtTop && v.getScrollY() == 0) {
                        float deltaY = event.getY() - startY[0];
                        float deltaX = Math.abs(event.getX() - startX[0]);
                        if (deltaY > (threshold + touchSlop) && deltaY > deltaX * 2) {
                            mainWebView.reload();
                        }
                    }
                    startY[0] = -1.0f;
                }
                return false;
            }
        });

        if (savedInstanceState == null || mainWebView.restoreState(savedInstanceState) == null) {
            mainWebView.loadUrl(TARGET_URL);
        }
    }

    private void restoreSystemBars() {
        applySystemBarColor(currentBarColor);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mainWebView != null) {
            mainWebView.saveState(outState);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mainWebView != null) {
            mainWebView.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (mainWebView != null) {
            mainWebView.onPause();
        }
        // Cukup disimpan saat aplikasi ditinggalkan, bukan di setiap halaman selesai dimuat
        CookieManager.getInstance().flush();
        super.onPause();
    }

    // File blob:/data: hanya bisa dibaca dari dalam halaman, lalu dikirim ke aplikasi
    private void downloadInPage(String url, String fallbackName) {
        String js = "(function(u,f){var n=window.__shellName||f;window.__shellName=null;"
                + "fetch(u).then(function(r){return r.blob();}).then(function(b){"
                + "var r=new FileReader();r.onload=function(){"
                + "AndroidShell.saveFile(n,b.type||'application/octet-stream',r.result.split(',')[1]||'');};"
                + "r.onerror=function(){AndroidShell.downloadFailed();};r.readAsDataURL(b);})"
                + ".catch(function(){AndroidShell.downloadFailed();});})("
                + JSONObject.quote(url) + "," + JSONObject.quote(fallbackName) + ")";
        mainWebView.evaluateJavascript(js, null);
    }

    private void downloadFromNetwork(String url, String userAgent, String mimeType, String name) {
        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) request.addRequestHeader("Cookie", cookies);
            request.addRequestHeader("User-Agent", userAgent);
            request.setMimeType(mimeType);
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            // Android 9 ke bawah butuh izin untuk folder Download publik, jadi pakai folder aplikasi
            if (Build.VERSION.SDK_INT >= 29) {
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            } else {
                request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, name);
            }
            ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(request);
            showMessage("Mengunduh " + name);
        } catch (Exception e) {
            showMessage("Gagal mengunduh file");
        }
    }

    private void askSaveLocation(String name, String mimeType, byte[] data) {
        pendingFile = data;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mimeType);
        intent.putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(intent, REQUEST_SAVE_FILE);
        } catch (Exception e) {
            pendingFile = null;
            showMessage("Tidak ada aplikasi untuk menyimpan file");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode == REQUEST_PICK_FILE) {
            deliverPickedFiles(resultCode, result);
            return;
        }
        if (requestCode != REQUEST_SAVE_FILE) return;
        byte[] data = pendingFile;
        pendingFile = null;
        if (resultCode != RESULT_OK || result == null || result.getData() == null || data == null) return;
        try (OutputStream out = getContentResolver().openOutputStream(result.getData())) {
            out.write(data);
        } catch (Exception e) {
            showMessage("Gagal menyimpan file");
            return;
        }
        showMessage("File tersimpan");
    }

    private boolean openFileChooser(ValueCallback<Uri[]> callback,
                                    WebChromeClient.FileChooserParams params) {
        // Callback lama wajib dijawab, kalau tidak tombol unggah berhenti merespons
        if (fileCallback != null) fileCallback.onReceiveValue(null);
        fileCallback = callback;

        // Semua tipe ditawarkan karena daftar accept dari web sering berisi ekstensi, bukan MIME
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE);
        try {
            startActivityForResult(Intent.createChooser(intent, "Pilih file"), REQUEST_PICK_FILE);
        } catch (Exception e) {
            fileCallback = null;
            showMessage("Tidak ada aplikasi untuk memilih file");
            return false;
        }
        return true;
    }

    private void deliverPickedFiles(int resultCode, Intent result) {
        if (fileCallback == null) return;
        Uri[] uris = null;
        if (resultCode == RESULT_OK && result != null) {
            if (result.getClipData() != null) {
                uris = new Uri[result.getClipData().getItemCount()];
                for (int i = 0; i < uris.length; i++) {
                    uris[i] = result.getClipData().getItemAt(i).getUri();
                }
            } else if (result.getData() != null) {
                uris = new Uri[]{result.getData()};
            }
        }
        fileCallback.onReceiveValue(uris);
        fileCallback = null;
    }

    private void showMessage(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void openExternally(String url) {
        if (url == null) return;
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)
                && !"mailto".equalsIgnoreCase(scheme)) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            showMessage("Tidak ada aplikasi untuk membuka tautan");
        }
    }

    private void dismissPopupDialog() {
        if (popupDialog != null) {
            if (popupDialog.isShowing()) {
                popupDialog.dismiss();
            }
            popupDialog = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (popupDialog != null && popupDialog.isShowing()) {
            dismissPopupDialog();
            return;
        }

        ViewGroup decorView = (ViewGroup) getWindow().getDecorView();
        View customView = decorView.findViewById(CUSTOM_VIEW_ID);

        if (customView != null) {
            decorView.removeView(customView);
            WebChromeClient.CustomViewCallback callback = (WebChromeClient.CustomViewCallback) customView.getTag();
            if (callback != null) {
                callback.onCustomViewHidden();
            }
            decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            restoreSystemBars();
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            return;
        }

        if (mainWebView != null && mainWebView.canGoBack()) {
            mainWebView.goBack();
            return;
        }

        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        dismissPopupDialog();
        CookieManager.getInstance().flush();

        if (mainWebView != null) {
            ViewGroup parent = (ViewGroup) mainWebView.getParent();
            if (parent != null) {
                parent.removeView(mainWebView);
            }
            mainWebView.stopLoading();
            mainWebView.setWebChromeClient(null);
            mainWebView.setWebViewClient(null);
            mainWebView.destroy();
            mainWebView = null;
        }
        super.onDestroy();
    }
}

