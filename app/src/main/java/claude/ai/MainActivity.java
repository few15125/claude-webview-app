package claude.ai;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int WEBVIEW_ID = 0x22b8;          // 8888
    private static final int CUSTOM_VIEW_ID = 0x270f;      // 9999
    private static final int FULLSCREEN_UI_FLAGS = 0x1706;
    private static final float PULL_REFRESH_THRESHOLD = 200.0f;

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = MainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        initialize(savedInstanceState);
        initializeLogic();
    }

    private void initialize(Bundle savedInstanceState) {
    }

    private void configureCookieManager(WebView webView) {
        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cookieManager.setAcceptThirdPartyCookies(webView, true);
        }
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

        if (primaryHost != null && (targetHost.equals(primaryHost) || targetHost.endsWith("." + primaryHost))) {
            return true;
        }

        for (String authHost : ALLOWED_AUTH_HOSTS) {
            if (targetHost.equals(authHost) || targetHost.endsWith("." + authHost)) {
                return true;
            }
        }
        return false;
    }

    private void initializeLogic() {
        final String url = "https://claude.ai";
        final String host = Uri.parse(url).getHost();

        final ViewGroup decorView = (ViewGroup) getWindow().getDecorView();

        final WebView webView = new WebView(this);
        webView.setId(WEBVIEW_ID);
        setContentView(webView);

        configureCookieManager(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String targetUrl) {
                if (isAllowedInWebView(targetUrl, host)) {
                    return false;
                }
                // Buka tautan di luar domain yang diizinkan ke aplikasi/browser eksternal jika valid
                try {
                    Uri uri = Uri.parse(targetUrl);
                    String scheme = uri.getScheme();
                    if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                        startActivity(intent);
                    }
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String finishedUrl) {
                super.onPageFinished(view, finishedUrl);
                CookieManager.getInstance().flush();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                WebView popupWebView = new WebView(MainActivity.this);
                configureCookieManager(popupWebView);

                WebSettings popupSettings = popupWebView.getSettings();
                popupSettings.setJavaScriptEnabled(true);
                popupSettings.setJavaScriptCanOpenWindowsAutomatically(true);
                popupSettings.setDomStorageEnabled(true);
                popupSettings.setSupportMultipleWindows(true);

                dismissPopupDialog();

                popupDialog = new Dialog(MainActivity.this, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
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
                        if (isAllowedInWebView(popupUrl, host)) {
                            return false;
                        }
                        // Jika sudah kembali ke domain utama setelah OAuth, arahkan WebView utama dan tutup popup
                        if (popupUrl != null && host != null) {
                            String pHost = Uri.parse(popupUrl).getHost();
                            if (pHost != null && (pHost.equals(host) || pHost.endsWith("." + host))) {
                                webView.loadUrl(popupUrl);
                                dismissPopupDialog();
                                return true;
                            }
                        }
                        return false;
                    }
                });

                popupWebView.setWebChromeClient(new WebChromeClient() {
                    @Override
                    public void onCloseWindow(WebView window) {
                        dismissPopupDialog();
                    }
                });

                popupDialog.setOnDismissListener(dialog -> {
                    CookieManager.getInstance().flush();
                    popupWebView.destroy();
                });

                popupDialog.show();

                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(popupWebView);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public void onCloseWindow(WebView window) {
                dismissPopupDialog();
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
                webView.evaluateJavascript(js, new ValueCallback<String>() {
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
                    MainActivity.this.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                }
            }
        });

        final float[] startY = new float[]{-1.0f};
        webView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                int pointerCount = event.getPointerCount();

                if (pointerCount > 1 || action == MotionEvent.ACTION_CANCEL) {
                    startY[0] = -1.0f;
                    return false;
                }

                if (action == MotionEvent.ACTION_DOWN && v.getScrollY() == 0) {
                    startY[0] = event.getY();
                } else if (action == MotionEvent.ACTION_UP) {
                    if (startY[0] >= 0f && v.getScrollY() == 0) {
                        float deltaY = event.getY() - startY[0];
                        if (deltaY > PULL_REFRESH_THRESHOLD) {
                            webView.reload();
                        }
                    }
                    startY[0] = -1.0f;
                }
                return false;
            }
        });

        webView.loadUrl(url);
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
        WebView webView = findViewById(WEBVIEW_ID);

        if (customView != null) {
            decorView.removeView(customView);
            WebChromeClient.CustomViewCallback callback = (WebChromeClient.CustomViewCallback) customView.getTag();
            if (callback != null) {
                callback.onCustomViewHidden();
            }
            decorView.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            return;
        }

        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }

        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        dismissPopupDialog();
        CookieManager.getInstance().flush();

        WebView webView = findViewById(WEBVIEW_ID);
        if (webView != null) {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) {
                parent.removeView(webView);
            }
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.destroy();
        }
        super.onDestroy();
    }
}

